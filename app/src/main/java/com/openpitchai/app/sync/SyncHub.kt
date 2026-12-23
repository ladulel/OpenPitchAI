package com.openpitchai.app.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.openpitchai.app.BuildConfig
import com.openpitchai.app.ItemKind
import com.openpitchai.app.LibraryStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The sync engine's state (team keys, member tokens, the decrypted team library), encrypted with an AES-256-GCM key
 * that never leaves the Android Keystore. Lives in files/sync/, which backup and device transfer exclude.
 * Nothing in it is ever logged or written into exports or .openpitchai files.
 */
class KeystoreSyncStorage(context: Context) : SyncStorage {
    private val file = File(context.applicationContext.filesDir, "sync/state.bin").apply { parentFile?.mkdirs() }

    override fun load(): String? = try {
        if (!file.exists()) null else {
            val bytes = file.readBytes()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
        }
    } catch (_: Exception) { null }

    @Synchronized
    override fun save(text: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        val out = cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        val tmp = File(file.parentFile, "state.tmp")
        tmp.writeBytes(out)
        if (!tmp.renameTo(file)) { file.writeBytes(out); tmp.delete() }
    }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return gen.generateKey()
    }

    private companion object { const val ALIAS = "openpitchai_sync_state" }
}

/** The library files, as sync sees them. */
class StoreLibrary(private val store: LibraryStore) : SyncLibrary {
    private fun rec(i: com.openpitchai.app.RecentItem) = LocalRecord(
        if (i.kind == ItemKind.SESSION) "session" else "exercise", i.id, SyncTime.iso(i.modified), i.exercise, i.session
    )
    override fun all() = store.all().map(::rec)
    override fun get(id: String): LocalRecord? =
        store.loadExercise(id)?.let { LocalRecord("exercise", id, SyncTime.iso(store.modifiedMs(ItemKind.EXERCISE, id)), exercise = it) }
            ?: store.loadSession(id)?.let { LocalRecord("session", id, SyncTime.iso(store.modifiedMs(ItemKind.SESSION, id)), session = it) }
    override fun saveFromSync(rec: LocalRecord) {
        // Same content already here: leave the file (and its modified time) alone.
        val same = rec.exercise?.let { it == store.loadExercise(it.id) } ?: rec.session?.let { it == store.loadSession(it.id) } ?: false
        if (!same) store.saveFromSync(rec.exercise, rec.session, SyncTime.ms(rec.updatedAt) ?: 0L)
    }
    override fun deleteFromSync(kind: String, id: String) { store.deleteFromSync(if (kind == "session") ItemKind.SESSION else ItemKind.EXERCISE, id) }
}

/**
 * One sync engine per app process. Listens to the coach's saves (debounced, so autosave does not send every
 * keystroke), reconnects when the network comes back, and stays quiet while the app is in the background.
 */
class SyncHub private constructor(context: Context) {
    private val app = context.applicationContext
    val store = LibraryStore(app)
    private val sp = app.getSharedPreferences("openpitchai", Context.MODE_PRIVATE)
    val engine = SyncEngine(KeystoreSyncStorage(app), StoreLibrary(store), device = deviceHint(app), webOrigin = BuildConfig.WEB_APP_URL)
    private val pending = HashMap<String, Job>()

    /** The sync server for new teams, links and PINs. Teams remember their own server. */
    var relay: String
        get() = sp.getString("syncRelay", null)?.takeIf { it.isNotBlank() } ?: defaultRelay()
        set(value) { sp.edit().putString("syncRelay", value.trim().trimEnd('/')).apply() }

    init {
        LibraryStore.listener = object : LibraryStore.Listener {
            override fun onSaved(kind: ItemKind, id: String) {
                synchronized(pending) {
                    pending.remove(id)?.cancel()
                    pending[id] = engine.scope.launch {
                        delay(SAVE_DEBOUNCE_MS)
                        synchronized(pending) { pending.remove(id) }
                        StoreLibrary(store).get(id)?.let(engine::onLocalSave)
                    }
                }
            }
            override fun onDeleted(kind: ItemKind, id: String) {
                synchronized(pending) { pending.remove(id)?.cancel() }
                engine.onLocalDelete(if (kind == ItemKind.SESSION) "session" else "exercise", id)
            }
        }
        engine.scope.launch { engine.start() }
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { if (foreground) engine.reconnectNow() }
            })
        }
    }

    @Volatile private var foreground = false

    /** App came to the foreground: connect and catch up. */
    fun resume() {
        foreground = true
        engine.scope.launch { engine.start(); engine.reconnectAll(); engine.syncAll() }
    }

    /** The coach touched the screen: a poll-mode relay is polled at its normal pace again (it slows down when idle). */
    fun touch() = engine.activity()

    /** App went to the background: close the push channels (queued edits stay queued). */
    fun pause() {
        foreground = false
        engine.scope.launch { engine.flush(); engine.stop() }
    }

    companion object {
        const val SAVE_DEBOUNCE_MS = 1500L
        @Volatile private var instance: SyncHub? = null
        fun get(context: Context): SyncHub = instance ?: synchronized(this) { instance ?: SyncHub(context).also { instance = it } }

        /** pitch.example.org -> https://sync.example.org (the same rule as the web app). */
        fun defaultRelay(web: String = BuildConfig.WEB_APP_URL): String {
            val host = web.substringAfter("://").substringBefore('/').substringBefore(':')
            return when {
                host == "localhost" || host == "127.0.0.1" -> "http://$host:8787"
                host.startsWith("pitch.") -> "https://sync.${host.removePrefix("pitch.")}"
                else -> "https://sync.${host.removePrefix("www.")}"
            }
        }

        private fun deviceHint(c: Context) =
            if (c.resources.configuration.smallestScreenWidthDp >= 600) "Tablet" else "Phone"
    }
}


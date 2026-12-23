package com.openpitchai.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The small file "Check for updates" reads (format: docs/version.json.example). The app is not on Google Play,
 * so this is the only way a coach hears about a new version. The app never downloads or installs an APK itself:
 * it shows the changelog and sends the coach to the download page.
 */
@Serializable
data class VersionInfo(
    val versionCode: Int,
    val versionName: String,
    val released: String? = null,
    val minSdk: Int? = null,
    val downloadPage: String? = null,
    val apkUrl: String? = null,
    val apkSizeBytes: Long? = null,
    val sha256: String? = null,
    val changelog: List<String> = emptyList()
)

sealed interface UpdateResult {
    data class UpToDate(val latest: VersionInfo) : UpdateResult
    /** [page] is always an https page (the file's downloadPage, else the built-in download URL). */
    data class Available(val info: VersionInfo, val page: String) : UpdateResult
    /** A newer version exists but needs a newer Android than this phone has. */
    data class NeedsNewerAndroid(val info: VersionInfo) : UpdateResult
    data class Failed(val message: String) : UpdateResult
}

object UpdateChecker {
    const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MAX_BYTES = 64 * 1024L
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * A plain GET with no cookies, no query string, no app or device identifiers. OkHttp adds only Host,
     * Connection, Accept-Encoding and a generic "okhttp/x" User-Agent. https only (loopback http is allowed for tests);
     * an https-to-http redirect is refused.
     */
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build()
    }

    fun parse(text: String): VersionInfo = json.decodeFromString(VersionInfo.serializer(), text)

    fun isSafePage(url: String?): Boolean {
        val u = url?.toHttpUrlOrNull() ?: return false
        return u.isHttps
    }

    private fun allowedSource(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        return u.isHttps || u.host == "localhost" || u.host == "127.0.0.1" || u.host == "10.0.2.2"
    }

    fun evaluate(info: VersionInfo, currentCode: Int, sdk: Int, fallbackPage: String): UpdateResult = when {
        info.versionCode <= currentCode -> UpdateResult.UpToDate(info)
        info.minSdk != null && info.minSdk > sdk -> UpdateResult.NeedsNewerAndroid(info)
        else -> UpdateResult.Available(info, info.downloadPage?.takeIf { isSafePage(it) } ?: fallbackPage)
    }

    suspend fun check(
        url: String = BuildConfig.UPDATE_URL,
        currentCode: Int = BuildConfig.VERSION_CODE,
        sdk: Int = Build.VERSION.SDK_INT,
        fallbackPage: String = BuildConfig.DOWNLOAD_URL,
        http: OkHttpClient = client
    ): UpdateResult = withContext(Dispatchers.IO) {
        if (!allowedSource(url)) return@withContext UpdateResult.Failed("The update address must use https.")
        try {
            val req = Request.Builder().url(url).get().header("Cache-Control", "no-cache").build()
            http.newCall(req).execute().use { r ->
                if (r.code == 404) return@withContext UpdateResult.Failed("No update information is published yet. Try again later.")
                if (!r.isSuccessful) return@withContext UpdateResult.Failed("The update server answered ${r.code}.")
                val body = r.body ?: return@withContext UpdateResult.Failed("The update file was empty.")
                if (body.contentLength() > MAX_BYTES) return@withContext UpdateResult.Failed("The update file is too large.")
                val text = body.source().let { src -> src.request(MAX_BYTES + 1); if (src.buffer.size > MAX_BYTES) null else src.buffer.readUtf8() }
                    ?: return@withContext UpdateResult.Failed("The update file is too large.")
                evaluate(parse(text), currentCode, sdk, fallbackPage)
            }
        } catch (e: kotlinx.serialization.SerializationException) {
            UpdateResult.Failed("The update file is not in the expected format.")
        } catch (e: IllegalArgumentException) {
            UpdateResult.Failed("The update file is not in the expected format.")
        } catch (e: java.io.IOException) {
            UpdateResult.Failed("Couldn't reach the update server. Check the connection and try again.")
        }
    }

    /**
     * SHA-256 of the certificate this copy of the app is signed with, as `apksigner verify --print-certs` prints it
     * (lowercase hex). Coaches can compare it with the fingerprint published on the download page.
     */
    fun signingSha256(context: Context): String? = runCatching {
        val pm = context.packageManager
        val cert = if (Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return null
            if (info.hasMultipleSigners()) info.apkContentsSigners.firstOrNull() else info.signingCertificateHistory.lastOrNull()
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        } ?: return null
        MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) }
    }.getOrNull()
}

package com.openpitchai.app.sync

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A relay error (docs/SYNC_PROTOCOL.md 5.2). status 0 = no connection. */
class RelayException(val status: Int, val code: String, message: String, val body: JsonObject? = null) : Exception(message) {
    /** Worth retrying later: network trouble, 5xx, 429. */
    val transient get() = status == 0 || status >= 500 || status == 429
}

data class RelayAuth(val mid: String, val tok: String)

/** HTTP client for the relay. Tracks each relay's clock offset from `serverTime` / `x-server-time`. */
class RelayApi(val http: OkHttpClient = defaultClient()) {
    private val offsets = ConcurrentHashMap<String, Long>()

    fun serverOffset(base: String): Long = offsets[base] ?: 0L
    fun nowIso(base: String): String = SyncTime.iso(System.currentTimeMillis() + serverOffset(base))
    fun noteServerTime(base: String, iso: String?) {
        val t = iso?.let(SyncTime::ms) ?: return
        offsets[base] = t - System.currentTimeMillis()
    }

    /** Blocking call; returns the JSON body, or null for 204. Throws [RelayException]. */
    fun call(base: String, method: String, path: String, body: JsonElement? = null, auth: RelayAuth? = null, readTimeoutS: Long = 0): JsonElement? {
        if (!SyncLinks.allowedRelay(base)) throw RelayException(400, "insecure_relay", "This sync server is not reachable over HTTPS")
        val rb = Request.Builder().url(base + path)
            .header("Cache-Control", "no-store")
        auth?.let { rb.header("Authorization", "Bearer ${it.mid}.${it.tok}") }
        val reqBody = body?.toString()?.toRequestBody(JSON)
        when (method) {
            "GET" -> rb.get()
            "DELETE" -> if (reqBody != null) rb.delete(reqBody) else rb.delete()
            else -> rb.method(method, reqBody ?: "{}".toRequestBody(JSON))
        }
        val client = if (readTimeoutS > 0) http.newBuilder().readTimeout(readTimeoutS, TimeUnit.SECONDS).build() else http
        val res = try { client.newCall(rb.build()).execute() } catch (e: IOException) {
            throw RelayException(0, "network", "No connection to the sync server")
        }
        res.use {
            noteServerTime(base, it.header("x-server-time"))
            if (it.code == 204) return null
            val text = it.body?.string().orEmpty()
            val json = try { if (text.isBlank()) null else SyncJson.lenient.parseToJsonElement(text) } catch (_: Exception) { null }
            val obj = json as? JsonObject
            obj?.get("serverTime")?.jsonPrimitive?.contentOrNull?.let { t -> noteServerTime(base, t) }
            if (!it.isSuccessful) {
                throw RelayException(
                    it.code,
                    obj?.get("error")?.jsonPrimitive?.contentOrNull ?: "http_${it.code}",
                    obj?.get("message")?.jsonPrimitive?.contentOrNull ?: "Sync server answered ${it.code}",
                    obj
                )
            }
            return json
        }
    }

    fun callObj(base: String, method: String, path: String, body: JsonElement? = null, auth: RelayAuth? = null): JsonObject =
        call(base, method, path, body, auth)?.jsonObject ?: JsonObject(emptyMap())

    companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .pingInterval(0, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

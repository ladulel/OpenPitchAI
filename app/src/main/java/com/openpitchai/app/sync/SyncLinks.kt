package com.openpitchai.app.sync

import kotlinx.serialization.Serializable

/** Join-link parameters (docs/SYNC_PROTOCOL.md section 4). Also the JSON sent in a PIN answer. */
@Serializable
data class LinkParams(
    val v: Int = 1,
    val t: String,
    val s: String,
    val e: Int,
    val k: String,
    val i: String,
    val r: String,
    val n: String? = null
)

class LinkException(message: String) : Exception(message)

object SyncLinks {
    /** Link-building order, the same as the web app's. */
    fun build(webOrigin: String, p: LinkParams): String {
        val parts = listOf("v" to p.v.toString(), "t" to p.t, "s" to p.s, "e" to p.e.toString(), "k" to p.k, "i" to p.i, "r" to p.r, "n" to p.n)
            .filter { !it.second.isNullOrEmpty() }
            .joinToString("&") { "${it.first}=${encode(it.second!!)}" }
        return "${webOrigin.trimEnd('/')}/join#$parts"
    }

    /** Accepts a full link, a "#..." fragment or just "v=1&..."; throws [LinkException] on anything invalid. */
    fun parse(input: String): LinkParams {
        val s = input.trim()
        val hash = if ('#' in s) s.substringAfter('#') else s
        val q = HashMap<String, String>()
        for (part in hash.split('&')) {
            val i = part.indexOf('=')
            if (i <= 0) continue
            q[part.substring(0, i)] = try { decode(part.substring(i + 1)) } catch (_: Exception) { throw LinkException("This link is damaged.") }
        }
        if (q["v"] != "1") throw LinkException("This link is from a newer or unknown version of OpenPitchAI.")
        val t = q["t"]
        if (t != "team" && t != "pair") throw LinkException("This is not an OpenPitchAI join link.")
        fun need(k: String, bytes: Int): String {
            val v = q[k] ?: ""
            val ok = try { SyncCrypto.unb64u(v).size == bytes } catch (_: Exception) { false }
            if (!ok) throw LinkException("This link is incomplete. Ask for a fresh QR code or link.")
            return v
        }
        val e = q["e"]?.toIntOrNull()
        if (e == null || e < 1) throw LinkException("This link is incomplete. Ask for a fresh QR code or link.")
        val r = q["r"].orEmpty()
        if (r.isEmpty()) throw LinkException("This link does not say which sync server to use.")
        return LinkParams(1, t, need("s", 16), e, need("k", 32), need("i", 16), r, q["n"]?.take(60)?.ifEmpty { null })
    }

    /** "sync.example.org" -> "https://sync.example.org"; full http(s) origins pass through. */
    fun relayBase(r: String): String =
        if (r.startsWith("http://", true) || r.startsWith("https://", true)) r.trimEnd('/') else "https://${r.trimEnd('/')}"

    /** The link form of a relay base URL (scheme dropped when https). */
    fun relayParam(base: String): String = if (base.startsWith("https://")) base.removePrefix("https://").trimEnd('/') else base.trimEnd('/')

    /**
     * Relays this app talks to: https anywhere, plain http only to this machine, the emulator's host alias and
     * private networks (a coach's own test relay). Nothing secret travels in clear to the internet.
     */
    fun allowedRelay(base: String): Boolean {
        val u = try { java.net.URI(base) } catch (_: Exception) { return false }
        val host = u.host?.lowercase() ?: return false
        return when (u.scheme?.lowercase()) {
            "https" -> true
            "http" -> host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host.endsWith(".local") ||
                host.startsWith("192.168.") || host.startsWith("10.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host)
            else -> false
        }
    }

    // encodeURIComponent / decodeURIComponent, exactly (no '+' for spaces).
    private const val KEEP = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()"
    fun encode(s: String): String = buildString {
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = (b.toInt() and 0xff).toChar()
            if (c in KEEP) append(c) else append('%').append("%02X".format(b.toInt() and 0xff))
        }
    }
    fun decode(s: String): String {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%') {
                require(i + 2 < s.length) { "bad escape" }
                out.write(s.substring(i + 1, i + 3).toInt(16)); i += 3
            } else { out.write(c.toString().toByteArray(Charsets.UTF_8)); i++ }
        }
        val bytes = out.toByteArray()
        val dec = Charsets.UTF_8.newDecoder()
        return dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }
}

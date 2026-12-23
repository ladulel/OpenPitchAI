package com.openpitchai.app.sync

import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** An ECDH P-256 key pair as the protocol stores it: private scalar `d` (32 bytes) and raw public point, both b64u. */
@Serializable
data class KeyPairB64(val d: String, val pub: String)

/** A sealed AES-GCM box: b64u nonce and b64u ciphertext||tag. */
@Serializable
data class Sealed(val nonce: String, val ct: String)

/** A rotation wrap (docs/SYNC_PROTOCOL.md 3.5). */
@Serializable
data class Wrap(val memberId: String, val epoch: Int, val eph: String, val nonce: String, val ct: String)

/**
 * Sync cryptography, docs/SYNC_PROTOCOL.md section 3 and 12. Platform providers only (javax.crypto,
 * java.security): no native code, no extra library. Checked against docs/sync-test-vectors.json.
 */
object SyncCrypto {
    private val rng = SecureRandom()
    val Z32 = ByteArray(32)

    // ---- encoding ----

    private val B64_RE = Regex("^[A-Za-z0-9_-]*$")
    fun b64u(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    fun unb64u(s: String): ByteArray {
        require(B64_RE.matches(s)) { "bad base64url" }
        require(s.length % 4 != 1) { "bad base64url length" }
        return Base64.getUrlDecoder().decode(s)
    }
    fun utf8(s: String) = s.toByteArray(Charsets.UTF_8)
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun randomBytes(n: Int) = ByteArray(n).also { rng.nextBytes(it) }
    fun randomId() = b64u(randomBytes(16))

    // ---- primitives ----

    fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
    fun sha256hex(b: ByteArray) = hex(sha256(b))

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, len: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream(); var t = ByteArray(0); var i = 1
        val infoB = utf8(info)
        while (out.size() < len) {
            mac.update(t); mac.update(infoB); mac.update(i.toByte()); t = mac.doFinal(); out.write(t); i++
        }
        return out.toByteArray().copyOf(len)
    }

    fun seal(key: ByteArray, plain: ByteArray, aad: String, nonce: ByteArray = randomBytes(12)): Sealed {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(utf8(aad))
        return Sealed(b64u(nonce), b64u(c.doFinal(plain)))
    }

    /** Throws (AEADBadTagException) on any tampering or a wrong AAD. */
    fun open(key: ByteArray, nonce: String, ct: String, aad: String): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, unb64u(nonce)))
        c.updateAAD(utf8(aad))
        return c.doFinal(unb64u(ct))
    }

    // ---- ECDH P-256 ----

    private val params: ECParameterSpec by lazy {
        KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); (generateKeyPair().public as ECPublicKey).params }
    }

    private fun fixed32(b: BigInteger): ByteArray = b.toByteArray().let {
        if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it
    }

    fun generateKeyPair(): KeyPairB64 {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), rng) }.generateKeyPair()
        val pub = kp.public as ECPublicKey
        return KeyPairB64(b64u(fixed32((kp.private as ECPrivateKey).s)), b64u(rawPub(pub.w)))
    }

    private fun rawPub(w: ECPoint) = byteArrayOf(4) + fixed32(w.affineX) + fixed32(w.affineY)

    private fun pubFromRaw(raw: ByteArray): PublicKey {
        require(raw.size == 65 && raw[0] == 4.toByte()) { "bad public key" }
        return KeyFactory.getInstance("EC").generatePublic(
            ECPublicKeySpec(ECPoint(BigInteger(1, raw.copyOfRange(1, 33)), BigInteger(1, raw.copyOfRange(33, 65))), params)
        )
    }

    private fun privFromD(d: ByteArray): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, d), params))

    /** 32-byte shared X coordinate. */
    fun ecdh(mine: KeyPairB64, theirPub: String): ByteArray =
        KeyAgreement.getInstance("ECDH").run { init(privFromD(unb64u(mine.d))); doPhase(pubFromRaw(unb64u(theirPub)), true); generateSecret() }

    /** The raw public point for a private scalar (pure BigInteger P-256 arithmetic; used to check imported keys). */
    fun publicFromPrivate(d: String): String = b64u(rawPub(P256.mul(BigInteger(1, unb64u(d)))))

    // ---- protocol constructions ----

    fun kItem(r: ByteArray) = hkdf(r, Z32, "openpitchai/v1/item", 32)
    fun kLadder(r: ByteArray) = hkdf(r, Z32, "openpitchai/v1/ladder", 32)

    fun itemAad(sid: String, id: String, type: String, author: String, epoch: Int, updatedAt: String) =
        "openpitchai/v1/item|$sid|$id|$type|$author|$epoch|$updatedAt"
    fun ladderAad(sid: String, epoch: Int) = "openpitchai/v1/ladder|$sid|$epoch"
    fun rewrapInfo(sid: String, epoch: Int, memberId: String) = "openpitchai/v1/rewrap|$sid|$epoch|$memberId"
    fun pinInfo(inviteId: String) = "openpitchai/v1/pin|$inviteId"
    /** AAD of the joiner's introduction (3.6): keeps an intro from being replayed as the inviter's answer. */
    fun pinIntroInfo(inviteId: String) = "openpitchai/v1/pin-intro|$inviteId"

    fun sealItem(r: ByteArray, sid: String, id: String, type: String, author: String, epoch: Int, updatedAt: String, plaintext: String, nonce: ByteArray = randomBytes(12)) =
        seal(kItem(r), utf8(plaintext), itemAad(sid, id, type, author, epoch, updatedAt), nonce)

    fun openItem(r: ByteArray, sid: String, id: String, type: String, author: String, epoch: Int, updatedAt: String, nonce: String, ct: String): String =
        String(open(kItem(r), nonce, ct, itemAad(sid, id, type, author, epoch, updatedAt)), Charsets.UTF_8)

    fun wrapLadder(rNew: ByteArray, rOld: ByteArray, sid: String, epoch: Int, nonce: ByteArray = randomBytes(12)) =
        seal(kLadder(rNew), rOld, ladderAad(sid, epoch), nonce)
    fun unwrapLadder(rNew: ByteArray, sid: String, epoch: Int, entry: Sealed) =
        open(kLadder(rNew), entry.nonce, entry.ct, ladderAad(sid, epoch))

    /** Wraps root key [r] for one member (3.5). */
    fun rewrap(eph: KeyPairB64, recipientPub: String, sid: String, epoch: Int, memberId: String, r: ByteArray, nonce: ByteArray = randomBytes(12)): Wrap {
        val z = ecdh(eph, recipientPub)
        val salt = sha256(unb64u(eph.pub) + unb64u(recipientPub))
        val info = rewrapInfo(sid, epoch, memberId)
        val s = seal(hkdf(z, salt, info, 32), r, info, nonce)
        return Wrap(memberId, epoch, eph.pub, s.nonce, s.ct)
    }

    fun unwrapRewrap(mine: KeyPairB64, sid: String, w: Wrap): ByteArray {
        val z = ecdh(mine, w.eph)
        val salt = sha256(unb64u(w.eph) + unb64u(mine.pub))
        val info = rewrapInfo(sid, w.epoch, w.memberId)
        return open(hkdf(z, salt, info, 32), w.nonce, w.ct, info)
    }

    /** PIN handshake key and 4-digit safety code (3.6). [aPub] = inviter's ephemeral key, [bPub] = joiner's. */
    fun pinKeys(mine: KeyPairB64, theirPub: String, aPub: String, bPub: String, inviteId: String): Pair<ByteArray, String> {
        val z = ecdh(mine, theirPub)
        val salt = sha256(unb64u(aPub) + unb64u(bPub))
        val kHs = hkdf(z, salt, pinInfo(inviteId), 32)
        val sb = hkdf(z, salt, "openpitchai/v1/sas", 4)
        val n = ((sb[0].toLong() and 0xff) shl 24) or ((sb[1].toLong() and 0xff) shl 16) or ((sb[2].toLong() and 0xff) shl 8) or (sb[3].toLong() and 0xff)
        return kHs to (n % 10000).toString().padStart(4, '0')
    }

    fun secretHash(b64: String) = sha256hex(unb64u(b64))

    private val ID_RE = Regex("^[A-Za-z0-9_-]{4,64}$")
    fun isItemId(id: String) = ID_RE.matches(id)

    /** Pair-space item id for a local id (7.1). */
    fun pairItemId(localId: String): String = if (ID_RE.matches(localId)) localId else "h_" + b64u(sha256(utf8(localId))).take(22)

    /** Minimal affine P-256 arithmetic, only to derive a public point from a private scalar. */
    private object P256 {
        val p = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        val a: BigInteger = p - BigInteger.valueOf(3)
        val g = ECPoint(
            BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16),
            BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16)
        )
        private fun add(P: ECPoint, Q: ECPoint): ECPoint {
            if (P == ECPoint.POINT_INFINITY) return Q
            if (Q == ECPoint.POINT_INFINITY) return P
            val l = if (P.affineX == Q.affineX) {
                if ((P.affineY + Q.affineY).mod(p) == BigInteger.ZERO) return ECPoint.POINT_INFINITY
                (BigInteger.valueOf(3) * P.affineX * P.affineX + a) * (BigInteger.valueOf(2) * P.affineY).modInverse(p)
            } else (Q.affineY - P.affineY) * (Q.affineX - P.affineX).modInverse(p)
            val lm = l.mod(p)
            val x = (lm * lm - P.affineX - Q.affineX).mod(p)
            return ECPoint(x, (lm * (P.affineX - x) - P.affineY).mod(p))
        }
        fun mul(k: BigInteger): ECPoint {
            var r = ECPoint.POINT_INFINITY; var q = g
            for (i in 0 until k.bitLength()) { if (k.testBit(i)) r = add(r, q); q = add(q, q) }
            return r
        }
    }
}

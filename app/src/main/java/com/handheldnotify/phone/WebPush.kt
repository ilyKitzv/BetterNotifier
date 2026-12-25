package com.handheldnotify.phone

import java.math.BigInteger
import java.net.URI
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Where a phone receives its notifications: the browser's push address and its two keys. */
internal class PushSubscription(val endpoint: String, val publicKey: ByteArray, val auth: ByteArray)

internal fun ByteArray.toBase64Url(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(this)
internal fun String.fromBase64Url(): ByteArray = Base64.getUrlDecoder().decode(this.trimEnd('='))

/**
 * Standard Web Push, with platform crypto only: message encryption (RFC 8291, aes128gcm) and
 * the sender's signature (VAPID, RFC 8292). No Android classes, so it is unit tested against
 * the example in the RFC.
 */
internal object WebPush {

    const val KEY_SIZE = 65
    const val AUTH_SIZE = 16
    private const val RECORD_SIZE = 4096

    /**
     * The push services of the browsers people use. Better Notifier refuses to send anywhere
     * else, so a forged pairing code cannot point it at some other server.
     */
    fun isPushService(endpoint: String): Boolean {
        val uri = try {
            URI(endpoint)
        } catch (e: Exception) {
            return false
        }
        val host = uri.host?.lowercase() ?: return false
        if (uri.scheme != "https" || uri.userInfo != null || uri.port !in listOf(-1, 443)) return false
        return host == "fcm.googleapis.com" || // Chrome, Edge, Samsung Internet on Android
            host == "updates.push.services.mozilla.com" || // Firefox
            host.endsWith(".push.apple.com") || // iPhone, iPad, Safari
            host.endsWith(".notify.windows.com") // Edge on Windows
    }

    fun origin(endpoint: String): String = "https://" + URI(endpoint).host.lowercase()

    // ------------------------------------------------------------------ keys

    private val curve: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
    }

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    /** 0x04, X, Y - the form browsers use. */
    fun encodePoint(key: PublicKey): ByteArray {
        val point = (key as ECPublicKey).w
        return byteArrayOf(4) + fixed(point.affineX) + fixed(point.affineY)
    }

    /** Throws when the bytes are not a point on the curve. */
    fun decodePoint(bytes: ByteArray): PublicKey {
        require(bytes.size == KEY_SIZE && bytes[0].toInt() == 4) { "not an uncompressed point" }
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        val p = (curve.curve.field as ECFieldFp).p
        require(x < p && y < p) { "coordinate out of range" }
        val right = (x.pow(3) + curve.curve.a * x + curve.curve.b).mod(p)
        require(y.pow(2).mod(p) == right) { "point is not on the curve" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve))
    }

    private fun fixed(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        val from = maxOf(0, raw.size - 32)
        raw.copyInto(out, 32 - (raw.size - from), from)
        return out
    }

    // --------------------------------------------------------------- message

    /** The encrypted request body. Only the phone that made the subscription can open it. */
    fun encrypt(
        message: ByteArray,
        to: PushSubscription,
        sender: KeyPair = newKeyPair(),
        salt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) },
    ): ByteArray {
        require(message.size <= 3000) { "message too long" }
        val senderPoint = encodePoint(sender.public)
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(sender.private)
            doPhase(decodePoint(to.publicKey), true)
            generateSecret()
        }
        val info = "WebPush: info\u0000".toByteArray() + to.publicKey + senderPoint + 1
        val input = hmac(hmac(to.auth, shared), info)
        val prk = hmac(salt, input)
        val key = hmac(prk, "Content-Encoding: aes128gcm\u0000".toByteArray() + 1).copyOf(16)
        val nonce = hmac(prk, "Content-Encoding: nonce\u0000".toByteArray() + 1).copyOf(12)
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            doFinal(message + 2) // 2 marks the last (here: only) record
        }
        val size = byteArrayOf(0, 0, (RECORD_SIZE shr 8).toByte(), RECORD_SIZE.toByte())
        return salt + size + KEY_SIZE.toByte() + senderPoint + sealed
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    // ------------------------------------------------------------- signature

    /** The Authorization header: proves the message comes from the console that was paired. */
    fun authorization(
        endpoint: String,
        privateKey: PrivateKey,
        publicKey: ByteArray,
        contact: String,
        nowSeconds: Long,
    ): String {
        val header = """{"typ":"JWT","alg":"ES256"}"""
        val expires = nowSeconds + 12 * 3600 // push services accept at most 24 hours
        val claims = """{"aud":"${origin(endpoint)}","exp":$expires,"sub":"$contact"}"""
        val body = header.toByteArray().toBase64Url() + "." + claims.toByteArray().toBase64Url()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(body.toByteArray())
            sign()
        }
        return "vapid t=$body.${rawSignature(signature).toBase64Url()}, k=${publicKey.toBase64Url()}"
    }

    /** Java returns signatures in DER form; tokens carry the two bare 32-byte numbers. */
    fun rawSignature(der: ByteArray): ByteArray {
        require(der[0].toInt() == 0x30 && der[1] >= 0) { "unexpected signature form" }
        fun number(at: Int): Pair<BigInteger, Int> {
            require(der[at].toInt() == 2)
            val end = at + 2 + der[at + 1]
            return BigInteger(1, der.copyOfRange(at + 2, end)) to end
        }
        val (r, next) = number(2)
        val (s, _) = number(next)
        return fixed(r) + fixed(s)
    }

    /**
     * The notification itself, in the "declarative" JSON form that newer iPhones can show on
     * their own; the page's service worker reads the same fields everywhere else.
     */
    fun notificationJson(title: String, body: String, page: String): String =
        """{"web_push":8030,"notification":{"title":${quote(title)},"body":${quote(body)},"navigate":${quote(page)}}}"""

    private fun quote(text: String): String = buildString {
        append('"')
        text.forEach {
            when {
                it == '"' || it == '\\' -> append('\\').append(it)
                it < ' ' -> append(' ')
                else -> append(it)
            }
        }
        append('"')
    }
}

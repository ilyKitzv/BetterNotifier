package com.handheldnotify.phone

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The two messages of pairing.
 *
 * Console to phone, as a QR code: a one-time secret, the console's address on the local
 * network and the public key its messages will be signed with.
 * Phone to console, over the local network or pasted by hand: the phone's push subscription,
 * encrypted with the one-time secret. Somebody listening on the network sees only noise, and
 * an answer that was not made from this QR code is rejected.
 *
 * docs/app.js holds the phone's half of the same format.
 */
internal object PairingCode {

    const val SECRET_SIZE = 16
    private const val VERSION: Byte = 1
    private const val IV_SIZE = 12
    private val PURPOSE = "better-notifier pairing v1".toByteArray()

    fun newSecret() = ByteArray(SECRET_SIZE).also { SecureRandom().nextBytes(it) }

    /**
     * The key to the battery page. Both sides make it from the one-time secret, so it never
     * has to be sent during pairing.
     */
    fun batteryToken(secret: ByteArray): String = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(secret, "HmacSHA256"))
        doFinal("better-notifier battery v1".toByteArray()).copyOf(16).toBase64Url()
    }

    /** [address] is IPv4, or null when the console is not on a local network. */
    fun offer(secret: ByteArray, address: ByteArray?, port: Int, publicKey: ByteArray): String {
        require(secret.size == SECRET_SIZE && publicKey.size == WebPush.KEY_SIZE)
        require(address == null || address.size == 4)
        val place = if (address == null) ByteArray(6) else address + (port shr 8).toByte() + port.toByte()
        return (byteArrayOf(VERSION) + secret + place + publicKey).toBase64Url()
    }

    /** The subscription in the phone's answer, or null when it does not belong to [secret]. */
    fun open(answer: String, secret: ByteArray): PushSubscription? = try {
        val bytes = answer.filterNot { it.isWhitespace() }.fromBase64Url()
        require(bytes.size in 1 + IV_SIZE + 16..4096 && bytes[0] == VERSION)
        val plain = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(secret, "AES"),
                GCMParameterSpec(128, bytes, 1, IV_SIZE)
            )
            updateAAD(PURPOSE)
            doFinal(bytes, 1 + IV_SIZE, bytes.size - 1 - IV_SIZE)
        }
        val keyEnd = WebPush.AUTH_SIZE + WebPush.KEY_SIZE
        val key = plain.copyOfRange(WebPush.AUTH_SIZE, keyEnd)
        val endpoint = String(plain, keyEnd, plain.size - keyEnd, Charsets.UTF_8)
        WebPush.decodePoint(key)
        require(WebPush.isPushService(endpoint))
        PushSubscription(endpoint, key, plain.copyOf(WebPush.AUTH_SIZE))
    } catch (e: Exception) {
        null
    }
}

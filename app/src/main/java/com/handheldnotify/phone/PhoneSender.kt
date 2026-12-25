package com.handheldnotify.phone

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.handheldnotify.TAG
import java.net.HttpURLConnection
import java.net.URL

internal enum class SendResult { SENT, NOT_PAIRED, GONE, REJECTED, NO_CONNECTION }

/**
 * Sends one notification to the paired phone. The texts are fixed here and contain nothing
 * but this device's model name and battery level; there is no way to pass in anything else.
 */
internal object PhoneSender {

    /** Where docs/ is published. A fork has to put its own address here. */
    const val PAGE = "https://ilykitzv.github.io/BetterNotifier/"
    private const val CONTACT = "https://github.com/ilyKitzv/BetterNotifier"
    private const val TOKEN_LIFE_SECONDS = 6 * 3600L

    private class Token(val pairing: String, val header: String, val madeAt: Long)

    private var token: Token? = null

    fun sendCharged(context: Context, percent: Int): SendResult =
        send(context, "${Build.MODEL} is charged", "Battery at $percent%. You can unplug it.")

    fun sendTest(context: Context): SendResult =
        send(context, "${Build.MODEL} is paired", "You will get a message here when it is charged.")

    /** Blocks; call from a background thread. */
    @Synchronized
    private fun send(context: Context, title: String, body: String): SendResult {
        val store = PhoneStore(context)
        val phone = store.subscription ?: return SendResult.NOT_PAIRED
        // The screen may be off: keep the processor awake for these few seconds.
        val lock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BetterNotifier:phone")
        lock.acquire(30_000)
        return try {
            if (!WebPush.isPushService(phone.endpoint)) return SendResult.REJECTED
            val header = authorization(store, phone.endpoint) ?: return SendResult.NOT_PAIRED
            val message = WebPush.encrypt(
                WebPush.notificationJson(title, body, PAGE).toByteArray(), phone
            )
            val code = post(phone.endpoint, header, message)
            Log.i(TAG, "Phone message: push service answered $code")
            when (code) {
                in 200..299 -> SendResult.SENT
                404, 410 -> SendResult.GONE.also { store.isGone = true }
                else -> SendResult.REJECTED.also { token = null }
            }
        } catch (e: java.io.IOException) {
            Log.w(TAG, "Phone message not sent: ${e.javaClass.simpleName}")
            SendResult.NO_CONNECTION
        } catch (e: Exception) {
            Log.e(TAG, "Phone message failed: ${e.javaClass.simpleName}")
            SendResult.REJECTED
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private fun post(endpoint: String, authorization: String, message: ByteArray): Int {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(message.size)
            connection.setRequestProperty("Authorization", authorization)
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.setRequestProperty("Content-Encoding", "aes128gcm")
            connection.setRequestProperty("TTL", "14400")
            connection.setRequestProperty("Urgency", "high")
            connection.setRequestProperty("Topic", "battery") // a newer message replaces an undelivered one
            connection.outputStream.use { it.write(message) }
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    /** Push services ask senders to reuse a signature rather than make one per message. */
    private fun authorization(store: PhoneStore, endpoint: String): String? {
        val now = System.currentTimeMillis() / 1000
        val pairing = store.fingerprint() ?: return null
        token?.takeIf { it.pairing == pairing && now - it.madeAt in 0 until TOKEN_LIFE_SECONDS }
            ?.let { return it.header }
        val key = store.signingKey ?: return null
        val public = store.signingPublicKey ?: return null
        val header = WebPush.authorization(endpoint, key, public, CONTACT, now)
        token = Token(pairing, header, now)
        return header
    }
}

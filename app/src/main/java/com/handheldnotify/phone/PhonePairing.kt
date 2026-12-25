package com.handheldnotify.phone

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.handheldnotify.TAG
import java.net.Inet4Address
import kotlin.concurrent.thread

/**
 * One pairing at a time: shows a code, waits for the phone's answer, then sends a test
 * message. A code works once and only for [LIFETIME_MS]. Kept outside the activity so that
 * moving the app to the other screen does not cancel it. Used from the main thread.
 */
internal object PhonePairing {

    private const val LIFETIME_MS = 10 * 60_000L
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { cancel() }

    private class Session(
        val context: Context,
        val secret: ByteArray,
        val alias: String,
        val publicKey: ByteArray,
    ) {
        val endsAt = SystemClock.elapsedRealtime() + LIFETIME_MS
        var server: PairingServer? = null
        var used = false
    }

    @Volatile
    private var session: Session? = null

    /** The text of the QR code on screen, or null when no pairing is running. */
    var link: String? = null
        private set

    /** Whether the phone can answer over the local network (else its code must be pasted). */
    var hasNetwork = false
        private set

    /** Tells the settings screen that something changed; the text is a message to show. */
    var onChange: ((String?) -> Unit)? = null

    val secondsLeft: Long
        get() = session?.let { maxOf(0, it.endsAt - SystemClock.elapsedRealtime()) / 1000 } ?: 0

    fun start(context: Context) {
        cancel()
        val app = context.applicationContext
        val (alias, publicKey) = PhoneStore(app).newSigningKey()
        val new = Session(app, PairingCode.newSecret(), alias, publicKey)
        val address = localAddress(app)
        new.server = address?.let {
            try {
                PairingServer(it) { answer -> accept(new, answer) }
            } catch (e: Exception) {
                Log.w(TAG, "Pairing: cannot listen on the local network (${e.javaClass.simpleName})")
                null
            }
        }
        hasNetwork = new.server != null
        session = new
        link = PhoneSender.PAGE + "#p=" + PairingCode.offer(
            new.secret, address?.address.takeIf { hasNetwork }, new.server?.port ?: 0, publicKey
        )
        handler.postDelayed(expire, LIFETIME_MS)
        Log.i(TAG, "Pairing started (local network=$hasNetwork)")
        onChange?.invoke(null)
    }

    /** The code typed or pasted by hand. */
    fun paste(answer: String): Boolean = session?.let { accept(it, answer) } ?: false

    fun cancel() {
        val old = session ?: return
        close(old)
        if (!old.used) PhoneStore(old.context).deleteUnusedKeys()
        onChange?.invoke(null)
    }

    private fun close(old: Session) {
        old.server?.close()
        handler.removeCallbacks(expire)
        session = null
        link = null
    }

    /** Called from the server's thread or the main thread. */
    @Synchronized
    private fun accept(from: Session, answer: String): Boolean {
        if (from.used || session !== from || SystemClock.elapsedRealtime() > from.endsAt) return false
        val phone = PairingCode.open(answer, from.secret) ?: return false
        from.used = true
        PhoneStore(from.context).savePairing(
            phone, from.alias, from.server?.port ?: 0, PairingCode.batteryToken(from.secret)
        )
        Log.i(TAG, "Phone paired")
        handler.post {
            if (session === from) close(from)
            ChargeMonitor.refresh()
            BatteryCheck.refresh()
            onChange?.invoke("PAIRED. SENDING A TEST...")
            test(from.context)
        }
        return true
    }

    fun unpair(context: Context) {
        cancel()
        PhoneStore(context).forget()
        ChargeMonitor.refresh()
        BatteryCheck.refresh()
        onChange?.invoke("PHONE UNPAIRED")
    }

    fun test(context: Context) {
        val app = context.applicationContext
        thread(name = "phone-test") {
            val result = PhoneSender.sendTest(app)
            handler.post {
                if (result == SendResult.GONE) {
                    ChargeMonitor.refresh()
                    BatteryCheck.refresh()
                }
                onChange?.invoke(
                    when (result) {
                        SendResult.SENT -> "TEST SENT. LOOK AT YOUR PHONE."
                        SendResult.NOT_PAIRED -> "PAIR A PHONE FIRST"
                        SendResult.GONE -> "THE PHONE NO LONGER ACCEPTS MESSAGES. PAIR AGAIN."
                        SendResult.REJECTED -> "THE PUSH SERVICE REFUSED THE MESSAGE"
                        SendResult.NO_CONNECTION -> "NO CONNECTION"
                    }
                )
            }
        }
    }

    /** This console's address on Wi-Fi or a cable, also while a VPN is on. */
    @Suppress("DEPRECATION")
    private fun localAddress(context: Context): Inet4Address? {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager.allNetworks.asSequence()
            .filter { network ->
                val able = manager.getNetworkCapabilities(network)
                able != null && !able.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    (able.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        able.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            }
            .flatMap { manager.getLinkProperties(it)?.linkAddresses.orEmpty().asSequence() }
            .mapNotNull { it.address as? Inet4Address }
            .firstOrNull { it.isSiteLocalAddress }
    }
}

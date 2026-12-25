package com.handheldnotify.phone

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.handheldnotify.TAG

/**
 * Keeps [BatteryServer] running while the notification service runs, a phone is paired and
 * the switch on the PHONE page is on. Main thread only.
 */
internal object BatteryCheck {

    private const val RETRY_MS = 60_000L
    private val handler = Handler(Looper.getMainLooper())
    private val retry = Runnable { refresh() }

    private var app: Context? = null
    private var server: BatteryServer? = null
    private var running: Pair<Int, String>? = null

    fun start(context: Context) {
        app = context.applicationContext
        refresh()
    }

    fun stop() {
        close()
        app = null
    }

    /** Called after a change in the settings or the pairing. */
    fun refresh() {
        val context = app ?: return
        val store = PhoneStore(context)
        val port = store.batteryPort
        val token = store.batteryToken
        val wanted =
            if (store.isPaired && !store.isGone && store.isCheckEnabled && port != 0 && token != null) port to token
            else null
        if (wanted == running) return
        close()
        if (wanted == null) return
        try {
            server = BatteryServer(wanted.first, Build.MODEL, wanted.second) { ChargeMonitor.current(context) }
            running = wanted
            Log.i(TAG, "Battery page is on")
        } catch (e: Exception) {
            Log.w(TAG, "Battery page cannot start (${e.javaClass.simpleName})")
            handler.postDelayed(retry, RETRY_MS)
        }
    }

    private fun close() {
        handler.removeCallbacks(retry)
        if (server != null) Log.i(TAG, "Battery page is off")
        server?.close()
        server = null
        running = null
    }
}

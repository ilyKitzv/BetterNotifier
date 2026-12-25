package com.handheldnotify.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.handheldnotify.TAG
import java.util.concurrent.Executors

/**
 * Watches the battery while the notification service is running and tells the phone when the
 * console is charged. Listens to battery reports only when a phone is paired and the alert is
 * switched on. Knows nothing about notifications: it is given a context and nothing else.
 *
 * Everything except the sending itself happens on the main thread.
 */
internal object ChargeMonitor {

    private val handler = Handler(Looper.getMainLooper())
    private val sender = Executors.newSingleThreadExecutor()

    private var app: Context? = null
    private var listening = false
    private var sending = false
    private var failures = 0
    private var nextAttempt = 0L
    private var percent = 0

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            read(intent)?.let(::onReading)
        }
    }

    private val retry = Runnable { deliver() }

    /** Called when the notification service starts. */
    fun start(context: Context) {
        app = context.applicationContext
        refresh()
    }

    /** Called when the notification service stops. */
    fun stop() {
        listen(false)
        app = null
    }

    /** Called after a change in the settings or the pairing. */
    fun refresh() {
        val context = app ?: return
        val store = PhoneStore(context)
        failures = 0
        nextAttempt = 0
        listen(false)
        listen(store.isPaired && store.isEnabled && !store.isGone)
    }

    /** A new threshold starts a new watch, so it also works in the middle of a charge. */
    fun setThreshold(context: Context, value: Int) {
        PhoneStore(context).run {
            threshold = value
            phase = ChargePhase.IDLE
        }
        refresh()
    }

    fun current(context: Context): BatteryReading? =
        context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::read)

    private fun listen(on: Boolean) {
        val context = app ?: return
        if (on == listening) return
        listening = on
        if (on) {
            context.registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } else {
            context.unregisterReceiver(battery)
            handler.removeCallbacks(retry)
        }
        Log.i(TAG, "Charge alert ${if (on) "watching the battery" else "not watching"}")
    }

    private fun read(intent: Intent): BatteryReading? {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return null
        return BatteryReading(
            percent = level * 100 / scale,
            plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
            full = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_FULL,
        )
    }

    private fun onReading(reading: BatteryReading) {
        val context = app ?: return
        percent = reading.percent
        val store = PhoneStore(context)
        val before = store.phase
        val now = before.next(reading, store.threshold)
        if (now != before) {
            store.phase = now
            failures = 0
            nextAttempt = 0
            Log.i(TAG, "Charge alert: $before -> $now at ${reading.percent}%")
        }
        if (now == ChargePhase.REACHED) deliver()
    }

    private fun deliver() {
        val context = app ?: return
        if (!listening || sending || PhoneStore(context).phase != ChargePhase.REACHED) return
        if (SystemClock.elapsedRealtime() < nextAttempt) return
        sending = true
        val level = percent
        sender.execute {
            val result = PhoneSender.sendCharged(context, level)
            handler.post { onSent(context, result) }
        }
    }

    private fun onSent(context: Context, result: SendResult) {
        sending = false
        val store = PhoneStore(context)
        when (result) {
            SendResult.SENT ->
                if (store.phase == ChargePhase.REACHED) store.phase = ChargePhase.DONE
            SendResult.GONE, SendResult.NOT_PAIRED -> {
                refresh()
                BatteryCheck.refresh()
            }
            SendResult.REJECTED, SendResult.NO_CONNECTION -> {
                failures++
                val delay = retryDelaySeconds(failures) * 1000
                nextAttempt = SystemClock.elapsedRealtime() + delay
                handler.removeCallbacks(retry)
                handler.postDelayed(retry, delay + 100)
            }
        }
    }
}

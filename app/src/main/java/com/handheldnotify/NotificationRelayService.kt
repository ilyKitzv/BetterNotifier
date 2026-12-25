package com.handheldnotify

import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import com.handheldnotify.phone.BatteryCheck
import com.handheldnotify.phone.ChargeMonitor

/**
 * Turns notifications from the apps picked on the APPS page into toasts.
 *
 * Runs only after the user grants notification access in system settings. Notification text
 * is shown in the toast and never written to the log - only the package and text lengths are.
 */
class NotificationRelayService : NotificationListenerService() {

    private val seen = NotificationHistory()
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                OverlayController.dismissNow("screen off")
                Log.i(TAG, "Queue cleared on screen off")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        // Rides along because this service is always running; gets no notification data.
        ChargeMonitor.start(this)
        BatteryCheck.start(this)
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        ChargeMonitor.stop()
        BatteryCheck.stop()
        super.onDestroy()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        seen.remove(sbn.key)
        OverlayController.cancelWaiting(sbn.key)
    }

    override fun onListenerConnected() {
        Log.i(TAG, "Notification listener connected")
        instance = this
    }

    override fun onListenerDisconnected() {
        Log.i(TAG, "Notification listener disconnected")
        if (instance === this) instance = null
    }

    /**
     * Logs how the current notifications of the picked apps are built - field names, types
     * and lengths only, never their text or pictures. For working out what an app sends.
     */
    private fun describeActive() {
        val picked = AppSelection.load(this)
        val active = try {
            activeNotifications.orEmpty()
        } catch (e: Exception) {
            emptyArray()
        }
        val mine = active.filter { it.packageName in picked }
        Log.i(TAG, "Describe: ${mine.size} notification(s) from picked apps")
        mine.forEach { sbn ->
            val extras = sbn.notification.extras
            Log.i(
                TAG,
                "Describe ${sbn.packageName}: template=${extras.getString(Notification.EXTRA_TEMPLATE)} " +
                    "summary=${sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0} " +
                    "picture=${extras.containsKey(Notification.EXTRA_PICTURE) || extras.containsKey("android.pictureIcon")} " +
                    "reducedImages=${extras.get("android.reduced.images")} " +
                    "textLength=${extras.getCharSequence(Notification.EXTRA_TEXT)?.length}"
            )
            listOf(Notification.EXTRA_HISTORIC_MESSAGES, Notification.EXTRA_MESSAGES).forEach { key ->
                extras.getParcelableArray(key)?.forEachIndexed { index, item ->
                    val bundle = item as? Bundle ?: return@forEachIndexed
                    Log.i(
                        TAG,
                        "Describe   $key[$index]: keys=${bundle.keySet().sorted()} " +
                            "textLength=${bundle.getCharSequence("text")?.length} " +
                            "type=${bundle.getString("type")} hasUri=${bundle.containsKey("uri")} " +
                            "hasSender=${bundle.containsKey("sender") || bundle.containsKey("sender_person")} " +
                            "isLink=${bundle.getCharSequence("text")?.contains("://") == true} " +
                            "innerKeys=${bundle.getBundle("extras")?.keySet()?.sorted()}"
                    )
                }
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            relay(sbn)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to relay a notification from ${sbn.packageName}", e)
        }
    }

    private fun relay(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg !in AppSelection.load(this)) return

        val notification = sbn.notification
        // Skip progress bars, media controls and the per-app summary of a notification group.
        if (sbn.isOngoing) return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val timestamp = notification.`when`.takeIf { it > 0 }?.let { minOf(it, sbn.postTime) } ?: sbn.postTime
        if (expired(timestamp, System.currentTimeMillis()) ||
            !getSystemService(PowerManager::class.java).isInteractive
        ) {
            Log.i(TAG, "Skipped old or sleeping notification")
            return
        }
        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        // Keep the conversation up to date even for updates that are not shown.
        val history = ConversationLog.record(
            sbn.key, messagingLines(notification), ChatLine(title.ifEmpty { null }, text, false)
        )

        // After a reply sent from a toast the app re-posts the conversation with our own
        // message in it; that is not news.
        val mutedUntil = muted[sbn.key]
        val justAnswered = mutedUntil != null && SystemClock.uptimeMillis() < mutedUntil
        if (mutedUntil != null && !justAnswered) muted.remove(sbn.key)
        // The newest message is the user's own (sent from a toast, or marked as theirs by
        // the app): never a reason for a toast, however late the app posts it.
        val ownMessage = history.lastOrNull()?.mine == true
        if (justAnswered || ownMessage) {
            val answeredAt = answered[sbn.key]
            if (answeredAt != null && SystemClock.uptimeMillis() - answeredAt < CLEAR_WINDOW_MS &&
                ReplySettings.isClearAfterReply(this)
            ) {
                clear(sbn.key)
            }
            return
        }

        // Apps often re-post the same notification unchanged; show it once.
        if (!seen.accept(sbn.key, title, text)) {
            Log.i(TAG, "Duplicate notification skipped")
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "Notification from $pkg not shown: overlay permission missing")
            return
        }

        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }

        val reply = replyTarget(sbn)
        Log.i(
            TAG,
            "Relaying notification from $pkg (title ${title.length} chars, text ${text.length} chars, " +
                "reply action=${reply != null}, history ${history.size} lines, " +
                "image attached=${hasImage(notification)})"
        )
        OverlayController.show(
            this,
            OverlayController.DISPLAY_AUTO,
            ToastContent(
                header = label.uppercase(),
                title = title.ifEmpty { label },
                message = text,
                iconPackage = pkg,
                senderIcon = notification.getLargeIcon() ?: messagingSenderIcon(notification),
                reply = reply,
                history = history,
                notificationKey = sbn.key,
                timestamp = timestamp,
            ),
            queue = true,
        )
    }

    /** True when the notification itself carries a picture (big picture or an image message). */
    private fun hasImage(notification: Notification): Boolean {
        val extras = notification.extras
        if (extras.containsKey(Notification.EXTRA_PICTURE)) return true
        return extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            ?.any { (it as? Bundle)?.containsKey("uri") == true } == true
    }

    /** The notification's free-text "Reply" action, if the app attached one. */
    private fun replyTarget(sbn: StatusBarNotification): ReplyTarget? {
        val action = sbn.notification.actions?.firstOrNull { action ->
            action.actionIntent != null &&
                action.remoteInputs?.any { it.allowFreeFormInput } == true
        } ?: return null
        return ReplyTarget(sbn.key, action.actionIntent, action.remoteInputs)
    }

    /**
     * The messages a messaging-style notification lists (chat apps usually include the recent
     * unread ones), oldest first. By the platform's convention a message without a sender is
     * the user's own - but some apps (Discord) name no sender at all, and then every message
     * is taken as received; [ConversationLog] still knows which replies went out from a toast.
     */
    private fun messagingLines(notification: Notification): List<ChatLine> {
        return try {
            val extras = notification.extras
            val bundles = ArrayList<Bundle>()
            extras.getParcelableArray(Notification.EXTRA_HISTORIC_MESSAGES)
                ?.forEach { (it as? Bundle)?.let(bundles::add) }
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                ?.forEach { (it as? Bundle)?.let(bundles::add) }
            val anySender = bundles.any { it.containsKey("sender") || it.containsKey("sender_person") }
            bundles.mapNotNull { bundle ->
                val text = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
                if (text.isEmpty()) return@mapNotNull null
                @Suppress("DEPRECATION")
                val person = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    bundle.getParcelable<Person>("sender_person")
                } else {
                    null
                }
                val sender = person?.name?.toString() ?: bundle.getCharSequence("sender")?.toString()
                ChatLine(sender, text, mine = anySender && sender == null)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Avatar of the latest sender in a messaging-style notification, when the app set one. */
    private fun messagingSenderIcon(notification: Notification): Icon? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return try {
            val messages = notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            val last = messages?.lastOrNull() as? Bundle
            @Suppress("DEPRECATION")
            last?.getParcelable<Person>("sender_person")?.icon
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        @Volatile
        private var instance: NotificationRelayService? = null

        /** See [describeActive]. Returns false when the listener is not connected. */
        fun describeActiveNotifications(): Boolean {
            val service = instance ?: return false
            service.describeActive()
            return true
        }

        private const val MUTE_AFTER_REPLY_MS = 3000L
        private const val CLEAR_WINDOW_MS = 20000L
        private const val CLEAR_DELAY_MS = 2500L

        /** When a reply was last sent from a toast, per notification. */
        private val answered = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())

        /** Takes a notification out of the system notification bar. */
        private fun clear(key: String) {
            try {
                instance?.cancelNotification(key)
                Log.i(TAG, "Read notification cleared from the notification bar")
            } catch (e: Exception) {
                Log.w(TAG, "Notification could not be cleared: ${e.javaClass.simpleName}")
            }
        }

        /**
         * The conversation of this notification is on screen in the reply view, so it has
         * been read. With the setting on, it is taken out of the notification bar.
         */
        fun markRead(context: Context, key: String) {
            if (ReplySettings.isClearAfterReply(context)) clear(key)
        }

        /**
         * A reply was sent from a toast. With the setting on, the answered notification is
         * taken out of the notification bar: when the app posts it again with the reply in
         * it, and once more a moment later for apps that post nothing.
         */
        fun afterReply(context: Context, key: String) {
            muteAfterReply(key)
            // Only recent answers matter; do not let these grow over a long session.
            val now = SystemClock.uptimeMillis()
            answered.entries.removeAll { now - it.value > CLEAR_WINDOW_MS }
            muted.entries.removeAll { now > it.value + CLEAR_WINDOW_MS }
            answered[key] = now
            if (ReplySettings.isClearAfterReply(context)) {
                handler.postDelayed({ clear(key) }, CLEAR_DELAY_MS)
            }
        }
        private val muted = java.util.concurrent.ConcurrentHashMap<String, Long>()

        /** Ignore updates of this notification for a moment: we just answered it. */
        fun muteAfterReply(key: String) {
            muted[key] = SystemClock.uptimeMillis() + MUTE_AFTER_REPLY_MS
        }

        /** True when the user has enabled this listener in system settings. */
        fun isEnabled(context: Context): Boolean {
            val me = ComponentName(context, NotificationRelayService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver, "enabled_notification_listeners"
            ) ?: return false
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}

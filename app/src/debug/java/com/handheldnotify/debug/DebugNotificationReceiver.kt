package com.handheldnotify.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.handheldnotify.AppSelection
import com.handheldnotify.OverlayController
import com.handheldnotify.TAG

/**
 * Debug-only ADB trigger.
 *
 *   adb shell am broadcast -n com.handheldnotify/.debug.DebugNotificationReceiver \
 *       -a com.handheldnotify.DEBUG_SHOW_NOTIFICATION [--ei display <id>]
 */
class DebugNotificationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_ALLOW_APP) {
            // Test hook: pick an app that has no launcher entry (e.g. com.android.shell, the
            // sender of `adb shell cmd notification post`) and so cannot be ticked on APPS.
            val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: return
            AppSelection.save(context, AppSelection.load(context) + pkg)
            Log.i(TAG, "Debug: $pkg added to the picked apps")
            return
        }
        if (intent.action == ACTION_DESCRIBE) {
            val ok = com.handheldnotify.NotificationRelayService.describeActiveNotifications()
            if (!ok) Log.w(TAG, "Describe: notification listener is not connected")
            return
        }
        if (intent.action == ACTION_DISALLOW_APP) {
            val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: return
            AppSelection.save(context, AppSelection.load(context) - pkg)
            Log.i(TAG, "Debug: $pkg removed from the picked apps")
            return
        }
        if (intent.action == ACTION_CANCEL_REAL) {
            context.getSystemService(android.app.NotificationManager::class.java).cancel(REAL_ID)
            return
        }
        if (intent.action == ACTION_POST_REAL) {
            // A real notification from this app, built like a chat app's: messaging style,
            // no sender names, a "Reply" action. Goes through the notification listener.
            postReal(context, listOf(intent.getStringExtra("text") ?: "debug message"))
            return
        }
        if (intent.action == ACTION_REAL_REPLY) {
            // Like a chat app: post the conversation again with the reply as newest message.
            val text = android.app.RemoteInput.getResultsFromIntent(intent)
                ?.getCharSequence(KEY_REPLY)?.toString() ?: return
            Log.i(TAG, "Debug real reply received (${text.length} chars); posting it back")
            postReal(context, listOf("debug message", text))
            return
        }
        if (intent.action == ACTION_REPLY_RESULT) {
            val text = android.app.RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)
            Log.i(TAG, "Debug reply received (${text?.length ?: -1} chars)")
            return
        }
        if (intent.action != ACTION) {
            Log.w(TAG, "Debug trigger ignored: unexpected action ${intent.action}")
            return
        }
        val displayId = intent.getIntExtra(EXTRA_DISPLAY, OverlayController.DISPLAY_AUTO)
        Log.i(
            TAG,
            "Debug trigger received (display override=" +
                (if (displayId == OverlayController.DISPLAY_AUTO) "none" else displayId) + ")"
        )
        // Optional: a mock that can be answered. The reply comes back to this receiver.
        if (intent.getBooleanExtra(EXTRA_REPLY, false)) {
            val back = android.app.PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, DebugNotificationReceiver::class.java).setAction(ACTION_REPLY_RESULT),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
            )
            val input = android.app.RemoteInput.Builder(KEY_REPLY).build()
            OverlayController.show(
                context.applicationContext,
                displayId,
                com.handheldnotify.ToastContent.MOCK.copy(
                    // --es title X: another conversation, to check switching between them.
                    title = intent.getStringExtra("title") ?: com.handheldnotify.ToastContent.MOCK.title,
                    // --ez long true: a message too long for the toast, to check the full view.
                    message = if (intent.getBooleanExtra("long", false)) {
                        "Hey, are you around tonight? We are planning a longer session, " +
                            "probably starting around nine. Bring the save file from last week " +
                            "and tell me which route you want to take this time. Also, can you " +
                            "check if the trade worked? I sent it yesterday but never got a " +
                            "confirmation, so I am not sure it went through on your side."
                    } else {
                        com.handheldnotify.ToastContent.MOCK.message
                    },
                    reply = com.handheldnotify.ReplyTarget(null, back, arrayOf(input)),
                    // --ez history true: a made-up conversation, to check the reply view.
                    // --ei lines N: a made-up conversation of N lines, to check scrolling.
                    history = if (intent.getIntExtra("lines", 0) > 0) {
                        List(intent.getIntExtra("lines", 0)) { index ->
                            com.handheldnotify.ChatLine(
                                if (index % 4 == 3) null else "Friend",
                                "test message number ${index + 1}",
                                index % 4 == 3,
                            )
                        }
                    } else if (intent.getBooleanExtra("group", false)) {
                        // --ez group true: several people in one conversation.
                        listOf(
                            com.handheldnotify.ChatLine("Ola", "anyone up for a raid?", false),
                            com.handheldnotify.ChatLine("Marek", "give me ten minutes", false),
                            com.handheldnotify.ChatLine("Marek", "need to finish this level", false),
                            com.handheldnotify.ChatLine(null, "I'm in", true),
                            com.handheldnotify.ChatLine("Ola", "great, starting at nine", false),
                            com.handheldnotify.ChatLine("Kuba", "count me in too", false),
                        )
                    } else if (intent.getBooleanExtra("history", false)) {
                        listOf(
                            com.handheldnotify.ChatLine("Friend", "hey", false),
                            com.handheldnotify.ChatLine("Friend", "you around tonight?", false),
                            com.handheldnotify.ChatLine(null, "maybe, what's up", true),
                            com.handheldnotify.ChatLine("Friend", "we're planning a longer session, starting around nine", false),
                            com.handheldnotify.ChatLine("Friend", "bring the save file from last week", false),
                            com.handheldnotify.ChatLine("Friend", "Up for a game?", false),
                        )
                    } else {
                        emptyList()
                    },
                ),
            )
            return
        }
        // Optional: pretend the mock came from another installed app (icon and bar colour).
        val pkg = intent.getStringExtra(EXTRA_PACKAGE)
        if (pkg != null) {
            val mock = com.handheldnotify.ToastContent.MOCK
            OverlayController.show(
                context.applicationContext,
                displayId,
                mock.copy(title = mock.title.replace("Discord", pkg.substringAfterLast('.')), iconPackage = pkg),
            )
            return
        }
        OverlayController.show(context.applicationContext, displayId)
    }

    private fun postReal(context: Context, messages: List<String>) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.createNotificationChannel(
            android.app.NotificationChannel(
                "debug_chat", "Debug chat", android.app.NotificationManager.IMPORTANCE_DEFAULT
            )
        )
        val back = android.app.PendingIntent.getBroadcast(
            context,
            1,
            Intent(context, DebugNotificationReceiver::class.java).setAction(ACTION_REAL_REPLY),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        )
        val action = android.app.Notification.Action.Builder(null, "Reply", back)
            .addRemoteInput(android.app.RemoteInput.Builder(KEY_REPLY).build())
            .build()
        val me = android.app.Person.Builder().setName("Me").build()
        val style = android.app.Notification.MessagingStyle(me)
        // A null sender on every message: this is how Discord's notifications look.
        messages.forEach { style.addMessage(it, System.currentTimeMillis(), null as android.app.Person?) }
        manager.notify(
            REAL_ID,
            android.app.Notification.Builder(context, "debug_chat")
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("Debug friend")
                .setContentText(messages.last())
                .setStyle(style)
                .addAction(action)
                .build()
        )
    }

    companion object {
        const val ACTION_CANCEL_REAL = "com.handheldnotify.DEBUG_CANCEL_REAL"
        const val ACTION_POST_REAL = "com.handheldnotify.DEBUG_POST_REAL"
        const val ACTION_REAL_REPLY = "com.handheldnotify.DEBUG_REAL_REPLY"
        const val ACTION_DISALLOW_APP = "com.handheldnotify.DEBUG_DISALLOW_APP"
        const val REAL_ID = 4242
        const val ACTION = "com.handheldnotify.DEBUG_SHOW_NOTIFICATION"
        const val EXTRA_DISPLAY = "display"
        const val ACTION_ALLOW_APP = "com.handheldnotify.DEBUG_ALLOW_APP"
        const val ACTION_DESCRIBE = "com.handheldnotify.DEBUG_DESCRIBE_NOTIFICATIONS"
        const val ACTION_REPLY_RESULT = "com.handheldnotify.DEBUG_REPLY_RESULT"
        const val EXTRA_REPLY = "reply"
        const val KEY_REPLY = "debug_reply"
        const val EXTRA_PACKAGE = "package"
    }
}

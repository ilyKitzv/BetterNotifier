package com.handheldnotify

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.graphics.drawable.Icon

/**
 * What one toast says.
 *
 * @param header small accent line (app name, or "NEW MESSAGE" for the mock)
 * @param title main line (who / what)
 * @param message secondary line
 * @param iconPackage package of the sending app, for its icon
 * @param senderIcon picture attached to the notification (avatar, server icon), if any
 * @param reply the notification's own "Reply" action, when it has one; lets the toast answer
 * @param history the conversation so far, oldest first, for the reply view
 */
data class ToastContent(
    val header: String,
    val title: String,
    val message: String,
    val iconPackage: String? = null,
    val senderIcon: Icon? = null,
    val reply: ReplyTarget? = null,
    val history: List<ChatLine> = emptyList(),
    val notificationKey: String? = null,
    val timestamp: Long = 0,
    val count: Int = 1,
) {
    val displayHeader get() = if (count > 1) "($count) $header" else header

    companion object {
        /** Fixed content used by the test buttons and the ADB trigger. */
        val MOCK = ToastContent(
            "NEW MESSAGE", "Discord · Friend", "Up for a game?", iconPackage = "com.discord"
        )
    }
}

/**
 * The inline "Reply" action an app attached to its notification. Sending fills the action's
 * text input and fires it, exactly as the system notification shade does; the app then sends
 * the message itself. The reply text is never logged.
 *
 * @param key key of the notification this belongs to, when it came from a real notification
 */
class ReplyTarget(
    val key: String?,
    private val actionIntent: PendingIntent,
    private val remoteInputs: Array<RemoteInput>,
) {
    fun send(context: Context, text: String): Boolean = try {
        val results = Bundle()
        remoteInputs.forEach { results.putCharSequence(it.resultKey, text) }
        val fill = Intent()
        RemoteInput.addResultsToIntent(remoteInputs, fill, results)
        actionIntent.send(context, 0, fill)
        true
    } catch (e: Exception) {
        Log.w(TAG, "Reply could not be sent: ${e.javaClass.simpleName}")
        false
    }
}

/** One message of a conversation. [mine]: written by the user, not received. */
class ChatLine(val sender: String?, val text: String, val mine: Boolean)

/**
 * Conversations seen so far, one per notification key, so the reply view can show more than
 * the newest message. Kept in memory only: never written to disk or to the log, and gone
 * when the app process ends.
 */
object ConversationLog {
    private const val MAX_LINES = 40
    private const val MAX_CONVERSATIONS = 20
    private val logs = LinkedHashMap<String, ArrayList<ChatLine>>()

    /**
     * Records the state of a notification and returns the conversation to show.
     *
     * @param fromApp the messages the app listed in the notification itself, if it did
     * @param latest the notification's main text, used when the app listed nothing
     */
    @Synchronized
    fun record(key: String, fromApp: List<ChatLine>, latest: ChatLine): List<ChatLine> {
        val log = logs.remove(key) ?: ArrayList()
        logs[key] = log
        if (fromApp.isEmpty()) {
            val last = log.lastOrNull()
            val repeat = last != null && last.text == latest.text &&
                (last.mine || (last.sender == latest.sender && !latest.mine))
            if (!repeat) log.add(latest)
        } else {
            merge(log, fromApp)
        }
        while (log.size > MAX_LINES) log.removeAt(0)
        while (logs.size > MAX_CONVERSATIONS) logs.remove(logs.keys.first())
        return log.toList()
    }

    /**
     * Brings the app's own message list into what was collected so far. The app's list may
     * continue ours (it repeats our newest lines and adds more), may reach further back than
     * ours, or may be a fresh batch after the notification was cleared. Lines are matched by
     * text; lines we already have are kept as they are, because the app may not say which
     * messages are the user's, while replies sent from a toast are marked here.
     */
    private fun merge(log: ArrayList<ChatLine>, fromApp: List<ChatLine>) {
        fun same(ours: List<ChatLine>, theirs: List<ChatLine>) =
            ours.size == theirs.size && ours.indices.all { ours[it].text == theirs[it].text }

        // True when [needle]'s texts appear in [hay] in the same order, gaps allowed.
        fun inOrder(needle: List<ChatLine>, hay: List<ChatLine>): Boolean {
            var at = 0
            for (line in needle) {
                while (at < hay.size && hay[at].text != line.text) at++
                if (at == hay.size) return false
                at++
            }
            return true
        }

        // The app's list begins with lines we have, up to and including our newest one: add
        // what comes after them. The app may have left some of ours out (it often keeps only
        // a few). This also covers the app posting the user's own reply back - nothing new.
        val newest = log.lastOrNull()
        if (newest != null) {
            for (known in fromApp.size downTo 1) {
                if (fromApp[known - 1].text == newest.text &&
                    inOrder(fromApp.take(known - 1), log.dropLast(1))
                ) {
                    log.addAll(fromApp.drop(known))
                    return
                }
            }
        }
        // The app's list holds everything we have, and more around it.
        for (start in fromApp.size - log.size downTo 0) {
            if (log.isNotEmpty() && same(log, fromApp.subList(start, start + log.size))) {
                val ours = log.toList()
                log.clear()
                log.addAll(fromApp.take(start))
                log.addAll(ours)
                log.addAll(fromApp.drop(start + ours.size))
                return
            }
        }
        // Nothing in common: new messages after ours.
        log.addAll(fromApp)
    }

    /** The conversation recorded for a notification, if any. */
    @Synchronized
    fun get(key: String): List<ChatLine>? = logs[key]?.toList()

    /** Adds a reply the user sent from the toast. */
    @Synchronized
    fun addMine(key: String, text: String) {
        logs[key]?.add(ChatLine(null, text, true))
    }
}

/** How the reply view is shown. Set on the REPLY page. */
object ReplySettings {
    private const val PREFS = "betternotifier"
    private const val KEY_SPLIT = "reply_split"
    private const val KEY_SOLID = "reply_solid"
    private const val KEY_FILL = "reply_fill"
    private const val KEY_CLEAR = "reply_clear"

    /**
     * True (default): a notification whose conversation was opened in the reply view, or
     * answered from it, is removed from the system notification bar. False: it is left there.
     */
    fun isClearAfterReply(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CLEAR, true)

    fun setClearAfterReply(context: Context, clear: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_CLEAR, clear).apply()
    }

    /** True: messages on the top screen, reply field and keyboard on the bottom screen. */
    fun isSplit(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SPLIT, false)

    fun setSplit(context: Context, split: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SPLIT, split).apply()
    }

    /** False (default): the reply view is a panel in the middle. True: it fills the screen. */
    fun isFill(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_FILL, false)

    fun setFill(context: Context, fill: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FILL, fill).apply()
    }

    /** False (default): the game shows through the reply view a little. True: opaque. */
    fun isSolid(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SOLID, false)

    fun setSolid(context: Context, solid: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SOLID, solid).apply()
    }
}

/** The ready-made answers offered when a toast is tapped. Edited on the REPLY page. */
object QuickReplies {
    private const val PREFS = "betternotifier"
    private const val KEY = "quick_replies"

    const val MAX = 5
    const val MAX_LENGTH = 40
    val DEFAULT = listOf("OK", "In game, later", "brb")

    fun load(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY)) return DEFAULT
        return parse(prefs.getString(KEY, ""))
    }

    /** One reply per line; blank lines are dropped and at most [MAX] are kept. */
    fun parse(stored: String?): List<String> =
        stored.orEmpty().split('\n').filter { it.isNotBlank() }.take(MAX)

    /** Trims each reply, keeps it on one line, drops empty ones, keeps at most [MAX]. */
    fun clean(replies: List<String>): List<String> =
        replies.map { it.replace('\n', ' ').trim() }.filter { it.isNotEmpty() }.take(MAX)

    fun save(context: Context, replies: List<String>) {
        val clean = clean(replies)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, clean.joinToString("\n")).apply()
    }
}

/** The apps picked on the APPS page: only their notifications become toasts. */
object AppSelection {
    private const val PREFS = "betternotifier"
    private const val KEY = "selected_apps"

    fun load(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY, emptySet())?.toSet() ?: emptySet()

    fun save(context: Context, packages: Set<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY, HashSet(packages)).apply()
    }
}

/** How long a toast stays on screen. */
object ToastTiming {
    const val HOLD_MS = 4000L
    const val QUEUED_HOLD_MS = 2500L
    const val MAX_HOLD_MS = 10000L
    private const val READ_BASE_MS = 1500L
    private const val READ_MS_PER_CHAR = 60L

    /**
     * Long enough to read [chars] characters, never shorter than the normal hold (or the
     * short hold when other toasts are waiting) and never longer than [MAX_HOLD_MS].
     */
    fun holdMs(chars: Int, othersWaiting: Boolean): Long {
        val reading = READ_BASE_MS + READ_MS_PER_CHAR * chars
        val floor = if (othersWaiting) QUEUED_HOLD_MS else HOLD_MS
        return reading.coerceIn(floor, MAX_HOLD_MS)
    }
}

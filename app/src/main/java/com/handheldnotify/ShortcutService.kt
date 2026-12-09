package com.handheldnotify

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * The button shortcut that opens the last conversation. Set on the REPLY page: one to
 * [MAX_KEYS] buttons held together. Until the user sets one it is [DEFAULT] (SELECT + R3);
 * cleared, it is empty: no shortcut.
 */
object ReplyShortcut {
    private const val PREFS = "betternotifier"
    private const val KEY = "reply_shortcut"
    const val MAX_KEYS = 3
    val DEFAULT = listOf(KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_THUMBR)

    @Volatile
    private var cached: List<Int>? = null

    fun load(context: Context): List<Int> {
        cached?.let { return it }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY)) return DEFAULT.also { cached = it }
        return parse(prefs.getString(KEY, "")).also { cached = it }
    }

    fun save(context: Context, keys: List<Int>) {
        val clean = clean(keys)
        cached = clean
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, format(clean)).apply()
    }

    /** At most [MAX_KEYS] different buttons, in the order they were pressed. */
    fun clean(keys: List<Int>): List<Int> = keys.distinct().take(MAX_KEYS)

    fun format(keys: List<Int>): String = keys.joinToString(",")

    /** Reads what [format] wrote; anything unreadable is skipped. */
    fun parse(stored: String?): List<Int> =
        clean(stored.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() })

    /** "SELECT + R3", "L1 + R1", "F5"… */
    fun label(keys: List<Int>): String =
        if (keys.isEmpty()) "NONE" else keys.joinToString(" + ") { name(it) }

    private fun name(keyCode: Int): String = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
        KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
        else -> rawName(keyCode)
    }

    private fun rawName(keyCode: Int): String =
        KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").removePrefix("BUTTON_")
            .replace('_', ' ')
}

/**
 * Watches hardware buttons for the shortcut, also while a game is in the foreground. An
 * accessibility service is the only way a normal app gets to see buttons pressed in another
 * app; the user has to switch it on in the system settings. It asks for key events only (no
 * window content), compares them with the shortcut and never logs or stores which keys were
 * pressed.
 */
class ShortcutService : AccessibilityService() {

    private val matcher = ShortcutMatcher(STALE_MS)

    override fun onServiceConnected() {
        instance = this
        val filtering = serviceInfo?.let {
            it.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS != 0
        }
        Log.i(TAG, "Shortcut service connected (key events requested=$filtering)")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * One short tap on a screen. Used only on the reply view's own window on the lower
     * screen: a touch is what makes the system give that screen the keyboard.
     */
    private fun tap(displayId: Int, x: Float, y: Float, done: () -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .setDisplayId(displayId)
            .addStroke(GestureDescription.StrokeDescription(path, 0, 40))
            .build()
        return dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) = done()
            },
            null
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (recording) {
            // The REPLY page is recording a new shortcut: let every button through to it.
            matcher.reset()
            return false
        }
        val action = event.action
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return false
        val shortcut = ReplyShortcut.load(this)
        val verdict = matcher.onKey(
            code = event.keyCode,
            down = action == KeyEvent.ACTION_DOWN,
            repeat = event.repeatCount != 0,
            now = SystemClock.uptimeMillis(),
            shortcut = shortcut,
        )
        if (verdict == ShortcutMatcher.Verdict.FIRE) {
            Log.i(TAG, "Shortcut pressed (${shortcut.size} buttons)")
            OverlayController.openLastConversation(this)
        }
        return verdict != ShortcutMatcher.Verdict.PASS
    }

    companion object {
        private const val STALE_MS = 30_000L

        @Volatile
        private var instance: ShortcutService? = null

        /**
         * Taps [displayId] at ([x], [y]) if the service is switched on; [done] runs once the
         * tap has been delivered. False: no service, nothing happened.
         */
        fun tapScreen(displayId: Int, x: Float, y: Float, done: () -> Unit): Boolean = try {
            instance?.tap(displayId, x, y, done) ?: false
        } catch (e: Exception) {
            Log.w(TAG, "Tap gesture failed: ${e.javaClass.simpleName}")
            false
        }

        /** True while the REPLY page is recording a new shortcut. */
        @Volatile
        var recording = false

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val me = ComponentName(context, ShortcutService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}

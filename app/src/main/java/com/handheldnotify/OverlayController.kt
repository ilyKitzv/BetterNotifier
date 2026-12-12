package com.handheldnotify

import android.animation.TimeInterpolator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.handheldnotify.ui.BoxStyle
import com.handheldnotify.ui.Palette
import com.handheldnotify.ui.PixelUi
import com.handheldnotify.ui.SpriteDrawable
import com.handheldnotify.ui.pixelate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val TAG = "HandheldNotify"

/**
 * Creates, positions, animates and removes the console-style toast.
 *
 * One overlay window at most: a new trigger removes the current window and starts over.
 * All window work happens on the main thread.
 */
object OverlayController {

    /** No explicit display requested: use the screen picked on the PLACE page. */
    const val DISPLAY_AUTO = -1

    private const val SLIDE_IN_MS = 250L
    private const val SLIDE_OUT_MS = 200L
    private const val MESSAGE_MAX_LINES = 6
    private const val LONG_MESSAGE_CHARS = 60
    private const val MAX_WAITING = 5
    private const val REPLY_IDLE_MS = 30000L
    private const val REPLY_FADE_MS = 150L
    private const val STICK_DEADZONE = 0.25f
    private const val MAX_RECENT = 8
    private const val MAX_FACES = 5
    private const val REPLY_SENT_HOLD_MS = 1000L
    private const val REPLY_FAILED_HOLD_MS = 2500L
    private const val SEE_THROUGH_ALPHA = 0.8f
    private const val SWIPE_DISMISS_FRACTION = 0.25f
    private const val AFTER_DRAG_HOLD_MS = 1500L
    private const val RETRO_STEPS = 6f

    private const val COLOR_BACKGROUND = 0xFF10151E.toInt()
    private const val COLOR_BORDER = 0xFF64718A.toInt()
    private const val COLOR_ACCENT = 0xFF788CFB.toInt()
    private const val COLOR_MUTED = 0xFFA9B4C8.toInt()


    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var root: View? = null
    private var card: View? = null
    private var attachedDisplayId = DISPLAY_AUTO

    private val hideRunnable = Runnable { animateOut() }

    // Reply mode: the toast was tapped and became the full-screen reply view. It stays until
    // the user sends, closes it, or leaves it alone for [REPLY_IDLE_MS].
    private var replyPanel: ReplyPanel? = null
    private var replyTarget: ReplyTarget? = null

    /** Split mode only: the window with the reply controls on the other screen. */
    private var extraRoot: View? = null
    private var extraWindowManager: WindowManager? = null
    private var replyOpen = false
    private var replyEndReason = "reply idle"
    private val replyEndRunnable = Runnable { animateOut(replyEndReason) }

    /** The overlay's root view. Lets BACK / B close the toast while it holds the keyboard. */
    private class ToastRoot(context: Context) : FrameLayout(context) {
        var onBack: (() -> Unit)? = null
        var onTouchSeen: (() -> Unit)? = null

        /** D-pad / page keys: -1 up, +1 down. Set on the reply view only. */
        var onScrollStep: ((Int) -> Unit)? = null

        /** L1 (-1) / R1 (+1). Set on the reply view only. */
        var onSwitch: ((Int) -> Unit)? = null

        /** Stick or D-pad axis position, -1 (up) .. 1 (down). Set on the reply view only. */
        var onScrollAxis: ((Float) -> Unit)? = null

        // Before the keyboard sees them, so the keyboard cannot swallow the directions.
        override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean {
            val step = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP -> -1
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> 1
                else -> 0
            }
            val turn = when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_L1 -> -1
                KeyEvent.KEYCODE_BUTTON_R1 -> 1
                else -> 0
            }
            val switch = onSwitch
            if (turn != 0 && switch != null) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) switch(turn)
                return true
            }
            val scroll = onScrollStep
            if (step != 0 && scroll != null) {
                if (event.action == KeyEvent.ACTION_DOWN) scroll(step)
                return true
            }
            return super.dispatchKeyEventPreIme(event)
        }

        override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
            val scroll = onScrollAxis
            if (scroll != null && event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK) &&
                event.actionMasked == MotionEvent.ACTION_MOVE
            ) {
                // Right stick, left stick or a D-pad reported as an axis: the strongest wins.
                val value = listOf(MotionEvent.AXIS_RZ, MotionEvent.AXIS_Y, MotionEvent.AXIS_HAT_Y)
                    .map { event.getAxisValue(it) }
                    .maxByOrNull { kotlin.math.abs(it) } ?: 0f
                scroll(value)
                return true
            }
            return super.dispatchGenericMotionEvent(event)
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onTouchSeen?.invoke()
            return super.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val back = event.keyCode == KeyEvent.KEYCODE_BACK ||
                event.keyCode == KeyEvent.KEYCODE_BUTTON_B ||
                event.keyCode == KeyEvent.KEYCODE_ESCAPE
            if (back && onBack != null) {
                if (event.action == KeyEvent.ACTION_UP) onBack?.invoke()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    /** Toasts waiting for the visible one to finish. Main thread only. */
    private class Waiting(val context: Context, val displayId: Int, val content: ToastContent)
    private val waiting = ArrayDeque<Waiting>()
    private var shownAt = 0L
    private var leaving = false
    private var visibleContent: ToastContent? = null
    private var edgeSide = 1

    /**
     * How long a toast stays once it has slid in: a base plus reading time per character, so
     * longer messages stay longer. Never shorter than the usual hold (or the shorter queued
     * hold when other toasts are waiting) and never longer than [ToastTiming.MAX_HOLD_MS].
     */
    private fun holdFor(content: ToastContent, othersWaiting: Boolean): Long =
        ToastTiming.holdMs(content.title.length + content.message.length, othersWaiting)

    /**
     * Safe to call from any thread.
     *
     * @param queue false (test triggers): replace the visible toast at once and restart its
     *   timer. True (real notifications): if a toast is visible, wait for it, so a burst of
     *   messages can each be read. While others wait, a short toast stays [ToastTiming.QUEUED_HOLD_MS]
     *   instead of the full [ToastTiming.HOLD_MS]; at most [MAX_WAITING] wait, older ones are dropped.
     */
    fun show(
        context: Context,
        requestedDisplayId: Int = DISPLAY_AUTO,
        content: ToastContent = ToastContent.MOCK,
        queue: Boolean = false,
    ) {
        val appContext = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            showOnMain(appContext, requestedDisplayId, content, queue)
        } else {
            mainHandler.post { showOnMain(appContext, requestedDisplayId, content, queue) }
        }
    }

    /**
     * The newest toast that could be answered, kept (in memory only) so the shortcut can
     * open its reply view after the toast itself is gone.
     */
    private var lastConversation: ToastContent? = null

    /**
     * The conversations that could be answered lately, newest last, by [conversationId]; the
     * reply view moves between them with L1 / R1. In memory only, like [lastConversation]:
     * a conversation is here only if it sent a notification since the app process started.
     */
    private val recent = LinkedHashMap<String, ToastContent>()
    private var openConversationId: String? = null

    private fun conversationId(content: ToastContent): String =
        content.reply?.key ?: "title:${content.title}"

    private fun remember(content: ToastContent) {
        if (content.reply == null) return
        val id = conversationId(content)
        // Opening a conversation we already hold is not news: it keeps its place in line.
        if (recent[id]?.reply === content.reply) return
        recent.remove(id)
        recent[id] = content
        while (recent.size > MAX_RECENT) recent.remove(recent.keys.first())
        lastConversation = content
    }

    /** Opens the reply view of [stored] at once, with everything collected for it so far. */
    private fun openConversation(appContext: Context, stored: ToastContent, why: String) {
        val history = stored.reply?.key?.let { ConversationLog.get(it) } ?: stored.history
        val content = stored.copy(history = history)
        // Its own toasts still waiting in line are not needed any more.
        val id = conversationId(content)
        waiting.removeAll { conversationId(it.content) == id }
        // The toast is put up and swapped for the reply view before it is ever drawn.
        showOnMain(appContext, DISPLAY_AUTO, content, queue = false, keepWaiting = true)
        if (root != null && !replyOpen) {
            val style = ToastStyle.load(appContext)
            Log.i(TAG, "$why (${recent.size} recent conversations)")
            openReply(appContext, style, ToastTheme.load(appContext), content)
        }
    }

    /** L1 / R1 in the reply view: the previous (-1) or next (+1) recent conversation. */
    private fun switchConversation(appContext: Context, direction: Int) {
        if (!replyOpen || leaving) return
        val ids = recent.keys.toList()
        val at = ids.indexOf(openConversationId)
        if (ids.size < 2 || at < 0) return
        val next = recent[ids[(at + direction + ids.size) % ids.size]] ?: return
        removeOnMain("switching conversation")
        openConversation(appContext, next, "Switched conversation")
    }

    /**
     * The shortcut was pressed: open the reply view of the last conversation straight away,
     * or close the reply view if one is open. Safe from any thread.
     */
    fun openLastConversation(context: Context) {
        val appContext = context.applicationContext
        mainHandler.post {
            if (replyOpen) {
                if (!leaving) animateOut("shortcut")
                return@post
            }
            val last = lastConversation
            if (last == null) {
                Log.i(TAG, "Shortcut: no conversation to open yet")
                showOnMain(
                    appContext, DISPLAY_AUTO,
                    ToastContent("BETTER NOTIFIER", "No conversation yet", "Nothing to reply to so far"),
                    queue = false, keepWaiting = true,
                )
                return@post
            }
            openConversation(appContext, last, "Shortcut: opening the last conversation")
        }
    }

    /** Removes the overlay immediately and drops anything waiting. Safe from any thread. */
    fun dismissNow(reason: String) {
        val work = Runnable {
            waiting.clear()
            removeOnMain(reason)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) work.run() else mainHandler.post(work)
    }

    fun cancelWaiting(key: String) {
        if (waiting.removeAll { it.content.notificationKey == key }) {
            Log.i(TAG, "Cancelled queued notification")
        }
    }

    private fun enqueue(item: Waiting) {
        val key = item.content.notificationKey
        val index = waiting.indexOfFirst { key != null && it.content.notificationKey == key }
        if (index >= 0) {
            val merged = item.content.copy(count = waiting[index].content.count + 1)
            waiting[index] = Waiting(item.context, item.displayId, merged)
            Log.i(TAG, "Grouped waiting notifications: ${merged.count}")
            return
        }
        waiting.addLast(item)
        while (waiting.size > MAX_WAITING) waiting.removeFirst()
        Log.i(TAG, "Toast queued (${waiting.size} waiting)")
        // The visible toast now only needs to stay long enough to be read. A toast that is
        // being answered keeps its place; the queue moves on when the reply is done.
        if (!leaving && !replyOpen) {
            val hold = visibleContent?.let { holdFor(it, othersWaiting = true) } ?: ToastTiming.QUEUED_HOLD_MS
            val remaining = shownAt + SLIDE_IN_MS + hold - SystemClock.uptimeMillis()
            mainHandler.removeCallbacks(hideRunnable)
            mainHandler.postDelayed(hideRunnable, remaining.coerceAtLeast(0))
        }
    }

    private fun showNextWaiting() {
        while (waiting.isNotEmpty() && expired(waiting.first().content.timestamp, System.currentTimeMillis())) {
            waiting.removeFirst()
        }
        val next = waiting.removeFirstOrNull() ?: return
        showOnMain(next.context, next.displayId, next.content, queue = false, keepWaiting = true)
    }

    fun describeDisplays(context: Context): List<String> {
        val dm = context.getSystemService(DisplayManager::class.java)
        return dm.displays.map { describe(it) }
    }

    fun displays(context: Context): Array<Display> =
        context.getSystemService(DisplayManager::class.java).displays

    /**
     * Human name of a screen. On a two-screen handheld the default display is the top screen
     * and the other one the bottom screen (verified on the AYN Thor: id 0 top, id 4 bottom).
     * Any other layout falls back to the display id.
     */
    fun screenLabel(context: Context, display: Display): String =
        if (displays(context).size == 2) {
            if (display.displayId == Display.DEFAULT_DISPLAY) "TOP SCREEN" else "BOTTOM SCREEN"
        } else {
            "SCREEN ${display.displayId}"
        }

    private fun describe(d: Display): String {
        val mode = d.mode
        return "id=${d.displayId} name=\"${d.name}\" ${mode.physicalWidth}x${mode.physicalHeight} " +
            "rotation=${d.rotation} state=${d.state} flags=0x${Integer.toHexString(d.flags)}" +
            (if (d.displayId == Display.DEFAULT_DISPLAY) " [default]" else "")
    }

    private fun showOnMain(
        appContext: Context,
        requestedDisplayId: Int,
        content: ToastContent,
        queue: Boolean,
        keepWaiting: Boolean = false,
    ) {
        val allowed = Settings.canDrawOverlays(appContext)
        Log.i(TAG, "Show requested. Overlay permission granted=$allowed")
        if (!allowed) {
            Log.w(TAG, "Overlay permission missing - open the app and grant \"Display over other apps\"")
            return
        }
        remember(content)
        // Another message in the conversation that is being answered: show it there.
        val openKey = replyTarget?.key
        if (queue && replyOpen && !leaving && openKey != null && content.reply?.key == openKey) {
            replyTarget = content.reply
            replyPanel?.setHistory(content.history)
            NotificationRelayService.markRead(appContext, openKey)
            restartReplyIdle()
            Log.i(TAG, "Reply view updated with a new message (${content.history.size} lines)")
            return
        }
        val visible = visibleContent
        if (queue && root != null && !leaving && !replyOpen && visible != null &&
            content.notificationKey != null && content.notificationKey == visible.notificationKey
        ) {
            val merged = content.copy(count = visible.count + 1)
            Log.i(TAG, "Grouped visible notifications: ${merged.count}")
            showOnMain(appContext, requestedDisplayId, merged, queue = false, keepWaiting = true)
            return
        }
        if (queue && root != null) {
            enqueue(Waiting(appContext, requestedDisplayId, content))
            return
        }
        // A test trigger takes over the screen: nothing else stays lined up behind it.
        if (!queue && !keepWaiting) waiting.clear()

        try {
            val dm = appContext.getSystemService(DisplayManager::class.java)
            val all = dm.displays
            Log.i(TAG, "Available displays (${all.size}):")
            all.forEach { Log.i(TAG, "  ${describe(it)}") }

            val targetId = if (requestedDisplayId == DISPLAY_AUTO) {
                when (ToastScreen.load(appContext)) {
                    ToastScreen.TOP -> Display.DEFAULT_DISPLAY
                    // The lower screen is the display that is not the default one. Without it
                    // (one-screen device) the toast falls back to the default display.
                    ToastScreen.BOTTOM ->
                        dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }?.displayId
                            ?: Display.DEFAULT_DISPLAY
                }
            } else {
                requestedDisplayId
            }
            val display = dm.getDisplay(targetId)
            if (display == null) {
                Log.e(TAG, "Display id=$targetId not found; not showing overlay")
                return
            }
            Log.i(
                TAG,
                "Selected display: ${describe(display)} " +
                    (if (requestedDisplayId == DISPLAY_AUTO) "(PLACE setting ${ToastScreen.load(appContext)})" else "(override)")
            )

            // Replace, never stack.
            removeOnMain("replaced by new trigger")
            attach(appContext, display, content)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show overlay", e)
            removeOnMain("error cleanup")
        }
    }

    private fun attach(appContext: Context, display: Display, content: ToastContent) {
        // A context bound to the target display gives the right WindowManager, density and metrics.
        val windowContext: Context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            appContext.createWindowContext(
                display, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null
            )
        } else {
            appContext.createDisplayContext(display)
        }
        val wm = windowContext.getSystemService(WindowManager::class.java)

        val displayWidthPx: Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.width()
        } else {
            windowContext.resources.displayMetrics.widthPixels
        }

        val margin = dp(windowContext, 12f)
        // Long messages get a wider card, so they need fewer lines.
        val wantedWidth = if (content.message.length > LONG_MESSAGE_CHARS) 400f else 280f
        val cardWidth =
            min(dp(windowContext, wantedWidth), displayWidthPx - 2 * margin).coerceAtLeast(1)
        // The window is card + right margin wide and sits flush against the right edge,
        // so the card can slide in from beyond the screen edge while staying inside its window.
        val windowWidth = cardWidth + margin

        val style = ToastStyle.load(appContext)
        val solid = ToastStyle.isSolid(appContext)
        val swipe = ToastStyle.isSwipeEnabled(appContext)
        val corner = ToastCorner.load(appContext)
        // +1: the toast lives at the right edge and enters / leaves to the right; -1: left.
        val side = if (corner.left) -1 else 1
        edgeSide = side
        val theme = ToastTheme.load(appContext)
        // The card sits in a column so the reply panel can open under it. The column is what
        // slides and gets dragged.
        val cardView = LinearLayout(windowContext).apply {
            orientation = LinearLayout.VERTICAL
            tag = style
            addView(
                buildCard(windowContext, style, content, theme),
                LinearLayout.LayoutParams(cardWidth, WRAP).apply {
                    // When the column widens for the reply panel the card stays at the edge.
                    gravity = if (corner.left) Gravity.LEFT else Gravity.RIGHT
                }
            )
        }
        val container = ToastRoot(windowContext).apply {
            clipChildren = true
            addView(
                cardView,
                FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                    // The card hugs the inner side; the spare margin faces the screen edge.
                    gravity = (if (corner.left) Gravity.RIGHT else Gravity.LEFT) or
                        (if (corner.top) Gravity.TOP else Gravity.BOTTOM)
                }
            )
        }
        // A fully opaque toast, a swipeable toast and one that can be answered all need a
        // window that takes touches.
        val canReply = content.reply != null
        val touchable = solid || swipe || canReply

        val params = WindowManager.LayoutParams(
            windowWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Never takes focus. By default it is also untouchable, so input goes straight
            // through to the game. Android 12+ clamps the alpha of such pass-through overlays
            // to its obscuring-opacity limit (observed on the Thor: a requested 1.0 came back
            // as 0.8), so the fully opaque option has to accept touches instead: taps on the
            // toast are swallowed while it is visible.
            if (touchable) {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            },
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = (if (corner.top) Gravity.TOP else Gravity.BOTTOM) or
                (if (corner.left) Gravity.LEFT else Gravity.RIGHT)
            x = 0
            y = margin
            title = "HandheldNotifyToast"
            windowAnimations = 0
            // Android 12+ drops touches that would pass through an opaque overlay from another
            // app ("untrusted touch occlusion"). Staying at or below the system's maximum
            // obscuring opacity (0.8 by default) lets touches reach the game under the toast.
            if (!touchable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alpha = appContext.getSystemService(InputManager::class.java)
                    .maximumObscuringOpacityForTouch
            } else if (!solid) {
                // Touchable, but the user picked the see-through look.
                alpha = SEE_THROUGH_ALPHA
            }
            // Default inset handling keeps the window clear of *visible* system bars; in an
            // immersive game the bars are hidden and the toast sits 12 dp from the screen edge.
        }

        if (touchable) {
            installTouch(container, cardView, side, swipe) {
                if (canReply && !replyOpen) {
                    openReply(appContext, style, theme, content)
                }
            }
        }
        wm.addView(container, params)
        windowManager = wm
        root = container
        card = cardView
        attachedDisplayId = display.displayId
        Log.i(
            TAG,
            "Overlay attached on display ${display.displayId} style=$style theme=$theme solid=$solid corner=$corner swipe=$swipe reply=$canReply icon=${ToastIcon.load(appContext)} " +
                "(card ${cardWidth}px wide, display ${displayWidthPx}px wide, margin ${margin}px)"
        )

        cardView.translationX = side * windowWidth.toFloat()
        cardView.alpha = 0f
        cardView.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(SLIDE_IN_MS)
            .setInterpolator(motion(style, DecelerateInterpolator(1.6f)))
            .withLayer()
            .start()

        shownAt = SystemClock.uptimeMillis()
        leaving = false
        visibleContent = content
        val hold = holdFor(content, othersWaiting = waiting.isNotEmpty())
        Log.i(TAG, "Toast will stay ${hold} ms")
        mainHandler.postDelayed(hideRunnable, SLIDE_IN_MS + hold)
    }

    /**
     * Touches on the toast. With [swipe], dragging it toward its screen edge hides it before
     * its time is up; a short drag snaps back and the toast stays a little longer. A plain tap
     * calls [onTap]. Buttons and the field of the reply panel handle their own touches.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun installTouch(
        container: View,
        cardView: View,
        side: Int,
        swipe: Boolean,
        onTap: () -> Unit,
    ) {
        val slop = ViewConfiguration.get(container.context).scaledTouchSlop
        var downX = 0f
        var dragging = false
        container.setOnTouchListener { _, event ->
            if (leaving || root !== container) return@setOnTouchListener true
            // Distance travelled toward the edge; negative means dragged the other way.
            val travelled = (event.rawX - downX) * side
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (swipe && !dragging && travelled > slop) {
                        dragging = true
                        cardView.animate().cancel()
                        mainHandler.removeCallbacks(hideRunnable)
                        mainHandler.removeCallbacks(replyEndRunnable)
                    }
                    if (dragging) {
                        val pull = travelled.coerceAtLeast(0f)
                        cardView.translationX = side * pull
                        cardView.alpha = 1f - 0.6f * (pull / cardView.width).coerceIn(0f, 1f)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                    dragging = false
                    val far = travelled > cardView.width * SWIPE_DISMISS_FRACTION
                    if (far && event.actionMasked == MotionEvent.ACTION_UP) {
                        animateOut("swiped away")
                    } else {
                        cardView.animate().translationX(0f).alpha(1f).setDuration(150).start()
                        if (replyOpen) {
                            mainHandler.postDelayed(replyEndRunnable, REPLY_IDLE_MS)
                        } else {
                            mainHandler.postDelayed(hideRunnable, AFTER_DRAG_HOLD_MS)
                        }
                    }
                } else if (event.actionMasked == MotionEvent.ACTION_UP &&
                    abs(event.rawX - downX) <= slop
                ) {
                    onTap()
                }
            }
            true
        }
    }

    /**
     * The toast was tapped: swap its window for the full-screen reply view. On one screen it
     * stays on the toast's display; in split mode the conversation goes on the top screen and
     * the reply controls, with the keyboard, on the bottom one. The view takes focus, so
     * buttons and keys go to it, not to the game, until it closes.
     */
    private fun openReply(appContext: Context, style: ToastStyle, theme: ToastTheme, content: ToastContent) {
        val target = content.reply ?: return
        val oldContainer = root ?: return
        val oldWm = windowManager ?: return
        if (leaving) return

        val dm = appContext.getSystemService(DisplayManager::class.java)
        val top = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val bottom = dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
        val split = ReplySettings.isSplit(appContext) && top != null && bottom != null
        val mainDisplay = (if (split) top else dm.getDisplay(attachedDisplayId)) ?: return

        fun contextFor(display: Display): Context =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                appContext.createWindowContext(
                    display, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null
                )
            } else {
                appContext.createDisplayContext(display)
            }

        fun widthOf(context: Context): Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds.width()
            } else {
                context.resources.displayMetrics.widthPixels
            }

        mainHandler.removeCallbacks(hideRunnable)
        card?.animate()?.cancel()
        oldWm.removeViewImmediate(oldContainer)

        val mainContext = contextFor(mainDisplay)
        val inputContext = if (split) contextFor(bottom!!) else null
        val panel = ReplyPanel.build(
            context = mainContext,
            inputContext = inputContext,
            style = style,
            theme = theme,
            solid = ReplySettings.isSolid(appContext),
            fill = ReplySettings.isFill(appContext),
            switcher = recent.keys.toList().let { ids ->
                val at = ids.indexOf(conversationId(content))
                if (ids.size < 2 || at < 0) {
                    null
                } else {
                    // At most a handful of faces, the open conversation among them.
                    val first = (at - MAX_FACES / 2).coerceIn(0, (ids.size - MAX_FACES).coerceAtLeast(0))
                    ReplyPanel.Companion.Switcher(
                        items = ids.drop(first).take(MAX_FACES).mapNotNull { id ->
                            val other = recent[id] ?: return@mapNotNull null
                            ReplyPanel.Companion.Switcher.Item(
                                icon = faceFor(mainContext, style, other),
                                name = other.title,
                                current = id == ids[at],
                                onPick = {
                                    if (replyOpen && !leaving) {
                                        removeOnMain("switching conversation")
                                        openConversation(appContext, other, "Switched conversation")
                                    }
                                },
                            )
                        },
                        onPrevious = { switchConversation(appContext, -1) },
                        onNext = { switchConversation(appContext, 1) },
                    )
                }
            },
            content = content,
            icon = iconFor(mainContext, style, theme, content),
            screenWidthPx = widthOf(mainContext),
            inputScreenWidthPx = inputContext?.let { widthOf(it) } ?: 0,
            quickReplies = QuickReplies.load(appContext),
            onSend = { text -> sendReply(appContext, text) },
            onClose = { animateOut("reply closed") },
            onInputTouched = { startTyping() },
            onActivity = { restartReplyIdle() },
        )
        panel.view.tag = style

        fun rootFor(context: Context, child: View) = ToastRoot(context).apply {
            addView(child, FrameLayout.LayoutParams(MATCH, MATCH))
            onBack = { animateOut("reply closed") }
            onTouchSeen = { restartReplyIdle() }
            onScrollStep = { direction ->
                replyPanel?.let { it.scrollHistory(direction * it.scrollStep) }
                restartReplyIdle()
            }
            onScrollAxis = { value -> scrollWithStick(context, value) }
            onSwitch = { direction -> switchConversation(appContext, direction) }
        }

        fun paramsFor(focusable: Boolean, keyboardUp: Boolean) = WindowManager.LayoutParams(
            MATCH,
            MATCH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            title = "HandheldNotifyToast"
            windowAnimations = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                if (keyboardUp) {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                } else {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                }
            // Cover the status and navigation bars too; make room only for the keyboard.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = android.view.WindowInsets.Type.ime()
            }
        }

        // The window with the text field is the one that takes focus and the keyboard.
        val mainRoot = rootFor(mainContext, panel.view)
        if (!split && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            mainRoot.setOnApplyWindowInsetsListener { view, insets ->
                panel.setKeyboardVisible(insets.isVisible(android.view.WindowInsets.Type.ime()))
                view.onApplyWindowInsets(insets)
            }
        }
        val mainWm = mainContext.getSystemService(WindowManager::class.java)
        mainWm.addView(mainRoot, paramsFor(focusable = !split, keyboardUp = false))
        root = mainRoot
        card = panel.view
        windowManager = mainWm
        attachedDisplayId = mainDisplay.displayId
        if (split) {
            val inputRoot = rootFor(inputContext!!, panel.inputScreen!!)
            val inputWm = inputContext.getSystemService(WindowManager::class.java)
            inputWm.addView(inputRoot, paramsFor(focusable = true, keyboardUp = true))
            extraRoot = inputRoot
            extraWindowManager = inputWm
        }

        replyPanel = panel
        replyTarget = target
        replyOpen = true
        openConversationId = conversationId(content)
        // Shown in full here, so it no longer needs to sit in the notification bar.
        target.key?.let { NotificationRelayService.markRead(appContext, it) }
        replyEndReason = "reply idle"
        listOfNotNull(panel.view, panel.inputScreen).forEach {
            it.alpha = 0f
            it.animate().alpha(1f).setDuration(REPLY_FADE_MS).start()
        }
        restartReplyIdle()
        Log.i(
            TAG,
            "Reply view opened (" +
                (if (split) "split: messages on display ${mainDisplay.displayId}, keyboard on display ${bottom!!.displayId}"
                else "one screen, display ${mainDisplay.displayId}") +
                ", history ${content.history.size} lines)"
        )
        // With a screen of its own the keyboard opens straight away.
        if (split) {
            startTyping()
            // The keyboard only opens on the screen the system considers in use, and that
            // changes with a touch. With the shortcut service on, it taps an empty spot of
            // the reply window on the lower screen; without it the user taps the field.
            val inputRoot = extraRoot
            val bounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                inputContext?.getSystemService(WindowManager::class.java)?.currentWindowMetrics?.bounds
            } else {
                null
            }
            if (inputRoot != null && bounds != null) {
                mainHandler.postDelayed({
                    if (extraRoot === inputRoot && !leaving) {
                        val tapped = ShortcutService.tapScreen(
                            bottom!!.displayId, bounds.width() / 2f, bounds.height() / 5f
                        ) { mainHandler.post { if (extraRoot === inputRoot) startTyping() } }
                        Log.i(TAG, "Lower screen tapped for the keyboard: $tapped")
                    }
                }, 120)
            }
        }
    }

    /** How far the stick is pushed; 0 = not scrolling. Main thread only. */
    private var stickValue = 0f
    private var stickStepPx = 0
    private val stickRunnable = object : Runnable {
        override fun run() {
            val panel = replyPanel
            if (panel == null || !replyOpen || leaving || stickValue == 0f) {
                stickValue = 0f
                return
            }
            panel.scrollHistory((stickValue * stickStepPx).toInt())
            restartReplyIdle()
            mainHandler.postDelayed(this, 16)
        }
    }

    /** The conversation follows a held stick: the further it is pushed, the faster. */
    private fun scrollWithStick(context: Context, value: Float) {
        val wasIdle = stickValue == 0f
        stickValue = if (kotlin.math.abs(value) < STICK_DEADZONE) 0f else value
        stickStepPx = dp(context, 14f)
        if (wasIdle && stickValue != 0f) mainHandler.post(stickRunnable)
    }

    private fun restartReplyIdle() {
        if (!replyOpen || leaving) return
        mainHandler.removeCallbacks(replyEndRunnable)
        mainHandler.postDelayed(replyEndRunnable, REPLY_IDLE_MS)
    }

    /** Opens the keyboard on the reply field (it was touched, or split mode just opened). */
    private fun startTyping() {
        val input = replyPanel?.input ?: return
        val imm = input.context.getSystemService(InputMethodManager::class.java)
        input.requestFocus()
        // The keyboard can only be asked for once the window really has focus.
        var tries = 0
        val ask = object : Runnable {
            override fun run() {
                if (replyPanel?.input !== input) return
                // Keep asking until the keyboard is really up: right after the window
                // appears (above all on the second screen) an early request can be dropped.
                val up = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    input.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true
                if (up) return
                if (input.hasWindowFocus()) imm.showSoftInput(input, 0)
                if (++tries < 25) mainHandler.postDelayed(this, 80)
            }
        }
        mainHandler.post(ask)
        restartReplyIdle()
    }

    /** The app-coloured header tint of the modern look, shared with the reply view. */
    internal fun headerColor(context: Context, content: ToastContent, darkCard: Boolean): Int? =
        appColor(context, content.iconPackage)?.let { readableOn(it, darkCard) }

    /** The toast's picture, prepared the way the card of this style shows it. */
    /** The picture of the person in a conversation, if its notification carried one. */
    private fun faceFor(context: Context, style: ToastStyle, content: ToastContent): Drawable? {
        val picture = try {
            content.senderIcon?.loadDrawable(context)
        } catch (e: Exception) {
            null
        } ?: return null
        return if (style == ToastStyle.RETRO) pixelate(context.resources, picture, 16) else picture
    }

    private fun iconFor(
        context: Context,
        style: ToastStyle,
        theme: ToastTheme,
        content: ToastContent,
    ): Drawable {
        val picture = toastIcon(context, content)
        return when (style) {
            ToastStyle.MODERN -> picture ?: if (theme == ToastTheme.DARK) {
                ChatIconDrawable(COLOR_ACCENT, COLOR_BACKGROUND)
            } else {
                ChatIconDrawable(0xFF4054D6.toInt(), 0xFFF5F7FB.toInt())
            }
            ToastStyle.RETRO -> if (picture != null) {
                pixelate(context.resources, picture, 16)
            } else {
                SpriteDrawable(
                    SpriteDrawable.SPEECH_BUBBLE, (dp(context, 40f) / 16).coerceAtLeast(1), Palette.SKY
                )
            }
        }
    }

    private const val OFFLINE_NOTICE_MS = 3500L

    /** The reply that was last held back for lack of a connection. */
    private var offlineText: String? = null

    /** True when the device has a network that Android has checked to reach the internet. */
    private fun isOnline(context: Context): Boolean {
        return try {
            val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = manager.getNetworkCapabilities(manager.activeNetwork ?: return false)
                ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Exception) {
            // Cannot tell: do not stand in the way of a reply.
            true
        }
    }

    private fun sendReply(appContext: Context, raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || leaving) return
        val target = replyTarget ?: return
        val panel = replyPanel ?: return
        // Without a connection the app behind the notification would take the text and
        // never deliver it. Say so and keep the text; the same text sent again goes anyway,
        // for networks that Android wrongly reports as offline.
        if (!isOnline(appContext) && text != offlineText) {
            offlineText = text
            Log.i(TAG, "Reply held back: no connection")
            panel.showNotice("NO CONNECTION - NOT SENT\nSEND AGAIN TO TRY ANYWAY", OFFLINE_NOTICE_MS)
            return
        }
        offlineText = null
        val sent = target.send(appContext, text)
        Log.i(TAG, if (sent) "Reply sent (${text.length} chars)" else "Reply failed")
        if (sent) {
            target.key?.let {
                NotificationRelayService.afterReply(appContext, it)
                ConversationLog.addMine(it, text)
            }
        }
        panel.showStatus(if (sent) "SENT" else "COULD NOT SEND")
        panel.input.context.getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(panel.input.windowToken, 0)
        replyEndReason = if (sent) "reply sent" else "reply failed"
        mainHandler.removeCallbacks(replyEndRunnable)
        mainHandler.postDelayed(replyEndRunnable, if (sent) REPLY_SENT_HOLD_MS else REPLY_FAILED_HOLD_MS)
    }

    private fun animateOut(reason: String = "timeout") {
        val view = card
        val container = root
        if (view == null || container == null) return
        val style = view.tag as? ToastStyle ?: ToastStyle.MODERN
        leaving = true
        extraRoot?.animate()?.alpha(0f)?.setDuration(SLIDE_OUT_MS)?.start()
        view.animate()
            // The full-screen reply view fades; the toast slides back to its edge.
            .translationX(if (replyOpen) 0f else edgeSide * container.width.toFloat())
            .alpha(0f)
            .setDuration(SLIDE_OUT_MS)
            .setInterpolator(motion(style, AccelerateInterpolator(1.4f)))
            .withLayer()
            .withEndAction {
                // Guard against a replacement that happened while animating.
                if (root === container) {
                    removeOnMain(reason)
                    showNextWaiting()
                }
            }
            .start()
    }

    private fun removeOnMain(reason: String) {
        mainHandler.removeCallbacks(hideRunnable)
        mainHandler.removeCallbacks(replyEndRunnable)
        replyOpen = false
        offlineText = null
        replyPanel = null
        stickValue = 0f
        replyTarget = null
        extraRoot?.let { extra ->
            extra.animate().cancel()
            try {
                extraWindowManager?.removeViewImmediate(extra)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to remove the reply controls window", e)
            }
        }
        extraRoot = null
        extraWindowManager = null
        val container = root ?: return
        card?.animate()?.cancel()
        try {
            windowManager?.removeViewImmediate(container)
            Log.i(TAG, "Overlay removed from display $attachedDisplayId ($reason)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to remove overlay window", e)
        } finally {
            root = null
            card = null
            windowManager = null
            attachedDisplayId = DISPLAY_AUTO
        }
    }

    /** The retro toast moves in a few visible steps, like a sprite; the modern one glides. */
    private fun motion(style: ToastStyle, base: TimeInterpolator): TimeInterpolator =
        if (style == ToastStyle.RETRO) {
            TimeInterpolator { t -> ceil(base.getInterpolation(t) * RETRO_STEPS) / RETRO_STEPS }
        } else {
            base
        }

    /**
     * Builds the toast card for [style] with the mock content. Also used by the STYLE page
     * for its previews, so what the picker shows is exactly what appears over the game.
     */
    fun buildCard(
        context: Context,
        style: ToastStyle,
        content: ToastContent = ToastContent.MOCK,
        theme: ToastTheme = ToastTheme.load(context),
    ): View {
        val card = when (style) {
            ToastStyle.MODERN -> buildModernCard(context, content, theme)
            ToastStyle.RETRO -> buildRetroCard(context, content, theme)
        }
        card.tag = style
        return card
    }

    private fun appIcon(context: Context, packageName: String?): Drawable? {
        if (packageName == null) return null
        return try {
            context.packageManager.getApplicationIcon(packageName)
        } catch (e: Exception) {
            null
        }
    }

    private val appColors = HashMap<String, Int?>()

    /**
     * Main colour of an app's icon: the most common hue among its clearly coloured pixels.
     * Null when the icon is missing or has no real colour (grey, black, white).
     */
    private fun appColor(context: Context, packageName: String?): Int? {
        if (packageName == null) return null
        if (appColors.containsKey(packageName)) return appColors[packageName]
        val color = appIcon(context, packageName)?.let { mainColor(it) }
        appColors[packageName] = color
        return color
    }

    /** [color] as text on a dark or light card: bright enough on dark, deep enough on light. */
    private fun readableOn(color: Int, darkCard: Boolean): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        if (darkCard) {
            hsv[2] = hsv[2].coerceAtLeast(0.85f)
            hsv[1] = hsv[1].coerceAtMost(0.65f)
        } else {
            hsv[2] = hsv[2].coerceAtMost(0.6f)
            hsv[1] = hsv[1].coerceAtLeast(0.6f)
        }
        return Color.HSVToColor(hsv)
    }

    private fun mainColor(icon: Drawable): Int? {
        val size = 32
        val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val bounds = icon.copyBounds()
        icon.setBounds(0, 0, size, size)
        icon.draw(android.graphics.Canvas(bitmap))
        icon.bounds = bounds

        val bucketCount = 12
        val counts = IntArray(bucketCount)
        val sums = Array(bucketCount) { LongArray(3) }
        val hsv = FloatArray(3)
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        bitmap.recycle()
        for (pixel in pixels) {
            if (Color.alpha(pixel) < 200) continue
            Color.colorToHSV(pixel, hsv)
            if (hsv[1] < 0.3f || hsv[2] < 0.3f) continue
            val bucket = (hsv[0] / 360f * bucketCount).toInt().coerceIn(0, bucketCount - 1)
            counts[bucket]++
            sums[bucket][0] += Color.red(pixel).toLong()
            sums[bucket][1] += Color.green(pixel).toLong()
            sums[bucket][2] += Color.blue(pixel).toLong()
        }
        val best = counts.indices.maxByOrNull { counts[it] } ?: return null
        val n = counts[best]
        // Ignore a few stray coloured pixels on an otherwise colourless icon.
        if (n < size * size / 20) return null
        return Color.rgb(
            (sums[best][0] / n).toInt(),
            (sums[best][1] / n).toInt(),
            (sums[best][2] / n).toInt()
        )
    }

    /** The picture for this toast per the STYLE page choice; null means the built-in bubble. */
    private fun toastIcon(context: Context, content: ToastContent): Drawable? =
        when (ToastIcon.load(context)) {
            ToastIcon.BUBBLE -> null
            ToastIcon.APP -> appIcon(context, content.iconPackage)
            ToastIcon.SENDER -> {
                val sender = try {
                    content.senderIcon?.loadDrawable(context)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not load the sender picture; using the app icon")
                    null
                }
                sender ?: appIcon(context, content.iconPackage)
            }
        }

    private fun buildRetroCard(context: Context, content: ToastContent, theme: ToastTheme): View {
        val ui = PixelUi(context)
        val dark = theme == ToastTheme.DARK
        val headerColor = if (dark) Palette.GOLD else Palette.ACCENT
        val titleColor = if (dark) Palette.CREAM else Palette.INK
        val messageColor = if (dark) Palette.SKY else Palette.MUTED
        val pad = ui.unit * 2 + dp(context, 8f)

        // The pixel font has no middle dot; fall back to a hyphen instead of a system glyph.
        val hasDot = Paint().apply { typeface = ui.font }.hasGlyph("·")
        val titleText = if (hasDot) content.title else content.title.replace("·", "-")

        fun line(text: String, sizePx: Int, color: Int) = ui.text(text, sizePx, color).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val gap = ui.unit * 2
            addView(line(content.displayHeader, ui.smallPx, headerColor), LinearLayout.LayoutParams(MATCH, WRAP))
            addView(
                line(titleText, ui.bodyPx, titleColor),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap }
            )
            addView(
                line(content.message, ui.bodyPx, messageColor).apply { maxLines = MESSAGE_MAX_LINES },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap }
            )
            if (content.reply != null) {
                addView(
                    line("TAP TO REPLY", ui.smallPx, headerColor),
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap }
                )
            }
        }

        val icon = ImageView(context).apply {
            val cell = (dp(context, 36f) / 16).coerceAtLeast(1)
            val picture = toastIcon(context, content)
            setImageDrawable(
                if (picture != null) {
                    pixelate(context.resources, picture, 16)
                } else {
                    SpriteDrawable(SpriteDrawable.SPEECH_BUBBLE, cell, Palette.SKY)
                }
            )
            layoutParams = LinearLayout.LayoutParams(cell * 16, cell * 16)
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 80f)
            background = ui.box(if (dark) BoxStyle.PANEL_DARK else BoxStyle.PANEL)
            setPadding(pad, pad, pad, pad)
            addView(icon)
            addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = pad })
        }
    }

    private fun buildModernCard(context: Context, content: ToastContent, theme: ToastTheme): View {
        val pad = dp(context, 12f)
        val dark = theme == ToastTheme.DARK
        val colorBackground = if (dark) COLOR_BACKGROUND else 0xFFF5F7FB.toInt()
        val colorBorder = if (dark) COLOR_BORDER else 0xFF8C97AD.toInt()
        val colorAccent = if (dark) COLOR_ACCENT else 0xFF4054D6.toInt()
        val colorTitle = if (dark) Color.WHITE else COLOR_BACKGROUND
        val colorMuted = if (dark) COLOR_MUTED else 0xFF465066.toInt()

        // The side bar and the header take the main colour of the sending app's icon when it
        // has one. The header copy is nudged lighter or darker so it stays readable on the card.
        val appTint = appColor(context, content.iconPackage)
        val colorHeader = appTint?.let { readableOn(it, dark) } ?: colorAccent
        val accent = View(context).apply { setBackgroundColor(appTint ?: colorAccent) }

        val icon = ImageView(context).apply {
            setImageDrawable(
                toastIcon(context, content) ?: ChatIconDrawable(colorAccent, colorBackground)
            )
        }

        fun line(text: String, sizeSp: Float, color: Int, bold: Boolean) = TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }

        val title = line(content.displayHeader, 11f, colorHeader, bold = true).apply { letterSpacing = 0.12f }
        val sender = line(content.title, 14f, colorTitle, bold = true)
        val message = line(content.message, 13f, colorMuted, bold = false).apply {
            maxLines = MESSAGE_MAX_LINES
            setLineSpacing(dp(context, 3f).toFloat(), 1f)
        }

        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            val gap = dp(context, 4f)
            addView(title, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(sender, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap })
            addView(message, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap })
            if (content.reply != null) {
                addView(
                    line("TAP TO REPLY", 10f, colorMuted, bold = true).apply { letterSpacing = 0.12f },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap + dp(context, 2f) }
                )
            }
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 80f)
            background = GradientDrawable().apply {
                setColor(colorBackground)
                cornerRadius = dp(context, 8f).toFloat()
                setStroke(dp(context, 1f).coerceAtLeast(1), colorBorder)
            }
            // Clip the accent bar to the rounded corners.
            clipToOutline = true

            addView(accent, LinearLayout.LayoutParams(dp(context, 4f), MATCH))
            addView(
                icon,
                LinearLayout.LayoutParams(dp(context, 36f), dp(context, 36f)).apply {
                    marginStart = pad
                    topMargin = pad
                    bottomMargin = pad
                }
            )
            addView(
                texts,
                LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    marginStart = pad
                    marginEnd = pad
                    topMargin = pad
                    bottomMargin = pad
                }
            )
        }
    }

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}

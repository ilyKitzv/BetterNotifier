package com.handheldnotify

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.handheldnotify.ui.BoxColors
import com.handheldnotify.ui.BoxStyle
import com.handheldnotify.ui.CheckerDrawable
import com.handheldnotify.ui.Palette
import com.handheldnotify.ui.PixelUi
import com.handheldnotify.ui.SpriteDrawable
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The reply view a toast turns into when it is tapped: the conversation so far, quick-reply
 * buttons, a text field with a send button, and a close button. Drawn to match the toast's
 * style and theme.
 *
 * One screen: [view] holds everything. Split: [view] holds the conversation and goes on one
 * screen, [inputScreen] holds the reply controls and goes on the other, where the keyboard
 * opens.
 */
internal class ReplyPanel(
    val view: View,
    val inputScreen: View?,
    val input: EditText,
    private val controls: View,
    private val status: TextView,
    private val quickRows: List<View>,
    private val renderHistory: (List<ChatLine>) -> Unit,
    private val scroll: ScrollView,
) {
    /** Moves the conversation by [dy] pixels (negative: towards older messages). */
    fun scrollHistory(dy: Int) = scroll.scrollBy(0, dy)

    /** A comfortable step for one press of a direction button. */
    val scrollStep: Int get() = (scroll.height / 3).coerceAtLeast(1)

    /** Replaces the buttons and the field with one line, e.g. "SENT". */
    fun showStatus(text: String) {
        status.removeCallbacks(endNotice)
        controls.visibility = View.GONE
        status.text = text
        status.visibility = View.VISIBLE
    }

    /** A passing notice in place of the controls; they come back with the typed text kept. */
    fun showNotice(text: String, holdMs: Long) {
        showStatus(text)
        status.removeCallbacks(endNotice)
        status.postDelayed(endNotice, holdMs)
    }

    private val endNotice = Runnable {
        status.visibility = View.GONE
        controls.visibility = View.VISIBLE
    }

    /** Redraws the conversation, e.g. when another message arrives while this is open. */
    fun setHistory(lines: List<ChatLine>) = renderHistory(lines)

    /**
     * On one screen the quick replies and the header step aside while the keyboard is up, so
     * the newest messages keep some room. In split mode the keyboard has a screen of its own.
     */
    fun setKeyboardVisible(visible: Boolean) {
        if (inputScreen != null) return
        quickRows.forEach { it.visibility = if (visible) View.GONE else View.VISIBLE }
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        /** Longest reply the field accepts. */
        const val MAX_REPLY_CHARS = 500

        /** Alpha of the panel when the see-through look is picked. */
        private const val SEE_THROUGH = 0xCC

        /** Pixel arrow for the retro send button. */
        private val SEND_ARROW = listOf(
            "....#...",
            "....##..",
            "#######.",
            "########",
            "#######.",
            "....##..",
            "....#...",
        )

        /**
         * Moving between recent conversations.
         *
         * @param items the conversations to show, in order; exactly one is [Item.current]
         */
        class Switcher(val items: List<Item>, val onPrevious: () -> Unit, val onNext: () -> Unit) {
            /** @param icon the person's picture, or null to draw the first letter of [name] */
            class Item(val icon: Drawable?, val name: String, val current: Boolean, val onPick: () -> Unit)
        }

        /** Look-specific pieces; everything else about the view is shared. */
        private class Skin(
            val backdrop: () -> Drawable,
            val panel: () -> Drawable,
            val pad: Int,
            val gap: Int,
            val divider: Int,
            val header: (String) -> TextView,
            val title: (String) -> TextView,
            /** One message. [showSender]: name it, because the sender changed. */
            val message: (line: ChatLine, showSender: Boolean, maxWidth: Int) -> View,
            val chip: (String) -> TextView,
            val close: () -> TextView,
            val send: () -> TextView,
            val input: () -> EditText,
            val status: () -> TextView,
        )

        /**
         * @param context context of the display [ReplyPanel.view] will be shown on
         * @param inputContext context of the display for the reply controls; null = one screen
         * @param icon the toast's picture, already prepared for this style
         * @param solid false: the game shows through a little (80 %); true: fully opaque
         * @param fill false: a panel in the middle of the screen; true: the whole screen
         * @param switcher shown when there is more than one recent conversation to move between
         * @param onInputTouched the field was touched; time to open the keyboard
         * @param onActivity the user did something; restart the idle timer
         */
        @SuppressLint("ClickableViewAccessibility")
        fun build(
            context: Context,
            inputContext: Context?,
            style: ToastStyle,
            theme: ToastTheme,
            solid: Boolean,
            fill: Boolean,
            switcher: Switcher?,
            content: ToastContent,
            icon: Drawable,
            screenWidthPx: Int,
            inputScreenWidthPx: Int,
            quickReplies: List<String>,
            onSend: (String) -> Unit,
            onClose: () -> Unit,
            onInputTouched: () -> Unit,
            onActivity: () -> Unit,
        ): ReplyPanel {
            fun skinFor(c: Context) = when (style) {
                ToastStyle.MODERN -> modernSkin(c, theme, solid, content, if (fill) 0f else 18f)
                ToastStyle.RETRO -> retroSkin(c, theme, solid)
            }
            val split = inputContext != null
            val skin = skinFor(context)
            val inputCtx = inputContext ?: context
            val inputSkin = if (split) skinFor(inputCtx) else skin

            val density = context.resources.displayMetrics.density
            fun dp(value: Float) = (value * density).roundToInt()
            val outer = if (fill) 0 else dp(16f)
            val widthPx = if (fill) screenWidthPx else min(dp(720f), screenWidthPx - 2 * outer)
            val inputWidthPx = when {
                !split -> widthPx
                fill -> inputScreenWidthPx
                else -> min(dp(720f), inputScreenWidthPx - 2 * outer)
            }

            // ---- who wrote, with the close button at the far end
            val close = skin.close().apply {
                contentDescription = "Close"
                setOnClickListener { onClose() }
            }
            val top = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    ImageView(context).apply { setImageDrawable(icon) },
                    LinearLayout.LayoutParams(dp(40f), dp(40f))
                )
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(skin.header(content.header), LinearLayout.LayoutParams(MATCH, WRAP))
                        addView(
                            skin.title(content.title),
                            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = skin.gap }
                        )
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                        marginStart = skin.pad
                        marginEnd = skin.gap
                    }
                )
                if (switcher != null) {
                    // The recent conversations as a row of faces, this one ringed. L1 / R1
                    // step through them; a tap on a face jumps straight to it.
                    val accent = skin.header("").currentTextColor
                    val face = dp(30f)
                    val ring = dp(2f).coerceAtLeast(1)
                    val cell = face + ring * 4
                    val round = style == ToastStyle.MODERN
                    fun hint(label: String) = skin.header(label).apply { alpha = 0.7f }
                    addView(hint("L1"), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = skin.gap })
                    switcher.items.forEach { item ->
                        val picture = item.icon ?: LetterDrawable(
                            item.name, accent, round,
                            if (style == ToastStyle.RETRO) PixelUi(context).font else null
                        )
                        addView(
                            FrameLayout(context).apply {
                                contentDescription = item.name
                                if (item.current) {
                                    background = GradientDrawable().apply {
                                        shape = if (round) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                                        setColor(Color.TRANSPARENT)
                                        setStroke(ring, accent)
                                    }
                                } else {
                                    setOnClickListener { item.onPick() }
                                }
                                addView(
                                    ImageView(context).apply {
                                        setImageDrawable(picture)
                                        alpha = if (item.current) 1f else 0.45f
                                    },
                                    FrameLayout.LayoutParams(face, face, Gravity.CENTER)
                                )
                            },
                            LinearLayout.LayoutParams(cell, cell).apply { marginEnd = ring }
                        )
                    }
                    addView(
                        hint("R1"),
                        LinearLayout.LayoutParams(WRAP, WRAP).apply {
                            marginStart = skin.gap
                            marginEnd = skin.pad
                        }
                    )
                }
                addView(close, LinearLayout.LayoutParams(WRAP, WRAP))
            }
            val divider = View(context).apply { setBackgroundColor(skin.divider) }

            // ---- the conversation; newest at the bottom, scrolled into view
            val lines = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
            }
            val scroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = true
                isFillViewport = true
                // Stay on the newest message when the keyboard changes the height.
                addOnLayoutChangeListener { view, _, top, _, bottom, _, oldTop, _, oldBottom ->
                    if (bottom - top != oldBottom - oldTop) {
                        view.post { (view as ScrollView).fullScroll(View.FOCUS_DOWN) }
                    }
                }
                addView(lines, FrameLayout.LayoutParams(MATCH, WRAP))
            }
            val bubbleMax = ((widthPx - 2 * skin.pad) * 0.8f).roundToInt()
            val renderHistory: (List<ChatLine>) -> Unit = { history ->
                lines.removeAllViews()
                var previous: ChatLine? = null
                history.forEach { line ->
                    val changed = previous == null || previous!!.mine != line.mine ||
                        previous!!.sender != line.sender
                    lines.addView(
                        skin.message(line, changed, bubbleMax),
                        LinearLayout.LayoutParams(MATCH, WRAP).apply {
                            if (previous != null) topMargin = if (changed) skin.pad else skin.gap
                        }
                    )
                    previous = line
                }
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
            renderHistory(
                content.history.ifEmpty { listOf(ChatLine(null, content.message, false)) }
            )

            // ---- reply controls
            val input = inputSkin.input().apply {
                isSingleLine = true
                filters = arrayOf(InputFilter.LengthFilter(MAX_REPLY_CHARS))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                // No full-screen editor in landscape: the messages must stay visible.
                imeOptions = EditorInfo.IME_ACTION_SEND or
                    EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
                setOnEditorActionListener { _, actionId, event ->
                    // The keyboard's send key, or Enter on a hardware keyboard.
                    val enter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER
                    if (enter && event.action != KeyEvent.ACTION_DOWN) {
                        true
                    } else if (actionId == EditorInfo.IME_ACTION_SEND || enter) {
                        onSend(text.toString())
                        true
                    } else {
                        false
                    }
                }
                setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_UP) onInputTouched()
                    false
                }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                    override fun afterTextChanged(s: Editable?) = onActivity()
                })
            }
            val send = inputSkin.send().apply {
                contentDescription = "Send"
                setOnClickListener { onSend(input.text.toString()) }
            }
            val quickRows = ArrayList<View>()
            val controls = LinearLayout(inputCtx).apply {
                orientation = LinearLayout.VERTICAL
                val inner = inputWidthPx - 2 * inputSkin.pad
                // Quick replies flow into as many rows as they need.
                var row: LinearLayout? = null
                var used = 0
                val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                quickReplies.forEach { reply ->
                    val button = inputSkin.chip(reply).apply {
                        maxWidth = inner
                        setOnClickListener { onSend(reply) }
                    }
                    button.measure(unspecified, unspecified)
                    val width = button.measuredWidth.coerceAtMost(inner)
                    if (row == null || used + inputSkin.gap + width > inner) {
                        row = LinearLayout(inputCtx).apply { orientation = LinearLayout.HORIZONTAL }
                        addView(
                            row,
                            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = inputSkin.gap }
                        )
                        quickRows += row!!
                        used = 0
                    }
                    row!!.addView(
                        button,
                        LinearLayout.LayoutParams(WRAP, WRAP).apply {
                            if (used > 0) marginStart = inputSkin.gap
                        }
                    )
                    used += (if (used > 0) inputSkin.gap else 0) + width
                }
                addView(
                    LinearLayout(inputCtx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(input, LinearLayout.LayoutParams(0, WRAP, 1f))
                        addView(
                            send,
                            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = inputSkin.gap }
                        )
                    },
                    LinearLayout.LayoutParams(MATCH, WRAP)
                )
            }
            val status = inputSkin.status().apply {
                gravity = Gravity.CENTER
                visibility = View.GONE
            }

            // ---- put it on one screen or two
            val dividerHeight = dp(1f).coerceAtLeast(1)
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = skin.panel()
                setPadding(skin.pad, skin.pad, skin.pad, skin.pad)
                addView(top, LinearLayout.LayoutParams(MATCH, WRAP))
                addView(
                    divider,
                    LinearLayout.LayoutParams(MATCH, dividerHeight).apply { topMargin = skin.pad }
                )
                addView(
                    scroll,
                    LinearLayout.LayoutParams(MATCH, if (split || fill) 0 else WRAP, 1f).apply {
                        topMargin = skin.pad
                    }
                )
                if (!split) {
                    addView(controls, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = skin.pad })
                    addView(status, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = skin.pad })
                }
            }
            val view = FrameLayout(context).apply {
                background = skin.backdrop()
                setPadding(0, outer, 0, outer)
                addView(
                    column,
                    FrameLayout.LayoutParams(widthPx, if (split || fill) MATCH else WRAP, Gravity.CENTER)
                )
                if (fill && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    // The system draws a white clock and icons over this window whatever we ask
                    // for, so a light panel gets a dark band behind them.
                    val band = if (theme == ToastTheme.LIGHT) {
                        View(context).apply {
                            setBackgroundColor(
                                if (style == ToastStyle.RETRO) Palette.INK_DARK else 0xFF1B2030.toInt()
                            )
                        }.also { addView(it, FrameLayout.LayoutParams(MATCH, 0, Gravity.TOP)) }
                    } else {
                        null
                    }
                    // Edge to edge: keep the header clear of the status bar while it shows
                    // (in an immersive game it is hidden and nothing is added).
                    setOnApplyWindowInsetsListener { _, insets ->
                        val bar = insets.getInsets(android.view.WindowInsets.Type.statusBars()).top
                        column.setPadding(skin.pad, skin.pad + bar, skin.pad, skin.pad)
                        band?.let {
                            it.layoutParams = it.layoutParams.apply { height = bar }
                        }
                        insets
                    }
                }
            }
            val inputScreen = if (split) {
                FrameLayout(inputCtx).apply {
                    background = inputSkin.backdrop()
                    setPadding(0, outer, 0, outer)
                    addView(
                        LinearLayout(inputCtx).apply {
                            orientation = LinearLayout.VERTICAL
                            background = inputSkin.panel()
                            setPadding(inputSkin.pad, inputSkin.pad, inputSkin.pad, inputSkin.pad)
                            addView(controls, LinearLayout.LayoutParams(MATCH, WRAP))
                            addView(status, LinearLayout.LayoutParams(MATCH, WRAP))
                        },
                        // Sits right above the keyboard.
                        FrameLayout.LayoutParams(
                            inputWidthPx, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                        )
                    )
                }
            } else {
                null
            }
            return ReplyPanel(
                view, inputScreen, input, controls, status, quickRows + top + divider, renderHistory,
                scroll,
            )
        }

        private fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

        private fun modernSkin(
            context: Context,
            theme: ToastTheme,
            solid: Boolean,
            content: ToastContent,
            panelRadiusDp: Float,
        ): Skin {
            val density = context.resources.displayMetrics.density
            fun dp(value: Float) = (value * density).roundToInt()
            val dark = theme == ToastTheme.DARK
            val surface = if (dark) 0xFF10151E.toInt() else 0xFFF5F7FB.toInt()
            val behind = if (dark) 0xFF080B10.toInt() else 0xFFDDE2EB.toInt()
            val border = if (dark) 0xFF3A4558.toInt() else 0xFFB4BDCC.toInt()
            val text = if (dark) Color.WHITE else 0xFF10151E.toInt()
            val muted = if (dark) 0xFFA9B4C8.toInt() else 0xFF465066.toInt()
            val chip = if (dark) 0xFF263042.toInt() else 0xFFE2E7F0.toInt()
            val accent = if (dark) 0xFF788CFB.toInt() else 0xFF4054D6.toInt()
            val onAccent = if (dark) 0xFF10151E.toInt() else Color.WHITE
            // The header follows the sending app's colour, like the toast.
            val headerColor = OverlayController.headerColor(context, content, dark) ?: accent

            fun rounded(fill: Int, radiusDp: Float, stroke: Int? = null, strokeDp: Float = 1f) =
                GradientDrawable().apply {
                    setColor(fill)
                    cornerRadius = dp(radiusDp).toFloat()
                    if (stroke != null) setStroke(dp(strokeDp).coerceAtLeast(1), stroke)
                }

            fun line(value: String, sp: Float, color: Int, bold: Boolean) = TextView(context).apply {
                this.text = value
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
                setTextColor(color)
                if (bold) typeface = Typeface.DEFAULT_BOLD
                includeFontPadding = false
            }

            fun pressable(view: TextView, fill: Int, radiusDp: Float, outline: Int? = null) = view.apply {
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), rounded(border, radiusDp))
                    addState(intArrayOf(android.R.attr.state_focused), rounded(fill, radiusDp, text, 2f))
                    addState(intArrayOf(), rounded(fill, radiusDp, outline))
                }
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                defaultFocusHighlightEnabled = false
            }

            return Skin(
                backdrop = { ColorDrawable(if (solid) behind else withAlpha(Color.BLACK, 0x8C)) },
                panel = { rounded(if (solid) surface else withAlpha(surface, SEE_THROUGH), panelRadiusDp, border) },
                pad = dp(16f),
                gap = dp(6f),
                divider = withAlpha(border, 0x99),
                header = { line(it, 12f, headerColor, true).apply { letterSpacing = 0.12f; maxLines = 1 } },
                title = {
                    line(it, 17f, text, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
                },
                message = { chat, showSender, maxWidth ->
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = if (chat.mine) Gravity.END else Gravity.START
                        if (showSender && !chat.mine && chat.sender != null) {
                            addView(
                                line(chat.sender, 12f, muted, true),
                                LinearLayout.LayoutParams(WRAP, WRAP).apply {
                                    marginStart = dp(12f)
                                    bottomMargin = dp(4f)
                                }
                            )
                        }
                        addView(
                            line(chat.text, 15f, if (chat.mine) onAccent else text, false).apply {
                                this.maxWidth = maxWidth
                                setLineSpacing(dp(3f).toFloat(), 1f)
                                setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                                background = rounded(if (chat.mine) accent else chip, 16f)
                            },
                            LinearLayout.LayoutParams(WRAP, WRAP)
                        )
                    }
                },
                chip = { label ->
                    pressable(line(label, 13f, text, false), chip, 20f, withAlpha(accent, 0x99)).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        minimumHeight = dp(40f)
                        setPadding(dp(16f), 0, dp(16f), 0)
                    }
                },
                close = {
                    pressable(line("✕", 15f, muted, false), withAlpha(chip, 0x00), 20f).apply {
                        minimumHeight = dp(40f)
                        minimumWidth = dp(40f)
                    }
                },
                send = {
                    pressable(line("", 13f, onAccent, true), accent, 22f).apply {
                        minimumHeight = dp(44f)
                        minimumWidth = dp(44f)
                        val inset = (dp(44f) - dp(22f)) / 2
                        setPadding(inset, 0, inset, 0)
                        setCompoundDrawablesWithIntrinsicBounds(PlaneDrawable(onAccent, dp(22f)), null, null, null)
                    }
                },
                input = {
                    EditText(context).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setTextColor(text)
                        setHintTextColor(muted)
                        hint = "Reply"
                        includeFontPadding = false
                        minimumHeight = dp(44f)
                        setPadding(dp(18f), 0, dp(18f), 0)
                        background = StateListDrawable().apply {
                            addState(intArrayOf(android.R.attr.state_focused), rounded(chip, 22f, accent, 2f))
                            addState(intArrayOf(), rounded(chip, 22f, border))
                        }
                        defaultFocusHighlightEnabled = false
                    }
                },
                status = {
                    line("", 13f, text, true).apply {
                        letterSpacing = 0.12f
                        minimumHeight = dp(44f)
                    }
                },
            )
        }

        private fun retroSkin(context: Context, theme: ToastTheme, solid: Boolean): Skin {
            val ui = PixelUi(context)
            val dark = theme == ToastTheme.DARK
            val hasDot = Paint().apply { typeface = ui.font }.hasGlyph("·")
            fun clean(value: String) = if (hasDot) value else value.replace("·", "-")
            val textColor = if (dark) Palette.CREAM else Palette.INK
            val nameColor = if (dark) Palette.GOLD else Palette.ACCENT
            val mineColor = if (dark) Palette.SKY else Palette.GOOD
            val panelColors = if (dark) {
                BoxColors(Palette.INK, Palette.CREAM, Palette.INK_LIGHT, Palette.INK_DARK)
            } else {
                BoxColors(Palette.CREAM, Palette.INK, Palette.CREAM_LIGHT, Palette.CREAM_SHADE)
            }
            val mineBubble = BoxColors(Palette.SKY, Palette.INK_DARK, Palette.SKY_LIGHT, Palette.SKY_SHADE)
            val theirBubble = if (dark) {
                BoxColors(Palette.INK_LIGHT, Palette.INK_DARK, Palette.MUTED, Palette.INK_LIGHT)
            } else {
                BoxColors(Palette.CREAM_LIGHT, Palette.INK, Palette.CREAM_LIGHT, Palette.CREAM_SHADE)
            }
            return Skin(
                backdrop = {
                    if (solid) CheckerDrawable(ui.unit * 8) else ColorDrawable(withAlpha(Palette.INK_DARK, 0x8C))
                },
                panel = {
                    // See-through: only the fill lets the game show; the frame stays solid.
                    ui.box(
                        BoxStyle(
                            if (solid) panelColors else panelColors.copy(fill = withAlpha(panelColors.fill, SEE_THROUGH))
                        )
                    )
                },
                pad = ui.unit * 4,
                gap = ui.unit,
                divider = if (dark) Palette.INK_LIGHT else Palette.CREAM_SHADE,
                header = { ui.text(it, ui.smallPx, nameColor).apply { maxLines = 1 } },
                title = {
                    ui.text(clean(it), color = textColor).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                },
                message = { chat, showSender, maxWidthPx ->
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        // Like a chat: their lines on the left, yours on the right.
                        gravity = if (chat.mine) Gravity.END else Gravity.START
                        val name = if (chat.mine) "YOU" else chat.sender?.let { clean(it) }
                        if (showSender && name != null) {
                            addView(
                                ui.text(name, ui.smallPx, if (chat.mine) mineColor else nameColor),
                                LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = ui.unit }
                            )
                        }
                        addView(
                            ui.text(chat.text, color = if (chat.mine) Palette.INK else textColor).apply {
                                maxWidth = maxWidthPx
                                background = ui.box(BoxStyle(if (chat.mine) mineBubble else theirBubble))
                                setPadding(ui.unit * 4, ui.unit * 3, ui.unit * 4, ui.unit * 3)
                            },
                            LinearLayout.LayoutParams(WRAP, WRAP)
                        )
                    }
                },
                chip = { label ->
                    ui.button(label, BoxStyle.TAB) {}.apply {
                        minimumHeight = ui.dp(40f)
                        setPadding(ui.unit * 3, ui.unit * 2, ui.unit * 3, ui.unit * 2)
                    }
                },
                close = {
                    ui.button("X", BoxStyle.TAB) {}.apply {
                        minimumHeight = ui.dp(40f)
                        setPadding(ui.unit * 3, ui.unit * 2, ui.unit * 3, ui.unit * 2)
                    }
                },
                send = {
                    ui.button("", BoxStyle.BUTTON) {}.apply {
                        minimumHeight = ui.dp(40f)
                        setPadding(ui.unit * 3, ui.unit * 2, ui.unit * 3, ui.unit * 2)
                        setCompoundDrawablesWithIntrinsicBounds(
                            SpriteDrawable(SEND_ARROW, ui.unit, Palette.INK), null, null, null
                        )
                    }
                },
                input = {
                    EditText(context).apply {
                        typeface = ui.font
                        setTextSize(TypedValue.COMPLEX_UNIT_PX, ui.bodyPx.toFloat())
                        setTextColor(Palette.INK)
                        setHintTextColor(Palette.CREAM_SHADE)
                        hint = "REPLY"
                        includeFontPadding = false
                        minimumHeight = ui.dp(40f)
                        setPadding(ui.unit * 3, 0, ui.unit * 3, 0)
                        background = ui.box(BoxStyle.FIELD)
                        defaultFocusHighlightEnabled = false
                    }
                },
                status = { ui.text("", color = textColor).apply { minimumHeight = ui.dp(40f) } },
            )
        }
    }
}

/** Paper-plane "send" glyph for the modern send button. */
private class PlaneDrawable(color: Int, private val size: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val path = Path()

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size

    override fun draw(canvas: Canvas) {
        // Drawn on a 24-unit grid, scaled to the bounds.
        val k = bounds.width() / 24f
        fun x(v: Float) = bounds.left + v * k
        fun y(v: Float) = bounds.top + v * k
        path.rewind()
        path.moveTo(x(2f), y(21f))
        path.lineTo(x(23f), y(12f))
        path.lineTo(x(2f), y(3f))
        path.lineTo(x(2f), y(10f))
        path.lineTo(x(17f), y(12f))
        path.lineTo(x(2f), y(14f))
        path.close()
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A stand-in face: the first letter of a name on a coloured disc (or square, for retro). */
private class LetterDrawable(
    name: String,
    private val color: Int,
    private val round: Boolean,
    typeface: android.graphics.Typeface?,
) : Drawable() {
    private val letter = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@LetterDrawable.color }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // Dark letter on a light disc, light letter on a dark one.
        val c = this@LetterDrawable.color
        val bright = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        color = if (bright > 150) 0xFF10151E.toInt() else Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = typeface == null
        if (typeface != null) this.typeface = typeface
    }

    override fun draw(canvas: android.graphics.Canvas) {
        val b = bounds
        if (round) {
            canvas.drawOval(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), fill)
        } else {
            canvas.drawRect(b, fill)
        }
        text.textSize = b.height() * 0.5f
        val baseline = b.exactCenterY() - (text.descent() + text.ascent()) / 2f
        canvas.drawText(letter, b.exactCenterX(), baseline, text)
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        text.alpha = alpha
    }

    override fun setColorFilter(filter: android.graphics.ColorFilter?) {
        fill.colorFilter = filter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

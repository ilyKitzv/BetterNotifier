package com.handheldnotify.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.TextView
import com.handheldnotify.R
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Sizes and widget factories for the retro UI.
 *
 * The font is drawn on an 8-pixel grid, so text sizes are snapped to multiples of 8 px to keep
 * every glyph pixel the same size on screen. Sizes still start from sp, so the system font
 * scale is respected.
 */
class PixelUi(private val context: Context) {

    private val metrics = context.resources.displayMetrics

    val font: Typeface = context.resources.getFont(R.font.press_start_2p)

    val bodyPx = snap(10.5f)
    val smallPx = max(16, bodyPx - 8)
    val titlePx = bodyPx + 16

    /** One UI "pixel": two font pixels at body size. Borders and gaps are multiples of it. */
    val unit = bodyPx / 4

    fun dp(value: Float): Int = (value * metrics.density).roundToInt()

    private fun snap(sp: Float): Int {
        val raw = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics)
        return max(16, (raw / 8f).roundToInt() * 8)
    }

    fun box(style: BoxStyle) = PixelBoxDrawable(unit, style)

    fun text(value: CharSequence, sizePx: Int = bodyPx, color: Int = Palette.INK) =
        TextView(context).apply {
            text = value
            typeface = font
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx.toFloat())
            setTextColor(color)
            includeFontPadding = false
            setLineSpacing(sizePx * 0.6f, 1f)
        }

    fun button(label: String, style: BoxStyle = BoxStyle.BUTTON, onClick: (View) -> Unit) =
        text(label).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = box(style)
            minimumHeight = dp(48f)
            minimumWidth = dp(48f)
            setPadding(unit * 4, unit * 2, unit * 4, unit * 2)
            isFocusable = true
            isClickable = true
            // The box drawable is the focus indicator; no translucent system highlight on top.
            defaultFocusHighlightEnabled = false
            setTextColor(
                ColorStateList(
                    arrayOf(
                        intArrayOf(android.R.attr.state_pressed),
                        intArrayOf(android.R.attr.state_focused),
                        intArrayOf(android.R.attr.state_selected),
                        intArrayOf()
                    ),
                    intArrayOf(
                        Palette.INK,
                        Palette.INK, Palette.CREAM, Palette.INK
                    )
                )
            )
            setOnClickListener { onClick(it) }
        }

    /** Small dark label, e.g. a shoulder-button hint. */
    fun tag(label: String) = text(label, smallPx, Palette.CREAM).apply {
        gravity = Gravity.CENTER
        background = box(BoxStyle.TAG)
        setPadding(unit * 2, unit * 2, unit * 2, unit * 2)
    }
}

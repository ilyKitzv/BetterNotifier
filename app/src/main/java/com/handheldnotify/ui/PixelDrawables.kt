package com.handheldnotify.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.content.res.Resources

/** Fixed palette of the BetterNotifier setup UI. */
object Palette {
    const val INK = 0xFF1F2A52.toInt()
    const val INK_LIGHT = 0xFF34407A.toInt()
    const val INK_DARK = 0xFF141B3A.toInt()
    const val MUTED = 0xFF5B6488.toInt()

    const val CREAM = 0xFFFBF3DC.toInt()
    const val CREAM_LIGHT = 0xFFFFFFFF.toInt()
    const val CREAM_SHADE = 0xFFE3D5B0.toInt()

    const val SKY = 0xFFBFE3F2.toInt()
    const val SKY_LIGHT = 0xFFE6F6FC.toInt()
    const val SKY_SHADE = 0xFF8CC3DB.toInt()

    const val GOLD = 0xFFFFD866.toInt()
    const val GOLD_LIGHT = 0xFFFFF0B0.toInt()
    const val GOLD_SHADE = 0xFFE0B040.toInt()

    const val ACCENT = 0xFF2F5FD0.toInt()
    const val GOOD = 0xFF1F7A48.toInt()
    const val BAD = 0xFFC23A2E.toInt()

    const val FIELD_A = 0xFF2F7FA8.toInt()
    const val FIELD_B = 0xFF3B93BA.toInt()
}

/** Colours of one box state. A fully transparent colour is not drawn. */
data class BoxColors(val fill: Int, val border: Int, val top: Int, val bottom: Int)

/** Which [BoxColors] a box uses in each view state. */
class BoxStyle(
    val normal: BoxColors,
    val pressed: BoxColors = normal,
    val focused: BoxColors = normal,
    val selected: BoxColors = normal,
) {
    companion object {
        private val NONE = BoxColors(0, 0, 0, 0)
        private val GOLD_BOX =
            BoxColors(Palette.GOLD, Palette.INK, Palette.GOLD_LIGHT, Palette.GOLD_SHADE)
        private val INK_BOX =
            BoxColors(Palette.INK, Palette.INK_DARK, Palette.INK_LIGHT, Palette.INK_DARK)
        private val CREAM_BOX =
            BoxColors(Palette.CREAM, Palette.INK, Palette.CREAM_LIGHT, Palette.CREAM_SHADE)

        val PANEL = BoxStyle(CREAM_BOX)

        /** Night version of [PANEL]: ink window with a cream frame. */
        val PANEL_DARK = BoxStyle(
            BoxColors(Palette.INK, Palette.CREAM, Palette.INK_LIGHT, Palette.INK_DARK)
        )

        val BUTTON = BoxStyle(
            normal = BoxColors(Palette.SKY, Palette.INK, Palette.SKY_LIGHT, Palette.SKY_SHADE),
            pressed = BoxColors(Palette.SKY_SHADE, Palette.INK, Palette.SKY_SHADE, Palette.SKY),
            focused = GOLD_BOX,
        )

        val TAB = BoxStyle(
            normal = CREAM_BOX,
            pressed = BoxColors(Palette.CREAM_SHADE, Palette.INK, Palette.CREAM_SHADE, Palette.CREAM),
            focused = GOLD_BOX,
            selected = INK_BOX,
        )

        val TAG = BoxStyle(INK_BOX)

        /** A text field: white well, gold when focused. */
        val FIELD = BoxStyle(
            normal = BoxColors(Palette.CREAM_LIGHT, Palette.INK, Palette.CREAM_SHADE, Palette.CREAM_LIGHT),
            focused = GOLD_BOX,
        )

        val ROW = BoxStyle(
            normal = NONE,
            pressed = BoxColors(Palette.CREAM_SHADE, 0, Palette.CREAM_SHADE, Palette.CREAM_SHADE),
            focused = GOLD_BOX,
        )
    }
}

/**
 * A window in the style of a handheld RPG menu: a border one "pixel" ([unit]) thick with the
 * four corner pixels cut off, a highlight line under the top edge and a shade line above the
 * bottom edge.
 */
class PixelBoxDrawable(private val unit: Int, private val style: BoxStyle) : Drawable() {

    private val paint = Paint()
    private var colors = style.normal

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val next = when {
            android.R.attr.state_pressed in state -> style.pressed
            android.R.attr.state_focused in state -> style.focused
            android.R.attr.state_selected in state -> style.selected
            else -> style.normal
        }
        if (next == colors) return false
        colors = next
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        val l = bounds.left.toFloat()
        val t = bounds.top.toFloat()
        val r = bounds.right.toFloat()
        val b = bounds.bottom.toFloat()
        val u = unit.toFloat()

        if (Color.alpha(colors.border) != 0) {
            paint.color = colors.border
            canvas.drawRect(l + u, t, r - u, b, paint)
            canvas.drawRect(l, t + u, r, b - u, paint)
        }
        if (Color.alpha(colors.fill) != 0) {
            paint.color = colors.fill
            canvas.drawRect(l + u, t + u, r - u, b - u, paint)
            paint.color = colors.top
            canvas.drawRect(l + u, t + u, r - u, t + 2 * u, paint)
            paint.color = colors.bottom
            canvas.drawRect(l + u, b - 2 * u, r - u, b - u, paint)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Two-tone checkerboard that can drift diagonally via [offset]. */
class CheckerDrawable(private val tile: Int) : Drawable() {

    private val paint = Paint()

    /** Drift in pixels; wraps every two tiles. */
    var offset = 0f
        set(value) {
            field = value
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(Palette.FIELD_A)
        paint.color = Palette.FIELD_B
        val period = tile * 2
        val shift = ((offset % period) + period) % period
        var row = -2
        var y = bounds.top - period + shift
        while (y < bounds.bottom) {
            var x = bounds.left - period + shift + if (row % 2 == 0) 0 else tile
            while (x < bounds.right) {
                canvas.drawRect(x, y, x + tile, y + tile, paint)
                x += period
            }
            y += tile
            row++
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/** Square check box, five [unit]s wide; a filled inner square means checked. */
class CheckBoxDrawable(private val unit: Int) : Drawable() {

    private val paint = Paint()

    var checked = false
        set(value) {
            field = value
            invalidateSelf()
        }

    override fun getIntrinsicWidth() = unit * 5
    override fun getIntrinsicHeight() = unit * 5

    override fun draw(canvas: Canvas) {
        val l = bounds.left.toFloat()
        val t = bounds.top.toFloat()
        val u = unit.toFloat()
        paint.color = Palette.INK
        canvas.drawRect(l, t, l + 5 * u, t + 5 * u, paint)
        paint.color = Palette.CREAM_LIGHT
        canvas.drawRect(l + u, t + u, l + 4 * u, t + 4 * u, paint)
        if (checked) {
            paint.color = Palette.GOOD
            canvas.drawRect(l + 1.5f * u, t + 1.5f * u, l + 3.5f * u, t + 3.5f * u, paint)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * Sprite drawn from text rows, one character per cell: '#' is ink, 'o' is [fill], anything
 * else is transparent.
 */
class SpriteDrawable(
    private val rows: List<String>,
    private val cell: Int,
    private val fill: Int,
) : Drawable() {

    private val paint = Paint()

    override fun getIntrinsicWidth() = rows.maxOf { it.length } * cell
    override fun getIntrinsicHeight() = rows.size * cell

    override fun draw(canvas: Canvas) {
        rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, c ->
                val color = when (c) {
                    '#' -> Palette.INK
                    'o' -> fill
                    else -> return@forEachIndexed
                }
                paint.color = color
                val l = bounds.left + x * cell.toFloat()
                val t = bounds.top + y * cell.toFloat()
                canvas.drawRect(l, t, l + cell, t + cell, paint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        /** Speech bubble with three dots, 16 x 15 cells. */
        val SPEECH_BUBBLE = listOf(
            "..############..",
            ".#oooooooooooo#.",
            "#oooooooooooooo#",
            "#oooooooooooooo#",
            "#oooooooooooooo#",
            "#ooo##o##o##ooo#",
            "#ooo##o##o##ooo#",
            "#oooooooooooooo#",
            "#oooooooooooooo#",
            "#oooooooooooooo#",
            ".#oooooooooooo#.",
            "..##oo########..",
            "...#oo#.........",
            "...#o#..........",
            "...##...........",
        )
    }
}

private fun posterize(channel: Int): Int = ((channel + 25) / 51) * 51

/** Redraws any drawable on a tiny grid and scales it back up unfiltered: instant pixel art. */
fun pixelate(resources: Resources, source: Drawable, grid: Int): Drawable {
    val bitmap = Bitmap.createBitmap(grid, grid, Bitmap.Config.ARGB_8888)
    source.setBounds(0, 0, grid, grid)
    source.draw(Canvas(bitmap))

    // Hard silhouette and a reduced palette, so it reads as sprite art rather than a blur.
    val pixels = IntArray(grid * grid)
    bitmap.getPixels(pixels, 0, grid, 0, 0, grid, grid)
    for (i in pixels.indices) {
        val c = pixels[i]
        pixels[i] = if (Color.alpha(c) < 128) {
            Color.TRANSPARENT
        } else {
            Color.rgb(posterize(Color.red(c)), posterize(Color.green(c)), posterize(Color.blue(c)))
        }
    }
    bitmap.setPixels(pixels, 0, grid, 0, 0, grid, grid)
    return BitmapDrawable(resources, bitmap).apply {
        isFilterBitmap = false
        setAntiAlias(false)
    }
}

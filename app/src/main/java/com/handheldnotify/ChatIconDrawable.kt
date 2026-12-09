package com.handheldnotify

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/** Locally drawn chat bubble: purple bubble with a tail and three dark dots. */
class ChatIconDrawable(
    private val bubbleColor: Int,
    private val dotColor: Int,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())

        // Bubble body
        paint.color = bubbleColor
        rect.set(w * 0.06f, h * 0.12f, w * 0.94f, h * 0.74f)
        val r = h * 0.16f
        canvas.drawRoundRect(rect, r, r, paint)

        // Tail
        path.reset()
        path.moveTo(w * 0.22f, h * 0.70f)
        path.lineTo(w * 0.22f, h * 0.94f)
        path.lineTo(w * 0.46f, h * 0.70f)
        path.close()
        canvas.drawPath(path, paint)

        // Dots
        paint.color = dotColor
        val cy = h * 0.43f
        val dotR = h * 0.065f
        canvas.drawCircle(w * 0.30f, cy, dotR, paint)
        canvas.drawCircle(w * 0.50f, cy, dotR, paint)
        canvas.drawCircle(w * 0.70f, cy, dotR, paint)

        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

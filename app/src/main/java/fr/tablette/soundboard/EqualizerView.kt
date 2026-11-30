package fr.tablette.soundboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

/** Trois barres animées (≈ 20 images/s seulement, pour ménager le CPU de la Fire). */
class EqualizerView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var animating = false

    fun setColor(c: Int) { paint.color = c; invalidate() }

    fun setAnimating(on: Boolean) {
        val changed = animating != on
        animating = on
        if (on || changed) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000.0
        val w = width.toFloat(); val h = height.toFloat()
        val gap = w * 0.18f
        val bw = (w - 2 * gap) / 3f
        for (i in 0 until 3) {
            val phase = if (animating) (sin(t * (7.0 + i * 1.7) + i * 1.9) + 1) / 2 else 0.4
            val bh = (0.25 + 0.75 * phase).toFloat() * h
            val x = i * (bw + gap)
            rect.set(x, h - bh, x + bw, h)
            canvas.drawRoundRect(rect, bw / 2, bw / 2, paint)
        }
        if (animating && isShown) postInvalidateDelayed(50)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animating = false
    }
}

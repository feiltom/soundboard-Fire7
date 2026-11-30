package fr.tablette.soundboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** Barre de progression de 3 dp, dessinée à la main (bien plus légère qu'un ProgressBar). */
class ThinProgressView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var fraction = 0f

    fun setColors(bar: Int, track: Int) {
        barPaint.color = bar; trackPaint.color = track; invalidate()
    }

    fun setProgress(f: Float) {
        val v = f.coerceIn(0f, 1f)
        if (kotlin.math.abs(v - fraction) * width < 0.5f) return // moins d'un pixel : rien à redessiner
        fraction = v; invalidate()
    }

    fun reset() { fraction = 0f; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat(); val r = h / 2
        rect.set(0f, 0f, width.toFloat(), h)
        canvas.drawRoundRect(rect, r, r, trackPaint)
        if (fraction > 0f) {
            rect.right = maxOf(h, width * fraction)
            canvas.drawRoundRect(rect, r, r, barPaint)
        }
    }
}

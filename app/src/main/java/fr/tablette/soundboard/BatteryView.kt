package fr.tablette.soundboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** Petite icône de batterie dessinée à la main : contour, remplissage selon le niveau, éclair en charge. */
class BatteryView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(1.5f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bolt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tip = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private var level = 100
    private var charging = false

    fun setState(level: Int, charging: Boolean, outline: Int, fillColor: Int, boltColor: Int) {
        this.level = level.coerceIn(0, 100)
        this.charging = charging
        stroke.color = outline; tip.color = outline; fill.color = fillColor; bolt.color = boltColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val sw = stroke.strokeWidth
        val tipW = width * 0.08f
        val bodyR = width - tipW - sw / 2
        val r = context.dp(2.5f)
        // Corps
        rect.set(sw / 2, sw / 2, bodyR, height - sw / 2)
        canvas.drawRoundRect(rect, r, r, stroke)
        // Borne
        rect.set(bodyR + sw / 2, height * 0.32f, width.toFloat(), height * 0.68f)
        canvas.drawRoundRect(rect, sw, sw, tip)
        // Niveau
        val pad = sw + context.dp(1f)
        val inner = bodyR - pad - pad
        if (level > 0) {
            rect.set(pad, pad, pad + inner * level / 100f, height - pad)
            canvas.drawRoundRect(rect, r / 2, r / 2, fill)
        }
        // Éclair
        if (charging) {
            val cx = (pad + bodyR - pad) / 2; val h = height.toFloat(); val u = h * 0.12f
            path.reset()
            path.moveTo(cx + u * 0.6f, h * 0.14f)
            path.lineTo(cx - u * 1.6f, h * 0.56f)
            path.lineTo(cx - u * 0.1f, h * 0.56f)
            path.lineTo(cx - u * 0.6f, h * 0.86f)
            path.lineTo(cx + u * 1.6f, h * 0.44f)
            path.lineTo(cx + u * 0.1f, h * 0.44f)
            path.close()
            canvas.drawPath(path, bolt)
        }
    }
}

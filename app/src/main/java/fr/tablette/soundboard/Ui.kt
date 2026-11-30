package fr.tablette.soundboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.View
import android.widget.SeekBar
import androidx.core.content.res.ResourcesCompat

fun Context.dp(v: Float): Float = v * resources.displayMetrics.density
fun Context.dpi(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

/** Couleurs du thème courant, lues une fois depuis les attributs. */
class Palette(ctx: Context) {
    val background: Int
    val tile: Int
    val tileBorder: Int
    val chip: Int
    val bar: Int
    val line: Int
    val text: Int
    val textSecondary: Int
    val accent: Int
    val onAccent: Int
    val tabActiveBg: Int
    val tabActiveText: Int

    init {
        val tv = TypedValue()
        fun c(attr: Int): Int {
            ctx.theme.resolveAttribute(attr, tv, true)
            return tv.data
        }
        background = c(R.attr.sbBackground); tile = c(R.attr.sbTile); tileBorder = c(R.attr.sbTileBorder)
        chip = c(R.attr.sbChip); bar = c(R.attr.sbBar); line = c(R.attr.sbLine)
        text = c(R.attr.sbText); textSecondary = c(R.attr.sbTextSecondary); accent = c(R.attr.sbAccent)
        onAccent = c(R.attr.sbOnAccent); tabActiveBg = c(R.attr.sbTabActiveBg); tabActiveText = c(R.attr.sbTabActiveText)
    }
}

/** Polices embarquées (res/font), chargées une seule fois. */
object Fonts {
    lateinit var display: Typeface; private set      // Space Grotesk Bold : titres, noms des sons
    lateinit var displayMedium: Typeface; private set
    lateinit var regular: Typeface; private set      // Inter
    lateinit var medium: Typeface; private set
    lateinit var semibold: Typeface; private set
    private var ready = false

    fun init(ctx: Context) {
        if (ready) return
        fun load(id: Int, fallback: Typeface) = try { ResourcesCompat.getFont(ctx, id) ?: fallback } catch (_: Exception) { fallback }
        display = load(R.font.space_grotesk_bold, Typeface.DEFAULT_BOLD)
        displayMedium = load(R.font.space_grotesk_medium, Typeface.DEFAULT)
        regular = load(R.font.inter_regular, Typeface.DEFAULT)
        medium = load(R.font.inter_medium, Typeface.DEFAULT)
        semibold = load(R.font.inter_semibold, Typeface.DEFAULT_BOLD)
        ready = true
    }
}

fun roundRect(color: Int, radiusPx: Float, strokeColor: Int = Color.TRANSPARENT, strokePx: Int = 0) =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(color)
        if (strokePx > 0) setStroke(strokePx, strokeColor)
    }

fun oval(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

/** Pilule visuelle plus fine que sa zone tactile (44 dp), avec retour visuel au toucher. */
fun pill(ctx: Context, fill: Int, stroke: Int, rippleColor: Int, insetV: Int = ctx.dpi(4)): Drawable {
    val shape = roundRect(fill, ctx.dp(100f), stroke, if (stroke != Color.TRANSPARENT) ctx.dpi(1) else 0)
    val mask = roundRect(Color.WHITE, ctx.dp(100f))
    return RippleDrawable(
        ColorStateList.valueOf(rippleColor),
        InsetDrawable(shape, 0, insetV, 0, insetV),
        InsetDrawable(mask, 0, insetV, 0, insetV),
    )
}

fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

fun SeekBar.tint(active: Int, track: Int) {
    progressTintList = ColorStateList.valueOf(active)
    thumbTintList = ColorStateList.valueOf(active)
    progressBackgroundTintList = ColorStateList.valueOf(track)
}

/** Change le fond sans perdre le padding de la vue (setBackground le remplace par celui du drawable). */
fun View.setBackgroundKeepPadding(d: Drawable?) {
    val l = paddingLeft; val t = paddingTop; val r = paddingRight; val b = paddingBottom
    background = d
    setPadding(l, t, r, b)
}

fun View.setVisible(v: Boolean) { visibility = if (v) View.VISIBLE else View.GONE }

fun formatDuration(ms: Long): String {
    val total = ((ms + 500) / 1000).coerceAtLeast(0)
    val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** "75 %" avec espace insécable fine, à la française. */
fun percent(v: Int) = "$v %"

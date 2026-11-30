package fr.tablette.soundboard

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class SoundAdapter(
    private val palette: Palette,
    private val engine: AudioEngine,
    private val categoryName: (String) -> String,
    private val onTap: (Sound) -> Unit,
    private val onLongPress: (Sound, View) -> Unit,
    private val onVolumeChanged: (Sound) -> Unit,
    private val onVolumeCommitted: (Sound) -> Unit,
    private val onStartDrag: (Holder) -> Unit,
) : RecyclerView.Adapter<SoundAdapter.Holder>() {

    private val list = ArrayList<Sound>()
    val items: List<Sound> get() = list

    /** Mode déplacement : toucher une tuile la saisit pour la faire glisser (pas de lecture). */
    var moveMode = false
        set(v) {
            if (field == v) return
            field = v
            notifyItemRangeChanged(0, itemCount, PAYLOAD_STATE)
        }

    init { setHasStableIds(true) }

    fun submit(newList: List<Sound>) {
        list.clear()
        list.addAll(newList)
        notifyDataSetChanged()
    }

    fun move(from: Int, to: Int) {
        if (from == to || from !in list.indices || to !in list.indices) return
        list.add(to, list.removeAt(from))
        notifyItemMoved(from, to)
    }

    fun positionOf(id: String) = items.indexOfFirst { it.id == id }

    override fun getItemCount() = items.size
    override fun getItemId(position: Int) = items[position].id.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_sound, parent, false)
        return Holder(v)
    }

    override fun onBindViewHolder(h: Holder, position: Int) = h.bind(items[position])

    override fun onBindViewHolder(h: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_STATE)) h.bindState(items[position]) else h.bind(items[position])
    }

    override fun onViewRecycled(h: Holder) {
        h.eq.setAnimating(false)
    }

    inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
        private val ctx = v.context
        val tile: View = v.findViewById(R.id.tile)
        val hit: FrameLayout = v.findViewById(R.id.hit)
        val progress: ThinProgressView = v.findViewById(R.id.progress)
        private val badge: View = v.findViewById(R.id.badge)
        private val badgeIcon: ImageView = v.findViewById(R.id.badgeIcon)
        private val duration: TextView = v.findViewById(R.id.duration)
        val eq: EqualizerView = v.findViewById(R.id.eq)
        private val name: TextView = v.findViewById(R.id.name)
        private val category: TextView = v.findViewById(R.id.category)
        private val separator: View = v.findViewById(R.id.separator)
        private val volIcon: ImageView = v.findViewById(R.id.volIcon)
        private val volSeek: SeekBar = v.findViewById(R.id.volSeek)
        private val volPct: TextView = v.findViewById(R.id.volPct)

        private val tileBg = GradientDrawable().apply { cornerRadius = ctx.dp(14f) }
        private val badgeBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        private var sound: Sound? = null
        private var lastKey = -1

        init {
            tile.background = tileBg
            badge.background = badgeBg
            // Retour visuel au toucher, limité à la zone de lecture (coins hauts arrondis).
            // NB : pas de View.setForeground, qui n'existe qu'à partir de l'API 23.
            val r = ctx.dp(14f)
            val mask = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            hit.background = RippleDrawable(ColorStateList.valueOf(withAlpha(palette.text, 0x26)), null, mask)
            name.typeface = Fonts.display
            category.typeface = Fonts.regular
            duration.typeface = Fonts.medium
            volPct.typeface = Fonts.medium

            hit.setOnClickListener { if (!moveMode) sound?.let(onTap) }
            hit.setOnLongClickListener { if (!moveMode) sound?.let { onLongPress(it, hit) }; true }
            hit.setOnTouchListener { _, ev ->
                if (moveMode && ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    onStartDrag(this); true
                } else moveMode
            }

            // Le curseur ne fait que régler le volume : jamais de lecture d'ici.
            volSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val s = sound ?: return
                    s.volume = p
                    volPct.text = percent(p)
                    onVolumeChanged(s)
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) { sound?.let(onVolumeCommitted) }
            })
        }

        fun bind(s: Sound) {
            sound = s
            name.text = s.name
            category.text = categoryName(s.categoryId)
            duration.text = formatDuration(s.durationMs)
            volSeek.progress = s.volume
            volPct.text = percent(s.volume)
            hit.contentDescription = "${s.name}, ${categoryName(s.categoryId)}"
            lastKey = -1
            bindState(s)
        }

        fun bindState(s: Sound) {
            val playing = engine.isPlaying(s.id)
            val key = (if (playing) 1 else 0) or (if (moveMode) 2 else 0)
            if (key == lastKey) return
            lastKey = key
            val p = palette
            val fg = if (playing) p.onAccent else p.text
            val fg2 = if (playing) withAlpha(p.onAccent, 0xB3) else p.textSecondary

            tileBg.setColor(if (playing) p.accent else p.tile)
            // En mode déplacement : contour accent épais pour signaler qu'on peut saisir les tuiles.
            if (moveMode) tileBg.setStroke(ctx.dpi(2), if (playing) p.onAccent else p.accent, ctx.dp(8f), ctx.dp(5f))
            else tileBg.setStroke(ctx.dpi(1), if (playing) p.accent else p.tileBorder)
            badgeBg.setColor(if (playing) p.onAccent else p.chip)
            badgeIcon.setImageResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play)
            badgeIcon.setColorFilter(if (playing) p.accent else p.text)
            name.setTextColor(fg)
            category.setTextColor(fg2)
            duration.setTextColor(fg2)
            separator.setBackgroundColor(if (playing) withAlpha(p.onAccent, 0x33) else p.line)
            volIcon.setColorFilter(fg2)
            volPct.setTextColor(fg)
            if (playing) volSeek.tint(p.onAccent, withAlpha(p.onAccent, 0x40))
            else volSeek.tint(p.accent, withAlpha(p.textSecondary, 0x55))

            duration.visibility = if (playing) View.INVISIBLE else View.VISIBLE
            eq.setVisible(playing)
            eq.setColor(p.onAccent)
            eq.setAnimating(playing)
            progress.visibility = if (playing) View.VISIBLE else View.INVISIBLE
            progress.setColors(p.onAccent, withAlpha(p.onAccent, 0x33))
            progress.reset()
            if (playing) progress.setProgress(engine.progress(s.id))
        }

        fun boundId(): String? = sound?.id
    }

    companion object {
        const val PAYLOAD_STATE = "state"
    }
}

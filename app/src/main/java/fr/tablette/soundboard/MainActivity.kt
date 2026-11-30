package fr.tablette.soundboard

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView

class MainActivity : Activity(), AudioEngine.Listener {

    private lateinit var repo: SoundRepository
    private lateinit var engine: AudioEngine
    private lateinit var palette: Palette
    private lateinit var adapter: SoundAdapter

    private lateinit var grid: RecyclerView
    private lateinit var empty: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptyText: TextView
    private lateinit var tabsBox: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var masterPct: TextView
    private lateinit var batteryIcon: BatteryView
    private lateinit var batteryText: TextView
    private lateinit var batteryBox: View

    // ACTION_BATTERY_CHANGED est une diffusion système protégée : pas besoin de drapeau d'export.
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = showBattery(i)
    }

    private lateinit var tabsScroll: View
    private lateinit var itemTouchHelper: ItemTouchHelper

    /** Onglet affiché : id de catégorie, ou null pour « Tous ». */
    private var tabId: String? = null
    private var moveMode = false
    private var importing = 0
    private var shownPlaying: Set<String> = emptySet()

    // ---- Cycle de vie ----------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        val sb = application as SoundboardApp
        repo = sb.repo
        engine = sb.engine
        setTheme(if (repo.lightTheme) R.style.Theme_Soundboard_Light else R.style.Theme_Soundboard_Dark)
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        Fonts.init(this)
        palette = Palette(this)
        tabId = repo.lastTabId

        setupHeader()
        setupGrid()
        setupBottomBar()
        setupInsets()

        refresh()
        repo.load {
            if (isFinishing || isDestroyed) return@load
            engine.preload(repo.sounds)
            if (repo.category(tabId) == null) tabId = null
            rebuildTabs()
            refresh()
        }
    }

    override fun onStart() {
        super.onStart()
        engine.addListener(this)
        engine.resumeFromBackground()
        // Diffusion « collante » : renvoie tout de suite l'état courant, puis chaque changement.
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::showBattery)
        onPlaybackChanged()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    override fun onStop() {
        engine.pauseForBackground()
        engine.removeListener(this)
        unregisterReceiver(batteryReceiver)
        grid.removeCallbacks(progressTick)
        tickerOn = false
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // ---- Plein écran immersif -------------------------------------------

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** Si les barres restent visibles (ou sur un Android récent en bord à bord),
     *  on se décale d'autant : la mise en page tient aussi en 1024×552. */
    private fun setupInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, true)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
    }

    // ---- En-tête ---------------------------------------------------------

    private fun setupHeader() {
        val p = palette
        findViewById<TextView>(R.id.title).typeface = Fonts.display
        findViewById<TextView>(R.id.masterLabel).typeface = Fonts.medium
        masterPct = findViewById(R.id.masterPct)
        masterPct.typeface = Fonts.medium

        tabsBox = findViewById(R.id.tabs)
        tabsScroll = findViewById(R.id.tabsScroll)
        rebuildTabs()

        val master = findViewById<SeekBar>(R.id.masterSeek)
        master.tint(p.accent, withAlpha(p.textSecondary, 0x55))
        master.progress = repo.masterVolume
        masterPct.text = percent(repo.masterVolume)
        engine.setMasterVolume(repo.masterVolume)
        master.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, v: Int, fromUser: Boolean) {
                if (!fromUser) return
                masterPct.text = percent(v)
                engine.setMasterVolume(v)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) { repo.masterVolume = sb.progress }
        })

        val stopAll = findViewById<View>(R.id.stopAll)
        stopAll.setBackgroundKeepPadding(pill(this, Color.TRANSPARENT, p.line, withAlpha(p.text, 0x22)))
        findViewById<ImageView>(R.id.stopAllIcon).setColorFilter(p.text)
        findViewById<TextView>(R.id.stopAllText).typeface = Fonts.medium
        stopAll.setOnClickListener { engine.stopAll() }
    }

    /** (Re)crée les pilules : « Tous », une par catégorie, puis « + » pour en créer une. */
    private fun rebuildTabs() {
        tabsBox.removeAllViews()
        val entries = listOf<Category?>(null) + repo.categories
        entries.forEachIndexed { i, cat ->
            val tv = TextView(this).apply {
                text = cat?.name ?: "Tous"
                tag = cat?.id ?: TAB_ALL
                textSize = 14f
                typeface = Fonts.medium
                gravity = Gravity.CENTER
                setPadding(dpi(16), 0, dpi(16), 0)
                minWidth = dpi(56)
                isClickable = true
                isFocusable = true
                setOnClickListener { selectTab(cat?.id) }
                if (cat != null) setOnLongClickListener { showCategoryMenu(cat, it); true }
            }
            tabsBox.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dpi(44)).apply {
                if (i > 0) marginStart = dpi(6)
            })
        }
        val add = ImageView(this).apply {
            setImageResource(R.drawable.ic_plus)
            setColorFilter(palette.textSecondary)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dpi(13), dpi(13), dpi(13), dpi(13))
            contentDescription = "Nouvelle catégorie"
            setBackgroundKeepPadding(pill(this@MainActivity, Color.TRANSPARENT, palette.line, withAlpha(palette.text, 0x22)))
            isClickable = true
            setOnClickListener { newCategory { selectTab(it.id) } }
        }
        tabsBox.addView(add, LinearLayout.LayoutParams(dpi(44), dpi(44)).apply { marginStart = dpi(6) })
        styleTabs()
    }

    private fun selectTab(id: String?) {
        if (id == tabId) return
        tabId = id
        repo.lastTabId = id
        styleTabs()
        refresh()
        grid.scrollToPosition(0)
    }

    private fun styleTabs() {
        val p = palette
        for (i in 0 until tabsBox.childCount) {
            val tv = tabsBox.getChildAt(i) as? TextView ?: continue
            val active = tv.tag == (tabId ?: TAB_ALL)
            tv.isSelected = active
            tv.setTextColor(if (active) p.tabActiveText else p.text)
            tv.setBackgroundKeepPadding(if (active) pill(this, p.tabActiveBg, Color.TRANSPARENT, withAlpha(p.tabActiveText, 0x22))
            else pill(this, Color.TRANSPARENT, p.line, withAlpha(p.text, 0x22)))
            if (active) tabsScroll.post { tabsScroll.requestRectangleOnScreen(android.graphics.Rect(tv.left, 0, tv.right, tv.height)) }
        }
    }

    private fun currentCategory(): Category? = repo.category(tabId)

    // ---- Catégories ------------------------------------------------------

    private fun showCategoryMenu(c: Category, anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "Renommer")
        menu.menu.add(0, 2, 1, "Supprimer")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> promptText("Renommer la catégorie", c.name, "Renommer", Category.MAX_NAME) { name ->
                    when {
                        repo.isNameTaken(name, except = c) -> { toast("La catégorie « $name » existe déjà"); false }
                        else -> {
                            repo.renameCategory(c, name)
                            rebuildTabs(); refresh()
                            true
                        }
                    }
                }
                2 -> confirmDeleteCategory(c)
            }
            true
        }
        menu.show()
    }

    /** Demande un nom puis crée la catégorie ; [then] reçoit la catégorie créée. */
    private fun newCategory(then: (Category) -> Unit) {
        promptText("Nouvelle catégorie", "", "Créer", Category.MAX_NAME) { name ->
            if (repo.isNameTaken(name)) { toast("La catégorie « $name » existe déjà"); false }
            else {
                val c = repo.addCategory(name)
                rebuildTabs()
                then(c)
                true
            }
        }
    }

    private fun confirmDeleteCategory(c: Category) {
        if (repo.categories.size <= 1) {
            toast("Il faut garder au moins une catégorie")
            return
        }
        val others = repo.categories.filter { it !== c }
        val n = repo.countIn(c)
        if (n == 0) {
            AlertDialog.Builder(this)
                .setTitle("Supprimer « ${c.name} » ?")
                .setMessage("Cette catégorie est vide.")
                .setNegativeButton("Annuler", null)
                .setPositiveButton("Supprimer") { _, _ -> deleteCategory(c, others[0]) }
                .show()
            return
        }
        // Les sons ne sont jamais supprimés avec la catégorie : on choisit où les ranger.
        AlertDialog.Builder(this)
            .setTitle("Supprimer « ${c.name} » : où ranger ${if (n == 1) "son son" else "ses $n sons"} ?")
            .setItems(others.map { it.name }.toTypedArray()) { _, which -> deleteCategory(c, others[which]) }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun deleteCategory(c: Category, moveTo: Category) {
        repo.deleteCategory(c, moveTo)
        if (tabId == c.id) { tabId = null; repo.lastTabId = null }
        rebuildTabs()
        refresh()
    }

    // ---- Grille ----------------------------------------------------------

    private fun setupGrid() {
        grid = findViewById(R.id.grid)
        empty = findViewById(R.id.empty)
        emptyTitle = findViewById(R.id.emptyTitle)
        emptyText = findViewById(R.id.emptyText)
        emptyTitle.typeface = Fonts.display
        emptyText.typeface = Fonts.regular
        findViewById<View>(R.id.emptyBadge).background = oval(palette.chip)
        findViewById<ImageView>(R.id.emptyIcon).setColorFilter(palette.textSecondary)

        adapter = SoundAdapter(
            palette, engine,
            categoryName = { repo.categoryName(it) },
            onTap = { engine.toggle(it) },
            onLongPress = { s, anchor -> showTileMenu(s, anchor) },
            onVolumeChanged = { engine.onSoundVolumeChanged(it) },
            onVolumeCommitted = { repo.save() },
            onStartDrag = { itemTouchHelper.startDrag(it) },
        )
        grid.layoutManager = GridLayoutManager(this, 4)
        grid.adapter = adapter
        grid.itemAnimator = null          // pas d'animations : CPU modeste
        grid.setHasFixedSize(true)
        grid.setItemViewCacheSize(8)
        grid.recycledViewPool.setMaxRecycledViews(0, 16)

        // Glisser-déposer, actif uniquement en mode déplacement (le toucher saisit la tuile).
        itemTouchHelper = ItemTouchHelper(object : ItemTouchHelper.Callback() {
            override fun isLongPressDragEnabled() = false
            override fun isItemViewSwipeEnabled() = false
            override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder) =
                makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0)
            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                adapter.move(from.bindingAdapterPosition, to.bindingAdapterPosition)
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}
            override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, state: Int) {
                super.onSelectedChanged(vh, state)
                if (state == ItemTouchHelper.ACTION_STATE_DRAG && vh != null) {
                    vh.itemView.scaleX = 1.04f; vh.itemView.scaleY = 1.04f; vh.itemView.alpha = 0.92f
                }
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                vh.itemView.scaleX = 1f; vh.itemView.scaleY = 1f; vh.itemView.alpha = 1f
                repo.reorder(adapter.items)   // enregistre le nouvel ordre à chaque dépôt
            }
        })
        itemTouchHelper.attachToRecyclerView(grid)
    }

    // ---- Mode déplacement ------------------------------------------------

    private fun setMoveMode(on: Boolean) {
        if (moveMode == on) return
        moveMode = on
        adapter.moveMode = on
        // Petite animation de réordonnancement seulement pendant ce mode (CPU modeste).
        grid.itemAnimator = if (on) DefaultItemAnimator() else null
        // Retour = quitter le mode déplacement (onBackPressed sur Fire OS 5, rappel dédié dès Android 13).
        if (Build.VERSION.SDK_INT >= 33) {
            backToken = if (on) BackApi33.register(this) { setMoveMode(false) }
            else { backToken?.let { BackApi33.unregister(this, it) }; null }
        }
        findViewById<ImageView>(R.id.addIcon).setVisible(!on)
        findViewById<TextView>(R.id.addText).text = if (on) "Terminé" else "Ajouter un son"
        updateStatus()
    }

    private var backToken: Any? = null

    @Deprecated("API plateforme, suffisante ici")
    @Suppress("GestureBackNavigation")
    override fun onBackPressed() {
        if (moveMode) setMoveMode(false)
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun refresh() {
        val cat = currentCategory()
        val list = if (cat == null) ArrayList(repo.sounds) else repo.sounds.filter { it.categoryId == cat.id }
        adapter.submit(list)

        val showEmpty = repo.isLoaded && list.isEmpty()
        empty.setVisible(showEmpty)
        if (showEmpty) {
            if (repo.sounds.isEmpty()) {
                emptyTitle.text = "Aucun son pour l'instant"
                emptyText.text = "Touchez « Ajouter un son » en bas à droite pour importer un fichier mp3, ogg, wav ou m4a."
            } else {
                emptyTitle.text = "Rien dans « ${cat?.name} »"
                emptyText.text = "Ajoutez un son depuis cet onglet, ou changez la catégorie d'un son par un appui long sur sa tuile."
            }
        }
        updateStatus()
    }

    // ---- Lecture ---------------------------------------------------------

    override fun onPlaybackChanged() {
        val now = engine.playingSounds().map { it.id }.toSet()
        for (id in (now - shownPlaying) + (shownPlaying - now)) {
            val pos = adapter.positionOf(id)
            if (pos >= 0) adapter.notifyItemChanged(pos, SoundAdapter.PAYLOAD_STATE)
        }
        shownPlaying = now
        updateStatus()
        if (now.isNotEmpty() && !tickerOn) {
            tickerOn = true
            grid.postDelayed(progressTick, 100)
        }
    }

    private var tickerOn = false
    private val progressTick = object : Runnable {
        override fun run() {
            for (i in 0 until grid.childCount) {
                val h = grid.getChildViewHolder(grid.getChildAt(i)) as SoundAdapter.Holder
                val id = h.boundId() ?: continue
                if (engine.isPlaying(id)) h.progress.setProgress(engine.progress(id))
            }
            if (engine.hasPlayback()) grid.postDelayed(this, 100) else tickerOn = false
        }
    }

    private fun updateStatus() {
        val p = palette
        val playing = engine.playingSounds()
        statusDot.background = oval(if (playing.isNotEmpty()) p.accent else withAlpha(p.textSecondary, 0x80))
        statusText.text = when {
            playing.isNotEmpty() -> SpannableStringBuilder("En lecture : ").apply {
                val start = length
                append(playing.last().name)
                if (playing.size > 1) append(" + ${playing.size - 1} autre${if (playing.size > 2) "s" else ""}")
                setSpan(FontSpan(Fonts.semibold), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            moveMode -> "Faites glisser les tuiles pour les réordonner, puis touchez « Terminé »"
            importing > 0 -> "Import en cours…"
            else -> "Aucun son en lecture — touchez une tuile pour jouer"
        }
        statusText.setTextColor(if (playing.isNotEmpty()) p.text else p.textSecondary)
    }

    // ---- Barre du bas ----------------------------------------------------

    private fun setupBottomBar() {
        val p = palette
        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        statusText.typeface = Fonts.regular
        batteryBox = findViewById(R.id.battery)
        batteryIcon = findViewById(R.id.batteryIcon)
        batteryText = findViewById(R.id.batteryText)
        batteryText.typeface = Fonts.medium

        val add = findViewById<View>(R.id.addSound)
        add.setBackgroundKeepPadding(pill(this, p.accent, Color.TRANSPARENT, withAlpha(p.onAccent, 0x33)))
        findViewById<ImageView>(R.id.addIcon).setColorFilter(p.onAccent)
        findViewById<TextView>(R.id.addText).apply { typeface = Fonts.semibold; setTextColor(p.onAccent) }
        add.setOnClickListener { if (moveMode) setMoveMode(false) else pickSound() }

        findViewById<ImageView>(R.id.settings).apply {
            setColorFilter(p.text)
            setOnClickListener { showSettings() }
        }
    }

    private fun showBattery(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) { batteryBox.setVisible(false); return }
        val pct = (level * 100 / scale).coerceIn(0, 100)
        val charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val p = palette
        val low = pct <= 15 && !charging
        val fillColor = when {
            low -> LOW_BATTERY
            charging -> p.accent
            else -> p.text
        }
        batteryIcon.setState(pct, charging, withAlpha(p.textSecondary, 0xCC), fillColor, p.bar)
        batteryText.text = percent(pct)
        batteryText.setTextColor(if (low) LOW_BATTERY else p.textSecondary)
        batteryBox.contentDescription = "Batterie ${pct} %" + if (charging) ", en charge" else ""
        batteryBox.setVisible(true)
    }

    // ---- Ajout de sons ---------------------------------------------------

    private fun pickSound() {
        // GET_CONTENT : sur Fire OS 5 il ouvre le sélecteur système, qui propose aussi
        // les gestionnaires de fichiers installés. OPEN_DOCUMENT en secours.
        val mimes = arrayOf("audio/*", "application/ogg", "application/x-ogg")
        val get = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_MIME_TYPES, mimes)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        val open = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_MIME_TYPES, mimes)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        for (intent in listOf(get, open)) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_PICK)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        toast("Aucun sélecteur de fichiers disponible sur cet appareil")
    }

    @Deprecated("API plateforme, suffisante ici")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(uris::add) }
        if (uris.isEmpty()) data.data?.let(uris::add)
        if (uris.isEmpty()) return

        importing++
        updateStatus()
        val target = currentCategory() ?: repo.categories.firstOrNull() ?: return
        repo.import(uris, target.id) { added, failed ->
            importing--
            if (isDestroyed) return@import
            engine.preload(added)
            refresh()
            if (added.isNotEmpty()) {
                val last = adapter.positionOf(added.last().id)
                if (last >= 0) grid.smoothScrollToPosition(last)
            }
            val msg = buildString {
                if (added.isNotEmpty()) append(if (added.size == 1) "Son ajouté" else "${added.size} sons ajoutés")
                if (failed > 0) {
                    if (isNotEmpty()) append(" — ")
                    append(if (failed == 1) "1 fichier ignoré" else "$failed fichiers ignorés")
                    append(" (formats acceptés : mp3, ogg, wav, m4a)")
                }
            }
            if (msg.isNotEmpty()) toast(msg)
        }
    }

    // ---- Menu de tuile (appui long) ------------------------------------

    private fun showTileMenu(s: Sound, anchor: View) {
        val menu = PopupMenu(this, anchor, Gravity.CENTER)
        menu.menu.add(0, 4, 0, "Déplacer")
        menu.menu.add(0, 1, 1, "Renommer")
        menu.menu.add(0, 2, 2, "Changer de catégorie")
        menu.menu.add(0, 3, 3, "Supprimer")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                4 -> setMoveMode(true)
                1 -> rename(s)
                2 -> changeCategory(s)
                3 -> confirmDelete(s)
            }
            true
        }
        menu.show()
    }

    private fun rename(s: Sound) {
        promptText("Renommer", s.name, "Renommer", SoundRepository.MAX_NAME) { applyRename(s, it); true }
    }

    /** Boîte de saisie d'un nom. [onOk] reçoit le texte nettoyé ; s'il renvoie false, la boîte reste ouverte. */
    private fun promptText(title: String, initial: String, positive: String, maxLen: Int, onOk: (String) -> Boolean) {
        val input = EditText(this).apply {
            setText(initial)
            setSelectAllOnFocus(true)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(maxLen))
            typeface = Fonts.regular
        }
        val box = LinearLayout(this).apply {
            setPadding(dpi(24), dpi(8), dpi(24), 0)
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setNegativeButton("Annuler", null)
            .setPositiveButton(positive, null)
            .create()
        fun submit() {
            val text = input.text.toString().trim().replace(Regex("\\s+"), " ")
            if (text.isEmpty()) return
            if (onOk(text)) dialog.dismiss()
        }
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        // Bouton branché après show() pour pouvoir garder la boîte ouverte si le nom est refusé.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
        input.requestFocus()
    }

    private fun applyRename(s: Sound, raw: String) {
        val n = raw.trim().replace(Regex("\\s+"), " ")
        if (n.isEmpty() || n == s.name) return
        s.name = n
        repo.save()
        val pos = adapter.positionOf(s.id)
        if (pos >= 0) adapter.notifyItemChanged(pos)
        updateStatus()
    }

    private fun changeCategory(s: Sound) {
        val cats = repo.categories.toList()
        val labels = cats.map { it.name } + "＋ Nouvelle catégorie…"
        AlertDialog.Builder(this)
            .setTitle("Catégorie de « ${s.name} »")
            .setSingleChoiceItems(labels.toTypedArray(), cats.indexOfFirst { it.id == s.categoryId }) { d, which ->
                d.dismiss()
                if (which == cats.size) newCategory { setCategory(s, it) }
                else setCategory(s, cats[which])
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun setCategory(s: Sound, c: Category) {
        if (s.categoryId == c.id) return
        s.categoryId = c.id
        repo.save()
        refresh()
    }

    private fun confirmDelete(s: Sound) {
        AlertDialog.Builder(this)
            .setTitle("Supprimer « ${s.name} » ?")
            .setMessage("Le fichier sera effacé de la tablette.")
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Supprimer") { _, _ ->
                engine.unload(s)
                repo.delete(s)
                refresh()
            }
            .show()
    }

    // ---- Réglages --------------------------------------------------------

    private fun showSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(24), dpi(4), dpi(24), dpi(8))
        }
        var dialog: AlertDialog? = null

        box.addView(switchRow(
            "Sons simultanés",
            "Lancer un son n'arrête pas ceux qui jouent déjà.",
            repo.simultaneous,
        ) { repo.simultaneous = it })

        box.addView(switchRow(
            "Thème clair",
            "Fond clair au lieu du thème sombre.",
            repo.lightTheme,
        ) { checked ->
            if (checked != repo.lightTheme) {
                repo.lightTheme = checked
                dialog?.dismiss()
                grid.post { recreate() }
            }
        })

        box.addView(TextView(this).apply {
            text = "Polices : Space Grotesk et Inter (SIL Open Font License)."
            textSize = 12f
            typeface = Fonts.regular
            setTextColor(palette.textSecondary)
            setPadding(0, dpi(14), 0, 0)
        })

        dialog = AlertDialog.Builder(this)
            .setTitle("Réglages")
            .setView(box)
            .setPositiveButton("Fermer", null)
            .show()
    }

    private fun switchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = title; textSize = 16f; typeface = Fonts.medium
                setTextColor(dialogTextColor(android.R.attr.textColorPrimary))
            })
            addView(TextView(context).apply {
                text = subtitle; textSize = 13f; typeface = Fonts.regular
                setTextColor(dialogTextColor(android.R.attr.textColorSecondary))
            })
        }
        val sw = Switch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dpi(64)
            isClickable = true
            setOnClickListener { sw.toggle() }
            addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dpi(16)
            })
        }
    }

    private fun dialogTextColor(attr: Int): Int =
        if (attr == android.R.attr.textColorPrimary) palette.text else palette.textSecondary

    // ---- Divers ----------------------------------------------------------

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    /** Applique une police précise à une portion de texte (TypefaceSpan(Typeface) n'existe qu'en API 28). */
    private class FontSpan(private val tf: Typeface) : MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) { tp.typeface = tf }
        override fun updateMeasureState(tp: TextPaint) { tp.typeface = tf }
    }

    companion object {
        private const val REQ_PICK = 42
        private const val LOW_BATTERY = 0xFFF2555A.toInt()
        private const val TAB_ALL = "__all__"
    }
}

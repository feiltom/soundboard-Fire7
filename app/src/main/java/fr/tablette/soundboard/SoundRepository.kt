package fr.tablette.soundboard

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Sons et réglages. Les fichiers audio sont copiés dans filesDir/sounds/,
 * la liste (nom, catégorie, volume, ordre) est en JSON dans filesDir/sounds.json,
 * les réglages globaux dans les SharedPreferences.
 *
 * Toutes les E/S passent par un thread unique ; la liste [sounds] n'est lue
 * et modifiée que sur le thread UI.
 */
class SoundRepository(context: Context) {

    private val ctx = context.applicationContext
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "sb-io").apply { priority = Thread.MIN_PRIORITY + 1 } }
    private val main = Handler(Looper.getMainLooper())
    private val soundsDir = File(ctx.filesDir, "sounds")
    private val db = AtomicFile(File(ctx.filesDir, "sounds.json"))
    private val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val sounds = ArrayList<Sound>()
    val categories = ArrayList<Category>()
    var isLoaded = false
        private set
    private val loadCallbacks = ArrayList<() -> Unit>()
    private var loading = false

    // ---- Réglages -------------------------------------------------------

    var masterVolume: Int
        get() = prefs.getInt("master_volume", 100)
        set(v) = prefs.edit().putInt("master_volume", v.coerceIn(0, 100)).apply()

    var simultaneous: Boolean
        get() = prefs.getBoolean("simultaneous", false)
        set(v) = prefs.edit().putBoolean("simultaneous", v).apply()

    var lightTheme: Boolean
        get() = prefs.getBoolean("light_theme", false)
        set(v) = prefs.edit().putBoolean("light_theme", v).apply()

    /** Onglet affiché au dernier lancement : id de catégorie, ou null pour « Tous ». */
    var lastTabId: String?
        get() = prefs.getString("last_tab_id", null)
        set(v) = prefs.edit().putString("last_tab_id", v).apply()

    fun fileOf(s: Sound) = File(soundsDir, s.fileName)

    // ---- Chargement / sauvegarde ---------------------------------------

    /** Charge la liste en arrière-plan puis appelle [onDone] sur le thread UI. */
    fun load(onDone: () -> Unit) {
        if (isLoaded) { onDone(); return }
        loadCallbacks += onDone
        if (loading) return
        loading = true
        io.execute {
            val (cats, list) = readDb()
            main.post {
                categories.clear()
                categories.addAll(cats)
                sounds.clear()
                sounds.addAll(list)
                isLoaded = true
                loading = false
                val cbs = ArrayList(loadCallbacks)
                loadCallbacks.clear()
                cbs.forEach { it() }
            }
        }
    }

    private fun readDb(): Pair<List<Category>, List<Sound>> {
        if (!db.baseFile.exists()) return Category.defaults() to emptyList()
        return try {
            val root = JSONObject(String(db.readFully(), Charsets.UTF_8))
            val cats = ArrayList<Category>()
            root.optJSONArray("categories")?.let { ca ->
                for (i in 0 until ca.length()) {
                    val o = ca.getJSONObject(i)
                    cats += Category(o.getString("id"), o.optString("name", "Catégorie"))
                }
            }
            if (cats.isEmpty()) cats.addAll(Category.defaults())
            val known = cats.map { it.id }.toSet()
            val arr = root.optJSONArray("sounds") ?: JSONArray()
            val out = ArrayList<Sound>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val s = Sound(
                    id = o.getString("id"),
                    fileName = o.getString("file"),
                    name = o.optString("name", "Son"),
                    categoryId = o.optString("category").takeIf { it in known } ?: cats[0].id,
                    volume = o.optInt("volume", 100).coerceIn(0, 100),
                    durationMs = o.optLong("durationMs", 0L),
                    short = o.optBoolean("short", false),
                )
                if (File(soundsDir, s.fileName).exists()) out += s
            }
            cats to out
        } catch (e: Exception) {
            Log.e(TAG, "Lecture de sounds.json impossible", e)
            Category.defaults() to emptyList()
        }
    }

    /** Enregistre la liste (instantané pris sur le thread UI, écriture atomique en arrière-plan). */
    fun save() {
        val arr = JSONArray()
        for (s in sounds) {
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("file", s.fileName)
                put("name", s.name)
                put("category", s.categoryId)
                put("volume", s.volume)
                put("durationMs", s.durationMs)
                put("short", s.short)
            })
        }
        val cats = JSONArray()
        for (c in categories) cats.put(JSONObject().put("id", c.id).put("name", c.name))
        val bytes = JSONObject().put("version", 2).put("categories", cats).put("sounds", arr).toString().toByteArray(Charsets.UTF_8)
        io.execute {
            var out: FileOutputStream? = null
            try {
                out = db.startWrite()
                out.write(bytes)
                db.finishWrite(out)
            } catch (e: Exception) {
                Log.e(TAG, "Écriture de sounds.json impossible", e)
                if (out != null) db.failWrite(out)
            }
        }
    }

    fun delete(s: Sound) {
        sounds.remove(s)
        save()
        val f = fileOf(s)
        io.execute { f.delete() }
    }

    /**
     * Applique un nouvel ordre à un sous-ensemble des sons (ceux d'un onglet) :
     * ils reprennent les emplacements qu'ils occupaient dans la liste globale, dans le nouvel ordre.
     */
    fun reorder(subset: List<Sound>) {
        val ids = subset.map { it.id }.toHashSet()
        val slots = sounds.indices.filter { sounds[it].id in ids }
        if (slots.size != subset.size) return
        slots.forEachIndexed { k, idx -> sounds[idx] = subset[k] }
        save()
    }

    // ---- Catégories -----------------------------------------------------

    fun category(id: String?): Category? = categories.firstOrNull { it.id == id }
    fun categoryName(id: String): String = category(id)?.name ?: ""

    fun isNameTaken(name: String, except: Category? = null) =
        categories.any { it !== except && it.name.equals(name, ignoreCase = true) }

    fun addCategory(name: String): Category {
        val c = Category(UUID.randomUUID().toString().substring(0, 8), name)
        categories += c
        save()
        return c
    }

    fun renameCategory(c: Category, name: String) {
        c.name = name
        save()
    }

    /** Supprime une catégorie ; ses sons passent dans [moveTo]. Il en reste toujours au moins une. */
    fun deleteCategory(c: Category, moveTo: Category) {
        if (categories.size <= 1 || c === moveTo) return
        for (s in sounds) if (s.categoryId == c.id) s.categoryId = moveTo.id
        categories.remove(c)
        save()
    }

    fun countIn(c: Category) = sounds.count { it.categoryId == c.id }

    // ---- Import ---------------------------------------------------------

    /**
     * Copie les fichiers choisis dans le stockage interne (arrière-plan),
     * puis les ajoute en fin de liste. [onDone] reçoit les sons ajoutés et le nombre d'échecs.
     */
    fun import(uris: List<Uri>, categoryId: String, onDone: (List<Sound>, Int) -> Unit) {
        io.execute {
            soundsDir.mkdirs()
            val added = ArrayList<Sound>()
            var failed = 0
            for (uri in uris) {
                val s = try { importOne(uri, categoryId) } catch (e: Exception) {
                    Log.e(TAG, "Import impossible : $uri", e); null
                }
                if (s != null) added += s else failed++
            }
            main.post {
                sounds.addAll(added)
                if (added.isNotEmpty()) save()
                onDone(added, failed)
            }
        }
    }

    private fun importOne(uri: Uri, categoryId: String): Sound? {
        val cr = ctx.contentResolver
        var display: String? = null
        if (uri.scheme == "content") {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) display = c.getString(0)
            }
        }
        if (display.isNullOrBlank()) display = uri.lastPathSegment?.substringAfterLast('/')
        val ext = extensionFor(display, cr.getType(uri)) ?: return null

        val id = UUID.randomUUID().toString()
        val out = File(soundsDir, "$id.$ext")
        val input = cr.openInputStream(uri) ?: return null
        try {
            input.use { i -> FileOutputStream(out).use { o -> i.copyTo(o, 64 * 1024) } }
        } catch (e: Exception) {
            out.delete(); throw e
        }

        val probe = probe(out)
        if (probe == null || probe.durationMs <= 0) {
            out.delete(); return null
        }
        // SoundPool garde le son décodé en PCM 16 bits et refuse au-delà d'≈ 1 Mo.
        val pcmBytes = probe.durationMs / 1000.0 * probe.sampleRate * probe.channels * 2
        val short = pcmBytes <= SOUNDPOOL_MAX_PCM_BYTES

        return Sound(
            id = id,
            fileName = out.name,
            name = cleanName(display),
            categoryId = categoryId,
            volume = 100,
            durationMs = probe.durationMs,
            short = short,
        )
    }

    private class Probe(val durationMs: Long, val sampleRate: Int, val channels: Int)

    /** Durée, fréquence et canaux. On passe par un descripteur : le serveur média
     *  ne peut pas ouvrir lui-même un chemin du stockage privé de l'app. */
    private fun probe(f: File): Probe? {
        var duration = -1L
        var rate = 44100
        var channels = 2
        FileInputStream(f).use { fis ->
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(fis.fd)
                duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: -1L
            } catch (e: Exception) {
                Log.w(TAG, "MediaMetadataRetriever : ${f.name}", e)
            } finally {
                try { mmr.release() } catch (_: Exception) {}
            }
        }
        FileInputStream(f).use { fis ->
            val ex = MediaExtractor()
            try {
                ex.setDataSource(fis.fd)
                for (i in 0 until ex.trackCount) {
                    val fmt = ex.getTrackFormat(i)
                    if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                        if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (duration <= 0 && fmt.containsKey(MediaFormat.KEY_DURATION)) duration = fmt.getLong(MediaFormat.KEY_DURATION) / 1000
                        break
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "MediaExtractor : ${f.name}", e)
            } finally {
                ex.release()
            }
        }
        return if (duration > 0) Probe(duration, rate, channels) else null
    }

    private fun extensionFor(name: String?, mime: String?): String? {
        val fromName = name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
        if (fromName in SUPPORTED) return fromName
        return when (mime?.lowercase(Locale.ROOT)) {
            "audio/mpeg", "audio/mp3", "audio/mpeg3" -> "mp3"
            "audio/ogg", "application/ogg", "audio/vorbis", "audio/x-ogg", "application/x-ogg" -> "ogg"
            "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave" -> "wav"
            "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac", "audio/mp4a-latm" -> "m4a"
            else -> null
        }
    }

    private fun cleanName(display: String?): String {
        var n = display ?: "Son"
        val dot = n.lastIndexOf('.')
        if (dot > 0) n = n.substring(0, dot)
        n = n.replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        if (n.isEmpty()) n = "Son"
        return if (n.length > MAX_NAME) n.substring(0, MAX_NAME).trim() else n
    }

    companion object {
        private const val TAG = "SoundRepository"
        private const val SOUNDPOOL_MAX_PCM_BYTES = 900_000.0 // marge sous la limite d'≈ 1 Mo
        const val MAX_NAME = 60
        val SUPPORTED = setOf("mp3", "ogg", "wav", "m4a")
    }
}

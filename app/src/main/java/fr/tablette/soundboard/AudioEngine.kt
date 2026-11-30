package fr.tablette.soundboard

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import java.io.FileInputStream
import java.util.concurrent.Executors

/**
 * Lecture audio.
 *  - Sons courts : SoundPool (préchargés en arrière-plan, latence minimale).
 *  - Sons longs  : un MediaPlayer par lecture, préparé de façon asynchrone.
 * Volume effectif = volume de la tuile × volume général (× atténuation si un autre
 * son système demande le focus). Toutes les méthodes publiques : thread UI.
 */
class AudioEngine(context: Context, private val repo: SoundRepository) {

    fun interface Listener { fun onPlaybackChanged() }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor { r -> Thread(r, "sb-audio-load").apply { priority = Thread.MIN_PRIORITY + 1 } }
    private val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val attrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val pool: SoundPool = SoundPool.Builder().setMaxStreams(8).setAudioAttributes(attrs).build()

    // État SoundPool (thread UI)
    private val sampleOf = HashMap<String, Int>()      // id du son -> id d'échantillon SoundPool
    private val loadRequested = HashSet<String>()
    private val loadedSamples = HashSet<Int>()
    private val failedSamples = HashSet<Int>()
    private val poolUnusable = HashSet<String>()     // sons que SoundPool n'a pas su ouvrir

    private inner class Playback(val sound: Sound) {
        var streamId = 0
        var player: MediaPlayer? = null
        var waiting = true        // pas encore réellement démarré (chargement / préparation)
        var running = false       // horloge en marche
        var startedAt = 0L
        var accumulated = 0L
        fun elapsed(): Long = accumulated + if (running) SystemClock.elapsedRealtime() - startedAt else 0L
        fun clockStart() { if (!running) { startedAt = SystemClock.elapsedRealtime(); running = true } }
        fun clockStop() { if (running) { accumulated += SystemClock.elapsedRealtime() - startedAt; running = false } }
    }

    private val playing = LinkedHashMap<String, Playback>()
    private val listeners = ArrayList<Listener>()

    private var master = repo.masterVolume / 100f
    private var duck = 1f
    private var pauseMask = 0
    private var hasFocus = false
    private var focusRequest: AudioFocusRequest? = null

    init {
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) loadedSamples += sampleId else failedSamples += sampleId
            onSampleReady(sampleId)
        }
    }

    // ---- API publique ------------------------------------------------------

    fun addListener(l: Listener) { listeners += l }
    fun removeListener(l: Listener) { listeners -= l }

    fun isPlaying(id: String) = playing.containsKey(id)
    fun hasPlayback() = playing.isNotEmpty()
    fun playingSounds(): List<Sound> = playing.values.map { it.sound }

    /** Progression 0..1 pour la barre fine en haut de la tuile. */
    fun progress(id: String): Float {
        val pb = playing[id] ?: return 0f
        val d = pb.sound.durationMs
        return if (d <= 0) 0f else (pb.elapsed().toFloat() / d).coerceIn(0f, 1f)
    }

    /** Précharge en arrière-plan les sons courts dans SoundPool. */
    fun preload(sounds: Collection<Sound>) {
        for (s in sounds) if (s.short) requestLoad(s)
    }

    /** Touche sur une tuile : arrête si en lecture, sinon lance. */
    fun toggle(s: Sound) {
        if (playing.containsKey(s.id)) {
            stopInternal(s.id)
        } else {
            if (!repo.simultaneous) stopAllInternal()
            start(s)
        }
        afterChange()
    }

    fun stopAll() {
        stopAllInternal()
        afterChange()
    }

    fun stop(id: String) {
        if (stopInternal(id)) afterChange()
    }

    fun setMasterVolume(percent: Int) {
        master = percent.coerceIn(0, 100) / 100f
        playing.values.forEach { applyVolume(it) }
    }

    fun onSoundVolumeChanged(s: Sound) {
        playing[s.id]?.let { applyVolume(it) }
    }

    fun unload(s: Sound) {
        stop(s.id)
        loadRequested -= s.id
        poolUnusable -= s.id
        sampleOf.remove(s.id)?.let { sid ->
            pool.unload(sid); loadedSamples -= sid; failedSamples -= sid
        }
    }

    /** Appelé quand l'app passe en arrière-plan / revient. */
    fun pauseForBackground() = pause(PAUSE_BACKGROUND)
    fun resumeFromBackground() = resume(PAUSE_BACKGROUND)

    // ---- Démarrage / arrêt -----------------------------------------------

    private fun start(s: Sound) {
        if (!requestFocus()) return
        // Une lecture interrompue par un appel, etc. reprend si l'utilisateur relance un son.
        if (pauseMask and PAUSE_FOCUS != 0) resume(PAUSE_FOCUS)
        val pb = Playback(s)
        playing[s.id] = pb
        if (s.short) {
            val sid = sampleOf[s.id]
            when {
                s.id in poolUnusable -> startPlayer(pb)
                sid != null && sid in loadedSamples -> startPool(pb, sid)
                sid != null && sid in failedSamples -> startPlayer(pb)
                else -> requestLoad(s) // démarrera dans onSampleReady
            }
        } else {
            startPlayer(pb)
        }
        ensureTicking()
    }

    private fun requestLoad(s: Sound) {
        if (!loadRequested.add(s.id)) return
        val f = repo.fileOf(s)
        loader.execute {
            val sid = try {
                ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    pool.load(pfd.fileDescriptor, 0, f.length(), 1)
                }
            } catch (e: Exception) {
                Log.e(TAG, "SoundPool.load ${f.name}", e); 0
            }
            main.post {
                if (!loadRequested.contains(s.id)) { if (sid != 0) pool.unload(sid); return@post }
                if (sid == 0) {
                    // Échec : on retombe sur MediaPlayer pour ce son.
                    poolUnusable += s.id
                    playing[s.id]?.let { if (it.waiting && it.player == null) startPlayer(it) }
                } else {
                    sampleOf[s.id] = sid
                    if (sid in loadedSamples || sid in failedSamples) onSampleReady(sid)
                }
            }
        }
    }

    private fun onSampleReady(sid: Int) {
        val soundId = sampleOf.entries.firstOrNull { it.value == sid }?.key ?: return
        val pb = playing[soundId] ?: return
        if (!pb.waiting || pb.player != null) return
        if (sid in loadedSamples) startPool(pb, sid) else startPlayer(pb)
    }

    private fun startPool(pb: Playback, sid: Int) {
        val v = volumeFor(pb.sound)
        val stream = pool.play(sid, v, v, 1, 0, 1f)
        if (stream == 0) { startPlayer(pb); return }
        pb.streamId = stream
        pb.waiting = false
        if (pauseMask != 0) pool.pause(stream) else pb.clockStart()
        ensureTicking()
    }

    private fun startPlayer(pb: Playback) {
        val f = repo.fileOf(pb.sound)
        val mp = MediaPlayer()
        pb.player = mp
        try {
            mp.setAudioAttributes(attrs)
            FileInputStream(f).use { mp.setDataSource(it.fd) }
            mp.setOnPreparedListener { p ->
                if (playing[pb.sound.id] !== pb) return@setOnPreparedListener
                val v = volumeFor(pb.sound)
                p.setVolume(v, v)
                pb.waiting = false
                if (pauseMask == 0) { p.start(); pb.clockStart() }
                ensureTicking()
            }
            mp.setOnCompletionListener { finished(pb) }
            mp.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer erreur $what/$extra sur ${f.name}")
                finished(pb); true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.e(TAG, "MediaPlayer ${f.name}", e)
            main.post { finished(pb) }
        }
    }

    private fun finished(pb: Playback) {
        if (playing[pb.sound.id] !== pb) { pb.player?.release(); pb.player = null; return }
        stopInternal(pb.sound.id)
        afterChange()
    }

    private fun stopInternal(id: String): Boolean {
        val pb = playing.remove(id) ?: return false
        if (pb.streamId != 0) pool.stop(pb.streamId)
        pb.player?.let {
            try { it.stop() } catch (_: IllegalStateException) {}
            it.release()
        }
        pb.player = null
        return true
    }

    private fun stopAllInternal() {
        for (id in ArrayList(playing.keys)) stopInternal(id)
    }

    private fun afterChange() {
        if (playing.isEmpty()) {
            pauseMask = pauseMask and PAUSE_FOCUS.inv()
            abandonFocus()
        }
        listeners.toList().forEach { it.onPlaybackChanged() }
    }

    // ---- Pause / reprise -----------------------------------------------

    private fun pause(reason: Int) {
        val wasRunning = pauseMask == 0
        pauseMask = pauseMask or reason
        if (!wasRunning) return
        for (pb in playing.values) {
            pb.clockStop()
            if (pb.streamId != 0) pool.pause(pb.streamId)
            pb.player?.let { if (!pb.waiting && it.isPlaying) it.pause() }
        }
    }

    private fun resume(reason: Int) {
        if (pauseMask == 0) return
        pauseMask = pauseMask and reason.inv()
        if (pauseMask != 0) return
        for (pb in playing.values) {
            if (pb.waiting) continue
            if (pb.streamId != 0) pool.resume(pb.streamId)
            pb.player?.start()
            pb.clockStart()
        }
        ensureTicking()
    }

    // ---- Volume --------------------------------------------------------

    private fun volumeFor(s: Sound): Float = (s.volume / 100f) * master * duck

    private fun applyVolume(pb: Playback) {
        val v = volumeFor(pb.sound)
        if (pb.streamId != 0) pool.setVolume(pb.streamId, v, v)
        pb.player?.let { if (!pb.waiting) it.setVolume(v, v) }
    }

    // ---- Fin des sons SoundPool (pas de callback : on surveille l'horloge) ----

    private var ticking = false
    private val tick = object : Runnable {
        override fun run() {
            ticking = false
            var changed = false
            for (pb in ArrayList(playing.values)) {
                if (pb.streamId != 0 && pb.running && pb.elapsed() >= pb.sound.durationMs + END_MARGIN_MS) {
                    stopInternal(pb.sound.id); changed = true
                }
            }
            if (changed) afterChange()
            ensureTicking()
        }
    }

    private fun ensureTicking() {
        if (ticking || pauseMask != 0) return
        if (playing.values.none { it.streamId != 0 }) return
        ticking = true
        main.postDelayed(tick, 100)
    }

    // ---- Focus audio ---------------------------------------------------

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        main.post {
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasFocus = true
                    duck = 1f
                    playing.values.forEach { applyVolume(it) }
                    resume(PAUSE_FOCUS)
                }
                AudioManager.AUDIOFOCUS_LOSS -> {
                    hasFocus = false
                    stopAllInternal()
                    afterChange()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause(PAUSE_FOCUS)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    duck = 0.3f
                    playing.values.forEach { applyVolume(it) }
                }
            }
        }
    }

    private fun requestFocus(): Boolean {
        if (hasFocus) return true
        val res = if (Build.VERSION.SDK_INT >= 26) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusListener, main)
                .build().also { focusRequest = it }
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        hasFocus = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        duck = 1f
        return hasFocus
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        hasFocus = false
        if (Build.VERSION.SDK_INT >= 26) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(focusListener)
        }
    }

    companion object {
        private const val TAG = "AudioEngine"
        private const val PAUSE_BACKGROUND = 1
        private const val PAUSE_FOCUS = 2
        private const val END_MARGIN_MS = 80L
    }
}

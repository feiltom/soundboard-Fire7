package fr.tablette.soundboard

import android.app.Application

/** Garde le dépôt et le moteur audio en vie indépendamment de l'activité
 *  (changement de thème = recreate() sans couper ni recharger les sons). */
class SoundboardApp : Application() {
    lateinit var repo: SoundRepository
        private set
    lateinit var engine: AudioEngine
        private set

    override fun onCreate() {
        super.onCreate()
        repo = SoundRepository(this)
        engine = AudioEngine(this, repo)
    }
}

package fr.tablette.soundboard

/** Catégorie créée par l'utilisateur (les 3 par défaut gardent leurs anciens id). */
class Category(val id: String, var name: String) {
    companion object {
        const val MAX_NAME = 24
        fun defaults() = listOf(
            Category("effects", "Effets"),
            Category("music", "Musique"),
            Category("voice", "Voix"),
        )
    }
}

/**
 * Un son importé. Les champs modifiables ne sont touchés que sur le thread UI.
 * @param short true si le son tient dans SoundPool (≈ 1 Mo une fois décodé).
 */
class Sound(
    val id: String,
    val fileName: String,
    var name: String,
    var categoryId: String,
    var volume: Int,
    val durationMs: Long,
    val short: Boolean,
)

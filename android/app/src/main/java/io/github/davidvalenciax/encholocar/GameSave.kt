package io.github.davidvalenciax.encholocar

import android.content.Context

/**
 * La partida que se conserva al cerrar la app: el [stage] en el que se sigue y lo conseguido
 * ([progress]). Lo que va del nivel (intentos, fallos) no se guarda: al volver se empieza ese nivel.
 */
data class SavedGame(val stage: Int = 1, val progress: Progress = Progress()) {
    /** La partida como texto: versión, stage y los números de [Progress.toArray]. */
    fun encode(): String = listOf(VERSION, "$stage", progress.toArray().joinToString(",")).joinToString(";")

    companion object {
        private const val VERSION = "1"

        /** Lo contrario de [encode], o null si no hay nada guardado o no se entiende. */
        fun decode(text: String?): SavedGame? {
            val parts = text?.split(";") ?: return null
            if (parts.size != 3 || parts[0] != VERSION) return null
            val stage = parts[1].toIntOrNull()?.takeIf { it >= 1 } ?: return null
            val numbers = parts[2].split(",").map { it.toIntOrNull() ?: return null }
            if (numbers.size % 2 == 0) return null
            val progress = Progress.fromArray(numbers.toIntArray())
            val valid = progress.streak >= 0 && progress.best.all { (s, stars) -> s >= 1 && stars in 1..Stars.MAX }
            return if (valid) SavedGame(stage, progress) else null
        }

        /**
         * El stage en el que se sigue si la app se cierra ahora: tras ganar, el siguiente; tras
         * quedarse sin intentos, el checkpoint, para que cerrar la app no sirva para evitarlo.
         */
        fun resumeStage(stage: Int, state: GameState): Int = when (state) {
            GameState.LEVEL_CLEARED -> stage + 1
            GameState.GAME_OVER -> checkpointFor(stage)
            else -> stage
        }
    }
}

/** Guarda la [SavedGame] en el espacio interno de la app; no sale del dispositivo. */
class GameSave(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("game", Context.MODE_PRIVATE)

    fun load(): SavedGame = SavedGame.decode(prefs.getString(KEY, null)) ?: SavedGame()

    /** No bloquea: se escribe en segundo plano, y Android espera a que acabe antes de parar la actividad. */
    fun save(game: SavedGame) = prefs.edit().putString(KEY, game.encode()).apply()

    private companion object {
        const val KEY = "saved"
    }
}

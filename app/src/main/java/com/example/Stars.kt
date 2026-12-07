package com.example

/**
 * Estrellas de un nivel. Cada nivel da hasta tres, y se pueden conseguir por separado:
 *  1. encholocar;
 *  2. hacerlo a la primera, sin haber fallado antes en ese nivel;
 *  3. cumplir el reto del nivel ([Challenge]) con el tiro que entra.
 */
object Stars {
    const val MAX = 3

    fun earned(misses: Int, bounces: Int, challenge: Challenge): Int =
        1 + (if (misses == 0) 1 else 0) + (if (challenge.metBy(bounces)) 1 else 0)

    /** Las estrellas como texto: llenas las conseguidas y huecas las que faltan. */
    fun text(stars: Int): String {
        val n = stars.coerceIn(0, MAX)
        return "★".repeat(n) + "☆".repeat(MAX - n)
    }

    /** Lo que se celebra al encholocar, una línea por cada estrella de más. */
    fun praise(misses: Int, bounces: Int, challenge: Challenge): List<String> = listOfNotNull(
        if (misses == 0) "¡A la primera!" else null,
        if (challenge.metBy(bounces)) "¡Reto conseguido: ${challenge.label}!" else null,
    )

    /** Texto del reto para el marcador. */
    fun challengeLabel(challenge: Challenge) = "Reto: entra ${challenge.label}"

    /** Mundo y puesto del stage dentro de él, con aviso si es el jefe. */
    fun worldLabel(stage: Int): String =
        "Mundo ${Difficulty.worldOf(stage)} · ${Difficulty.placeInWorld(stage)}/${Difficulty.WORLD_SIZE}" +
            if (Difficulty.isBoss(stage)) " · 👑 Jefe" else ""
}

/**
 * Lo que lleva conseguido el jugador en la partida: la mejor marca de estrellas de cada stage y
 * la racha de niveles seguidos resueltos a la primera.
 */
data class Progress(val best: Map<Int, Int> = emptyMap(), val streak: Int = 0) {
    /** Total de estrellas: repetir un stage solo suma si se mejora su marca. */
    val total: Int get() = best.values.sum()

    fun afterWin(stage: Int, stars: Int, firstTry: Boolean) = Progress(
        best = best + (stage to maxOf(stars, best[stage] ?: 0)),
        streak = if (firstTry) streak + 1 else 0,
    )

    /** Un game over corta la racha; las estrellas ya ganadas se conservan. */
    fun afterGameOver() = copy(streak = 0)
}

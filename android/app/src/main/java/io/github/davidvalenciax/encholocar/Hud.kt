package io.github.davidvalenciax.encholocar

/**
 * Lo que enseña el marcador del juego, sin nada de Android: qué dice cada aviso y cómo se
 * reparte la barra del mundo. Los composables de [HudViews] solo lo pintan.
 */
object Hud {
    /** Título del marcador. */
    fun title(stage: Int) = "Nivel $stage"

    /** La barra del mundo en palabras, para lectores de pantalla: mundo, puesto y checkpoint. */
    fun worldDescription(stage: Int) = "${Stars.worldLabel(stage)} · Checkpoint: nivel ${checkpointFor(stage)}"

    /** Cómo va un stage del mundo en la barra de progreso. */
    enum class Progress { DONE, CURRENT, PENDING }

    /** Un segmento de la barra del mundo: un stage, si es checkpoint y si es el jefe. */
    data class WorldSlot(val stage: Int, val progress: Progress, val checkpoint: Boolean, val boss: Boolean)

    /** Los [Difficulty.WORLD_SIZE] stages del mundo de [stage], en orden. */
    fun worldSlots(stage: Int): List<WorldSlot> {
        val current = stage.coerceAtLeast(1)
        val first = (Difficulty.worldOf(current) - 1) * Difficulty.WORLD_SIZE + 1
        return (first until first + Difficulty.WORLD_SIZE).map { s ->
            WorldSlot(
                stage = s,
                progress = when {
                    s < current -> Progress.DONE
                    s == current -> Progress.CURRENT
                    else -> Progress.PENDING
                },
                checkpoint = s == checkpointFor(s),
                boss = Difficulty.isBoss(s),
            )
        }
    }

    /**
     * Las bolitas de los intentos: encendidas las que quedan. En modo dev los intentos son
     * infinitos y no hay bolitas (null).
     */
    fun attemptDots(attemptsLeft: Int, devMode: Boolean): List<Boolean>? =
        if (devMode) null else List(ATTEMPTS) { it < attemptsLeft }

    /** Contador de rebotes del tiro en vuelo, y si con ellos ya se cumpliría el reto. */
    data class BounceCount(val text: String, val meetsChallenge: Boolean)

    fun bounceCount(challenge: Challenge, bounces: Int) =
        BounceCount("$bounces ${if (bounces == 1) "rebote" else "rebotes"}", challenge.metBy(bounces))

    /** Una de las tres estrellas del nivel, con lo que la da y si se consiguió. */
    data class StarLine(val text: String, val earned: Boolean) {
        /** Para lectores de pantalla y tests: el texto no dice si se consiguió. */
        val description get() = "$text: ${if (earned) "conseguida" else "sin conseguir"}"
    }

    /** Las tres estrellas del nivel ganado, en el orden de [Stars.earned]. */
    fun starChecklist(misses: Int, bounces: Int, challenge: Challenge) = listOf(
        StarLine("Encholocado", true),
        StarLine("A la primera", misses == 0),
        StarLine(Stars.challengeLabel(challenge), challenge.metBy(bounces)),
    )

    /** Aviso mientras se genera el fondo del stage. */
    const val PAINTING = "Pintando el puesto…"

    /**
     * Aviso de que no se pudo generar el fondo. El detalle técnico ([message]) solo se enseña en
     * builds de desarrollo ([debug]): al jugador no le dice nada.
     */
    fun backgroundError(message: String?, debug: Boolean): String {
        val base = "No se pudo pintar el puesto"
        return if (debug && !message.isNullOrBlank()) "$base: $message" else base
    }

    /** Aviso al llegar a un checkpoint. */
    fun checkpointBanner(stage: Int) = "🚩 Checkpoint · Nivel $stage"

    /** Cuánto dura en pantalla un aviso como el del checkpoint. */
    const val BANNER_MILLIS = 2_500L

    const val WIN_TITLE = "¡Encholocado!"
    const val NEXT_LEVEL = "Siguiente nivel"
    const val GAME_OVER_TITLE = "Sin intentos"

    /** Rachas de dos o más niveles seguidos a la primera; una sola no se celebra. */
    fun streakLabel(streak: Int): String? = if (streak >= 2) "🔥 $streak seguidos a la primera" else null

    fun backToCheckpoint(checkpoint: Int) = "Vuelves al nivel $checkpoint (checkpoint)"

    fun starsKept(total: Int) = "Tus ★ $total se conservan"

    fun retry(checkpoint: Int) = "Reintentar desde el nivel $checkpoint"

    /**
     * Botón del anuncio recompensado al quedarse sin intentos: dice que es un anuncio y qué da a
     * cambio, como piden las normas de AdMob y de Familias. Se ofrece una vez por nivel.
     */
    const val CONTINUE_WITH_AD = "🎬 Ver un anuncio y seguir con $ATTEMPTS intentos"
}

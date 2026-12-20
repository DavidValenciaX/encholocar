package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.random.Random
import kotlin.math.sin

/**
 * Dificultad MEDIDA de un nivel, en vez de supuesta: se lanza la bola con una rejilla fija de
 * ángulos y fuerzas, usando la misma física que el juego ([Physics.step]), y se cuenta qué parte
 * de los tiros entra. A esa parte se la llama "facilidad": 0.05 significa que entra el 5 %.
 *
 * [LevelManager.levelFor] la usa para elegir, entre varias disposiciones candidatas, la que más
 * se acerca a la facilidad que le toca a cada stage ([targetEase]).
 *
 * Lo que mide es cuánto sitio hay para acertar. No mide lo intuitivo que es el tiro: con viento,
 * por ejemplo, los tiros que entran son igual de numerosos pero están donde el jugador no espera.
 */
object Difficulty {
    /**
     * Pantalla en la que se mide: 20:9, la proporción más estrecha habitual. Las paredes son los
     * bordes de la pantalla, así que en una más ancha quedan más lejos de la bola.
     */
    const val REF_W = 1080f
    const val REF_H = 2400f

    /** Tiros de la rejilla: ángulos de 10° a 170° de 2 en 2 (90° = vertical)... */
    private val ANGLES = 10..170 step 2

    /**
     * ...y 21 fuerzas, del 50 % al 100 % del tirachinas. Por debajo del 50 % la bola no sube ni
     * hasta el agujero más bajo posible, así que esos tiros no dirían nada.
     */
    private const val FORCES = 21
    private const val MIN_FORCE = 0.5f

    /**
     * La otra pantalla en la que se comprueba que el nivel se puede ganar: 16:9. De ahí en
     * adelante (tablets incluidas) las paredes coinciden con los bordes del marco, así que entre
     * esta y la de referencia quedan cubiertos los dos extremos.
     */
    const val WIDE_W = 1080f
    const val WIDE_H = 1920f

    /** Tiros de la rejilla que deben entrar, como mínimo, en cada una de las dos pantallas. */
    const val MIN_WINS = 10

    /**
     * Facilidad del stage 1 y facilidad a la que tiende el juego, que ya no baja más. El suelo,
     * multiplicado por el factor de un jefe (ver [RHYTHM]), es lo más difícil que el generador
     * consigue de forma fiable con todo al máximo.
     */
    const val START_EASE = 0.22f
    const val FLOOR_EASE = 0.045f

    /** Stages de cada mundo. El último es su jefe. */
    const val WORLD_SIZE = 10

    /**
     * Ritmo dentro de un mundo: por cuánto se multiplica la facilidad de cada uno de sus stages.
     * En vez de apretar un poco más en cada nivel, la dificultad va en dientes de sierra: justo
     * después de cada checkpoint (1.º y 6.º stage del mundo) hay un respiro, y el último es el
     * jefe, el más difícil.
     */
    val RHYTHM = listOf(1.15f, 1.05f, 1f, 0.9f, 0.8f, 1.25f, 1.05f, 0.95f, 0.85f, 0.65f)

    /**
     * Un reto se pone si lo cumplen al menos [MIN_CHALLENGE_WINS] tiros de la rejilla y al menos
     * [CHALLENGE_SHARE] de los que entran, en las dos pantallas en las que se mide: que se pueda
     * conseguir, pero no con cualquier tiro.
     */
    const val MIN_CHALLENGE_WINS = 5
    const val CHALLENGE_SHARE = 0.2f

    /** Nunca se piden más rebotes que estos. */
    const val MAX_CHALLENGE_BOUNCES = 6

    /** Cada cuántos stages se reduce a la mitad lo que queda hasta [FLOOR_EASE]. */
    const val HALF_LIFE = 6f

    /**
     * Con obstáculos móviles, que un tiro entre depende de cuándo se lance. Cada tiro de la rejilla
     * sale en un frame distinto del reloj del juego, repartidos al azar (siempre los mismos) por
     * [LAUNCH_WINDOW] frames, un minuto: entre todos pillan a cada obstáculo en todos los puntos
     * de su vaivén, y lo que se mide es la facilidad media, sin elegir momento.
     *
     * Al azar y no a intervalos fijos: un intervalo fijo acaba coincidiendo con el periodo de algún
     * obstáculo, y entonces los tiros de un mismo ángulo o fuerza lo encontrarían siempre igual.
     */
    const val LAUNCH_WINDOW = 3600
    private val LAUNCH_FRAMES = Random(LAUNCH_WINDOW).let { rnd -> IntArray(ANGLES.count() * FORCES) { rnd.nextInt(LAUNCH_WINDOW) } }

    /** Frame del reloj en el que sale el tiro número [shot] de la rejilla al medir un nivel con móviles. */
    fun launchFrame(shot: Int): Int = LAUNCH_FRAMES[shot]

    /** Resultado de medir un nivel. [winBounces]: rebotes que dio cada uno de los tiros que entran. */
    data class Measure(val shots: Int, val wins: Int, val winBounces: List<Int> = emptyList()) {
        /** Parte de los tiros que entra, de 0 a 1. */
        val ease: Float get() = wins.toFloat() / shots

        /** Tiros de los que entran que cumplen el reto. */
        fun winsMeeting(challenge: Challenge) = winBounces.count { challenge.metBy(it) }
    }

    /** Mundo al que pertenece un stage: 1 para los stages 1..10, 2 para 11..20... */
    fun worldOf(stage: Int) = (stage.coerceAtLeast(1) - 1) / WORLD_SIZE + 1

    /** Puesto del stage dentro de su mundo, de 1 a [WORLD_SIZE]. */
    fun placeInWorld(stage: Int) = (stage.coerceAtLeast(1) - 1) % WORLD_SIZE + 1

    /** El último stage de cada mundo es su jefe. */
    fun isBoss(stage: Int) = placeInWorld(stage) == WORLD_SIZE

    /**
     * Tendencia de fondo de la dificultad: baja deprisa al principio y cada vez más despacio, sin
     * llegar nunca a [FLOOR_EASE].
     */
    fun baseEase(stage: Int): Float =
        FLOOR_EASE + (START_EASE - FLOOR_EASE) * 0.5f.pow((stage.coerceAtLeast(1) - 1) / HALF_LIFE)

    /**
     * Facilidad que debe tener un stage: la tendencia de fondo ([baseEase]) con el ritmo de su
     * mundo ([RHYTHM]) encima. Nunca más fácil que el stage 1.
     */
    fun targetEase(stage: Int): Float =
        (baseEase(stage) * RHYTHM[placeInWorld(stage) - 1]).coerceAtMost(START_EASE)

    /** Mide el nivel en la pantalla de referencia. */
    fun measure(level: LevelSpec): Measure = measure(World.of(level, REF_W, REF_H))

    fun measure(world: World): Measure {
        var shots = 0
        var wins = 0
        val bounces = mutableListOf<Int>()
        val moves = world.moves
        for (angle in ANGLES) {
            val rad = angle * PI / 180
            for (k in 0 until FORCES) {
                val speed = world.maxLaunchSpeed * (MIN_FORCE + k * (1f - MIN_FORCE) / (FORCES - 1))
                val vel = Offset((cos(rad) * speed).toFloat(), (-sin(rad) * speed).toFloat())
                val flight = Physics.fly(world, vel, launchedAt = if (moves) launchFrame(shots) else 0)
                shots++
                if (flight.result == ShotResult.HOLED) {
                    wins++
                    bounces += flight.bounces
                }
            }
        }
        return Measure(shots, wins, bounces)
    }

    /**
     * ¿Se puede ganar con holgura en cualquier pantalla? Las paredes son los bordes de la
     * pantalla, así que muchos tiros con rebote que entran en un móvil estrecho no entran en uno
     * ancho, y al revés. [onReference] es la medida del nivel en la pantalla de referencia.
     */
    fun winnableEverywhere(level: LevelSpec, onReference: Measure = measure(level)): Boolean =
        onReference.wins >= MIN_WINS && measure(World.of(level, WIDE_W, WIDE_H)).wins >= MIN_WINS

    /**
     * Reto del nivel. En los stages impares se pide entrar con pocos rebotes (el menor número
     * que deje el reto al alcance) y en los pares con muchos (el mayor). "Al alcance" quiere decir
     * que lo cumplen bastantes de los tiros que entran, en las dos pantallas en las que se mide
     * ([MIN_CHALLENGE_WINS], [CHALLENGE_SHARE]). Si el reto que toca lo cumpliría cualquier tiro
     * que entre, se pone el del otro tipo.
     */
    fun challengeFor(level: LevelSpec): Challenge {
        val screens = listOf(measure(level), measure(World.of(level, WIDE_W, WIDE_H)))
        fun reachable(c: Challenge) = screens.all {
            it.winsMeeting(c) >= maxOf(MIN_CHALLENGE_WINS.toFloat(), it.wins * CHALLENGE_SHARE)
        }
        fun trivial(c: Challenge) = screens.all { it.winsMeeting(c) == it.wins }

        val few = (0..MAX_CHALLENGE_BOUNCES).map { Challenge(atMost = true, bounces = it) }.firstOrNull(::reachable)
        val many = (MAX_CHALLENGE_BOUNCES downTo 1).map { Challenge(atMost = false, bounces = it) }.firstOrNull(::reachable)
        val (preferred, other) = if (level.stage % 2 == 0) many to few else few to many
        return listOfNotNull(preferred, other).firstOrNull { !trivial(it) } ?: preferred ?: other ?: Challenge.NONE
    }

    /** Resumen del nivel para el modo dev: lo que mide frente a lo que debería medir, y qué lleva. */
    fun summary(level: LevelSpec): String {
        fun pct(x: Float) = String.format(Locale.ROOT, "%.1f", x * 100)
        val parts = listOf(
            level.obstacles.size to "tablón/tablones",
            level.slopes.size to "inclinado/inclinados",
            level.pegs.size to "clavija/clavijas",
            level.bumpers.size to "rebotador/rebotadores",
            (if (level.portal == null) 0 else 1) to "portal/portales",
            level.shapes.size to "figura/figuras",
            (level.obstacles.count { it.sway != null } + level.slopes.count { it.sway != null } +
                level.pegs.count { it.sway != null || it.orbit != null } +
                level.bumpers.count { it.sway != null || it.orbit != null } +
                level.shapes.count { it.sway != null || it.spin != null } +
                (if (level.holeSway == null) 0 else 1)) to "móvil/móviles",
        ).filter { it.first > 0 }.joinToString(" · ") { (n, names) -> "$n ${names.split("/")[if (n == 1) 0 else 1]}" }
        return "Entra el ${pct(measure(level).ease)} % de los tiros (objetivo ${pct(targetEase(level.stage))} %)" +
            if (parts.isEmpty()) "" else "\n$parts"
    }
}

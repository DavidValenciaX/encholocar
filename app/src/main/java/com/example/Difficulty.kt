package com.example

import androidx.compose.ui.geometry.Offset
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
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
     * Facilidad del stage 1 y facilidad a la que tiende el juego, que ya no baja más. El suelo es
     * lo más difícil que el generador consigue de forma fiable con todo al máximo.
     */
    const val START_EASE = 0.22f
    const val FLOOR_EASE = 0.03f

    /** Cada cuántos stages se reduce a la mitad lo que queda hasta [FLOOR_EASE]. */
    const val HALF_LIFE = 6f

    /** Resultado de medir un nivel. */
    data class Measure(val shots: Int, val wins: Int) {
        /** Parte de los tiros que entra, de 0 a 1. */
        val ease: Float get() = wins.toFloat() / shots
    }

    /**
     * Facilidad que debe tener un stage: baja deprisa al principio y cada vez más despacio, sin
     * llegar nunca a [FLOOR_EASE]. Así la dificultad sigue subiendo siempre, pero sin escalones.
     */
    fun targetEase(stage: Int): Float =
        FLOOR_EASE + (START_EASE - FLOOR_EASE) * 0.5f.pow((stage.coerceAtLeast(1) - 1) / HALF_LIFE)

    /** Mide el nivel en la pantalla de referencia. */
    fun measure(level: LevelSpec): Measure = measure(World.of(level, REF_W, REF_H))

    fun measure(world: World): Measure {
        var shots = 0
        var wins = 0
        for (angle in ANGLES) {
            val rad = angle * PI / 180
            for (k in 0 until FORCES) {
                val speed = world.maxLaunchSpeed * (MIN_FORCE + k * (1f - MIN_FORCE) / (FORCES - 1))
                val vel = Offset((cos(rad) * speed).toFloat(), (-sin(rad) * speed).toFloat())
                shots++
                if (Physics.simulate(world, vel) == ShotResult.HOLED) wins++
            }
        }
        return Measure(shots, wins)
    }

    /**
     * ¿Se puede ganar con holgura en cualquier pantalla? Las paredes son los bordes de la
     * pantalla, así que muchos tiros con rebote que entran en un móvil estrecho no entran en uno
     * ancho, y al revés. [onReference] es la medida del nivel en la pantalla de referencia.
     */
    fun winnableEverywhere(level: LevelSpec, onReference: Measure = measure(level)): Boolean =
        onReference.wins >= MIN_WINS && measure(World.of(level, WIDE_W, WIDE_H)).wins >= MIN_WINS

    /** Resumen del nivel para el modo dev: lo que mide frente a lo que debería medir, y qué lleva. */
    fun summary(level: LevelSpec): String {
        fun pct(x: Float) = String.format(Locale.ROOT, "%.1f", x * 100)
        val parts = listOf(
            level.obstacles.size to "tablón/tablones",
            level.slopes.size to "inclinado/inclinados",
            level.pegs.size to "clavija/clavijas",
        ).filter { it.first > 0 }.joinToString(" · ") { (n, names) -> "$n ${names.split("/")[if (n == 1) 0 else 1]}" }
        return "Entra el ${pct(measure(level).ease)} % de los tiros (objetivo ${pct(targetEase(level.stage))} %)" +
            if (parts.isEmpty()) "" else "\n$parts"
    }
}

package com.example

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Comprueba que el objetivo de cada stage se puede alcanzar con un lanzamiento real del
 * tirachinas, usando la misma física que el juego ([Physics.step]).
 */
class LevelReachabilityTest {

    // Comprobado a mano hasta el stage 400 sin fallos; 200 mantiene el test en menos de un minuto
    // Los 200 primeros y, además, los que el generador tuvo que regenerar por tablones solapados
    private val stages = (1..200) + listOf(229, 246, 256, 281, 301, 317, 379, 414, 423, 484, 580, 665, 743, 803, 895, 950)

    // Pantallas de distintas proporciones: móviles altos (recortan lados) y tablets (recortan arriba/abajo)
    private val screens = listOf(
        1080f to 2400f, // 20:9 (Pixel / emulador)
        720f to 1600f,  // 20:9 gama baja
        1440f to 3120f, // 19.5:9
        1080f to 1920f, // 16:9
        1200f to 1920f, // tablet 16:10
        1536f to 2048f, // tablet 4:3
    )

    /**
     * Mínimo de lanzamientos distintos (ángulo/fuerza) que deben entrar. Con uno solo el nivel
     * sería técnicamente posible pero injugable; varios indican un margen razonable.
     */
    private val minWinningShots = 3

    /** Lanzamientos que entran, barriendo ángulos y fuerzas dentro del límite del tirachinas. */
    private fun winningShots(world: World): Int {
        var wins = 0
        var angle = 10.0
        while (angle <= 170.0) { // hacia arriba: 90° = vertical
            val rad = angle * PI / 180
            var frac = 0.05f
            while (frac <= 1.0001f) {
                val speed = world.maxLaunchSpeed * frac
                val vel = Offset((cos(rad) * speed).toFloat(), (-sin(rad) * speed).toFloat())
                if (Physics.simulate(world, vel) == ShotResult.HOLED) wins++
                frac += 0.02f
            }
            angle += 1.0
        }
        return wins
    }

    @Test
    fun `cada stage tiene un objetivo alcanzable en todas las pantallas`() {
        val failures = mutableListOf<String>()
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            for ((w, h) in screens) {
                val wins = winningShots(World.of(level, w, h))
                if (wins < minWinningShots) {
                    failures += "stage $stage en ${w.toInt()}x${h.toInt()}: $wins lanzamientos ganadores"
                }
            }
        }
        assertTrue("Stages no alcanzables:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `el nivel de un stage siempre es el mismo`() {
        for (stage in stages) {
            assertEquals(LevelManager.levelFor(stage), LevelManager.levelFor(stage))
        }
    }

    @Test
    fun `el objetivo y los obstaculos quedan dentro de la pantalla visible`() {
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            for ((w, h) in screens) {
                val world = World.of(level, w, h)
                val hole = world.hole
                val r = world.holeRadius
                assertTrue("stage $stage ${w}x$h: objetivo fuera de pantalla",
                    hole.x - r >= 0 && hole.x + r <= w && hole.y - r >= 0 && hole.y + r <= h)
                world.obstacles.forEach {
                    assertTrue("stage $stage ${w}x$h: obstáculo fuera de pantalla",
                        it.left >= 0 && it.right <= w && it.top >= 0 && it.bottom <= h)
                    assertTrue("stage $stage ${w}x$h: obstáculo encima del objetivo",
                        it.top > hole.y + r)
                }
            }
        }
    }

    @Test
    fun `un lanzamiento flojo no llega y el arrastre se limita`() {
        val world = World.of(LevelManager.levelFor(1), 1080f, 2400f)
        assertEquals(ShotResult.FELL, Physics.simulate(world, Offset(0f, -2f)))
        // Arrastre enorme: la velocidad queda limitada al máximo
        val v = Physics.launchVelocity(world, world.start, world.start + Offset(0f, 10_000f))
        assertEquals(world.maxLaunchSpeed, v.getDistance(), 0.01f)
    }
}

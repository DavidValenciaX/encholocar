package io.github.davidvalenciax.encholocar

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

    // 130 stages recorren toda la curva de dificultad (desde el 40 ya es casi plana) y los estrenos
    // de todas las figuras (el último, en el 121), de las de goma (126), de las móviles (136), del
    // agujero móvil (146) y de los molinillos (156), sin alargar el test mucho más de un minuto
    private val stages = 1..160

    // Pantallas de distintas proporciones: móviles altos (recortan lados) y tablets (recortan arriba/abajo)
    private val screens = listOf(
        1080f to 2520f, // 21:9, el móvil más estrecho: las paredes quedan más cerca que en ninguno
        1080f to 2400f, // 20:9 (Pixel / emulador)
        720f to 1600f,  // 20:9 gama baja
        1440f to 3120f, // 19.5:9
        1080f to 2160f, // 18:9, a medio camino entre las dos pantallas en las que mide el generador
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
                world.slopes.forEach { s ->
                    for (end in listOf(s.a, s.b)) {
                        assertTrue("stage $stage ${w}x$h: tablón inclinado fuera de pantalla",
                            end.x - s.radius >= 0 && end.x + s.radius <= w && end.y - s.radius >= 0 && end.y + s.radius <= h)
                    }
                }
                world.pegs.forEach { p ->
                    assertTrue("stage $stage ${w}x$h: clavija fuera de pantalla",
                        p.center.x - p.radius >= 0 && p.center.x + p.radius <= w &&
                            p.center.y - p.radius >= 0 && p.center.y + p.radius <= h)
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

    /**
     * Si el generador dejara rincones (dos obstáculos en "V", uno pegado a la pared...), la bola
     * se quedaría botando en ellos hasta el límite de tiempo. Con viento algún tiro suelto puede
     * tardar tanto de forma legítima, rebotando de tablón en tablón, pero son rarísimos: aquí se
     * comprueba que siguen siéndolo.
     */
    @Test
    fun `casi ningun tiro llega al limite de tiempo`() {
        val stuck = mutableListOf<String>()
        var shots = 0
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            for ((w, h) in listOf(1080f to 2520f, 1080f to 2400f, 1080f to 1920f)) {
                val world = World.of(level, w, h)
                for (angle in 10..170 step 4) for (power in 4..20) {
                    val rad = angle * PI / 180
                    val speed = world.maxLaunchSpeed * power / 20f
                    var ball = Ball(world.start, Offset((cos(rad) * speed).toFloat(), (-sin(rad) * speed).toFloat()))
                    var result = ShotResult.FLYING
                    while (result == ShotResult.FLYING) {
                        val (next, r) = Physics.step(world, ball)
                        ball = next; result = r
                    }
                    shots++
                    if (ball.frames >= Physics.MAX_SHOT_FRAMES) {
                        val u = (ball.pos.x - world.frame.left) / world.frame.width
                        val v = (ball.pos.y - world.frame.top) / world.frame.height
                        stuck += "stage $stage en ${w.toInt()}x${h.toInt()}: $angle°, fuerza $power/20, parada en u=$u v=$v"
                    }
                }
            }
        }
        assertTrue("${stuck.size} de $shots tiros no terminan (se admite 1 de cada 10 000):\n" + stuck.joinToString("\n"),
            stuck.size <= shots / 10_000)
    }

    @Test
    fun `las figuras quedan enteras dentro de la pantalla visible`() {
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            for ((w, h) in screens) {
                World.of(level, w, h).shapes.forEach { shape ->
                    shape.points.forEach {
                        assertTrue("stage $stage ${w}x$h: figura fuera de pantalla", it.x in 0f..w && it.y in 0f..h)
                    }
                }
            }
        }
    }
}

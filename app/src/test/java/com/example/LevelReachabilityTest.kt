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

    private val stages = 1..60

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

class HoleCheckTest {
    private val level = LevelManager.levelFor(1)
    private val w = 90
    private val h = 160

    /** Imagen gris con un disco negro del tamaño del agujero en (u, v). */
    private fun imageWithHoleAt(u: Float, v: Float): IntArray {
        val px = IntArray(w * h) { 0xFF808080.toInt() }
        val r = level.holeR * w
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - u * w
            val dy = y - v * h
            if (dx * dx + dy * dy <= r * r) px[y * w + x] = 0xFF000000.toInt()
        }
        return px
    }

    @Test
    fun `acepta la imagen con el agujero en su sitio`() {
        val score = HoleCheck.darkFraction(imageWithHoleAt(level.holeU, level.holeV), w, h, level)
        assertTrue("score $score", score >= HoleCheck.MIN_DARK_FRACTION)
    }

    @Test
    fun `rechaza la imagen con el agujero desplazado`() {
        val score = HoleCheck.darkFraction(imageWithHoleAt(level.holeU - 0.3f, level.holeV + 0.2f), w, h, level)
        assertTrue("score $score", score < HoleCheck.MIN_DARK_FRACTION)
    }
}

class BackgroundPromptsTest {
    @Test
    fun `las cajas del prompt coinciden con el nivel`() {
        for (stage in listOf(1, 2, 4, 9, 30)) {
            val level = LevelManager.levelFor(stage)
            val elements = BackgroundPrompts.elementsFor(level)
            assertEquals(1, elements.count { it.id == "hole_1" })
            assertEquals(level.obstacles.size, elements.count { it.id.startsWith("plank_") })

            // Caja [arriba, izquierda, abajo, derecha] en 0..1000: centrada en el agujero y
            // cuadrada en píxeles (en un marco 9:16 el alto en rejilla es 9/16 del ancho)
            val (top, left, bottom, right) = elements.first { it.id == "hole_1" }.box
            assertEquals(level.holeU * 1000, (left + right) / 2f, 1f)
            assertEquals(level.holeV * 1000, (top + bottom) / 2f, 1f)
            assertEquals(level.holeR * 2000, (right - left).toFloat(), 2f)
            assertEquals((right - left) * 9f / 16f, (bottom - top).toFloat(), 2f)

            elements.forEach { e ->
                assertTrue("${e.id}: caja fuera de 0..1000", e.box.all { it in 0..1000 })
                assertTrue("${e.id}: caja vacía", e.box[0] < e.box[2] && e.box[1] < e.box[3])
                assertTrue("${e.id}: comillas en la descripción romperían el JSON", '"' !in e.desc)
            }
        }
    }

    @Test
    fun `el prompt de FLUX nombra cada elemento y lleva sus cajas`() {
        val level = LevelManager.levelFor(4)
        val prompt = BackgroundPrompts.flux(level)
        BackgroundPrompts.elementsFor(level).forEach {
            assertTrue("falta <${it.id}> en el texto", "<${it.id}>" in prompt)
            assertTrue("falta la fila de ${it.id}", "\"id\": \"${it.id}\", \"from\": \"ref_image_0\", \"src_bbox\": ${it.box}" in prompt)
        }
        assertTrue(BackgroundPrompts.themeFor(4).booth in prompt)
        assertTrue(BackgroundPrompts.themeFor(4).mural in prompt)
        assertTrue(prompt.trimEnd().endsWith("]"))
    }

    @Test
    fun `los murales no piden personas ni animales, que el modelo repite para llenar la pared`() {
        val banned = Regex("\\b(figures?|people|faces?|characters?|animals?|crowd|cowboys?|clowns?|pirates?)\\b")
        // 70 stages recorren todas las piezas de las tres listas (10 puestos, 31 murales, 7 luces)
        for (stage in 1..70) {
            val theme = BackgroundPrompts.themeFor(stage)
            listOf(theme.booth, theme.mural).forEach {
                assertTrue("stage $stage pide '${banned.find(it)?.value}': $it", banned.find(it) == null)
            }
            // Las únicas menciones en el prompt completo son para prohibirlos
            val level = LevelManager.levelFor(stage)
            for (prompt in listOf(BackgroundPrompts.flux(level), BackgroundPrompts.gemini(level))) {
                banned.findAll(prompt).forEach { m ->
                    val before = prompt.substring(maxOf(0, m.range.first - 45), m.range.first)
                    assertTrue("stage $stage: '${m.value}' sin negación delante: ...$before",
                        Regex("\\b(no|without|No)\\b").containsMatchIn(before))
                }
            }
        }
    }

    @Test
    fun `la ambientacion de cada stage es fija y no se repite en miles de stages`() {
        val (booths, murals, lights) = BackgroundPrompts.pieceCounts
        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        assertEquals("puestos y murales comparten divisor: la combinación se repetiría antes", 1, gcd(booths, murals))
        assertEquals("puestos y luces comparten divisor", 1, gcd(booths, lights))
        assertEquals("murales y luces comparten divisor", 1, gcd(murals, lights))

        val period = booths * murals * lights
        val themes = (1..period).map { BackgroundPrompts.themeFor(it) }
        assertEquals("todas las combinaciones del ciclo son distintas", period, themes.toSet().size)
        assertEquals(themes[0], BackgroundPrompts.themeFor(period + 1))
        assertEquals("mismo stage, misma ambientación", BackgroundPrompts.themeFor(57), BackgroundPrompts.themeFor(57))

        // Un mural no vuelve a salir hasta haber pasado por todos los demás
        for (start in 0 until period - murals) {
            assertEquals(murals, themes.subList(start, start + murals).map { it.mural }.toSet().size)
        }
    }
}

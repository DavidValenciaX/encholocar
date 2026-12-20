package io.github.davidvalenciax.encholocar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Niveles precalculados que viajan en el APK ([LevelPack]): que el archivo es exactamente lo que
 * calcula [LevelManager.levelFor], que se lee bit a bit igual que se escribió y que un archivo
 * dañado o viejo no rompe el juego.
 *
 * Con `-Pgolden.record=true` (`.\dev.ps1 golden`) vuelve a grabar el archivo.
 */
class LevelPackTest {
    private val file = File("src/main/resources${LevelPack.RESOURCE}")
    private val recording get() = System.getProperty("golden.record") == "true"

    @Test
    fun `el archivo de la app trae los stages 1 a 300 tal como los calcula levelFor`() {
        // En serie: con varios hilos a la vez tarda el doble (medido con 16 núcleos)
        val levels = (1..LevelPack.STAGES).map { LevelManager.levelFor(it) }
        val text = LevelPack.encode(levels)
        if (recording) {
            file.writeText(text)
            return
        }
        if (!file.exists()) fail("Falta ${file.path}: grábalo con .\\dev.ps1 golden")

        val saved = LevelPack.decode(file.readText())
        val changed = levels.filter { saved[it.stage] != it }.map { it.stage }
        if (changed.isNotEmpty() || saved.size != levels.size) {
            fail(
                "Los niveles precalculados no coinciden con levelFor en ${changed.size} stages " +
                    "(${changed.take(10)}), o el archivo trae ${saved.size} en vez de ${levels.size}. " +
                    "Si el cambio del generador es a propósito, vuelve a grabarlo con .\\dev.ps1 golden.",
            )
        }
        assertEquals("el texto, igual al que se grabaría ahora", text, file.readText())
        assertEquals("el que lee la app es ese mismo", saved, LevelPack.bundled)
    }

    /** Un nivel con todo lo que puede llevar, y números que se escriben de formas raras. */
    private val everything = LevelSpec(
        stage = 7, holeU = 0.5f, holeV = 0.123456789f, holeR = 1.0E-5f,
        obstacles = listOf(
            NRect(0.1f, 0.2f, 0.3f, 0.02f),
            NRect(-0.0f, 0.7f, 0.25f, Float.MIN_VALUE, NSway(0.1f, 240, 0.25f)),
        ),
        slopes = listOf(NSlope(0.1f, 0.3f, 0.4f, 0.6f, 0.02f, NSway(0.05f, 300, 0.9f))),
        pegs = listOf(
            NPeg(0.3f, 0.4f, 0.03f),
            NPeg(0.6f, 0.5f, 0.03f, sway = NSway(0.1f, 200, 0f, vertical = true)),
            NPeg(0.4f, 0.3f, 0.02f, orbit = NOrbit(0.5f, 0.2f, 360, clockwise = false)),
        ),
        wind = -0.0123f,
        bumpers = listOf(
            NBumper(0.2f, 0.5f, 0.04f, orbit = NOrbit(0.5f, 0.2f, 400)),
            NBumper(0.7f, 0.6f, 0.04f, sway = NSway(0.08f, 180, 0.5f, vertical = false)),
        ),
        portal = NPortal(0.1f, 0.8f, 0.9f, 0.3f, 0.05f),
        challenge = Challenge(atMost = true, bounces = 2),
        shapes = listOf(
            NShape(ShapeKind.entries.first(), 0.3f, 0.5f, 0.06f, 45f),
            NShape(ShapeKind.entries.last(), 0.6f, 0.4f, 0.07f, 0f, rubber = true, sway = NSway(0.1f, 220, 0.3f, vertical = true)),
            NShape(ShapeKind.entries[1], 0.5f, 0.6f, 0.05f, 90f, spin = NSpin(500, clockwise = false)),
        ),
        holeSway = NSway(0.12f, 260, 0.75f),
    )

    private val plain = LevelSpec(stage = 8, holeU = 0.4f, holeV = 0.2f, holeR = 0.06f, obstacles = emptyList())

    @Test
    fun `leer lo escrito devuelve los mismos niveles, bit a bit`() {
        val read = LevelPack.decode(LevelPack.encode(listOf(everything, plain)))

        assertEquals(mapOf(7 to everything, 8 to plain), read)
        // La igualdad de los data class ya compara los Float bit a bit; además, el texto se repite
        assertEquals(LevelPack.encode(listOf(everything, plain)), LevelPack.encode(read.values.toList()))
        assertEquals("el cero negativo sigue siendo negativo", (-0.0f).toRawBits(), read.getValue(7).obstacles[1].u.toRawBits())
        assertEquals(Challenge.NONE, read.getValue(8).challenge)
    }

    @Test
    fun `un archivo de otra version de los niveles no se usa`() {
        val text = LevelPack.encode(listOf(everything), layout = LevelManager.LAYOUT_VERSION - 1)

        assertEquals(emptyMap<Int, LevelSpec>(), LevelPack.decode(text))
        assertEquals(emptyMap<Int, LevelSpec>(), LevelPack.read(text))
        assertEquals("con la suya sí", setOf(7), LevelPack.decode(text, layout = LevelManager.LAYOUT_VERSION - 1).keys)
    }

    @Test
    fun `un archivo danado se rechaza y la app lo trata como si no estuviera`() {
        val good = LevelPack.encode(listOf(everything, plain))
        val broken = listOf(
            "" to "vacío",
            "basura" to "sin versión",
            good.substringBeforeLast("end") to "le falta el último end",
            good.replace("wind -0.0123", "wind") to "le falta un número",
            good.replace("wind -0.0123", "wind -0.0123 7") to "le sobra un número",
            good.replace("wind -0.0123", "wind mucho") to "un número que no es número",
            good.replace("shape ${ShapeKind.entries.first().name}", "shape ESTRELLA_DE_MAR") to "una figura que no existe",
            good.replace("challenge most 2", "challenge quizas 2") to "un reto que no es ni most ni least",
            good.replace("wind -0.0123\n", "") to "un stage sin viento",
            good.replace("stage 8", "stage 7") to "un stage repetido",
            good + "rect 0.1 0.2 0.3 0.02\n" to "un elemento fuera de un stage",
            good.replace("portal", "cohete") to "una línea desconocida",
        )
        for ((text, why) in broken) {
            assertThrows(why, IllegalArgumentException::class.java) { LevelPack.decode(text) }
            assertEquals(why, emptyMap<Int, LevelSpec>(), LevelPack.read(text))
        }
        assertEquals("si no hay archivo, nada", emptyMap<Int, LevelSpec>(), LevelPack.read(null))
    }

    @Test
    fun `los stages que trae la app se leen y los demas se calculan`() {
        val built = mutableListOf<Int>()
        val build: (Int, () -> Boolean) -> LevelSpec = { stage, _ -> built += stage; plain.copy(stage = stage) }
        val pack = mapOf(7 to everything)

        assertSame("el que trae, sin calcular", everything, LevelPack.levelFrom(pack, 7, { true }, build))
        assertEquals(emptyList<Int>(), built)

        assertEquals(9, LevelPack.levelFrom(pack, 9, { true }, build).stage)
        assertEquals("el que no trae, se calcula", listOf(9), built)
    }

    @Test
    fun `al calcular un stage que no trae se le pasa si debe seguir`() {
        var asked = false
        val keepGoing = { asked = true; false }

        LevelPack.levelFrom(emptyMap(), 3, keepGoing) { stage, goOn -> goOn(); plain.copy(stage = stage) }

        assertTrue(asked)
    }
}

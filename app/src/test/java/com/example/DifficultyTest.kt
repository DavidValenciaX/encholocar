package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ln

/** Dificultad medida de los niveles ([Difficulty]) y curva que sigue de un stage a otro. */
class DifficultyTest {
    private val stages = 1..100

    /** Nivel hecho a mano: agujero centrado y, si se pide, obstáculos. */
    private fun level(
        holeR: Float = 0.08f,
        planks: List<NRect> = emptyList(),
        pegs: List<NPeg> = emptyList(),
        wind: Float = 0f,
    ) = LevelSpec(1, 0.5f, 0.35f, holeR, planks, pegs = pegs, wind = wind)

    private fun ease(stage: Int) = Difficulty.measure(LevelManager.levelFor(stage)).ease

    @Test
    fun `mide siempre la misma rejilla de tiros y da siempre lo mismo`() {
        val first = Difficulty.measure(level())
        assertEquals("81 ángulos por 21 fuerzas", 81 * 21, first.shots)
        assertEquals(first, Difficulty.measure(level()))
        assertEquals(first.wins.toFloat() / first.shots, first.ease, 0f)
        assertTrue("en un nivel despejado entran bastantes tiros", first.ease > 0.1f)
        assertTrue("pero ni mucho menos todos", first.ease < 0.5f)
    }

    @Test
    fun `un agujero mas grande es mas facil`() {
        val small = Difficulty.measure(level(holeR = 0.055f)).ease
        val medium = Difficulty.measure(level(holeR = 0.07f)).ease
        val big = Difficulty.measure(level(holeR = 0.085f)).ease
        assertTrue("$small < $medium < $big", small < medium && medium < big)
    }

    @Test
    fun `un tablon en la linea de tiro lo hace mas dificil`() {
        val open = Difficulty.measure(level()).ease
        val blocked = Difficulty.measure(level(planks = listOf(NRect(0.35f, 0.5f, 0.3f, 0.022f)))).ease
        assertTrue("con tablón $blocked, sin él $open", blocked < open * 0.8f)
    }

    @Test
    fun `una clavija sobre el agujero estorba a los tiros que caen desde arriba`() {
        val open = Difficulty.measure(level()).wins
        val guarded = Difficulty.measure(level(pegs = listOf(NPeg(0.5f, 0.24f, 0.022f)))).wins
        assertTrue("con clavija $guarded, sin ella $open", guarded < open)
    }

    @Test
    fun `un nivel tapado de lado a lado mide cero y no se da por ganable`() {
        val wall = level(planks = listOf(NRect(0f, 0.5f, 1f, 0.022f)))
        assertEquals(0, Difficulty.measure(wall).wins)
        assertEquals(0f, Difficulty.measure(wall).ease, 0f)
        assertFalse(Difficulty.winnableEverywhere(wall))
        assertTrue(Difficulty.winnableEverywhere(level()))
    }

    @Test
    fun `para darlo por ganable hace falta holgura en la pantalla estrecha y en la ancha`() {
        val open = level()
        val shots = Difficulty.measure(open).shots
        // Aunque en la ancha entre de sobra, sin holgura en la de referencia no vale
        assertFalse(Difficulty.winnableEverywhere(open, Difficulty.Measure(shots, Difficulty.MIN_WINS - 1)))
        assertTrue(Difficulty.winnableEverywhere(open, Difficulty.Measure(shots, Difficulty.MIN_WINS)))
        // Y al revés: la medida de referencia es buena, pero en la ancha no entra nada
        val wall = level(planks = listOf(NRect(0f, 0.5f, 1f, 0.022f)))
        assertFalse(Difficulty.winnableEverywhere(wall, Difficulty.Measure(shots, 500)))
    }

    @Test
    fun `la pantalla de referencia es 20 a 9 y la ancha 16 a 9`() {
        assertEquals(9f / 20f, Difficulty.REF_W / Difficulty.REF_H, 0.0001f)
        assertEquals(9f / 16f, Difficulty.WIDE_W / Difficulty.WIDE_H, 0.0001f)
        // En la de referencia el marco recorta los lados; en la ancha coincide con la pantalla
        assertTrue(World.of(level(), Difficulty.REF_W, Difficulty.REF_H).frame.left < 0f)
        assertEquals(0f, World.of(level(), Difficulty.WIDE_W, Difficulty.WIDE_H).frame.left, 0.01f)
    }

    @Test
    fun `la facilidad objetivo baja con cada stage, cada vez mas despacio, hasta un suelo`() {
        assertEquals(Difficulty.START_EASE, Difficulty.targetEase(1), 0.0001f)
        for (stage in 2..300) {
            val prev = Difficulty.targetEase(stage - 1)
            val now = Difficulty.targetEase(stage)
            assertTrue("stage $stage: no debe subir", now <= prev)
            assertTrue("stage $stage: nunca por debajo del suelo", now >= Difficulty.FLOOR_EASE)
        }
        for (stage in 2..40) {
            assertTrue("stage $stage: baja de verdad", Difficulty.targetEase(stage) < Difficulty.targetEase(stage - 1))
        }
        // Los escalones se van haciendo más pequeños
        val firstDrop = Difficulty.targetEase(1) - Difficulty.targetEase(2)
        val laterDrop = Difficulty.targetEase(20) - Difficulty.targetEase(21)
        assertTrue(laterDrop < firstDrop / 4)
        assertEquals("a la larga se queda en el suelo", Difficulty.FLOOR_EASE, Difficulty.targetEase(300), 0.0001f)
    }

    @Test
    fun `cada HALF_LIFE stages se recorre la mitad de lo que falta hasta el suelo`() {
        val gap = { stage: Int -> Difficulty.targetEase(stage) - Difficulty.FLOOR_EASE }
        assertEquals(gap(1) / 2, gap(1 + Difficulty.HALF_LIFE.toInt()), 0.0001f)
        assertEquals(gap(1) / 4, gap(1 + 2 * Difficulty.HALF_LIFE.toInt()), 0.0001f)
    }

    @Test
    fun `un stage 0 o negativo tiene el objetivo del stage 1`() {
        assertEquals(Difficulty.targetEase(1), Difficulty.targetEase(0), 0f)
        assertEquals(Difficulty.targetEase(1), Difficulty.targetEase(-7), 0f)
    }

    @Test
    fun `la facilidad medida de cada stage queda cerca de su objetivo`() {
        val tolerance = ln(LevelManager.EASE_TOLERANCE)
        val errors = stages.associateWith { abs(ln(ease(it) / Difficulty.targetEase(it))) }

        val far = errors.filterValues { it > ln(1.6f) }
        assertTrue("stages a más de un 60 % de su objetivo: ${far.keys}", far.isEmpty())

        val onTarget = errors.count { it.value <= tolerance + 0.001f }
        assertTrue("solo $onTarget de ${errors.size} stages están dentro de la tolerancia", onTarget >= errors.size * 90 / 100)

        // Mientras la curva baja deprisa (hasta el 40) el generador acierta siempre o casi
        val early = errors.filterKeys { it <= 40 }.filterValues { it > tolerance + 0.001f }
        assertTrue("stages tempranos fuera de tolerancia: ${early.keys}", early.size <= 1)
    }

    @Test
    fun `la dificultad medida sube de verdad a lo largo del juego`() {
        fun average(range: IntRange) = range.map { ease(it) }.average()
        val bands = listOf(1..3, 4..8, 9..15, 16..25, 26..40, 41..100).map { average(it) }
        bands.zipWithNext { easier, harder ->
            assertTrue("cada tramo debe ser más difícil que el anterior: $bands", harder < easier)
        }
        assertTrue("el final es al menos 5 veces más difícil que el principio: $bands", bands.last() < bands.first() / 5)
    }

    @Test
    fun `no hay saltos bruscos de dificultad entre un stage y el siguiente`() {
        for (stage in 2..100) {
            val ratio = ease(stage) / ease(stage - 1)
            assertTrue("stage $stage: ${ease(stage)} tras ${ease(stage - 1)}", ratio in 0.55f..1.8f)
        }
    }

    @Test
    fun `todos los stages se pueden ganar con holgura en las dos pantallas`() {
        for (stage in stages) {
            assertTrue("stage $stage", Difficulty.winnableEverywhere(LevelManager.levelFor(stage)))
        }
    }

    @Test
    fun `el resumen dice cuanto entra, cuanto deberia y que lleva el nivel`() {
        val bare = LevelSpec(1, 0.5f, 0.35f, 0.08f, emptyList())
        val expected = String.format(java.util.Locale.ROOT, "%.1f", Difficulty.measure(bare).ease * 100)
        assertEquals("Entra el $expected % de los tiros (objetivo 22.0 %)", Difficulty.summary(bare))

        val full = bare.copy(
            stage = 20,
            obstacles = listOf(NRect(0.2f, 0.5f, 0.2f, 0.022f), NRect(0.6f, 0.6f, 0.2f, 0.022f)),
            slopes = listOf(NSlope(0.3f, 0.55f, 0.45f, 0.58f, 0.022f)),
            pegs = listOf(NPeg(0.7f, 0.3f, 0.022f)),
        )
        val lines = Difficulty.summary(full).lines()
        assertTrue(lines[0], Regex("Entra el \\d+\\.\\d % de los tiros \\(objetivo \\d+\\.\\d %\\)").matches(lines[0]))
        assertEquals("2 tablones · 1 inclinado · 1 clavija", lines[1])
        val plural = full.copy(obstacles = full.obstacles.take(1), slopes = full.slopes + full.slopes, pegs = full.pegs + full.pegs)
        assertEquals("1 tablón · 2 inclinados · 2 clavijas", Difficulty.summary(plural).lines()[1])
    }
}

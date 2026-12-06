package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reglas del generador de niveles ([LevelManager.levelFor]) y de los checkpoints. */
class LevelManagerTest {
    private val stages = 1..300

    @Test
    fun `el agujero queda en la zona alta y centrada de la pared`() {
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            assertEquals(stage, level.stage)
            assertTrue("stage $stage: holeU ${level.holeU}", level.holeU in 0.25f..0.75f)
            assertTrue("stage $stage: holeV ${level.holeV}", level.holeV in 0.22f..0.42f)
            // Entero dentro de la pared del boceto (u 0.06..0.94, v 0.12..mostrador)
            val rv = level.holeR * World.FRAME_ASPECT
            assertTrue(level.holeU - level.holeR > 0.06f && level.holeU + level.holeR < 0.94f)
            assertTrue(level.holeV - rv > 0.12f && level.holeV + rv < LevelManager.COUNTER_V)
        }
    }

    @Test
    fun `el agujero se hace mas pequeno al avanzar, hasta un minimo`() {
        assertEquals(0.085f, LevelManager.levelFor(1).holeR, 0.0001f)
        assertEquals(0.083f, LevelManager.levelFor(2).holeR, 0.0001f)
        for (stage in 2..300) {
            val prev = LevelManager.levelFor(stage - 1).holeR
            val now = LevelManager.levelFor(stage).holeR
            assertTrue("stage $stage: no debe crecer", now <= prev)
            assertTrue("stage $stage: mínimo 0.06", now >= 0.06f)
        }
        assertEquals(0.06f, LevelManager.levelFor(300).holeR, 0.0001f)
    }

    @Test
    fun `los tablones aparecen de forma progresiva`() {
        assertEquals(0, LevelManager.levelFor(1).obstacles.size)
        assertEquals(1, LevelManager.levelFor(2).obstacles.size)
        assertEquals(1, LevelManager.levelFor(3).obstacles.size)
        for (stage in 4..300) assertEquals("stage $stage", 2, LevelManager.levelFor(stage).obstacles.size)
    }

    @Test
    fun `los tablones quedan entre el agujero y el mostrador`() {
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            val rv = level.holeR * World.FRAME_ASPECT
            level.obstacles.forEach { o ->
                assertTrue("stage $stage: tablón con tamaño", o.w > 0f && o.h > 0f)
                assertTrue("stage $stage: dentro de la pared", o.u >= 0.12f && o.u + o.w <= 0.88f)
                assertTrue("stage $stage: por debajo del agujero", o.v > level.holeV + rv)
                assertTrue("stage $stage: por encima del mostrador", o.v + o.h < LevelManager.COUNTER_V)
            }
        }
    }

    /** Los stages en los que el primer intento del generador daba tablones encimados o pegados. */
    private val regenerated = listOf(
        147, 157, 229, 246, 256, 281, 301, 317, 379, 414, 423, 484, 580, 665, 743, 803, 895, 950,
    )

    @Test
    fun `ningun nivel tiene tablones encimados ni pegados`() {
        for (stage in 1..3000) {
            val planks = LevelManager.levelFor(stage).obstacles.sortedBy { it.v }
            if (stage >= 4) assertEquals("stage $stage: se quedó sin su segundo tablón", 2, planks.size)
            planks.zipWithNext { a, b ->
                val horizontal = a.u < b.u + b.w && b.u < a.u + a.w
                val gap = b.v - (a.v + a.h)
                assertTrue("stage $stage: tablones a $gap", !horizontal || gap >= LevelManager.MIN_PLANK_GAP)
            }
        }
    }

    @Test
    fun `los stages que salian con tablones fundidos ahora estan bien`() {
        // Regresión: en estos ocho los dos tablones se pisaban y se veían como uno solo
        for (stage in listOf(147, 246, 317, 414, 423, 803, 895, 950)) {
            assertTrue("stage $stage", !LevelManager.hasOverlaps(LevelManager.levelFor(stage)))
        }
    }

    @Test
    fun `detecta tablones encimados o casi pegados, y solo esos`() {
        fun level(vararg planks: NRect) = LevelSpec(9, 0.5f, 0.3f, 0.07f, planks.toList())
        val top = NRect(0.30f, 0.50f, 0.25f, 0.022f) // ocupa u 0.30..0.55, v 0.50..0.522

        assertTrue("uno encima del otro", LevelManager.hasOverlaps(level(top, NRect(0.40f, 0.51f, 0.2f, 0.022f))))
        assertTrue("pegados: 0.002 de hueco", LevelManager.hasOverlaps(level(top, NRect(0.40f, 0.524f, 0.2f, 0.022f))))
        assertTrue("da igual el orden", LevelManager.hasOverlaps(level(NRect(0.40f, 0.524f, 0.2f, 0.022f), top)))

        assertTrue("separados en vertical", !LevelManager.hasOverlaps(level(top, NRect(0.40f, 0.60f, 0.2f, 0.022f))))
        assertTrue("a la misma altura pero lado a lado", !LevelManager.hasOverlaps(level(top, NRect(0.60f, 0.51f, 0.2f, 0.022f))))
        assertTrue("un solo tablón", !LevelManager.hasOverlaps(level(top)))
        assertTrue("sin tablones", !LevelManager.hasOverlaps(level()))
    }

    /**
     * Regenerar solo toca a los niveles defectuosos: el primer intento usa la semilla de siempre,
     * así los fondos ya generados de los demás stages siguen valiendo sin subir LAYOUT_VERSION.
     * Si esta lista cambia, es que ha cambiado la disposición de algún stage.
     */
    @Test
    fun `regenerar solo cambia los niveles que salian mal`() {
        val firstTry = { stage: Int ->
            // El generador original, tal cual estaba antes de regenerar
            val rnd = kotlin.random.Random(stage * 7919 + LevelManager.LAYOUT_VERSION)
            fun range(a: Float, b: Float) = a + rnd.nextFloat() * (b - a)
            val holeU = range(0.25f, 0.75f)
            val holeV = range(0.22f, 0.42f)
            val planks = mutableListOf<NRect>()
            if (stage >= 2) { val w = range(0.22f, 0.32f); planks += NRect(range(0.12f, 0.88f - w), range(holeV + 0.12f, 0.55f), w, 0.022f) }
            if (stage >= 4) { val w = range(0.18f, 0.26f); planks += NRect(range(0.12f, 0.88f - w), range(0.56f, 0.64f), w, 0.022f) }
            LevelSpec(stage, holeU, holeV, (0.085f - 0.002f * (stage - 1)).coerceAtLeast(0.06f), planks)
        }
        val changed = (1..1000).filter { LevelManager.levelFor(it) != firstTry(it) }
        assertEquals(regenerated, changed)
    }

    @Test
    fun `la bola sale del mostrador, por debajo de cualquier tablon`() {
        assertTrue(LevelManager.START_V > LevelManager.COUNTER_V)
        assertEquals(0.5f, LevelManager.START_U, 0f)
        for (stage in stages) {
            LevelManager.levelFor(stage).obstacles.forEach {
                assertTrue("stage $stage", it.v + it.h < LevelManager.START_V)
            }
        }
    }

    @Test
    fun `los niveles varian de un stage a otro`() {
        val positions = stages.map { LevelManager.levelFor(it).let { l -> l.holeU to l.holeV } }.toSet()
        assertEquals("cada stage debería tener su propia posición del agujero", stages.count(), positions.size)

        // Y el agujero recorre de verdad toda su zona, no se queda en un rincón
        val us = stages.map { LevelManager.levelFor(it).holeU }
        val vs = stages.map { LevelManager.levelFor(it).holeV }
        assertTrue(us.min() < 0.30f && us.max() > 0.70f)
        assertTrue(vs.min() < 0.25f && vs.max() > 0.39f)
    }

    /**
     * Los fondos generados se guardan en caché y están pintados para la disposición exacta de cada
     * nivel. Si este test falla es que [LevelManager.levelFor] ha cambiado: sube
     * LAYOUT_VERSION (para descartar los fondos viejos) y actualiza los valores de aquí.
     */
    @Test
    fun `la disposicion de los niveles no cambia sin subir LAYOUT_VERSION`() {
        assertEquals("actualiza este test junto con LAYOUT_VERSION", 3, LevelManager.LAYOUT_VERSION)

        val s1 = LevelManager.levelFor(1)
        assertEquals(0.6868669f, s1.holeU, 1e-6f)
        assertEquals(0.26786786f, s1.holeV, 1e-6f)

        val s4 = LevelManager.levelFor(4)
        assertEquals(0.55003357f, s4.holeU, 1e-6f)
        assertEquals(0.30401745f, s4.holeV, 1e-6f)
        assertEquals(NRect(0.57125294f, 0.49824384f, 0.30026817f, 0.022f), s4.obstacles[0])
        assertEquals(NRect(0.63940334f, 0.63471186f, 0.2165111f, 0.022f), s4.obstacles[1])
    }

    @Test
    fun `checkpoint cada 5 stages - 1, 6, 11`() {
        assertEquals(5, CHECKPOINT_INTERVAL)
        val expected = mapOf(
            1 to 1, 2 to 1, 5 to 1,
            6 to 6, 7 to 6, 10 to 6,
            11 to 11, 15 to 11, 16 to 16,
            100 to 96, 101 to 101,
        )
        expected.forEach { (stage, checkpoint) -> assertEquals("stage $stage", checkpoint, checkpointFor(stage)) }
    }

    @Test
    fun `el checkpoint nunca queda por delante y nunca a mas de 4 stages`() {
        for (stage in 1..500) {
            val checkpoint = checkpointFor(stage)
            assertTrue(checkpoint in (stage - 4)..stage)
            assertEquals("un checkpoint es su propio checkpoint", checkpoint, checkpointFor(checkpoint))
            assertEquals(1, checkpoint % CHECKPOINT_INTERVAL)
        }
        assertNotEquals(checkpointFor(5), checkpointFor(6))
    }
}

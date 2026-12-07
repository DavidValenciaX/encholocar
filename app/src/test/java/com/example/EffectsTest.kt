package com.example

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chispas de celebración y estela de la bola ([Effects]). */
class EffectsTest {
    private val center = Offset(300f, 400f)

    @Test
    fun `una rafaga saca las chispas pedidas desde el centro, en todas direcciones`() {
        val sparks = Effects.burst(center, count = 60, speed = 20f, seed = 7)

        assertEquals(60, sparks.size)
        sparks.forEach {
            assertEquals(center, it.pos)
            assertEquals(1f, it.life, 0f)
            assertTrue("velocidad ${it.vel.getDistance()}", it.vel.getDistance() in 5.9f..20.01f)
            assertTrue(it.tint in 0 until Effects.TINTS)
        }
        assertTrue("hacia arriba y hacia abajo", sparks.any { it.vel.y < 0 } && sparks.any { it.vel.y > 0 })
        assertTrue("hacia los dos lados", sparks.any { it.vel.x < 0 } && sparks.any { it.vel.x > 0 })
        assertEquals("de todos los colores", Effects.TINTS, sparks.map { it.tint }.toSet().size)
    }

    @Test
    fun `la misma semilla da las mismas chispas y otra semilla, otras`() {
        assertEquals(Effects.burst(center, 20, 10f, seed = 3), Effects.burst(center, 20, 10f, seed = 3))
        assertNotEquals(Effects.burst(center, 20, 10f, seed = 3), Effects.burst(center, 20, 10f, seed = 4))
        assertTrue(Effects.burst(center, 0, 10f, seed = 3).isEmpty())
    }

    @Test
    fun `cada frame las chispas se mueven, caen y se apagan un poco`() {
        val spark = Spark(Offset(100f, 100f), Offset(4f, -6f), 1f, 2)

        val next = Effects.step(listOf(spark), gravity = 0.5f).single()

        assertEquals(Offset(104f, 94f), next.pos)
        assertEquals(Offset(4f, -5.5f), next.vel)
        assertEquals(1f - Effects.SPARK_FADE, next.life, 0.0001f)
        assertEquals(2, next.tint)
    }

    @Test
    fun `las chispas desaparecen al apagarse, en menos de un segundo`() {
        var sparks = Effects.burst(center, Effects.HOLE_SPARKS, 20f, seed = 1)
        var frames = 0
        while (sparks.isNotEmpty()) {
            sparks = Effects.step(sparks, 0.4f)
            frames++
            assertTrue("no se apagan nunca", frames < 1000)
        }
        assertTrue("duraron $frames frames", frames in 40..60)
        assertTrue(Effects.step(emptyList(), 0.4f).isEmpty())
    }

    @Test
    fun `la estela guarda solo las ultimas posiciones, la mas nueva al final`() {
        var trail = emptyList<Offset>()
        for (i in 1..30) trail = Effects.trail(trail, Offset(i.toFloat(), 0f))

        assertEquals(Effects.TRAIL_LENGTH, trail.size)
        assertEquals(Offset(30f, 0f), trail.last())
        assertEquals(Offset(30f - Effects.TRAIL_LENGTH + 1, 0f), trail.first())
        assertEquals(listOf(Offset(1f, 2f)), Effects.trail(emptyList(), Offset(1f, 2f)))
    }
}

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

    @Test
    fun `la fuerza del viento va de cero a cinco flechas y crece con el viento`() {
        assertEquals("sin viento", 0, Effects.windLevel(0f))
        assertEquals("un viento que el marcador no anuncia", 0, Effects.windLevel(0.004f))
        assertEquals("el más flojo que se anuncia ya enciende una", 1, Effects.windLevel(0.006f))
        assertEquals(1, Effects.windLevel(0.03f))
        assertEquals(3, Effects.windLevel(0.08f))
        assertEquals(Effects.WIND_LEVELS, Effects.windLevel(LevelManager.MAX_WIND))
        assertEquals("no pasa del máximo", Effects.WIND_LEVELS, Effects.windLevel(0.5f))

        val levels = (0..140).map { Effects.windLevel(it / 1000f) }
        assertEquals("nunca baja al subir el viento", levels.sorted(), levels)
        assertEquals("pasa por todas las fuerzas", (0..Effects.WIND_LEVELS).toList(), levels.distinct())
    }

    @Test
    fun `el viento hacia la izquierda tiene la misma fuerza que hacia la derecha`() {
        for (i in 0..140) assertEquals(Effects.windLevel(i / 1000f), Effects.windLevel(-i / 1000f))
    }

    @Test
    fun `las flechas se encienden desde el lado del que viene el viento`() {
        assertEquals(listOf(false, false, false, false, false), Effects.windArrows(0f))
        assertEquals(listOf(true, true, true, false, false), Effects.windArrows(0.08f))
        assertEquals(listOf(false, false, true, true, true), Effects.windArrows(-0.08f))
        assertEquals(listOf(true, false, false, false, false), Effects.windArrows(0.03f))
        assertEquals(listOf(false, false, false, false, true), Effects.windArrows(-0.03f))
        assertEquals(List(Effects.WIND_LEVELS) { true }, Effects.windArrows(-LevelManager.MAX_WIND))
    }

    @Test
    fun `el indicador se describe con su fuerza y su sentido, y sin viento no hay descripcion`() {
        assertEquals(null, Effects.windDescription(0f))
        assertEquals(null, Effects.windDescription(-0.004f))
        assertEquals("Viento de fuerza 3 de 5 hacia la derecha", Effects.windDescription(0.08f))
        assertEquals("Viento de fuerza 5 de 5 hacia la izquierda", Effects.windDescription(-0.14f))
    }

    @Test
    fun `los stages con viento usan varias fuerzas del indicador`() {
        val levels = (LevelManager.FIRST_WIND_STAGE..LevelManager.FIRST_WIND_STAGE + 40)
            .map { Effects.windLevel(LevelManager.levelFor(it).wind) }
        assertTrue("fuerzas $levels", levels.all { it in 1..Effects.WIND_LEVELS })
        assertTrue("fuerzas distintas: ${levels.toSet()}", levels.toSet().size >= 3)
    }
}

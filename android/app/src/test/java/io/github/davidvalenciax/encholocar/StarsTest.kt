package io.github.davidvalenciax.encholocar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Estrellas de cada nivel, retos y progreso de la partida ([Stars], [Challenge], [Progress]). */
class StarsTest {
    private val fewBounces = Challenge(atMost = true, bounces = 1)
    private val manyBounces = Challenge(atMost = false, bounces = 3)

    @Test
    fun `un reto de pocos rebotes se cumple hasta ese numero y uno de muchos desde ese numero`() {
        assertTrue(fewBounces.metBy(0))
        assertTrue(fewBounces.metBy(1))
        assertFalse(fewBounces.metBy(2))

        assertFalse(manyBounces.metBy(2))
        assertTrue(manyBounces.metBy(3))
        assertTrue(manyBounces.metBy(9))

        assertTrue("el reto de los niveles hechos a mano lo cumple cualquier tiro", Challenge.NONE.metBy(0))
        assertTrue(Challenge.NONE.metBy(7))
    }

    @Test
    fun `el reto se explica con palabras`() {
        assertEquals("sin tocar nada", Challenge(atMost = true, bounces = 0).label)
        assertEquals("con 1 rebote como mucho", fewBounces.label)
        assertEquals("con 2 rebotes como mucho", Challenge(atMost = true, bounces = 2).label)
        assertEquals("de carambola", Challenge(atMost = false, bounces = 1).label)
        assertEquals("con 3 rebotes o más", manyBounces.label)
        assertEquals("Reto: entra con 3 rebotes o más", Stars.challengeLabel(manyBounces))
    }

    @Test
    fun `encholocar da una estrella, hacerlo a la primera otra y cumplir el reto otra`() {
        assertEquals("tras fallar y sin cumplir el reto", 1, Stars.earned(misses = 2, bounces = 4, challenge = fewBounces))
        assertEquals("a la primera, sin reto", 2, Stars.earned(misses = 0, bounces = 4, challenge = fewBounces))
        assertEquals("con el reto, tras fallar", 2, Stars.earned(misses = 1, bounces = 1, challenge = fewBounces))
        assertEquals(3, Stars.earned(misses = 0, bounces = 0, challenge = fewBounces))
        assertEquals(3, Stars.MAX)
    }

    @Test
    fun `las estrellas se pintan llenas o huecas, siempre tres`() {
        assertEquals("★☆☆", Stars.text(1))
        assertEquals("★★☆", Stars.text(2))
        assertEquals("★★★", Stars.text(3))
        assertEquals("☆☆☆", Stars.text(0))
        assertEquals("nunca más de tres", "★★★", Stars.text(8))
        assertEquals("ni menos de cero", "☆☆☆", Stars.text(-1))
    }

    @Test
    fun `el marcador dice el mundo, el puesto dentro de el y si es el jefe`() {
        assertEquals("Mundo 1 · 1/10", Stars.worldLabel(1))
        assertEquals("Mundo 1 · 9/10", Stars.worldLabel(9))
        assertEquals("Mundo 1 · 10/10 · 👑 Jefe", Stars.worldLabel(10))
        assertEquals("Mundo 2 · 1/10", Stars.worldLabel(11))
        assertEquals("Mundo 7 · 10/10 · 👑 Jefe", Stars.worldLabel(70))
    }

    @Test
    fun `el total suma la mejor marca de cada stage - repetir solo cuenta si se mejora`() {
        var progress = Progress()
        assertEquals(0, progress.total)

        progress = progress.afterWin(stage = 1, stars = 2, firstTry = true)
        progress = progress.afterWin(stage = 2, stars = 1, firstTry = false)
        assertEquals(3, progress.total)

        progress = progress.afterWin(stage = 2, stars = 3, firstTry = true)
        assertEquals("mejora la marca del stage 2", 5, progress.total)

        progress = progress.afterWin(stage = 1, stars = 1, firstTry = false)
        assertEquals("una marca peor no quita estrellas", 5, progress.total)
        assertEquals(mapOf(1 to 2, 2 to 3), progress.best)
    }

    @Test
    fun `la racha cuenta niveles seguidos a la primera y se corta al fallar o perder`() {
        var progress = Progress()
        repeat(3) { progress = progress.afterWin(stage = it + 1, stars = 2, firstTry = true) }
        assertEquals(3, progress.streak)

        assertEquals("ganar tras haber fallado corta la racha", 0, progress.afterWin(4, 1, firstTry = false).streak)

        val lost = progress.afterGameOver()
        assertEquals("un game over también", 0, lost.streak)
        assertEquals("pero las estrellas se conservan", progress.total, lost.total)
        assertEquals(1, lost.afterWin(4, 2, firstTry = true).streak)
    }

    @Test
    fun `la partida se guarda como numeros y se recupera igual`() {
        val progress = Progress().afterWin(1, 3, firstTry = true).afterWin(2, 2, firstTry = true).afterWin(7, 1, firstTry = false)

        val restored = Progress.fromArray(progress.toArray())

        assertEquals(progress, restored)
        assertEquals(6, restored.total)
        assertEquals(Progress(), Progress.fromArray(Progress().toArray()))
    }

    @Test
    fun `una partida guardada que no se entiende empieza de cero en vez de romper`() {
        assertEquals(Progress(), Progress.fromArray(null))
        assertEquals(Progress(), Progress.fromArray(intArrayOf()))
        assertEquals("un stage sin su marca", Progress(), Progress.fromArray(intArrayOf(2, 5)))
    }
}

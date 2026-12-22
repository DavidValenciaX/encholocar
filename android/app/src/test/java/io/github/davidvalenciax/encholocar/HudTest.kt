package io.github.davidvalenciax.encholocar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lo que dice y cómo se reparte el marcador del juego ([Hud]). */
class HudTest {
    private val fewBounces = Challenge(atMost = true, bounces = 1)
    private val manyBounces = Challenge(atMost = false, bounces = 3)

    @Test
    fun `el titulo del marcador dice el nivel`() {
        assertEquals("Nivel 1", Hud.title(1))
        assertEquals("Nivel 27", Hud.title(27))
    }

    @Test
    fun `la barra del mundo tiene un segmento por stage, con los hechos, el actual y los que faltan`() {
        val slots = Hud.worldSlots(7)
        assertEquals(Difficulty.WORLD_SIZE, slots.size)
        assertEquals((1..10).toList(), slots.map { it.stage })
        assertEquals(List(6) { Hud.Progress.DONE }, slots.take(6).map { it.progress })
        assertEquals(Hud.Progress.CURRENT, slots[6].progress)
        assertEquals(List(3) { Hud.Progress.PENDING }, slots.drop(7).map { it.progress })
    }

    @Test
    fun `el primer stage de un mundo no tiene ninguno hecho`() {
        val slots = Hud.worldSlots(11)
        assertEquals((11..20).toList(), slots.map { it.stage })
        assertEquals(Hud.Progress.CURRENT, slots.first().progress)
        assertTrue(slots.drop(1).all { it.progress == Hud.Progress.PENDING })
    }

    @Test
    fun `el jefe del mundo esta hecho del todo solo al llegar a el`() {
        val slots = Hud.worldSlots(10)
        assertEquals(Hud.Progress.CURRENT, slots.last().progress)
        assertTrue(slots.dropLast(1).all { it.progress == Hud.Progress.DONE })
    }

    @Test
    fun `la barra marca los checkpoints y el jefe del mundo`() {
        for (stage in listOf(1, 5, 6, 10, 13, 70)) {
            val slots = Hud.worldSlots(stage)
            assertEquals("stage $stage", slots.filter { it.stage == checkpointFor(it.stage) }, slots.filter { it.checkpoint })
            assertEquals("un solo jefe, al final", listOf(slots.last()), slots.filter { it.boss })
        }
        assertEquals(listOf(1, 6), Hud.worldSlots(3).filter { it.checkpoint }.map { it.stage })
        assertEquals(listOf(21, 26), Hud.worldSlots(30).filter { it.checkpoint }.map { it.stage })
    }

    @Test
    fun `la barra del mundo en palabras dice el puesto, el jefe y el checkpoint`() {
        assertEquals("Mundo 1 · 7/10 · Checkpoint: nivel 6", Hud.worldDescription(7))
        assertEquals("Mundo 1 · 10/10 · 👑 Jefe · Checkpoint: nivel 6", Hud.worldDescription(10))
        assertEquals("Mundo 2 · 1/10 · Checkpoint: nivel 11", Hud.worldDescription(11))
    }

    @Test
    fun `una bolita por intento, encendidas las que quedan`() {
        assertEquals(listOf(true, true, true), Hud.attemptDots(3, devMode = false))
        assertEquals(listOf(true, false, false), Hud.attemptDots(1, devMode = false))
        assertEquals(listOf(false, false, false), Hud.attemptDots(0, devMode = false))
        assertEquals(ATTEMPTS, Hud.attemptDots(2, devMode = false)!!.size)
        assertNull("en modo dev son infinitos", Hud.attemptDots(3, devMode = true))
    }

    @Test
    fun `el contador de rebotes dice si ya se cumple el reto`() {
        assertEquals(Hud.BounceCount("0 rebotes", false), Hud.bounceCount(manyBounces, 0))
        assertEquals(Hud.BounceCount("1 rebote", false), Hud.bounceCount(manyBounces, 1))
        assertEquals(Hud.BounceCount("3 rebotes", true), Hud.bounceCount(manyBounces, 3))
        assertEquals(Hud.BounceCount("1 rebote", true), Hud.bounceCount(fewBounces, 1))
        assertEquals("pasarse de rebotes lo incumple", Hud.BounceCount("2 rebotes", false), Hud.bounceCount(fewBounces, 2))
    }

    @Test
    fun `la lista de estrellas dice cual se consiguio y cuadra con las ganadas`() {
        assertEquals(
            listOf(
                Hud.StarLine("Encholocado", true),
                Hud.StarLine("A la primera", false),
                Hud.StarLine("Reto: entra con 3 rebotes o más", true),
            ),
            Hud.starChecklist(misses = 1, bounces = 4, challenge = manyBounces),
        )
        for (misses in 0..2) for (bounces in 0..5) for (challenge in listOf(fewBounces, manyBounces)) {
            val lines = Hud.starChecklist(misses, bounces, challenge)
            assertEquals(Stars.MAX, lines.size)
            assertEquals(Stars.earned(misses, bounces, challenge), lines.count { it.earned })
        }
    }

    @Test
    fun `cada linea de estrella se describe con si se consiguio`() {
        assertEquals("A la primera: conseguida", Hud.StarLine("A la primera", true).description)
        assertEquals("A la primera: sin conseguir", Hud.StarLine("A la primera", false).description)
    }

    @Test
    fun `el error del fondo solo da detalles tecnicos en los builds de desarrollo`() {
        assertEquals("No se pudo pintar el puesto", Hud.backgroundError("Falta la API key", debug = false))
        assertEquals("No se pudo pintar el puesto: Falta la API key", Hud.backgroundError("Falta la API key", debug = true))
        assertEquals("sin mensaje, nada que añadir", "No se pudo pintar el puesto", Hud.backgroundError(null, debug = true))
        assertEquals("No se pudo pintar el puesto", Hud.backgroundError("  ", debug = true))
    }

    @Test
    fun `los avisos hablan de niveles, no de stages`() {
        val texts = listOf(
            Hud.title(6), Hud.worldDescription(6), Hud.checkpointBanner(6), Hud.backToCheckpoint(6), Hud.retry(6),
            preparingLabel(6), Hud.NEXT_LEVEL, PREV_LEVEL, NEXT_LEVEL_DEV,
        )
        texts.forEach { assertFalse(it, "stage" in it.lowercase()) }
        assertEquals("🚩 Checkpoint · Nivel 6", Hud.checkpointBanner(6))
        assertEquals("Reintentar desde el nivel 6", Hud.retry(6))
        assertEquals("Vuelves al nivel 6 (checkpoint)", Hud.backToCheckpoint(6))
        assertEquals("Preparando nivel 6…", preparingLabel(6))
    }

    @Test
    fun `el boton del recompensado dice que es un anuncio y lo que da a cambio`() {
        assertEquals("🎬 Ver un anuncio y seguir con 3 intentos", Hud.CONTINUE_WITH_AD)
        assertTrue("anuncio" in Hud.CONTINUE_WITH_AD.lowercase())
        assertTrue("$ATTEMPTS intentos" in Hud.CONTINUE_WITH_AD)
        assertFalse("stage" in Hud.CONTINUE_WITH_AD.lowercase())
    }

    @Test
    fun `la racha solo se celebra desde dos seguidos`() {
        assertNull(Hud.streakLabel(0))
        assertNull(Hud.streakLabel(1))
        assertEquals("🔥 2 seguidos a la primera", Hud.streakLabel(2))
    }

    @Test
    fun `las estrellas guardadas se recuerdan al perder`() {
        assertEquals("Tus ★ 12 se conservan", Hud.starsKept(12))
    }
}

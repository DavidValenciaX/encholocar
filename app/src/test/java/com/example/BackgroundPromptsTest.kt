package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Prompts y cajas que se envían a los modelos de imagen ([BackgroundPrompts]). */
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

    @Test
    fun `el prompt de FLUX dice cuantos tablones hay`() {
        val none = BackgroundPrompts.flux(LevelManager.levelFor(1))
        assertTrue("No planks or shelves cross the wall." in none)
        assertTrue("<plank_1>" !in none)

        val one = BackgroundPrompts.flux(LevelManager.levelFor(2))
        assertTrue("exactly 1 short wooden plank(s) <plank_1> and no other" in one)
        assertTrue("<plank_2>" !in one)

        val two = BackgroundPrompts.flux(LevelManager.levelFor(4))
        assertTrue("exactly 2 short wooden plank(s) <plank_1> <plank_2> and no other" in two)
    }

    @Test
    fun `el prompt de Gemini lleva las cajas en el texto y pide no dibujarlas`() {
        for (stage in listOf(1, 4)) {
            val level = LevelManager.levelFor(stage)
            val prompt = BackgroundPrompts.gemini(level)
            BackgroundPrompts.elementsFor(level).forEach {
                assertTrue("falta la caja de ${it.id}", "${it.id} ${it.box}: ${it.desc}" in prompt)
            }
            assertTrue("[ymin, xmin, ymax, xmax] on a 0-1000 grid" in prompt)
            assertTrue("never draw boxes" in prompt)
            assertTrue(BackgroundPrompts.themeFor(stage).booth in prompt)
            assertTrue(BackgroundPrompts.themeFor(stage).mural in prompt)
        }
        // Los tablones solo se describen si el nivel los tiene
        assertTrue("light-tan horizontal bar" !in BackgroundPrompts.gemini(LevelManager.levelFor(1)))
        assertTrue("light-tan horizontal bar" in BackgroundPrompts.gemini(LevelManager.levelFor(2)))
    }

    @Test
    fun `los dos prompts mantienen las reglas del juego`() {
        for (stage in listOf(1, 3, 8, 40)) {
            val level = LevelManager.levelFor(stage)
            val flux = BackgroundPrompts.flux(level)
            val gemini = BackgroundPrompts.gemini(level)
            for (prompt in listOf(flux, gemini)) {
                assertTrue("debe ser POV de ball toss", "first-person POV" in prompt && "ball toss" in prompt)
                assertTrue("sin bolas pintadas (la del juego se dibuja encima)", Regex("[Nn]o balls").containsMatchIn(prompt))
                assertTrue("sin manos", "no hands" in prompt)
                assertTrue("un único objetivo", "no other hole" in prompt || "no other holes" in prompt)
            }
            assertTrue("sin texto", "no text, letters, words, signs or numbers" in flux)
            assertTrue("sin texto", "no readable text or numbers" in gemini)
            assertTrue("el boceto es la referencia", flux.startsWith("In <ref_image_0>"))
        }
    }

    @Test
    fun `los elementos van en orden pared, agujero, tablones y mostrador`() {
        val ids = BackgroundPrompts.elementsFor(LevelManager.levelFor(4)).map { it.id }
        assertEquals(listOf("wall_1", "hole_1", "plank_1", "plank_2", "counter_1"), ids)

        // Las cajas de los tablones coinciden con los obstáculos del nivel
        val level = LevelManager.levelFor(4)
        val planks = BackgroundPrompts.elementsFor(level).filter { it.id.startsWith("plank_") }
        level.obstacles.zip(planks).forEach { (o, e) ->
            val (top, left, bottom, right) = e.box
            assertEquals(o.v * 1000, top.toFloat(), 1f)
            assertEquals(o.u * 1000, left.toFloat(), 1f)
            assertEquals((o.v + o.h) * 1000, bottom.toFloat(), 1f)
            assertEquals((o.u + o.w) * 1000, right.toFloat(), 1f)
        }
        // El mostrador ocupa toda la franja inferior
        assertEquals(listOf(700, 0, 1000, 1000), BackgroundPrompts.elementsFor(level).last().box)
    }

    @Test
    fun `cada pieza de ambientacion es unica y los murales describen un solo motivo`() {
        val themes = (1..BackgroundPrompts.pieceCounts.reduce(Int::times)).map { BackgroundPrompts.themeFor(it) }
        assertEquals("murales duplicados", BackgroundPrompts.pieceCounts[1], themes.map { it.mural }.toSet().size)
        assertEquals("combinaciones puesto + luz", BackgroundPrompts.pieceCounts[0] * BackgroundPrompts.pieceCounts[2],
            themes.map { it.booth }.toSet().size)
        themes.map { it.mural }.toSet().forEach {
            assertTrue("el mural debe nombrar un motivo en singular (one ...): $it", Regex("\\bone\\b").containsMatchIn(it))
        }
        themes.take(70).forEach {
            assertTrue("comillas romperían el JSON: $it", '"' !in it.booth && '"' !in it.mural)
        }
    }

    @Test
    fun `la ambientacion acepta cualquier stage sin fallar`() {
        // mod() y no %: un stage 0 o negativo no debe dar índice negativo
        for (stage in listOf(0, -5, 1, 2170, 2171, 100_000)) BackgroundPrompts.themeFor(stage)
        assertEquals(BackgroundPrompts.themeFor(1), BackgroundPrompts.themeFor(2171))
    }
}

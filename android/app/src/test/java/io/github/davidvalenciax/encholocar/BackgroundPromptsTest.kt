package io.github.davidvalenciax.encholocar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Prompts que se envían a los modelos de imagen ([BackgroundPrompts]): el fondo y las texturas. */
class BackgroundPromptsTest {
    /** Stages que recorren todas las piezas de las tres listas (puestos, murales y luces). */
    private val allPieces = 1..BackgroundPrompts.pieceCounts.max()

    @Test
    fun `hay murales para muchos niveles sin repetir`() {
        val (booths, murals, lights) = BackgroundPrompts.pieceCounts
        assertEquals("un mural no vuelve hasta pasados 61 niveles", 61, murals)
        assertEquals("la ambientación completa se repite cada 4270 niveles", 4270, booths * murals * lights)
    }

    @Test
    fun `los murales no piden personas ni animales, que el modelo repite para llenar la pared`() {
        val banned = Regex("\\b(figures?|people|faces?|characters?|animals?|crowd|cowboys?|clowns?|pirates?)\\b")
        for (stage in allPieces) {
            val theme = BackgroundPrompts.themeFor(stage)
            listOf(theme.booth, theme.mural).forEach {
                assertTrue("stage $stage pide '${banned.find(it)?.value}': $it", banned.find(it) == null)
            }
            // Las únicas menciones en el prompt completo son para prohibirlos
            val prompt = BackgroundPrompts.scene(stage)
            banned.findAll(prompt).forEach { m ->
                val before = prompt.substring(maxOf(0, m.range.first - 45), m.range.first)
                assertTrue("stage $stage: '${m.value}' sin negación delante: ...$before",
                    Regex("\\b(no|without|No)\\b").containsMatchIn(before))
            }
        }
    }

    @Test
    fun `ningun puesto, mural, luz ni madera da miedo porque el juego es para todas las edades`() {
        // La revisión de imágenes rechaza todo lo que asuste (backend/src/review.ts): si el prompt
        // lo pide, se generaría y descartaría la imagen una y otra vez. Las calabazas, aunque no estén talladas,
        // le recuerdan a Halloween (así se quedó sin fondo el stage 5)
        val scary = Regex("(?i)\\b(spooky|haunted|halloween|horror|creepy|eerie|ghosts?|skulls?|skeletons?|witch(es)?|monsters?|zombies?|vampires?|graveyards?|cemetery|twisted|pumpkins?|jack-o)\\b")
        for (stage in allPieces) {
            val prompts = listOf(BackgroundPrompts.scene(stage)) + Material.entries.map { BackgroundPrompts.texture(it, stage) }
            prompts.forEach { assertTrue("stage $stage pide '${scary.find(it)?.value}': $it", scary.find(it) == null) }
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
    fun `cada pieza de ambientacion es unica y los murales describen un solo motivo`() {
        val themes = (1..BackgroundPrompts.pieceCounts.reduce(Int::times)).map { BackgroundPrompts.themeFor(it) }
        assertEquals("murales duplicados", BackgroundPrompts.pieceCounts[1], themes.map { it.mural }.toSet().size)
        assertEquals("combinaciones puesto + luz", BackgroundPrompts.pieceCounts[0] * BackgroundPrompts.pieceCounts[2],
            themes.map { it.booth }.toSet().size)
        themes.map { it.mural }.toSet().forEach {
            assertTrue("el mural debe nombrar un motivo en singular (one ...): $it", Regex("\\bone\\b").containsMatchIn(it))
        }
        themes.take(allPieces.last).forEach {
            assertTrue("comillas romperían el JSON: $it", '"' !in it.booth && '"' !in it.mural)
        }
    }

    @Test
    fun `la ambientacion acepta cualquier stage sin fallar`() {
        // mod() y no %: un stage 0 o negativo no debe dar índice negativo
        for (stage in listOf(0, -5, 1, 4270, 4271, 100_000)) {
            BackgroundPrompts.themeFor(stage)
            BackgroundPrompts.scene(stage)
            Material.entries.forEach { BackgroundPrompts.texture(it, stage) }
            assertTrue(BackgroundPrompts.boothIndex(stage) in 0 until BackgroundPrompts.boothCount)
        }
        assertEquals(BackgroundPrompts.themeFor(1), BackgroundPrompts.themeFor(4271))
    }

    // ---- Fondo: el puesto vacío ----

    @Test
    fun `el fondo lleva el puesto y el mural del stage y conserva el encuadre del boceto`() {
        for (stage in listOf(1, 2, 9, 33, 500)) {
            val theme = BackgroundPrompts.themeFor(stage)
            val scene = BackgroundPrompts.scene(stage)
            assertTrue("stage $stage: puesto", theme.booth in scene)
            assertTrue("stage $stage: mural", theme.mural in scene)
            assertTrue("stage $stage: parte del boceto", scene.startsWith("Turn this rough color sketch"))
            assertTrue("stage $stage: toldo, pared y mostrador en su sitio",
                "awning" in scene && "back wall" in scene && "counter" in scene && "exactly where they are" in scene)
        }
        assertNotEquals(BackgroundPrompts.scene(1), BackgroundPrompts.scene(2))
        assertEquals("mismo stage, mismo prompt", BackgroundPrompts.scene(7), BackgroundPrompts.scene(7))
    }

    @Test
    fun `el fondo pide una pared despejada sin nombrar nada del nivel`() {
        // El agujero y los obstáculos los dibuja el juego. Nombrarlos, aunque sea para prohibirlos,
        // hace que el modelo los pinte: no deben aparecer en el prompt de ningún stage
        val gameWords = Regex("\\b(holes?|targets?|planks?|shelf|shelves|pegs?|knobs?|bumpers?|hoops?|rings?|balls?|blocks?|ramps?)\\b")
        for (stage in allPieces) {
            val scene = BackgroundPrompts.scene(stage)
            assertTrue("stage $stage nombra '${gameWords.find(scene)?.value}'", gameWords.find(scene) == null)
            assertTrue("stage $stage: pared despejada", "nothing attached to it or standing in front of it" in scene)
            assertTrue("stage $stage: mostrador vacío", "with nothing on it" in scene)
            assertTrue("stage $stage: sin texto", "no text" in scene)
        }
    }

    @Test
    fun `el fondo no depende de la disposicion del nivel`() {
        // Solo recibe el stage: cambiar los niveles no obliga a regenerar (ni a pagar) los fondos
        val scene = BackgroundPrompts.scene(21)
        for (level in listOf(LevelManager.levelFor(21), LevelManager.levelFor(21).copy(obstacles = emptyList(), shapes = emptyList()))) {
            assertEquals(scene, BackgroundPrompts.scene(level.stage))
        }
    }

    // ---- Texturas ----

    @Test
    fun `cada tipo de puesto tiene su propia madera`() {
        assertEquals("una madera por puesto", BackgroundPrompts.boothCount, BackgroundPrompts.woodCount)
        val woods = (1..BackgroundPrompts.boothCount).map { BackgroundPrompts.texture(Material.WOOD, it) }
        // Una madera casi negra deja los tablones como manchas sin textura
        val dark = Regex("\b(dark|black|charred|tarred|ebony)\b", RegexOption.IGNORE_CASE)
        woods.forEach { assertFalse("madera oscura: $it", dark.containsMatchIn(it)) }
        assertEquals("maderas repetidas", BackgroundPrompts.boothCount, woods.toSet().size)
        // El stage 11 vuelve al puesto del stage 1: misma madera, misma textura
        assertEquals(woods[0], BackgroundPrompts.texture(Material.WOOD, BackgroundPrompts.boothCount + 1))
    }

    @Test
    fun `la goma y el metal son los mismos en todos los stages`() {
        for (material in listOf(Material.RUBBER, Material.METAL)) {
            val prompts = (1..40).map { BackgroundPrompts.texture(material, it) }.toSet()
            assertEquals("$material", 1, prompts.size)
        }
        assertNotEquals(BackgroundPrompts.texture(Material.RUBBER, 1), BackgroundPrompts.texture(Material.METAL, 1))
    }

    @Test
    fun `las texturas piden una superficie plana que se pueda repetir, sin objetos ni texto`() {
        for (material in Material.entries) for (stage in 1..10) {
            val prompt = BackgroundPrompts.texture(material, stage)
            assertTrue("$material $stage", prompt.startsWith("Seamless tileable texture"))
            assertTrue("$material $stage: llena el cuadro", "filling the entire frame" in prompt)
            assertTrue("$material $stage: sin sombras ni perspectiva", "no shadows" in prompt && "no perspective" in prompt)
            assertTrue("$material $stage: sin objetos ni texto", "no objects" in prompt && "no text" in prompt)
            assertTrue("$material $stage: no describe el puesto ni el mural",
                BackgroundPrompts.themeFor(stage).mural !in prompt && "booth" !in prompt)
            assertTrue("comillas romperían el JSON", '"' !in prompt)
        }
    }

    @Test
    fun `la goma y el metal son claros para que el juego pueda tenirlos`() {
        assertTrue("pale" in BackgroundPrompts.texture(Material.RUBBER, 1))
        assertTrue("pale" in BackgroundPrompts.texture(Material.METAL, 1))
    }
}

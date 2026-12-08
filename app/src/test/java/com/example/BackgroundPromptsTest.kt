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

    /** Nivel hecho a mano con un elemento de cada tipo. */
    private val mixed = LevelSpec(
        stage = 20, holeU = 0.3f, holeV = 0.25f, holeR = 0.06f,
        obstacles = listOf(NRect(0.5f, 0.6f, 0.25f, 0.022f)),
        slopes = listOf(
            NSlope(0.30f, 0.45f, 0.50f, 0.50f, 0.022f), // baja hacia la derecha
            NSlope(0.55f, 0.52f, 0.75f, 0.46f, 0.022f), // sube hacia la derecha
        ),
        pegs = listOf(NPeg(0.6f, 0.3f, 0.022f)),
        wind = 0.1f,
    )

    @Test
    fun `los tablones inclinados y las clavijas van despues de los tablones y antes del mostrador`() {
        val ids = BackgroundPrompts.elementsFor(mixed).map { it.id }
        assertEquals(listOf("wall_1", "hole_1", "plank_1", "ramp_1", "ramp_2", "peg_1", "counter_1"), ids)
    }

    @Test
    fun `la caja de un tablon inclinado lo contiene entero y dice hacia donde baja`() {
        val elements = BackgroundPrompts.elementsFor(mixed)
        mixed.slopes.zip(elements.filter { it.id.startsWith("ramp_") }).forEach { (s, e) ->
            val (top, left, bottom, right) = e.box
            // Las puntas más medio grosor (0.011 de alto, 0.0196 de ancho)
            assertEquals((minOf(s.u1, s.u2) - 0.0196f) * 1000, left.toFloat(), 1.5f)
            assertEquals((maxOf(s.u1, s.u2) + 0.0196f) * 1000, right.toFloat(), 1.5f)
            assertEquals((minOf(s.v1, s.v2) - 0.011f) * 1000, top.toFloat(), 1.5f)
            assertEquals((maxOf(s.v1, s.v2) + 0.011f) * 1000, bottom.toFloat(), 1.5f)
            assertTrue("tilted" in e.desc && "rounded ends" in e.desc)
        }
        assertTrue("from the top-left corner of this box to its bottom-right corner" in elements.first { it.id == "ramp_1" }.desc)
        assertTrue("from the bottom-left corner of this box to its top-right corner" in elements.first { it.id == "ramp_2" }.desc)
    }

    @Test
    fun `el sentido del tablon inclinado no depende del orden de sus puntas`() {
        val reversed = mixed.copy(slopes = listOf(NSlope(0.50f, 0.50f, 0.30f, 0.45f, 0.022f)))
        val normal = mixed.copy(slopes = listOf(NSlope(0.30f, 0.45f, 0.50f, 0.50f, 0.022f)))
        fun ramp(level: LevelSpec) = BackgroundPrompts.elementsFor(level).first { it.id == "ramp_1" }
        assertEquals(ramp(normal), ramp(reversed))
    }

    @Test
    fun `la caja de una clavija es un cuadrado en pixeles centrado en ella`() {
        val peg = mixed.pegs.single()
        val e = BackgroundPrompts.elementsFor(mixed).first { it.id == "peg_1" }
        val (top, left, bottom, right) = e.box
        assertEquals(peg.u * 1000, (left + right) / 2f, 1f)
        assertEquals(peg.v * 1000, (top + bottom) / 2f, 1f)
        assertEquals(peg.r * 2000, (right - left).toFloat(), 2f)
        assertEquals((right - left) * 9f / 16f, (bottom - top).toFloat(), 2f)
        assertTrue("debe quedar claro que no es otro agujero", "not a hole" in e.desc)
    }

    @Test
    fun `los prompts cuentan los tablones inclinados y las clavijas solo si los hay`() {
        val flux = BackgroundPrompts.flux(mixed)
        assertTrue("exactly 1 short wooden plank(s) <plank_1> and no other" in flux)
        assertTrue("exactly 2 tilted wooden plank(s) <ramp_1> <ramp_2>, each a straight board" in flux)
        assertTrue("Exactly 1 round wooden peg(s) <peg_1> stick out of the wall, and no other pegs or knobs." in flux)
        val gemini = BackgroundPrompts.gemini(mixed)
        assertTrue("light-tan slanted bar" in gemini && "small light-tan disc" in gemini)
        assertTrue("no other tilted board, peg or knob" in gemini)

        val plain = mixed.copy(slopes = emptyList(), pegs = emptyList())
        for (prompt in listOf(BackgroundPrompts.flux(plain), BackgroundPrompts.gemini(plain))) {
            assertTrue("no debe hablar de inclinados", "tilted" !in prompt && "slanted" !in prompt && "ramp" !in prompt)
            assertTrue("ni de clavijas", "peg" !in prompt && "knob" !in prompt)
        }
    }

    @Test
    fun `los prompts de un nivel con todas las formas siguen nombrando cada elemento con su caja`() {
        val real = (12..60).map { LevelManager.levelFor(it) }.first { it.slopes.isNotEmpty() && it.pegs.isNotEmpty() && it.obstacles.isNotEmpty() }
        for (level in listOf(mixed, real)) {
            val flux = BackgroundPrompts.flux(level)
            val gemini = BackgroundPrompts.gemini(level)
            BackgroundPrompts.elementsFor(level).forEach {
                assertTrue("falta <${it.id}> en el texto de FLUX", "<${it.id}>" in flux)
                assertTrue("falta la fila de ${it.id}", "\"id\": \"${it.id}\", \"from\": \"ref_image_0\", \"src_bbox\": ${it.box}" in flux)
                assertTrue("falta la caja de ${it.id} en Gemini", "${it.id} ${it.box}: ${it.desc}" in gemini)
                assertTrue("${it.id}: caja fuera de 0..1000", it.box.all { c -> c in 0..1000 })
                assertTrue("${it.id}: caja vacía", it.box[0] < it.box[2] && it.box[1] < it.box[3])
                assertTrue("${it.id}: comillas en la descripción romperían el JSON", '"' !in it.desc)
            }
        }
    }

    @Test
    fun `el viento no aparece en los prompts, porque no se pinta`() {
        val calm = mixed.copy(wind = 0f)
        assertEquals(BackgroundPrompts.flux(calm), BackgroundPrompts.flux(mixed))
        assertEquals(BackgroundPrompts.gemini(calm), BackgroundPrompts.gemini(mixed))
        assertTrue("wind" !in BackgroundPrompts.flux(mixed))
    }

    private val extras = mixed.copy(
        bumpers = listOf(NBumper(0.4f, 0.35f, 0.035f)),
        portal = NPortal(0.3f, 0.6f, 0.7f, 0.2f, 0.045f),
    )

    @Test
    fun `los rebotadores y los dos aros del portal llevan su caja, despues de las clavijas`() {
        val elements = BackgroundPrompts.elementsFor(extras)
        assertEquals(
            listOf("wall_1", "hole_1", "plank_1", "ramp_1", "ramp_2", "peg_1", "bumper_1", "hoop_1", "hoop_2", "counter_1"),
            elements.map { it.id },
        )
        fun check(id: String, u: Float, v: Float, r: Float) {
            val e = elements.first { it.id == id }
            val (top, left, bottom, right) = e.box
            assertEquals("$id: centro u", u * 1000, (left + right) / 2f, 1f)
            assertEquals("$id: centro v", v * 1000, (top + bottom) / 2f, 1f)
            assertEquals("$id: ancho", r * 2000, (right - left).toFloat(), 2f)
            assertEquals("$id: redondo en un marco 9:16", (right - left) * 9f / 16f, (bottom - top).toFloat(), 2f)
            assertTrue("$id: debe quedar claro que no es otro agujero", "not a hole" in e.desc)
        }
        check("bumper_1", 0.4f, 0.35f, 0.035f)
        check("hoop_1", 0.3f, 0.6f, 0.045f)
        check("hoop_2", 0.7f, 0.2f, 0.045f)
        assertTrue("green rubber" in elements.first { it.id == "bumper_1" }.desc)
        assertTrue("blue" in elements.first { it.id == "hoop_1" }.desc)
        assertTrue("orange" in elements.first { it.id == "hoop_2" }.desc)
    }

    @Test
    fun `los prompts hablan de rebotadores y aros solo si el nivel los lleva`() {
        val flux = BackgroundPrompts.flux(extras)
        assertTrue("Exactly 1 round green rubber bumper(s) <bumper_1> are mounted on the wall, and no other bumpers." in flux)
        assertTrue("a blue one <hoop_1> and an orange one <hoop_2>" in flux)
        assertTrue("they are not holes" in flux)
        val gemini = BackgroundPrompts.gemini(extras)
        assertTrue("Each green disc is a round green rubber pinball bumper" in gemini)
        assertTrue("The blue ring and the orange ring are two thin metal hoops" in gemini)
        assertTrue("no other bumper, ring or hoop" in gemini)
        assertTrue("sigue habiendo un solo agujero", "one and only target" in gemini)

        for (prompt in listOf(BackgroundPrompts.flux(mixed), BackgroundPrompts.gemini(mixed))) {
            assertTrue("no debe hablar de rebotadores", "bumper" !in prompt)
            assertTrue("ni de aros", "hoop" !in prompt)
        }
        val onlyBumper = mixed.copy(bumpers = extras.bumpers)
        assertTrue("hoop" !in BackgroundPrompts.flux(onlyBumper) && "bumper" in BackgroundPrompts.flux(onlyBumper))
        assertTrue("blue ring" !in BackgroundPrompts.gemini(onlyBumper))
    }

    private val withShapes = mixed.copy(shapes = listOf(
        NShape(ShapeKind.TRIANGLE, 0.4f, 0.35f, 0.06f, 0f),
        NShape(ShapeKind.RHOMBOID, 0.7f, 0.5f, 0.05f, 30f),
    ))

    @Test
    fun `cada figura lleva la caja que la contiene, su nombre y sus esquinas`() {
        val elements = BackgroundPrompts.elementsFor(withShapes)
        assertEquals(
            listOf("wall_1", "hole_1", "plank_1", "ramp_1", "ramp_2", "peg_1", "shape_1", "shape_2", "counter_1"),
            elements.map { it.id },
        )
        withShapes.shapes.zip(elements.filter { it.id.startsWith("shape_") }).forEach { (s, e) ->
            val (top, left, bottom, right) = e.box
            val pts = s.vertices()
            assertEquals(pts.minOf { it.first } * 1000, left.toFloat(), 1f)
            assertEquals(pts.maxOf { it.first } * 1000, right.toFloat(), 1f)
            assertEquals(pts.minOf { it.second } * 1000, top.toFloat(), 1f)
            assertEquals(pts.maxOf { it.second } * 1000, bottom.toFloat(), 1f)
            assertTrue(BackgroundPrompts.shapeName(s.kind) in e.desc)
            assertTrue("${pts.size} corners" in e.desc && "not a hole" in e.desc)
            // Cada esquina, en la rejilla 0-1000, como (x, y)
            pts.forEach { (u, v) ->
                assertTrue(e.desc, "(${Math.round(u * 1000)}, ${Math.round(v * 1000)})" in e.desc)
            }
        }
        assertTrue("cut in the shape of a triangle" in elements.first { it.id == "shape_1" }.desc)
    }

    @Test
    fun `cada figura tiene un nombre distinto en los prompts`() {
        val names = ShapeKind.entries.map { BackgroundPrompts.shapeName(it) }
        assertEquals(ShapeKind.entries.size, names.toSet().size)
        assertEquals(listOf("triangle", "diamond (rhombus)", "trapezoid", "slanted parallelogram", "regular pentagon"), names)
    }

    @Test
    fun `los prompts hablan de las figuras solo si el nivel las lleva`() {
        val flux = BackgroundPrompts.flux(withShapes)
        assertTrue("Exactly 2 flat wooden block(s) with straight edges float in front of the wall: " +
            "a triangle <shape_1>, a slanted parallelogram <shape_2>, each with exactly the shape" in flux)
        val gemini = BackgroundPrompts.gemini(withShapes)
        assertTrue("Each light-tan polygon with straight edges is a flat solid wooden block" in gemini)
        assertTrue("(a triangle, a slanted parallelogram)" in gemini)
        assertTrue("no other wooden block on the wall" in gemini)

        for (prompt in listOf(BackgroundPrompts.flux(mixed), BackgroundPrompts.gemini(mixed))) {
            assertTrue("no debe hablar de figuras", "shape_" !in prompt && "polygon" !in prompt && "wooden block" !in prompt)
        }
    }

    @Test
    fun `el prompt de klein describe el boceto sin cajas ni coordenadas`() {
        for (stage in listOf(1, 2, 4, 12, 25, 40, 77)) {
            val level = LevelManager.levelFor(stage)
            val klein = BackgroundPrompts.klein(level)

            assertTrue("stage $stage: parte del boceto", klein.startsWith("Turn this rough color sketch"))
            assertTrue("stage $stage: el tema del stage", BackgroundPrompts.themeFor(stage).mural in klein)
            assertTrue("stage $stage: un único agujero", "one and only target" in klein && "exactly one hole" in klein)
            // Este modelo no entiende cajas: nombrarlas solo sirve para que las pinte
            for (banned in listOf("hole_1", "wall_1", "[", "]", "0-1000", "bbox", "ref_image"))
                assertTrue("stage $stage: no debe llevar '$banned'", banned !in klein)
            assertTrue("stage $stage: más corto que el de Gemini", klein.length < BackgroundPrompts.gemini(level).length)
        }
    }

    @Test
    fun `el prompt de klein solo habla de los elementos que tiene el nivel`() {
        val plain = LevelManager.levelFor(1)
        assertTrue("light-tan horizontal bar" !in BackgroundPrompts.klein(plain))
        assertTrue("light-tan horizontal bar" in BackgroundPrompts.klein(LevelManager.levelFor(2)))
        assertTrue("sin personas ni animales", "without people, faces, characters or animals" in BackgroundPrompts.klein(plain))
    }
}

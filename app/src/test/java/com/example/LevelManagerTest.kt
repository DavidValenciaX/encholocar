package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Reglas del generador de niveles ([LevelManager.levelFor]) y de los checkpoints. */
class LevelManagerTest {
    // Generar un nivel implica medirlo varias veces: 100 stages mantienen el test en segundos
    private val stages = 1..100

    @Test
    fun `el agujero queda entero dentro de la pared y a la vista en pantallas estrechas`() {
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            assertEquals(stage, level.stage)
            assertTrue("stage $stage: holeU ${level.holeU}", level.holeU in 0.18f..0.82f)
            assertTrue("stage $stage: holeV ${level.holeV}", level.holeV in 0.20f..0.42f)
            assertTrue("stage $stage: holeR ${level.holeR}", level.holeR in LevelManager.MIN_HOLE_R..LevelManager.MAX_HOLE_R)
            // Con su aro pintado, entero dentro de la pared del boceto (u 0.06..0.94, v 0.12..mostrador)
            val ring = level.holeR * LevelManager.HOLE_RING
            val ringV = ring * World.FRAME_ASPECT
            assertTrue(level.holeU - ring > 0.06f && level.holeU + ring < 0.94f)
            assertTrue(level.holeV - ringV > 0.12f && level.holeV + ringV < LevelManager.COUNTER_V)
            // Un móvil 21:9 recorta el 11.9 % del marco por cada lado
            assertTrue("stage $stage: se saldría de un móvil 21:9",
                level.holeU - level.holeR > 0.12f && level.holeU + level.holeR < 0.88f)
        }
    }

    /** Media de [value] sobre muchas candidatas del stage 30 (que lleva de todo) con una intensidad. */
    private fun average(intensity: Float, value: (LevelSpec) -> Float) =
        (0 until 200).map { value(LevelManager.candidate(30, it, intensity)) }.average()

    @Test
    fun `con mas intensidad el agujero es mas pequeno, esta mas lejos y mas esquinado`() {
        assertEquals(LevelManager.MAX_HOLE_R, LevelManager.candidate(30, 0, 0f).holeR, 0.0001f)
        assertEquals(LevelManager.MIN_HOLE_R, LevelManager.candidate(30, 0, 1f).holeR, 0.0001f)
        for (step in 1..10) {
            val less = LevelManager.candidate(30, 0, (step - 1) / 10f).holeR
            assertTrue(LevelManager.candidate(30, 0, step / 10f).holeR < less)
        }
        assertTrue("más alto = más lejos de la salida",
            average(1f) { it.holeV } < average(0f) { it.holeV } - 0.05)
        assertTrue("más hacia los lados",
            average(1f) { abs(it.holeU - 0.5f) } > average(0f) { abs(it.holeU - 0.5f) } + 0.08)
    }

    @Test
    fun `con mas intensidad las barras son mas anchas y estorban mas la linea de tiro`() {
        fun candidates(intensity: Float) = (0 until 200).map { LevelManager.candidate(30, it, intensity) }
        fun width(intensity: Float) = candidates(intensity).flatMap { it.obstacles }.map { it.w }.average()
        assertTrue("tablones más anchos", width(1f) > width(0f) + 0.08)
        fun length(intensity: Float) = candidates(intensity).flatMap { it.slopes }.map { it.u2 - it.u1 }.average()
        assertTrue("inclinados más largos", length(1f) > length(0f) + 0.03)

        /** Distancia media (u) del centro de cada tablón a la línea recta salida-agujero. */
        fun offLine(intensity: Float) = candidates(intensity).flatMap { level ->
            level.obstacles.map { p ->
                val line = LevelManager.START_U + (level.holeU - LevelManager.START_U) *
                    (LevelManager.START_V - p.v) / (LevelManager.START_V - level.holeV)
                abs(p.u + p.w / 2 - line)
            }
        }.average()
        assertTrue("con intensidad los tablones se acercan a la línea de tiro", offLine(1f) < offLine(0f) * 0.7)
    }

    @Test
    fun `con mas intensidad el viento sopla mas fuerte, sin pasar del maximo`() {
        assertTrue(average(1f) { abs(it.wind) } > average(0f) { abs(it.wind) } + 0.06)
        for (attempt in 0 until 200) {
            val wind = abs(LevelManager.candidate(30, attempt, 1f).wind)
            assertTrue("viento $wind", wind in 0.03f..LevelManager.MAX_WIND + 0.0001f)
        }
    }

    @Test
    fun `una candidata es siempre la misma y cambia con el intento`() {
        assertEquals(LevelManager.candidate(17, 3, 0.4f), LevelManager.candidate(17, 3, 0.4f))
        assertNotEquals(LevelManager.candidate(17, 3, 0.4f), LevelManager.candidate(17, 4, 0.4f))
        assertNotEquals(LevelManager.candidate(17, 3, 0.4f), LevelManager.candidate(18, 3, 0.4f))
    }

    @Test
    fun `las novedades aparecen de una en una`() {
        val first = LevelManager.levelFor(1)
        assertTrue("el stage 1 es solo el agujero",
            first.obstacles.isEmpty() && first.slopes.isEmpty() && first.pegs.isEmpty() && first.wind == 0f)

        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            assertEquals("stage $stage: barras", LevelManager.barsFor(stage), level.obstacles.size + level.slopes.size)
            if (stage < LevelManager.FIRST_SLOPE_STAGE) assertTrue("stage $stage: aún sin inclinados", level.slopes.isEmpty())
            if (stage < LevelManager.FIRST_PEG_STAGE) assertTrue("stage $stage: aún sin clavijas", level.pegs.isEmpty())
            if (stage < LevelManager.FIRST_WIND_STAGE) assertEquals("stage $stage: aún sin viento", 0f, level.wind, 0f)
            if (stage >= LevelManager.FIRST_PEG_STAGE) assertTrue("stage $stage: clavijas", level.pegs.size in 1..3)
            if (stage >= LevelManager.FIRST_WIND_STAGE) {
                assertTrue("stage $stage: viento ${level.wind}", abs(level.wind) in 0.03f..LevelManager.MAX_WIND + 0.0001f)
            }
        }
        assertEquals(listOf(0, 1, 1, 2, 2), (1..5).map { LevelManager.barsFor(it) })
        assertEquals(2, LevelManager.barsFor(LevelManager.FIRST_THIRD_BAR_STAGE - 1))
        assertEquals(3, LevelManager.barsFor(LevelManager.FIRST_THIRD_BAR_STAGE))
        assertEquals(3, LevelManager.barsFor(5000))

        // Al estrenarse, el tablón inclinado es justo uno; la clavija, una
        for (stage in LevelManager.FIRST_SLOPE_STAGE until LevelManager.FIRST_PEG_STAGE) {
            assertEquals("stage $stage", 1, LevelManager.levelFor(stage).slopes.size)
        }
        for (stage in LevelManager.FIRST_PEG_STAGE until LevelManager.FIRST_WIND_STAGE) {
            assertEquals("stage $stage", 1, LevelManager.levelFor(stage).pegs.size)
        }
        assertEquals(listOf(6, 9, 12, 16), listOf(LevelManager.FIRST_SLOPE_STAGE, LevelManager.FIRST_PEG_STAGE,
            LevelManager.FIRST_WIND_STAGE, LevelManager.FIRST_THIRD_BAR_STAGE))
    }

    @Test
    fun `a la larga salen todas las combinaciones de elementos`() {
        val levels = stages.map { LevelManager.levelFor(it) }
        assertTrue("niveles con dos inclinados", levels.any { it.slopes.size >= 2 })
        assertTrue("niveles con tres tablones", levels.any { it.obstacles.size == 3 })
        assertTrue("niveles con tres clavijas", levels.any { it.pegs.size == 3 })
        assertTrue("viento hacia la derecha", levels.any { it.wind > 0f })
        assertTrue("viento hacia la izquierda", levels.any { it.wind < 0f })
        assertTrue("inclinados hacia los dos lados",
            levels.flatMap { it.slopes }.map { it.v2 > it.v1 }.toSet().size == 2)
    }

    @Test
    fun `los obstaculos quedan en la pared, lejos de los lados y por encima del mostrador`() {
        val side = LevelManager.SIDE_MARGIN
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            val holeBottom = level.holeV + level.holeR * World.FRAME_ASPECT
            level.obstacles.forEach { o ->
                assertTrue("stage $stage: tablón con tamaño", o.w > 0f && o.h > 0f)
                assertTrue("stage $stage: lejos de los lados (${o.u}..${o.u + o.w})",
                    o.u >= side - 0.0001f && o.u + o.w <= 1f - side + 0.0001f)
                assertTrue("stage $stage: por debajo del agujero", o.v > holeBottom)
                assertTrue("stage $stage: por encima del mostrador", o.v + o.h < LevelManager.COUNTER_V)
            }
            level.slopes.forEach { s ->
                assertTrue("stage $stage: el inclinado va de izquierda a derecha", s.u1 < s.u2)
                assertTrue("stage $stage: inclinado de verdad", abs(s.v2 - s.v1) > 0.005f)
                for ((u, v) in listOf(s.u1 to s.v1, s.u2 to s.v2)) {
                    assertTrue("stage $stage: inclinado lejos de los lados ($u)", u in side - 0.0001f..1f - side + 0.0001f)
                    assertTrue("stage $stage: inclinado por debajo del agujero", v > level.holeV)
                    assertTrue("stage $stage: inclinado por encima del mostrador", v + s.h / 2 < LevelManager.COUNTER_V)
                }
            }
            level.pegs.forEach { p ->
                assertEquals(LevelManager.PEG_R, p.r, 0f)
                assertTrue("stage $stage: clavija lejos de los lados (${p.u})", p.u in side..1f - side)
                assertTrue("stage $stage: clavija en la pared (${p.v})", p.v in 0.17f..0.62f)
            }
        }
    }

    @Test
    fun `ni el viento mas fuerte sostiene la bola sobre el inclinado mas tumbado`() {
        // Cuesta abajo tira la gravedad por sen(12°); cuesta arriba, el viento por cos(12°)
        val flattest = Math.toRadians(12.0)
        assertTrue(LevelManager.MAX_WIND * Math.cos(flattest) < Math.sin(flattest))
    }

    @Test
    fun `la bola cabe entre cualquier obstaculo y la pared de un movil estrecho`() {
        // En un 21:9 la pared está en u = 0.119; el obstáculo que más se le acerca es una clavija
        // en el margen, que sobresale su radio
        val wall = (1f - (9f / 21f) / World.FRAME_ASPECT) / 2
        assertTrue(LevelManager.SIDE_MARGIN - LevelManager.PEG_R - wall > 2 * LevelManager.BALL_R)
    }

    @Test
    fun `los inclinados tienen entre 12 y 40 grados`() {
        val angles = stages.flatMap { LevelManager.levelFor(it).slopes }.map { s ->
            Math.toDegrees(kotlin.math.atan2((abs(s.v2 - s.v1) / World.FRAME_ASPECT).toDouble(), (s.u2 - s.u1).toDouble()))
        }
        assertTrue(angles.isNotEmpty())
        assertTrue("ángulos de ${angles.min()} a ${angles.max()}", angles.all { it in 11.9..40.1 })
    }

    @Test
    fun `ningun nivel tiene elementos encimados ni pegados`() {
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            assertTrue("stage $stage", !LevelManager.hasOverlaps(level))
            val planks = level.obstacles.sortedBy { it.v }
            planks.zipWithNext { a, b ->
                val horizontal = a.u < b.u + b.w && b.u < a.u + a.w
                val gap = b.v - (a.v + a.h)
                assertTrue("stage $stage: tablones a $gap", !horizontal || gap >= LevelManager.MIN_PLANK_GAP)
            }
        }
    }

    private fun level(vararg planks: NRect, slopes: List<NSlope> = emptyList(), pegs: List<NPeg> = emptyList()) =
        LevelSpec(9, 0.5f, 0.3f, 0.07f, planks.toList(), slopes, pegs)

    @Test
    fun `detecta tablones encimados o casi pegados, y solo esos`() {
        val top = NRect(0.30f, 0.50f, 0.25f, 0.022f) // ocupa u 0.30..0.55, v 0.50..0.522

        assertTrue("uno encima del otro", LevelManager.hasOverlaps(level(top, NRect(0.40f, 0.51f, 0.2f, 0.022f))))
        assertTrue("pegados: 0.002 de hueco", LevelManager.hasOverlaps(level(top, NRect(0.40f, 0.524f, 0.2f, 0.022f))))
        assertTrue("da igual el orden", LevelManager.hasOverlaps(level(NRect(0.40f, 0.524f, 0.2f, 0.022f), top)))

        assertTrue("separados en vertical", !LevelManager.hasOverlaps(level(top, NRect(0.40f, 0.60f, 0.2f, 0.022f))))
        assertTrue("a la misma altura pero lado a lado", !LevelManager.hasOverlaps(level(top, NRect(0.60f, 0.51f, 0.2f, 0.022f))))
        assertTrue("un solo tablón", !LevelManager.hasOverlaps(level(top)))
        assertTrue("sin tablones", !LevelManager.hasOverlaps(level()))
    }

    @Test
    fun `detecta clavijas y tablones inclinados encimados con otros obstaculos`() {
        val plank = NRect(0.30f, 0.50f, 0.25f, 0.022f)           // u 0.30..0.55, v 0.50..0.522
        val slope = NSlope(0.30f, 0.58f, 0.50f, 0.64f, 0.022f)

        assertTrue("clavija dentro del tablón", LevelManager.hasOverlaps(level(plank, pegs = listOf(NPeg(0.40f, 0.51f, 0.022f)))))
        assertTrue("clavija rozando el tablón por abajo", LevelManager.hasOverlaps(level(plank, pegs = listOf(NPeg(0.40f, 0.54f, 0.022f)))))
        assertTrue("clavija bien separada del tablón", !LevelManager.hasOverlaps(level(plank, pegs = listOf(NPeg(0.40f, 0.60f, 0.022f)))))

        assertTrue("inclinado que cruza el tablón",
            LevelManager.hasOverlaps(level(plank, slopes = listOf(NSlope(0.35f, 0.47f, 0.50f, 0.55f, 0.022f)))))
        assertTrue("inclinado bajo el tablón, bien separado", !LevelManager.hasOverlaps(level(plank, slopes = listOf(slope))))
        assertTrue("inclinado bajo el tablón sin tocarlo, pero tan cerca que la bola se encajaría entre los dos",
            LevelManager.hasOverlaps(level(plank, slopes = listOf(NSlope(0.30f, 0.56f, 0.50f, 0.62f, 0.022f)))))

        assertTrue("dos inclinados que se cruzan",
            LevelManager.hasOverlaps(level(slopes = listOf(slope, NSlope(0.30f, 0.64f, 0.50f, 0.58f, 0.022f)))))
        assertTrue("un inclinado solo", !LevelManager.hasOverlaps(level(slopes = listOf(slope))))
        assertTrue("una clavija sola", !LevelManager.hasOverlaps(level(pegs = listOf(NPeg(0.7f, 0.55f, 0.022f)))))
    }

    @Test
    fun `dos obstaculos redondos o inclinados deben dejar pasar la bola entre ellos`() {
        // En anchos de marco: entre dos clavijas de radio 0.022 debe quedar MIN_PASS_GAP de hueco
        val gap = LevelManager.MIN_PASS_GAP
        assertTrue("el hueco mínimo es mayor que el diámetro de la bola", gap > 2 * LevelManager.BALL_R)
        fun pegs(distance: Float) = level(pegs = listOf(NPeg(0.40f, 0.55f, 0.022f), NPeg(0.40f + distance, 0.55f, 0.022f)))

        assertTrue("la bola se encajaría entre las dos", LevelManager.hasOverlaps(pegs(0.044f + gap - 0.005f)))
        assertTrue("la bola pasa", !LevelManager.hasOverlaps(pegs(0.044f + gap + 0.005f)))

        // Una clavija junto a la punta baja de un inclinado formaría una "V"
        val slope = NSlope(0.30f, 0.50f, 0.50f, 0.56f, 0.022f)
        assertTrue(LevelManager.hasOverlaps(level(slopes = listOf(slope), pegs = listOf(NPeg(0.56f, 0.56f, 0.022f)))))
        assertTrue(!LevelManager.hasOverlaps(level(slopes = listOf(slope), pegs = listOf(NPeg(0.70f, 0.56f, 0.022f)))))
        // En vertical las distancias son 16/9 mayores: 0.06 de alto son 0.107 anchos
        assertTrue(!LevelManager.hasOverlaps(level(pegs = listOf(NPeg(0.40f, 0.50f, 0.022f), NPeg(0.40f, 0.56f, 0.022f)))))
        assertTrue(LevelManager.hasOverlaps(level(pegs = listOf(NPeg(0.40f, 0.50f, 0.022f), NPeg(0.40f, 0.54f, 0.022f)))))
    }

    @Test
    fun `ningun obstaculo puede pisar el agujero ni su aro pintado`() {
        // Agujero en (0.5, 0.3) con radio 0.07: el aro llega a 0.105 anchos del centro
        assertTrue("clavija en el aro", LevelManager.hasOverlaps(level(pegs = listOf(NPeg(0.60f, 0.30f, 0.022f)))))
        assertTrue("clavija justo fuera del aro", !LevelManager.hasOverlaps(level(pegs = listOf(NPeg(0.65f, 0.30f, 0.022f)))))
        assertTrue("tablón sobre el agujero", LevelManager.hasOverlaps(level(NRect(0.40f, 0.29f, 0.2f, 0.022f))))
        assertTrue("inclinado sobre el agujero",
            LevelManager.hasOverlaps(level(slopes = listOf(NSlope(0.40f, 0.27f, 0.60f, 0.33f, 0.022f)))))
    }

    @Test
    fun `la bola sale del mostrador, por debajo de cualquier obstaculo`() {
        assertTrue(LevelManager.START_V > LevelManager.COUNTER_V)
        assertEquals(0.5f, LevelManager.START_U, 0f)
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            level.obstacles.forEach { assertTrue("stage $stage", it.v + it.h < LevelManager.START_V) }
            level.slopes.forEach { assertTrue("stage $stage", maxOf(it.v1, it.v2) + it.h < LevelManager.START_V) }
            level.pegs.forEach { assertTrue("stage $stage", it.v + it.r < LevelManager.START_V) }
        }
    }

    @Test
    fun `los niveles varian de un stage a otro`() {
        val positions = stages.map { LevelManager.levelFor(it).let { l -> l.holeU to l.holeV } }.toSet()
        assertEquals("cada stage debería tener su propia posición del agujero", stages.count(), positions.size)

        // Y el agujero recorre de verdad toda su zona, no se queda en un rincón
        val us = stages.map { LevelManager.levelFor(it).holeU }
        val vs = stages.map { LevelManager.levelFor(it).holeV }
        assertTrue(us.min() < 0.25f && us.max() > 0.75f)
        assertTrue(vs.min() < 0.24f && vs.max() > 0.38f)
    }

    @Test
    fun `el agujero se aleja y se achica a lo largo del juego`() {
        fun average(range: IntRange, value: (LevelSpec) -> Float) = range.map { value(LevelManager.levelFor(it)) }.average()
        assertTrue("más pequeño", average(41..100) { it.holeR } < average(1..10) { it.holeR } - 0.015)
        assertTrue("más alto", average(41..100) { it.holeV } < average(1..10) { it.holeV } - 0.04)
        assertTrue("más esquinado", average(41..100) { abs(it.holeU - 0.5f) } > average(1..10) { abs(it.holeU - 0.5f) } + 0.04)
    }

    @Test
    fun `el nivel de un stage no depende de cuando ni cuantas veces se pida`() {
        for (stage in listOf(1, 7, 13, 28, 64)) {
            // build() lo calcula de cero, sin la caché de levelFor
            assertEquals("stage $stage", LevelManager.levelFor(stage), LevelManager.build(stage))
            assertEquals(LevelManager.levelFor(stage), LevelManager.levelFor(stage))
        }
    }

    @Test
    fun `si ninguna candidata se puede ganar el stage se queda solo con el agujero`() {
        val unwinnable = { _: LevelSpec -> Difficulty.Measure(shots = 1701, wins = 0) }
        val level = LevelManager.build(25, unwinnable)

        assertEquals(25, level.stage)
        assertTrue(level.obstacles.isEmpty() && level.slopes.isEmpty() && level.pegs.isEmpty())
        assertEquals(0f, level.wind, 0f)
        assertEquals("con el agujero más grande", LevelManager.MAX_HOLE_R, level.holeR, 0f)
        assertTrue("y ese sí se puede ganar", Difficulty.winnableEverywhere(level))
    }

    @Test
    fun `la busqueda no mide mas candidatas de la cuenta`() {
        var measured = 0
        // Siempre "demasiado fácil": ninguna entra en la tolerancia y la búsqueda agota su presupuesto
        LevelManager.build(25) { measured++; Difficulty.Measure(shots = 1701, wins = 1701) }
        assertEquals(LevelManager.MAX_MEASURES, measured)

        measured = 0
        // Justo en el objetivo: se acepta la primera sin seguir buscando
        val onTarget = (Difficulty.targetEase(25) * 1701).toInt()
        LevelManager.build(25) { measured++; Difficulty.Measure(shots = 1701, wins = onTarget) }
        assertEquals(1, measured)
    }

    @Test
    fun `si las candidatas salen faciles la busqueda sube la intensidad, y si salen dificiles la baja`() {
        // Con la medida trucada, lo que se elige es la primera candidata; pero el radio de las
        // siguientes delata hacia dónde se movió la intensidad
        val radii = mutableListOf<Float>()
        LevelManager.build(15) { radii += it.holeR; Difficulty.Measure(1701, 1701) }
        assertTrue("demasiado fácil -> agujeros cada vez más pequeños: $radii", radii.zipWithNext().all { (a, b) -> b <= a })
        assertEquals(LevelManager.MIN_HOLE_R, radii.last(), 0.0001f)

        radii.clear()
        LevelManager.build(15) { radii += it.holeR; Difficulty.Measure(1701, 1) }
        assertTrue("demasiado difícil -> agujeros cada vez más grandes: $radii", radii.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(LevelManager.MAX_HOLE_R, radii.last(), 0.0001f)
    }

    /**
     * Los fondos generados se guardan en caché y están pintados para la disposición exacta de cada
     * nivel. Si este test falla es que [LevelManager.levelFor] ha cambiado: sube
     * LAYOUT_VERSION (para descartar los fondos viejos) y actualiza los valores de aquí.
     */
    @Test
    fun `la disposicion de los niveles no cambia sin subir LAYOUT_VERSION`() {
        assertEquals("actualiza este test junto con LAYOUT_VERSION", 4, LevelManager.LAYOUT_VERSION)

        val s1 = LevelManager.levelFor(1)
        assertEquals(PINNED_S1_U, s1.holeU, 1e-6f)
        assertEquals(PINNED_S1_V, s1.holeV, 1e-6f)
        assertEquals(PINNED_S1_R, s1.holeR, 1e-6f)

        val s4 = LevelManager.levelFor(4)
        assertEquals(PINNED_S4_U, s4.holeU, 1e-6f)
        assertEquals(PINNED_S4_V, s4.holeV, 1e-6f)
        assertEquals(PINNED_S4_PLANKS, s4.obstacles)

        // Stages con las formas nuevas: tablón inclinado, y tres tablones con clavijas y viento
        assertEquals(PINNED_S12_SLOPES, LevelManager.levelFor(12).slopes.toString())
        assertEquals(PINNED_S20, LevelManager.levelFor(20).toString())
    }

    @Test
    fun `el marcador del viento indica hacia donde empuja y con que fuerza`() {
        assertNull("sin viento no se muestra nada", windLabel(0f))
        assertNull("un viento inapreciable tampoco", windLabel(0.004f))
        assertEquals("Viento: → 8", windLabel(0.08f))
        assertEquals("Viento: ← 14", windLabel(-0.14f))
        assertEquals("Viento: → 1", windLabel(0.006f))
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            assertEquals("stage $stage", stage >= LevelManager.FIRST_WIND_STAGE, windLabel(level.wind) != null)
        }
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

    private companion object {
        const val PINNED_S1_U = 0.3402773f
        const val PINNED_S1_V = 0.39802486f
        const val PINNED_S1_R = 0.085f
        const val PINNED_S4_U = 0.5670414f
        const val PINNED_S4_V = 0.40579656f
        val PINNED_S4_PLANKS = listOf(
            NRect(0.3208269f, 0.5568136f, 0.2448318f, 0.022f),
            NRect(0.2f, 0.5934917f, 0.25103208f, 0.022f),
        )
        const val PINNED_S12_SLOPES = "[NSlope(u1=0.6065075, v1=0.59709203, u2=0.8, v2=0.6381979, h=0.022)]"
        const val PINNED_S20 = "LevelSpec(stage=20, holeU=0.28051454, holeV=0.2939965, holeR=0.061440982, " +
            "obstacles=[NRect(u=0.35310033, v=0.41726905, w=0.30706042, h=0.022), " +
            "NRect(u=0.2, v=0.5343324, w=0.29146075, h=0.022), " +
            "NRect(u=0.2, v=0.5944533, w=0.33745235, h=0.022)], slopes=[], " +
            "pegs=[NPeg(u=0.3167525, v=0.3780477, r=0.022), NPeg(u=0.4470555, v=0.3653993, r=0.022)], " +
            "wind=0.10634237)"
    }

    @Test
    fun `cached no calcula nada - solo devuelve los niveles que ya estan listos`() {
        val stage = 7301 // ningún otro test lo usa
        assertNull(LevelManager.cached(stage))
        assertNull("preguntar no lo calcula", LevelManager.cached(stage))

        val level = LevelManager.levelFor(stage)

        assertSame(level, LevelManager.cached(stage))
        assertSame(level, LevelManager.levelFor(stage))
    }

    @Test
    fun `pedir el mismo nivel desde varios hilos a la vez da el mismo`() {
        val stage = 7302 // ningún otro test lo usa
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val levels = (1..4).map { pool.submit<LevelSpec> { LevelManager.levelFor(stage) } }.map { it.get() }
            levels.forEach { assertSame(levels[0], it) }
            assertEquals(LevelManager.build(stage), levels[0])
        } finally {
            pool.shutdown()
        }
    }
}

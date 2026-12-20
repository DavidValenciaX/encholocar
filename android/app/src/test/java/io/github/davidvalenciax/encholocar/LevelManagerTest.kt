package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Reglas del generador de niveles ([LevelManager.levelFor]) y de los checkpoints. */
class LevelManagerTest {
    // Generar un nivel implica medirlo varias veces: 100 stages mantienen el test en segundos
    private val stages = 1..100

    /**
     * Para lo que sale de tarde en tarde: hasta que la última figura (se estrena en el 121) ha
     * tenido ocasión de salir varias veces, y con órbitas de sobra para comprobarlas.
     */
    private val manyStages = 1..170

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
            assertTrue("viento $wind", wind in LevelManager.MIN_WIND..LevelManager.MAX_WIND + 0.0001f)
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
            first.obstacles.isEmpty() && first.slopes.isEmpty() && first.pegs.isEmpty() && first.wind == 0f &&
                first.bumpers.isEmpty() && first.portal == null)

        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            assertEquals("stage $stage: barras", LevelManager.barsFor(stage), level.obstacles.size + level.slopes.size)
            if (stage < LevelManager.FIRST_SLOPE_STAGE) assertTrue("stage $stage: aún sin inclinados", level.slopes.isEmpty())
            if (stage < LevelManager.FIRST_PEG_STAGE) assertTrue("stage $stage: aún sin clavijas", level.pegs.isEmpty())
            if (stage < LevelManager.FIRST_WIND_STAGE) assertEquals("stage $stage: aún sin viento", 0f, level.wind, 0f)
            if (stage >= LevelManager.FIRST_PEG_STAGE) assertTrue("stage $stage: clavijas", level.pegs.size in 1..3)
            if (stage < LevelManager.FIRST_BUMPER_STAGE) assertTrue("stage $stage: aún sin rebotadores", level.bumpers.isEmpty())
            if (stage < LevelManager.FIRST_PORTAL_STAGE) assertNull("stage $stage: aún sin portal", level.portal)
            assertTrue("stage $stage: rebotadores", level.bumpers.size <= if (stage < 25) 1 else 2)
            if (stage >= LevelManager.FIRST_WIND_STAGE) {
                assertTrue("stage $stage: viento ${level.wind}", abs(level.wind) in LevelManager.MIN_WIND..LevelManager.MAX_WIND + 0.0001f)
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
        // El rebotador y el portal se enseñan dos stages seguidos antes de empezar a alternarse
        for (stage in LevelManager.FIRST_BUMPER_STAGE..LevelManager.FIRST_BUMPER_STAGE + 1) {
            assertEquals("stage $stage", 1, LevelManager.levelFor(stage).bumpers.size)
        }
        for (stage in LevelManager.FIRST_PORTAL_STAGE..LevelManager.FIRST_PORTAL_STAGE + 1) {
            assertTrue("stage $stage: portal", LevelManager.levelFor(stage).portal != null)
        }
        assertEquals(listOf(6, 9, 12, 14, 16, 18), listOf(LevelManager.FIRST_SLOPE_STAGE, LevelManager.FIRST_PEG_STAGE,
            LevelManager.FIRST_WIND_STAGE, LevelManager.FIRST_BUMPER_STAGE, LevelManager.FIRST_THIRD_BAR_STAGE,
            LevelManager.FIRST_PORTAL_STAGE))
    }

    @Test
    fun `a la larga salen todas las combinaciones de elementos`() {
        val levels = stages.map { LevelManager.levelFor(it) }
        assertTrue("niveles con dos inclinados", levels.any { it.slopes.size >= 2 })
        assertTrue("niveles con tres tablones", levels.any { it.obstacles.size == 3 })
        assertTrue("niveles con tres clavijas", levels.any { it.pegs.size == 3 })
        assertTrue("niveles con dos rebotadores", levels.any { it.bumpers.size == 2 })
        val late = levels.filter { it.stage >= LevelManager.FIRST_PORTAL_STAGE + 2 }
        assertTrue("niveles tardíos con portal y sin él", late.any { it.portal != null } && late.any { it.portal == null })
        assertTrue("y con rebotadores y sin ellos", late.any { it.bumpers.isNotEmpty() } && late.any { it.bumpers.isEmpty() })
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
            level.bumpers.forEach { b ->
                assertEquals(LevelManager.BUMPER_R, b.r, 0f)
                assertTrue("stage $stage: rebotador lejos de los lados (${b.u})", b.u in side..1f - side)
                // (uno en órbita va por donde le lleve la vuelta al agujero: tiene su propio test)
                assertTrue("stage $stage: rebotador en la pared (${b.v})", b.orbit != null || b.v in 0.22f..0.60f)
            }
            level.portal?.let { p ->
                assertEquals(LevelManager.PORTAL_R, p.r, 0f)
                assertTrue("stage $stage: aros lejos de los lados", p.u1 in side..1f - side && p.u2 in side..1f - side)
                assertTrue("stage $stage: un aro abajo (${p.v1})", p.v1 in 0.45f..0.62f)
                assertTrue("stage $stage: y el otro arriba (${p.v2})", p.v2 in 0.18f..0.40f)
            }
        }
    }

    @Test
    fun `ni el viento mas fuerte sostiene la bola sobre un inclinado`() {
        // Cuesta abajo tira la gravedad por el seno de la inclinación; cuesta arriba, el viento por el coseno
        val tilt = Math.toRadians(LevelManager.SLOPE_DEG.toDouble())
        assertTrue(LevelManager.MAX_WIND * Math.cos(tilt) < Math.sin(tilt))
    }

    @Test
    fun `el viento mas fuerte desvia un tiro directo mas de diametro y medio de bola`() {
        // Regresión: con un viento máximo del 14 % de la gravedad, un tiro recto al agujero se
        // desviaba menos de un diámetro de bola y el viento no se notaba al jugar
        val level = LevelSpec(1, 0.2f, 0.3f, 0.06f, emptyList(), wind = LevelManager.MAX_WIND)
        val world = World.of(level, 1350f, 2400f)
        var ball = Ball(world.start, Offset(0f, -40f))

        // Lo que tarda un tiro normal en subir hasta la altura del agujero
        repeat(45) { ball = Physics.step(world, ball).first }

        assertTrue("sube hasta la zona del agujero: ${ball.pos.y}", ball.pos.y < world.screenH * 0.4f)
        val drift = ball.pos.x - world.start.x
        assertTrue("se desvía $drift px con una bola de ${world.ballRadius} de radio", drift > 3 * world.ballRadius)
    }

    @Test
    fun `los inclinados van siempre a 45 grados, en pixeles`() {
        var slopes = 0
        for (stage in LevelManager.FIRST_SLOPE_STAGE..60) for (s in LevelManager.levelFor(stage).slopes) {
            val degrees = Math.toDegrees(Math.atan2(
                abs(s.v2 - s.v1).toDouble(), ((s.u2 - s.u1) * World.FRAME_ASPECT).toDouble()))
            assertEquals("stage $stage: inclinado de $degrees°", 45.0, degrees, 0.01)
            slopes++
        }
        assertTrue(slopes > 20)
    }

    @Test
    fun `las figuras van giradas multiplos de 45 grados`() {
        var shapes = 0
        for (stage in LevelManager.FIRST_SHAPE_STAGE..200 step 3) for (s in LevelManager.levelFor(stage).shapes) {
            assertEquals("stage $stage: ${s.kind.label} girada ${s.angle}°", 0f, s.angle % 45f, 1e-3f)
            assertTrue("stage $stage: ${s.angle}°", s.angle >= 0f && s.angle < 360f)
            shapes++
        }
        assertTrue("hay figuras que mirar: $shapes", shapes > 20)
    }

    @Test
    fun `una figura con giro libre puede salir en cualquiera de los ocho multiplos de 45`() {
        val angles = (LevelManager.FIRST_SHAPE_STAGE..200).flatMap { LevelManager.levelFor(it).shapes }
            .filter { !it.kind.upright && !it.rubber }.map { it.angle }.toSet()
        assertEquals((0 until 8).map { it * 45f }.toSet(), angles)
    }

    @Test
    fun `la bola cabe entre cualquier obstaculo y la pared de un movil estrecho`() {
        // En un 21:9 la pared está en u = 0.119; el obstáculo que más se le acerca es una clavija
        // en el margen, que sobresale su radio
        val wall = (1f - (9f / 21f) / World.FRAME_ASPECT) / 2
        assertTrue(LevelManager.SIDE_MARGIN - LevelManager.PEG_R - wall > 2 * LevelManager.BALL_R)
    }

    @Test
    fun `los inclinados bajan hacia los dos lados y caben en su fila`() {
        val slopes = stages.flatMap { LevelManager.levelFor(it).slopes }
        assertTrue("hacia la derecha y hacia la izquierda", slopes.any { it.v2 > it.v1 } && slopes.any { it.v2 < it.v1 })
        // Acortados si hace falta, pero siguen siendo más largos que la bola es ancha
        val shortest = slopes.minOf { s -> kotlin.math.hypot(s.u2 - s.u1, (s.v2 - s.v1) / World.FRAME_ASPECT) }
        assertTrue("el más corto mide $shortest", shortest > LevelManager.BALL_R * 4f)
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
        val level = LevelManager.build(25, measure = unwinnable)

        assertEquals(25, level.stage)
        assertTrue(level.obstacles.isEmpty() && level.slopes.isEmpty() && level.pegs.isEmpty())
        assertEquals(0f, level.wind, 0f)
        assertEquals("con el agujero más grande", LevelManager.MAX_HOLE_R, level.holeR, 0f)
        assertTrue("y ese sí se puede ganar", Difficulty.winnableEverywhere(level))
    }

    @Test
    fun `un nivel que ya nadie espera se deja de calcular y no se guarda`() {
        var measured = 0
        // Se abandona después de medir dos candidatas
        val abandoned = runCatching {
            LevelManager.build(25, keepGoing = { measured < 2 }) { measured++; Difficulty.Measure(shots = 1701, wins = 1701) }
        }
        assertTrue("avisa con una cancelación", abandoned.exceptionOrNull() is java.util.concurrent.CancellationException)
        assertEquals("y no mide ninguna más", 2, measured)

        // Un stage que ningún otro test pide, para que no esté ya calculado
        val stage = 4321
        assertTrue(runCatching { LevelManager.levelFor(stage) { false } }.exceptionOrNull() is java.util.concurrent.CancellationException)
        assertNull("a medias no se guarda nada", LevelManager.cached(stage))
    }

    @Test
    fun `calcular un stage no bloquea a quien pide otro mientras tanto`() {
        // Dos stages que ningún otro test pide y que caen en la misma casilla del mapa de la caché
        // (se diferencian en un múltiplo de su tamaño). Con computeIfAbsent, el segundo esperaba
        // a que acabara el primero, sin poder abandonarlo
        val slow = 5001
        val other = slow + 4096
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val first = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val calculating = first.submit<Throwable?> {
                runCatching {
                    LevelManager.levelFor(slow) { entered.countDown(); release.await(); false }
                }.exceptionOrNull()
            }
            assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))

            // Este se abandona en cuanto empieza: debe enterarse ya, no cuando acabe el primero
            val second = java.util.concurrent.CompletableFuture.supplyAsync {
                runCatching { LevelManager.levelFor(other) { false } }.exceptionOrNull()
            }
            val error = runCatching { second.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            release.countDown()

            assertTrue("el otro stage se quedó esperando: ${error.exceptionOrNull()}", error.isSuccess)
            assertTrue(error.getOrNull() is java.util.concurrent.CancellationException)
            assertTrue(calculating.get(10, java.util.concurrent.TimeUnit.SECONDS) is java.util.concurrent.CancellationException)
            assertNull(LevelManager.cached(slow))
            assertNull(LevelManager.cached(other))
        } finally {
            release.countDown()
            first.shutdownNow()
        }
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
     * Si este test falla es que [LevelManager.levelFor] ha cambiado: sube LAYOUT_VERSION y
     * actualiza los valores de aquí.
     */
    @Test
    fun `la disposicion de los niveles no cambia sin subir LAYOUT_VERSION`() {
        assertEquals("actualiza este test junto con LAYOUT_VERSION", 57,LevelManager.LAYOUT_VERSION)

        val s1 = LevelManager.levelFor(1)
        assertEquals(PINNED_S1_U, s1.holeU, 1e-6f)
        assertEquals(PINNED_S1_V, s1.holeV, 1e-6f)
        assertEquals(PINNED_S1_R, s1.holeR, 1e-6f)

        val s4 = LevelManager.levelFor(4)
        assertEquals(PINNED_S4_U, s4.holeU, 1e-6f)
        assertEquals(PINNED_S4_V, s4.holeV, 1e-6f)
        assertEquals(PINNED_S4_PLANKS, s4.obstacles)

        // Stages con las formas nuevas: tablón inclinado, y tres tablones con clavija y viento
        assertEquals(PINNED_S6_SLOPES, LevelManager.levelFor(6).slopes.toString())
        assertEquals(PINNED_S20, LevelManager.levelFor(20).toString())
        // Y el primero con una figura geométrica
        assertEquals(PINNED_S21_SHAPES, LevelManager.levelFor(21).shapes.toString())
        // Y el primero con un tablón móvil
        assertEquals(PINNED_S23_SWAY, LevelManager.levelFor(23).obstacles.first().sway.toString())
        // Y el primero con una clavija móvil
        assertEquals(PINNED_S33_PEG, LevelManager.levelFor(33).pegs[1].toString())
        // Y el primero con la clavija guardiana en órbita
        assertEquals(PINNED_S43_PEG, LevelManager.levelFor(43).pegs[0].toString())
        // Y los que estrenan la cruz y la estrella
        assertEquals(PINNED_S71_SHAPES, LevelManager.levelFor(71).shapes.toString())
        assertEquals(PINNED_S81_SHAPES, LevelManager.levelFor(81).shapes.toString())
        // Y el hexágono, la cuña, la flecha y la estrella de cuatro puntas
        assertEquals(PINNED_S91_SHAPES, LevelManager.levelFor(91).shapes.toString())
        assertEquals(PINNED_S101_SHAPES, LevelManager.levelFor(101).shapes.toString())
        assertEquals(PINNED_S111_SHAPES, LevelManager.levelFor(111).shapes.toString())
        assertEquals(PINNED_S121_SHAPES, LevelManager.levelFor(121).shapes.toString())
        assertEquals(PINNED_S126_SHAPES, LevelManager.levelFor(126).shapes.toString())
        assertEquals(PINNED_S136_SHAPES, LevelManager.levelFor(136).shapes.toString())
        val s146 = LevelManager.levelFor(146)
        assertEquals(PINNED_S146_HOLE, "${s146.holeU} ${s146.holeV} ${s146.holeSway}")
        assertEquals(PINNED_S156_SHAPES, LevelManager.levelFor(156).shapes.toString())
    }

    @Test
    fun `el marcador del viento indica su fuerza`() {
        assertNull("sin viento no se muestra nada", windLabel(0f))
        assertNull("un viento inapreciable tampoco", windLabel(0.004f))
        assertEquals("solo la fuerza: el sentido lo dicen las flechas", "Viento 8", windLabel(0.08f))
        assertEquals("Viento 14", windLabel(-0.14f))
        assertEquals("Viento 1", windLabel(0.006f))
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
        /** Entrantes de cada figura que los tiene. */
        val NOTCHES = mapOf(ShapeKind.CROSS to 4, ShapeKind.STAR to 5, ShapeKind.ARROW to 2, ShapeKind.STAR4 to 4)

        const val PINNED_S1_U = 0.68376803f
        const val PINNED_S1_V = 0.38973492f
        const val PINNED_S1_R = 0.085f
        const val PINNED_S4_U = 0.6565153f
        const val PINNED_S4_V = 0.31739596f
        val PINNED_S4_PLANKS = listOf(
            NRect(0.5401909f, 0.49595365f, 0.25029492f, 0.022f),
            NRect(0.45307988f, 0.56386435f, 0.26866886f, 0.022f),
        )
        const val PINNED_S6_SLOPES = "[NSlope(u1=0.64961725, v1=0.5052227, u2=0.7679532, v2=0.57178664, h=0.022, sway=null)]"
        const val PINNED_S20 = "LevelSpec(stage=20, holeU=0.44826546, holeV=0.31556302, holeR=0.07427457, obstacles=[NRect(u=0.20616062, v=0.6243296, w=0.315725, h=0.022, sway=null)], slopes=[NSlope(u1=0.63755894, v1=0.42831936, u2=0.77040386, v2=0.50304466, h=0.022, sway=null), NSlope(u1=0.59844846, v1=0.5049535, u2=0.72879344, v2=0.5782726, h=0.022, sway=null)], pegs=[NPeg(u=0.37295943, v=0.43789387, r=0.022, sway=null, orbit=null)], wind=0.18969084, bumpers=[], portal=null, challenge=Challenge(atMost=false, bounces=3), shapes=[], holeSway=null)"
        const val PINNED_S21_SHAPES = "[NShape(kind=TRIANGLE, u=0.3323252, v=0.31534988, r=0.09634471, angle=270.0, rubber=false, sway=null, spin=null)]"
        const val PINNED_S23_SWAY = "NSway(travel=0.09054232, period=213, phase=0.030923843, vertical=false)"
        const val PINNED_S33_PEG = "NPeg(u=0.51360244, v=0.35357577, r=0.022, sway=NSway(travel=0.05276633, period=200, phase=0.38233185, vertical=false), orbit=null)"
        const val PINNED_S43_PEG = "NPeg(u=0.45682946, v=0.38128218, r=0.022, sway=null, orbit=NOrbit(u=0.5416366, v=0.32947883, period=367, clockwise=true))"
        const val PINNED_S71_SHAPES = "[NShape(kind=CROSS, u=0.62761426, v=0.28014576, r=0.10258201, angle=180.0, rubber=false, sway=null, spin=null)]"
        const val PINNED_S81_SHAPES = "[NShape(kind=STAR, u=0.31929073, v=0.25861353, r=0.08713893, angle=0.0, rubber=false, sway=null, spin=null)]"
        const val PINNED_S91_SHAPES = "[NShape(kind=HEXAGON, u=0.51448786, v=0.26667774, r=0.09636636, angle=315.0, rubber=false, sway=null, spin=null)]"
        const val PINNED_S101_SHAPES = "[NShape(kind=WEDGE, u=0.5906669, v=0.33776948, r=0.13136582, angle=0.0, rubber=false, sway=null, spin=null)]"
        const val PINNED_S111_SHAPES = "[NShape(kind=ARROW, u=0.4555923, v=0.26879963, r=0.104338214, angle=45.0, rubber=false, sway=null, spin=null)]"
        const val PINNED_S121_SHAPES = "[NShape(kind=STAR4, u=0.5440959, v=0.39250106, r=0.0947757, angle=90.0, rubber=false, sway=null, spin=null)]"
        const val PINNED_S126_SHAPES = "[NShape(kind=WEDGE, u=0.41737062, v=0.33713734, r=0.13829964, angle=0.0, rubber=true, sway=null, spin=null)]"
        const val PINNED_S136_SHAPES = "[NShape(kind=TRIANGLE, u=0.2941474, v=0.28139505, r=0.081648976, angle=225.0, rubber=false, sway=NSway(travel=0.052220877, period=261, phase=0.9089933, vertical=true), spin=null)]"
        const val PINNED_S156_SHAPES = "[NShape(kind=RHOMBOID, u=0.67577475, v=0.25703514, r=0.117853925, angle=0.0, rubber=false, sway=null, spin=NSpin(period=249, clockwise=true))]"
        const val PINNED_S146_HOLE = "0.7215413 0.35359755 NSway(travel=0.075686954, period=256, phase=0.047624588, vertical=false)"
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

    @Test
    fun `detecta rebotadores encimados o pegados a otros obstaculos`() {
        val plank = NRect(0.30f, 0.50f, 0.25f, 0.022f) // u 0.30..0.55, v 0.50..0.522
        fun bumper(u: Float, v: Float) = listOf(NBumper(u, v, LevelManager.BUMPER_R))

        assertTrue("dentro del tablón", LevelManager.hasOverlaps(level(plank).copy(bumpers = bumper(0.40f, 0.51f))))
        assertTrue("tan cerca que la bola se encajaría", LevelManager.hasOverlaps(level(plank).copy(bumpers = bumper(0.40f, 0.57f))))
        assertTrue("bien separado", !LevelManager.hasOverlaps(level(plank).copy(bumpers = bumper(0.40f, 0.62f))))
        assertTrue("pegado a una clavija",
            LevelManager.hasOverlaps(level(pegs = listOf(NPeg(0.40f, 0.55f, 0.022f))).copy(bumpers = bumper(0.48f, 0.55f))))
        assertTrue("dos rebotadores pegados",
            LevelManager.hasOverlaps(level().copy(bumpers = bumper(0.40f, 0.55f) + bumper(0.49f, 0.55f))))
        assertTrue("dos rebotadores separados",
            !LevelManager.hasOverlaps(level().copy(bumpers = bumper(0.30f, 0.55f) + bumper(0.60f, 0.55f))))
        assertTrue("sobre el aro del agujero", LevelManager.hasOverlaps(level().copy(bumpers = bumper(0.61f, 0.30f))))
    }

    @Test
    fun `detecta portales con los aros juntos o pisando otra cosa`() {
        val plank = NRect(0.30f, 0.50f, 0.25f, 0.022f)
        fun portal(u1: Float, v1: Float, u2: Float, v2: Float) = NPortal(u1, v1, u2, v2, LevelManager.PORTAL_R)

        assertTrue("portal despejado", !LevelManager.hasOverlaps(level(plank).copy(portal = portal(0.30f, 0.60f, 0.70f, 0.45f))))
        assertTrue("un aro sobre el tablón", LevelManager.hasOverlaps(level(plank).copy(portal = portal(0.40f, 0.52f, 0.70f, 0.20f))))
        assertTrue("da igual cuál de los dos", LevelManager.hasOverlaps(level(plank).copy(portal = portal(0.70f, 0.20f, 0.40f, 0.52f))))
        assertTrue("los dos aros casi juntos", LevelManager.hasOverlaps(level().copy(portal = portal(0.40f, 0.55f, 0.50f, 0.55f))))
        assertTrue("un aro sobre el agujero", LevelManager.hasOverlaps(level().copy(portal = portal(0.30f, 0.60f, 0.52f, 0.31f))))
        assertTrue("un aro sobre un rebotador", LevelManager.hasOverlaps(
            level().copy(portal = portal(0.30f, 0.60f, 0.70f, 0.50f), bumpers = listOf(NBumper(0.72f, 0.51f, 0.035f)))))
    }

    @Test
    fun `cada nivel trae un reto que se puede cumplir en las dos pantallas en las que se mide`() {
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            val ref = Difficulty.measure(level)
            val wide = Difficulty.measure(World.of(level, Difficulty.WIDE_W, Difficulty.WIDE_H))
            for (m in listOf(ref, wide)) {
                assertTrue("stage $stage: ${level.challenge.label} lo cumplen ${m.winsMeeting(level.challenge)} de ${m.wins}",
                    m.winsMeeting(level.challenge) >= Difficulty.MIN_CHALLENGE_WINS)
            }
            assertTrue("stage $stage: rebotes pedidos ${level.challenge.bounces}",
                level.challenge.bounces in 0..Difficulty.MAX_CHALLENGE_BOUNCES)
        }
    }

    @Test
    fun `los retos se alternan y casi nunca los cumple cualquier tiro`() {
        val levels = stages.map { LevelManager.levelFor(it) }
        val few = levels.count { it.challenge.atMost }
        assertTrue("retos de pocos rebotes: $few de ${levels.size}", few in 35..65)
        assertTrue("hay retos distintos", levels.map { it.challenge }.toSet().size >= 5)
        assertEquals("el stage 1, sin obstáculos, pide no tocar nada", Challenge(atMost = true, bounces = 0), levels[0].challenge)

        val trivial = levels.count { Difficulty.measure(it).let { m -> m.winsMeeting(it.challenge) == m.wins } }
        assertTrue("retos que cumple cualquier tiro: $trivial", trivial <= 3)
        // La mayoría sigue la alternancia: pocos rebotes en los impares, muchos en los pares
        val alternating = levels.count { it.challenge.atMost == (it.stage % 2 == 1) }
        assertTrue("siguen la alternancia: $alternating", alternating >= 80)
    }

    // ---- Figuras geométricas ----

    @Test
    fun `las figuras son convexas salvo la cruz, las estrellas y la flecha, y su vertice mas lejano esta a distancia 1 del centro`() {
        assertEquals(
            listOf("triángulo", "rombo", "trapecio", "romboide", "pentágono", "cruz", "estrella",
                "hexágono", "cuña", "flecha", "estrella de cuatro puntas"),
            ShapeKind.entries.map { it.label })
        assertEquals("cada una con su nombre y su plural, sin repetir",
            ShapeKind.entries.size * 2, ShapeKind.entries.flatMap { listOf(it.label, it.plural) }.toSet().size)
        assertEquals(listOf(3, 4, 4, 4, 5, 12, 10, 6, 3, 7, 8), ShapeKind.entries.map { it.outline.size })
        assertEquals(listOf(ShapeKind.CROSS, ShapeKind.STAR, ShapeKind.ARROW, ShapeKind.STAR4), ShapeKind.entries.filter { it.concave })
        for (kind in ShapeKind.entries) {
            val pts = kind.outline
            assertEquals("${kind.label}: tamaño", 1f, pts.maxOf { (x, y) -> kotlin.math.hypot(x, y) }, 0.02f)
            // Al recorrerla, los giros hacia un lado son esquinas y los giros hacia el otro, entrantes
            val turns = pts.indices.map { i ->
                val (ax, ay) = pts[i]
                val (bx, by) = pts[(i + 1) % pts.size]
                val (cx, cy) = pts[(i + 2) % pts.size]
                (bx - ax) * (cy - by) - (by - ay) * (cx - bx)
            }
            assertTrue("${kind.label}: ningún vértice de más, en línea con sus vecinos: $turns", turns.all { kotlin.math.abs(it) > 0.01f })
            val notches = minOf(turns.count { it > 0 }, turns.count { it < 0 })
            assertEquals("${kind.label}: entrantes", NOTCHES[kind] ?: 0, notches)
        }
    }

    @Test
    fun `el hexagono es regular, la cuna una rampa apoyada en su base y la flecha y la estrella de cuatro puntas simetricas`() {
        val hexagon = ShapeKind.HEXAGON.outline
        hexagon.forEach { (x, y) -> assertEquals("vértices a la misma distancia", 1f, kotlin.math.hypot(x, y), 0.001f) }
        hexagon.indices.forEach { i ->
            val (ax, ay) = hexagon[i]
            val (bx, by) = hexagon[(i + 1) % 6]
            assertEquals("lado $i tan largo como el radio", 1f, kotlin.math.hypot(bx - ax, by - ay), 0.001f)
        }

        // La cuña: base horizontal abajo, un lado vertical a la izquierda y la rampa bajando a la derecha
        val wedge = ShapeKind.WEDGE.outline
        val bottom = wedge.maxOf { it.second }
        val left = wedge.minOf { it.first }
        assertEquals("base horizontal", 2, wedge.count { it.second == bottom })
        assertEquals("lado vertical", 2, wedge.count { it.first == left })
        val top = wedge.single { it.second != bottom }
        val tip = wedge.single { it.first != left }
        assertEquals("la punta de arriba, sobre el ángulo recto", left, top.first, 0f)
        val steepness = (tip.second - top.second) / (tip.first - top.first)
        assertEquals("catetos 4 y 3", 0.75f, steepness, 0.001f)
        // Como en un tablón inclinado: si el viento pudiera con la pendiente, dejaría la bola quieta en la rampa
        assertTrue("el viento más fuerte no sujeta la bola en la rampa", steepness > LevelManager.MAX_WIND * 1.5f)
        assertTrue("más tumbada que 45°, para que se vea como una rampa", steepness < 1f)

        val arrow = ShapeKind.ARROW.outline
        assertEquals("simétrica de izquierda a derecha", arrow.map { (x, y) -> Math.round(-x * 1000) to y }.toSet(),
            arrow.map { (x, y) -> Math.round(x * 1000) to y }.toSet())
        assertEquals("sin girar apunta hacia arriba", 0f to -1f, arrow[0])
        val shaft = arrow.map { kotlin.math.abs(it.first) }.filter { it > 0f }.min()
        val head = arrow.maxOf { it.first }
        assertTrue("astil grueso: medio ancho $shaft", shaft > 0.35f)
        assertTrue("la punta sobresale del astil ($head), pero menos de lo que mide el astil de ancho", head > shaft * 1.5f && head - shaft < 2 * shaft)

        val star = ShapeKind.STAR4.outline
        star.forEachIndexed { i, (x, y) -> assertEquals("vértice $i", if (i % 2 == 0) 1f else 0.4f, kotlin.math.hypot(x, y), 0.001f) }
        assertEquals("las cuatro puntas iguales", star.map { (x, y) -> Math.round(y * 1000) to Math.round(-x * 1000) }.toSet(),
            star.map { (x, y) -> Math.round(x * 1000) to Math.round(y * 1000) }.toSet())
        assertEquals("sin girar, una punta mira hacia arriba", -1f, star[0].second, 0.001f)
    }

    @Test
    fun `la cruz y la estrella son gruesas - con entrantes menos hondos que anchos y el centro macizo`() {
        val cross = ShapeKind.CROSS.outline
        // Sin girar, la cruz tiene cuatro brazos iguales a lo largo de los ejes
        val arm = cross.maxOf { it.first }
        val half = cross.minOf { kotlin.math.abs(it.first) }
        assertEquals("simétrica", cross.map { (x, y) -> -x to -y }.toSet(), cross.toSet())
        assertEquals("los cuatro brazos iguales", cross.map { (x, y) -> y to -x }.toSet(), cross.toSet())
        assertTrue("brazos anchos: medio ancho $half de un largo $arm", half > arm * 0.35f)
        assertTrue("el rincón no es más hondo que el ancho del brazo", arm - half <= 2 * half)

        val star = ShapeKind.STAR.outline
        val radii = star.map { (x, y) -> kotlin.math.hypot(x, y) }
        assertEquals("puntas y entrantes se alternan", listOf(1f, 0.5f), radii.take(2).map { Math.round(it * 100) / 100f })
        radii.forEachIndexed { i, d -> assertEquals("vértice $i", if (i % 2 == 0) 1f else 0.5f, d, 0.001f) }
        assertEquals("sin girar, una punta mira hacia arriba", 0f, star[0].first, 0.001f)
        assertEquals(-1f, star[0].second, 0.001f)

        // El círculo con el que hasOverlaps tapa el centro de una figura cabe dentro de todas
        for (kind in ShapeKind.entries) {
            val pts = kind.outline
            val toSide = pts.indices.minOf { i ->
                val (ax, ay) = pts[i]
                val (bx, by) = pts[(i + 1) % pts.size]
                val t = (-(ax * (bx - ax) + ay * (by - ay)) / ((bx - ax) * (bx - ax) + (by - ay) * (by - ay))).coerceIn(0f, 1f)
                kotlin.math.hypot(ax + (bx - ax) * t, ay + (by - ay) * t)
            }
            assertTrue("${kind.label}: del centro al lado más cercano hay $toSide", toSide > 0.3f)
        }
    }

    @Test
    fun `los vertices de una figura salen de su centro, su tamano y su giro`() {
        val up = NShape(ShapeKind.TRIANGLE, 0.5f, 0.5f, 0.1f, 0f).vertices()
        assertEquals(3, up.size)
        assertEquals("sin girar, la punta mira hacia arriba", 0.5f, up[0].first, 0.0001f)
        // 0.1 anchos son 0.05625 de alto en un marco 9:16
        assertEquals(0.5f - 0.1f * World.FRAME_ASPECT, up[0].second, 0.0001f)

        val right = NShape(ShapeKind.TRIANGLE, 0.5f, 0.5f, 0.1f, 90f).vertices()
        assertEquals("girada 90°, la punta mira a la derecha", 0.6f, right[0].first, 0.0001f)
        assertEquals(0.5f, right[0].second, 0.0001f)

        val moved = NShape(ShapeKind.PENTAGON, 0.3f, 0.4f, 0.05f, 37f).vertices()
        assertEquals(5, moved.size)
        moved.forEach { (u, v) ->
            assertEquals("todos los vértices del pentágono a la misma distancia", 0.05f,
                kotlin.math.hypot(u - 0.3f, (v - 0.4f) / World.FRAME_ASPECT), 0.0001f)
        }
    }

    @Test
    fun `cada mundo desde el tercero estrena una figura y la presenta sola dos stages seguidos`() {
        assertEquals(21, LevelManager.FIRST_SHAPE_STAGE)
        assertEquals("una por mundo", Difficulty.WORLD_SIZE, LevelManager.SHAPE_STAGE_STEP)
        assertEquals(1, Difficulty.placeInWorld(LevelManager.FIRST_SHAPE_STAGE))

        assertTrue(LevelManager.shapeKindsFor(20).isEmpty())
        assertEquals(listOf(ShapeKind.TRIANGLE), LevelManager.shapeKindsFor(21))
        assertEquals(listOf(ShapeKind.TRIANGLE), LevelManager.shapeKindsFor(30))
        assertEquals(listOf(ShapeKind.TRIANGLE, ShapeKind.RHOMBUS), LevelManager.shapeKindsFor(31))
        assertEquals(ShapeKind.entries.take(5), LevelManager.shapeKindsFor(61))
        assertEquals("la cruz llega en el mundo 8", ShapeKind.CROSS, LevelManager.shapeKindsFor(71).last())
        assertEquals(ShapeKind.CROSS, LevelManager.shapeKindsFor(80).last())
        assertEquals("y la estrella en el 9", ShapeKind.STAR, LevelManager.shapeKindsFor(81).last())
        assertEquals(ShapeKind.entries.take(7), LevelManager.shapeKindsFor(90))
        assertEquals("después, el hexágono", ShapeKind.HEXAGON, LevelManager.shapeKindsFor(91).last())
        assertEquals("la cuña", ShapeKind.WEDGE, LevelManager.shapeKindsFor(101).last())
        assertEquals("la flecha", ShapeKind.ARROW, LevelManager.shapeKindsFor(111).last())
        assertEquals(ShapeKind.ARROW, LevelManager.shapeKindsFor(120).last())
        assertEquals("y la estrella de cuatro puntas", ShapeKind.STAR4, LevelManager.shapeKindsFor(121).last())
        assertEquals(ShapeKind.entries.toList(), LevelManager.shapeKindsFor(121))
        assertEquals(ShapeKind.entries.toList(), LevelManager.shapeKindsFor(5000))

        assertEquals(listOf(21, 22, 31, 32, 41, 42, 51, 52, 61, 62, 71, 72, 81, 82, 91, 92, 101, 102, 111, 112, 121, 122),
            (1..300).filter { LevelManager.introducesShape(it) })

        for (stage in manyStages) {
            val level = LevelManager.levelFor(stage)
            if (stage < LevelManager.FIRST_SHAPE_STAGE) assertTrue("stage $stage: aún sin figuras", level.shapes.isEmpty())
            assertTrue("stage $stage: como mucho dos figuras", level.shapes.size <= 2)
            assertTrue("stage $stage: solo figuras ya estrenadas",
                level.shapes.all { it.kind in LevelManager.shapeKindsFor(stage) })
            if (LevelManager.introducesShape(stage)) {
                assertEquals("stage $stage: presenta su figura, ella sola",
                    listOf(LevelManager.shapeKindsFor(stage).last()), level.shapes.map { it.kind })
            }
        }
    }

    @Test
    fun `a la larga salen todas las figuras, niveles con dos y niveles sin ninguna`() {
        val late = (LevelManager.FIRST_SHAPE_STAGE..manyStages.last).map { LevelManager.levelFor(it) }
        assertEquals(ShapeKind.entries.toSet(), late.flatMap { it.shapes }.map { it.kind }.toSet())
        assertTrue(late.any { it.shapes.size == 2 })
        assertTrue(late.any { it.shapes.isEmpty() })
        assertTrue("giradas de muchas maneras", late.flatMap { it.shapes }.filter { !it.kind.upright }.map { (it.angle / 45).toInt() }.toSet().size >= 6)
    }

    @Test
    fun `el rombo, el trapecio, el romboide y la cuna salen siempre derechos y las demas figuras giradas`() {
        assertEquals(listOf(ShapeKind.RHOMBUS, ShapeKind.TRAPEZOID, ShapeKind.RHOMBOID, ShapeKind.WEDGE), ShapeKind.entries.filter { it.upright })
        // Derechos: el rombo de pie y los otros dos con las dos bases horizontales
        val rhombus = ShapeKind.RHOMBUS.outline
        assertTrue("rombo más alto que ancho", rhombus.maxOf { it.second } > rhombus.maxOf { it.first } * 1.5f)
        for (kind in listOf(ShapeKind.TRAPEZOID, ShapeKind.RHOMBOID)) {
            assertEquals("${kind.label}: bases horizontales", 2, kind.outline.map { it.second }.toSet().size)
        }

        // Hasta el 200, para que también la última figura (la estrella de cuatro puntas, del 121) salga varias veces
        val shapes = (LevelManager.FIRST_SHAPE_STAGE..200).flatMap { LevelManager.levelFor(it).shapes }
        for (kind in ShapeKind.entries) {
            val angles = shapes.filter { it.kind == kind }.map { it.angle }
            assertTrue("${kind.label}: sale varias veces (${angles.size})", angles.size >= 3)
            if (kind.upright) assertTrue("${kind.label}: sin girar, $angles", angles.all { it == 0f })
            else assertTrue("${kind.label}: con giros distintos, $angles", angles.toSet().size >= 3)
        }
    }

    @Test
    fun `las figuras son grandes - de tres a algo mas de cuatro radios de bola, como un tablon corto`() {
        assertTrue(LevelManager.MIN_SHAPE_R >= LevelManager.BALL_R * 3f)
        assertTrue(LevelManager.MAX_SHAPE_R <= LevelManager.BALL_R * 4.5f)
        assertTrue(LevelManager.MAX_SHAPE_R > LevelManager.MIN_SHAPE_R * 1.25f)
        val shapes = (LevelManager.FIRST_SHAPE_STAGE..manyStages.last).flatMap { LevelManager.levelFor(it).shapes }
        for (kind in ShapeKind.entries) {
            // De lado a lado, la más estrecha (el rombo) ya es bastante más ancha que la bola
            val widths = shapes.filter { it.kind == kind }.map { s -> s.vertices().let { v -> v.maxOf { it.first } - v.minOf { it.first } } }
            assertTrue("${kind.label}: anchos $widths", widths.all { it > LevelManager.BALL_R * 3.5f })
        }
        assertTrue("las hay de tamaños distintos", shapes.maxOf { it.r } - shapes.minOf { it.r } > 0.02f)
    }

    @Test
    fun `el rombo, el trapecio y el romboide son un 25 por ciento mas grandes y la cuna un 60`() {
        val bigger = mapOf(ShapeKind.RHOMBUS to 1.25f, ShapeKind.TRAPEZOID to 1.25f, ShapeKind.RHOMBOID to 1.25f, ShapeKind.WEDGE to 1.6f)
        for (kind in ShapeKind.entries) assertEquals(kind.label, bigger[kind] ?: 1f, kind.size, 0f)
        val shapes = (LevelManager.FIRST_SHAPE_STAGE..manyStages.last).flatMap { LevelManager.levelFor(it).shapes }
        for ((kind, factor) in bigger) {
            val sizes = shapes.filter { it.kind == kind && it.spin == null }.map { it.r }
            assertTrue("${kind.label}: sale ($sizes)", sizes.isNotEmpty())
            assertTrue("${kind.label}: tamaños $sizes", sizes.all { it >= LevelManager.MIN_SHAPE_R * factor - 1e-6f })
        }
    }

    @Test
    fun `solo la cuna gira a tamano normal - las demas giran con su tamano`() {
        for (kind in ShapeKind.entries) {
            assertEquals(kind.label, if (kind == ShapeKind.WEDGE) 1f else kind.size, kind.spinSize, 0f)
        }
    }

    @Test
    fun `a la larga giran cunas, a tamano normal, y las quietas siguen agrandadas`() {
        val first = LevelManager.FIRST_SPINNING_SHAPE_STAGE
        val wedges = (first + 2..first + 90).flatMap { LevelManager.levelFor(it).shapes }.filter { it.kind == ShapeKind.WEDGE }
        val spinning = wedges.filter { it.spin != null }
        assertTrue("giran cuñas: $wedges", spinning.isNotEmpty())
        assertTrue("a tamaño normal: $spinning", spinning.all { it.r <= LevelManager.MAX_SHAPE_R + 1e-6f })
        assertTrue("y las quietas, agrandadas: $wedges", wedges.filter { it.spin == null }.all { it.r >= LevelManager.MIN_SHAPE_R * 1.6f - 1e-6f })
    }

    @Test
    fun `la cuna agrandada es tan ancha como el trapecio y el romboide agrandados`() {
        fun width(kind: ShapeKind) = NShape(kind, 0.5f, 0.5f, LevelManager.MAX_SHAPE_R * kind.size, 0f).vertices()
            .let { v -> v.maxOf { it.first } - v.minOf { it.first } }
        val wedge = width(ShapeKind.WEDGE)
        for (kind in listOf(ShapeKind.TRAPEZOID, ShapeKind.RHOMBOID)) {
            assertTrue("cuña $wedge frente a ${kind.label} ${width(kind)}", wedge > width(kind) * 0.85f && wedge < width(kind) * 1.15f)
        }
    }

    @Test
    fun `las figuras quedan en la pared, lejos de los lados, y con un tamano razonable`() {
        val side = LevelManager.SIDE_MARGIN
        for (stage in manyStages) {
            val level = LevelManager.levelFor(stage)
            level.shapes.forEach { s ->
                val factor = if (s.spin != null) s.kind.spinSize else s.kind.size
                assertTrue("stage $stage: tamaño ${s.r}", s.r in LevelManager.MIN_SHAPE_R * factor - 1e-6f..LevelManager.MAX_SHAPE_R * factor + 1e-6f)
                assertTrue("stage $stage: giro ${s.angle}", s.angle in 0f..360f)
                s.vertices().forEach { (u, v) ->
                    assertTrue("stage $stage: vértice lejos de los lados ($u)", u in side - 0.0001f..1f - side + 0.0001f)
                    assertTrue("stage $stage: vértice en la pared ($v)", v > 0.17f && v < LevelManager.COUNTER_V - 0.04f)
                }
            }
            // La clavija que vigila el agujero no se quita para hacer sitio a las figuras
            if (stage >= LevelManager.FIRST_PEG_STAGE) assertTrue("stage $stage", level.pegs.isNotEmpty())
        }
    }

    @Test
    fun `detecta figuras encimadas o pegadas a otros elementos`() {
        val plank = NRect(0.30f, 0.50f, 0.25f, 0.022f) // u 0.30..0.55, v 0.50..0.522
        fun square(u: Float, v: Float, r: Float = 0.06f) = listOf(NShape(ShapeKind.RHOMBUS, u, v, r, 0f))

        assertTrue("sobre el tablón", LevelManager.hasOverlaps(level(plank).copy(shapes = square(0.40f, 0.51f))))
        assertTrue("una punta rozando el tablón", LevelManager.hasOverlaps(level(plank).copy(shapes = square(0.40f, 0.46f))))
        assertTrue("tan cerca que la bola se encajaría", LevelManager.hasOverlaps(level(plank).copy(shapes = square(0.40f, 0.44f))))
        assertTrue("bien separada", !LevelManager.hasOverlaps(level(plank).copy(shapes = square(0.40f, 0.62f))))

        assertTrue("una clavija dentro de la figura",
            LevelManager.hasOverlaps(level(pegs = listOf(NPeg(0.40f, 0.55f, 0.01f))).copy(shapes = square(0.40f, 0.55f, 0.065f))))
        assertTrue("dos figuras que se pisan",
            LevelManager.hasOverlaps(level().copy(shapes = square(0.40f, 0.55f) + square(0.44f, 0.56f))))
        assertTrue("dos figuras separadas",
            !LevelManager.hasOverlaps(level().copy(shapes = square(0.30f, 0.55f) + square(0.65f, 0.55f))))
        assertTrue("sobre el aro del agujero", LevelManager.hasOverlaps(level().copy(shapes = square(0.58f, 0.30f))))
        assertTrue("bajo un aro del portal", LevelManager.hasOverlaps(
            level().copy(shapes = square(0.40f, 0.55f), portal = NPortal(0.41f, 0.56f, 0.70f, 0.45f, 0.045f))))
        assertTrue("junto a un rebotador", LevelManager.hasOverlaps(
            level().copy(shapes = square(0.40f, 0.55f), bumpers = listOf(NBumper(0.49f, 0.55f, 0.035f)))))
    }

    @Test
    fun `nada se mete en los entrantes de una figura`() {
        for (kind in ShapeKind.entries.filter { it.concave }) for (angle in listOf(0f, 20f, 45f)) {
            val shape = NShape(kind, 0.40f, 0.55f, LevelManager.MAX_SHAPE_R, angle)
            val alone = level().copy(shapes = listOf(shape))
            assertTrue("${kind.label} sola", !LevelManager.hasOverlaps(alone))

            // En anchos de marco a lo largo de los dos ejes, para medir sin deformar
            val pts = shape.vertices().map { (u, v) -> u to v / World.FRAME_ASPECT }
            // El fondo de cada entrante es el vértice en el que el contorno gira al revés; desde él,
            // la suma de las direcciones hacia sus dos vecinos apunta hacia fuera, entre los dos brazos
            fun toward(i: Int, j: Int): Pair<Float, Float> {
                val (ax, ay) = pts[i.mod(pts.size)]
                val (bx, by) = pts[j.mod(pts.size)]
                val d = kotlin.math.hypot(bx - ax, by - ay)
                return (bx - ax) / d to (by - ay) / d
            }
            fun turn(i: Int) = toward(i - 1, i).let { (ax, ay) -> toward(i, i + 1).let { (bx, by) -> ax * by - ay * bx } }
            // El signo del área dice en qué sentido se recorre el contorno: los giros en contra son los entrantes
            val area = pts.indices.sumOf { i -> pts[i].let { (ax, ay) -> pts[(i + 1) % pts.size].let { (bx, by) -> (ax * by - ay * bx).toDouble() } } }
            val notches = pts.indices.filter { (turn(it) > 0) != (area > 0) }
            assertEquals("${kind.label}: entrantes", NOTCHES.getValue(kind), notches.size)
            for (i in notches) {
                // Una clavija pequeña justo fuera del fondo del entrante, entre los dos brazos
                val (px, py) = pts[i]
                val (ax, ay) = toward(i, i - 1)
                val (bx, by) = toward(i, i + 1)
                val out = kotlin.math.hypot(ax + bx, ay + by)
                val peg = NPeg(px + (ax + bx) / out * 0.02f, (py + (ay + by) / out * 0.02f) * World.FRAME_ASPECT, 0.008f)
                // Sin la figura la clavija no molesta a nadie: es la figura la que la rechaza
                assertTrue(!LevelManager.hasOverlaps(level().copy(pegs = listOf(peg))))
                assertTrue("${kind.label} girada $angle°: clavija en el entrante $i",
                    LevelManager.hasOverlaps(alone.copy(pegs = listOf(peg))))
            }
            assertTrue("${kind.label}: una clavija dentro, en el centro",
                LevelManager.hasOverlaps(alone.copy(pegs = listOf(NPeg(shape.u, shape.v, 0.008f)))))
            assertTrue("${kind.label}: una clavija lejos no molesta",
                !LevelManager.hasOverlaps(alone.copy(pegs = listOf(NPeg(0.75f, 0.55f, 0.008f)))))
        }
    }

    @Test
    fun `los dos stages que estrenan cada figura la traen, y se pueden ganar`() {
        val premieres = ShapeKind.entries.flatMap { kind ->
            val first = LevelManager.FIRST_SHAPE_STAGE + kind.ordinal * LevelManager.SHAPE_STAGE_STEP
            listOf(first to kind, first + 1 to kind)
        }
        assertEquals(71 to ShapeKind.CROSS, premieres[10])
        assertEquals(122 to ShapeKind.STAR4, premieres.last())
        for ((stage, kind) in premieres) {
            val level = LevelManager.levelFor(stage)
            assertEquals("stage $stage", listOf(kind), level.shapes.map { it.kind })
            assertTrue("stage $stage: sin solapes", !LevelManager.hasOverlaps(level))
            assertTrue("stage $stage: algún tiro entra", Difficulty.measure(level).wins > 0)
        }
    }

    // ---- Figuras de goma ----

    @Test
    fun `solo pueden ser de goma las figuras sin entrantes, y giradas sin caras casi planas arriba`() {
        assertEquals(listOf(ShapeKind.TRIANGLE, ShapeKind.RHOMBUS, ShapeKind.PENTAGON, ShapeKind.HEXAGON, ShapeKind.WEDGE),
            ShapeKind.entries.filter { it.canBeRubber })
        for (kind in ShapeKind.entries.filter { it.concave }) assertTrue(kind.label, kind.rubberAngles.isEmpty())
        // El trapecio y el romboide van derechos, con la base de arriba plana
        assertTrue(ShapeKind.TRAPEZOID.rubberAngles.isEmpty() && ShapeKind.RHOMBOID.rubberAngles.isEmpty())
        assertEquals("el rombo y la cuña, derechos", listOf(0), ShapeKind.RHOMBUS.rubberAngles)
        assertEquals(listOf(0), ShapeKind.WEDGE.rubberAngles)
        // Con una punta arriba sí; con una cara plana arriba, no
        assertTrue(ShapeKind.TRIANGLE.rubberFits(0f) && !ShapeKind.TRIANGLE.rubberFits(180f))
        assertTrue(ShapeKind.HEXAGON.rubberFits(0f) && !ShapeKind.HEXAGON.rubberFits(30f))
        assertTrue(ShapeKind.PENTAGON.rubberFits(0f) && !ShapeKind.PENTAGON.rubberFits(36f))
        // Las que giran tienen varios giros posibles, todos múltiplos de 45° y ninguno con una
        // cara casi plana arriba
        for (kind in listOf(ShapeKind.TRIANGLE, ShapeKind.PENTAGON, ShapeKind.HEXAGON)) {
            assertTrue("${kind.label}: ${kind.rubberAngles}", kind.rubberAngles.size >= 2)
            for (angle in kind.rubberAngles) {
                assertEquals("${kind.label} a $angle°", 0, angle % 45)
                val flattest = flattestUpFace(NShape(kind, 0.5f, 0.5f, 0.1f, angle.toFloat()))
                assertTrue("${kind.label} a $angle°: cara de arriba a $flattest°", flattest >= LevelManager.RUBBER_MIN_TILT_DEG - 0.01f)
            }
        }
    }

    /**
     * Inclinación, en grados, de la cara más plana de las que miran hacia arriba (su punto medio
     * queda por encima del centro), medida en píxeles, sin deformar.
     */
    private fun flattestUpFace(shape: NShape): Float {
        val pts = shape.vertices().map { (u, v) -> Offset(u, v / World.FRAME_ASPECT) }
        val center = Offset(shape.u, shape.v / World.FRAME_ASPECT)
        return pts.indices.mapNotNull { i ->
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            val tilt = Math.toDegrees(kotlin.math.atan2(abs(b.y - a.y), abs(b.x - a.x)).toDouble()).toFloat()
            // Una cara casi plana mira hacia arriba si queda por encima del centro
            if ((a.y + b.y) / 2 < center.y && tilt < 89f) tilt else null
        }.minOrNull() ?: 90f
    }

    @Test
    fun `las figuras de goma se estrenan solas en el 126 y el 127, y antes no hay ninguna`() {
        assertEquals(126, LevelManager.FIRST_RUBBER_SHAPE_STAGE)
        assertEquals("en el respiro de la mitad del mundo", Difficulty.RHYTHM.max(),
            Difficulty.RHYTHM[Difficulty.placeInWorld(LevelManager.FIRST_RUBBER_SHAPE_STAGE) - 1])
        assertEquals(listOf(126, 127), (1..300).filter { LevelManager.introducesRubberShape(it) })
        assertTrue("sin chocar con el estreno de una figura", (1..300).none { LevelManager.introducesRubberShape(it) && LevelManager.introducesShape(it) })
        // Si se añade otra figura, se estrena en el 131: después de la goma
        assertEquals(131, LevelManager.FIRST_SHAPE_STAGE + ShapeKind.entries.size * LevelManager.SHAPE_STAGE_STEP)

        for (stage in manyStages) {
            val level = LevelManager.levelFor(stage)
            if (stage < LevelManager.FIRST_RUBBER_SHAPE_STAGE) assertTrue("stage $stage: aún sin goma", level.shapes.none { it.rubber })
            if (LevelManager.introducesRubberShape(stage)) {
                assertEquals("stage $stage: una sola figura, de goma", listOf(true), level.shapes.map { it.rubber })
                assertTrue("stage $stage: sin solapes", !LevelManager.hasOverlaps(level))
                assertTrue("stage $stage: algún tiro entra", Difficulty.measure(level).wins > 0)
            }
            for (shape in level.shapes.filter { it.rubber }) {
                assertTrue("stage $stage: ${shape.kind.label} puede ser de goma", shape.kind.canBeRubber)
                assertTrue("stage $stage: $shape sin caras planas arriba", flattestUpFace(shape) >= LevelManager.RUBBER_MIN_TILT_DEG - 0.01f)
            }
        }
    }

    @Test
    fun `tras su estreno salen figuras de goma de varias clases, entre otras de madera`() {
        // Hasta donde llegan también los tests de lo que se mueve, que ya calculan esos niveles
        val late = (LevelManager.FIRST_RUBBER_SHAPE_STAGE + 2..LevelManager.FIRST_RUBBER_SHAPE_STAGE + 90).flatMap { LevelManager.levelFor(it).shapes }
        val rubber = late.filter { it.rubber }
        assertTrue("salen de goma: ${rubber.size}", rubber.size >= 3)
        assertTrue("de varias clases: ${rubber.map { it.kind }}", rubber.map { it.kind }.toSet().size >= 3)
        val canBe = late.filter { it.kind.canBeRubber }
        assertTrue("pero la mayoría de las que podrían serlo son de madera: ${rubber.size} de ${canBe.size}", rubber.size < canBe.size / 2)
        assertTrue("y las que no pueden serlo siguen saliendo", late.any { !it.kind.canBeRubber })
    }

    // ---- Figuras móviles ----

    @Test
    fun `solo se mueven las figuras sin entrantes, y de arriba abajo solo sin caras casi planas arriba`() {
        for (kind in ShapeKind.entries) for (angle in listOf(0f, 30f, 180f)) {
            if (kind.concave) assertTrue("${kind.label}: nunca se mueve", !kind.canSway(false, angle) && !kind.canSway(true, angle))
            else assertTrue("${kind.label}: de lado a lado, siempre", kind.canSway(false, angle))
            assertEquals("${kind.label} a $angle°", kind.rubberFits(angle), kind.canSway(true, angle))
        }
        assertTrue("el trapecio, con la base de arriba plana, no sube y baja", !ShapeKind.TRAPEZOID.canSway(true, 0f))
        assertTrue("el triángulo con la punta arriba, sí", ShapeKind.TRIANGLE.canSway(true, 0f))
        assertTrue("con una cara plana arriba, no", !ShapeKind.TRIANGLE.canSway(true, 180f))
    }

    @Test
    fun `las figuras moviles se estrenan solas en el 136 y el 137, y antes no se mueve ninguna`() {
        assertEquals(136, LevelManager.FIRST_MOVING_SHAPE_STAGE)
        assertEquals("en el respiro de la mitad del mundo", Difficulty.RHYTHM.max(),
            Difficulty.RHYTHM[Difficulty.placeInWorld(LevelManager.FIRST_MOVING_SHAPE_STAGE) - 1])
        assertEquals(listOf(136, 137), (1..300).filter { LevelManager.introducesMovingShape(it) })
        assertTrue("sin chocar con otros estrenos", (1..300).none {
            LevelManager.introducesMovingShape(it) && (LevelManager.introducesShape(it) || LevelManager.introducesRubberShape(it))
        })

        for (stage in manyStages) {
            val level = LevelManager.levelFor(stage)
            if (stage < LevelManager.FIRST_MOVING_SHAPE_STAGE) assertTrue("stage $stage: aún no se mueven", level.shapes.none { it.sway != null })
            if (LevelManager.introducesMovingShape(stage)) {
                val shape = level.shapes.single()
                assertNotNull("stage $stage: la figura se mueve", shape.sway)
                assertTrue("stage $stage: de madera", !shape.rubber)
                assertEquals("stage $stage: nada más se mueve", 0, movers(level))
                assertTrue("stage $stage: sin solapes", !LevelManager.hasOverlaps(level))
                assertTrue("stage $stage: algún tiro entra", Difficulty.measure(level).wins > 0)
            }
        }
    }

    /** Stages en los que ya pueden moverse figuras, sin contar su presentación. */
    private val movingShapeStages = LevelManager.FIRST_MOVING_SHAPE_STAGE + 2..LevelManager.FIRST_MOVING_SHAPE_STAGE + 80

    @Test
    fun `el recorrido entero de cada figura movil queda en su franja de la pared, lejos de los lados`() {
        val moving = (LevelManager.FIRST_MOVING_SHAPE_STAGE..movingShapeStages.last).flatMap { stage ->
            LevelManager.levelFor(stage).shapes.filter { it.sway != null }.map { stage to it }
        }
        assertTrue("salen varias: ${moving.size}", moving.size >= 6)
        for ((stage, s) in moving) {
            val sway = s.sway!!
            val what = "stage $stage: $s"
            assertTrue("$what: puede moverse así", s.kind.canSway(sway.vertical, s.angle))
            assertTrue(what, sway.travel in LevelManager.MIN_ROUND_TRAVEL..LevelManager.MAX_ROUND_TRAVEL)
            assertTrue(what, sway.period in LevelManager.MIN_SWAY_PERIOD..LevelManager.MAX_SWAY_PERIOD)
            for (shift in listOf(-1f, 1f)) {
                val end = s.vertices().map { (u, v) -> (u + sway.du * shift) to (v + sway.dv * shift) }
                assertTrue("$what: lejos de los lados", end.all { (u, _) -> u >= LevelManager.SIDE_MARGIN && u <= 1f - LevelManager.SIDE_MARGIN })
                val v = s.v + sway.dv * shift
                assertTrue("$what: en su franja", v >= LevelManager.SHAPE_TOP_V - 1e-5f && v <= LevelManager.SHAPE_BOTTOM_V + 1e-5f)
            }
        }
    }

    @Test
    fun `una figura estrecha puede ir de lado a lado cerca del borde aunque su radio no quepa`() {
        // Rombo grande: radio 0.1375, pero solo 0.0825 de ancho a cada lado del centro
        val rhombus = NShape(ShapeKind.RHOMBUS, 0.35f, 0.40f, LevelManager.MAX_SHAPE_R * ShapeKind.RHOMBUS.size, 0f)
        val sideways = NSway(0.06f, 200, 0f, vertical = false)
        assertTrue("radio que no cabe", rhombus.u - rhombus.r - sideways.du < LevelManager.SIDE_MARGIN)
        assertTrue("pero los vértices sí", LevelManager.swayFits(rhombus.copy(sway = sideways)))
        assertFalse("más cerca del borde, un extremo se sale", LevelManager.swayFits(rhombus.copy(u = 0.33f, sway = sideways)))
        assertFalse("y por la derecha igual", LevelManager.swayFits(rhombus.copy(u = 0.67f, sway = sideways)))
    }

    @Test
    fun `una figura que va de arriba abajo tiene que quedarse en su franja`() {
        val hexagon = NShape(ShapeKind.HEXAGON, 0.5f, 0.40f, 0.08f, 0f)
        val upDown = NSway(0.05f, 200, 0f, vertical = true)
        assertTrue(LevelManager.swayFits(hexagon.copy(sway = upDown)))
        assertFalse("muy arriba", LevelManager.swayFits(hexagon.copy(v = LevelManager.SHAPE_TOP_V + 0.02f, sway = upDown)))
        assertFalse("muy abajo", LevelManager.swayFits(hexagon.copy(v = LevelManager.SHAPE_BOTTOM_V - 0.02f, sway = upDown)))
        assertTrue("quieta, cabe siempre", LevelManager.swayFits(hexagon))
    }

    @Test
    fun `a la larga se mueven figuras de lado a lado y de arriba abajo, de madera y de goma, y otras se quedan quietas`() {
        val shapes = movingShapeStages.flatMap { LevelManager.levelFor(it).shapes }
        val moving = shapes.filter { it.sway != null }
        assertTrue("de lado a lado", moving.any { !it.sway!!.vertical })
        assertTrue("de arriba abajo", moving.any { it.sway!!.vertical })
        assertTrue("de varias clases: ${moving.map { it.kind }}", moving.map { it.kind }.toSet().size >= 3)
        assertTrue("las que pueden moverse no lo hacen todas: ${moving.size} de ${shapes.count { !it.kind.concave }}",
            moving.size < shapes.count { !it.kind.concave })
        assertTrue("las de entrantes siguen saliendo, quietas", shapes.any { it.kind.concave })
    }

    @Test
    fun `una figura movil cuenta por todo su recorrido al buscar elementos encimados`() {
        val hexagon = NShape(ShapeKind.HEXAGON, 0.50f, 0.50f, 0.08f, 0f)
        fun with(shape: NShape, peg: NPeg) = level(pegs = listOf(peg)).copy(shapes = listOf(shape))

        // Una clavija a un lado y otra debajo: quieta no las roza; moviéndose hacia ellas, sí
        val beside = NPeg(0.66f, 0.50f, 0.022f)
        val below = NPeg(0.50f, 0.50f + 0.17f * World.FRAME_ASPECT, 0.022f)
        assertTrue(!LevelManager.hasOverlaps(with(hexagon, beside)) && !LevelManager.hasOverlaps(with(hexagon, below)))
        val sideways = hexagon.copy(sway = NSway(0.05f, 240))
        val upDown = hexagon.copy(sway = NSway(0.05f, 240, vertical = true))
        assertTrue("de lado, hacia la de al lado", LevelManager.hasOverlaps(with(sideways, beside)))
        assertTrue("de lado, la de debajo no estorba", !LevelManager.hasOverlaps(with(sideways, below)))
        assertTrue("de arriba abajo, hacia la de debajo", LevelManager.hasOverlaps(with(upDown, below)))
        assertTrue("de arriba abajo, la de al lado no estorba", !LevelManager.hasOverlaps(with(upDown, beside)))

        // Una clavija justo encima de la mitad del recorrido: no está cerca de la figura en ninguno
        // de los dos extremos, pero la punta de arriba pasa por debajo de ella
        val wide = hexagon.copy(sway = NSway(0.15f, 240))
        val top = 0.50f - 0.08f * World.FRAME_ASPECT
        val over = NPeg(0.50f, top - (0.022f + 0.03f) * World.FRAME_ASPECT, 0.022f)
        for (end in listOf(0.35f, 0.65f)) assertTrue("en el extremo $end no la roza", !LevelManager.hasOverlaps(with(hexagon.copy(u = end), over)))
        assertTrue("a medio camino, sí", LevelManager.hasOverlaps(with(wide, over)))
    }

    // ---- Agujero móvil ----

    private fun orbits(level: LevelSpec) = level.pegs.any { it.orbit != null } || level.bumpers.any { it.orbit != null }

    @Test
    fun `el agujero movil se estrena en el 146 y el 147, con nada mas moviendose, y antes no se mueve`() {
        assertEquals(146, LevelManager.FIRST_MOVING_HOLE_STAGE)
        assertEquals("en el respiro de la mitad del mundo", Difficulty.RHYTHM.max(),
            Difficulty.RHYTHM[Difficulty.placeInWorld(LevelManager.FIRST_MOVING_HOLE_STAGE) - 1])
        assertEquals(listOf(146, 147), (1..300).filter { LevelManager.introducesMovingHole(it) })
        assertTrue("sin chocar con otros estrenos", (1..300).none {
            LevelManager.introducesMovingHole(it) && (LevelManager.introducesShape(it) ||
                LevelManager.introducesRubberShape(it) || LevelManager.introducesMovingShape(it))
        })

        for (stage in 1..LevelManager.FIRST_MOVING_HOLE_STAGE + 1) {
            val level = LevelManager.levelFor(stage)
            if (stage < LevelManager.FIRST_MOVING_HOLE_STAGE) assertNull("stage $stage: el agujero aún no se mueve", level.holeSway)
            if (LevelManager.introducesMovingHole(stage)) {
                assertNotNull("stage $stage: el agujero se mueve", level.holeSway)
                assertEquals("stage $stage: nada más se mueve", 0, movers(level))
                assertTrue("stage $stage: ni las figuras", level.shapes.none { it.sway != null })
                assertTrue("stage $stage: sin solapes", !LevelManager.hasOverlaps(level))
                assertTrue("stage $stage: algún tiro entra", Difficulty.measure(level).wins > 0)
            }
        }
    }

    /** Stages en los que el agujero ya puede moverse, presentación incluida. */
    private val movingHoleStages = LevelManager.FIRST_MOVING_HOLE_STAGE..LevelManager.FIRST_MOVING_HOLE_STAGE + 70

    @Test
    fun `el agujero movil va de lado a lado sin salirse de la vista y sin guardianes en orbita`() {
        val levels = movingHoleStages.map { LevelManager.levelFor(it) }
        val moving = levels.filter { it.holeSway != null }
        assertTrue("se mueve en varios: ${moving.size}", moving.size >= 6)
        assertTrue("pero no en todos", moving.size < levels.size / 2)
        assertTrue("y en los demás sigue habiendo órbitas", levels.any { it.holeSway == null && orbits(it) })
        for (level in moving) {
            val sway = level.holeSway!!
            val what = "stage ${level.stage}: $sway"
            assertTrue("$what: de lado a lado", !sway.vertical)
            assertTrue(what, sway.travel in LevelManager.MIN_HOLE_TRAVEL..LevelManager.MAX_HOLE_TRAVEL)
            assertTrue(what, sway.period in LevelManager.MIN_SWAY_PERIOD..LevelManager.MAX_SWAY_PERIOD)
            assertTrue("$what: a la vista en u=${level.holeU}", level.holeU - sway.travel >= LevelManager.HOLE_MIN_U - 1e-5f &&
                level.holeU + sway.travel <= LevelManager.HOLE_MAX_U + 1e-5f)
            assertTrue("$what: sin guardianes en órbita", !orbits(level))
            assertTrue("$what: sin solapes", !LevelManager.hasOverlaps(level))
        }
    }

    @Test
    fun `el aro del agujero movil cuenta por todo su recorrido al buscar elementos encimados`() {
        // Agujero en (0.5, 0.3), radio 0.07: su aro pintado llega a 0.105 del centro
        val beside = NPeg(0.5f + 0.105f + 0.022f + 0.02f, 0.30f, 0.022f)
        val above = NPeg(0.5f, 0.30f - (0.105f + 0.022f + 0.02f) * World.FRAME_ASPECT, 0.022f)
        val still = level(pegs = listOf(beside, above))
        assertTrue("quieto no roza ninguna", !LevelManager.hasOverlaps(still))
        val moving = still.copy(holeSway = NSway(0.05f, 240))
        assertTrue("moviéndose de lado pisa la de al lado", LevelManager.hasOverlaps(moving))
        assertTrue("y la de encima no estorba", !LevelManager.hasOverlaps(moving.copy(pegs = listOf(above))))
    }

    // ---- Molinillos ----

    @Test
    fun `solo giran las figuras sin entrantes`() {
        assertEquals(ShapeKind.entries.filter { !it.concave }, ShapeKind.entries.filter { it.canSpin })
        assertTrue(ShapeKind.TRAPEZOID.canSpin && !ShapeKind.CROSS.canSpin && !ShapeKind.STAR4.canSpin)
    }

    @Test
    fun `los molinillos se estrenan solos en el 156 y el 157, y antes no gira ninguna figura`() {
        assertEquals(156, LevelManager.FIRST_SPINNING_SHAPE_STAGE)
        assertEquals("en el respiro de la mitad del mundo", Difficulty.RHYTHM.max(),
            Difficulty.RHYTHM[Difficulty.placeInWorld(LevelManager.FIRST_SPINNING_SHAPE_STAGE) - 1])
        assertEquals(listOf(156, 157), (1..300).filter { LevelManager.introducesSpinningShape(it) })
        assertTrue("sin chocar con otros estrenos", (1..300).none {
            LevelManager.introducesSpinningShape(it) && (LevelManager.introducesShape(it) || LevelManager.introducesRubberShape(it) ||
                LevelManager.introducesMovingShape(it) || LevelManager.introducesMovingHole(it))
        })

        for (stage in 1..LevelManager.FIRST_SPINNING_SHAPE_STAGE + 1) {
            val level = LevelManager.levelFor(stage)
            if (stage < LevelManager.FIRST_SPINNING_SHAPE_STAGE) assertTrue("stage $stage: aún no gira ninguna", level.shapes.none { it.spin != null })
            if (LevelManager.introducesSpinningShape(stage)) {
                val shape = level.shapes.single()
                assertNotNull("stage $stage: la figura gira", shape.spin)
                assertTrue("stage $stage: de madera y sin vaivén", !shape.rubber && shape.sway == null)
                assertEquals("stage $stage: nada más se mueve", 0, movers(level))
                assertNull("stage $stage: ni el agujero", level.holeSway)
                assertTrue("stage $stage: sin solapes", !LevelManager.hasOverlaps(level))
                assertTrue("stage $stage: algún tiro entra", Difficulty.measure(level).wins > 0)
            }
        }
    }

    @Test
    fun `a la larga giran figuras de varias clases y en los dos sentidos, siempre de madera, sin entrantes y sin vaiven`() {
        val first = LevelManager.FIRST_SPINNING_SHAPE_STAGE
        val shapes = (first + 2..first + 90).flatMap { stage -> LevelManager.levelFor(stage).shapes.map { stage to it } }
        val spinning = shapes.filter { it.second.spin != null }
        assertTrue("giran varias: ${spinning.size}", spinning.size >= 5)
        assertTrue("de varias clases", spinning.map { it.second.kind }.toSet().size >= 3)
        assertEquals("en los dos sentidos", setOf(true, false), spinning.map { it.second.spin!!.clockwise }.toSet())
        assertTrue("pero no todas", spinning.size < shapes.count { it.second.kind.canSpin })
        for ((stage, s) in spinning) {
            val what = "stage $stage: $s"
            assertTrue("$what: sin entrantes", s.kind.canSpin)
            assertTrue("$what: de madera", !s.rubber)
            assertTrue("$what: sin vaivén", s.sway == null)
            assertTrue(what, s.spin!!.period in LevelManager.MIN_SPIN_PERIOD..LevelManager.MAX_SPIN_PERIOD)
            // El círculo que barre queda lejos de los lados
            assertTrue(what, s.u - s.r >= LevelManager.SIDE_MARGIN - 1e-5f && s.u + s.r <= 1f - LevelManager.SIDE_MARGIN + 1e-5f)
        }
    }

    @Test
    fun `un molinillo cuenta por todo el circulo que barre al buscar elementos encimados`() {
        // Rombo de pie, alto y estrecho (de lado a lado mide 0.6 r a cada lado del centro)
        val rhombus = NShape(ShapeKind.RHOMBUS, 0.50f, 0.50f, 0.10f, 0f)
        val beside = NPeg(0.50f + 0.06f + 0.022f + 0.065f, 0.50f, 0.022f)
        val level = level(pegs = listOf(beside)).copy(shapes = listOf(rhombus))
        assertTrue("quieto no la roza", !LevelManager.hasOverlaps(level))
        assertTrue("girando, sus puntas pasan junto a ella", LevelManager.hasOverlaps(level.copy(shapes = listOf(rhombus.copy(spin = NSpin(300))))))
    }

    // ---- Obstáculos móviles ----

    private fun movers(level: LevelSpec) = level.obstacles.count { it.sway != null } + level.slopes.count { it.sway != null } +
        level.pegs.count { it.sway != null || it.orbit != null } + level.bumpers.count { it.sway != null || it.orbit != null }

    @Test
    fun `los obstaculos moviles se estrenan de uno en uno - primero los tablones y despues los inclinados`() {
        assertEquals(23, LevelManager.FIRST_MOVING_PLANK_STAGE)
        assertEquals(27, LevelManager.FIRST_MOVING_SLOPE_STAGE)
        assertEquals(listOf(23, 24), (1..200).filter { LevelManager.introducesMovingPlank(it) })
        assertEquals(listOf(27, 28), (1..200).filter { LevelManager.introducesMovingSlope(it) })
        assertTrue("no coinciden con el estreno de una figura",
            (1..200).none { LevelManager.introducesShape(it) && (LevelManager.introducesMovingPlank(it) || LevelManager.introducesMovingSlope(it)) })

        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            if (stage < LevelManager.FIRST_MOVING_PLANK_STAGE) assertEquals("stage $stage: aún no se mueve nada", 0, movers(level))
            if (stage < LevelManager.FIRST_MOVING_SLOPE_STAGE) {
                assertTrue("stage $stage: aún sin inclinados móviles", level.slopes.none { it.sway != null })
            }
            if (LevelManager.introducesMovingPlank(stage)) {
                assertTrue("stage $stage: presenta el tablón móvil", level.obstacles.first().sway != null)
                assertEquals("stage $stage: él solo", 1, movers(level))
            }
            if (LevelManager.introducesMovingSlope(stage)) {
                assertTrue("stage $stage: presenta el inclinado móvil", level.slopes.first().sway != null)
                assertEquals("stage $stage: él solo", 1, movers(level))
            }
        }
    }

    @Test
    fun `a la larga salen niveles con tablones moviles, con inclinados moviles, con varios y sin ninguno`() {
        val late = (LevelManager.FIRST_MOVING_SLOPE_STAGE + 2..100).map { LevelManager.levelFor(it) }
        assertTrue(late.any { l -> l.obstacles.any { it.sway != null } })
        assertTrue(late.any { l -> l.slopes.any { it.sway != null } })
        assertTrue("con más de uno", late.any { movers(it) >= 2 })
        assertTrue("sin ninguno", late.any { movers(it) == 0 })
        assertTrue("y también tablones e inclinados quietos",
            late.any { l -> l.obstacles.any { it.sway == null } } && late.any { l -> l.slopes.any { it.sway == null } })
    }

    @Test
    fun `el recorrido entero de cada movil queda en la pared, lejos de los lados`() {
        val side = LevelManager.SIDE_MARGIN
        var seen = 0
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            (level.obstacles.mapNotNull { it.sway } + level.slopes.mapNotNull { it.sway }).forEach {
                assertTrue("stage $stage: periodo ${it.period}", it.period in LevelManager.MIN_SWAY_PERIOD..LevelManager.MAX_SWAY_PERIOD)
                assertTrue("stage $stage: fase ${it.phase}", it.phase in 0f..1f)
                seen++
            }
            level.obstacles.filter { it.sway != null }.forEach { p ->
                // Un tablón muy ancho no tiene sitio para moverse tanto: el recorrido se acorta
                assertTrue("stage $stage: recorrido ${p.sway!!.travel}", p.sway.travel in 0.05f..LevelManager.MAX_PLANK_TRAVEL)
                val swept = p.swept()
                assertTrue("stage $stage: tablón móvil lejos de los lados (${swept.u}..${swept.u + swept.w})",
                    swept.u >= side - 0.0001f && swept.u + swept.w <= 1f - side + 0.0001f)
            }
            level.slopes.filter { it.sway != null }.forEach { s ->
                assertTrue("stage $stage: recorrido ${s.sway!!.travel}",
                    s.sway.travel in LevelManager.MIN_SLOPE_TRAVEL..LevelManager.MAX_SLOPE_TRAVEL)
                val swept = s.swept()
                for ((u, v) in listOf(swept.u1 to swept.v1, swept.u2 to swept.v2)) {
                    assertTrue("stage $stage: inclinado móvil lejos de los lados ($u)", u in side - 0.0001f..1f - side + 0.0001f)
                    assertTrue("stage $stage: por debajo del agujero ($v)", v > level.holeV)
                    assertTrue("stage $stage: por encima del mostrador ($v)", v + s.h / 2 < LevelManager.COUNTER_V)
                }
            }
        }
        assertTrue("hay móviles de sobra para que el test diga algo: $seen", seen > 30)
    }

    @Test
    fun `un movil cuenta por todo su recorrido al buscar elementos encimados`() {
        val plank = NRect(0.30f, 0.50f, 0.20f, 0.022f) // u 0.30..0.50
        val peg = listOf(NPeg(0.62f, 0.511f, 0.022f))
        assertTrue("quieto, la clavija le queda lejos", !LevelManager.hasOverlaps(level(plank, pegs = peg)))
        assertTrue("moviéndose 0.1 a cada lado, la alcanza",
            LevelManager.hasOverlaps(level(plank.copy(sway = NSway(0.10f, 240)), pegs = peg)))
        assertTrue("con un recorrido corto, no",
            !LevelManager.hasOverlaps(level(plank.copy(sway = NSway(0.02f, 240)), pegs = peg)))

        val slope = NSlope(0.30f, 0.50f, 0.50f, 0.56f, 0.022f)
        val low = listOf(NPeg(0.70f, 0.60f, 0.022f))
        assertTrue(!LevelManager.hasOverlaps(level(slopes = listOf(slope), pegs = low)))
        assertTrue("el inclinado baja por su línea hasta la clavija",
            LevelManager.hasOverlaps(level(slopes = listOf(slope.copy(sway = NSway(0.15f, 240))), pegs = low)))

        // Agujero en (0.5, 0.3): un tablón a su altura, a un lado, solo lo pisa si se mueve hacia él
        val beside = NRect(0.70f, 0.29f, 0.10f, 0.022f)
        assertTrue(!LevelManager.hasOverlaps(level(beside)))
        assertTrue(LevelManager.hasOverlaps(level(beside.copy(sway = NSway(0.10f, 240)))))

        // Dos tablones a distinta altura que solo coinciden en horizontal al moverse uno: pegados no valen
        val under = NRect(0.52f, 0.524f, 0.20f, 0.022f)
        assertTrue(!LevelManager.hasOverlaps(level(plank, under)))
        assertTrue(LevelManager.hasOverlaps(level(plank.copy(sway = NSway(0.05f, 240)), under)))
    }

    // ---- Clavijas y rebotadores móviles ----

    @Test
    fun `las clavijas moviles se estrenan en el 33 y los rebotadores moviles en el 37, cada uno solo`() {
        assertEquals(33, LevelManager.FIRST_MOVING_PEG_STAGE)
        assertEquals(37, LevelManager.FIRST_MOVING_BUMPER_STAGE)
        assertEquals(listOf(33, 34), (1..200).filter { LevelManager.introducesMovingPeg(it) })
        assertEquals(listOf(37, 38), (1..200).filter { LevelManager.introducesMovingBumper(it) })
        assertTrue("no coinciden con el estreno de una figura",
            (1..200).none { LevelManager.introducesShape(it) && (LevelManager.introducesMovingPeg(it) || LevelManager.introducesMovingBumper(it)) })

        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            if (stage < LevelManager.FIRST_MOVING_PEG_STAGE) assertTrue("stage $stage: aún sin clavijas móviles", level.pegs.none { it.sway != null })
            if (stage < LevelManager.FIRST_MOVING_BUMPER_STAGE) assertTrue("stage $stage: aún sin rebotadores móviles", level.bumpers.none { it.sway != null })
            assertTrue("stage $stage: la clavija que vigila el agujero se queda quieta", level.pegs.firstOrNull()?.sway == null)
            if (LevelManager.introducesMovingPeg(stage)) {
                assertTrue("stage $stage: presenta la clavija móvil", level.pegs[1].sway != null)
                assertEquals("stage $stage: ella sola", 1, movers(level))
            }
            if (LevelManager.introducesMovingBumper(stage)) {
                assertTrue("stage $stage: presenta el rebotador móvil", level.bumpers.first().sway != null)
                assertEquals("stage $stage: él solo", 1, movers(level))
            }
        }
    }

    @Test
    fun `a la larga salen clavijas y rebotadores moviles, de lado a lado y de arriba abajo`() {
        // Pasadas las presentaciones, cuando ya se mueven a suertes
        val pegs = (LevelManager.FIRST_MOVING_PEG_STAGE + 2..100).flatMap { LevelManager.levelFor(it).pegs.drop(1) }
        val bumpers = (LevelManager.FIRST_MOVING_BUMPER_STAGE + 2..100).flatMap { LevelManager.levelFor(it).bumpers }
        assertTrue("clavijas sueltas móviles", pegs.any { it.sway != null })
        assertTrue("rebotadores móviles y quietos", bumpers.any { it.sway != null } && bumpers.any { it.sway == null })
        assertEquals("en las dos direcciones", setOf(true, false), (pegs.map { it.sway } + bumpers.map { it.sway }).mapNotNull { it?.vertical }.toSet())
    }

    @Test
    fun `el recorrido entero de cada clavija y rebotador movil queda en su zona de la pared`() {
        val side = LevelManager.SIDE_MARGIN
        var seen = 0
        fun check(stage: Int, what: String, u: Float, v: Float, sway: NSway?, top: Float, bottom: Float) {
            if (sway == null) return
            seen++
            assertTrue("stage $stage: recorrido de $what ${sway.travel}", sway.travel in LevelManager.MIN_ROUND_TRAVEL..LevelManager.MAX_ROUND_TRAVEL)
            assertTrue("stage $stage: periodo ${sway.period}", sway.period in LevelManager.MIN_SWAY_PERIOD..LevelManager.MAX_SWAY_PERIOD)
            assertTrue("stage $stage: $what lejos de los lados (${u - sway.du}..${u + sway.du})",
                u - sway.du >= side - 0.0001f && u + sway.du <= 1f - side + 0.0001f)
            assertTrue("stage $stage: $what en la pared (${v - sway.dv}..${v + sway.dv})",
                v - sway.dv >= top - 0.0001f && v + sway.dv <= bottom + 0.0001f)
            assertTrue("se mueve en una sola dirección", (sway.du == 0f) != (sway.dv == 0f))
        }
        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            level.pegs.forEach { check(stage, "clavija", it.u, it.v, it.sway, LevelManager.PEG_TOP_V, LevelManager.PEG_BOTTOM_V) }
            level.bumpers.forEach { check(stage, "rebotador", it.u, it.v, it.sway, LevelManager.BUMPER_TOP_V, LevelManager.BUMPER_BOTTOM_V) }
        }
        assertTrue("hay círculos móviles de sobra para que el test diga algo: $seen", seen >= 12)
    }

    @Test
    fun `una clavija o un rebotador movil cuenta por todo su recorrido al buscar elementos encimados`() {
        val plank = NRect(0.30f, 0.50f, 0.25f, 0.022f) // u 0.30..0.55, v 0.50..0.522
        val under = NPeg(0.40f, 0.60f, 0.022f)
        assertTrue("quieta bajo el tablón, bien separada", !LevelManager.hasOverlaps(level(plank, pegs = listOf(under))))
        assertTrue("subiendo y bajando llega hasta él",
            LevelManager.hasOverlaps(level(plank, pegs = listOf(under.copy(sway = NSway(0.10f, 240, vertical = true))))))
        assertTrue("de lado a lado sigue lejos",
            !LevelManager.hasOverlaps(level(plank, pegs = listOf(under.copy(sway = NSway(0.10f, 240))))))

        val beside = NPeg(0.60f, 0.60f, 0.022f)
        assertTrue(!LevelManager.hasOverlaps(level(pegs = listOf(under, beside))))
        assertTrue("de lado a lado alcanza a la otra clavija",
            LevelManager.hasOverlaps(level(pegs = listOf(under.copy(sway = NSway(0.10f, 240)), beside))))
        assertTrue("de arriba abajo no",
            !LevelManager.hasOverlaps(level(pegs = listOf(under.copy(sway = NSway(0.10f, 240, vertical = true)), beside))))

        // Agujero en (0.5, 0.3) con radio 0.07: un rebotador a su lado solo pisa el aro si va hacia él
        val bumper = NBumper(0.75f, 0.30f, 0.035f)
        assertTrue(!LevelManager.hasOverlaps(level().copy(bumpers = listOf(bumper))))
        assertTrue(LevelManager.hasOverlaps(level().copy(bumpers = listOf(bumper.copy(sway = NSway(0.12f, 240))))))
        // Y lo mismo con un aro del portal
        val portal = NPortal(0.75f, 0.50f, 0.30f, 0.60f, 0.045f)
        assertTrue(!LevelManager.hasOverlaps(level().copy(bumpers = listOf(bumper), portal = portal)))
        assertTrue(LevelManager.hasOverlaps(
            level().copy(bumpers = listOf(bumper.copy(sway = NSway(0.30f, 240, vertical = true))), portal = portal)))
    }

    // ---- Guardianes en órbita ----

    private fun orbiters(level: LevelSpec) = level.pegs.count { it.orbit != null } + level.bumpers.count { it.orbit != null }

    @Test
    fun `la clavija guardiana empieza a orbitar en el 43 y el rebotador guardian en el 47, cada uno solo`() {
        assertEquals(43, LevelManager.FIRST_ORBIT_PEG_STAGE)
        assertEquals(47, LevelManager.FIRST_ORBIT_BUMPER_STAGE)
        assertEquals(listOf(43, 44), (1..200).filter { LevelManager.introducesOrbitingPeg(it) })
        assertEquals(listOf(47, 48), (1..200).filter { LevelManager.introducesOrbitingBumper(it) })
        assertTrue("no coinciden con el estreno de una figura",
            (1..200).none { LevelManager.introducesShape(it) && (LevelManager.introducesOrbitingPeg(it) || LevelManager.introducesOrbitingBumper(it)) })

        for (stage in stages) {
            val level = LevelManager.levelFor(stage)
            if (stage < LevelManager.FIRST_ORBIT_PEG_STAGE) assertEquals("stage $stage: aún sin órbitas", 0, orbiters(level))
            if (stage < LevelManager.FIRST_ORBIT_BUMPER_STAGE) assertTrue("stage $stage: aún sin rebotadores en órbita", level.bumpers.none { it.orbit != null })
            assertTrue("stage $stage: como mucho un guardián en órbita", orbiters(level) <= 1)
            assertTrue("stage $stage: solo orbita la clavija que vigila el agujero", level.pegs.drop(1).none { it.orbit != null })
            if (LevelManager.introducesOrbitingPeg(stage)) {
                assertTrue("stage $stage: presenta la clavija en órbita", level.pegs.first().orbit != null)
                assertEquals("stage $stage: ella sola", 1, movers(level))
            }
            if (LevelManager.introducesOrbitingBumper(stage)) {
                assertTrue("stage $stage: presenta el rebotador en órbita", level.bumpers.first().orbit != null)
                assertEquals("stage $stage: él solo", 1, movers(level))
            }
        }
    }

    @Test
    fun `la orbita rodea el agujero sin pisar su aro y cabe entera en la pared`() {
        val side = LevelManager.SIDE_MARGIN
        var seen = 0
        fun check(level: LevelSpec, what: String, u: Float, v: Float, r: Float, orbit: NOrbit?, sway: NSway?) {
            if (orbit == null) return
            seen++
            val where = "stage ${level.stage}: $what"
            assertEquals("$where gira alrededor del agujero", level.holeU to level.holeV, orbit.u to orbit.v)
            assertTrue("$where o gira o va y viene", sway == null)
            assertTrue("$where periodo ${orbit.period}", orbit.period in LevelManager.MIN_ORBIT_PERIOD..LevelManager.MAX_ORBIT_PERIOD)
            val d = orbit.radius(u, v)
            val clearance = d - r - level.holeR * LevelManager.HOLE_RING
            assertTrue("$where a $clearance del aro",
                clearance in LevelManager.MIN_ORBIT_CLEARANCE - 0.0005f..LevelManager.MAX_ORBIT_CLEARANCE + 0.0005f)
            assertTrue("$where lejos de los lados (${level.holeU - d}..${level.holeU + d})",
                level.holeU - d >= side - 0.0001f && level.holeU + d <= 1f - side + 0.0001f)
            val dv = d * World.FRAME_ASPECT
            assertTrue("$where en la pared (${level.holeV - dv}..${level.holeV + dv})",
                level.holeV - dv >= LevelManager.ORBIT_TOP_V - 0.0001f && level.holeV + dv <= LevelManager.PEG_BOTTOM_V + 0.0001f)
        }
        for (stage in manyStages) {
            val level = LevelManager.levelFor(stage)
            level.pegs.forEach { check(level, "clavija", it.u, it.v, it.r, it.orbit, it.sway) }
            level.bumpers.forEach { check(level, "rebotador", it.u, it.v, it.r, it.orbit, it.sway) }
        }
        assertTrue("hay órbitas de sobra para que el test diga algo: $seen", seen >= 8)
    }

    @Test
    fun `a la larga orbitan clavijas y rebotadores, en los dos sentidos, y hay niveles sin guardian en orbita`() {
        val late = (LevelManager.FIRST_ORBIT_BUMPER_STAGE + 2..100).map { LevelManager.levelFor(it) }
        assertTrue("clavijas", late.any { l -> l.pegs.any { it.orbit != null } })
        assertTrue("sin órbita", late.any { orbiters(it) == 0 })
        val all = stages.map { LevelManager.levelFor(it) }
        assertEquals("en los dos sentidos", setOf(true, false),
            all.flatMap { l -> l.pegs.map { it.orbit } + l.bumpers.map { it.orbit } }.mapNotNull { it?.clockwise }.toSet())
    }

    /**
     * Defecto conocido, sin arreglar: pasado su estreno, el generador casi nunca propone un
     * rebotador en órbita, así que casi no llegan a los niveles: con LAYOUT_VERSION 51 sale alguno
     * entre el 49 y el 100 por suerte, y con la 52 o la 53, ninguno hasta el stage 170. Este test fija lo que pasa hoy:
     * si se arregla, fallará, y entonces debe exigir que sí salgan.
     */
    @Test
    fun `tras su estreno casi nunca se propone un rebotador en orbita`() {
        val proposed = (LevelManager.FIRST_ORBIT_BUMPER_STAGE + 2..100).sumOf { stage ->
            (0 until 20).count { attempt -> LevelManager.candidate(stage, attempt, 0.5f).bumpers.any { it.orbit != null } }
        }
        assertTrue("rebotadores en órbita propuestos en 1040 candidatas: $proposed", proposed <= 5)
        // En su estreno sí: ahí se exigen
        for (stage in LevelManager.FIRST_ORBIT_BUMPER_STAGE..LevelManager.FIRST_ORBIT_BUMPER_STAGE + 1) {
            assertTrue("stage $stage", LevelManager.levelFor(stage).bumpers.first().orbit != null)
        }
    }

    @Test
    fun `un guardian en orbita cuenta por toda la vuelta al buscar elementos encimados`() {
        // Agujero en (0.5, 0.3) con radio 0.07: el aro llega a 0.105 anchos del centro
        val orbit = NOrbit(0.5f, 0.3f, 300)
        val guard = NPeg(0.65f, 0.30f, 0.022f)
        fun both(orbiting: Boolean, vararg planks: NRect, pegs: List<NPeg> = emptyList()) =
            level(*planks, pegs = listOf(if (orbiting) guard.copy(orbit = orbit) else guard) + pegs)

        assertTrue("la órbita sola rodea el aro sin tocarlo", !LevelManager.hasOverlaps(both(true)))
        assertTrue("demasiado pegada al aro", LevelManager.hasOverlaps(level(pegs = listOf(NPeg(0.63f, 0.30f, 0.022f, orbit = orbit)))))

        val across = listOf(NPeg(0.35f, 0.30f, 0.022f)) // al otro lado del agujero, a la misma distancia
        assertTrue("quieta, la otra clavija le queda lejos", !LevelManager.hasOverlaps(both(false, pegs = across)))
        assertTrue("en órbita, pasa por encima de ella", LevelManager.hasOverlaps(both(true, pegs = across)))

        val below = NRect(0.40f, 0.42f, 0.20f, 0.022f)
        assertTrue(!LevelManager.hasOverlaps(both(false, below)))
        assertTrue("la vuelta baja hasta dejar la bola sin sitio sobre el tablón", LevelManager.hasOverlaps(both(true, below)))
        assertTrue("con el tablón más abajo, cabe", !LevelManager.hasOverlaps(both(true, below.copy(v = 0.46f))))

        val bumper = NBumper(0.5f, 0.3f - 0.17f * World.FRAME_ASPECT, 0.035f, orbit = orbit)
        assertTrue(!LevelManager.hasOverlaps(level().copy(bumpers = listOf(bumper))))
        assertTrue("un aro del portal en el camino del rebotador", LevelManager.hasOverlaps(
            level().copy(bumpers = listOf(bumper), portal = NPortal(0.67f, 0.30f, 0.30f, 0.60f, 0.045f))))
    }
}

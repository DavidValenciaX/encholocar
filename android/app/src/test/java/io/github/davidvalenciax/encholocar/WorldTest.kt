package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Colocación del nivel en una pantalla concreta ([World.of]): el marco 9:16 del nivel (y de la
 * imagen de fondo) debe cubrir la pantalla, y la física debe escalar con él.
 */
class WorldTest {
    private val level = LevelSpec(
        stage = 1, holeU = 0.25f, holeV = 0.4f, holeR = 0.08f,
        obstacles = listOf(NRect(u = 0.5f, v = 0.6f, w = 0.2f, h = 0.02f)),
    )

    @Test
    fun `en una pantalla 9 a 16 el marco coincide con la pantalla`() {
        val world = World.of(level, 900f, 1600f)

        assertEquals(0f, world.frame.left, 0.01f)
        assertEquals(0f, world.frame.top, 0.01f)
        assertEquals(900f, world.frame.width, 0.01f)
        assertEquals(1600f, world.frame.height, 0.01f)
    }

    @Test
    fun `en una pantalla mas alta el marco ocupa el alto y recorta los lados`() {
        val world = World.of(level, 1080f, 2400f) // 20:9

        assertEquals(2400f, world.frame.height, 0.01f)
        assertEquals(1350f, world.frame.width, 0.01f) // 2400 * 9/16
        assertEquals(-135f, world.frame.left, 0.01f)  // centrado: sobran 270
        assertEquals(0f, world.frame.top, 0.01f)
    }

    @Test
    fun `en una pantalla mas ancha el marco ocupa el alto y deja franjas a los lados`() {
        val world = World.of(level, 1536f, 2048f) // 4:3

        assertEquals(2048f, world.frame.height, 0.01f)
        assertEquals(2048f * 9 / 16, world.frame.width, 0.01f)
        assertEquals((1536f - 2048f * 9 / 16) / 2, world.frame.left, 0.01f)
        assertEquals(0f, world.frame.top, 0.01f)
        assertTrue(world.frame.left > 0f)
    }

    @Test
    fun `el marco siempre es 9 a 16, ocupa todo el alto y va centrado`() {
        for ((w, h) in listOf(1080f to 2400f, 720f to 1600f, 1440f to 3120f, 1080f to 1920f, 1200f to 1920f, 1536f to 2048f, 2000f to 1000f)) {
            val frame = World.of(level, w, h).frame
            assertEquals("${w}x$h", World.FRAME_ASPECT, frame.width / frame.height, 0.0001f)
            assertEquals("${w}x$h", 0f, frame.top, 0.01f)
            assertEquals("${w}x$h", h, frame.bottom, 0.01f)
            // Centrado: sobra (o falta) lo mismo por cada lado
            assertEquals(-frame.left, frame.right - w, 0.01f)
        }
    }

    @Test
    fun `en horizontal la salida y el agujero se ven y las paredes son los bordes del marco`() {
        // Antes el marco ocupaba el ancho y recortaba arriba y abajo: la bola salía por debajo
        // de la pantalla, no se podía agarrar y caía nada más lanzarla
        for ((w, h) in listOf(1920f to 1080f, 2400f to 1080f, 2048f to 1536f)) {
            val world = World.of(LevelManager.levelFor(1), w, h)
            assertTrue("${w}x$h: salida en ${world.start}", world.start.y + world.ballRadius < h)
            assertTrue("${w}x$h: agujero en ${world.hole}", world.hole.y - world.holeRadius > 0f)
            assertEquals(world.frame.left, world.leftWall, 0.01f)
            assertEquals(world.frame.right, world.rightWall, 0.01f)
            assertTrue("${w}x$h: debe haber franjas", world.leftWall > 0f && world.rightWall < w)
        }
    }

    @Test
    fun `en horizontal el nivel se juega igual que en un movil 9 a 16`() {
        // Con franjas a los lados, el marco y sus paredes son los de una pantalla 9:16: los mismos
        // tiros entran, así que la dificultad medida vale también ahí. Desplazado, el redondeo de
        // los Float cambia un poco y algún tiro que roza puede salir distinto: se admite el 2 %
        val spec = LevelManager.levelFor(4)
        val phone = World.of(spec, 1080f, 1920f)
        val landscape = World.of(spec, 3000f, 1920f)
        assertEquals(phone.frame.width, landscape.frame.width, 0.01f)
        var holed = 0
        var shots = 0
        var different = 0
        for (angle in 20..160 step 2) for (power in 8..20) {
            val rad = angle * PI / 180
            val frac = power / 20f
            val vel = Offset((cos(rad) * phone.maxLaunchSpeed * frac).toFloat(), (-sin(rad) * phone.maxLaunchSpeed * frac).toFloat())
            val a = Physics.simulate(phone, vel)
            if (a != Physics.simulate(landscape, vel)) different++
            if (a == ShotResult.HOLED) holed++
            shots++
        }
        assertTrue("la comparación debe incluir tiros que entran", holed > 0)
        assertTrue("$different de $shots tiros acaban distinto", different <= shots / 50)
    }

    @Test
    fun `agujero, salida y obstaculos se colocan con las coordenadas del marco`() {
        val world = World.of(level, 1080f, 2400f) // marco 1350x2400 desde x = -135

        assertEquals(Offset(-135f + 0.25f * 1350f, 0.4f * 2400f), world.hole)
        assertEquals("radio = fracción del ANCHO del marco", 0.08f * 1350f, world.holeRadius, 0.01f)
        assertEquals(Offset(-135f + LevelManager.START_U * 1350f, LevelManager.START_V * 2400f), world.start)

        val plank = world.obstacles.single()
        assertEquals(-135f + 0.5f * 1350f, plank.left, 0.01f)
        assertEquals(0.6f * 2400f, plank.top, 0.01f)
        assertEquals(0.2f * 1350f, plank.width, 0.01f)
        assertEquals(0.02f * 2400f, plank.height, 0.01f)
    }

    @Test
    fun `la bola sale centrada y por debajo del borde del mostrador`() {
        for ((w, h) in listOf(1080f to 2400f, 1536f to 2048f)) {
            val world = World.of(level, w, h)
            assertEquals(w / 2, world.start.x, 0.01f)
            val counterY = world.frame.top + LevelManager.COUNTER_V * world.frame.height
            assertTrue(world.start.y > counterY)
            assertTrue("la salida debe verse en pantalla", world.start.y + world.ballRadius < h)
        }
    }

    @Test
    fun `las constantes fisicas valen lo previsto en un marco de 2400 de alto`() {
        val world = World.of(level, 1080f, 2400f)

        assertEquals(35f, world.ballRadius, 0.001f)
        assertEquals(0.4f, world.gravity, 0.001f)
        assertEquals(55f, world.maxLaunchSpeed, 0.001f)
        assertEquals(1080f, world.screenW, 0f)
        assertEquals(2400f, world.screenH, 0f)
    }

    @Test
    fun `la fisica escala con el tamano del marco`() {
        val big = World.of(level, 1080f, 2400f)
        val small = World.of(level, 540f, 1200f)

        assertEquals(big.ballRadius / 2, small.ballRadius, 0.001f)
        assertEquals(big.gravity / 2, small.gravity, 0.001f)
        assertEquals(big.maxLaunchSpeed / 2, small.maxLaunchSpeed, 0.001f)
        assertEquals(big.holeRadius / 2, small.holeRadius, 0.001f)
        assertEquals(big.hole.x / 2, small.hole.x, 0.01f)
    }

    @Test
    fun `el mismo tiro da el mismo resultado en dos resoluciones de la misma proporcion`() {
        // Si la física escala bien, la dificultad no depende de la densidad de la pantalla
        var compared = 0
        var holed = 0
        for (stage in listOf(1, 2, 4, 9)) {
            val spec = LevelManager.levelFor(stage)
            val big = World.of(spec, 1440f, 3200f)
            val small = World.of(spec, 720f, 1600f)
            for (angle in 20..160 step 4) for (power in 4..20) {
                val rad = angle * PI / 180
                val frac = power / 20f
                fun shot(w: World) = Offset(
                    (cos(rad) * w.maxLaunchSpeed * frac).toFloat(),
                    (-sin(rad) * w.maxLaunchSpeed * frac).toFloat(),
                )
                val a = Physics.simulate(big, shot(big))
                val b = Physics.simulate(small, shot(small))
                assertEquals("stage $stage, $angle°, fuerza $frac", a, b)
                compared++
                if (a == ShotResult.HOLED) holed++
            }
        }
        assertTrue("la comparación debe incluir tiros que entran ($holed de $compared)", holed > 0)
    }

    private val shaped = level.copy(
        slopes = listOf(NSlope(u1 = 0.3f, v1 = 0.5f, u2 = 0.5f, v2 = 0.55f, h = 0.02f)),
        pegs = listOf(NPeg(u = 0.6f, v = 0.3f, r = 0.02f)),
        wind = 0.1f,
    )

    @Test
    fun `tablones inclinados y clavijas se colocan con las coordenadas del marco`() {
        val world = World.of(shaped, 1080f, 2400f) // marco 1350x2400 desde x = -135

        val slope = world.slopes.single()
        assertEquals(Offset(-135f + 0.3f * 1350f, 0.5f * 2400f), slope.a)
        assertEquals(Offset(-135f + 0.5f * 1350f, 0.55f * 2400f), slope.b)
        assertEquals("medio grosor = fracción del ALTO del marco", 0.02f * 2400f / 2, slope.radius, 0.01f)

        val peg = world.pegs.single()
        assertEquals(Offset(-135f + 0.6f * 1350f, 0.3f * 2400f), peg.center)
        assertEquals("radio = fracción del ANCHO del marco", 0.02f * 1350f, peg.radius, 0.01f)
    }

    @Test
    fun `un nivel sin formas nuevas ni viento da un mundo sin ellas`() {
        val world = World.of(level, 1080f, 2400f)
        assertTrue(world.slopes.isEmpty() && world.pegs.isEmpty())
        assertEquals(0f, world.wind, 0f)
    }

    @Test
    fun `el viento es una fraccion de la gravedad y escala con ella`() {
        val big = World.of(shaped, 1080f, 2400f)
        val small = World.of(shaped, 540f, 1200f)

        assertEquals(0.1f * big.gravity, big.wind, 0.0001f)
        assertEquals(big.wind / 2, small.wind, 0.0001f)
        assertEquals(-big.wind, World.of(shaped.copy(wind = -0.1f), 1080f, 2400f).wind, 0.0001f)
        // Y las formas nuevas también escalan
        assertEquals(big.pegs.single().radius / 2, small.pegs.single().radius, 0.001f)
        assertEquals(big.slopes.single().radius / 2, small.slopes.single().radius, 0.001f)
    }

    @Test
    fun `el radio de la bola es la fraccion del ancho del marco que usa el generador`() {
        for ((w, h) in listOf(1080f to 2400f, 1536f to 2048f, 720f to 1600f)) {
            val world = World.of(level, w, h)
            assertEquals(LevelManager.BALL_R, world.ballRadius / world.frame.width, 0.00001f)
        }
    }

    @Test
    fun `el mismo tiro da el mismo resultado en dos resoluciones tambien con formas nuevas y viento`() {
        var holed = 0
        for (stage in listOf(9, 14, 22)) {
            val spec = LevelManager.levelFor(stage)
            val big = World.of(spec, 1440f, 3200f)
            val small = World.of(spec, 720f, 1600f)
            for (angle in 20..160 step 4) for (power in 10..20) {
                val rad = angle * PI / 180
                fun shot(w: World) = Offset(
                    (cos(rad) * w.maxLaunchSpeed * power / 20f).toFloat(),
                    (-sin(rad) * w.maxLaunchSpeed * power / 20f).toFloat(),
                )
                val a = Physics.simulate(big, shot(big))
                assertEquals("stage $stage, $angle°, fuerza $power/20", a, Physics.simulate(small, shot(small)))
                if (a == ShotResult.HOLED) holed++
            }
        }
        assertTrue("la comparación debe incluir tiros que entran", holed > 0)
    }

    @Test
    fun `rebotadores y portales se colocan con las coordenadas del marco`() {
        val level = LevelSpec(1, 0.5f, 0.35f, 0.08f, emptyList(),
            bumpers = listOf(NBumper(0.4f, 0.5f, 0.035f)),
            portal = NPortal(0.3f, 0.6f, 0.7f, 0.25f, 0.045f))
        val world = World.of(level, 1080f, 2400f) // marco 1350x2400 desde x = -135

        val bumper = world.bumpers.single()
        assertEquals(Offset(-135f + 0.4f * 1350f, 0.5f * 2400f), bumper.center)
        assertEquals("radio = fracción del ANCHO del marco", 0.035f * 1350f, bumper.radius, 0.01f)

        val portal = world.portal!!
        assertEquals(Offset(-135f + 0.3f * 1350f, 0.6f * 2400f), portal.a)
        assertEquals(Offset(-135f + 0.7f * 1350f, 0.25f * 2400f), portal.b)
        assertEquals(0.045f * 1350f, portal.radius, 0.01f)
    }

    @Test
    fun `un nivel sin rebotadores ni portal no los lleva en el mundo`() {
        val world = World.of(LevelSpec(1, 0.5f, 0.35f, 0.08f, emptyList()), 1080f, 2400f)
        assertTrue(world.bumpers.isEmpty())
        assertEquals(null, world.portal)
    }

    @Test
    fun `las figuras se colocan con las coordenadas del marco, vertice a vertice`() {
        val shape = NShape(ShapeKind.TRAPEZOID, 0.4f, 0.5f, 0.06f, 30f)
        val world = World.of(LevelSpec(1, 0.5f, 0.35f, 0.08f, emptyList(), shapes = listOf(shape)), 1080f, 2400f)

        val polygon = world.shapes.single()
        assertEquals(4, polygon.points.size)
        shape.vertices().zip(polygon.points).forEach { (uv, px) ->
            assertEquals(-135f + uv.first * 1350f, px.x, 0.01f) // marco 1350x2400 desde x = -135
            assertEquals(uv.second * 2400f, px.y, 0.01f)
        }
        // En píxeles la figura no se deforma: el vértice más lejano queda a r anchos del centro
        val center = Offset(-135f + 0.4f * 1350f, 0.5f * 2400f)
        assertEquals(0.06f * 1350f, polygon.points.maxOf { (it - center).getDistance() }, 1.5f)
    }

    // ---- Obstáculos móviles ----

    private val moving = LevelSpec(
        stage = 30, holeU = 0.25f, holeV = 0.3f, holeR = 0.08f,
        obstacles = listOf(
            NRect(0.4f, 0.6f, 0.2f, 0.02f, NSway(travel = 0.1f, period = 240, phase = 0.25f)),
            NRect(0.3f, 0.45f, 0.2f, 0.02f),
        ),
        // En un marco de 900x1600 va de (270, 800) a (450, 1040): dirección (3, 4)
        slopes = listOf(NSlope(0.3f, 0.5f, 0.5f, 0.65f, 0.02f, NSway(travel = 0.1f, period = 200))),
    )

    @Test
    fun `el vaiven de un tablon es horizontal y el de un inclinado sigue su inclinacion`() {
        val world = World.of(moving, 900f, 1600f)

        assertEquals(listOf(Sway(Offset(90f, 0f), 240, 0.25f), null), world.plankSways)
        val sway = world.slopeSways.single()!!
        // 0.1 anchos son 90 px a lo largo de (3, 4)
        assertEquals(54f, sway.reach.x, 0.01f)
        assertEquals(72f, sway.reach.y, 0.01f)
        assertEquals(200, sway.period)
        assertTrue(world.moves)
        assertEquals("los obstáculos guardan su sitio de reposo", 360f, world.obstacles[0].left, 0.01f)
    }

    @Test
    fun `el mundo de un frame tiene cada movil en su punto del recorrido y ya quieto`() {
        val world = World.of(moving, 900f, 1600f)

        // Con un cuarto de fase, el tablón empieza en su extremo derecho
        val start = world.at(0)
        assertEquals(450f, start.obstacles[0].left, 0.01f)
        assertEquals(world.obstacles[0].top, start.obstacles[0].top, 0f)
        assertEquals("el tablón quieto no se mueve", world.obstacles[1], start.obstacles[1])
        assertEquals("el inclinado aún no ha salido", world.slopes.single().a, start.slopes.single().a)
        assertTrue("es una foto fija", !start.moves)

        // Medio periodo después está en el izquierdo, y el inclinado (periodo 200) en su extremo de abajo
        assertEquals(270f, world.at(120).obstacles[0].left, 0.01f)
        val low = world.at(50).slopes.single()
        assertEquals(324f, low.a.x, 0.01f)
        assertEquals(872f, low.a.y, 0.01f)
        assertEquals(504f, low.b.x, 0.01f)
        assertEquals(1112f, low.b.y, 0.01f)
    }

    @Test
    fun `un nivel sin moviles es el mismo en cualquier frame`() {
        val world = World.of(level, 900f, 1600f)

        assertTrue(!world.moves)
        assertTrue(world.at(123) === world)
    }

    @Test
    fun `el recorrido de un movil es un obstaculo quieto mas grande`() {
        val plank = moving.obstacles[0]
        assertEquals(NRect(0.3f, 0.6f, 0.4f, 0.02f), plank.swept())
        assertEquals("uno quieto ocupa lo que ocupa", moving.obstacles[1], moving.obstacles[1].swept())

        val slope = moving.slopes.single()
        val swept = slope.swept()
        // 0.1 anchos a lo largo de (3, 4): 0.06 en u, y 0.08 anchos de alto, que son 0.045 en v
        assertEquals(0.24f, swept.u1, 0.0001f)
        assertEquals(0.455f, swept.v1, 0.0001f)
        assertEquals(0.56f, swept.u2, 0.0001f)
        assertEquals(0.695f, swept.v2, 0.0001f)
        assertEquals(slope.copy(sway = null), slope.copy(sway = null).swept())
    }

    @Test
    fun `las clavijas y los rebotadores moviles van de lado a lado o de arriba abajo`() {
        val rounds = LevelSpec(
            stage = 40, holeU = 0.25f, holeV = 0.3f, holeR = 0.08f, obstacles = emptyList(),
            pegs = listOf(NPeg(0.5f, 0.4f, 0.02f, NSway(0.1f, 200)), NPeg(0.3f, 0.5f, 0.02f)),
            bumpers = listOf(NBumper(0.6f, 0.5f, 0.04f, NSway(0.1f, 200, vertical = true))),
        )
        val world = World.of(rounds, 900f, 1600f)

        // 0.1 anchos de marco son 90 px, en horizontal o en vertical
        assertEquals(listOf(Sway(Offset(90f, 0f), 200), null), world.pegMotions)
        assertEquals(listOf(Sway(Offset(0f, 90f), 200)), world.bumperMotions)
        assertTrue(world.moves)

        val moved = world.at(50)
        assertEquals(Offset(540f, 640f), moved.pegs[0].center)
        assertEquals("la clavija quieta no se mueve", world.pegs[1], moved.pegs[1])
        assertEquals(Offset(540f, 890f), moved.bumpers.single().center)
        assertEquals(world.bumpers.single().radius, moved.bumpers.single().radius, 0f)
        assertTrue(!moved.moves)

        // Lo mismo, en coordenadas del marco: 0.1 anchos son 0.05625 de alto
        assertEquals(0.1f, rounds.pegs[0].sway!!.du, 0f)
        assertEquals(0f, rounds.pegs[0].sway!!.dv, 0f)
        assertEquals(0f, rounds.bumpers[0].sway!!.du, 0f)
        assertEquals(0.05625f, rounds.bumpers[0].sway!!.dv, 0.00001f)
    }

    @Test
    fun `un guardian en orbita gira alrededor del agujero desde donde esta colocado`() {
        // En un marco de 900x1600 el agujero queda en (450, 640)
        val orbit = NOrbit(0.5f, 0.4f, period = 200)
        val guarded = LevelSpec(
            stage = 50, holeU = 0.5f, holeV = 0.4f, holeR = 0.06f, obstacles = emptyList(),
            pegs = listOf(NPeg(0.6f, 0.4f, 0.02f, orbit = orbit), NPeg(0.3f, 0.6f, 0.02f)),
            bumpers = listOf(NBumper(0.5f, 0.31f, 0.04f, orbit = orbit.copy(clockwise = false))),
        )
        val world = World.of(guarded, 900f, 1600f)

        assertEquals(listOf(Orbit(Offset(90f, 0f), 200), null), world.pegMotions)
        assertEquals(listOf(Orbit(Offset(0f, -144f), 200, clockwise = false)), world.bumperMotions)
        assertTrue(world.moves)
        // El radio se mide en anchos de marco: 0.09 de alto son 0.16 anchos
        assertEquals(0.1f, orbit.radius(0.6f, 0.4f), 0.0001f)
        assertEquals(0.16f, orbit.radius(0.5f, 0.31f), 0.0001f)

        // Un cuarto de vuelta: la clavija, que estaba a la derecha, queda debajo; el rebotador, que
        // estaba arriba y gira al revés, a la izquierda
        val quarter = world.at(50)
        assertEquals(450f, quarter.pegs[0].center.x, 0.01f)
        assertEquals(730f, quarter.pegs[0].center.y, 0.01f)
        assertEquals(306f, quarter.bumpers[0].center.x, 0.01f)
        assertEquals(640f, quarter.bumpers[0].center.y, 0.01f)
        assertEquals("la clavija suelta no se mueve", world.pegs[1], quarter.pegs[1])
        assertTrue(!quarter.moves)
    }

    @Test
    fun `una figura de goma sigue siendo de goma en el mundo, y una de madera de madera`() {
        val shapes = listOf(NShape(ShapeKind.HEXAGON, 0.4f, 0.5f, 0.06f, 0f, rubber = true), NShape(ShapeKind.TRAPEZOID, 0.6f, 0.3f, 0.06f, 0f))
        val world = World.of(LevelSpec(1, 0.5f, 0.35f, 0.08f, emptyList(), shapes = shapes), 1080f, 2400f)

        assertEquals(listOf(true, false), world.shapes.map { it.rubber })
        assertEquals(listOf(true, false), world.at(500).shapes.map { it.rubber })
    }

    @Test
    fun `una figura movil va de lado a lado o de arriba abajo y el mundo de cada frame la lleva consigo`() {
        val shapes = listOf(
            NShape(ShapeKind.TRIANGLE, 0.5f, 0.4f, 0.08f, 0f, sway = NSway(0.1f, 200)),
            NShape(ShapeKind.HEXAGON, 0.4f, 0.55f, 0.08f, 0f, rubber = true, sway = NSway(0.1f, 200, vertical = true)),
            NShape(ShapeKind.CROSS, 0.6f, 0.3f, 0.08f, 0f),
        )
        val world = World.of(LevelSpec(40, 0.25f, 0.3f, 0.08f, emptyList(), shapes = shapes), 900f, 1600f)

        // 0.1 anchos de marco son 90 px, en horizontal o en vertical
        assertEquals(listOf(Sway(Offset(90f, 0f), 200), Sway(Offset(0f, 90f), 200), null), world.shapeMotions)
        assertTrue(world.moves)

        val moved = world.at(50)
        world.shapes[0].points.zip(moved.shapes[0].points).forEach { (a, b) -> assertEquals(a + Offset(90f, 0f), b) }
        world.shapes[1].points.zip(moved.shapes[1].points).forEach { (a, b) -> assertEquals(a + Offset(0f, 90f), b) }
        assertEquals("la quieta no se mueve", world.shapes[2], moved.shapes[2])
        assertEquals("y la de goma sigue siendo de goma", listOf(false, true, false), moved.shapes.map { it.rubber })
        assertTrue(!moved.moves)
    }

    @Test
    fun `un agujero movil va de lado a lado por su carril y el mundo de cada frame lo lleva consigo`() {
        val level = LevelSpec(150, 0.5f, 0.3f, 0.06f, emptyList(), holeSway = NSway(0.1f, 200))
        val world = World.of(level, 900f, 1600f)

        fun near(want: Offset, got: Offset?) = assertEquals("$got", 0f, (want - got!!).getDistance(), 0.01f)
        near(Offset(450f, 480f), world.hole)
        near(Offset(90f, 0f), world.holeMotion!!.reach) // 0.1 anchos de marco son 90 px
        assertEquals(200, world.holeMotion!!.period)
        near(Offset(360f, 480f), world.holeTrack!!.first)
        near(Offset(540f, 480f), world.holeTrack!!.second)
        assertTrue(world.moves)

        val moved = world.at(50)
        near(Offset(540f, 480f), moved.hole)
        assertEquals("el carril no se mueve", world.holeTrack, moved.holeTrack)
        assertTrue(!moved.moves)

        val still = World.of(level.copy(holeSway = null), 900f, 1600f)
        assertNull(still.holeMotion)
        assertNull(still.holeTrack)
        assertTrue(!still.moves)
    }

    @Test
    fun `un molinillo gira sobre su centro y el mundo de cada frame lo lleva girado`() {
        val shapes = listOf(
            NShape(ShapeKind.RHOMBUS, 0.5f, 0.4f, 0.1f, 0f, spin = NSpin(200)),
            NShape(ShapeKind.TRIANGLE, 0.3f, 0.55f, 0.08f, 0f),
        )
        val world = World.of(LevelSpec(160, 0.25f, 0.3f, 0.08f, emptyList(), shapes = shapes), 900f, 1600f)
        val pivot = Offset(450f, 640f)

        assertEquals(listOf(Spin(pivot, 200, true), null), world.shapeSpins)
        assertEquals(listOf(pivot, null), world.shapes.map { it.pivot })
        assertTrue(world.moves)

        // Un cuarto de vuelta: la punta de arriba del rombo (a 90 px del eje) pasa a la derecha
        val moved = world.at(50)
        val tip = world.shapes[0].points.minBy { it.y }
        assertEquals(0f, (tip - (pivot + Offset(0f, -90f))).getDistance(), 0.01f)
        assertEquals(0f, (moved.shapes[0].points[world.shapes[0].points.indexOf(tip)] - (pivot + Offset(90f, 0f))).getDistance(), 0.01f)
        assertEquals("la otra no gira", world.shapes[1], moved.shapes[1])
        assertTrue(!moved.moves)
    }
}

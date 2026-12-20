package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Física de la bola, paso a paso ([Physics]), en un mundo pequeño hecho a mano. */
class PhysicsTest {
    /** Mundo de 1000x2000 con el agujero arriba, lejos de donde se prueba cada cosa. */
    private fun world(
        hole: Offset = Offset(500f, 300f),
        obstacles: List<Rect> = emptyList(),
        start: Offset = Offset(500f, 1700f),
    ) = World(
        screenW = 1000f, screenH = 2000f,
        frame = Rect(0f, 0f, 1000f, 2000f),
        hole = hole, holeRadius = 60f, ballRadius = 30f,
        start = start, obstacles = obstacles,
        gravity = 0.5f, maxLaunchSpeed = 50f,
    )

    private fun step(world: World, pos: Offset, vel: Offset) = Physics.step(world, Ball(pos, vel))

    @Test
    fun `cada frame la bola avanza su velocidad y la gravedad la acelera hacia abajo`() {
        val (ball, result) = step(world(), Offset(500f, 1000f), Offset(3f, -10f))

        assertEquals(Offset(503f, 990f), ball.pos)
        assertEquals(Offset(3f, -9.5f), ball.vel)
        assertEquals(ShotResult.FLYING, result)
    }

    @Test
    fun `una bola en reposo empieza a caer`() {
        var ball = Ball(Offset(500f, 1000f), Offset.Zero)
        repeat(10) { ball = Physics.step(world(), ball).first }

        assertEquals(500f, ball.pos.x, 0f)
        assertTrue(ball.pos.y > 1000f)
        assertEquals(5f, ball.vel.y, 0.001f) // 10 frames * 0.5
    }

    @Test
    fun `rebota en la pared izquierda perdiendo velocidad`() {
        val (ball, result) = step(world(), Offset(40f, 1000f), Offset(-20f, 0f))

        assertEquals("queda pegada a la pared", 30f, ball.pos.x, 0f)
        assertEquals("invierte y pierde el 30 %", 14f, ball.vel.x, 0.001f)
        assertEquals(ShotResult.FLYING, result)
    }

    @Test
    fun `rebota en la pared derecha perdiendo velocidad`() {
        val (ball, _) = step(world(), Offset(960f, 1000f), Offset(20f, 0f))

        assertEquals(970f, ball.pos.x, 0f)
        assertEquals(-14f, ball.vel.x, 0.001f)
    }

    @Test
    fun `no hay techo - la bola puede salir por arriba y volver`() {
        val (ball, result) = step(world(), Offset(100f, 5f), Offset(0f, -40f))

        assertTrue(ball.pos.y < 0f)
        assertEquals(ShotResult.FLYING, result)
    }

    @Test
    fun `se pierde el intento cuando la bola pasa del borde inferior`() {
        assertEquals(ShotResult.FLYING, step(world(), Offset(500f, 1990f), Offset(0f, 9f)).second) // y = 1999
        assertEquals(ShotResult.FELL, step(world(), Offset(500f, 1990f), Offset(0f, 11f)).second)  // y = 2001
    }

    @Test
    fun `encholoca cuando el centro de la bola entra en el radio del agujero`() {
        val w = world(hole = Offset(500f, 300f)) // radio 60
        assertEquals(ShotResult.HOLED, step(w, Offset(500f, 370f), Offset(0f, -11f)).second)  // a 59 del centro
        assertEquals(ShotResult.FLYING, step(w, Offset(500f, 370f), Offset(0f, -9f)).second)  // a 61 del centro
        assertEquals(ShotResult.HOLED, step(w, Offset(460f, 300f), Offset(0f, 0f)).second)    // de lado, a 40
    }

    @Test
    fun `rozar el agujero con el borde de la bola no cuenta`() {
        // Centro a 80 del agujero: la bola (radio 30) solapa el agujero (radio 60) pero no entra
        val result = step(world(hole = Offset(500f, 300f)), Offset(580f, 300f), Offset.Zero).second
        assertEquals(ShotResult.FLYING, result)
    }

    @Test
    fun `rebota hacia abajo al golpear un tablon desde abajo`() {
        val plank = Rect(400f, 1000f, 600f, 1040f)
        val (ball, result) = step(world(obstacles = listOf(plank)), Offset(500f, 1080f), Offset(0f, -20f))

        assertEquals(ShotResult.FLYING, result)
        assertTrue("sale hacia abajo", ball.vel.y > 0f)
        assertEquals("pierde el 20 %: (-20 + 0.5) * -0.8", 15.6f, ball.vel.y, 0.001f)
        assertEquals("queda justo debajo del tablón", 1040f + 30f, ball.pos.y, 0f)
    }

    @Test
    fun `rebota hacia arriba al caer sobre un tablon`() {
        val plank = Rect(400f, 1000f, 600f, 1040f)
        val (ball, _) = step(world(obstacles = listOf(plank)), Offset(500f, 960f), Offset(0f, 20f))

        assertTrue("sale hacia arriba", ball.vel.y < 0f)
        assertEquals("queda justo encima del tablón", 1000f - 30f, ball.pos.y, 0f)
    }

    @Test
    fun `un tablon no afecta a la bola que pasa por un lado`() {
        val plank = Rect(400f, 1000f, 600f, 1040f)
        val (ball, _) = step(world(obstacles = listOf(plank)), Offset(700f, 1080f), Offset(0f, -20f))

        assertEquals(Offset(700f, 1060f), ball.pos)
        assertEquals(-19.5f, ball.vel.y, 0.001f)
    }

    @Test
    fun `el tirachinas lanza en sentido contrario al arrastre y proporcional a su longitud`() {
        val w = world()
        // Arrastrar 100 px hacia abajo y 40 a la derecha -> sale hacia arriba y a la izquierda
        val v = Physics.launchVelocity(w, w.start, w.start + Offset(40f, 100f))

        assertEquals(-40f * Physics.DRAG_TO_VELOCITY, v.x, 0.001f)
        assertEquals(-100f * Physics.DRAG_TO_VELOCITY, v.y, 0.001f)

        val doble = Physics.launchVelocity(w, w.start, w.start + Offset(80f, 200f))
        assertEquals(v.x * 2, doble.x, 0.001f)
        assertEquals(v.y * 2, doble.y, 0.001f)
    }

    @Test
    fun `la bola se agarra apoyando el dedo cerca de ella, no lejos`() {
        val w = world()
        val reach = w.ballRadius * Physics.GRAB_RADII

        assertTrue("encima de la bola", Physics.grabsBall(w, w.start, w.start))
        assertTrue("justo dentro del alcance", Physics.grabsBall(w, w.start, w.start + Offset(0f, reach - 1f)))
        assertTrue("en diagonal", Physics.grabsBall(w, w.start, w.start + Offset(-reach * 0.7f, reach * 0.7f)))
        assertFalse("justo fuera del alcance", Physics.grabsBall(w, w.start, w.start + Offset(reach + 1f, 0f)))
        assertFalse("en la otra punta", Physics.grabsBall(w, w.start, w.start + Offset(0f, -reach * 5)))
    }

    @Test
    fun `sin arrastre no hay lanzamiento`() {
        val w = world()
        assertEquals(Offset.Zero, Physics.launchVelocity(w, w.start, w.start))
    }

    @Test
    fun `un arrastre excesivo se limita a la fuerza maxima sin cambiar la direccion`() {
        val w = world() // máximo 50
        val v = Physics.launchVelocity(w, w.start, w.start + Offset(3000f, 4000f))

        assertEquals(50f, v.getDistance(), 0.01f)
        assertEquals("dirección 3-4-5 conservada", -30f, v.x, 0.01f)
        assertEquals(-40f, v.y, 0.01f)

        // Justo en el límite no se toca: 50 / 0.15 = 333.3 px de arrastre
        val justo = Physics.launchVelocity(w, w.start, w.start + Offset(0f, 300f))
        assertEquals(-45f, justo.y, 0.001f)
    }

    @Test
    fun `un tiro vertical con fuerza entra en un agujero que esta justo encima`() {
        val w = world(hole = Offset(500f, 300f), start = Offset(500f, 1700f))
        assertEquals(ShotResult.HOLED, Physics.simulate(w, Offset(0f, -45f)))
    }

    @Test
    fun `un tiro vertical demasiado flojo no llega y cae`() {
        val w = world(hole = Offset(500f, 300f), start = Offset(500f, 1700f))
        assertEquals(ShotResult.FELL, Physics.simulate(w, Offset(0f, -10f)))
    }

    @Test
    fun `un tablon entre la bola y el agujero bloquea el tiro vertical`() {
        val plank = Rect(350f, 1000f, 650f, 1040f)
        val w = world(hole = Offset(500f, 300f), obstacles = listOf(plank), start = Offset(500f, 1700f))

        assertEquals(ShotResult.FELL, Physics.simulate(w, Offset(0f, -45f)))
    }

    @Test
    fun `soltar la bola sin fuerza la deja caer`() {
        assertEquals(ShotResult.FELL, Physics.simulate(world(), Offset.Zero))
    }

    @Test
    fun `la simulacion termina aunque la bola no caiga ni entre`() {
        // Sin gravedad y en reposo la bola no se mueve nunca: se corta al agotar los frames
        val w = world().copy(gravity = 0f)
        assertEquals(ShotResult.FELL, Physics.simulate(w, Offset.Zero, maxFrames = 50))
    }

    @Test
    fun `la simulacion es determinista`() {
        val w = World.of(LevelManager.levelFor(7), 1080f, 2400f)
        val shot = Offset(11.3f, -38.2f)
        assertEquals(Physics.simulate(w, shot), Physics.simulate(w, shot))
    }

    @Test
    fun `cada paso cuenta un frame mas de vuelo`() {
        val (first, _) = step(world(), Offset(500f, 1000f), Offset.Zero)
        assertEquals(1, first.frames)
        assertEquals(2, Physics.step(world(), first).first.frames)
    }

    @Test
    fun `un tiro que no termina nunca se da por perdido a los 15 segundos`() {
        // Sin gravedad y en reposo la bola no entra ni cae: sin límite, el juego se quedaría colgado
        val w = world().copy(gravity = 0f)
        val still = Ball(Offset(500f, 1000f), Offset.Zero, frames = Physics.MAX_SHOT_FRAMES - 2)

        val (next, result) = Physics.step(w, still)
        assertEquals("un frame antes del límite sigue en juego", ShotResult.FLYING, result)
        assertEquals(ShotResult.FELL, Physics.step(w, next).second)
        assertEquals(900, Physics.MAX_SHOT_FRAMES)
        assertEquals("la simulación completa usa el mismo límite", ShotResult.FELL, Physics.simulate(w, Offset.Zero))
    }

    @Test
    fun `el limite de tiempo no corta un tiro que entra a tiempo`() {
        val w = world(hole = Offset(500f, 300f)).copy(gravity = 0f)
        val late = Ball(Offset(500f, 370f), Offset(0f, -11f), frames = Physics.MAX_SHOT_FRAMES - 1)
        assertEquals(ShotResult.HOLED, Physics.step(w, late).second)
    }

    @Test
    fun `el viento empuja la bola de lado un poco mas cada frame`() {
        val windy = world().copy(wind = 0.2f)
        val (ball, result) = step(windy, Offset(500f, 1000f), Offset(0f, -10f))

        assertEquals(Offset(0.2f, -9.5f), ball.vel)
        assertEquals("este frame aún avanza con la velocidad anterior", Offset(500f, 990f), ball.pos)
        assertEquals(ShotResult.FLYING, result)

        var b = Ball(Offset(500f, 1000f), Offset.Zero)
        repeat(10) { b = Physics.step(windy, b).first }
        assertEquals(2f, b.vel.x, 0.001f)
        assertTrue(b.pos.x > 500f)
    }

    @Test
    fun `el viento en contra empuja hacia la izquierda`() {
        val (ball, _) = step(world().copy(wind = -0.3f), Offset(500f, 1000f), Offset.Zero)
        assertEquals(-0.3f, ball.vel.x, 0.0001f)
    }

    @Test
    fun `con viento fuerte el tiro vertical que entraba ya no entra, y hay que apuntar contra el viento`() {
        val calm = world(hole = Offset(500f, 300f), start = Offset(500f, 1700f))
        assertEquals(ShotResult.HOLED, Physics.simulate(calm, Offset(0f, -45f)))

        val windy = calm.copy(wind = 0.1f)
        assertEquals(ShotResult.FELL, Physics.simulate(windy, Offset(0f, -45f)))
        val against = (-12..-1).map { Offset(it.toFloat(), -45f) }
        assertTrue("algún tiro inclinado contra el viento entra",
            against.any { Physics.simulate(windy, it) == ShotResult.HOLED })
    }

    private val peg = Peg(Offset(500f, 1000f), 20f) // la bola (radio 30) la toca a 50 px del centro

    @Test
    fun `rebota hacia arriba al caer sobre una clavija`() {
        val (ball, result) = step(world().copy(pegs = listOf(peg)), Offset(500f, 940f), Offset(0f, 20f))

        assertEquals(ShotResult.FLYING, result)
        assertEquals("conserva el 80 % de la velocidad con la que tocó (ver el test de abajo)", -15.75f, ball.vel.y, 0.01f)
        assertEquals(0.8f, Physics.BOUNCE, 0f)
        assertEquals(0f, ball.vel.x, 0.001f)
        assertEquals("queda justo encima, tocándola", 1000f - 50f, ball.pos.y, 0.001f)
    }

    @Test
    fun `una clavija golpeada de refilon desvia la bola hacia ese lado`() {
        val pegs = world().copy(pegs = listOf(peg))
        val right = step(pegs, Offset(530f, 945f), Offset(0f, 20f)).first
        val left = step(pegs, Offset(470f, 945f), Offset(0f, 20f)).first

        assertTrue("sale hacia la derecha", right.vel.x > 1f)
        assertTrue("sale hacia la izquierda", left.vel.x < -1f)
        assertEquals("simétrico", right.vel.x, -left.vel.x, 0.001f)
        // Sale tocando la clavija, no dentro de ella
        assertEquals(50f, (right.pos - peg.center).getDistance(), 0.01f)
    }

    @Test
    fun `una clavija no afecta a la bola que pasa a mas de un radio de distancia`() {
        val (ball, _) = step(world().copy(pegs = listOf(peg)), Offset(560f, 990f), Offset(0f, 20f))

        assertEquals(Offset(560f, 1010f), ball.pos) // a 60.8 px del centro: no la toca
        assertEquals(Offset(0f, 20.5f), ball.vel)
    }

    @Test
    fun `una bola que ya se aleja de la clavija no vuelve a rebotar`() {
        // Solapada con la clavija pero subiendo: se la saca fuera sin tocarle la velocidad
        val (ball, _) = step(world().copy(pegs = listOf(peg)), Offset(500f, 980f), Offset(0f, -20f))

        assertEquals(Offset(0f, -19.5f), ball.vel)
        assertEquals(950f, ball.pos.y, 0.001f)
    }

    /** Baja de izquierda a derecha: de (400, 1000) a (600, 1100), con 20 px de medio grosor. */
    private val slope = Slope(Offset(400f, 1000f), Offset(600f, 1100f), 20f)

    @Test
    fun `un tablon inclinado desvia hacia su lado bajo a la bola que le cae encima`() {
        val (ball, result) = step(world().copy(slopes = listOf(slope)), Offset(500f, 990f), Offset(0f, 20f))

        assertEquals(ShotResult.FLYING, result)
        assertTrue("sale hacia la derecha, que es hacia donde baja: ${ball.vel}", ball.vel.x > 5f)
        assertTrue("pierde casi toda la caída: ${ball.vel}", ball.vel.y < 0f)
        assertTrue("queda por encima del tablón", ball.pos.y < 1050f)
        // A un radio de bola más medio grosor del eje del tablón
        val along = Offset(200f, 100f) / Offset(200f, 100f).getDistance()
        val rel = ball.pos - slope.a
        assertEquals(50f, kotlin.math.abs(rel.x * along.y - rel.y * along.x), 0.01f)
    }

    @Test
    fun `el mismo tablon inclinado al reves desvia hacia el otro lado`() {
        val mirrored = Slope(Offset(400f, 1100f), Offset(600f, 1000f), 20f)
        val (ball, _) = step(world().copy(slopes = listOf(mirrored)), Offset(500f, 990f), Offset(0f, 20f))
        assertTrue(ball.vel.x < -5f)
    }

    @Test
    fun `la bola rebota hacia abajo al golpear un tablon inclinado desde abajo`() {
        val (ball, _) = step(world().copy(slopes = listOf(slope)), Offset(500f, 1120f), Offset(0f, -20f))

        assertTrue("sale hacia abajo: ${ball.vel}", ball.vel.y > 0f)
        assertTrue("y hacia el lado alto del tablón, que es hacia donde mira su cara de abajo", ball.vel.x < -5f)
    }

    @Test
    fun `la punta de un tablon inclinado es redonda`() {
        val w = world().copy(slopes = listOf(slope))
        // 40 px más allá de la punta derecha, a su altura: dentro de los 50 px de contacto
        val (touching, _) = step(w, Offset(640f, 1100f), Offset.Zero)
        assertEquals("la saca hasta tocar la punta", 50f, (touching.pos - slope.b).getDistance(), 0.01f)
        assertTrue(touching.pos.x > 640f)

        // 60 px más allá: ya no la toca
        val (free, _) = step(w, Offset(660f, 1100f), Offset.Zero)
        assertEquals(Offset(660f, 1100f), free.pos)
        assertEquals(Offset(0f, 0.5f), free.vel)
    }

    @Test
    fun `una bola soltada sobre un tablon inclinado rueda hacia abajo y acaba cayendo`() {
        val w = world(hole = Offset(100f, 100f)).copy(slopes = listOf(slope))
        var ball = Ball(Offset(450f, 900f), Offset.Zero)
        var result = ShotResult.FLYING
        var maxX = ball.pos.x
        while (result == ShotResult.FLYING) {
            val (next, r) = Physics.step(w, ball)
            ball = next; result = r
            maxX = maxOf(maxX, ball.pos.x)
        }
        assertEquals(ShotResult.FELL, result)
        assertTrue("sale por la punta baja, a la derecha: $maxX", maxX > 600f)
        assertTrue("sin quedarse atascada: ${ball.frames} frames", ball.frames < 400)
    }

    @Test
    fun `una clavija en el camino bloquea el tiro vertical`() {
        val w = world(hole = Offset(500f, 300f), start = Offset(500f, 1700f))
        assertEquals(ShotResult.HOLED, Physics.simulate(w, Offset(0f, -45f)))
        assertEquals(ShotResult.FELL, Physics.simulate(w.copy(pegs = listOf(peg)), Offset(0f, -45f)))
    }

    @Test
    fun `la punta de un tablon horizontal es redonda y desvia a la bola que le cae en el borde`() {
        val plank = Rect(400f, 1000f, 600f, 1040f) // eje en y = 1020, de x = 420 a x = 580
        val w = world(obstacles = listOf(plank))
        // Cae sobre la punta derecha, 25 px más allá del final del eje
        val (ball, _) = step(w, Offset(605f, 960f), Offset(0f, 20f))

        assertTrue("sale hacia fuera del tablón: ${ball.vel}", ball.vel.x > 2f)
        assertEquals("queda tocando la punta", 50f, (ball.pos - Offset(580f, 1020f)).getDistance(), 0.01f)
    }

    @Test
    fun `una bola que cae junto a la punta de un tablon no es recogida de vuelta encima de el`() {
        // Regresión: la bola, ya por debajo del borde de arriba, entra de lado bajo la punta del
        // tablón. Antes el tablón la subía de golpe encima; ahora la empuja hacia fuera
        val plank = Rect(400f, 1000f, 600f, 1040f)
        val (ball, _) = step(world(obstacles = listOf(plank)), Offset(625f, 1030f), Offset(-10f, 5f))

        assertTrue("no puede acabar encima del tablón: ${ball.pos}", ball.pos.y > 1000f)
        assertTrue("sigue fuera, a la derecha de la punta", ball.pos.x > 600f)
        assertTrue("rebota hacia fuera", ball.vel.x > 0f)
    }

    @Test
    fun `con viento contra la pared la bola acaba cayendo por el hueco entre el tablon y la pared`() {
        // Regresión: la bola, empujada por el viento, se salía por la punta, rebotaba en la pared
        // y el tablón la volvía a recoger, sin fin. El hueco (160 px) deja pasar la bola (60 px)
        val plank = Rect(160f, 1000f, 700f, 1040f)
        val w = world(hole = Offset(900f, 100f), obstacles = listOf(plank)).copy(wind = -0.07f)
        var ball = Ball(Offset(500f, 900f), Offset.Zero)
        var result = ShotResult.FLYING
        while (result == ShotResult.FLYING) {
            val (next, r) = Physics.step(w, ball)
            ball = next; result = r
        }
        assertEquals(ShotResult.FELL, result)
        assertTrue("sale por abajo de la pantalla, no se queda posada: ${ball.pos}", ball.pos.y > 2000f)
        assertTrue("en pocos segundos, no por el límite de tiempo: ${ball.frames} frames", ball.frames < 500)
    }

    @Test
    fun `una bola que se queda posada en un tablon pierde el intento enseguida`() {
        val plank = Rect(300f, 1000f, 700f, 1040f)
        val w = world(obstacles = listOf(plank))
        var ball = Ball(Offset(500f, 900f), Offset.Zero) // cae a plomo en mitad del tablón
        var result = ShotResult.FLYING
        while (result == ShotResult.FLYING) {
            val (next, r) = Physics.step(w, ball)
            ball = next; result = r
        }
        assertEquals(ShotResult.FELL, result)
        assertEquals("posada encima del tablón", 1000f - 30f, ball.pos.y, 3f)
        assertEquals(Physics.REST_FRAMES, ball.stillFrames)
        assertTrue("sin esperar a los 15 segundos: ${ball.frames} frames", ball.frames < 400)
    }

    @Test
    fun `los botes sobre un tablon se van apagando`() {
        val plank = Rect(300f, 1000f, 700f, 1040f)
        val w = world(obstacles = listOf(plank))
        var ball = Ball(Offset(500f, 800f), Offset.Zero)
        // Altura máxima alcanzada después de cada bote
        val peaks = mutableListOf<Float>()
        var rising = false
        repeat(250) {
            val next = Physics.step(w, ball).first
            if (rising && next.vel.y >= 0f) peaks += 970f - next.pos.y
            rising = next.vel.y < 0f
            ball = next
        }
        assertTrue("debe botar varias veces: $peaks", peaks.size >= 4)
        peaks.take(4).zipWithNext { higher, lower ->
            assertTrue("cada bote sube menos que el anterior: $peaks", lower < higher * 0.75f)
        }
        assertTrue("el primer bote es alto: $peaks", peaks.first() > 60f)
    }

    @Test
    fun `al caer sobre un obstaculo no cuenta la velocidad ganada despues de tocarlo`() {
        // La bola llega a 20.5 px/frame y ya hundida 10 px en la clavija. Lo que cuenta es la
        // velocidad a la que la tocó: con v centrada = 20.5 - g/2, sqrt(v² - 2·g·10) = 20.0016
        val (ball, _) = step(world().copy(pegs = listOf(peg)), Offset(500f, 940f), Offset(0f, 20f))
        val touching = kotlin.math.sqrt(20.25f * 20.25f - 2 * 0.5f * 10f)
        assertEquals(0.25f - Physics.BOUNCE * touching, ball.vel.y, 0.001f)
        assertTrue("algo menos que rebotar los 20.5 enteros", ball.vel.y > -20.5f * Physics.BOUNCE)
    }

    @Test
    fun `la bola no se da por parada en lo mas alto de un tiro ni al soltarla`() {
        // En el punto más alto de un tiro vertical la velocidad pasa por cero, pero solo un momento
        var ball = Ball(Offset(500f, 1500f), Offset(0f, -20f))
        var maxStill = 0
        repeat(80) {
            val (next, result) = Physics.step(world(), ball)
            assertEquals(ShotResult.FLYING, result)
            ball = next
            maxStill = maxOf(maxStill, ball.stillFrames)
        }
        assertTrue("pasa por la zona lenta: $maxStill frames", maxStill in 1 until Physics.REST_FRAMES)
        assertEquals("y al acelerar el contador vuelve a cero", 0, ball.stillFrames)
    }

    @Test
    fun `parada significa mas lenta que 4 veces la gravedad`() {
        val w = world() // gravedad 0.5 -> umbral 2 px/frame
        // Tras el paso la velocidad es (1.5, 0.5): 1.58 px/frame
        assertEquals(1, step(w, Offset(500f, 500f), Offset(1.5f, 0f)).first.stillFrames)
        // (2.5, 0.5): 2.55 px/frame
        assertEquals(0, step(w, Offset(500f, 500f), Offset(2.5f, 0f)).first.stillFrames)
        // Sin gravedad (mundo de prueba) nada cuenta como parada
        assertEquals(0, step(w.copy(gravity = 0f), Offset(500f, 500f), Offset.Zero).first.stillFrames)
    }

    // ---- Rebotes contados ----

    /** Deja volar la bola hasta que el tiro termina. */
    private fun fly(world: World, pos: Offset, vel: Offset): Ball {
        var ball = Ball(pos, vel)
        repeat(Physics.MAX_SHOT_FRAMES) {
            val (next, result) = Physics.step(world, ball)
            ball = next
            if (result != ShotResult.FLYING) return ball
        }
        return ball
    }

    @Test
    fun `un tiro que no toca nada no cuenta rebotes`() {
        assertEquals(0, fly(world(), Offset(500f, 1700f), Offset(0f, -20f)).bounces)
        assertEquals("entrar en el agujero no es un rebote", 0, fly(world(), Offset(500f, 1700f), Offset(0f, -45f)).bounces)
    }

    @Test
    fun `cada choque con una pared cuenta un rebote`() {
        val (ball, _) = step(world(), Offset(40f, 1000f), Offset(-20f, 0f))
        assertEquals(1, ball.bounces)
        assertTrue(ball.onWall)
        assertFalse("la pared no es un obstáculo", ball.touching)

        // De pared a pared antes de caer
        val crossed = fly(world(), Offset(500f, 1000f), Offset(45f, -10f))
        assertTrue("rebotes: ${crossed.bounces}", crossed.bounces >= 2)
    }

    @Test
    fun `cada choque con un tablon, una clavija o un inclinado cuenta un rebote`() {
        val plank = world(obstacles = listOf(Rect(400f, 1000f, 600f, 1040f)))
        assertEquals(1, step(plank, Offset(500f, 960f), Offset(0f, 20f)).first.bounces)

        assertEquals(1, step(world().copy(pegs = listOf(peg)), Offset(500f, 940f), Offset(0f, 20f)).first.bounces)

        val slope = world().copy(slopes = listOf(Slope(Offset(400f, 1000f), Offset(600f, 1100f), 20f)))
        assertEquals(1, step(slope, Offset(500f, 990f), Offset(0f, 20f)).first.bounces)
    }

    @Test
    fun `una bola que se queda botando o posada sobre un tablon no suma un rebote por frame`() {
        val plank = world(obstacles = listOf(Rect(300f, 1000f, 700f, 1040f)))

        val rested = fly(plank, Offset(500f, 900f), Offset.Zero)

        assertTrue("acabó tras ${rested.frames} frames", rested.frames > Physics.REST_FRAMES)
        // Los botes de verdad se cuentan; el rato que pasa posada, no
        assertTrue("rebotes: ${rested.bounces} en ${rested.frames} frames", rested.bounces in 1..rested.frames / 3)
    }

    @Test
    fun `tocar un tablon justo despues de rebotar en la pared cuenta como otro rebote`() {
        // Tablón pegado a la pared izquierda: la bola rebota en la pared y en el frame siguiente cae
        // sobre el tablón. Antes el contacto con la pared tapaba el del tablón
        val w = world(obstacles = listOf(Rect(0f, 1000f, 200f, 1040f)))

        val (first, _) = step(w, Offset(40f, 950f), Offset(-20f, 20f))
        assertEquals("rebota en la pared", 1, first.bounces)
        val (second, _) = Physics.step(w, first)

        assertTrue("ya toca el tablón", second.touching)
        assertEquals("y es otro rebote", 2, second.bounces)
    }

    @Test
    fun `tocar la pared justo despues de rebotar en un tablon cuenta como otro rebote`() {
        val plank = world(obstacles = listOf(Rect(400f, 1000f, 600f, 1040f)))
        val (onPlank, _) = step(plank, Offset(500f, 960f), Offset(0f, 20f))
        assertEquals(1, onPlank.bounces)

        // Sigue en contacto con el tablón (touching) y llega a la pared
        val (wall, _) = Physics.step(plank, onPlank.copy(pos = Offset(40f, 960f), vel = Offset(-20f, 0f)))

        assertEquals(2, wall.bounces)
    }

    // ---- Paredes ----

    @Test
    fun `una bola que un obstaculo deja fuera de la pared y ya vuelve no se manda otra vez contra ella`() {
        // Fuera por la izquierda (x - r < 0) pero yendo ya hacia dentro
        val (left, _) = step(world(), Offset(10f, 1000f), Offset(5f, 0f))
        assertEquals(30f, left.pos.x, 0f)
        assertTrue("debe seguir hacia la derecha: ${left.vel.x}", left.vel.x > 0f)

        val (right, _) = step(world(), Offset(990f, 1000f), Offset(-5f, 0f))
        assertEquals(970f, right.pos.x, 0f)
        assertTrue("debe seguir hacia la izquierda: ${right.vel.x}", right.vel.x < 0f)
    }

    @Test
    fun `con franjas a los lados las paredes son los bordes del marco`() {
        // Pantalla horizontal: el marco 9:16 en el centro y franjas a los lados
        val letterboxed = world().copy(screenW = 3000f, frame = Rect(1000f, 0f, 2000f, 2000f))

        val (left, _) = step(letterboxed, Offset(1040f, 1000f), Offset(-20f, 0f))
        assertEquals(1030f, left.pos.x, 0f)
        assertEquals(14f, left.vel.x, 0.001f)
        assertEquals(1, left.bounces)

        val (right, _) = step(letterboxed, Offset(1960f, 1000f), Offset(20f, 0f))
        assertEquals(1970f, right.pos.x, 0f)
        assertEquals(-14f, right.vel.x, 0.001f)
    }

    @Test
    fun `si el marco se sale de la pantalla las paredes son los bordes de la pantalla`() {
        val cropped = world().copy(frame = Rect(-200f, 0f, 1200f, 2000f))

        assertEquals(0f, cropped.leftWall, 0f)
        assertEquals(1000f, cropped.rightWall, 0f)
        assertEquals(30f, step(cropped, Offset(40f, 1000f), Offset(-20f, 0f)).first.pos.x, 0f)
    }

    @Test
    fun `fly dice como acabo el tiro, cuantos rebotes dio y cuanto duro`() {
        val w = world(start = Offset(500f, 1700f))
        val direct = Physics.fly(w, Offset(0f, -45f))
        assertEquals(ShotResult.HOLED, direct.result)
        assertEquals(0, direct.bounces)
        assertTrue(direct.frames in 1 until Physics.MAX_SHOT_FRAMES)

        val banked = Physics.fly(w, Offset(45f, -10f))
        assertEquals(ShotResult.FELL, banked.result)
        assertTrue(banked.bounces >= 2)

        assertEquals(direct.result, Physics.simulate(w, Offset(0f, -45f)))
        assertEquals(banked.result, Physics.simulate(w, Offset(45f, -10f)))
    }

    // ---- Rebotadores ----

    private val bumper = Peg(Offset(500f, 1000f), 40f) // la bola (radio 30) lo toca a 70 px del centro
    private fun bumperWorld() = world().copy(bumpers = listOf(bumper))

    @Test
    fun `un rebotador devuelve la bola mas rapida de lo que llego`() {
        val (ball, result) = step(bumperWorld(), Offset(500f, 915f), Offset(0f, 20f))

        assertEquals(ShotResult.FLYING, result)
        assertEquals("queda tocándolo por fuera", 70f, (ball.pos - bumper.center).getDistance(), 0.01f)
        assertTrue("sale hacia arriba", ball.vel.y < 0)
        // Llegó a 20.5 (20 más la gravedad del frame) y sale a 1.3 veces eso
        assertEquals(-20.5f * Physics.BUMPER_BOUNCE, ball.vel.y, 0.01f)
        assertTrue("más rápida que al llegar: ${ball.vel.y}", -ball.vel.y > 20.5f * 1.2f)
        assertTrue("al contrario que un obstáculo normal", Physics.BUMPER_BOUNCE > 1f && Physics.BOUNCE < 1f)
        assertEquals(1, ball.bounces)
    }

    @Test
    fun `un rebotador da una patada minima a la bola que llega despacio`() {
        val (ball, _) = step(bumperWorld(), Offset(500f, 929f), Offset(0f, 2f))

        assertEquals(-50f * Physics.BUMPER_KICK, ball.vel.y, 0.01f)
    }

    @Test
    fun `la bola nunca sale de un rebotador mas rapida que el tope`() {
        val (ball, _) = step(bumperWorld(), Offset(500f, 890f), Offset(0f, 48f))

        assertEquals(50f * Physics.BUMPER_MAX_SPEED, ball.vel.getDistance(), 0.01f)
        assertTrue(ball.vel.y < 0)
    }

    @Test
    fun `un rebotador despide la bola hacia el lado por el que le da`() {
        val right = step(bumperWorld(), Offset(540f, 925f), Offset(0f, 20f)).first
        val left = step(bumperWorld(), Offset(460f, 925f), Offset(0f, 20f)).first

        assertTrue(right.vel.x > 0 && left.vel.x < 0)
        assertEquals(right.vel.x, -left.vel.x, 0.01f)
    }

    @Test
    fun `la bola no se queda posada encima de un rebotador`() {
        // Un pelo descentrada, como cualquier tiro real
        val ended = fly(bumperWorld(), Offset(503f, 900f), Offset.Zero)

        assertTrue("se quedó ${ended.frames} frames", ended.frames < Physics.MAX_SHOT_FRAMES)
        assertTrue("acabó cayendo por abajo", ended.pos.y > 2000f)
        assertTrue("y cada bote contó", ended.bounces >= 2)
    }

    @Test
    fun `un rebotador que la bola no toca no cambia nada`() {
        val free = step(world(), Offset(200f, 1000f), Offset(5f, 20f)).first
        val near = step(bumperWorld(), Offset(200f, 1000f), Offset(5f, 20f)).first
        assertEquals(free, near)
    }

    // ---- Portales ----

    private val portal = Portal(Offset(300f, 1200f), Offset(700f, 600f), 50f)
    private fun portalWorld() = world().copy(portal = portal)

    @Test
    fun `la bola que entra por un aro sale por el otro con la misma velocidad`() {
        // Tras el paso queda 10 px por encima y 5 a la derecha del centro del aro de abajo
        val (ball, result) = step(portalWorld(), Offset(300f, 1210f), Offset(5f, -20f))

        assertEquals(ShotResult.FLYING, result)
        assertEquals("en el mismo punto del otro aro", Offset(705f, 590f), ball.pos)
        assertEquals("con la misma velocidad (más la gravedad del frame)", Offset(5f, -19.5f), ball.vel)
        assertEquals(1, ball.portalTrips)
        assertTrue(ball.inPortal)
        assertEquals("cruzar un portal no es un rebote", 0, ball.bounces)
    }

    @Test
    fun `el portal funciona en los dos sentidos`() {
        val (ball, _) = step(portalWorld(), Offset(700f, 570f), Offset(0f, 20f))

        assertEquals(Offset(300f, 1190f), ball.pos)
        assertEquals(1, ball.portalTrips)
    }

    @Test
    fun `la bola recien salida de un aro no vuelve a cruzar hasta haber salido de el`() {
        var ball = step(portalWorld(), Offset(300f, 1210f), Offset(0f, -20f)).first
        assertEquals(1, ball.portalTrips)

        // Sigue subiendo dentro del aro de arriba: no rebota de vuelta
        ball = Physics.step(portalWorld(), ball).first
        assertTrue("sigue junto al aro de arriba", ball.pos.y < 700f)
        assertEquals(1, ball.portalTrips)

        // Sale, y al volver a caer dentro cruza otra vez
        repeat(200) { if (ball.portalTrips == 1) ball = Physics.step(portalWorld(), ball).first }
        assertEquals("al caer de nuevo en el aro de arriba vuelve abajo", 2, ball.portalTrips)
        assertTrue(ball.pos.y > 1100f)
    }

    @Test
    fun `una bola que pasa al lado de un aro no cruza`() {
        val (ball, _) = step(portalWorld(), Offset(360f, 1210f), Offset(0f, -10f))

        assertEquals(Offset(360f, 1200f), ball.pos)
        assertEquals(0, ball.portalTrips)
    }

    @Test
    fun `un portal con un aro encima del otro no atrapa la bola para siempre`() {
        // La bola cae del aro de abajo al de arriba una y otra vez
        val loop = world().copy(portal = Portal(Offset(500f, 1400f), Offset(500f, 800f), 50f))

        val ended = fly(loop, Offset(500f, 1000f), Offset.Zero)

        assertEquals(Physics.MAX_PORTAL_TRIPS, ended.portalTrips)
        assertTrue("el tiro acaba pronto: ${ended.frames} frames", ended.frames < 300)
        assertTrue(ended.pos.y > 2000f)
    }

    // ---- Figuras geométricas ----

    /** Cuadrado de 200 px con la cara de arriba en y = 1000. */
    private val square = Polygon(listOf(Offset(400f, 1000f), Offset(600f, 1000f), Offset(600f, 1200f), Offset(400f, 1200f)))

    /** Triángulo con la punta hacia arriba: sus caras laterales miran en diagonal. */
    private val triangle = Polygon(listOf(Offset(500f, 1000f), Offset(600f, 1200f), Offset(400f, 1200f)))
    private fun shapeWorld(shape: Polygon) = world().copy(shapes = listOf(shape))

    @Test
    fun `la bola rebota en la cara de una figura`() {
        val (ball, result) = step(shapeWorld(square), Offset(500f, 960f), Offset(0f, 20f))

        assertEquals(ShotResult.FLYING, result)
        assertEquals("queda apoyada en la cara de arriba", 970f, ball.pos.y, 0.01f)
        assertTrue("sale hacia arriba, perdiendo velocidad: ${ball.vel.y}", ball.vel.y < 0 && ball.vel.y > -20.5f)
        assertEquals("sin desviarse de lado", 0f, ball.vel.x, 0.001f)
        assertEquals(1, ball.bounces)
    }

    @Test
    fun `una cara inclinada desvia la bola hacia su lado`() {
        // Caen en vertical sobre las dos caras laterales del triángulo
        val right = step(shapeWorld(triangle), Offset(560f, 1040f), Offset(0f, 20f)).first
        val left = step(shapeWorld(triangle), Offset(440f, 1040f), Offset(0f, 20f)).first

        assertTrue("la cara derecha la manda a la derecha", right.vel.x > 3f)
        assertTrue("y la izquierda a la izquierda", left.vel.x < -3f)
        assertEquals(right.vel.x, -left.vel.x, 0.01f)
        assertEquals(right.vel.y, left.vel.y, 0.01f)
    }

    @Test
    fun `en una esquina la bola rebota en la direccion de la esquina`() {
        // Llega en diagonal a la esquina superior izquierda del cuadrado
        val (ball, _) = step(shapeWorld(square), Offset(370f, 970f), Offset(10f, 10f))

        assertEquals("queda tocando la esquina", 30f, (ball.pos - Offset(400f, 1000f)).getDistance(), 0.01f)
        assertTrue("sale hacia arriba y a la izquierda", ball.vel.x < 0 && ball.vel.y < 0)
    }

    @Test
    fun `una bola muy rapida no atraviesa la figura ni se queda dentro`() {
        // En un frame el centro acabaría 15 px dentro del cuadrado
        val (ball, _) = step(shapeWorld(square), Offset(500f, 965f), Offset(0f, 50f))

        assertEquals("sale por la cara por la que entró", 970f, ball.pos.y, 0.5f)
        assertTrue(ball.vel.y < 0)

        // Y en un tiro entero contra una figura fina nunca aparece al otro lado sin rodearla
        val thin = Polygon(listOf(Offset(300f, 1000f), Offset(700f, 1000f), Offset(700f, 1040f), Offset(300f, 1040f)))
        var flying = Ball(Offset(500f, 700f), Offset(0f, 50f))
        repeat(40) {
            flying = Physics.step(shapeWorld(thin), flying).first
            assertTrue("frame $it: la bola está en y=${flying.pos.y}", flying.pos.y < 1000f)
        }
    }

    @Test
    fun `una figura que la bola no toca no cambia nada`() {
        val free = step(world(), Offset(200f, 1000f), Offset(5f, 20f)).first
        val near = step(shapeWorld(square), Offset(200f, 1000f), Offset(5f, 20f)).first
        assertEquals(free, near)
    }

    @Test
    fun `la bola resbala por un triangulo y cae, pero posada en una cara plana pierde el intento`() {
        var sliding = Ball(Offset(530f, 900f), Offset.Zero)
        var result = ShotResult.FLYING
        while (result == ShotResult.FLYING) {
            val (next, r) = Physics.step(shapeWorld(triangle), sliding)
            sliding = next; result = r
        }
        assertTrue("acabó cayendo por abajo, a la derecha", sliding.pos.y > 2000f && sliding.pos.x > 530f)

        var resting = Ball(Offset(500f, 900f), Offset.Zero)
        result = ShotResult.FLYING
        while (result == ShotResult.FLYING) {
            val (next, r) = Physics.step(shapeWorld(square), resting)
            resting = next; result = r
        }
        assertEquals(ShotResult.FELL, result)
        assertTrue("se paró encima: y=${resting.pos.y}", resting.pos.y < 1000f)
        assertTrue("sin esperar al límite de tiempo", resting.frames < Physics.MAX_SHOT_FRAMES)
    }

    // ---- Figuras con entrantes: cruz y estrella ----

    /** Una figura de [ShapeKind] en píxeles: centrada en [center], con sus puntas a [size] px y girada [angle] grados. */
    private fun figure(kind: ShapeKind, size: Float, angle: Float = 0f, center: Offset = Offset(500f, 1100f)): Polygon {
        val a = angle * Math.PI.toFloat() / 180f
        return Polygon(kind.outline.map { (x, y) ->
            center + Offset(x * kotlin.math.cos(a) - y * kotlin.math.sin(a), x * kotlin.math.sin(a) + y * kotlin.math.cos(a)) * size
        })
    }

    /** Distancia de [p] al contorno de la figura; negativa si está dentro. */
    private fun distanceTo(shape: Polygon, p: Offset): Float {
        var best = Float.MAX_VALUE
        var inside = false
        for (i in shape.points.indices) {
            val a = shape.points[i]
            val b = shape.points[(i + 1) % shape.points.size]
            val ab = b - a
            val t = (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / (ab.x * ab.x + ab.y * ab.y)).coerceIn(0f, 1f)
            best = minOf(best, (p - (a + ab * t)).getDistance())
            if ((a.y > p.y) != (b.y > p.y) && p.x < a.x + (b.x - a.x) * (p.y - a.y) / (b.y - a.y)) inside = !inside
        }
        return if (inside) -best else best
    }

    private val notched = ShapeKind.entries.filter { it.concave }

    @Test
    fun `en un entrante la bola toca dos lados a la vez y no se hunde en ninguno`() {
        // Cruz grande: la bola (30 px) cabe en el rincón entre el brazo de arriba y el de la derecha
        val cross = figure(ShapeKind.CROSS, 300f)
        val corner = cross.points[2] // rincón de arriba a la derecha: suelo a la derecha, pared a la izquierda
        // Llega en diagonal y en un frame se mete 8 px en el suelo y 8 px en la pared
        val (ball, _) = step(shapeWorld(cross), corner + Offset(42f, -42f), Offset(-20f, 19.5f))

        assertEquals("apoyada en el suelo del rincón", corner.y - 30f, ball.pos.y, 0.05f)
        assertEquals("y en su pared", corner.x + 30f, ball.pos.x, 0.05f)
        assertTrue("sale del rincón: ${ball.vel}", ball.vel.x > 0f && ball.vel.y < 0f)
        assertEquals("un solo rebote, aunque toque dos lados", 1, ball.bounces)
    }

    @Test
    fun `una bola que cae sobre cualquier figura nunca queda dentro y el tiro termina pronto`() {
        assertEquals(listOf(ShapeKind.CROSS, ShapeKind.STAR, ShapeKind.ARROW, ShapeKind.STAR4), notched)
        // Tamaños de 1.7 a 4 radios de bola (los del juego van de 3 a 4) y uno grande, en el que la bola cabe en el entrante
        for (kind in ShapeKind.entries) for (size in listOf(52f, 75f, 120f, 300f)) for (angle in 0 until 360 step 15) {
            val shape = figure(kind, size, angle.toFloat())
            for (dx in -8..8) {
                val what = "${kind.label} de $size px girada $angle°, bola soltada a ${dx * size / 8} px del centro"
                var ball = Ball(Offset(500f + dx * size / 8f, 1100f - size - 150f), Offset.Zero)
                var result = ShotResult.FLYING
                while (result == ShotResult.FLYING) {
                    val (next, r) = Physics.step(shapeWorld(shape), ball)
                    ball = next; result = r
                    assertTrue("$what: frame ${ball.frames}, hundida ${30f - distanceTo(shape, ball.pos)} px",
                        distanceTo(shape, ball.pos) > 29f)
                }
                assertTrue("$what: ${ball.frames} frames", ball.frames < 600)
                // Botando sobre una cara plana desde esa altura da unos 18; más sería contar de más en los entrantes
                assertTrue("$what: ${ball.bounces} rebotes", ball.bounces <= if (size < 100f) 30 else 60)
            }
        }
    }

    @Test
    fun `posada en un entrante que mira hacia arriba la bola se para y pierde el intento`() {
        // La estrella con una punta hacia abajo tiene un entrante justo arriba; la cruz en aspa, también
        for ((kind, angle) in listOf(ShapeKind.STAR to 36f, ShapeKind.CROSS to 45f)) for (size in listOf(52f, 75f, 300f)) {
            val shape = figure(kind, size, angle)
            // Se deja la bola quieta casi tocando el fondo del entrante
            var y = 1100f - size - 40f
            while (distanceTo(shape, Offset(500f, y + 3f)) > 30f) y += 1f
            var ball = Ball(Offset(500f, y), Offset.Zero)
            var result = ShotResult.FLYING
            while (result == ShotResult.FLYING) {
                val (next, r) = Physics.step(shapeWorld(shape), ball)
                ball = next; result = r
                assertTrue("no se hunde", distanceTo(shape, ball.pos) > 29.9f)
            }
            val what = "${kind.label} de $size px"
            assertEquals(what, ShotResult.FELL, result)
            assertEquals("$what: sigue en el entrante", y, ball.pos.y, 4f)
            assertEquals("$what: sin irse de lado", 500f, ball.pos.x, 2f)
            assertTrue("$what: parada en ${ball.frames} frames, no por el límite de tiempo", ball.frames < 100)
            assertEquals("$what: bien quieta", Physics.REST_FRAMES, ball.stillFrames)
            // Mientras se asienta se mece de un lado al otro y suma algún rebote: da igual, ese tiro ya no entra
        }
    }

    @Test
    fun `posada en cualquier entrante de cualquier figura, puesto hacia arriba, la bola se para alli`() {
        for (kind in notched) for (size in listOf(90f, 120f, 300f)) {
            val flat = figure(kind, 1f, center = Offset.Zero).points
            fun unit(o: Offset) = o / o.getDistance()
            val area = flat.indices.sumOf { i -> flat[i].let { a -> flat[(i + 1) % flat.size].let { b -> (a.x * b.y - a.y * b.x).toDouble() } } }
            var notches = 0
            for (i in flat.indices) {
                val before = unit(flat[(i + flat.size - 1) % flat.size] - flat[i])
                val after = unit(flat[(i + 1) % flat.size] - flat[i])
                // Un entrante es el vértice en el que el contorno gira al revés que el resto
                if ((before.x * after.y - before.y * after.x > 0) != (area > 0)) continue
                notches++
                // Desde el fondo del entrante, la suma de las direcciones a sus vecinos apunta hacia fuera: se gira la figura para que mire hacia arriba
                val out = unit(before + after)
                val angle = Math.toDegrees(kotlin.math.atan2(-1.0, 0.0) - kotlin.math.atan2(out.y.toDouble(), out.x.toDouble())).toFloat()
                val shape = figure(kind, size, angle)
                val bottom = shape.points[i]
                val what = "${kind.label} de $size px, entrante $i"
                // Se deja la bola quieta casi tocando el fondo del entrante
                var y = bottom.y - 200f
                while (distanceTo(shape, Offset(bottom.x, y + 3f)) > 30f) y += 1f
                var ball = Ball(Offset(bottom.x, y), Offset.Zero)
                var result = ShotResult.FLYING
                while (result == ShotResult.FLYING) {
                    val (next, r) = Physics.step(shapeWorld(shape), ball)
                    ball = next; result = r
                    assertTrue("$what: no se hunde", distanceTo(shape, ball.pos) > 29.9f)
                }
                assertEquals(what, ShotResult.FELL, result)
                assertTrue("$what: sigue en el entrante, en ${ball.pos} desde ${Offset(bottom.x, y)}", (ball.pos - Offset(bottom.x, y)).getDistance() < 30f)
                assertTrue("$what: parada en ${ball.frames} frames, no por el límite de tiempo", ball.frames < 300)
                assertEquals("$what: bien quieta", Physics.REST_FRAMES, ball.stillFrames)
            }
            assertTrue("${kind.label}: tiene entrantes", notches >= 2)
        }
    }

    // ---- Hexágono y cuña ----

    @Test
    fun `sobre un hexagono con una cara hacia arriba la bola se para, y de punta resbala y cae`() {
        fun drop(angle: Float): Pair<Ball, ShotResult> {
            var ball = Ball(Offset(505f, 900f), Offset.Zero)
            var result = ShotResult.FLYING
            while (result == ShotResult.FLYING) {
                val (next, r) = Physics.step(shapeWorld(figure(ShapeKind.HEXAGON, 100f, angle)), ball)
                ball = next; result = r
            }
            return ball to result
        }
        // Girado 30° tiene una cara plana arriba, como un tablón corto
        val (resting, onFlat) = drop(30f)
        assertEquals(ShotResult.FELL, onFlat)
        assertTrue("parada encima: ${resting.pos}", resting.pos.y < 1100f - 86f && resting.frames < Physics.MAX_SHOT_FRAMES)
        // Sin girar tiene un vértice arriba: nada la sujeta
        val (falling, onTip) = drop(0f)
        assertEquals(ShotResult.FELL, onTip)
        assertTrue("cayó por abajo, a la derecha: ${falling.pos}", falling.pos.y > 2000f && falling.pos.x > 505f)
    }

    @Test
    fun `la cuna es una rampa - la bola baja por ella hacia la derecha aunque el viento mas fuerte sople en contra`() {
        val wedge = figure(ShapeKind.WEDGE, 110f)
        val (top, tip, corner) = wedge.points
        assertEquals("apoyada en su base", tip.y, corner.y, 0.01f)
        assertTrue("la rampa baja hacia la derecha", top.y < tip.y && top.x < tip.x)
        val along = (tip - top) / (tip - top).getDistance()
        val normal = Offset(along.y, -along.x) // hacia fuera de la rampa: arriba y a la derecha
        // En el mundo el viento va en px por frame²: el más fuerte es MAX_WIND veces la gravedad
        val strongest = LevelManager.MAX_WIND * world().gravity
        for (wind in listOf(0f, strongest, -strongest)) for (t in listOf(0.15f, 0.5f, 0.8f)) {
            val world = shapeWorld(wedge).copy(wind = wind)
            // Se suelta la bola quieta a 5 px de la rampa
            var ball = Ball(top + (tip - top) * t + normal * 35f, Offset.Zero)
            var result = ShotResult.FLYING
            var touched = false
            var reach = ball.pos.x
            while (result == ShotResult.FLYING) {
                val (next, r) = Physics.step(world, ball)
                if (next.bounces > 0 && !touched) {
                    touched = true
                    assertTrue("viento $wind, soltada a $t de la rampa: la manda a la derecha (${next.vel})", next.vel.x > 0f)
                }
                ball = next; result = r
                reach = maxOf(reach, ball.pos.x)
                assertTrue("no se hunde", distanceTo(wedge, ball.pos) > 29f)
            }
            val what = "viento $wind, soltada a $t de la rampa: acaba en ${ball.pos} tras ${ball.frames} frames"
            assertTrue("$what: tocó la rampa", touched)
            assertEquals(what, ShotResult.FELL, result)
            assertTrue("$what: bajó hasta pasar la punta de la rampa (llegó a x=$reach)", reach > tip.x)
            assertTrue("$what: no se queda sobre la cuña", ball.pos.y > 2000f)
            assertTrue("$what: sin llegar al límite de tiempo", ball.frames < 600)
        }
    }

    // ---- Obstáculos móviles ----

    private val movingPlank = Rect(400f, 1000f, 600f, 1040f)
    /** Va y viene 300 px a cada lado en 200 frames: en el frame 50 está en un extremo, en el 150 en el otro. */
    private val plankSway = Sway(Offset(300f, 0f), period = 200)
    private fun movingPlankWorld() = world(obstacles = listOf(movingPlank)).copy(plankSways = listOf(plankSway))

    @Test
    fun `el vaiven va de un extremo al otro y vuelve, sin pasarse nunca del recorrido`() {
        assertEquals(Offset.Zero, plankSway.offset(0))
        assertEquals(300f, plankSway.offset(50).x, 0.01f)
        assertEquals(0f, plankSway.offset(100).x, 0.01f)
        assertEquals(-300f, plankSway.offset(150).x, 0.01f)
        for (frame in 0..400) {
            assertTrue(kotlin.math.abs(plankSway.offset(frame).x) <= 300.01f)
            assertEquals("se repite cada periodo", plankSway.offset(frame).x, plankSway.offset(frame + 200).x, 0.01f)
            assertEquals(plankSway.offset(frame) - plankSway.offset(frame - 1), plankSway.velocity(frame))
        }
        assertTrue("frena en los extremos", plankSway.velocity(50).getDistance() < plankSway.velocity(100).getDistance() / 10)
        // La fase adelanta el ciclo: con un cuarto, empieza en el extremo
        assertEquals(300f, plankSway.copy(phase = 0.25f).offset(0).x, 0.01f)
        assertEquals("un reloj que lleva horas en marcha no pierde precisión",
            plankSway.offset(37).x, plankSway.offset(37 + 200 * 100_000).x, 0.01f)
    }

    @Test
    fun `la bola choca con el tablon movil donde esta en ese momento, no donde empezo`() {
        val w = movingPlankWorld()
        fun fall(x: Float, launchedAt: Int) = Physics.step(w, Ball(Offset(x, 960f), Offset(0f, 20f), launchedAt = launchedAt)).first

        // Frame 50: el tablón está 300 px a la derecha, en x 700..900
        assertEquals("por su sitio de partida ya no hay nada", 20.5f, fall(500f, 49).vel.y, 0.001f)
        assertTrue("y rebota donde está ahora", fall(800f, 49).vel.y < 0f)
        // Frame 200: ha vuelto
        assertTrue(fall(500f, 199).vel.y < 0f)
        assertEquals(20.5f, fall(800f, 199).vel.y, 0.001f)
    }

    @Test
    fun `un tablon que se desliza bajo la bola no la arrastra`() {
        // En el frame 200 el tablón pasa por su sitio a toda velocidad
        val ball = Physics.step(movingPlankWorld(), Ball(Offset(500f, 960f), Offset(0f, 20f), launchedAt = 199)).first

        assertTrue("rebota hacia arriba", ball.vel.y < 0f)
        assertEquals("sin rozamiento: no se lleva nada de la velocidad del tablón", 0f, ball.vel.x, 0f)
        assertEquals(1, ball.bounces)
    }

    @Test
    fun `la punta de un tablon que viene hacia la bola la empuja`() {
        // Bola quieta a la altura del tablón, junto a su punta derecha (x = 600)
        val still = Ball(Offset(630f, 1020f), Offset.Zero)
        val pushed = Physics.step(movingPlankWorld(), still).first
        val parked = Physics.step(world(obstacles = listOf(movingPlank)), still).first

        assertEquals("un tablón quieto solo la aparta", 0f, parked.vel.x, 0f)
        val plankSpeed = plankSway.velocity(1).x
        assertTrue("el móvil viene a $plankSpeed px/frame y la bola sale a ${pushed.vel.x}", pushed.vel.x > plankSpeed)
        assertTrue("queda fuera del tablón", pushed.pos.x >= 600f + plankSway.offset(1).x + 30f - 0.01f)
    }

    @Test
    fun `un inclinado movil se desliza a lo largo de si mismo y la bola lo encuentra donde esta`() {
        val rest = Slope(Offset(300f, 1000f), Offset(500f, 1100f), 20f)
        val along = (rest.b - rest.a) / (rest.b - rest.a).getDistance() * 200f
        val w = world().copy(slopes = listOf(rest), slopeSways = listOf(Sway(along, period = 200)))
        fun fall(launchedAt: Int) = Physics.step(w, Ball(Offset(650f, 1130f), Offset(0f, 20f), launchedAt = launchedAt)).first

        // Frame 50: ha bajado 200 px por su propia línea y ahora pasa por debajo de la bola
        val hit = fall(49)
        assertTrue("rebota y se desvía hacia el lado bajo: ${hit.vel}", hit.vel.y < 20f && hit.vel.x > 0f)
        assertEquals("en su sitio de partida no llega hasta ahí", Offset(0f, 20.5f), fall(199).vel)

        val moved = w.at(50).slopes.single()
        assertEquals(rest.a + along, moved.a)
        assertEquals("sigue igual de largo e igual de inclinado", rest.b - rest.a, moved.b - moved.a)
    }

    @Test
    fun `con un tablon movil el mismo tiro entra o no segun cuando se lance`() {
        val plank = Rect(350f, 1000f, 650f, 1040f)
        val w = world(hole = Offset(500f, 300f), obstacles = listOf(plank), start = Offset(500f, 1700f))
            .copy(plankSways = listOf(Sway(Offset(400f, 0f), period = 400)))

        assertEquals("recién salido de su sitio, tapa el tiro", ShotResult.FELL, Physics.simulate(w, Offset(0f, -45f)))
        // Lanzado en el frame 85, la bola llega cuando el tablón está apartado del todo
        val later = Physics.fly(w, Offset(0f, -45f), launchedAt = 85)
        assertEquals(ShotResult.HOLED, later.result)
        assertEquals(0, later.bounces)
    }

    @Test
    fun `la bola recuerda cuando se lanzo y su reloj avanza con ella`() {
        var ball = Ball(Offset(500f, 500f), Offset.Zero, launchedAt = 7)
        repeat(3) { ball = Physics.step(world(), ball).first }

        assertEquals(7, ball.launchedAt)
        assertEquals(3, ball.frames)
        assertEquals(10, ball.clock)
    }

    @Test
    fun `lo que ve la fisica coincide con el mundo de ese frame`() {
        // Un tiro contra el mundo móvil da lo mismo, paso a paso, que contra la foto fija de cada frame
        val w = movingPlankWorld()
        var moving = Ball(Offset(820f, 700f), Offset(-3f, 10f), launchedAt = 30)
        repeat(60) {
            val frozen = w.at(moving.clock + 1)
            val expected = Physics.step(frozen, moving).first
            moving = Physics.step(w, moving).first
            assertEquals("frame ${moving.clock}", expected.pos, moving.pos)
        }
        assertTrue("y por el camino ha chocado con el tablón", moving.bounces > 0)
    }

    // ---- Clavijas y rebotadores móviles ----

    /** De lado a lado: en el frame 50 está 300 px a la derecha. */
    private val sideways = Sway(Offset(300f, 0f), period = 200)
    /** De arriba abajo, pasando por su sitio en el frame 200: [rising] hacia arriba y [sinking] hacia abajo. */
    private val rising = Sway(Offset(0f, 300f), period = 200, phase = 0.5f)
    private val sinking = Sway(Offset(0f, 300f), period = 200)
    private fun pegWorld(sway: Sway?) = world().copy(pegs = listOf(peg), pegMotions = listOf(sway))
    private fun movingBumperWorld(sway: Sway?) = world().copy(bumpers = listOf(bumper), bumperMotions = listOf(sway))

    @Test
    fun `la bola choca con la clavija movil donde esta en ese momento`() {
        val w = pegWorld(sideways)
        fun fall(x: Float, launchedAt: Int) = Physics.step(w, Ball(Offset(x, 940f), Offset(0f, 20f), launchedAt = launchedAt)).first

        assertEquals("en el frame 50 ya no está en su sitio", 20.5f, fall(500f, 49).vel.y, 0.001f)
        assertTrue("está 300 px a la derecha", fall(800f, 49).vel.y < 0f)
        assertTrue("en el 200 ha vuelto", fall(500f, 199).vel.y < 0f)
        assertEquals(1, fall(500f, 199).bounces)
    }

    @Test
    fun `una clavija que sube al encuentro de la bola la devuelve con mas fuerza, y una que baja con menos`() {
        fun bounce(sway: Sway?) = Physics.step(pegWorld(sway), Ball(Offset(500f, 940f), Offset(0f, 20f), launchedAt = 199)).first.vel.y
        val still = bounce(null)

        assertTrue("quieta rebota hacia arriba: $still", still < 0f)
        assertTrue("subiendo: ${bounce(rising)} frente a $still", bounce(rising) < still - 10f)
        assertTrue("bajando: ${bounce(sinking)} frente a $still", bounce(sinking) > still + 10f)
    }

    @Test
    fun `el rebotador movil despide la bola desde donde esta, sin pasarse de la velocidad maxima`() {
        val w = movingBumperWorld(sideways)
        fun fall(x: Float) = Physics.step(w, Ball(Offset(x, 920f), Offset(0f, 20f), launchedAt = 49)).first

        assertEquals("por su sitio de partida no hay nada", 0, fall(500f).bounces)
        val kicked = fall(800f)
        assertTrue(kicked.vel.y < 0f)
        assertEquals(1, kicked.bounces)

        // Aunque suba al encuentro de una bola que viene lanzada
        val fast = Physics.step(movingBumperWorld(rising), Ball(Offset(500f, 900f), Offset(0f, 45f), launchedAt = 199)).first
        assertEquals(1, fast.bounces)
        assertTrue("sale a ${fast.vel.getDistance()}", fast.vel.getDistance() <= 50f * Physics.BUMPER_MAX_SPEED + 0.01f)
    }

    @Test
    fun `un rebotador que se aleja mas deprisa que la bola no la despide`() {
        // La bola baja a 5 px por frame y el rebotador, a más de 9
        val slow = Ball(Offset(500f, 935f), Offset(0f, 5f), launchedAt = 199)

        val away = Physics.step(movingBumperWorld(sinking), slow).first
        assertEquals(0, away.bounces)
        assertEquals(Offset(0f, 5.5f), away.vel)

        assertEquals("quieto, sí", 1, Physics.step(movingBumperWorld(null), slow).first.bounces)
    }

    // ---- Guardianes en órbita ----

    /** Da vueltas alrededor de (500, 1200), 200 px por debajo de su sitio, una cada 200 frames. */
    private val orbit = Orbit(arm = Offset(0f, -200f), period = 200)

    @Test
    fun `una orbita da la vuelta al centro sin cambiar de distancia`() {
        assertEquals(Offset.Zero, orbit.offset(0))
        // En el sentido de las agujas del reloj: de arriba a la derecha, abajo, la izquierda y arriba otra vez
        fun place(frame: Int) = orbit.arm + orbit.offset(frame)
        assertEquals(200f, place(50).x, 0.01f); assertEquals(0f, place(50).y, 0.01f)
        assertEquals(0f, place(100).x, 0.01f); assertEquals(200f, place(100).y, 0.01f)
        assertEquals(-200f, place(150).x, 0.01f); assertEquals(0f, place(150).y, 0.01f)
        for (frame in 0..400) {
            assertEquals("frame $frame: siempre a la misma distancia", 200f, place(frame).getDistance(), 0.01f)
            assertEquals(place(frame).x, place(frame + 200).x, 0.01f)
            assertEquals("a velocidad constante", 2 * Math.PI.toFloat() * 200f / 200f, orbit.velocity(frame).getDistance(), 0.01f)
        }
        // Al revés: de arriba a la izquierda
        assertEquals(-200f, (orbit.arm + orbit.copy(clockwise = false).offset(50)).x, 0.01f)
        assertEquals("un reloj que lleva horas en marcha no pierde precisión",
            place(37).x, place(37 + 200 * 100_000).x, 0.01f)
    }

    @Test
    fun `la bola choca con la clavija en orbita donde esta en ese momento`() {
        val w = world().copy(pegs = listOf(peg), pegMotions = listOf(orbit))
        fun fall(pos: Offset, launchedAt: Int) = Physics.step(w, Ball(pos, Offset(0f, 20f), launchedAt = launchedAt)).first

        // Frame 50: un cuarto de vuelta, la clavija está a la derecha del centro, en (700, 1200)
        assertEquals("en su sitio de partida ya no hay nada", 20.5f, fall(Offset(500f, 940f), 49).vel.y, 0.001f)
        val hit = fall(Offset(700f, 1140f), 49)
        assertEquals(1, hit.bounces)
        assertTrue(hit.vel.y < 20f)
        assertEquals("y a la vuelta completa está otra vez arriba", 1, fall(Offset(500f, 940f), 199).bounces)
    }

    @Test
    fun `el rebotador en orbita despide la bola desde donde esta`() {
        val w = world().copy(bumpers = listOf(bumper), bumperMotions = listOf(orbit.copy(clockwise = false)))
        fun fall(pos: Offset) = Physics.step(w, Ball(pos, Offset(0f, 20f), launchedAt = 49)).first

        // Al revés, un cuarto de vuelta lo deja a la izquierda del centro, en (300, 1200)
        assertEquals(0, fall(Offset(500f, 920f)).bounces)
        assertEquals(0, fall(Offset(700f, 1120f)).bounces)
        val kicked = fall(Offset(300f, 1120f))
        assertEquals(1, kicked.bounces)
        assertTrue(kicked.vel.y < 0f)
    }

    // ---- Figuras de goma ----

    private fun rubber(shape: Polygon) = shape.copy(rubber = true)

    /** Todas las figuras sin entrantes, de goma y giradas [angle] grados, en un mundo para cada una. */
    private fun rubberFigures(angle: Float) = ShapeKind.entries.filter { !it.concave }.map { it to figure(it, 120f, angle).copy(rubber = true) }

    @Test
    fun `una figura de goma despide la bola como un rebotador, y una de madera no`() {
        val (wood, _) = step(shapeWorld(square), Offset(500f, 960f), Offset(0f, 20f))
        val (ball, result) = step(shapeWorld(rubber(square)), Offset(500f, 960f), Offset(0f, 20f))

        assertEquals(ShotResult.FLYING, result)
        assertEquals("queda tocando la cara de arriba por fuera", 970f, ball.pos.y, 0.01f)
        assertEquals("sale 1,3 veces más rápida de lo que llegó (20,5)", -20.5f * Physics.BUMPER_BOUNCE, ball.vel.y, 0.01f)
        assertEquals("sin desviarse de lado", 0f, ball.vel.x, 0.001f)
        assertTrue("la madera la devuelve más lenta: ${wood.vel.y}", wood.vel.y > -20.5f)
        assertEquals(1, ball.bounces)
    }

    @Test
    fun `una figura de goma da la patada minima a la bola que llega despacio, sin pasar del tope`() {
        val (slow, _) = step(shapeWorld(rubber(square)), Offset(500f, 969f), Offset(0f, 2f))
        assertEquals(-50f * Physics.BUMPER_KICK, slow.vel.y, 0.01f)

        val (fast, _) = step(shapeWorld(rubber(square)), Offset(500f, 930f), Offset(0f, 48f))
        assertEquals(50f * Physics.BUMPER_MAX_SPEED, fast.vel.getDistance(), 0.01f)
        assertTrue(fast.vel.y < 0)
    }

    @Test
    fun `una figura de goma despide la bola en la direccion de la cara que toca`() {
        // Caras de los lados del triángulo: empinadas, miran hacia fuera y un poco hacia arriba (2 de lado por 1 de alto)
        val right = step(shapeWorld(rubber(triangle)), Offset(575f, 1080f), Offset(0f, 20f)).first
        val left = step(shapeWorld(rubber(triangle)), Offset(425f, 1080f), Offset(0f, 20f)).first

        assertTrue("hacia la derecha: ${right.vel}", right.vel.x > 0)
        assertEquals("simétrico", right.vel.x, -left.vel.x, 0.01f)
        assertEquals(right.vel.y, left.vel.y, 0.01f)
        assertEquals("queda tocando la cara por fuera", 30f, distanceTo(rubber(triangle), right.pos), 0.01f)
        // Llegó a la cara a 20,5·1/√5 ≈ 9,2 y sale con la patada mínima, 15, en su perpendicular
        val n = Offset(2f, -1f) / kotlin.math.sqrt(5f)
        assertEquals(50f * Physics.BUMPER_KICK, right.vel.x * n.x + right.vel.y * n.y, 0.01f)
        // A lo largo de la cara conserva lo que llevaba: no hay rozamiento
        val along = Offset(1f, 2f) / kotlin.math.sqrt(5f)
        assertEquals(20.5f * 2f / kotlin.math.sqrt(5f), right.vel.x * along.x + right.vel.y * along.y, 0.01f)
    }

    @Test
    fun `la bola que se mete dentro de una figura de goma sale por el lado mas cercano`() {
        val (ball, _) = step(shapeWorld(rubber(square)), Offset(500f, 1010f), Offset.Zero)

        assertEquals("fuera, apoyada en la cara de arriba", Offset(500f, 970f), ball.pos)
        assertEquals(-50f * Physics.BUMPER_KICK, ball.vel.y, 0.01f)
    }

    @Test
    fun `la bola no se queda posada en una figura de goma que el generador puede poner`() {
        for (angle in listOf(0f, 90f, 200f)) for ((kind, shape) in rubberFigures(angle)) {
            if (!kind.rubberFits(angle) || (kind.upright && angle != 0f)) continue
            val top = shape.points.minBy { it.y }
            // Un pelo descentrada, como cualquier tiro real
            val ended = fly(shapeWorld(shape), top + Offset(3f, -60f), Offset.Zero)
            val what = "${kind.label} girada $angle°"
            assertTrue("$what: se quedó ${ended.frames} frames", ended.frames < Physics.MAX_SHOT_FRAMES)
            assertTrue("$what: acabó cayendo por abajo", ended.pos.y > 2000f)
            assertTrue("$what: y cada bote contó", ended.bounces >= 1)
        }
    }

    @Test
    fun `sobre una cara plana de goma la bola botaria sin fin - por eso el generador no las pone`() {
        assertTrue(!ShapeKind.TRAPEZOID.canBeRubber)
        // (con el agujero apartado: cada bote sube más, hasta el tope, y pasaría por él)
        val ended = fly(world(hole = Offset(100f, 200f)).copy(shapes = listOf(rubber(square))), Offset(500f, 900f), Offset.Zero)
        assertEquals("bota en el mismo sitio hasta el límite de tiempo", Physics.MAX_SHOT_FRAMES, ended.frames)
        assertTrue(ended.pos.y < 1000f)
        assertEquals("sin moverse de lado", 500f, ended.pos.x, 0.01f)
    }

    @Test
    fun `una figura de goma que la bola no toca no cambia nada`() {
        val free = step(world(), Offset(200f, 1000f), Offset(5f, 20f)).first
        val near = step(shapeWorld(rubber(square)), Offset(200f, 1000f), Offset(5f, 20f)).first
        assertEquals(free, near)
    }

    // ---- Figuras móviles ----

    private fun movingShapeWorld(shape: Polygon, sway: Sway?) = world().copy(shapes = listOf(shape), shapeMotions = listOf(sway))

    @Test
    fun `la bola choca con la figura movil donde esta en ese momento`() {
        val w = movingShapeWorld(square, sideways)
        fun fall(x: Float, launchedAt: Int) = Physics.step(w, Ball(Offset(x, 960f), Offset(0f, 20f), launchedAt = launchedAt)).first

        assertEquals("en el frame 50 ya no está en su sitio", 20.5f, fall(500f, 49).vel.y, 0.001f)
        assertTrue("está 300 px a la derecha", fall(800f, 49).vel.y < 0f)
        assertEquals(970f, fall(800f, 49).pos.y, 0.01f)
        assertTrue("en el 200 ha vuelto", fall(500f, 199).vel.y < 0f)
        assertEquals(1, fall(500f, 199).bounces)
    }

    @Test
    fun `una figura que avanza de lado empuja la bola que tiene delante`() {
        // Parte de su sitio hacia la derecha a unos 9,4 px por frame; la bola espera junto a su cara derecha
        val (ball, _) = Physics.step(movingShapeWorld(square, sideways), Ball(Offset(632f, 1100f), Offset.Zero))
        val face = 600f + sideways.offset(1).x

        assertEquals("queda tocando la cara donde está ahora", face + 30f, ball.pos.x, 0.01f)
        assertTrue("sale más deprisa que la figura: ${ball.vel.x}", ball.vel.x > sideways.velocity(1).x)
        assertEquals(1, ball.bounces)
    }

    @Test
    fun `una figura que sube al encuentro de la bola la devuelve con mas fuerza, y una que se aleja no la toca`() {
        fun bounce(sway: Sway?) = Physics.step(movingShapeWorld(square, sway), Ball(Offset(500f, 960f), Offset(0f, 20f), launchedAt = 199)).first
        val still = bounce(null).vel.y

        assertTrue("subiendo: ${bounce(rising).vel.y} frente a $still", bounce(rising).vel.y < still - 10f)
        // Bajando a unos 9,4 px por frame, más deprisa que una bola que cae a 5,5
        val away = Physics.step(movingShapeWorld(square, sinking), Ball(Offset(500f, 972f), Offset(0f, 5f), launchedAt = 199)).first
        assertEquals("no la despide", 5.5f, away.vel.y, 0.001f)
        assertEquals(0, away.bounces)
    }

    @Test
    fun `una figura de goma movil despide la bola respecto a como se mueve`() {
        fun kick(sway: Sway?) = Physics.step(movingShapeWorld(rubber(square), sway), Ball(Offset(500f, 960f), Offset(0f, 20f), launchedAt = 199)).first.vel.y
        assertEquals(-20.5f * Physics.BUMPER_BOUNCE, kick(null), 0.01f)
        assertTrue("subiendo, más fuerte: ${kick(rising)}", kick(rising) < kick(null) - 5f)
        assertTrue("sin pasar del tope", -kick(rising) <= 50f * Physics.BUMPER_MAX_SPEED + 0.01f)
    }

    @Test
    fun `una figura que se desliza de lado no arrastra la bola posada encima`() {
        // Sin rozamiento: la cara de arriba se va hacia la derecha por debajo de la bola, que no se mueve de lado
        var ball = Ball(Offset(500f, 970f), Offset.Zero)
        val w = movingShapeWorld(square, sideways)
        repeat(10) { ball = Physics.step(w, ball).first }

        assertTrue("la figura ya se ha movido ${sideways.offset(10).x} px", sideways.offset(10).x > 80f)
        assertEquals(500f, ball.pos.x, 0.01f)
        assertEquals("sigue encima", 970f, ball.pos.y, 1f)
    }

    // ---- Agujero móvil ----

    @Test
    fun `la bola entra en el agujero donde esta en ese momento`() {
        // Va y viene de lado: en el frame 50 está 300 px a la derecha, y en el 200 vuelve a su sitio
        val w = world().copy(holeMotion = sideways)
        fun rise(x: Float, launchedAt: Int) = Physics.step(w, Ball(Offset(x, 330f), Offset(0f, -10f), launchedAt = launchedAt)).second

        assertEquals(ShotResult.HOLED, rise(800f, 49))
        assertEquals("donde estaba ya no hay agujero", ShotResult.FLYING, rise(500f, 49))
        assertEquals(ShotResult.HOLED, rise(500f, 199))
        assertEquals(ShotResult.FLYING, rise(800f, 199))
    }

    @Test
    fun `un tiro simulado entra o no segun cuando se lance si el agujero se mueve`() {
        val w = world().copy(holeMotion = sideways)
        // Recto hacia arriba, la bola tarda unos 52 frames en llegar a la altura del agujero
        val straightUp = Offset(0f, -40f)
        assertEquals("llega cuando el agujero vuelve a su sitio", ShotResult.HOLED, Physics.fly(w, straightUp, launchedAt = 148).result)
        assertTrue("llega cuando está 300 px a la derecha: no entra",
            Physics.fly(w, straightUp, launchedAt = 0).result != ShotResult.HOLED)
    }

    // ---- Molinillos ----

    private val pivot = Offset(500f, 1100f)
    /** El cuadrado de 200 px centrado en [pivot], girando: una vuelta cada 200 frames. */
    private fun spinningWorld(clockwise: Boolean = true, shape: Polygon = square) =
        world().copy(shapes = listOf(shape.copy(pivot = pivot)), shapeSpins = listOf(Spin(pivot, 200, clockwise)))

    @Test
    fun `el borde de un molinillo va mas deprisa cuanto mas lejos del eje, y en su sentido`() {
        val spin = Spin(pivot, 200)
        val step = 2 * Math.PI.toFloat() * 100f / 200f // lo que recorre en un frame un punto a 100 px
        // Con la y hacia abajo, en el sentido de las agujas del reloj el punto de la derecha baja
        val right = spin.velocity(pivot + Offset(100f, 0f))
        assertEquals(0f, right.x, 0.1f)
        assertEquals(step, right.y, 0.05f)
        assertEquals(2 * step, spin.velocity(pivot + Offset(200f, 0f)).getDistance(), 0.1f)
        assertEquals(0f, spin.velocity(pivot).getDistance(), 0.0001f)
        assertTrue("al revés, sube", Spin(pivot, 200, clockwise = false).velocity(pivot + Offset(100f, 0f)).y < 0f)
    }

    @Test
    fun `un molinillo esta girado lo que toca en cada frame`() {
        val w = spinningWorld()
        // En el frame 50 ha dado un cuarto de vuelta: la esquina de arriba a la izquierda pasa a arriba a la derecha
        val quarter = w.shapePoints(0, 50)
        assertEquals(0f, (quarter[0] - Offset(600f, 1000f)).getDistance(), 0.01f)
        assertEquals("en el 200 vuelve a estar como al principio", 0f, (w.shapePoints(0, 200)[0] - square.points[0]).getDistance(), 0.01f)
        assertEquals("y en el mundo de ese frame", quarter, w.at(50).shapes.single().points)
        assertEquals("el eje no se mueve", pivot, w.at(50).shapes.single().pivot)
    }

    @Test
    fun `la cara de un molinillo que sube al encuentro de la bola la devuelve con mas fuerza, y la que baja con menos`() {
        // En el frame 200 está derecho; girando como las agujas del reloj, la mitad izquierda de la
        // cara de arriba sube y la derecha baja
        fun bounce(x: Float, w: World) = Physics.step(w, Ball(Offset(x, 960f), Offset(0f, 20f), launchedAt = 199)).first
        val still = bounce(420f, shapeWorld(square)).vel.y
        val rising = bounce(420f, spinningWorld())
        val sinking = bounce(580f, spinningWorld())

        assertTrue("donde sube: ${rising.vel.y} frente a $still", rising.vel.y < still - 2f)
        assertTrue("donde baja: ${sinking.vel.y} frente a $still", sinking.vel.y > still + 2f && sinking.vel.y < 0f)
        assertEquals(1, rising.bounces)
        assertTrue("sin rozamiento, la cara no la arrastra de lado: ${rising.vel.x}", kotlin.math.abs(rising.vel.x) < 0.5f)
    }

    @Test
    fun `la esquina de un molinillo aparta la bola sin meterse dentro de ella`() {
        // Sin gravedad, la bola espera a 130 px del eje: las esquinas (a 141 px) pasan por donde está
        val w = spinningWorld().copy(gravity = 0f)
        var ball = Ball(pivot + Offset(130f, 0f), Offset.Zero)
        var pushed = false
        repeat(120) {
            ball = Physics.step(w, ball).first
            val shape = w.at(ball.clock).shapes.single()
            assertTrue("frame ${ball.frames}: hundida ${30f - distanceTo(shape, ball.pos)} px", distanceTo(shape, ball.pos) > 29f)
            if (ball.vel.getDistance() > 1f) pushed = true
        }
        assertTrue("la esquina la empujó", pushed)
    }

    @Test
    fun `una bola posada en un molinillo acaba cayendo antes del limite de tiempo`() {
        for (clockwise in listOf(true, false)) {
            val ended = fly(spinningWorld(clockwise), Offset(500f, 969f), Offset.Zero)
            assertTrue("se quedó ${ended.frames} frames", ended.frames < Physics.MAX_SHOT_FRAMES)
            assertTrue("cayó por abajo: y=${ended.pos.y}", ended.pos.y > 2000f)
        }
    }
}

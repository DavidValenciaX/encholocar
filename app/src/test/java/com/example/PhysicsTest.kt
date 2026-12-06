package com.example

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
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
}

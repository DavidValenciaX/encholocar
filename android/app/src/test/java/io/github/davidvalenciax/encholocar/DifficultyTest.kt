package io.github.davidvalenciax.encholocar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ln

/** Dificultad medida de los niveles ([Difficulty]) y curva que sigue de un stage a otro. */
class DifficultyTest {
    private val stages = 1..100

    /** Nivel hecho a mano: agujero centrado y, si se pide, obstáculos. */
    private fun level(
        holeR: Float = 0.08f,
        planks: List<NRect> = emptyList(),
        pegs: List<NPeg> = emptyList(),
        wind: Float = 0f,
    ) = LevelSpec(1, 0.5f, 0.35f, holeR, planks, pegs = pegs, wind = wind)

    private fun ease(stage: Int) = Difficulty.measure(LevelManager.levelFor(stage)).ease

    @Test
    fun `mide siempre la misma rejilla de tiros y da siempre lo mismo`() {
        val first = Difficulty.measure(level())
        assertEquals("81 ángulos por 21 fuerzas", 81 * 21, first.shots)
        assertEquals(first, Difficulty.measure(level()))
        assertEquals(first.wins.toFloat() / first.shots, first.ease, 0f)
        assertTrue("en un nivel despejado entran bastantes tiros", first.ease > 0.1f)
        assertTrue("pero ni mucho menos todos", first.ease < 0.5f)
    }

    @Test
    fun `un agujero mas grande es mas facil`() {
        val small = Difficulty.measure(level(holeR = 0.055f)).ease
        val medium = Difficulty.measure(level(holeR = 0.07f)).ease
        val big = Difficulty.measure(level(holeR = 0.085f)).ease
        assertTrue("$small < $medium < $big", small < medium && medium < big)
    }

    @Test
    fun `un tablon en la linea de tiro lo hace mas dificil`() {
        val open = Difficulty.measure(level()).ease
        val blocked = Difficulty.measure(level(planks = listOf(NRect(0.35f, 0.5f, 0.3f, 0.022f)))).ease
        assertTrue("con tablón $blocked, sin él $open", blocked < open * 0.8f)
    }

    @Test
    fun `una clavija sobre el agujero estorba a los tiros que caen desde arriba`() {
        val open = Difficulty.measure(level()).wins
        val guarded = Difficulty.measure(level(pegs = listOf(NPeg(0.5f, 0.24f, 0.022f)))).wins
        assertTrue("con clavija $guarded, sin ella $open", guarded < open)
    }

    @Test
    fun `un nivel tapado de lado a lado mide cero y no se da por ganable`() {
        val wall = level(planks = listOf(NRect(0f, 0.5f, 1f, 0.022f)))
        assertEquals(0, Difficulty.measure(wall).wins)
        assertEquals(0f, Difficulty.measure(wall).ease, 0f)
        assertFalse(Difficulty.winnableEverywhere(wall))
        assertTrue(Difficulty.winnableEverywhere(level()))
    }

    @Test
    fun `para darlo por ganable hace falta holgura en la pantalla estrecha y en la ancha`() {
        val open = level()
        val shots = Difficulty.measure(open).shots
        // Aunque en la ancha entre de sobra, sin holgura en la de referencia no vale
        assertFalse(Difficulty.winnableEverywhere(open, Difficulty.Measure(shots, Difficulty.MIN_WINS - 1)))
        assertTrue(Difficulty.winnableEverywhere(open, Difficulty.Measure(shots, Difficulty.MIN_WINS)))
        // Y al revés: la medida de referencia es buena, pero en la ancha no entra nada
        val wall = level(planks = listOf(NRect(0f, 0.5f, 1f, 0.022f)))
        assertFalse(Difficulty.winnableEverywhere(wall, Difficulty.Measure(shots, 500)))
    }

    @Test
    fun `la pantalla de referencia es 20 a 9 y la ancha 16 a 9`() {
        assertEquals(9f / 20f, Difficulty.REF_W / Difficulty.REF_H, 0.0001f)
        assertEquals(9f / 16f, Difficulty.WIDE_W / Difficulty.WIDE_H, 0.0001f)
        // En la de referencia el marco recorta los lados; en la ancha coincide con la pantalla
        assertTrue(World.of(level(), Difficulty.REF_W, Difficulty.REF_H).frame.left < 0f)
        assertEquals(0f, World.of(level(), Difficulty.WIDE_W, Difficulty.WIDE_H).frame.left, 0.01f)
    }

    @Test
    fun `la tendencia de fondo baja con cada stage, cada vez mas despacio, hasta un suelo`() {
        assertEquals(Difficulty.START_EASE, Difficulty.baseEase(1), 0.0001f)
        for (stage in 2..300) {
            val prev = Difficulty.baseEase(stage - 1)
            val now = Difficulty.baseEase(stage)
            assertTrue("stage $stage: no debe subir", now <= prev)
            assertTrue("stage $stage: nunca por debajo del suelo", now >= Difficulty.FLOOR_EASE)
        }
        for (stage in 2..40) {
            assertTrue("stage $stage: baja de verdad", Difficulty.baseEase(stage) < Difficulty.baseEase(stage - 1))
        }
        // Los escalones se van haciendo más pequeños
        val firstDrop = Difficulty.baseEase(1) - Difficulty.baseEase(2)
        val laterDrop = Difficulty.baseEase(20) - Difficulty.baseEase(21)
        assertTrue(laterDrop < firstDrop / 4)
        assertEquals("a la larga se queda en el suelo", Difficulty.FLOOR_EASE, Difficulty.baseEase(300), 0.0001f)
    }

    @Test
    fun `cada HALF_LIFE stages se recorre la mitad de lo que falta hasta el suelo`() {
        val gap = { stage: Int -> Difficulty.baseEase(stage) - Difficulty.FLOOR_EASE }
        assertEquals(gap(1) / 2, gap(1 + Difficulty.HALF_LIFE.toInt()), 0.0001f)
        assertEquals(gap(1) / 4, gap(1 + 2 * Difficulty.HALF_LIFE.toInt()), 0.0001f)
    }

    @Test
    fun `los stages se agrupan en mundos de 10 y el ultimo de cada uno es el jefe`() {
        assertEquals(10, Difficulty.WORLD_SIZE)
        assertEquals(Difficulty.WORLD_SIZE, Difficulty.RHYTHM.size)
        assertEquals(listOf(1, 1, 2, 2, 3, 11), listOf(1, 10, 11, 20, 21, 101).map { Difficulty.worldOf(it) })
        assertEquals(listOf(1, 10, 1, 5, 10), listOf(1, 10, 11, 35, 100).map { Difficulty.placeInWorld(it) })
        assertEquals((1..40).filter { it % 10 == 0 }, (1..40).filter { Difficulty.isBoss(it) })
        assertEquals("un stage 0 o negativo cuenta como el 1", 1, Difficulty.worldOf(-4))
        assertEquals(1, Difficulty.placeInWorld(0))
    }

    @Test
    fun `el objetivo sigue el ritmo del mundo - respiro tras cada checkpoint y un jefe al final`() {
        for (stage in 1..200) {
            assertEquals("stage $stage",
                (Difficulty.baseEase(stage) * Difficulty.RHYTHM[Difficulty.placeInWorld(stage) - 1]).coerceAtMost(Difficulty.START_EASE),
                Difficulty.targetEase(stage), 0.0001f)
            assertTrue("stage $stage: nunca más fácil que el stage 1", Difficulty.targetEase(stage) <= Difficulty.START_EASE)
        }
        assertEquals(Difficulty.START_EASE, Difficulty.targetEase(1), 0.0001f)

        for (stage in 2..200) {
            val easier = Difficulty.targetEase(stage) > Difficulty.targetEase(stage - 1)
            // Los respiros caen justo en los stages de checkpoint, a los que se vuelve tras perder
            assertEquals("stage $stage", checkpointFor(stage) == stage, easier)
        }
        for (world in 1..20) {
            val stages = (world - 1) * Difficulty.WORLD_SIZE + 1..world * Difficulty.WORLD_SIZE
            val boss = stages.last
            assertTrue(Difficulty.isBoss(boss))
            assertTrue("mundo $world: el jefe es el más difícil",
                stages.all { it == boss || Difficulty.targetEase(it) > Difficulty.targetEase(boss) })
        }
        assertEquals("el jefe más duro posible", Difficulty.FLOOR_EASE * Difficulty.RHYTHM.last(), Difficulty.targetEase(1000), 0.0001f)
    }

    @Test
    fun `un stage 0 o negativo tiene el objetivo del stage 1`() {
        assertEquals(Difficulty.targetEase(1), Difficulty.targetEase(0), 0f)
        assertEquals(Difficulty.targetEase(1), Difficulty.targetEase(-7), 0f)
    }

    @Test
    fun `la facilidad medida de cada stage queda cerca de su objetivo`() {
        val tolerance = ln(LevelManager.EASE_TOLERANCE)
        val errors = stages.associateWith { abs(ln(ease(it) / Difficulty.targetEase(it))) }

        val far = errors.filterValues { it > ln(1.6f) }
        assertTrue("stages a más de un 60 % de su objetivo: ${far.keys}", far.isEmpty())

        val onTarget = errors.count { it.value <= tolerance + 0.001f }
        assertTrue("solo $onTarget de ${errors.size} stages están dentro de la tolerancia", onTarget >= errors.size * 90 / 100)

        // Mientras la curva baja deprisa (hasta el 40) el generador acierta siempre o casi
        val early = errors.filterKeys { it <= 40 }.filterValues { it > tolerance + 0.001f }
        assertTrue("stages tempranos fuera de tolerancia: ${early.keys}", early.size <= 1)
    }

    @Test
    fun `la dificultad medida sube de verdad de un mundo al siguiente`() {
        fun average(world: Int) = ((world - 1) * 10 + 1..world * 10).map { ease(it) }.average()
        val worlds = (1..10).map { average(it) }
        for (w in 0 until 3) {
            assertTrue("el mundo ${w + 2} debe ser más difícil que el ${w + 1}: $worlds", worlds[w + 1] < worlds[w])
        }
        assertTrue("los últimos mundos son al menos 2.5 veces más difíciles que el primero: $worlds",
            worlds.takeLast(3).all { it < worlds.first() / 2.5 })
    }

    @Test
    fun `la dificultad medida sigue el ritmo del mundo`() {
        // De un stage al siguiente, lo que cambia la facilidad medida se parece a lo que pide el objetivo
        for (stage in 2..100) {
            val measured = ease(stage) / ease(stage - 1)
            val wanted = Difficulty.targetEase(stage) / Difficulty.targetEase(stage - 1)
            assertTrue("stage $stage: cambia x$measured y debía cambiar x$wanted", measured / wanted in 0.6f..1.65f)
        }
        // En todos los mundos el jefe es claramente más difícil que el resto del mundo, y el
        // respiro del 6.º se nota. (No siempre es EL más difícil: cada nivel puede quedar hasta un
        // 20 % por encima o por debajo de su objetivo, y el 9.º y el jefe están cerca.)
        val worlds = 1..10
        for (w in worlds) {
            val rest = (1..9).map { ease((w - 1) * 10 + it) }.average()
            assertTrue("mundo $w: jefe ${ease(w * 10)}, media del resto $rest", ease(w * 10) < rest * 0.8)
        }
        val bossHardest = worlds.count { w -> (1..9).all { ease((w - 1) * 10 + it) > ease(w * 10) } }
        assertTrue("mundos en los que el jefe es el más difícil: $bossHardest", bossHardest >= 5)
        val breathers = worlds.count { w -> ease((w - 1) * 10 + 6) > ease((w - 1) * 10 + 5) }
        assertTrue("mundos con respiro tras el checkpoint: $breathers", breathers >= 9)
    }

    @Test
    fun `la medida guarda los rebotes de cada tiro que entra`() {
        val open = Difficulty.measure(level())
        assertEquals(open.wins, open.winBounces.size)
        assertTrue("hay tiros directos", open.winBounces.count { it == 0 } > 20)
        assertTrue("y tiros de pared", open.winBounces.count { it >= 1 } > 20)
        assertEquals(open.winBounces.count { it == 0 }, open.winsMeeting(Challenge(atMost = true, bounces = 0)))
        assertEquals(open.winBounces.count { it >= 2 }, open.winsMeeting(Challenge(atMost = false, bounces = 2)))
        assertEquals(open.wins, open.winsMeeting(Challenge.NONE))

        // Con un tablón tapando la línea de tiro ya no entra ninguno sin tocar nada
        val blocked = Difficulty.measure(level(planks = listOf(NRect(0.30f, 0.5f, 0.4f, 0.022f))))
        assertEquals(0, blocked.winBounces.count { it == 0 })
        assertTrue(blocked.wins > 0)
    }

    @Test
    fun `el reto pide pocos rebotes en los stages impares y muchos en los pares`() {
        val odd = Difficulty.challengeFor(level())
        assertEquals("sin obstáculos se puede entrar sin tocar nada", Challenge(atMost = true, bounces = 0), odd)

        val even = Difficulty.challengeFor(level().copy(stage = 2))
        assertFalse(even.atMost)
        assertTrue("rebotes pedidos: ${even.bounces}", even.bounces in 2..Difficulty.MAX_CHALLENGE_BOUNCES)

        // El reto siempre queda al alcance: lo cumplen bastantes de los tiros que entran
        for (challenge in listOf(odd, even)) {
            val m = Difficulty.measure(level())
            assertTrue(m.winsMeeting(challenge) >= m.wins * Difficulty.CHALLENGE_SHARE)
            assertTrue("y no lo cumple cualquier tiro", m.winsMeeting(challenge) < m.wins)
        }
    }

    @Test
    fun `si no se puede entrar con pocos rebotes el reto pide el minimo posible`() {
        // Tablón que tapa la línea de tiro: hay que rodearlo rebotando
        val blocked = level(planks = listOf(NRect(0.30f, 0.5f, 0.4f, 0.022f)))
        val challenge = Difficulty.challengeFor(blocked)
        assertTrue(challenge.atMost)
        assertTrue("pide ${challenge.bounces}", challenge.bounces >= 1)
        assertTrue(Difficulty.measure(blocked).winsMeeting(challenge) >= Difficulty.MIN_CHALLENGE_WINS)
    }

    @Test
    fun `un nivel imposible se queda sin reto`() {
        val wall = level(planks = listOf(NRect(0f, 0.5f, 1f, 0.022f)))
        assertEquals(Challenge.NONE, Difficulty.challengeFor(wall))
    }

    @Test
    fun `todos los stages se pueden ganar con holgura en las dos pantallas`() {
        for (stage in stages) {
            assertTrue("stage $stage", Difficulty.winnableEverywhere(LevelManager.levelFor(stage)))
        }
    }

    @Test
    fun `el resumen dice cuanto entra, cuanto deberia y que lleva el nivel`() {
        val bare = LevelSpec(1, 0.5f, 0.35f, 0.08f, emptyList())
        val expected = String.format(java.util.Locale.ROOT, "%.1f", Difficulty.measure(bare).ease * 100)
        assertEquals("Entra el $expected % de los tiros (objetivo 22.0 %)", Difficulty.summary(bare))

        val full = bare.copy(
            stage = 20,
            obstacles = listOf(NRect(0.2f, 0.5f, 0.2f, 0.022f), NRect(0.6f, 0.6f, 0.2f, 0.022f)),
            slopes = listOf(NSlope(0.3f, 0.55f, 0.45f, 0.58f, 0.022f)),
            pegs = listOf(NPeg(0.7f, 0.3f, 0.022f)),
        )
        val lines = Difficulty.summary(full).lines()
        assertTrue(lines[0], Regex("Entra el \\d+\\.\\d % de los tiros \\(objetivo \\d+\\.\\d %\\)").matches(lines[0]))
        assertEquals("2 tablones · 1 inclinado · 1 clavija", lines[1])
        val plural = full.copy(obstacles = full.obstacles.take(1), slopes = full.slopes + full.slopes, pegs = full.pegs + full.pegs)
        assertEquals("1 tablón · 2 inclinados · 2 clavijas", Difficulty.summary(plural).lines()[1])

        val extras = bare.copy(
            bumpers = listOf(NBumper(0.3f, 0.5f, 0.035f)),
            portal = NPortal(0.3f, 0.6f, 0.7f, 0.25f, 0.045f),
        )
        assertEquals("1 rebotador · 1 portal", Difficulty.summary(extras).lines()[1])
        assertEquals("2 rebotadores", Difficulty.summary(bare.copy(bumpers = extras.bumpers + extras.bumpers)).lines()[1])
    }

    @Test
    fun `una figura en la linea de tiro lo hace mas dificil y sale en el resumen`() {
        val open = Difficulty.measure(level()).ease
        val shape = NShape(ShapeKind.PENTAGON, 0.5f, 0.55f, 0.065f, 0f)
        val blocked = level().copy(shapes = listOf(shape))

        assertTrue("con figura ${Difficulty.measure(blocked).ease}, sin ella $open", Difficulty.measure(blocked).ease < open * 0.9f)
        assertEquals("1 figura", Difficulty.summary(blocked).lines()[1])
        assertEquals("2 figuras", Difficulty.summary(blocked.copy(shapes = listOf(shape, shape.copy(u = 0.3f)))).lines()[1])
    }

    // ---- Obstáculos móviles ----

    @Test
    fun `un tablon movil se mide lanzando en momentos distintos de su vaiven`() {
        val open = Difficulty.measure(level())
        val moving = level(planks = listOf(NRect(0.40f, 0.55f, 0.20f, 0.022f, NSway(travel = 0.20f, period = 240))))
        val swaying = Difficulty.measure(moving)

        assertEquals("la misma rejilla de tiros", open.shots, swaying.shots)
        assertEquals("siempre da lo mismo", swaying, Difficulty.measure(moving))
        assertTrue("el tablón estorba: ${swaying.wins} frente a ${open.wins}", swaying.wins < open.wins)

        // Un tablón que en su sitio tapa la pared casi de lado a lado y al apartarse abre un hueco.
        // Con un vaivén lento casi no se mueve mientras dura un tiro, así que medirlo debe
        // parecerse a la media de medirlo parado en cada punto de su recorrido. Si todos los tiros
        // salieran en el frame 0, saldría lo que con el tablón parado en su sitio: casi nada
        val period = Difficulty.LAUNCH_WINDOW
        val gate = level(planks = listOf(NRect(0.15f, 0.55f, 0.70f, 0.022f, NSway(travel = 0.25f, period = period))))
        val world = World.of(gate, Difficulty.REF_W, Difficulty.REF_H)
        val parked = (0 until 8).map { Difficulty.measure(world.at(it * period / 8)).wins }
        val measured = Difficulty.measure(gate).wins
        val message = "medido: $measured; parado en cada punto: $parked"
        assertTrue("el caso distingue: $message", parked[0] < parked.average() * 0.3)
        assertTrue(message, abs(measured - parked.average()) < parked.average() * 0.25)
    }

    @Test
    fun `los tiros de la medida salen repartidos por todo el minuto, siempre en los mismos frames`() {
        val frames = (0 until Difficulty.measure(level()).shots).map { Difficulty.launchFrame(it) }

        assertEquals(frames, (0 until frames.size).map { Difficulty.launchFrame(it) })
        assertTrue(frames.all { it in 0 until Difficulty.LAUNCH_WINDOW })
        // Para cualquier periodo de vaivén, caen por igual en las cuatro partes del ciclo
        for (period in LevelManager.MIN_SWAY_PERIOD..LevelManager.MAX_SWAY_PERIOD) {
            val quarters = frames.groupingBy { it % period * 4 / period }.eachCount()
            assertTrue("periodo $period: $quarters", (0..3).all { (quarters[it] ?: 0) in frames.size / 5..frames.size * 3 / 10 })
        }
        // Y sin compás: los tiros de una misma fuerza (uno de cada 21) no salen todos en el mismo punto
        val sameForce = frames.filterIndexed { i, _ -> i % 21 == 0 }
        for (period in listOf(185, 222, 259, 296)) {
            assertTrue("periodo $period", sameForce.map { it % period * 4 / period }.toSet().size == 4)
        }
    }

    @Test
    fun `el resumen cuenta los obstaculos moviles`() {
        val sway = NSway(0.08f, 240)
        val one = level(planks = listOf(NRect(0.3f, 0.55f, 0.2f, 0.022f, sway), NRect(0.5f, 0.62f, 0.2f, 0.022f)))
        assertEquals("2 tablones · 1 móvil", Difficulty.summary(one).lines()[1])

        val two = one.copy(slopes = listOf(NSlope(0.3f, 0.45f, 0.45f, 0.49f, 0.022f, sway)))
        assertEquals("2 tablones · 1 inclinado · 2 móviles", Difficulty.summary(two).lines()[1])

        val rounds = level().copy(
            pegs = listOf(NPeg(0.3f, 0.5f, 0.022f, sway), NPeg(0.7f, 0.5f, 0.022f)),
            bumpers = listOf(NBumper(0.5f, 0.55f, 0.035f, sway.copy(vertical = true))),
        )
        assertEquals("2 clavijas · 1 rebotador · 2 móviles", Difficulty.summary(rounds).lines()[1])

        val orbit = NOrbit(0.5f, 0.35f, 300)
        val guarded = level().copy(pegs = listOf(NPeg(0.66f, 0.35f, 0.022f, orbit = orbit), NPeg(0.3f, 0.6f, 0.022f)))
        assertEquals("2 clavijas · 1 móvil", Difficulty.summary(guarded).lines()[1])
    }

    @Test
    fun `el resumen cuenta tambien las figuras que se mueven o giran y el agujero movil`() {
        val sway = NSway(0.08f, 240)
        val shape = NShape(ShapeKind.entries.first(), 0.5f, 0.55f, LevelManager.MIN_SHAPE_R, 0f)
        val shapes = level().copy(shapes = listOf(shape.copy(sway = sway), shape.copy(u = 0.3f, spin = NSpin(240)), shape.copy(u = 0.7f)))
        assertEquals("3 figuras · 2 móviles", Difficulty.summary(shapes).lines()[1])

        val hole = level().copy(obstacles = listOf(NRect(0.5f, 0.62f, 0.2f, 0.022f)), holeSway = sway)
        assertEquals("1 tablón · 1 móvil", Difficulty.summary(hole).lines()[1])
    }

    @Test
    fun `una clavija en orbita alrededor del agujero lo hace mas dificil`() {
        val open = Difficulty.measure(level())
        val guarded = Difficulty.measure(level().copy(pegs = listOf(NPeg(0.66f, 0.35f, 0.022f, orbit = NOrbit(0.5f, 0.35f, 300)))))

        assertEquals(open.shots, guarded.shots)
        assertTrue("con guardián ${guarded.wins}, sin él ${open.wins}", guarded.wins < open.wins)
        assertTrue("pero se puede ganar", guarded.wins >= Difficulty.MIN_WINS)
    }
}

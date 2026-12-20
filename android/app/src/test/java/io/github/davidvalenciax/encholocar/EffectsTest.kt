package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Brillo de la bola, apuntado, chispas, estela y viento ([Effects]). */
class EffectsTest {
    private val center = Offset(300f, 400f)

    @Test
    fun `los segmentos del indicador se acortan progresivamente hasta la punta`() {
        val width = 8f
        val dashes = Effects.aimDashes(Offset.Zero, Offset(400f, 0f), width)
        val lengths = dashes.map { (it.end - it.start).getDistance() + width }

        assertTrue("varios segmentos", dashes.size >= 5)
        assertTrue("cada segmento es más corto", lengths.zipWithNext().all { (a, b) -> b < a })
        assertTrue("la punta es claramente más corta", lengths.last() < lengths.first() / 2f)
        assertTrue("las tapas caben en el segmento", lengths.all { it > width })
        val gaps = dashes.zipWithNext().map { (a, b) -> (b.start - a.end).getDistance() - width }
        assertTrue("las tapas no unen los segmentos", gaps.all { it > 0f })
        gaps.forEach { assertEquals("huecos uniformes", gaps.first(), it, 0.001f) }
    }

    @Test
    fun `las tapas redondas respetan el inicio y la punta en cualquier direccion`() {
        val width = 8f
        val directions = listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f),
            Offset(0.6f, 0.8f), Offset(-0.6f, -0.8f))
        for (direction in directions) {
            val end = center + direction * 400f
            val dashes = Effects.aimDashes(center, end, width)
            val first = dashes.first().start - direction * (width / 2f)
            val last = dashes.last().end + direction * (width / 2f)
            assertEquals(center.x, first.x, 0.001f)
            assertEquals(center.y, first.y, 0.001f)
            assertEquals(end.x, last.x, 0.001f)
            assertEquals(end.y, last.y, 0.001f)
            dashes.forEach { dash ->
                for (point in listOf(dash.start, dash.end)) {
                    val delta = point - center
                    assertEquals("segmentos alineados", 0f, delta.x * direction.y - delta.y * direction.x, 0.001f)
                    assertTrue("dentro del alcance", delta.getDistance() <= 400f)
                }
            }
        }
    }

    @Test
    fun `el indicador conserva su forma al escalar el recorrido y el grosor`() {
        val end = center + Offset(180f, -240f)
        val original = Effects.aimDashes(center, end, 8f)
        for (scale in listOf(0.5f, 2f, 3.5f)) {
            val scaled = Effects.aimDashes(center * scale, end * scale, 8f * scale)
            assertEquals(original.size, scaled.size)
            original.zip(scaled).forEach { (a, b) ->
                assertEquals(a.start.x * scale, b.start.x, 0.001f)
                assertEquals(a.start.y * scale, b.start.y, 0.001f)
                assertEquals(a.end.x * scale, b.end.x, 0.001f)
                assertEquals(a.end.y * scale, b.end.y, 0.001f)
            }
        }
    }

    @Test
    fun `un arrastre corto tiene un solo segmento y uno menor que el grosor no se pinta`() {
        assertTrue(Effects.aimDashes(center, center, 8f).isEmpty())
        assertTrue(Effects.aimDashes(center, center + Offset(7.9f, 0f), 8f).isEmpty())
        val minimum = Effects.aimDashes(center, center + Offset(8f, 0f), 8f).single()
        assertEquals("a tamaño mínimo solo quedan las tapas redondas", minimum.start, minimum.end)
        val short = Effects.aimDashes(center, center + Offset(16f, 0f), 8f).single()
        assertEquals(center + Offset(4f, 0f), short.start)
        assertEquals(center + Offset(12f, 0f), short.end)
    }

    @Test
    fun `el indicador no genera segmentos para grosores o posiciones invalidos`() {
        for (width in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertTrue(Effects.aimDashes(center, center + Offset(200f, 0f), width).isEmpty())
        }
        for (end in listOf(Offset(Float.NaN, 0f), Offset(0f, Float.POSITIVE_INFINITY))) {
            assertTrue(Effects.aimDashes(center, end, 8f).isEmpty())
            assertTrue(Effects.aimDashes(end, center, 8f).isEmpty())
        }
    }

    @Test
    fun `la bola solo lleva sombra mientras espera en la salida`() {
        val radius = 30f
        for (state in listOf(GameState.WAITING, GameState.AIMING)) {
            assertEquals("$state", Sprites.shadowOffset(radius), Effects.ballShadow(state, radius))
        }
        for (state in listOf(GameState.MOVING, GameState.LEVEL_CLEARED, GameState.GAME_OVER)) {
            assertEquals("$state", null, Effects.ballShadow(state, radius))
        }
        val offset = Effects.ballShadow(GameState.WAITING, radius)!!
        assertTrue("cae abajo a la derecha, como la de los obstáculos", offset.x > 0f && offset.y > 0f)
        assertTrue("asoma por debajo de la bola sin separarse", offset.getDistance() in radius * 0.1f..radius * 0.5f)
    }

    @Test
    fun `la base del brillo mantiene el radio y el amarillo originales de la bola`() {
        val base = Effects.BALL_SHADING.first()

        assertEquals(0f, base.offset.getDistance(), 0f)
        assertEquals(1f, base.radius, 0f)
        assertEquals(Color(0xFFF1C40F), base.color)
    }

    @Test
    fun `el brillo tiene circulos progresivamente mas pequenos y amarillos mas claros`() {
        val shades = Effects.BALL_SHADING

        assertTrue("varios tonos intermedios", shades.size >= 5)
        shades.forEach {
            assertTrue("radio positivo que no supera la bola", it.radius > 0f && it.radius <= 1f)
            assertEquals("color opaco", 1f, it.color.alpha, 0f)
        }
        shades.zipWithNext().forEach { (outer, inner) ->
            assertTrue("cada círculo es más pequeño", inner.radius < outer.radius)
            assertTrue("sube el rojo", inner.color.red > outer.color.red)
            assertTrue("sube el verde", inner.color.green > outer.color.green)
            assertTrue("sube el azul", inner.color.blue > outer.color.blue)
        }
        val highlight = shades.last()
        assertTrue("reflejo pequeño", highlight.radius in 0.1f..0.2f)
        assertTrue("arriba a la izquierda", highlight.offset.x < 0f && highlight.offset.y < 0f)
        assertEquals(Color(0xFFFFF4B0), highlight.color)
    }

    @Test
    fun `los circulos del brillo caben unos dentro de otros a cualquier escala`() {
        for (radius in listOf(1f, 12f, 35f, 140f)) {
            Effects.BALL_SHADING.zipWithNext().forEach { (outer, inner) ->
                val outerCenter = center + outer.offset * radius
                val innerCenter = center + inner.offset * radius
                assertTrue(
                    "un círculo sobresale al escalar a $radius",
                    (innerCenter - outerCenter).getDistance() + inner.radius * radius <= outer.radius * radius,
                )
            }
        }
    }

    @Test
    fun `una rafaga saca las chispas pedidas desde el centro, en todas direcciones`() {
        val sparks = Effects.burst(center, count = 60, speed = 20f, seed = 7)

        assertEquals(60, sparks.size)
        sparks.forEach {
            assertEquals(center, it.pos)
            assertEquals(1f, it.life, 0f)
            assertTrue("velocidad ${it.vel.getDistance()}", it.vel.getDistance() in 5.9f..20.01f)
            assertTrue(it.tint in 0 until Effects.TINTS)
        }
        assertTrue("hacia arriba y hacia abajo", sparks.any { it.vel.y < 0 } && sparks.any { it.vel.y > 0 })
        assertTrue("hacia los dos lados", sparks.any { it.vel.x < 0 } && sparks.any { it.vel.x > 0 })
        assertEquals("de todos los colores", Effects.TINTS, sparks.map { it.tint }.toSet().size)
    }

    @Test
    fun `la misma semilla da las mismas chispas y otra semilla, otras`() {
        assertEquals(Effects.burst(center, 20, 10f, seed = 3), Effects.burst(center, 20, 10f, seed = 3))
        assertNotEquals(Effects.burst(center, 20, 10f, seed = 3), Effects.burst(center, 20, 10f, seed = 4))
        assertTrue(Effects.burst(center, 0, 10f, seed = 3).isEmpty())
    }

    @Test
    fun `cada frame las chispas se mueven, caen y se apagan un poco`() {
        val spark = Spark(Offset(100f, 100f), Offset(4f, -6f), 1f, 2)

        val next = Effects.step(listOf(spark), gravity = 0.5f).single()

        assertEquals(Offset(104f, 94f), next.pos)
        assertEquals(Offset(4f, -5.5f), next.vel)
        assertEquals(1f - Effects.SPARK_FADE, next.life, 0.0001f)
        assertEquals(2, next.tint)
    }

    @Test
    fun `las chispas desaparecen al apagarse, en menos de un segundo`() {
        var sparks = Effects.burst(center, Effects.HOLE_SPARKS, 20f, seed = 1)
        var frames = 0
        while (sparks.isNotEmpty()) {
            sparks = Effects.step(sparks, 0.4f)
            frames++
            assertTrue("no se apagan nunca", frames < 1000)
        }
        assertTrue("duraron $frames frames", frames in 40..60)
        assertTrue(Effects.step(emptyList(), 0.4f).isEmpty())
    }

    @Test
    fun `la estela guarda solo las ultimas posiciones, la mas nueva al final`() {
        var trail = emptyList<Offset>()
        for (i in 1..30) trail = Effects.trail(trail, Offset(i.toFloat(), 0f))

        assertEquals(Effects.TRAIL_LENGTH, trail.size)
        assertEquals(Offset(30f, 0f), trail.last())
        assertEquals(Offset(30f - Effects.TRAIL_LENGTH + 1, 0f), trail.first())
        assertEquals(listOf(Offset(1f, 2f)), Effects.trail(emptyList(), Offset(1f, 2f)))
    }

    @Test
    fun `la fuerza del viento va de cero a cinco flechas y crece con el viento`() {
        assertEquals("sin viento", 0, Effects.windLevel(0f))
        assertEquals("un viento que el marcador no anuncia", 0, Effects.windLevel(0.004f))
        assertEquals("el más flojo que se anuncia ya enciende una", 1, Effects.windLevel(0.006f))
        assertEquals(1, Effects.windLevel(0.03f))
        assertEquals(3, Effects.windLevel(0.24f))
        assertEquals(Effects.WIND_LEVELS, Effects.windLevel(LevelManager.MAX_WIND))
        assertEquals("no pasa del máximo", Effects.WIND_LEVELS, Effects.windLevel(0.5f))

        val levels = (0..400).map { Effects.windLevel(it / 1000f) }
        assertEquals("nunca baja al subir el viento", levels.sorted(), levels)
        assertEquals("pasa por todas las fuerzas", (0..Effects.WIND_LEVELS).toList(), levels.distinct())
    }

    @Test
    fun `el viento hacia la izquierda tiene la misma fuerza que hacia la derecha`() {
        for (i in 0..400) assertEquals(Effects.windLevel(i / 1000f), Effects.windLevel(-i / 1000f))
    }

    @Test
    fun `las flechas se encienden desde el lado del que viene el viento`() {
        assertEquals(listOf(false, false, false, false, false), Effects.windArrows(0f))
        assertEquals(listOf(true, true, true, false, false), Effects.windArrows(0.24f))
        assertEquals(listOf(false, false, true, true, true), Effects.windArrows(-0.24f))
        assertEquals(listOf(true, false, false, false, false), Effects.windArrows(0.03f))
        assertEquals(listOf(false, false, false, false, true), Effects.windArrows(-0.03f))
        assertEquals(List(Effects.WIND_LEVELS) { true }, Effects.windArrows(-LevelManager.MAX_WIND))
    }

    @Test
    fun `el indicador se describe con su fuerza y su sentido, y sin viento no hay descripcion`() {
        assertEquals(null, Effects.windDescription(0f))
        assertEquals(null, Effects.windDescription(-0.004f))
        assertEquals("Viento de fuerza 3 de 5 hacia la derecha", Effects.windDescription(0.24f))
        assertEquals("Viento de fuerza 5 de 5 hacia la izquierda", Effects.windDescription(-0.40f))
    }

    @Test
    fun `sin viento no hay rafagas y con mas viento hay mas, mas largas y mas rapidas`() {
        assertTrue(Effects.gusts(0f, 0.3f).isEmpty())
        assertTrue(Effects.gusts(0.004f, 0.3f).isEmpty())

        val winds = listOf(0.09f, 0.15f, 0.24f, 0.32f, 0.40f)
        assertEquals(listOf(1, 2, 3, 4, 5), winds.map { Effects.windLevel(it) })
        assertEquals(listOf(2, 3, 4, 5, 6), winds.map { Effects.gusts(it, 0.3f).size })
        val lengths = winds.map { Effects.gusts(it, 0.3f).first().length }
        assertEquals("más largas", lengths.sorted(), lengths)
        assertEquals(5, lengths.distinct().size)
        val periods = winds.map { Effects.gustPeriodMillis(it) }
        assertEquals("ciclo más corto", periods.sortedDescending(), periods)
        assertEquals(5, periods.distinct().size)
        assertTrue("ni frenético ni parado: $periods", periods.all { it in 1500..6000 })
    }

    @Test
    fun `las rafagas avanzan hacia donde empuja el viento`() {
        for (wind in listOf(0.40f, -0.40f)) {
            val before = Effects.gusts(wind, 0.20f)
            val after = Effects.gusts(wind, 0.21f)
            before.zip(after).forEach { (a, b) ->
                assertEquals(wind > 0f, a.toRight)
                assertEquals("cada una sigue en su carril", a.v, b.v, 0f)
                // Las que acaban de salir por un lado vuelven a entrar por el otro
                val wrapped = kotlin.math.abs(b.u - a.u) > 0.5f
                if (!wrapped) assertTrue("de ${a.u} a ${b.u}", if (wind > 0f) b.u > a.u else b.u < a.u)
            }
            assertTrue(before.zip(after).count { (a, b) -> kotlin.math.abs(b.u - a.u) <= 0.5f } >= 4)
        }
    }

    @Test
    fun `las rafagas aparecen y se van sin salirse de la pantalla`() {
        for (wind in listOf(0.03f, 0.40f, -0.24f)) for (step in 0..200) {
            Effects.gusts(wind, step / 200f).forEach {
                assertTrue("alpha ${it.alpha}", it.alpha in 0f..0.81f)
                assertTrue("carril ${it.v}", it.v in 0.1f..0.9f)
                // Lo que se ve del trazo queda dentro de la pantalla, salvo las puntas
                if (it.alpha > 0.1f) {
                    val ends = listOf(alongWind(it, it.from), alongWind(it, it.to))
                    assertTrue("trazo fuera de la pantalla: $it", ends.all { x -> x in -0.1f..1.1f })
                }
            }
        }
        assertTrue("alguna se ve bien", (0..20).any { s -> Effects.gusts(0.40f, s / 20f).any { it.alpha > 0.7f } })
    }

    /**
     * Por dónde va el punto [t] del trazo de [gust] en el sentido del viento: 0 en el borde por el
     * que entra y 1 en el borde por el que sale.
     */
    private fun alongWind(gust: Gust, t: Float): Float =
        (gust.u + (if (gust.toRight) 1f else -1f) * t * gust.length).let { if (gust.toRight) it else 1f - it }

    @Test
    fun `las rafagas se trazan y se borran bien dentro de la pantalla, no en los bordes`() {
        for (wind in listOf(0.03f, 0.40f, -0.24f)) {
            var tracing = 0
            var erasing = 0
            for (step in 0..400) Effects.gusts(wind, step / 400f).forEach {
                if (it.from == 0f && it.to in 0.4f..0.6f) {
                    tracing++
                    assertTrue("se traza en el borde: $it", alongWind(it, it.to) in 0.2f..0.5f)
                    assertTrue("se traza sin verse: $it", it.alpha > 0.4f)
                }
                if (it.to == 1f && it.from in 0.4f..0.6f) {
                    erasing++
                    assertTrue("se borra en el borde: $it", alongWind(it, it.from) in 0.5f..0.8f)
                    assertTrue("se borra sin verse: $it", it.alpha > 0.4f)
                }
            }
            assertTrue("se las ve a medio trazar ($tracing) y a medio borrar ($erasing)", tracing > 5 && erasing > 5)
        }
    }

    @Test
    fun `el ciclo de las rafagas empalma consigo mismo`() {
        for (wind in listOf(0.03f, -0.40f)) {
            Effects.gusts(wind, 0f).zip(Effects.gusts(wind, 1f)).forEach { (a, b) ->
                assertEquals(a.u, b.u, 0.001f)
                assertEquals(a.alpha, b.alpha, 0.001f)
            }
        }
    }

    @Test
    fun `las rafagas van por carriles distintos y alternan todos los dibujos`() {
        val gusts = Effects.gusts(0.40f, 0.4f)
        val lanes = gusts.map { it.v }.sorted()
        assertTrue("carriles $lanes", lanes.zipWithNext().all { (a, b) -> b - a > 0.05f })
        assertEquals(GustShape.entries.toSet(), gusts.map { it.shape }.toSet())
        assertEquals("la más floja ya alterna dos", 2, Effects.gusts(0.03f, 0.4f).map { it.shape }.toSet().size)
    }

    @Test
    fun `las rafagas son solo ondas y rizos, sin bucles, y se van turnando`() {
        assertEquals(listOf("STREAK", "CURL"), GustShape.entries.map { it.name })
        for (wind in listOf(0.03f, 0.40f, -0.24f)) {
            val shapes = Effects.gusts(wind, 0.4f).map { it.shape }
            assertTrue("dos seguidas iguales: $shapes", shapes.zipWithNext().all { (a, b) -> a != b })
        }
    }

    @Test
    fun `cada rafaga se va trazando desde la cola y despues se borra por la cola`() {
        // La primera ráfaga da una vuelta por ciclo empezando en la fase 0
        val steps = (0..199).map { Effects.gusts(0.40f, it / 200f).first() } +
            Effects.gusts(0.40f, 0.9999f).first()
        steps.forEach { assertTrue("tramo de ${it.from} a ${it.to}", 0f <= it.from && it.from <= it.to && it.to <= 1f) }
        assertEquals("nunca se destraza", steps.map { it.to }.sorted(), steps.map { it.to })
        assertEquals("nunca se desborra", steps.map { it.from }.sorted(), steps.map { it.from })
        assertEquals("empieza sin nada trazado", 0f, steps.first().to, 0f)
        assertEquals("acaba borrada del todo", 1f, steps.last().from, 0.001f)
        assertTrue("se llega a ver casi entera", steps.any { it.to - it.from > 0.9f })
        assertTrue("se ve a medio trazar", steps.any { it.from == 0f && it.to in 0.2f..0.8f })
        assertTrue("se ve a medio borrar", steps.any { it.to == 1f && it.from in 0.2f..0.8f })
    }

    @Test
    fun `el trazo de una rafaga no se queda quieto mientras se ve`() {
        for (wind in listOf(0.03f, 0.40f, -0.24f)) {
            val frames = (0..400).map { Effects.gusts(wind, it / 400f) }
            var seen = 0
            frames.zipWithNext().forEach { (before, after) ->
                before.zip(after).forEach { (a, b) ->
                    // Las que acaban de terminar su vuelta empiezan otra: ahí no hay continuidad
                    val restarted = b.to < a.to
                    if (!restarted && a.alpha > 0.1f && b.alpha > 0.1f) {
                        seen++
                        val drawn = (b.to - a.to) + (b.from - a.from)
                        assertTrue("trazo parado de $a a $b", drawn > 0.001f)
                    }
                }
            }
            assertTrue(seen > 400)
        }
    }

    @Test
    fun `el dibujo de cada rafaga va de la cola en el origen hasta cerca de su largo`() {
        for (shape in GustShape.entries) {
            val line = Effects.gustLine(shape)
            assertEquals("$shape nace en el origen", 0f, line.first().getDistance(), 0f)
            assertTrue("$shape ocupa su largo: ${line.maxOf { it.x }}", line.maxOf { it.x } in 0.9f..1.001f)
            assertTrue("$shape no retrocede más allá de la cola", line.minOf { it.x } >= 0f)
            assertTrue("$shape no se sale de su carril", line.all { kotlin.math.abs(it.y) < 0.3f })
            val steps = line.zipWithNext { a, b -> (b - a).getDistance() }
            assertTrue("$shape sin saltos: ${steps.max()}", steps.max() < 0.05f)
        }
    }

    @Test
    fun `la onda no se cruza y el rizo da la vuelta`() {
        // Vueltas que da la dirección del trazo a lo largo del dibujo
        fun turns(shape: GustShape): Float {
            val angles = Effects.gustLine(shape).zipWithNext { a, b -> kotlin.math.atan2(b.y - a.y, b.x - a.x) }
            return angles.zipWithNext { a, b ->
                var d = b - a
                while (d > Math.PI) d -= 2 * Math.PI.toFloat()
                while (d < -Math.PI) d += 2 * Math.PI.toFloat()
                d
            }.sum() / (2 * Math.PI.toFloat())
        }
        assertEquals("la onda acaba mirando hacia donde empezó", 0f, turns(GustShape.STREAK), 0.05f)
        assertTrue("la onda siempre avanza", Effects.gustLine(GustShape.STREAK).zipWithNext().all { (a, b) -> b.x > a.x })
        // En pantalla la y crece hacia abajo: girar hacia arriba yendo a la derecha es negativo
        assertTrue("el rizo da más de una vuelta: ${turns(GustShape.CURL)}", turns(GustShape.CURL) < -1.3f)
        val curl = Effects.gustLine(GustShape.CURL)
        assertTrue("el rizo acaba vuelto hacia dentro", curl.last().x < curl.maxOf { it.x } - 0.05f)
    }

    @Test
    fun `el contorno de la rafaga es una cinta afilada en las dos puntas`() {
        val width = 0.06f
        for (shape in GustShape.entries) {
            val outline = Effects.gustOutline(shape, 0f, 1f, width)
            val half = outline.size / 2
            // Un lado de ida y el otro de vuelta: el punto i tiene enfrente al último menos i
            val widths = (0 until half).map { (outline[it] - outline[outline.lastIndex - it]).getDistance() }
            assertEquals("$shape nace en punta", 0f, widths.first(), 0.001f)
            assertEquals("$shape acaba en punta", 0f, widths.last(), 0.001f)
            assertEquals("$shape llega a su grosor", width, widths.max(), width * 0.02f)
            val thickest = widths.indexOf(widths.max())
            assertTrue("$shape engorda hacia la cabeza: $thickest de $half", thickest > half / 2)
            assertEquals("engorda sin altibajos", widths.take(thickest + 1).sorted(), widths.take(thickest + 1))
            assertEquals("y se afila igual", widths.drop(thickest).sortedDescending(), widths.drop(thickest))
            val line = Effects.gustLine(shape)
            assertEquals("la punta de la cola está en el eje", 0f, (outline.first() - line.first()).getDistance(), 0.001f)
            assertEquals("y la de la cabeza también", 0f, (outline[half - 1] - line.last()).getDistance(), 0.001f)
        }
    }

    @Test
    fun `el contorno solo cubre el tramo trazado`() {
        val whole = Effects.gustOutline(GustShape.STREAK, 0f, 1f, 0.06f)
        val firstHalf = Effects.gustOutline(GustShape.STREAK, 0f, 0.5f, 0.06f)
        val secondHalf = Effects.gustOutline(GustShape.STREAK, 0.5f, 1f, 0.06f)
        assertEquals("siempre con los mismos puntos", whole.size, firstHalf.size)
        assertTrue("la mitad de la cola no llega a la cabeza", firstHalf.maxOf { it.x } < 0.6f)
        assertEquals(0f, firstHalf.minOf { it.x }, 0.01f)
        assertTrue("la mitad de la cabeza no toca la cola", secondHalf.minOf { it.x } > 0.4f)
        assertEquals(1f, secondHalf.maxOf { it.x }, 0.01f)
        assertEquals("fuera de 0 a 1 se recorta", whole, Effects.gustOutline(GustShape.STREAK, -1f, 2f, 0.06f))
    }

    @Test
    fun `sin tramo que pintar no hay contorno`() {
        for (shape in GustShape.entries) {
            assertTrue(Effects.gustOutline(shape, 0f, 0f, 0.06f).isEmpty())
            assertTrue(Effects.gustOutline(shape, 1f, 1f, 0.06f).isEmpty())
            assertTrue("un tramo mínimo", Effects.gustOutline(shape, 0.5f, 0.51f, 0.06f).isEmpty())
            assertTrue("al revés", Effects.gustOutline(shape, 0.8f, 0.2f, 0.06f).isEmpty())
            assertTrue("sin grosor", Effects.gustOutline(shape, 0f, 1f, 0f).isEmpty())
        }
        // Lo que devuelve gusts en los extremos del ciclo tampoco pinta nada
        Effects.gusts(0.40f, 0f).first().let { assertTrue(Effects.gustOutline(it.shape, it.from, it.to, 0.06f).isEmpty()) }
    }

    @Test
    fun `los stages con viento usan varias fuerzas del indicador`() {
        val levels = (LevelManager.FIRST_WIND_STAGE..LevelManager.FIRST_WIND_STAGE + 40)
            .map { Effects.windLevel(LevelManager.levelFor(it).wind) }
        assertTrue("fuerzas $levels", levels.all { it in 1..Effects.WIND_LEVELS })
        assertTrue("fuerzas distintas: ${levels.toSet()}", levels.toSet().size >= 3)
    }
}

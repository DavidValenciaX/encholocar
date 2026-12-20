package io.github.davidvalenciax.encholocar

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El juego pinta los elementos del nivel ([drawLevel]): se dibuja un nivel con uno de cada tipo
 * sobre una "pared" azul y se mira el color de los píxeles donde la física dice que está cada cosa.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LevelDrawingTest {
    private val wall = Color(0xFF2040FF)
    private val level = LevelSpec(
        stage = 30, holeU = 0.30f, holeV = 0.25f, holeR = 0.07f,
        obstacles = listOf(NRect(0.55f, 0.60f, 0.30f, 0.03f)),
        slopes = listOf(NSlope(0.15f, 0.50f, 0.40f, 0.58f, 0.03f)),
        pegs = listOf(NPeg(0.70f, 0.20f, 0.03f)),
        bumpers = listOf(NBumper(0.75f, 0.40f, 0.04f)),
        portal = NPortal(0.20f, 0.66f, 0.85f, 0.30f, 0.045f),
        shapes = listOf(NShape(ShapeKind.PENTAGON, 0.50f, 0.42f, 0.06f, 0f)),
    )
    private val world = World.of(level, 540f, 960f)

    private fun solid(color: Int, size: Int = 32): ImageBitmap =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.asImageBitmap()

    private fun render(textures: AiBackground.Textures = AiBackground.Textures.NONE): Bitmap {
        val image = ImageBitmap(540, 960)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
            drawRect(wall)
            drawLevel(world, levelBrushes(textures, world.frame.width))
        }
        return image.asAndroidBitmap()
    }

    private fun Bitmap.at(p: Offset) = getPixel(p.x.toInt(), p.y.toInt())
    private fun red(c: Int) = c shr 16 and 0xFF
    private fun green(c: Int) = c shr 8 and 0xFF
    private fun blue(c: Int) = c and 0xFF
    private fun luma(c: Int) = 0.299f * red(c) + 0.587f * green(c) + 0.114f * blue(c)
    private fun isWall(c: Int) = red(c) < 60 && green(c) in 40..90 && blue(c) > 220
    /** Madera sin textura: tostada, con más rojo que verde y más verde que azul. */
    private fun isPlainWood(c: Int) = red(c) > 150 && red(c) > green(c) && green(c) > blue(c) && blue(c) > 80

    /** Pinta el indicador de tiro hacia arriba sobre un fondo liso y devuelve la imagen. */
    private fun renderAim(background: Color, start: Offset, end: Offset): Bitmap {
        val image = ImageBitmap(200, 400)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(200f, 400f)) {
            drawRect(background)
            drawAim(start, end)
        }
        return image.asAndroidBitmap()
    }

    @Test
    fun `el indicador de tiro se distingue sobre fondo blanco y sobre fondo negro`() {
        val start = Offset(100f, 350f)
        val end = Offset(100f, 50f)
        val dash = Effects.aimDashes(start, end, AIM_WIDTH).first()
        val middle = (dash.start + dash.end) / 2f
        // Justo fuera del trazo claro, dentro del borde
        val border = middle + Offset(AIM_WIDTH / 2 + AIM_BORDER / 2, 0f)
        val outside = middle + Offset(AIM_WIDTH / 2 + AIM_BORDER + 3f, 0f)

        val onWhite = renderAim(Color.White, start, end)
        assertTrue("trazo claro", luma(onWhite.at(middle)) > 220f)
        assertTrue("sobre blanco el borde oscuro lo delimita", luma(onWhite.at(border)) < 140f)
        assertTrue("fuera no se pinta nada", luma(onWhite.at(outside)) > 250f)

        val onBlack = renderAim(Color.Black, start, end)
        assertTrue("sobre negro el trazo sigue siendo claro", luma(onBlack.at(middle)) > 200f)
        assertTrue(luma(onBlack.at(outside)) < 5f)
    }

    @Test
    fun `el borde del indicador no cierra los huecos entre trazos`() {
        val start = Offset(100f, 350f)
        val end = Offset(100f, 50f)
        val dashes = Effects.aimDashes(start, end, AIM_WIDTH)
        assertTrue("hacen falta varios trazos", dashes.size >= 2)
        val gap = (dashes[0].end + dashes[1].start) / 2f

        assertTrue(luma(renderAim(Color.White, start, end).at(gap)) > 250f)
    }

    @Test
    fun `el agujero es negro y lleva su aro rojo alrededor`() {
        val image = render()

        assertTrue("centro del agujero oscuro", luma(image.at(world.hole)) < 40f)
        // A media altura del aro: entre el radio del agujero y HOLE_RING veces ese radio
        val onRing = world.hole + Offset(0f, -world.holeRadius * (1f + LevelManager.HOLE_RING) / 2)
        val ring = image.at(onRing)
        assertTrue("aro rojo", red(ring) > 150 && red(ring) > green(ring) * 2 && red(ring) > blue(ring) * 2)
        val outside = world.hole + Offset(0f, -world.holeRadius * LevelManager.HOLE_RING - 12f)
        assertTrue("fuera del aro sigue la pared", isWall(image.at(outside)))
    }

    @Test
    fun `cada obstaculo se pinta donde la fisica dice que esta`() {
        val image = render()

        assertTrue("tablón", isPlainWood(image.at(world.obstacles.single().center)))
        val slope = world.slopes.single()
        assertTrue("tablón inclinado", isPlainWood(image.at((slope.a + slope.b) / 2f)))
        assertTrue("punta del inclinado", isPlainWood(image.at(slope.a)))
        val shape = world.shapes.single()
        val centroid = shape.points.reduce { a, b -> a + b } / shape.points.size.toFloat()
        assertTrue("figura", isPlainWood(image.at(centroid)))
        // La clavija lleva brillo por encima, pero sigue siendo madera clara y no pared
        val peg = image.at(world.pegs.single().center + Offset(world.pegs.single().radius * 0.4f, 0f))
        assertTrue("clavija", red(peg) > 120 && red(peg) > blue(peg))
    }

    @Test
    fun `el rebotador es verde y los aros del portal azul y naranja, con la pared por dentro`() {
        val image = render()

        val bumper = world.bumpers.single()
        val b = image.at(bumper.center + Offset(bumper.radius * 0.8f, 0f))
        assertTrue("rebotador verde", green(b) > red(b) && green(b) > blue(b))

        val portal = world.portal!!
        val onA = image.at(portal.a + Offset(portal.radius * 0.85f, 0f))
        val onB = image.at(portal.b + Offset(portal.radius * 0.85f, 0f))
        assertTrue("aro azul", blue(onA) > red(onA) && blue(onA) > 150 && green(onA) > 90)
        assertTrue("aro naranja", red(onB) > 180 && red(onB) > blue(onB) * 2)
        assertTrue("por dentro del aro se ve la pared", isWall(image.at(portal.a)))
        assertTrue(isWall(image.at(portal.b)))
    }

    @Test
    fun `lo que no es un elemento sigue siendo fondo`() {
        val image = render()

        for (p in listOf(Offset(10f, 10f), Offset(530f, 950f), Offset(270f, 800f), Offset(270f, 60f))) {
            assertTrue("$p", isWall(image.at(p)))
        }
    }

    @Test
    fun `cada elemento proyecta sombra abajo a la derecha, sobre la pared`() {
        val image = render()
        val plank = world.obstacles.single()
        val shadow = Sprites.shadowOffset(world.ballRadius)

        // Justo bajo el canto inferior del tablón, dentro de lo que desplaza la sombra
        val below = image.at(Offset(plank.center.x, plank.bottom + shadow.y / 2))
        assertTrue("más oscuro que la pared", luma(below) < luma(wall.toArgbInt()) - 10f)
        assertTrue("pero no es el tablón", !isPlainWood(below))
        // Por encima del tablón no hay sombra
        assertTrue(isWall(image.at(Offset(plank.center.x, plank.top - shadow.y))))
    }

    private fun Color.toArgbInt() = (0xFF shl 24) or ((red * 255).toInt() shl 16) or ((green * 255).toInt() shl 8) or (blue * 255).toInt()

    @Test
    fun `con textura la madera se pinta con ella en todos los elementos de madera`() {
        val magenta = 0xFFFF00FF.toInt()
        val image = render(AiBackground.Textures(wood = solid(magenta)))

        fun isMagenta(c: Int) = red(c) > 200 && blue(c) > 200 && green(c) < 60
        assertTrue("tablón", isMagenta(image.at(world.obstacles.single().center)))
        val slope = world.slopes.single()
        assertTrue("tablón inclinado", isMagenta(image.at((slope.a + slope.b) / 2f)))
        val shape = world.shapes.single()
        assertTrue("figura", isMagenta(image.at(shape.points.reduce { a, b -> a + b } / shape.points.size.toFloat())))
        // El agujero sigue negro y la pared intacta
        assertTrue(luma(image.at(world.hole)) < 40f)
        assertTrue(isWall(image.at(Offset(270f, 800f))))
    }

    @Test
    fun `la goma y el metal se funden con el color del juego - el rebotador sigue verde y los aros con su color`() {
        val gray = 0xFFB0B0B0.toInt()
        val image = render(AiBackground.Textures(wood = solid(0xFF806040.toInt()), rubber = solid(gray), metal = solid(gray)))

        val bumper = world.bumpers.single()
        val b = image.at(bumper.center + Offset(bumper.radius * 0.8f, 0f))
        assertTrue("rebotador verde", green(b) > red(b) && green(b) > blue(b))
        val portal = world.portal!!
        val onA = image.at(portal.a + Offset(portal.radius * 0.85f, 0f))
        val onB = image.at(portal.b + Offset(portal.radius * 0.85f, 0f))
        assertTrue("aro azul", blue(onA) > red(onA) && blue(onA) > green(onA))
        assertTrue("aro naranja", red(onB) > green(onB) && green(onB) > blue(onB))
        // El aro del agujero sigue rojo aunque lleve la veta de la madera
        val ring = image.at(world.hole + Offset(0f, -world.holeRadius * (1f + LevelManager.HOLE_RING) / 2))
        assertTrue("aro rojo", red(ring) > green(ring) * 2 && red(ring) > blue(ring) * 2)
    }

    @Test
    fun `un nivel sin obstaculos solo pinta el agujero`() {
        val empty = World.of(level.copy(obstacles = emptyList(), slopes = emptyList(), pegs = emptyList(),
            bumpers = emptyList(), portal = null, shapes = emptyList()), 540f, 960f)
        val image = ImageBitmap(540, 960)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
            drawRect(wall)
            drawLevel(empty, levelBrushes(AiBackground.Textures.NONE, empty.frame.width))
        }
        val bitmap = image.asAndroidBitmap()

        assertTrue(luma(bitmap.at(empty.hole)) < 40f)
        assertTrue("donde estaba el tablón hay pared", isWall(bitmap.at(world.obstacles.single().center)))
        assertTrue(isWall(bitmap.at(world.bumpers.single().center)))
    }

    @Test
    fun `solo hay pincel para los materiales que tienen textura`() {
        val none = levelBrushes(AiBackground.Textures.NONE, 540f)
        Material.entries.forEach { assertNull("$it", none[it]) }

        val some = levelBrushes(AiBackground.Textures(wood = solid(0xFF806040.toInt())), 540f)
        assertNotNull(some[Material.WOOD])
        assertNull(some[Material.RUBBER])
        assertNull(some[Material.METAL])
        assertEquals(some.wood, some[Material.WOOD])
    }

    @Test
    fun `cada figura se pinta con todas sus esquinas, y la pared a la vista en los entrantes`() {
        for (kind in ShapeKind.entries) for (angle in listOf(0f, 30f)) {
            val spec = NShape(kind, 0.50f, 0.42f, 0.15f, angle)
            val notched = World.of(LevelSpec(30, 0.30f, 0.20f, 0.05f, emptyList(), shapes = listOf(spec)), 540f, 960f)
            val shape = notched.shapes.single()
            val image = ImageBitmap(540, 960)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
                drawRect(wall)
                drawLevel(notched, levelBrushes(AiBackground.Textures.NONE, notched.frame.width))
            }
            val bitmap = image.asAndroidBitmap()
            val pts = shape.points
            val center = pts.reduce { a, b -> a + b } / pts.size.toFloat()
            val what = "${kind.label} girada $angle°"
            fun unit(o: Offset) = o / o.getDistance()
            // El signo del área dice en qué sentido va el contorno: los vértices que giran en contra son entrantes
            val area = pts.indices.sumOf { i -> pts[i].let { a -> pts[(i + 1) % pts.size].let { b -> (a.x * b.y - a.y * b.x).toDouble() } } }

            assertTrue("$what: centro", isPlainWood(bitmap.at(center)))
            var notches = 0
            for (i in pts.indices) {
                val p = pts[i]
                val before = unit(pts[(i + pts.size - 1) % pts.size] - p)
                val after = unit(pts[(i + 1) % pts.size] - p)
                // La suma de las direcciones a los dos vecinos: en una esquina apunta hacia dentro; en un entrante, hacia fuera
                val between = unit(before + after)
                if ((before.x * after.y - before.y * after.x > 0) == (area > 0)) {
                    notches++
                    // Fondo de un entrante: madera hacia dentro, pared hacia fuera (más allá de la sombra)
                    assertTrue("$what: madera por dentro del entrante $i", isPlainWood(bitmap.at(p - between * 12f)))
                    assertTrue("$what: fuera del entrante $i no hay madera", !isPlainWood(bitmap.at(p + between * 22f)))
                } else {
                    assertTrue("$what: madera en la esquina $i", isPlainWood(bitmap.at(p + between * 14f)))
                    assertTrue("$what: más allá de la esquina $i no hay madera", !isPlainWood(bitmap.at(p - between * 20f)))
                }
            }
            // Por encima de la esquina más alta, donde no llega la sombra, pared limpia
            assertTrue("$what: pared por encima", isWall(bitmap.at(pts.minBy { it.y } - Offset(0f, 20f))))
            assertEquals("$what: entrantes", mapOf(ShapeKind.CROSS to 4, ShapeKind.STAR to 5, ShapeKind.ARROW to 2, ShapeKind.STAR4 to 4)[kind] ?: 0, notches)
        }
    }

    @Test
    fun `un obstaculo movil se pinta en el punto de su recorrido en el que esta`() {
        val moving = World.of(LevelSpec(
            stage = 30, holeU = 0.30f, holeV = 0.25f, holeR = 0.07f,
            obstacles = listOf(NRect(0.25f, 0.60f, 0.20f, 0.03f, NSway(travel = 0.25f, period = 200))),
            slopes = listOf(NSlope(0.50f, 0.40f, 0.60f, 0.44f, 0.03f, NSway(travel = 0.15f, period = 200))),
        ), 540f, 960f)
        fun renderAt(frame: Int): Bitmap {
            val image = ImageBitmap(540, 960)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
                drawRect(wall)
                drawLevel(moving.at(frame), levelBrushes(AiBackground.Textures.NONE, moving.frame.width))
            }
            return image.asAndroidBitmap()
        }
        val restPlank = moving.obstacles.single().center
        val restSlope = moving.slopes.single().let { (it.a + it.b) / 2f }
        val plankReach = moving.plankSways.single()!!.reach
        val slopeReach = moving.slopeSways.single()!!.reach

        val atRest = renderAt(0)
        assertTrue("tablón en su sitio", isPlainWood(atRest.at(restPlank)))
        assertTrue("inclinado en su sitio", isPlainWood(atRest.at(restSlope)))
        assertTrue(isWall(atRest.at(restPlank + plankReach)))

        // Un cuarto de periodo después, cada uno está en el extremo de su recorrido
        val away = renderAt(50)
        assertTrue("el tablón se ha ido a la derecha", isPlainWood(away.at(restPlank + plankReach)))
        assertTrue("y ha dejado libre su sitio", isWall(away.at(restPlank)))
        assertTrue("el inclinado ha bajado por su línea", isPlainWood(away.at(restSlope + slopeReach)))
        assertTrue(isWall(away.at(restSlope)))
        assertTrue("sin subir ni bajar el tablón", plankReach.y == 0f && slopeReach.x > 0f && slopeReach.y > 0f)
    }

    @Test
    fun `una clavija y un rebotador moviles se pintan en el punto de su recorrido en el que estan`() {
        val moving = World.of(LevelSpec(
            stage = 40, holeU = 0.30f, holeV = 0.25f, holeR = 0.07f, obstacles = emptyList(),
            pegs = listOf(NPeg(0.40f, 0.50f, 0.03f, NSway(travel = 0.25f, period = 200))),
            bumpers = listOf(NBumper(0.70f, 0.45f, 0.04f, NSway(travel = 0.20f, period = 200, vertical = true))),
        ), 540f, 960f)
        fun renderAt(frame: Int): Bitmap {
            val image = ImageBitmap(540, 960)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
                drawRect(wall)
                drawLevel(moving.at(frame), levelBrushes(AiBackground.Textures.NONE, moving.frame.width))
            }
            return image.asAndroidBitmap()
        }
        val peg = moving.pegs.single().center
        val bumper = moving.bumpers.single().center
        val pegReach = (moving.pegMotions.single() as Sway).reach
        val bumperReach = (moving.bumperMotions.single() as Sway).reach
        assertTrue("la clavija va de lado y el rebotador de arriba abajo",
            pegReach.x > 0f && pegReach.y == 0f && bumperReach.x == 0f && bumperReach.y > 0f)

        val atRest = renderAt(0)
        assertTrue(!isWall(atRest.at(peg)) && !isWall(atRest.at(bumper)))
        assertTrue(isWall(atRest.at(peg + pegReach)) && isWall(atRest.at(bumper + bumperReach)))

        val away = renderAt(50)
        assertTrue("la clavija se ha ido a la derecha", !isWall(away.at(peg + pegReach)) && isWall(away.at(peg)))
        assertTrue("el rebotador ha bajado", !isWall(away.at(bumper + bumperReach)) && isWall(away.at(bumper)))
        val green = away.at(bumper + bumperReach + Offset(moving.bumpers.single().radius * 0.8f, 0f))
        assertTrue("y sigue siendo verde", green(green) > red(green) && green(green) > blue(green))
    }

    @Test
    fun `un guardian en orbita se pinta en el punto de la vuelta en el que esta`() {
        val orbit = NOrbit(0.50f, 0.40f, period = 200)
        val guarded = World.of(LevelSpec(
            stage = 50, holeU = 0.50f, holeV = 0.40f, holeR = 0.06f, obstacles = emptyList(),
            pegs = listOf(NPeg(0.70f, 0.40f, 0.03f, orbit = orbit)),
        ), 540f, 960f)
        fun renderAt(frame: Int): Bitmap {
            val image = ImageBitmap(540, 960)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
                drawRect(wall)
                drawLevel(guarded.at(frame), levelBrushes(AiBackground.Textures.NONE, guarded.frame.width))
            }
            return image.asAndroidBitmap()
        }
        val radius = guarded.pegs.single().center.x - guarded.hole.x
        val right = guarded.hole + Offset(radius, 0f)
        val below = guarded.hole + Offset(0f, radius)
        val left = guarded.hole - Offset(radius, 0f)

        val start = renderAt(0)
        assertTrue(!isWall(start.at(right)) && isWall(start.at(below)) && isWall(start.at(left)))
        val quarter = renderAt(50)
        assertTrue("un cuarto de vuelta: debajo del agujero", isWall(quarter.at(right)) && !isWall(quarter.at(below)))
        val half = renderAt(100)
        assertTrue("media vuelta: al otro lado", isWall(half.at(below)) && !isWall(half.at(left)))
        assertTrue("el agujero sigue en su sitio", luma(half.at(guarded.hole)) < 40f)
    }

    @Test
    fun `una figura de goma se pinta verde como un rebotador, con y sin textura, y la de madera no`() {
        val rubberLevel = level.copy(shapes = listOf(
            NShape(ShapeKind.PENTAGON, 0.50f, 0.42f, 0.08f, 0f, rubber = true),
            NShape(ShapeKind.TRIANGLE, 0.45f, 0.70f, 0.08f, 0f),
        ))
        val rubberWorld = World.of(rubberLevel, 540f, 960f)
        val gray = 0xFFB0B0B0.toInt()
        for (textures in listOf(AiBackground.Textures.NONE, AiBackground.Textures(wood = null, rubber = solid(gray), metal = null))) {
            val image = ImageBitmap(540, 960)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
                drawRect(wall)
                drawLevel(rubberWorld, levelBrushes(textures, rubberWorld.frame.width))
            }
            val bitmap = image.asAndroidBitmap()
            val (goma, madera) = rubberWorld.shapes
            val c = goma.points.reduce { a, b -> a + b } / goma.points.size.toFloat()
            val g = bitmap.at(c)
            assertTrue("figura de goma verde: ${Integer.toHexString(g)}", green(g) > red(g) && green(g) > blue(g))
            assertTrue("no es madera", !isPlainWood(g))
            // Llega hasta sus vértices, y fuera se ve la pared
            val top = goma.points.minBy { it.y }
            val nearTop = bitmap.at(top + (c - top) * 0.15f)
            assertTrue("verde junto a la punta", green(nearTop) > red(nearTop) && green(nearTop) > blue(nearTop))
            assertTrue("pared por encima", isWall(bitmap.at(top - Offset(0f, 20f))))
            val m = madera.points.reduce { a, b -> a + b } / madera.points.size.toFloat()
            assertTrue("la otra sigue de madera", isPlainWood(bitmap.at(m)))
        }
    }

    @Test
    fun `una figura encogida conserva su centro y se acerca a el`() {
        val shape = Polygon(listOf(Offset(0f, 0f), Offset(100f, 0f), Offset(100f, 100f), Offset(0f, 100f)))
        val inset = insetPolygon(shape, 0.6f).points
        listOf(Offset(20f, 20f), Offset(80f, 20f), Offset(80f, 80f), Offset(20f, 80f)).zip(inset).forEach { (want, got) ->
            assertEquals(0f, (want - got).getDistance(), 0.001f)
        }
        assertTrue(insetPolygon(shape.copy(rubber = true), 0.5f).rubber)
    }

    @Test
    fun `una figura movil se pinta en el punto de su recorrido en el que esta`() {
        val moving = World.of(LevelSpec(
            stage = 140, holeU = 0.30f, holeV = 0.25f, holeR = 0.07f, obstacles = emptyList(),
            shapes = listOf(NShape(ShapeKind.HEXAGON, 0.40f, 0.50f, 0.06f, 0f, sway = NSway(travel = 0.25f, period = 200))),
        ), 540f, 960f)
        fun renderAt(frame: Int): Bitmap {
            val image = ImageBitmap(540, 960)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
                drawRect(wall)
                drawLevel(moving.at(frame), levelBrushes(AiBackground.Textures.NONE, moving.frame.width))
            }
            return image.asAndroidBitmap()
        }
        val shape = moving.shapes.single()
        val center = shape.points.reduce { a, b -> a + b } / shape.points.size.toFloat()
        val reach = (moving.shapeMotions.single() as Sway).reach

        val atRest = renderAt(0)
        assertTrue(isPlainWood(atRest.at(center)) && isWall(atRest.at(center + reach)))
        val away = renderAt(50)
        assertTrue("se ha ido a la derecha", isPlainWood(away.at(center + reach)) && isWall(away.at(center)))
    }

    @Test
    fun `un agujero movil se pinta donde esta, sobre su carril`() {
        val level = LevelSpec(150, 0.45f, 0.30f, 0.06f, emptyList(), holeSway = NSway(travel = 0.25f, period = 200))
        val moving = World.of(level, 540f, 960f)
        fun renderAt(world: World): Bitmap {
            val image = ImageBitmap(540, 960)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
                drawRect(wall)
                drawLevel(world, levelBrushes(AiBackground.Textures.NONE, world.frame.width))
            }
            return image.asAndroidBitmap()
        }
        val hole = moving.hole
        val reach = moving.holeMotion!!.reach
        val ring = moving.holeRadius * LevelManager.HOLE_RING

        val atRest = renderAt(moving.at(0))
        assertTrue("la boca, en su sitio", luma(atRest.at(hole)) < 40f)
        val away = renderAt(moving.at(50))
        assertTrue("la boca se ha ido a la derecha", luma(away.at(hole + reach)) < 40f)
        assertTrue("donde estaba queda el carril, oscuro y sin boca", !isWall(away.at(hole)) && luma(away.at(hole)) > luma(atRest.at(hole)))
        // Más allá del extremo del carril, la pared
        assertTrue(isWall(away.at(hole + reach + Offset(ring + 20f, 0f))))

        // Un agujero quieto no tiene carril
        val still = renderAt(World.of(level.copy(holeSway = null), 540f, 960f))
        assertTrue(isWall(still.at(hole + Offset(ring + 20f, 0f))))
    }

    @Test
    fun `un molinillo se pinta girado lo que toca, con su eje en el centro`() {
        val spinning = World.of(LevelSpec(
            stage = 160, holeU = 0.30f, holeV = 0.20f, holeR = 0.05f, obstacles = emptyList(),
            shapes = listOf(NShape(ShapeKind.RHOMBUS, 0.50f, 0.50f, 0.15f, 0f, spin = NSpin(200))),
        ), 540f, 960f)
        fun renderAt(frame: Int): Bitmap {
            val image = ImageBitmap(540, 960)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(540f, 960f)) {
                drawRect(wall)
                drawLevel(spinning.at(frame), levelBrushes(AiBackground.Textures.NONE, spinning.frame.width))
            }
            return image.asAndroidBitmap()
        }
        val pivot = spinning.shapes.single().pivot!!
        val reach = spinning.frame.width * 0.15f * 0.8f
        val up = Offset(0f, -reach)
        val side = Offset(reach, 0f)

        // El rombo es alto y estrecho: de pie ocupa arriba y no el lado, y tumbado al revés
        val upright = renderAt(0)
        assertTrue(isPlainWood(upright.at(pivot + up)) && isWall(upright.at(pivot + side)))
        val lying = renderAt(50)
        assertTrue("un cuarto de vuelta después, tumbado", isPlainWood(lying.at(pivot + side)) && isWall(lying.at(pivot + up)))
        assertTrue("el eje, oscuro en el centro", luma(upright.at(pivot + Offset(2f, 2f))) < 90f)
    }
}

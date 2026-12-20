package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate

/**
 * Pinceles con la textura de cada material, ya escalada a la pantalla. El que no tenga textura
 * (aún no generada, modo dev o fallo de los modelos) es null y el elemento se pinta en color liso.
 */
class LevelBrushes(val wood: Brush?, val rubber: Brush?, val metal: Brush?) {
    operator fun get(material: Material) = when (material) {
        Material.WOOD -> wood
        Material.RUBBER -> rubber
        Material.METAL -> metal
    }
}

/** [frameWidth] es el ancho del marco 9:16 del nivel: la textura se repite en proporción a él. */
fun levelBrushes(textures: AiBackground.Textures, frameWidth: Float): LevelBrushes {
    fun brush(image: ImageBitmap?): Brush? = image?.let {
        // En espejo: las texturas generadas no siempre casan en los bordes, y así no se ve la junta
        val shader = ImageShader(it, TileMode.Mirror, TileMode.Mirror)
        val scale = Sprites.textureScale(frameWidth, it.width)
        shader.setLocalMatrix(android.graphics.Matrix().apply { setScale(scale, scale) })
        ShaderBrush(shader)
    }
    return LevelBrushes(brush(textures.wood), brush(textures.rubber), brush(textures.metal))
}

/** Grosor en px de los trazos del indicador de tiro, sin contar el borde. */
const val AIM_WIDTH = 8f
/** Lo que sobresale el borde oscuro por cada lado del trazo. */
const val AIM_BORDER = 2.5f

/**
 * Indicador de tiro: trazos claros de [start] a [end] con un borde oscuro, para que se vean igual
 * sobre un fondo claro (un mostrador blanco) que sobre uno oscuro.
 */
fun DrawScope.drawAim(start: Offset, end: Offset) {
    val dashes = Effects.aimDashes(start, end, AIM_WIDTH)
    // Primero todos los bordes y después los trazos, para que ningún borde tape un trazo
    dashes.forEach {
        drawLine(Color.Black.copy(alpha = 0.6f), it.start, it.end, strokeWidth = AIM_WIDTH + AIM_BORDER * 2, cap = StrokeCap.Round)
    }
    dashes.forEach {
        drawLine(Color.White.copy(alpha = 0.9f), it.start, it.end, strokeWidth = AIM_WIDTH, cap = StrokeCap.Round)
    }
}

/** Contorno cerrado de una figura geométrica, para pintarla. */
fun polygonPath(polygon: Polygon) = Path().apply {
    polygon.points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
    close()
}

/** La figura encogida a [scale] de su tamaño alrededor del promedio de sus vértices (sirve para las convexas). */
fun insetPolygon(polygon: Polygon, scale: Float): Polygon {
    val c = polygon.points.reduce { acc, p -> acc + p } / polygon.points.size.toFloat()
    return polygon.copy(points = polygon.points.map { c + (it - c) * scale })
}

/**
 * Pinta todos los elementos del nivel sobre el fondo, cada uno exactamente donde lo ve la física:
 * el agujero con su aro, los tablones, los inclinados, las clavijas, las figuras (de madera o de
 * goma), los rebotadores
 * y los aros del portal. Cada uno con su textura, una sombra sobre la pared y algo de relieve.
 */
fun DrawScope.drawLevel(world: World, brushes: LevelBrushes) {
    val shadow = Sprites.shadowOffset(world.ballRadius)
    val shadowColor = Color.Black.copy(alpha = Sprites.SHADOW_ALPHA)
    val wood = brushes[Sprites.PLANK] ?: SolidColor(Color(Sprites.WOOD_COLOR))
    val edge = Color.Black.copy(alpha = 0.45f)
    val edgeWidth = (world.ballRadius * 0.06f).coerceAtLeast(1.5f)
    val shine = Color.White.copy(alpha = 0.28f)

    drawHole(world, brushes, edge, edgeWidth)

    world.obstacles.forEach { r ->
        val corner = CornerRadius(r.height * 0.18f)
        drawRoundRect(color = shadowColor, topLeft = r.topLeft + shadow, size = r.size, cornerRadius = corner)
        drawRoundRect(brush = wood, topLeft = r.topLeft, size = r.size, cornerRadius = corner)
        drawRoundRect(color = edge, topLeft = r.topLeft, size = r.size, cornerRadius = corner, style = Stroke(edgeWidth))
        // Canto de arriba iluminado
        drawLine(shine, Offset(r.left + r.height * 0.3f, r.top + edgeWidth),
            Offset(r.right - r.height * 0.3f, r.top + edgeWidth), strokeWidth = edgeWidth)
    }

    world.slopes.forEach { s ->
        val mid = (s.a + s.b) / 2f
        val size = Size(Sprites.slopeLength(s.a, s.b) + s.radius * 2, s.radius * 2)
        val topLeft = mid - Offset(size.width / 2, s.radius)
        val corner = CornerRadius(s.radius)
        drawLine(shadowColor, s.a + shadow, s.b + shadow, strokeWidth = s.radius * 2, cap = StrokeCap.Round)
        // Se gira el lienzo, no solo el contorno: así la veta de la madera sigue al tablón
        rotate(Sprites.slopeAngle(s.a, s.b), pivot = mid) {
            drawRoundRect(brush = wood, topLeft = topLeft, size = size, cornerRadius = corner)
            drawRoundRect(color = edge, topLeft = topLeft, size = size, cornerRadius = corner, style = Stroke(edgeWidth))
        }
    }

    world.pegs.forEach {
        drawCircle(shadowColor, it.radius, it.center + shadow)
        drawCircle(brush = wood, radius = it.radius, center = it.center)
        drawDome(it.center, it.radius)
        drawCircle(edge, it.radius, it.center, style = Stroke(edgeWidth))
    }

    world.shapes.forEach {
        val path = polygonPath(it)
        translate(shadow.x, shadow.y) { drawPath(path, shadowColor) }
        if (it.rubber) {
            // De goma: con el color y la textura de los rebotadores, y su aro claro por dentro
            drawPath(path, Color(Sprites.BUMPER_COLOR))
            brushes[Sprites.RUBBER_SHAPE]?.let { rubber -> drawPath(path, brush = rubber, alpha = 0.55f, blendMode = BlendMode.Multiply) }
            drawPath(polygonPath(insetPolygon(it, 0.6f)), Color(0xFF7CFC9A), style = Stroke(edgeWidth * 1.5f, join = StrokeJoin.Round))
        } else {
            drawPath(path, brush = wood)
        }
        drawPath(path, edge, style = Stroke(edgeWidth, join = StrokeJoin.Round))
        // Un molinillo lleva su eje a la vista: un remache de metal oscuro en el centro
        it.pivot?.let { pivot ->
            val hub = world.ballRadius * 0.4f
            drawCircle(Color(0xFF3A3A3A), hub, pivot)
            drawCircle(Color.White.copy(alpha = 0.5f), hub * 0.45f, pivot - Offset(hub * 0.2f, hub * 0.2f))
            drawCircle(edge, hub, pivot, style = Stroke(edgeWidth))
        }
    }

    world.bumpers.forEach {
        drawCircle(shadowColor, it.radius, it.center + shadow)
        drawCircle(Color(Sprites.BUMPER_COLOR), it.radius, it.center)
        brushes[Sprites.BUMPER]?.let { rubber ->
            drawCircle(brush = rubber, radius = it.radius, center = it.center, alpha = 0.55f, blendMode = BlendMode.Multiply)
        }
        drawDome(it.center, it.radius)
        drawCircle(Color(0xFF7CFC9A), it.radius * 0.6f, it.center, style = Stroke(edgeWidth * 1.5f))
        drawCircle(edge, it.radius, it.center, style = Stroke(edgeWidth))
    }

    world.portal?.let {
        drawHoop(it.a, it.radius, Color(Sprites.PORTAL_COLOR_A), brushes[Sprites.HOOP], shadow, shadowColor)
        drawHoop(it.b, it.radius, Color(Sprites.PORTAL_COLOR_B), brushes[Sprites.HOOP], shadow, shadowColor)
    }
}

/** El aro pintado en la pared y la boca del agujero, con el canto del tablero a la vista. */
private fun DrawScope.drawHole(world: World, brushes: LevelBrushes, edge: Color, edgeWidth: Float) {
    val c = world.hole
    val r = world.holeRadius
    val ringRadius = r * LevelManager.HOLE_RING
    // Un agujero móvil va por un carril: una ranura oscura en la pared, de punta a punta del recorrido
    world.holeTrack?.let { (a, b) ->
        drawLine(Color.Black.copy(alpha = 0.5f), a, b, strokeWidth = ringRadius * 0.5f, cap = StrokeCap.Round)
        drawLine(edge, a, b, strokeWidth = ringRadius * 0.12f, cap = StrokeCap.Round)
    }
    drawCircle(Color(Sprites.RING_COLOR), ringRadius, c)
    brushes[Sprites.RING]?.let {
        drawCircle(brush = it, radius = ringRadius, center = c, alpha = 0.5f, blendMode = BlendMode.Multiply)
    }
    drawCircle(edge, ringRadius, c, style = Stroke(edgeWidth))

    drawCircle(Color(0xFF050505), r, c)
    // Canto del tablero: a oscuras arriba a la izquierda, iluminado abajo a la derecha
    drawCircle(
        brush = Brush.linearGradient(listOf(Color.Black, Color(0xFF6B5238)), start = c - Offset(r, r), end = c + Offset(r, r)),
        radius = r * 0.93f, center = c, style = Stroke(r * 0.14f),
    )
    // Dentro está oscuro: solo se adivina algo hacia el borde iluminado
    drawCircle(
        brush = Brush.radialGradient(listOf(Color.Black, Color.Black.copy(alpha = 0.55f)),
            center = c - Offset(r * 0.25f, r * 0.25f), radius = r * 1.2f),
        radius = r * 0.86f, center = c,
    )
}

/** Relieve de media esfera: brillo arriba a la izquierda y sombra en el borde contrario. */
private fun DrawScope.drawDome(center: Offset, radius: Float) {
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color.White.copy(alpha = 0.45f),
            0.55f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.35f),
            center = center - Offset(radius * 0.3f, radius * 0.3f), radius = radius * 1.35f,
        ),
        radius = radius, center = center,
    )
}

/** Aro del portal: metal teñido de su color, con la pared a la vista por dentro. */
private fun DrawScope.drawHoop(center: Offset, radius: Float, color: Color, metal: Brush?, shadow: Offset, shadowColor: Color) {
    val ring = radius * 0.85f
    val width = radius * 0.3f
    drawCircle(shadowColor, ring, center + shadow, style = Stroke(width))
    drawCircle(color, ring, center, style = Stroke(width))
    metal?.let {
        drawCircle(brush = it, radius = ring, center = center, alpha = 0.55f, style = Stroke(width), blendMode = BlendMode.Multiply)
    }
    drawCircle(Color.White.copy(alpha = 0.5f), ring - width * 0.2f, center, style = Stroke(width * 0.15f))
}

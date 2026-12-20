package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/** Materiales de los elementos del nivel. Cada uno tiene una textura generada con IA. */
enum class Material { WOOD, RUBBER, METAL }

/**
 * Cómo se pintan los elementos del nivel (agujero, tablones, clavijas, figuras, rebotadores y
 * aros). Los dibuja el juego, no el modelo de imagen: así lo que se ve es exactamente lo que
 * choca con la bola. La IA solo aporta el fondo y la textura de cada material.
 * Sin dependencias de Android, para poder probarlo.
 */
object Sprites {
    /** Colores base: los que se ven sin textura, y sobre los que se funde la textura. */
    const val WOOD_COLOR = 0xFFD2B48C.toInt()
    const val BUMPER_COLOR = 0xFF2E9E4F.toInt()
    const val PORTAL_COLOR_A = 0xFF2F7FE0.toInt()
    const val PORTAL_COLOR_B = 0xFFF08A1C.toInt()
    const val RING_COLOR = 0xFFC83C32.toInt()

    const val SHADOW_ALPHA = 0.38f

    /**
     * La madera cambia con el puesto de cada stage (cada tipo de puesto tiene la suya); la goma
     * y el metal son los mismos en todo el juego, porque el juego les da su color.
     */
    fun variant(material: Material, stage: Int): Int =
        if (material == Material.WOOD) BackgroundPrompts.boothIndex(stage) else 0

    /** Archivo de caché de una textura: las de madera se comparten entre stages del mismo puesto. */
    fun cacheName(material: Material, stage: Int) =
        "${material.name.lowercase()}_${variant(material, stage)}.img"

    /** Nombre del material en la pantalla de administración. */
    fun label(material: Material) = when (material) {
        Material.WOOD -> "madera"
        Material.RUBBER -> "goma"
        Material.METAL -> "metal"
    }

    /** Qué elementos del nivel se pintan con cada material. */
    fun usage(material: Material) = when (material) {
        Material.WOOD -> "Tablones, inclinados, clavijas, figuras y aro del agujero"
        Material.RUBBER -> "Rebotadores y figuras de goma"
        Material.METAL -> "Aros del portal"
    }

    /** Qué material lleva cada tipo de elemento. */
    val PLANK = Material.WOOD
    val PEG = Material.WOOD
    val SHAPE = Material.WOOD
    val RING = Material.WOOD
    val BUMPER = Material.RUBBER
    val RUBBER_SHAPE = Material.RUBBER
    val HOOP = Material.METAL

    /** La luz viene de arriba a la izquierda: la sombra cae abajo a la derecha, según la bola. */
    fun shadowOffset(ballRadius: Float) = Offset(ballRadius * 0.16f, ballRadius * 0.26f)

    /** Lado, en píxeles de pantalla, de una repetición de la textura: el 30 % del ancho del marco. */
    fun tileSize(frameWidth: Float) = frameWidth * 0.30f

    /** Escala que hay que dar a una textura de [texturePx] de lado para que mida [tileSize]. */
    fun textureScale(frameWidth: Float, texturePx: Int) = tileSize(frameWidth) / texturePx.coerceAtLeast(1)

    /** Ángulo en grados de un tablón inclinado, para girar la veta de la madera con él. */
    fun slopeAngle(a: Offset, b: Offset) = (atan2(b.y - a.y, b.x - a.x) * 180 / PI).toFloat()

    /** Largo de un tablón inclinado entre sus dos puntas (sin los extremos redondos). */
    fun slopeLength(a: Offset, b: Offset) = hypot(b.x - a.x, b.y - a.y)
}

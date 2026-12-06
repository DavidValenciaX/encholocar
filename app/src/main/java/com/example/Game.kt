package com.example

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.hypot
import kotlin.random.Random

/*
 * Lógica del juego sin dependencias de Android, para poder probarla en tests JVM.
 *
 * El nivel se define en coordenadas normalizadas de un "marco" 9:16, el mismo formato que la
 * imagen de fondo: u = x / ancho, v = y / alto, ambos en 0..1. Así el agujero cae siempre en el
 * mismo punto del dibujo, sea cual sea la pantalla.
 */

/** Rectángulo en coordenadas normalizadas del marco. */
data class NRect(val u: Float, val v: Float, val w: Float, val h: Float)

/** Nivel fijo de un stage. [holeR] es el radio del agujero como fracción del ancho del marco. */
data class LevelSpec(
    val stage: Int,
    val holeU: Float,
    val holeV: Float,
    val holeR: Float,
    val obstacles: List<NRect>,
)

object LevelManager {
    /**
     * Versión del algoritmo de niveles. Subirla si cambia [levelFor]: los fondos ya generados se
     * pintaron para la disposición anterior y dejarían de coincidir (ver AiBackground).
     */
    const val LAYOUT_VERSION = 3

    /** Altura (v) del borde del mostrador; la bola sale de encima de él. */
    const val COUNTER_V = 0.70f
    const val START_U = 0.5f
    const val START_V = 0.86f

    /** Separación vertical mínima (v) entre dos tablones que coinciden en horizontal. */
    const val MIN_PLANK_GAP = 0.005f
    private const val MAX_LAYOUT_TRIES = 50

    /**
     * Siempre devuelve el mismo nivel para el mismo stage (semilla = stage).
     * Si la disposición que sale tiene elementos solapados se descarta y se genera otra, también
     * de forma determinista. El primer intento usa la semilla de siempre, así que los niveles
     * que ya eran válidos no cambian.
     */
    fun levelFor(stage: Int): LevelSpec {
        var level = generate(stage, 0)
        var tries = 1
        while (hasOverlaps(level) && tries < MAX_LAYOUT_TRIES) level = generate(stage, tries++)
        // Prácticamente imposible (cada intento falla ~2 % de las veces); por si acaso, sin el 2.º tablón
        return if (hasOverlaps(level)) level.copy(obstacles = level.obstacles.take(1)) else level
    }

    /** ¿Hay tablones encimados o casi pegados (se verían como uno solo)? */
    fun hasOverlaps(level: LevelSpec): Boolean {
        val planks = level.obstacles
        for (i in planks.indices) for (j in i + 1 until planks.size) {
            val (a, b) = if (planks[i].v <= planks[j].v) planks[i] to planks[j] else planks[j] to planks[i]
            val horizontal = a.u < b.u + b.w && b.u < a.u + a.w
            if (horizontal && b.v - (a.v + a.h) < MIN_PLANK_GAP) return true
        }
        return false
    }

    private fun generate(stage: Int, attempt: Int): LevelSpec {
        val rnd = Random(stage * 7919 + LAYOUT_VERSION + attempt * 1_000_003)
        fun range(a: Float, b: Float) = a + rnd.nextFloat() * (b - a)

        // u en 0.25..0.75 para que se vea también en pantallas estrechas (que recortan los lados)
        val holeU = range(0.25f, 0.75f)
        val holeV = range(0.22f, 0.42f)
        val holeR = (0.085f - 0.002f * (stage - 1)).coerceAtLeast(0.06f)

        val obstacles = mutableListOf<NRect>()
        // Tablones entre el objetivo y el mostrador; u en 0.12..0.88: las pantallas 20:9 recortan ~10 % por lado
        if (stage >= 2) {
            val w = range(0.22f, 0.32f)
            obstacles += NRect(range(0.12f, 0.88f - w), range(holeV + 0.12f, 0.55f), w, 0.022f)
        }
        if (stage >= 4) {
            val w = range(0.18f, 0.26f)
            obstacles += NRect(range(0.12f, 0.88f - w), range(0.56f, 0.64f), w, 0.022f)
        }
        return LevelSpec(stage, holeU, holeV, holeR, obstacles)
    }
}

/**
 * Nivel colocado en una pantalla concreta, en píxeles. El marco 9:16 cubre la pantalla
 * recortando lo que sobre (center crop), igual que se dibuja la imagen de fondo.
 */
data class World(
    val screenW: Float,
    val screenH: Float,
    val frame: Rect,
    val hole: Offset,
    val holeRadius: Float,
    val ballRadius: Float,
    val start: Offset,
    val obstacles: List<Rect>,
    val gravity: Float,
    val maxLaunchSpeed: Float,
) {
    companion object {
        const val FRAME_ASPECT = 9f / 16f

        fun of(level: LevelSpec, screenW: Float, screenH: Float): World {
            val frameW: Float
            val frameH: Float
            if (screenW / screenH > FRAME_ASPECT) {
                frameW = screenW; frameH = screenW / FRAME_ASPECT
            } else {
                frameH = screenH; frameW = screenH * FRAME_ASPECT
            }
            val frame = Rect(Offset((screenW - frameW) / 2, (screenH - frameH) / 2),
                Size(frameW, frameH))
            fun at(u: Float, v: Float) = Offset(frame.left + u * frameW, frame.top + v * frameH)
            // Las constantes físicas se pensaron para un marco de 2400 px de alto
            val unit = frameH / 2400f
            return World(
                screenW = screenW,
                screenH = screenH,
                frame = frame,
                hole = at(level.holeU, level.holeV),
                holeRadius = level.holeR * frameW,
                ballRadius = 35f * unit,
                start = at(LevelManager.START_U, LevelManager.START_V),
                obstacles = level.obstacles.map {
                    Rect(at(it.u, it.v), at(it.u + it.w, it.v + it.h))
                },
                gravity = 0.4f * unit,
                maxLaunchSpeed = 55f * unit,
            )
        }
    }
}

enum class ShotResult { FLYING, HOLED, FELL }

data class Ball(val pos: Offset, val vel: Offset)

object Physics {
    /** Velocidad (px/frame) por cada px de arrastre del tirachinas. */
    const val DRAG_TO_VELOCITY = 0.15f

    /** Velocidad de salida al soltar el tirachinas, limitada a [World.maxLaunchSpeed]. */
    fun launchVelocity(world: World, dragStart: Offset, dragEnd: Offset): Offset {
        val v = (dragStart - dragEnd) * DRAG_TO_VELOCITY
        val speed = v.getDistance()
        return if (speed > world.maxLaunchSpeed) v * (world.maxLaunchSpeed / speed) else v
    }

    /** Avanza un frame (~16 ms). El juego y los tests usan exactamente esta función. */
    fun step(world: World, ball: Ball): Pair<Ball, ShotResult> {
        var pos = ball.pos + ball.vel
        var vel = ball.vel + Offset(0f, world.gravity)
        val r = world.ballRadius

        // Paredes laterales
        if (pos.x - r < 0) {
            pos = pos.copy(x = r); vel = vel.copy(x = -vel.x * 0.7f)
        } else if (pos.x + r > world.screenW) {
            pos = pos.copy(x = world.screenW - r); vel = vel.copy(x = -vel.x * 0.7f)
        }

        if (pos.y > world.screenH) return Ball(pos, vel) to ShotResult.FELL

        if (hypot(pos.x - world.hole.x, pos.y - world.hole.y) < world.holeRadius) {
            return Ball(pos, vel) to ShotResult.HOLED
        }

        // Obstáculos (simplificado: rebote vertical)
        for (obs in world.obstacles) {
            if (pos.x > obs.left && pos.x < obs.right && pos.y + r > obs.top && pos.y - r < obs.bottom) {
                vel = vel.copy(y = -vel.y * 0.8f)
                pos = pos.copy(y = if (vel.y < 0) obs.top - r else obs.bottom + r)
            }
        }
        return Ball(pos, vel) to ShotResult.FLYING
    }

    /** Simula un lanzamiento completo desde la salida. */
    fun simulate(world: World, launchVel: Offset, maxFrames: Int = 1500): ShotResult {
        var ball = Ball(world.start, launchVel)
        repeat(maxFrames) {
            val (next, result) = step(world, ball)
            if (result != ShotResult.FLYING) return result
            ball = next
        }
        return ShotResult.FELL
    }
}

/**
 * Comprueba si el fondo generado tiene el agujero donde dice el nivel: la boca del agujero es
 * oscura, así que se mide qué parte del interior del objetivo es casi negra. En pruebas reales,
 * las imágenes correctas dan ~100 % y una con el agujero desplazado dio 59 %.
 */
object HoleCheck {
    const val MIN_DARK_FRACTION = 0.85f
    private const val DARK_LUMA = 60f
    /** Solo el centro del agujero (60 % del radio): el borde puede tener sombras o el aro. */
    private const val INNER_RADIUS = 0.6f

    /** [pixels] en ARGB (como Bitmap.getPixels), imagen de [w]x[h] que ocupa el marco 9:16. */
    fun darkFraction(pixels: IntArray, w: Int, h: Int, level: LevelSpec): Float {
        val cx = level.holeU * w
        val cy = level.holeV * h
        val r = level.holeR * w * INNER_RADIUS
        var total = 0
        var dark = 0
        for (y in (cy - r).toInt()..(cy + r).toInt()) {
            if (y !in 0 until h) continue
            for (x in (cx - r).toInt()..(cx + r).toInt()) {
                if (x !in 0 until w) continue
                val dx = x - cx
                val dy = y - cy
                if (dx * dx + dy * dy > r * r) continue
                val p = pixels[y * w + x]
                val luma = 0.299f * (p shr 16 and 0xFF) + 0.587f * (p shr 8 and 0xFF) + 0.114f * (p and 0xFF)
                total++
                if (luma < DARK_LUMA) dark++
            }
        }
        return if (total == 0) 0f else dark.toFloat() / total
    }
}

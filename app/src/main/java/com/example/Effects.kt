package com.example

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Una chispa de celebración. [life] va de 1 (recién salida) a 0 (apagada); [tint] elige su color. */
data class Spark(val pos: Offset, val vel: Offset, val life: Float, val tint: Int)

/**
 * Una ráfaga de viento, en fracciones de la pantalla: su cola está en ([u], [v]) y se extiende
 * [length] (fracción del ancho) hacia donde sopla. [alpha] es lo que se ve (0 nada) y [curl]
 * dice si acaba en rizo.
 */
data class Gust(val u: Float, val v: Float, val length: Float, val toRight: Boolean, val alpha: Float, val curl: Boolean)

/** Círculo del brillo de la bola: desplazamiento y radio en fracciones del radio de la bola. */
data class BallShade(val offset: Offset, val radius: Float, val color: Color)

/** Eje de un segmento del indicador de apuntado; se pinta con tapas redondas. */
data class AimDash(val start: Offset, val end: Offset)

/**
 * Efectos visuales del juego: no cambian nada de la partida. Son lógica pura (sin Android) para
 * poder probarlos; `MainActivity` solo los pinta.
 */
object Effects {
    /**
     * Círculos vectoriales de fuera hacia dentro: el amarillo original se aclara hasta un pequeño
     * reflejo arriba a la izquierda. Cada círculo cabe en el anterior, sin ampliar la silueta.
     * Se preparan una sola vez; al pintar solo se escalan y trasladan con la bola.
     */
    val BALL_SHADING = listOf(
        Color(0xFFF1C40F), Color(0xFFF3CB25), Color(0xFFF5D23B), Color(0xFFF7D951),
        Color(0xFFF9DF68), Color(0xFFFBE67E), Color(0xFFFDED97), Color(0xFFFFF4B0),
    ).mapIndexed { i, color ->
        BallShade(Offset(-0.04f * i, -0.045f * i), 1f - 0.12f * i, color)
    }

    /**
     * Segmentos cada vez más cortos desde [start] hasta [end], separados por huecos iguales.
     * Se descuenta media anchura en cada extremo para que las tapas redondas respeten el alcance
     * del indicador y no invadan los huecos. Los arrastres menores que [strokeWidth] no se pintan.
     */
    fun aimDashes(start: Offset, end: Offset, strokeWidth: Float): List<AimDash> {
        val vector = end - start
        val length = vector.getDistance()
        if (!length.isFinite() || !strokeWidth.isFinite() || strokeWidth <= 0f || length < strokeWidth) {
            return emptyList()
        }
        val direction = vector / length
        val longest = strokeWidth * 4f
        val shortest = strokeWidth * 1.5f
        val average = (longest + shortest) / 2f
        val gap = strokeWidth * 2f
        val count = ((length + gap) / (average + gap)).toInt().coerceAtLeast(1)
        val scale = (length - gap * (count - 1)) / (average * count)
        var distance = 0f
        return List(count) { i ->
            val progress = if (count == 1) 0.5f else i / (count - 1f)
            val dashLength = (longest + (shortest - longest) * progress) * scale
            val dash = AimDash(
                start + direction * (distance + strokeWidth / 2f),
                start + direction * (distance + dashLength - strokeWidth / 2f),
            )
            distance += dashLength + gap
            dash
        }
    }

    /** Chispas al encholocar y al rebotar. */
    const val HOLE_SPARKS = 60
    const val BOUNCE_SPARKS = 6

    /** Vida que pierde una chispa en cada frame: dura unos 45 frames (0.75 s). */
    const val SPARK_FADE = 1f / 45f

    /** Puntos de la estela que deja la bola. */
    const val TRAIL_LENGTH = 14

    /** Colores entre los que se reparten las chispas. */
    const val TINTS = 5

    /**
     * [count] chispas que salen de [center] en todas direcciones, con velocidad de hasta [speed]
     * px/frame. La misma [seed] da siempre las mismas chispas.
     */
    fun burst(center: Offset, count: Int, speed: Float, seed: Int): List<Spark> {
        val rnd = Random(seed)
        return List(count) { i ->
            val angle = rnd.nextFloat() * 2 * PI.toFloat()
            val v = speed * (0.3f + 0.7f * rnd.nextFloat())
            Spark(center, Offset(cos(angle) * v, sin(angle) * v), 1f, i % TINTS)
        }
    }

    /** Avanza las chispas un frame: se mueven, caen con [gravity] y se van apagando. */
    fun step(sparks: List<Spark>, gravity: Float): List<Spark> = sparks.mapNotNull {
        val life = it.life - SPARK_FADE
        if (life <= 0f) null else Spark(it.pos + it.vel, it.vel + Offset(0f, gravity), life, it.tint)
    }

    /** Estela de la bola con su nueva posición al final; solo guarda las últimas [TRAIL_LENGTH]. */
    fun trail(trail: List<Offset>, pos: Offset): List<Offset> = (trail + pos).takeLast(TRAIL_LENGTH)

    /** Flechas del indicador de viento: con el viento más fuerte se encienden todas. */
    const val WIND_LEVELS = 5

    /**
     * Fuerza del viento en una escala de 0 (no sopla) a [WIND_LEVELS] (el más fuerte posible,
     * [LevelManager.MAX_WIND]). Todo viento que se anuncia en el marcador enciende al menos una flecha.
     */
    fun windLevel(wind: Float): Int =
        if (windLabel(wind) == null) 0
        else (abs(wind) / LevelManager.MAX_WIND * WIND_LEVELS).roundToInt().coerceIn(1, WIND_LEVELS)

    /**
     * Flechas del indicador de izquierda a derecha en pantalla: true las encendidas. Se encienden
     * empezando por el lado del que viene el viento, así que crecen hacia donde empuja.
     */
    fun windArrows(wind: Float): List<Boolean> {
        val lit = List(WIND_LEVELS) { it < windLevel(wind) }
        return if (wind < 0f) lit.reversed() else lit
    }

    /**
     * Ráfagas de viento que cruzan la pantalla hacia donde empuja. Con [phase] de 0 a 1 se recorre
     * un ciclo completo de la animación, que empalma consigo mismo: la fase 1 se ve igual que la 0.
     *
     * Cuanto más fuerte es el viento, más ráfagas hay y más largas y marcadas son; además el ciclo
     * dura menos ([gustPeriodMillis]), así que van más rápido. Sin viento no hay ninguna.
     */
    fun gusts(wind: Float, phase: Float): List<Gust> {
        val level = windLevel(wind)
        if (level == 0) return emptyList()
        val length = 0.16f + 0.03f * level
        val strength = 0.3f + 0.1f * level
        return List(level + 1) { i ->
            // Cada ráfaga va siempre por su carril, repartidos sin que queden alineados
            val v = 0.1f + 0.8f * fract(0.13f + i * 0.618034f)
            // Unas dan una vuelta por ciclo y otras dos, y salen desfasadas entre sí
            val progress = fract(phase * (1 + i % 2) + i * 0.37f)
            // De fuera de la pantalla por un lado a fuera por el otro
            val travelled = -length + progress * (1f + length)
            Gust(
                u = if (wind > 0f) travelled else 1f - travelled,
                v = v,
                length = length,
                toRight = wind > 0f,
                alpha = strength * sin(PI.toFloat() * progress),
                curl = i % 2 == 0,
            )
        }
    }

    /** Lo que dura un ciclo de [gusts]: menos cuanto más fuerte sopla. */
    fun gustPeriodMillis(wind: Float): Int = 5200 - 600 * windLevel(wind)

    private fun fract(x: Float) = x - floor(x)

    /** Descripción del indicador para lectores de pantalla, o null si no sopla viento. */
    fun windDescription(wind: Float): String? {
        val level = windLevel(wind)
        return if (level == 0) null
        else "Viento de fuerza $level de $WIND_LEVELS hacia la ${if (wind > 0f) "derecha" else "izquierda"}"
    }
}

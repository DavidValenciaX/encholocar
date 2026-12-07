package com.example

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Una chispa de celebración. [life] va de 1 (recién salida) a 0 (apagada); [tint] elige su color. */
data class Spark(val pos: Offset, val vel: Offset, val life: Float, val tint: Int)

/**
 * Efectos visuales del juego: no cambian nada de la partida. Son lógica pura (sin Android) para
 * poder probarlos; `MainActivity` solo los pinta.
 */
object Effects {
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
}

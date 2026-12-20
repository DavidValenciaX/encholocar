package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Una chispa de celebración. [life] va de 1 (recién salida) a 0 (apagada); [tint] elige su color. */
data class Spark(val pos: Offset, val vel: Offset, val life: Float, val tint: Int)

/** Dibujo de una ráfaga: una onda suave o un rizo en espiral al final. */
enum class GustShape { STREAK, CURL }

/**
 * Una ráfaga de viento, en fracciones de la pantalla: su cola está en ([u], [v]) y se extiende
 * [length] (fracción del ancho) hacia donde sopla. [alpha] es lo que se ve (0 nada) y [shape] su
 * dibujo, del que solo se pinta el tramo de [from] a [to] (fracciones de su recorrido): la ráfaga
 * se va trazando desde la cola y después se borra por el mismo extremo.
 */
data class Gust(
    val u: Float, val v: Float, val length: Float, val toRight: Boolean, val alpha: Float,
    val shape: GustShape, val from: Float, val to: Float,
)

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
     * Desplazamiento de la sombra de la bola, la misma que llevan los obstáculos, o null si no se
     * pinta. Solo se ve mientras la bola espera en la salida (antes de lanzarla y mientras se
     * apunta), para distinguirla de fondos de un color parecido; en vuelo no lleva sombra.
     */
    fun ballShadow(state: GameState, ballRadius: Float): Offset? =
        if (state == GameState.WAITING || state == GameState.AIMING) Sprites.shadowOffset(ballRadius) else null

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
     * Ráfagas de viento que avanzan por la pantalla hacia donde empuja: cada una se traza al
     * aparecer cerca de un borde y se borra antes de llegar al otro. Con [phase] de 0 a 1 se recorre
     * un ciclo completo de la animación, que empalma consigo mismo: la fase 1 se ve igual que la 0.
     *
     * Cuanto más fuerte es el viento, más ráfagas hay y más largas y marcadas son; además el ciclo
     * dura menos ([gustPeriodMillis]), así que van más rápido. Sin viento no hay ninguna.
     */
    fun gusts(wind: Float, phase: Float): List<Gust> {
        val level = windLevel(wind)
        if (level == 0) return emptyList()
        val length = 0.24f + 0.03f * level
        val strength = 0.5f + 0.06f * level
        return List(level + 1) { i ->
            // Cada ráfaga va siempre por su carril, repartidos sin que queden alineados
            val v = 0.1f + 0.8f * fract(0.13f + i * 0.618034f)
            // Unas dan una vuelta por ciclo y otras dos, y salen desfasadas entre sí
            val progress = fract(phase * (1 + i % 2) + i * 0.37f)
            // Recorre GUST_TRAVEL del ancho, centrada: se traza y se borra dentro de la pantalla,
            // a la misma distancia de cada borde, y no mientras entra o sale por ellos
            val travelled = (1f - length - GUST_TRAVEL) / 2f + progress * GUST_TRAVEL
            Gust(
                u = if (wind > 0f) travelled else 1f - travelled,
                v = v,
                length = length,
                toRight = wind > 0f,
                // Ya se ve del todo cuando va a medio trazar, y sigue viéndose a medio borrar
                alpha = strength * smooth(progress / 0.2f) * (1f - smooth((progress - 0.8f) / 0.2f)),
                shape = GustShape.entries[i % GustShape.entries.size],
                // Se traza al aparecer y se borra desde la cola al irse. El borrado empieza antes
                // de que acabe el trazado, así que el dibujo nunca se queda quieto
                from = smooth((progress - 0.45f) / 0.55f),
                to = smooth(progress / 0.55f),
            )
        }
    }

    /** Fracción del ancho de la pantalla que avanza una ráfaga desde que aparece hasta que se va. */
    private const val GUST_TRAVEL = 0.8f

    /** Puntos con los que se muestrea el eje de cada dibujo y el contorno de cada ráfaga. */
    private const val GUST_SAMPLES = 96
    private const val OUTLINE_STEPS = 56

    /** Tramo mínimo que se pinta: por debajo no queda más que un punto. */
    private const val MIN_GUST_SPAN = 0.02f

    /**
     * Punto [t] (de 0 en la cola a 1 en la punta) del eje de [shape], con la ráfaga hacia la
     * derecha y en unidades de su largo; la y crece hacia abajo, como en pantalla.
     */
    private fun gustPoint(shape: GustShape, t: Float): Offset = when (shape) {
        GustShape.STREAK -> Offset(t, -0.05f * sin(2 * PI.toFloat() * t))
        GustShape.CURL -> if (t < 0.55f) {
            val s = t / 0.55f
            Offset(0.8f * s, 0.03f * sin(PI.toFloat() * s) * sin(PI.toFloat() * s))
        } else {
            // Vuelta y media en espiral, cerrándose hacia dentro
            val s = (t - 0.55f) / 0.45f
            val angle = 3 * PI.toFloat() * s
            val radius = 0.14f * (1f - 0.65f * s)
            Offset(0.8f + radius * sin(angle), -0.14f + radius * cos(angle))
        }
    }

    private val GUST_LINES = GustShape.entries.associateWith { shape ->
        List(GUST_SAMPLES + 1) { gustPoint(shape, it / GUST_SAMPLES.toFloat()) }
    }

    /** Distancia recorrida por el eje hasta cada uno de sus puntos. */
    private val GUST_DISTANCES = GUST_LINES.mapValues { (_, line) ->
        line.zipWithNext().runningFold(0f) { sum, (a, b) -> sum + (b - a).getDistance() }
    }

    /** Eje del dibujo de [shape] de la cola a la punta, en unidades del largo de la ráfaga. */
    fun gustLine(shape: GustShape): List<Offset> = GUST_LINES.getValue(shape)

    /**
     * Contorno cerrado de una ráfaga con forma de cinta: nace en punta, engorda hasta [width] algo
     * más allá de la mitad y vuelve a afilarse. Solo cubre el tramo de [from] a [to] del recorrido
     * de [shape]. Va en las mismas unidades que [gustLine]; si el tramo es demasiado corto para
     * verse, no hay contorno.
     */
    fun gustOutline(shape: GustShape, from: Float, to: Float, width: Float): List<Offset> {
        val start = from.coerceIn(0f, 1f)
        val end = to.coerceIn(0f, 1f)
        if (end - start < MIN_GUST_SPAN || width <= 0f) return emptyList()
        val line = GUST_LINES.getValue(shape)
        val distances = GUST_DISTANCES.getValue(shape)
        val total = distances.last()

        // Puntos del eje a distancias iguales dentro del tramo visible
        var segment = 0
        val axis = List(OUTLINE_STEPS + 1) { k ->
            val d = (start + (end - start) * k / OUTLINE_STEPS) * total
            while (segment < line.size - 2 && distances[segment + 1] < d) segment++
            val span = distances[segment + 1] - distances[segment]
            val f = if (span > 0f) ((d - distances[segment]) / span).coerceIn(0f, 1f) else 0f
            line[segment] + (line[segment + 1] - line[segment]) * f
        }
        val left = ArrayList<Offset>(axis.size)
        val right = ArrayList<Offset>(axis.size)
        axis.forEachIndexed { k, p ->
            val tangent = axis[minOf(k + 1, axis.lastIndex)] - axis[maxOf(k - 1, 0)]
            val norm = tangent.getDistance()
            val normal = if (norm > 0f) Offset(-tangent.y / norm, tangent.x / norm) else Offset.Zero
            val half = width / 2f * gustTaper(k / OUTLINE_STEPS.toFloat())
            left += p + normal * half
            right += p - normal * half
        }
        return left + right.asReversed()
    }

    /** Grosor de la cinta (0 a 1) a lo largo del tramo visible: afilada en los extremos. */
    private fun gustTaper(s: Float): Float = sin(PI.toFloat() * s.pow(1.3f)).coerceAtLeast(0f).pow(0.8f)

    /** Transición suave de 0 a 1 mientras [x] va de 0 a 1; fuera de ahí se queda en el extremo. */
    private fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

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

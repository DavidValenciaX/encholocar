package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * Lógica del juego sin dependencias de Android, para poder probarla en tests JVM.
 *
 * El nivel se define en coordenadas normalizadas de un "marco" 9:16, el mismo formato que la
 * imagen de fondo: u = x / ancho, v = y / alto, ambos en 0..1. Así el agujero cae siempre en el
 * mismo punto del dibujo, sea cual sea la pantalla.
 */

/**
 * Vaivén de un obstáculo móvil: se aparta hasta [travel] a cada lado de su sitio y tarda [period]
 * frames en ir y volver. [phase], de 0 a 1, dice en qué punto del ciclo está en el frame 0.
 */
data class NSway(
    val travel: Float, val period: Int, val phase: Float = 0f,
    /**
     * Solo para clavijas, rebotadores y figuras, que pueden ir de lado a lado o de arriba abajo;
     * su recorrido se mide en anchos de marco. Un tablón siempre se mueve a lo largo de sí mismo.
     */
    val vertical: Boolean = false,
) {
    /** Lo que se aparta de su sitio una clavija, un rebotador o una figura, en u y en v. */
    val du: Float get() = if (vertical) 0f else travel
    val dv: Float get() = if (vertical) travel * World.FRAME_ASPECT else 0f
}

/**
 * Rectángulo en coordenadas normalizadas del marco. Con [sway] es un tablón móvil: va y viene de
 * lado a lado, y el recorrido ([NSway.travel]) se mide en fracción del ancho.
 */
data class NRect(val u: Float, val v: Float, val w: Float, val h: Float, val sway: NSway? = null) {
    /** Todo el sitio que ocupa a lo largo de su recorrido: un tablón quieto más ancho. */
    fun swept(): NRect = if (sway == null) this else NRect(u - sway.travel, v, w + 2 * sway.travel, h)
}

/**
 * Tablón inclinado: va de (u1, v1) a (u2, v2), con grosor [h] (fracción del alto) y las puntas
 * redondeadas.
 */
data class NSlope(
    val u1: Float, val v1: Float, val u2: Float, val v2: Float, val h: Float,
    /** Si lo lleva, el tablón va y viene a lo largo de su propia inclinación; el recorrido, en anchos de marco. */
    val sway: NSway? = null,
) {
    /** Lo que se desplaza (u, v) al avanzar [distance] anchos de marco de la punta 1 hacia la 2. */
    fun along(distance: Float): Pair<Float, Float> {
        val dx = u2 - u1
        val dy = (v2 - v1) / World.FRAME_ASPECT
        val length = hypot(dx, dy)
        return if (length == 0f) 0f to 0f else dx / length * distance to dy / length * distance * World.FRAME_ASPECT
    }

    /** Todo el sitio que ocupa a lo largo de su recorrido: un inclinado quieto más largo. */
    fun swept(): NSlope {
        if (sway == null) return this
        val (du, dv) = along(sway.travel)
        return NSlope(u1 - du, v1 - dv, u2 + du, v2 + dv, h)
    }
}

/**
 * Órbita de una clavija o un rebotador guardián: da vueltas alrededor del punto ([u], [v]) (el
 * agujero) sin cambiar de distancia, una cada [period] frames. Donde está colocado el elemento es
 * donde está en el frame 0.
 */
data class NOrbit(val u: Float, val v: Float, val period: Int, val clockwise: Boolean = true) {
    /** Radio de la órbita de un elemento colocado en ([atU], [atV]), en anchos de marco. */
    fun radius(atU: Float, atV: Float): Float = hypot(atU - u, (atV - v) / World.FRAME_ASPECT)
}

/**
 * Clavija redonda que sobresale de la pared. [r] es fracción del ancho, como el radio del agujero.
 * Con [sway] va y viene, de lado a lado o de arriba abajo; con [orbit] da vueltas al agujero.
 */
data class NPeg(val u: Float, val v: Float, val r: Float, val sway: NSway? = null, val orbit: NOrbit? = null)

/**
 * Rebotador: un disco de goma que devuelve la bola con más velocidad de la que traía. [r] es
 * fracción del ancho. Con [sway] va y viene, de lado a lado o de arriba abajo; con [orbit] da
 * vueltas al agujero.
 */
data class NBumper(val u: Float, val v: Float, val r: Float, val sway: NSway? = null, val orbit: NOrbit? = null)

/**
 * Pareja de aros: la bola que entra por uno sale por el otro con la misma velocidad. [r] es
 * fracción del ancho.
 */
data class NPortal(val u1: Float, val v1: Float, val u2: Float, val v2: Float, val r: Float)

/**
 * Reto del nivel: cuántos rebotes (en paredes u obstáculos) puede o debe dar la bola antes de
 * entrar para llevarse la tercera estrella. Con [atMost], [bounces] como mucho; si no, como mínimo.
 */
data class Challenge(val atMost: Boolean, val bounces: Int) {
    fun metBy(shotBounces: Int) = if (atMost) shotBounces <= bounces else shotBounces >= bounces

    val label: String
        get() = when {
            atMost && bounces == 0 -> "sin tocar nada"
            atMost -> "con $bounces ${if (bounces == 1) "rebote" else "rebotes"} como mucho"
            bounces == 1 -> "de carambola"
            else -> "con $bounces rebotes o más"
        }

    companion object {
        /** Reto que cumple cualquier tiro, para los niveles hechos a mano. */
        val NONE = Challenge(atMost = false, bounces = 0)
    }
}

private fun regularOutline(sides: Int) = List(sides) {
    val a = (-90.0 + it * 360.0 / sides) * PI / 180
    cos(a).toFloat() to sin(a).toFloat()
}

/** Cruz griega: cuatro brazos iguales de medio ancho [CROSS_HALF_WIDTH], con las esquinas de las puntas a distancia 1. */
private const val CROSS_HALF_WIDTH = 0.36f
private fun crossOutline(): List<Pair<Float, Float>> {
    val a = CROSS_HALF_WIDTH
    val l = sqrt(1f - a * a)
    return listOf(
        -a to -l, a to -l, a to -a, l to -a, l to a, a to a,
        a to l, -a to l, -a to a, -l to a, -l to -a, -a to -a,
    )
}

/** Estrella de [points] puntas a distancia 1, con los entrantes a distancia [inner] del centro. */
private fun starOutline(points: Int, inner: Float) = List(points * 2) {
    val a = (-90.0 + it * 180.0 / points) * PI / 180
    val d = if (it % 2 == 0) 1f else inner
    (cos(a) * d).toFloat() to (sin(a) * d).toFloat()
}

/**
 * Cuña: triángulo rectángulo de catetos 4 y 3 con el largo de base, así que derecha es una rampa
 * de unos 37° que baja hacia la derecha. Va centrada en su incentro, el punto más alejado de los
 * tres lados, para que el círculo con el que [LevelManager.hasOverlaps] tapa el centro le quepa dentro.
 */
private fun wedgeOutline(): List<Pair<Float, Float>> {
    val far = sqrt(10f)
    return listOf(-1f / far to -2f / far, 3f / far to 1f / far, -1f / far to 1f / far)
}

/** Flecha que apunta hacia arriba: punta ancha y astil de medio ancho [ARROW_HALF_SHAFT], tan grueso como un brazo de la cruz. */
private const val ARROW_HALF_SHAFT = 0.36f
private fun arrowOutline(): List<Pair<Float, Float>> {
    val s = ARROW_HALF_SHAFT
    return listOf(0f to -1f, 0.75f to -0.1f, s to -0.1f, s to 0.9f, -s to 0.9f, -s to -0.1f, -0.75f to -0.1f)
}

/**
 * Figuras geométricas que hacen de obstáculo. [outline] son sus vértices alrededor del centro, en
 * orden, con el más lejano a distancia 1.
 *
 * Las que no son [concave] son convexas: la bola siempre rebota o resbala hacia fuera. La cruz, las
 * estrellas y la flecha tienen entrantes: la bola puede tocarlas con dos lados a la vez (lo resuelve
 * [Physics.step]) y quedarse posada en un entrante que mire hacia arriba, con lo que pierde el
 * intento igual que posada en un tablón. Son gruesas a propósito, con entrantes poco hondos.
 *
 * Las [upright] se colocan siempre derechas, sin girar: el rombo de pie, el trapecio y el romboide
 * con las bases horizontales y la cuña apoyada en su base, como una rampa. Giradas no se reconocen.
 * Las demás salen giradas un múltiplo de 45° ([LevelManager.SHAPE_ANGLES]), para que el nivel se
 * vea ordenado.
 *
 * Las que no tienen entrantes pueden ser de goma ([NShape.rubber]), salvo si tienen arriba una cara
 * casi plana: ver [rubberAngles].
 *
 * [size] multiplica el tamaño que se sortea entre [LevelManager.MIN_SHAPE_R] y
 * [LevelManager.MAX_SHAPE_R]: las de bases horizontales (rombo, trapecio, romboide) son un 25 % más
 * grandes y la cuña un 60 %, para que no se queden en nada al lado de las regulares, que llenan
 * mejor su círculo. Una que gira se sortea con [spinSize]: la cuña, a tamaño normal, porque gira
 * sobre su incentro, pegado al ángulo recto, y el círculo que barre agrandada no cabe en la pared.
 *
 * El orden es el de estreno: una figura nueva va siempre al final, para no mover las anteriores.
 */
enum class ShapeKind(
    val label: String, val plural: String, val outline: List<Pair<Float, Float>>,
    val concave: Boolean = false, val upright: Boolean = false, val size: Float = 1f,
    val spinSize: Float = size,
) {
    TRIANGLE("triángulo", "triángulos", regularOutline(3)),
    RHOMBUS("rombo", "rombos", listOf(0f to -1f, 0.6f to 0f, 0f to 1f, -0.6f to 0f), upright = true, size = 1.25f),
    TRAPEZOID("trapecio", "trapecios", listOf(-0.55f to -0.5f, 0.55f to -0.5f, 0.87f to 0.5f, -0.87f to 0.5f), upright = true, size = 1.25f),
    RHOMBOID("romboide", "romboides", listOf(-0.5f to -0.45f, 0.9f to -0.45f, 0.5f to 0.45f, -0.9f to 0.45f), upright = true, size = 1.25f),
    PENTAGON("pentágono", "pentágonos", regularOutline(5)),
    CROSS("cruz", "cruces", crossOutline(), concave = true),
    STAR("estrella", "estrellas", starOutline(5, 0.5f), concave = true),
    HEXAGON("hexágono", "hexágonos", regularOutline(6)),
    WEDGE("cuña", "cuñas", wedgeOutline(), upright = true, size = 1.6f, spinSize = 1f),
    ARROW("flecha", "flechas", arrowOutline(), concave = true),
    STAR4("estrella de cuatro puntas", "estrellas de cuatro puntas", starOutline(4, 0.4f), concave = true),
    ;

    /**
     * ¿Puede ser de goma girada [angle] grados? Una figura de goma despide la bola como un
     * rebotador, así que una cara que mire hacia arriba y esté casi plana la haría botar sin fin
     * en el mismo sitio: todas las que miran hacia arriba deben estar inclinadas al menos
     * [LevelManager.RUBBER_MIN_TILT_DEG], para que cada bote la eche hacia un lado. Las caras
     * derechas o que miran hacia abajo no estorban. Las figuras con entrantes nunca son de goma:
     * en un entrante la bola rebotaría de un lado a otro sin salir.
     */
    fun rubberFits(angle: Float): Boolean {
        if (concave) return false
        val a = angle * PI.toFloat() / 180f
        val points = outline.map { (x, y) -> (x * cos(a) - y * sin(a)) to (x * sin(a) + y * cos(a)) }
        val flattest = cos(LevelManager.RUBBER_MIN_TILT_DEG * PI.toFloat() / 180f)
        return points.indices.all { i ->
            val (ax, ay) = points[i]
            val (bx, by) = points[(i + 1) % points.size]
            // Normal de la cara hacia fuera: el centro queda dentro de una figura convexa
            var nx = by - ay
            var ny = ax - bx
            if (nx * (ax + bx) + ny * (ay + by) < 0f) { nx = -nx; ny = -ny }
            val up = -ny / hypot(nx, ny) // con la y hacia abajo, mirar arriba es ny < 0
            up <= flattest + 1e-4f
        }
    }

    /**
     * Giros, de entre [LevelManager.SHAPE_ANGLES], con los que puede ser de goma ([rubberFits]). Las [upright] solo
     * se colocan a 0°; las que no pueden ser de goma de ninguna manera, vacía.
     */
    val rubberAngles: List<Int> by lazy { (if (upright) listOf(0) else LevelManager.SHAPE_ANGLES).filter { rubberFits(it.toFloat()) } }

    /** ¿Puede ser de goma con algún giro? */
    val canBeRubber: Boolean get() = rubberAngles.isNotEmpty()

    /**
     * ¿Puede moverse, girada [angle] grados, de arriba abajo ([vertical]) o de lado a lado? Solo
     * las que no tienen entrantes: en uno la bola iría a cuestas sin pararse nunca, y el tiro
     * acabaría por tiempo. De arriba abajo, además, sin caras casi planas arriba (como las de
     * goma, [rubberFits]), por lo mismo; de lado a lado una cara plana se desliza bajo la bola
     * sin llevársela, porque no hay rozamiento.
     */
    fun canSway(vertical: Boolean, angle: Float): Boolean = !concave && (!vertical || rubberFits(angle))

    /**
     * ¿Puede girar sobre sí misma, como un molinillo? Solo las que no tienen entrantes: en uno la
     * bola podría quedarse atrapada mientras gira. Al girar pasa por todas las posiciones, así que
     * aquí no cuentan las caras planas: ninguna se queda plana más que un momento.
     */
    val canSpin: Boolean get() = !concave
}

/**
 * Giro de una figura sobre su centro, como un molinillo: una vuelta cada [period] frames, en el
 * sentido de las agujas del reloj si [clockwise]. En el frame 0 está girada su ángulo de partida.
 */
data class NSpin(val period: Int, val clockwise: Boolean = true)

/**
 * Figura colocada en el nivel: centro en ([u], [v]), vértice más lejano a [r] anchos de marco del
 * centro y girada [angle] grados en el sentido de las agujas del reloj. Las de goma ([rubber])
 * despiden la bola como un rebotador; las demás son de madera. Con [sway] va y viene, de lado a
 * lado o de arriba abajo, sin girar; con [spin] gira sobre su centro sin moverse de sitio. Nunca
 * las dos cosas a la vez.
 */
data class NShape(
    val kind: ShapeKind, val u: Float, val v: Float, val r: Float, val angle: Float, val rubber: Boolean = false,
    val sway: NSway? = null, val spin: NSpin? = null,
) {
    /** Vértices en coordenadas del marco (u, v). */
    fun vertices(): List<Pair<Float, Float>> {
        val a = angle * PI.toFloat() / 180f
        return kind.outline.map { (x, y) ->
            val rx = x * cos(a) - y * sin(a)
            val ry = x * sin(a) + y * cos(a)
            (u + rx * r) to (v + ry * r * World.FRAME_ASPECT)
        }
    }
}

/** Nivel fijo de un stage. [holeR] es el radio del agujero como fracción del ancho del marco. */
data class LevelSpec(
    val stage: Int,
    val holeU: Float,
    val holeV: Float,
    val holeR: Float,
    /** Tablones horizontales. */
    val obstacles: List<NRect>,
    val slopes: List<NSlope> = emptyList(),
    val pegs: List<NPeg> = emptyList(),
    /** Viento lateral como fracción de la gravedad; positivo empuja hacia la derecha. */
    val wind: Float = 0f,
    val bumpers: List<NBumper> = emptyList(),
    val portal: NPortal? = null,
    val challenge: Challenge = Challenge.NONE,
    val shapes: List<NShape> = emptyList(),
    /** Si no es null, el agujero va y viene de lado a lado alrededor de ([holeU], [holeV]); el recorrido, en anchos de marco. */
    val holeSway: NSway? = null,
)

/** Texto del viento para el marcador, o null si no sopla: solo la fuerza, la dirección la dicen las flechas. */
fun windLabel(wind: Float): String? {
    val force = (abs(wind) * 100).roundToInt()
    return if (force == 0) null else "Viento $force"
}

object LevelManager {
    /**
     * Versión del algoritmo de niveles. Subirla si cambia [levelFor] para stages que ya existían;
     * una novedad que solo se estrena en stages nuevos no la sube (ver AGENTS.md). Es también la
     * semilla de las disposiciones, así que al subirla cambian todos los niveles. Algunas se saltaron (9, 10, 12): con
     * ellas el stage 1 no pedía entrar "sin tocar nada", dos stages tempranos quedaban lejos de
     * su dificultad objetivo o no salía ningún nivel con tres clavijas.
     * También de la 15 a la 23 y de la 25 a la 50: los guardianes en órbita salen en pocos niveles, y
     * con casi todas esas semillas no había ningún rebotador en órbita pasada su presentación; con
     * las demás el agujero no se esquinaba o algún stage quedaba lejos de su dificultad objetivo.
     * Y la 52: el jefe del mundo 9 no quedaba más difícil que su mundo, y salían pocas figuras
     * móviles y casi todas de goma.
     */
    const val LAYOUT_VERSION = 57

    /** Altura (v) del borde del mostrador; la bola sale de encima de él. */
    const val COUNTER_V = 0.70f
    const val START_U = 0.5f
    const val START_V = 0.86f

    /** Separación vertical mínima (v) entre dos tablones que coinciden en horizontal. */
    const val MIN_PLANK_GAP = 0.005f

    /** Grosor (v) de los tablones, horizontales o inclinados. */
    const val PLANK_H = 0.022f

    /** Radio de una clavija, como fracción del ancho. */
    const val PEG_R = 0.022f

    /** El aro pintado alrededor del agujero llega hasta este múltiplo de su radio. */
    const val HOLE_RING = 1.5f

    /** Stages en los que aparece cada novedad, de una en una para que el jugador las aprenda. */
    const val FIRST_SLOPE_STAGE = 6
    const val FIRST_PEG_STAGE = 9
    const val FIRST_WIND_STAGE = 12
    const val FIRST_BUMPER_STAGE = 14
    const val FIRST_THIRD_BAR_STAGE = 16
    const val FIRST_PORTAL_STAGE = 18

    /**
     * Obstáculos móviles: primero los tablones horizontales, que van de lado a lado, y cuatro
     * stages después los inclinados, que se deslizan siguiendo su inclinación. Cada novedad se
     * enseña dos stages seguidos en la barra de arriba.
     */
    const val FIRST_MOVING_PLANK_STAGE = 23
    const val FIRST_MOVING_SLOPE_STAGE = 27

    /**
     * Después se mueven también los círculos, de lado a lado o de arriba abajo: primero las
     * clavijas sueltas (la que vigila el agujero se queda quieta) y luego los rebotadores.
     */
    const val FIRST_MOVING_PEG_STAGE = 33
    const val FIRST_MOVING_BUMPER_STAGE = 37

    /** Lo que se aparta de su sitio una clavija o un rebotador móvil, a cada lado, en anchos de marco. */
    const val MIN_ROUND_TRAVEL = 0.05f
    const val MAX_ROUND_TRAVEL = 0.10f

    /**
     * Guardianes: la clavija que vigila el agujero, o un rebotador, da vueltas a su alrededor.
     * Primero la clavija y cuatro stages después el rebotador; como mucho uno por nivel.
     */
    const val FIRST_ORBIT_PEG_STAGE = 43
    const val FIRST_ORBIT_BUMPER_STAGE = 47

    /** Pasada la presentación, parte de los niveles a los que se les busca un guardián en órbita. */
    const val ORBIT_SHARE = 0.5f

    /** Hueco entre el aro pintado del agujero y el guardián que lo rodea, en anchos de marco. */
    const val MIN_ORBIT_CLEARANCE = 0.02f
    const val MAX_ORBIT_CLEARANCE = 0.07f

    /** Frames que tarda un guardián en dar una vuelta: de 4 a 7 segundos. */
    const val MIN_ORBIT_PERIOD = 240
    const val MAX_ORBIT_PERIOD = 420

    /** La órbita no sube de aquí (v): es el tope de la zona de la clavija que vigila el agujero. */
    const val ORBIT_TOP_V = 0.17f

    /** Órbitas que se prueban antes de dejar al guardián quieto, y lados del polígono con el que se comprueba su recorrido. */
    const val ORBIT_TRIES = 8
    private const val ORBIT_SIDES = 16

    /** Franja de la pared (v) en la que se colocan las clavijas sueltas y los rebotadores, recorrido incluido. */
    const val PEG_TOP_V = 0.20f
    const val PEG_BOTTOM_V = 0.62f
    const val BUMPER_TOP_V = 0.22f
    const val BUMPER_BOTTOM_V = 0.60f

    /** Pasada la presentación, parte de las clavijas sueltas y de los rebotadores a los que se les busca un vaivén. */
    const val ROUND_MOVING_SHARE = 0.6f

    /** Vaivenes que se le prueban a cada uno antes de dejarlo quieto. */
    const val ROUND_SWAY_TRIES = 10

    /** Pasada la presentación, parte de las barras que se mueven. */
    const val MOVING_SHARE = 0.35f

    /** Lo que se aparta de su sitio un tablón móvil, a cada lado (u). */
    const val MIN_PLANK_TRAVEL = 0.06f
    const val MAX_PLANK_TRAVEL = 0.12f

    /** Lo que se desliza un inclinado móvil, a cada lado, en anchos de marco. */
    const val MIN_SLOPE_TRAVEL = 0.04f
    const val MAX_SLOPE_TRAVEL = 0.08f

    /** Frames que tarda un obstáculo móvil en ir y volver: de 3 a 5 segundos. */
    const val MIN_SWAY_PERIOD = 180
    const val MAX_SWAY_PERIOD = 300

    /**
     * Las figuras geométricas se estrenan una por mundo, en el orden de [ShapeKind]: la primera en
     * el [FIRST_SHAPE_STAGE] (el primer stage del mundo 3) y cada una de las demás
     * [SHAPE_STAGE_STEP] stages después de la anterior.
     */
    const val FIRST_SHAPE_STAGE = 21
    const val SHAPE_STAGE_STEP = 10

    /**
     * Figuras de goma: rebotan como los rebotadores. Se presentan en el [FIRST_RUBBER_SHAPE_STAGE]
     * y el siguiente (el respiro de la mitad del mundo 13, fuera de los estrenos de figuras), con
     * una sola figura y de goma. Después, cada figura que pueda serlo ([ShapeKind.canBeRubber]) es
     * de goma con probabilidad [RUBBER_SHAPE_SHARE].
     */
    const val FIRST_RUBBER_SHAPE_STAGE = 126
    const val RUBBER_SHAPE_SHARE = 0.35f

    /**
     * Agujero móvil: va y viene de lado a lado, y hay que calcular cuándo lanzar. Se presenta en el
     * [FIRST_MOVING_HOLE_STAGE] y el siguiente (el respiro de la mitad del mundo 15), con nada más
     * moviéndose. Después se mueve en una parte [MOVING_HOLE_SHARE] de los niveles. Mientras se
     * mueve no hay guardianes en órbita, y la clavija que lo vigila se aparta de su recorrido.
     * Su centro se aparta de [MIN_HOLE_TRAVEL] a [MAX_HOLE_TRAVEL] a cada lado, sin salir de
     * [HOLE_MIN_U]..[HOLE_MAX_U].
     */
    const val FIRST_MOVING_HOLE_STAGE = 146
    const val MOVING_HOLE_SHARE = 0.3f
    const val MIN_HOLE_TRAVEL = 0.05f
    const val MAX_HOLE_TRAVEL = 0.10f

    /** El centro del agujero se queda entre estas u, para que se vea también en pantallas estrechas. */
    const val HOLE_MIN_U = 0.18f
    const val HOLE_MAX_U = 0.82f

    /**
     * Molinillos: figuras de madera sin entrantes que giran sobre su centro ([NSpin]). Se presentan
     * en el [FIRST_SPINNING_SHAPE_STAGE] y el siguiente (el respiro de la mitad del mundo 16), con
     * una sola figura, que gira, y nada más moviéndose. Después, cada figura de madera que pueda
     * ([ShapeKind.canSpin]) y no vaya y venga gira con probabilidad [SPINNING_SHAPE_SHARE], si le
     * cabe el círculo que barre. Una vuelta tarda de [MIN_SPIN_PERIOD] a [MAX_SPIN_PERIOD] frames.
     */
    const val FIRST_SPINNING_SHAPE_STAGE = 156
    const val SPINNING_SHAPE_SHARE = 0.6f
    const val MIN_SPIN_PERIOD = 240
    const val MAX_SPIN_PERIOD = 420

    /**
     * Figuras móviles: van y vienen como las clavijas y los rebotadores ([NSway]). Se presentan en
     * el [FIRST_MOVING_SHAPE_STAGE] y el siguiente (el respiro de la mitad del mundo 14), con una
     * sola figura, de madera, que se mueve, y nada más moviéndose. Después, cada figura que pueda
     * ([ShapeKind.canSway]) se mueve con probabilidad [MOVING_SHAPE_SHARE], si le cabe el recorrido.
     * Es alta porque a las figuras grandes pocas veces les cabe: solo a una de cada tres.
     */
    const val FIRST_MOVING_SHAPE_STAGE = 136
    const val MOVING_SHAPE_SHARE = 0.8f

    /**
     * Inclinación mínima, en grados, de las caras de una figura de goma que miran hacia arriba (ver
     * [ShapeKind.rubberFits]).
     */
    const val RUBBER_MIN_TILT_DEG = 24f

    /**
     * Giros posibles de una figura, en grados: solo múltiplos de 45°. Con giros al azar el nivel
     * se ve desordenado; así todo lo que no gira queda derecho, tumbado o en diagonal.
     */
    val SHAPE_ANGLES: List<Int> = (0 until 360 step 45).toList()

    /** Franja de la pared (v) en la que va el centro de cada figura, recorrido incluido. */
    const val SHAPE_TOP_V = 0.24f
    const val SHAPE_BOTTOM_V = 0.58f

    /** Sitios que se le prueban a cada figura antes de dejarla fuera de la candidata. */
    const val SHAPE_PLACE_TRIES = 12

    /**
     * Tamaño de una figura: distancia del centro al vértice más lejano, en anchos de marco. De
     * tres a cuatro radios de bola: tan anchas como un tablón corto, para que sean un obstáculo
     * de verdad y no un punto con otra forma. Algunas lo multiplican por su [ShapeKind.size].
     */
    const val MIN_SHAPE_R = 0.08f
    const val MAX_SHAPE_R = 0.11f

    /** Radio de un rebotador y de cada aro de un portal, como fracción del ancho. */
    const val BUMPER_R = 0.035f
    const val PORTAL_R = 0.045f

    /** Stage en el que la intensidad de partida llega a su máximo (ver [candidate]). */
    const val FULL_STAGE = 30

    /** Radio del agujero, como fracción del ancho, con la intensidad mínima y con la máxima. */
    const val MAX_HOLE_R = 0.085f
    const val MIN_HOLE_R = 0.055f

    /** Viento más fuerte posible, como fracción de la gravedad. */
    const val MAX_WIND = 0.40f

    /** Viento más flojo de un stage con viento: ya desvía un tiro directo media bola. */
    const val MIN_WIND = 0.09f

    /**
     * Inclinación de un tablón inclinado, en grados: siempre en diagonal, hacia un lado o hacia el
     * otro, como los giros de las figuras ([SHAPE_ANGLES]). Su tangente debe superar a [MAX_WIND],
     * o el viento más fuerte podría sostener la bola encima sin que ruede.
     */
    const val SLOPE_DEG = 45f

    /** Radio de la bola como fracción del ancho del marco (35 px en un marco de 1350). */
    const val BALL_R = 35f / 1350f

    /**
     * Hueco mínimo, en anchos de marco, entre una clavija o un tablón inclinado y cualquier otro
     * obstáculo: algo más que el diámetro de la bola. Más juntos forman un rincón en el que la
     * bola se queda encajada (dos caras en "V", o un inclinado que baja hasta meterse bajo un
     * tablón), y el tiro no acabaría nunca.
     */
    const val MIN_PASS_GAP = BALL_R * 2.3f

    /**
     * Ningún obstáculo se acerca más que esto (u) a los lados del marco. Las pantallas estrechas
     * recortan hasta un 12 % por lado y ponen ahí la pared: con un obstáculo más cerca la bola se
     * quedaría encajada entre él y la pared, o sujeta ahí por el viento encima de un tablón.
     */
    const val SIDE_MARGIN = 0.20f

    /** Disposiciones que se generan, como mucho, buscando una que valga. */
    const val MAX_LAYOUT_TRIES = 300

    /** De ellas, cuántas se miden como mucho (las que tienen solapes se descartan sin medir). */
    const val MAX_MEASURES = 12

    /** Un intento se acepta sin buscar más si su facilidad no se aleja del objetivo más de este factor. */
    const val EASE_TOLERANCE = 1.2f

    /** Cuánto cambia la intensidad del siguiente intento por cada unidad de error (en logaritmo). */
    private const val INTENSITY_GAIN = 0.25f
    private const val MAX_ERROR = 1.5f

    private const val V_TO_X = 1f / World.FRAME_ASPECT
    private val cache = ConcurrentHashMap<Int, LevelSpec>()

    /** Intensidad con la que se empieza a buscar: de 0 (stage 1) a 1 ([FULL_STAGE] en adelante). */
    fun progress(stage: Int) = ((stage - 1f) / (FULL_STAGE - 1f)).coerceIn(0f, 1f)

    /**
     * Siempre devuelve el mismo nivel para el mismo stage.
     *
     * La dificultad no se supone, se mide. Se generan disposiciones candidatas (deterministas) y
     * a cada una se le mide qué parte de los tiros entra ([Difficulty.measure]). Si sale más
     * fácil de lo que le toca al stage ([Difficulty.targetEase]) la siguiente se genera con más
     * intensidad (agujero más pequeño y lejano, tablones más anchos, más viento); si sale más
     * difícil, con menos. Se queda con la que más se acerca al objetivo.
     *
     * Se descartan las disposiciones con elementos encimados y las que no se pueden ganar con
     * holgura en cualquier pantalla. Medir cuesta unos milisegundos por candidata, así que el
     * resultado se guarda.
     *
     * [keepGoing] permite abandonar el cálculo a medias (ver [LevelLoader]): se consulta antes de
     * cada candidata y, si devuelve false, se lanza [CancellationException] sin guardar nada.
     *
     * Se calcula fuera del mapa y después se guarda: `computeIfAbsent` bloquearía durante segundos
     * a quien pidiera otro stage que cayera en la misma casilla del mapa, sin que pudiera
     * abandonarlo. Si dos piden el mismo stage a la vez (no pasa con [LevelLoader]), el resultado
     * es el mismo, porque el cálculo es determinista, y se queda el primero que llega.
     */
    fun levelFor(stage: Int, keepGoing: () -> Boolean = { true }): LevelSpec =
        cache[stage] ?: build(stage, keepGoing = keepGoing).let { cache.putIfAbsent(stage, it) ?: it }

    /**
     * El nivel del stage si ya está calculado, o null. No calcula nada, así que se puede llamar
     * desde el hilo principal; [levelFor] puede tardar y ahí bloquearía la app.
     */
    fun cached(stage: Int): LevelSpec? = cache[stage]

    /** Busca el nivel del stage desde cero. [measure] solo se sustituye en los tests. */
    internal fun build(
        stage: Int,
        keepGoing: () -> Boolean = { true },
        measure: (LevelSpec) -> Difficulty.Measure = Difficulty::measure,
    ): LevelSpec {
        val target = Difficulty.targetEase(stage)
        var intensity = progress(stage)
        var best: LevelSpec? = null
        var bestError = Float.MAX_VALUE
        var measures = 0
        for (attempt in 0 until MAX_LAYOUT_TRIES) {
            if (!keepGoing()) throw CancellationException("Ya nadie espera el stage $stage")
            val level = candidate(stage, attempt, intensity)
            if (hasOverlaps(level)) continue
            if (measures++ >= MAX_MEASURES) break
            val measured = measure(level)
            // > 0: demasiado fácil; < 0: demasiado difícil (o imposible, si no entra ningún tiro)
            val error = if (measured.wins == 0) -MAX_ERROR else ln(measured.ease / target).coerceIn(-MAX_ERROR, MAX_ERROR)
            // Solo se comprueba la pantalla ancha (otra medida) si esta candidata mejora lo que hay
            if (abs(error) < bestError && Difficulty.winnableEverywhere(level, measured)) {
                best = level
                bestError = abs(error)
                if (bestError <= ln(EASE_TOLERANCE)) break
            }
            intensity = (intensity + INTENSITY_GAIN * error).coerceIn(0f, 1f)
        }
        // Por si ningún intento vale (no ha pasado en ningún stage probado): el agujero solo,
        // que siempre se puede ganar
        val level = best ?: candidate(stage, 0, 0f).copy(
            obstacles = emptyList(), slopes = emptyList(), pegs = emptyList(), wind = 0f,
            bumpers = emptyList(), portal = null, shapes = emptyList(),
        )
        return level.copy(challenge = Difficulty.challengeFor(level))
    }

    /** Obstáculo como cápsula (segmento engordado) en anchos de marco: x = u, y = v * 16/9. */
    private class Capsule(val ax: Float, val ay: Float, val bx: Float, val by: Float, val r: Float)

    private fun capsule(p: NRect): Capsule {
        val r = p.h * V_TO_X / 2
        val y = (p.v + p.h / 2) * V_TO_X
        return Capsule(p.u + r, y, p.u + p.w - r, y, r)
    }

    private fun capsule(s: NSlope) = Capsule(s.u1, s.v1 * V_TO_X, s.u2, s.v2 * V_TO_X, s.h * V_TO_X / 2)
    private fun body(p: NPeg) = round(p.u, p.v, p.r, p.sway, p.orbit)
    private fun body(b: NBumper) = round(b.u, b.v, b.r, b.sway, b.orbit)

    /**
     * Un círculo; si se mueve, todo su recorrido: con vaivén, la cápsula que va de un extremo al
     * otro; en órbita, el anillo entero (un polígono de cápsulas).
     */
    private fun round(u: Float, v: Float, r: Float, sway: NSway?, orbit: NOrbit?): List<Capsule> {
        if (orbit != null) {
            val d = orbit.radius(u, v)
            val points = List(ORBIT_SIDES) {
                val a = 2 * PI.toFloat() * it / ORBIT_SIDES
                (orbit.u + cos(a) * d) to (orbit.v * V_TO_X + sin(a) * d)
            }
            return points.indices.map { i ->
                val (ax, ay) = points[i]
                val (bx, by) = points[(i + 1) % points.size]
                Capsule(ax, ay, bx, by, r)
            }
        }
        val du = sway?.du ?: 0f
        val dv = sway?.dv ?: 0f
        return listOf(Capsule(u - du, (v - dv) * V_TO_X, u + du, (v + dv) * V_TO_X, r))
    }
    private fun mouths(p: NPortal) = listOf(
        Capsule(p.u1, p.v1 * V_TO_X, p.u1, p.v1 * V_TO_X, p.r),
        Capsule(p.u2, p.v2 * V_TO_X, p.u2, p.v2 * V_TO_X, p.r),
    )

    /**
     * Una figura, como sus lados (cápsulas sin grosor) más un círculo en el centro, para que
     * también cuente como pisado lo que quede del todo dentro de ella.
     *
     * Si gira, el círculo entero que barre. Si se mueve, todo su recorrido: el borde de la zona que barre está hecho de sus lados en los
     * dos extremos y de las líneas que trazan sus vértices, y el círculo del centro se alarga en
     * una cápsula de un extremo al otro.
     */
    private fun body(s: NShape): List<Capsule> {
        // Al girar barre el círculo entero que llega hasta su vértice más lejano
        if (s.spin != null) return listOf(Capsule(s.u, s.v * V_TO_X, s.u, s.v * V_TO_X, s.r))
        val du = s.sway?.du ?: 0f
        val dy = (s.sway?.dv ?: 0f) * V_TO_X
        val points = s.vertices().map { (u, v) -> u to v * V_TO_X }
        fun sides(shift: Float) = points.indices.map { i ->
            val (ax, ay) = points[i]
            val (bx, by) = points[(i + 1) % points.size]
            Capsule(ax + du * shift, ay + dy * shift, bx + du * shift, by + dy * shift, 0f)
        }
        val center = Capsule(s.u - du, s.v * V_TO_X - dy, s.u + du, s.v * V_TO_X + dy, s.r * 0.3f)
        if (s.sway == null) return sides(0f) + center
        val trails = points.map { (x, y) -> Capsule(x - du, y - dy, x + du, y + dy, 0f) }
        return sides(-1f) + sides(1f) + trails + center
    }

    private fun gap(a: List<Capsule>, b: List<Capsule>): Float = a.minOf { x -> b.minOf { y -> gap(x, y) } }

    private fun pointToSegment(px: Float, py: Float, c: Capsule): Float {
        val dx = c.bx - c.ax
        val dy = c.by - c.ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - c.ax) * dx + (py - c.ay) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (c.ax + dx * t), py - (c.ay + dy * t))
    }

    /**
     * Hueco libre entre dos cápsulas (negativo si se pisan). Se mide desde 9 puntos de cada eje:
     * si los ejes se cruzan no da exactamente 0, pero sí mucho menos que la suma de los radios.
     */
    private fun gap(a: Capsule, b: Capsule): Float {
        var d = Float.MAX_VALUE
        for (i in 0..8) {
            val t = i / 8f
            d = minOf(d, pointToSegment(a.ax + (a.bx - a.ax) * t, a.ay + (a.by - a.ay) * t, b))
            d = minOf(d, pointToSegment(b.ax + (b.bx - b.ax) * t, b.ay + (b.by - b.ay) * t, a))
        }
        return d - a.r - b.r
    }

    /**
     * ¿Hay elementos encimados o demasiado juntos?
     *  - dos tablones horizontales pegados (se verían como uno solo);
     *  - una clavija, un rebotador, una figura o un tablón inclinado a menos de [MIN_PASS_GAP]
     *    de otro obstáculo (la bola se quedaría encajada entre los dos);
     *  - los dos aros de un portal casi juntos, o uno de ellos pisando un obstáculo;
     *  - cualquier elemento pisando el agujero o su aro pintado.
     *
     * Un obstáculo móvil cuenta por todo su recorrido ([NRect.swept], [NSlope.swept], y la
     * cápsula o el anillo que barre una clavija o un rebotador): así no pisa ni encajona nada en ningún momento.
     */
    fun hasOverlaps(level: LevelSpec): Boolean {
        val planks = level.obstacles.map { it.swept() }
        for (i in planks.indices) for (j in i + 1 until planks.size) {
            val (a, b) = if (planks[i].v <= planks[j].v) planks[i] to planks[j] else planks[j] to planks[i]
            val horizontal = a.u < b.u + b.w && b.u < a.u + a.w
            if (horizontal && b.v - (a.v + a.h) < MIN_PLANK_GAP) return true
        }

        val flat = planks.map { listOf(capsule(it)) }
        val shaped = level.slopes.map { listOf(capsule(it.swept())) } + level.pegs.map(::body) +
            level.bumpers.map(::body) + level.shapes.map(::body)
        for (i in shaped.indices) {
            if (flat.any { gap(shaped[i], it) < MIN_PASS_GAP }) return true
            for (j in i + 1 until shaped.size) if (gap(shaped[i], shaped[j]) < MIN_PASS_GAP) return true
        }

        // Si el agujero se mueve, su aro cuenta por todo el recorrido
        val holeTravel = level.holeSway?.travel ?: 0f
        val ring = listOf(Capsule(level.holeU - holeTravel, level.holeV * V_TO_X, level.holeU + holeTravel, level.holeV * V_TO_X, level.holeR * HOLE_RING))
        val portal = level.portal?.let(::mouths).orEmpty().map { listOf(it) }
        if (portal.isNotEmpty() && gap(portal[0], portal[1]) < MIN_PASS_GAP) return true
        if (portal.any { mouth -> (flat + shaped).any { gap(mouth, it) < 0.01f } }) return true

        return (flat + shaped + portal).any { gap(it, ring) < 0.01f }
    }

    /** Cuántas barras (tablones horizontales o inclinados) lleva un stage. */
    fun barsFor(stage: Int) = when {
        stage < 2 -> 0
        stage < 4 -> 1
        stage < FIRST_THIRD_BAR_STAGE -> 2
        else -> 3
    }

    /**
     * Disposición candidata número [attempt] del stage.
     *
     * Qué elementos lleva lo decide el stage, para que las novedades lleguen de una en una:
     * tablones desde el 2, inclinados desde el [FIRST_SLOPE_STAGE], clavijas desde el
     * [FIRST_PEG_STAGE], viento desde el [FIRST_WIND_STAGE], rebotadores desde el
     * [FIRST_BUMPER_STAGE], una tercera barra desde el [FIRST_THIRD_BAR_STAGE], portales desde
     * el [FIRST_PORTAL_STAGE], una figura geométrica nueva por mundo desde el [FIRST_SHAPE_STAGE],
     * tablones móviles desde el [FIRST_MOVING_PLANK_STAGE], inclinados móviles desde el
     * [FIRST_MOVING_SLOPE_STAGE], clavijas móviles desde el [FIRST_MOVING_PEG_STAGE] y rebotadores
     * móviles desde el [FIRST_MOVING_BUMPER_STAGE].
     *
     * Cómo de exigentes son lo decide [intensity], de 0 a 1: con más intensidad el agujero es más
     * pequeño, está más alto (más lejos) y más hacia un lado; las barras son más anchas y están
     * más cerca de la línea de tiro directa; y el viento sopla más fuerte.
     */
    internal fun candidate(stage: Int, attempt: Int, intensity: Float): LevelSpec {
        val rnd = Random(stage * 7919 + LAYOUT_VERSION + attempt * 1_000_003)
        fun range(a: Float, b: Float) = a + rnd.nextFloat() * (b - a)
        fun sign() = if (rnd.nextBoolean()) 1f else -1f
        val x = intensity

        // u dentro de 0.18..0.82 para que se vea también en pantallas estrechas (recortan los lados)
        val holeR = MAX_HOLE_R - (MAX_HOLE_R - MIN_HOLE_R) * x
        // Al presentar un guardián en órbita, el agujero se queda hacia el centro y no muy arriba,
        // para que la vuelta entera quepa en la pared
        val showsOrbit = introducesOrbitingPeg(stage) || introducesOrbitingBumper(stage)
        val placedU = 0.5f + sign() * if (showsOrbit) range(0.02f, 0.10f) else range(0.10f * x, 0.20f + 0.12f * x)
        val holeV = if (showsOrbit) range(0.30f, 0.34f) else range(0.30f - 0.10f * x, 0.42f - 0.08f * x)
        // Agujero móvil (solo se sortea desde su estreno, para no cambiar los stages anteriores):
        // si no le cabe el recorrido, se acerca al centro lo justo
        val holeSway = when {
            introducesMovingHole(stage) -> true
            stage < FIRST_MOVING_HOLE_STAGE || introducesSpinningShape(stage) -> false
            else -> rnd.nextFloat() < MOVING_HOLE_SHARE
        }.let { moving ->
            if (!moving) null else NSway(range(MIN_HOLE_TRAVEL, MAX_HOLE_TRAVEL), rnd.nextInt(MIN_SWAY_PERIOD, MAX_SWAY_PERIOD + 1), rnd.nextFloat())
        }
        val holeTravel = holeSway?.travel ?: 0f
        val holeU = if (holeSway == null) placedU else placedU.coerceIn(HOLE_MIN_U + holeTravel, HOLE_MAX_U - holeTravel)

        /** Por dónde pasa (u) la línea recta de la salida al agujero a la altura [v]. */
        fun lineU(v: Float) = START_U + (holeU - START_U) * (START_V - v) / (START_V - holeV)

        /** Centro (u) de una barra a la altura [v]: más cerca de la línea de tiro cuanta más intensidad. */
        fun centerU(v: Float) = lineU(v) + range(-1f, 1f) * (0.40f - 0.28f * x)

        // Las barras se reparten en filas entre el objetivo y el mostrador, una por fila, para
        // que no se pisen entre ellas
        val bars = barsFor(stage)
        // (más abajo si hay que dejar sitio a la órbita)
        val top = holeV + if (showsOrbit) 0.20f else 0.12f
        val row = (0.66f - top) / bars.coerceAtLeast(1)
        val planks = mutableListOf<NRect>()
        val slopes = mutableListOf<NSlope>()
        for (i in 0 until bars) {
            // La barra de arriba de los stages que presentan un obstáculo móvil es la novedad
            val showsMovingPlank = i == 0 && introducesMovingPlank(stage)
            val showsMovingSlope = i == 0 && introducesMovingSlope(stage)
            val inclined = when {
                showsMovingPlank -> false
                showsMovingSlope -> true
                stage < FIRST_SLOPE_STAGE -> false
                stage < FIRST_PEG_STAGE -> i == 0 // la novedad, bien a la vista: la barra de arriba
                else -> rnd.nextFloat() < 0.4f
            }
            val moving = when {
                stage < FIRST_MOVING_PLANK_STAGE -> false
                introducesMovingPlank(stage) || introducesMovingSlope(stage) -> i == 0
                // Al presentar un círculo móvil, nada más se mueve
                introducesMovingPeg(stage) || introducesMovingBumper(stage) || showsOrbit || introducesMovingShape(stage) ||
                    introducesMovingHole(stage) || introducesSpinningShape(stage) -> false
                // Hasta que se presentan los inclinados móviles, solo se mueven los horizontales
                stage < FIRST_MOVING_SLOPE_STAGE -> !inclined && rnd.nextFloat() < MOVING_SHARE
                else -> rnd.nextFloat() < MOVING_SHARE
            }
            fun sway(travel: Float) =
                if (!moving) null else NSway(travel, rnd.nextInt(MIN_SWAY_PERIOD, MAX_SWAY_PERIOD + 1), rnd.nextFloat())
            val v = top + i * row + range(0f, row - PLANK_H - 2 * MIN_PLANK_GAP)
            if (inclined) {
                val angle = sign() * SLOPE_DEG * PI.toFloat() / 180f
                // En diagonal, sin salirse de su fila: si no cabe, se acorta
                val half = minOf((range(0.14f, 0.20f) + 0.06f * x) / 2, row / 2 / (abs(sin(angle)) * World.FRAME_ASPECT))
                val du = cos(angle) * half
                val dv = sin(angle) * half * World.FRAME_ASPECT
                // Lo que se desliza a cada lado, y cuánto es eso en horizontal y en vertical
                val travel = if (moving) range(MIN_SLOPE_TRAVEL, MAX_SLOPE_TRAVEL) else 0f
                val tu = cos(angle) * travel
                val tv = abs(sin(angle)) * travel * World.FRAME_ASPECT
                // Uno móvil se sale de su fila: se le hace sitio entre el agujero y el mostrador
                val cv = if (!moving) v + PLANK_H / 2 else
                    (v + PLANK_H / 2).coerceIn(holeV + 0.02f + abs(dv) + tv, COUNTER_V - 0.03f - abs(dv) - tv)
                val cu = centerU(cv).coerceIn(SIDE_MARGIN + du + tu, 1f - SIDE_MARGIN - du - tu)
                slopes += NSlope(cu - du, cv - dv, cu + du, cv + dv, PLANK_H, sway(travel))
            } else {
                val w = range(0.20f, 0.28f) + 0.10f * x
                // Todo el recorrido queda lejos de los lados: al tablón más ancho se le acorta
                val room = (1f - 2 * SIDE_MARGIN - w) / 2 - 0.001f
                val travel = if (moving) minOf(range(MIN_PLANK_TRAVEL, MAX_PLANK_TRAVEL), room) else 0f
                val u = (centerU(v) - w / 2).coerceIn(SIDE_MARGIN + travel, 1f - SIDE_MARGIN - w - travel)
                planks += NRect(u, v, w, PLANK_H, sway(travel))
            }
        }

        // La primera clavija vigila el agujero, a poca distancia de él; las demás, por toda la pared
        val pegs = mutableListOf<NPeg>()
        val pegCount = when {
            stage < FIRST_PEG_STAGE -> 0
            stage < FIRST_WIND_STAGE -> 1
            stage < 20 -> 1 + rnd.nextInt(2)
            // Para presentar la clavija móvil hace falta una suelta
            introducesMovingPeg(stage) -> 2 + rnd.nextInt(2)
            else -> 1 + rnd.nextInt(3)
        }
        repeat(pegCount) { i ->
            pegs += if (i > 0) {
                NPeg(range(SIDE_MARGIN, 1f - SIDE_MARGIN), range(PEG_TOP_V, PEG_BOTTOM_V), PEG_R)
            } else {
                val angle = range(0f, 2 * PI.toFloat())
                // (si el agujero se mueve, más lejos: fuera de su recorrido)
                val dist = holeR * HOLE_RING + PEG_R + range(0.03f, 0.10f) + holeTravel
                NPeg(
                    (holeU + cos(angle) * dist).coerceIn(SIDE_MARGIN, 1f - SIDE_MARGIN),
                    (holeV + sin(angle) * dist * World.FRAME_ASPECT).coerceIn(0.17f, 0.62f),
                    PEG_R,
                )
            }
        }

        val wind = if (stage < FIRST_WIND_STAGE) 0f else sign() * (range(MIN_WIND, 0.15f) + (MAX_WIND - 0.15f) * x)

        // Los dos primeros stages de cada novedad la llevan siempre; después, solo a veces
        val bumperCount = when {
            stage < FIRST_BUMPER_STAGE -> 0
            stage < FIRST_BUMPER_STAGE + 2 -> 1
            introducesOrbitingBumper(stage) -> 1 + rnd.nextInt(2)
            introducesMovingBumper(stage) -> 1 + rnd.nextInt(2)
            else -> rnd.nextInt(if (stage < 25) 2 else 3)
        }
        val bumpers = List(bumperCount) {
            NBumper(range(SIDE_MARGIN, 1f - SIDE_MARGIN), range(BUMPER_TOP_V, BUMPER_BOTTOM_V), BUMPER_R)
        }
        val hasPortal = stage >= FIRST_PORTAL_STAGE && (stage < FIRST_PORTAL_STAGE + 2 || rnd.nextFloat() < 0.35f)
        // Un aro abajo, al alcance de un tiro flojo, y el otro arriba, a la altura del agujero
        val portal = if (!hasPortal) null else NPortal(
            range(SIDE_MARGIN, 1f - SIDE_MARGIN), range(0.45f, 0.62f),
            range(SIDE_MARGIN, 1f - SIDE_MARGIN), range(0.18f, 0.40f), PORTAL_R,
        )

        // Figuras: los dos primeros stages de cada una la llevan a ella sola, para presentarla;
        // después salen hasta dos, de cualquiera de las ya vistas
        val kinds = shapeKindsFor(stage)
        val shapeCount = when {
            kinds.isEmpty() -> 0
            introducesShape(stage) || introducesRubberShape(stage) || introducesMovingShape(stage) || introducesSpinningShape(stage) -> 1
            else -> rnd.nextInt(3)
        }
        // Cada figura ocupa el sitio de una clavija suelta, para no llenar la pared; la que vigila
        // el agujero se queda
        // (y al presentar la clavija móvil se quedan todas)
        val keptPegs = if (introducesMovingPeg(stage)) pegs else
            pegs.dropLast(shapeCount.coerceAtMost((pegs.size - 1).coerceAtLeast(0)))
        val still = LevelSpec(stage, holeU, holeV, holeR, planks, slopes, keptPegs, wind, bumpers, portal, holeSway = holeSway)
        // Si lo demás ya se pisa, la candidata se va a descartar: no hace falta colocar nada
        if (hasOverlaps(still)) return still

        // Clavijas sueltas y rebotadores móviles. Primero se colocan quietos y después, a los que
        // les toca moverse, se les busca un vaivén que quepa: de lado a lado o de arriba abajo, sin
        // salirse de su zona ni acercarse a nada. Si no cabe ninguno, se quedan quietos
        var base = still
        fun fittingSway(u: Float, v: Float, top: Float, bottom: Float, with: (NSway) -> LevelSpec): NSway? {
            repeat(ROUND_SWAY_TRIES) {
                val sway = NSway(range(MIN_ROUND_TRAVEL, MAX_ROUND_TRAVEL),
                    rnd.nextInt(MIN_SWAY_PERIOD, MAX_SWAY_PERIOD + 1), rnd.nextFloat(), rnd.nextBoolean())
                val inside = u - sway.du >= SIDE_MARGIN && u + sway.du <= 1f - SIDE_MARGIN &&
                    v - sway.dv >= top && v + sway.dv <= bottom
                if (inside && !hasOverlaps(with(sway))) return sway
            }
            return null
        }
        // Un stage que presenta un círculo móvil no vale sin él: se descarta poniendo una clavija en el agujero
        fun discarded() = still.copy(pegs = still.pegs + NPeg(holeU, holeV, PEG_R))
        if (stage >= FIRST_MOVING_PEG_STAGE && !introducesMovingBumper(stage) && !showsOrbit && !introducesMovingShape(stage) && !introducesMovingHole(stage) &&
            !introducesSpinningShape(stage)) {
            for (i in 1 until base.pegs.size) { // la que vigila el agujero se queda quieta
                val wanted = if (introducesMovingPeg(stage)) i == 1 else rnd.nextFloat() < ROUND_MOVING_SHARE
                if (!wanted) continue
                val peg = base.pegs[i]
                val current = base
                fun with(sway: NSway) = current.copy(pegs = current.pegs.mapIndexed { j, p -> if (j == i) peg.copy(sway = sway) else p })
                val sway = fittingSway(peg.u, peg.v, PEG_TOP_V, PEG_BOTTOM_V, ::with)
                if (sway != null) base = with(sway) else if (introducesMovingPeg(stage)) return discarded()
            }
        }
        if (stage >= FIRST_MOVING_BUMPER_STAGE && !showsOrbit && !introducesMovingShape(stage) && !introducesMovingHole(stage) &&
            !introducesSpinningShape(stage)) {
            for (i in base.bumpers.indices) {
                val wanted = if (introducesMovingBumper(stage)) i == 0 else rnd.nextFloat() < ROUND_MOVING_SHARE
                if (!wanted) continue
                val bumper = base.bumpers[i]
                val current = base
                fun with(sway: NSway) = current.copy(bumpers = current.bumpers.mapIndexed { j, b -> if (j == i) bumper.copy(sway = sway) else b })
                val sway = fittingSway(bumper.u, bumper.v, BUMPER_TOP_V, BUMPER_BOTTOM_V, ::with)
                if (sway != null) base = with(sway) else if (introducesMovingBumper(stage)) return discarded()
            }
        }

        // Guardián en órbita: la clavija que vigila el agujero, o el primer rebotador, pasa a dar
        // vueltas a su alrededor. Solo si la vuelta entera cabe en la pared, lejos de los lados y
        // sin acercarse a nada; si no, se queda como estaba
        if (stage >= FIRST_ORBIT_PEG_STAGE && !introducesMovingShape(stage) && !introducesSpinningShape(stage) && holeSway == null && (showsOrbit || rnd.nextFloat() < ORBIT_SHARE)) {
            val bumperTurn = when {
                introducesOrbitingBumper(stage) -> true
                introducesOrbitingPeg(stage) || stage < FIRST_ORBIT_BUMPER_STAGE || base.bumpers.isEmpty() -> false
                else -> rnd.nextBoolean()
            }
            val r = if (bumperTurn) BUMPER_R else PEG_R
            var placed = false
            for (tries in 0 until ORBIT_TRIES) {
                val d = holeR * HOLE_RING + r + range(MIN_ORBIT_CLEARANCE, MAX_ORBIT_CLEARANCE)
                val angle = range(0f, 2 * PI.toFloat())
                val orbit = NOrbit(holeU, holeV, rnd.nextInt(MIN_ORBIT_PERIOD, MAX_ORBIT_PERIOD + 1), rnd.nextBoolean())
                val dv = d * World.FRAME_ASPECT
                val fits = holeU - d >= SIDE_MARGIN && holeU + d <= 1f - SIDE_MARGIN &&
                    holeV - dv >= ORBIT_TOP_V && holeV + dv <= PEG_BOTTOM_V
                if (!fits) continue
                val u = holeU + cos(angle) * d
                val v = holeV + sin(angle) * dv
                val next = if (bumperTurn) base.copy(
                    bumpers = listOf(NBumper(u, v, r, orbit = orbit)) + base.bumpers.drop(1),
                    // La clavija que vigilaba el agujero estorba a la órbita: le cede el sitio y se va a otra parte de la pared
                    pegs = listOf(NPeg(range(SIDE_MARGIN, 1f - SIDE_MARGIN), range(PEG_TOP_V, PEG_BOTTOM_V), PEG_R)) + base.pegs.drop(1),
                ) else base.copy(pegs = listOf(NPeg(u, v, r, orbit = orbit)) + base.pegs.drop(1))
                if (!hasOverlaps(next)) {
                    base = next
                    placed = true
                    break
                }
            }
            if (!placed && showsOrbit) return discarded()
        }
        if (shapeCount == 0) return base

        // A cada figura se le busca un sitio libre, en vez de tirar la candidata entera si el
        // primero no vale: con la pared llena casi ninguna pasaría
        // Las de goma y las móviles solo se sortean desde su estreno: así los stages anteriores no cambian
        val shapes = mutableListOf<NShape>()
        /**
         * Un vaivén para [shape] con el que todo su recorrido quede en la pared (lejos de los lados
         * y en la franja de las figuras) sin acercarse a nada, o null si no se encuentra.
         */
        fun shapeSway(shape: NShape, others: List<NShape>): NSway? {
            repeat(ROUND_SWAY_TRIES) {
                val sway = NSway(range(MIN_ROUND_TRAVEL, MAX_ROUND_TRAVEL),
                    rnd.nextInt(MIN_SWAY_PERIOD, MAX_SWAY_PERIOD + 1), rnd.nextFloat(), rnd.nextBoolean())
                val moving = shape.copy(sway = sway)
                if (swayFits(moving) && shape.kind.canSway(sway.vertical, shape.angle) && !hasOverlaps(base.copy(shapes = others + moving))) return sway
            }
            return null
        }
        repeat(shapeCount) {
            val kind = when {
                introducesShape(stage) -> kinds.last()
                introducesRubberShape(stage) -> kinds.filter { it.canBeRubber }.let { it[rnd.nextInt(it.size)] }
                introducesMovingShape(stage) -> kinds.filter { !it.concave }.let { it[rnd.nextInt(it.size)] }
                introducesSpinningShape(stage) -> kinds.filter { it.canSpin }.let { it[rnd.nextInt(it.size)] }
                else -> kinds[rnd.nextInt(kinds.size)]
            }
            val rubber = when {
                introducesRubberShape(stage) -> true
                stage < FIRST_RUBBER_SHAPE_STAGE || !kind.canBeRubber || introducesMovingShape(stage) || introducesSpinningShape(stage) -> false
                else -> rnd.nextFloat() < RUBBER_SHAPE_SHARE
            }
            for (tries in 0 until SHAPE_PLACE_TRIES) {
                // Tamaño, sitio y giro, en este orden: cambiarlo cambiaría todos los niveles con figuras
                val r = range(MIN_SHAPE_R, MAX_SHAPE_R) * kind.size
                val u = range(SIDE_MARGIN + r, 1f - SIDE_MARGIN - r)
                val v = range(SHAPE_TOP_V, SHAPE_BOTTOM_V)
                val angle = when {
                    kind.upright -> 0f
                    rubber -> kind.rubberAngles[rnd.nextInt(kind.rubberAngles.size)].toFloat()
                    else -> SHAPE_ANGLES[rnd.nextInt(SHAPE_ANGLES.size)].toFloat()
                }
                val shape = NShape(kind, u, v, r, angle, rubber)
                if (hasOverlaps(base.copy(shapes = shapes + shape))) continue
                // Desde su estreno, algunas se mueven si les cabe el recorrido; al presentarlas,
                // la figura tiene que moverse, y si no le cabe se busca otro sitio
                val wanted = when {
                    introducesMovingShape(stage) -> true
                    stage < FIRST_MOVING_SHAPE_STAGE || kind.concave || introducesMovingHole(stage) || introducesSpinningShape(stage) -> false
                    else -> rnd.nextFloat() < MOVING_SHAPE_SHARE
                }
                val sway = if (wanted) shapeSway(shape, shapes) else null
                if (sway == null && introducesMovingShape(stage)) continue
                // Molinillos: de madera, sin entrantes y sin vaivén; tiene que caberles el círculo que barren
                val spinWanted = when {
                    introducesSpinningShape(stage) -> true
                    stage < FIRST_SPINNING_SHAPE_STAGE || !kind.canSpin || rubber || sway != null || introducesMovingHole(stage) -> false
                    else -> rnd.nextFloat() < SPINNING_SHAPE_SHARE
                }
                // Girando puede ir a otro tamaño ([ShapeKind.spinSize]), sin sortear nada más
                val spinner = shape.copy(r = shape.r / kind.size * kind.spinSize)
                val spin = if (!spinWanted) null else NSpin(rnd.nextInt(MIN_SPIN_PERIOD, MAX_SPIN_PERIOD + 1), rnd.nextBoolean())
                    .takeIf { !hasOverlaps(base.copy(shapes = shapes + spinner.copy(spin = it))) }
                if (spin == null && introducesSpinningShape(stage)) continue
                shapes += if (spin != null) spinner.copy(spin = spin) else shape.copy(sway = sway)
                break
            }
        }
        // Un stage que presenta una figura (la goma o el vaivén) no vale sin ella: sin sitio, la candidata se descarta
        if ((introducesShape(stage) || introducesRubberShape(stage) || introducesMovingShape(stage) || introducesSpinningShape(stage)) &&
            shapes.isEmpty()) return base.copy(shapes = listOf(NShape(kinds.last(), holeU, holeV, MIN_SHAPE_R * kinds.last().size, 0f)))
        return base.copy(shapes = shapes)
    }

    /**
     * ¿Cabe todo el recorrido de la figura con vaivén [shape]? Sus vértices, en los dos extremos,
     * quedan a [SIDE_MARGIN] de los lados y su centro en la franja [SHAPE_TOP_V]..[SHAPE_BOTTOM_V].
     * Cuentan los vértices y no el radio: el rombo, por ejemplo, es mucho más estrecho que alto.
     */
    internal fun swayFits(shape: NShape): Boolean {
        val sway = shape.sway ?: return true
        val us = shape.vertices().map { it.first }
        return us.min() - sway.du >= SIDE_MARGIN && us.max() + sway.du <= 1f - SIDE_MARGIN &&
            shape.v - sway.dv >= SHAPE_TOP_V && shape.v + sway.dv <= SHAPE_BOTTOM_V
    }

    /** Figuras que ya pueden salir en un stage, en el orden en que se estrenaron. */
    fun shapeKindsFor(stage: Int): List<ShapeKind> =
        if (stage < FIRST_SHAPE_STAGE) emptyList()
        else ShapeKind.entries.take((stage - FIRST_SHAPE_STAGE) / SHAPE_STAGE_STEP + 1)

    /** ¿Es uno de los dos stages en los que se presentan los tablones móviles? */
    fun introducesMovingPlank(stage: Int) = stage in FIRST_MOVING_PLANK_STAGE..FIRST_MOVING_PLANK_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presentan los inclinados móviles? */
    fun introducesMovingSlope(stage: Int) = stage in FIRST_MOVING_SLOPE_STAGE..FIRST_MOVING_SLOPE_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presentan las clavijas móviles? */
    fun introducesMovingPeg(stage: Int) = stage in FIRST_MOVING_PEG_STAGE..FIRST_MOVING_PEG_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presentan los rebotadores móviles? */
    fun introducesMovingBumper(stage: Int) = stage in FIRST_MOVING_BUMPER_STAGE..FIRST_MOVING_BUMPER_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presenta la clavija guardiana en órbita? */
    fun introducesOrbitingPeg(stage: Int) = stage in FIRST_ORBIT_PEG_STAGE..FIRST_ORBIT_PEG_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presenta el rebotador guardián en órbita? */
    fun introducesOrbitingBumper(stage: Int) = stage in FIRST_ORBIT_BUMPER_STAGE..FIRST_ORBIT_BUMPER_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presentan los molinillos? */
    fun introducesSpinningShape(stage: Int) = stage in FIRST_SPINNING_SHAPE_STAGE..FIRST_SPINNING_SHAPE_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presenta el agujero móvil? */
    fun introducesMovingHole(stage: Int) = stage in FIRST_MOVING_HOLE_STAGE..FIRST_MOVING_HOLE_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presentan las figuras móviles? */
    fun introducesMovingShape(stage: Int) = stage in FIRST_MOVING_SHAPE_STAGE..FIRST_MOVING_SHAPE_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presentan las figuras de goma? */
    fun introducesRubberShape(stage: Int) = stage in FIRST_RUBBER_SHAPE_STAGE..FIRST_RUBBER_SHAPE_STAGE + 1

    /** ¿Es uno de los dos stages en los que se presenta una figura nueva? */
    fun introducesShape(stage: Int): Boolean =
        stage >= FIRST_SHAPE_STAGE && (stage - FIRST_SHAPE_STAGE) % SHAPE_STAGE_STEP < 2 &&
            (stage - FIRST_SHAPE_STAGE) / SHAPE_STAGE_STEP < ShapeKind.entries.size
}

/** Clavija en píxeles. */
data class Peg(val center: Offset, val radius: Float)

/** Tablón inclinado en píxeles: una cápsula, el segmento de [a] a [b] engordado [radius]. */
data class Slope(val a: Offset, val b: Offset, val radius: Float)

/**
 * Figura geométrica en píxeles: sus vértices, en orden. Si es de goma ([rubber]), despide la bola
 * como un rebotador. [pivot] es el eje sobre el que gira un molinillo, para pintarlo; null si no gira.
 */
data class Polygon(val points: List<Offset>, val rubber: Boolean = false, val pivot: Offset? = null)

/**
 * Giro en píxeles de un molinillo alrededor de [pivot]: una vuelta cada [period] frames. Con la y
 * hacia abajo, un ángulo positivo gira en el sentido de las agujas del reloj.
 */
data class Spin(val pivot: Offset, val period: Int, val clockwise: Boolean = true) {
    private val step: Float get() = 2 * PI.toFloat() / period * if (clockwise) 1f else -1f

    /** Lo que ha girado en el frame [frame], en radianes. */
    fun angle(frame: Int): Float = step * frame.mod(period)

    /** El punto [p] (en su sitio del frame 0) girado lo que toca en el frame [frame]. */
    fun turn(p: Offset, frame: Int): Offset = rotate(p, angle(frame))

    /**
     * Velocidad, en px/frame, del punto [p] de la figura tal como está ahora: lo que ha avanzado
     * desde el frame anterior. Crece con la distancia al eje.
     */
    fun velocity(p: Offset): Offset = p - rotate(p, -step)

    private fun rotate(p: Offset, a: Float): Offset {
        val d = p - pivot
        return pivot + Offset(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a))
    }
}

/**
 * Vaivén de un obstáculo móvil en píxeles: se aparta hasta [reach] a cada lado de su sitio, con un
 * movimiento suave (más lento en los extremos), y tarda [period] frames en ir y volver.
 */
data class Sway(val reach: Offset, val period: Int, val phase: Float = 0f) : Motion {
    override fun offset(frame: Int): Offset =
        reach * sin(2 * PI.toFloat() * (frame.mod(period).toFloat() / period + phase))
}

/**
 * Órbita en píxeles: el elemento da vueltas alrededor de un centro, una cada [period] frames.
 * [arm] va del centro al sitio del elemento en el frame 0.
 */
data class Orbit(val arm: Offset, val period: Int, val clockwise: Boolean = true) : Motion {
    override fun offset(frame: Int): Offset {
        // Con la y hacia abajo, un ángulo positivo gira en el sentido de las agujas del reloj
        val a = 2 * PI.toFloat() * frame.mod(period) / period * if (clockwise) 1f else -1f
        return Offset(arm.x * cos(a) - arm.y * sin(a), arm.x * sin(a) + arm.y * cos(a)) - arm
    }
}

/** Movimiento de un obstáculo: cuánto está apartado de su sitio en cada frame del reloj del juego. */
sealed interface Motion {
    fun offset(frame: Int): Offset

    /** Lo que se mueve en el frame [frame], en px/frame. */
    fun velocity(frame: Int): Offset = offset(frame) - offset(frame - 1)
}

/** Portal en píxeles: los centros de los dos aros y su radio. */
data class Portal(val a: Offset, val b: Offset, val radius: Float)

/**
 * Nivel colocado en una pantalla concreta, en píxeles. En una pantalla más alta que 9:16 el marco
 * ocupa todo el alto y recorta los lados; en una más ancha (una tablet, o el móvil en horizontal)
 * ocupa todo el alto y deja franjas a los lados: recortar arriba y abajo dejaría la salida de la
 * bola fuera de la pantalla. La imagen de fondo se dibuja igual.
 *
 * Las paredes son los bordes de lo que se ve del marco ([leftWall], [rightWall]).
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
    val slopes: List<Slope> = emptyList(),
    val pegs: List<Peg> = emptyList(),
    /** Aceleración lateral del viento, en px/frame²; positiva hacia la derecha. */
    val wind: Float = 0f,
    val bumpers: List<Peg> = emptyList(),
    val portal: Portal? = null,
    val shapes: List<Polygon> = emptyList(),
    /**
     * Movimiento de cada tablón de [obstacles], cada inclinado de [slopes], cada clavija de [pegs],
     * cada rebotador de [bumpers] (vaivén u órbita) y cada figura de [shapes], en el mismo orden;
     * null (o sin entrada) para los que están quietos. Esas listas guardan el sitio alrededor del
     * cual se mueve cada uno.
     */
    val plankSways: List<Sway?> = emptyList(),
    val slopeSways: List<Sway?> = emptyList(),
    val pegMotions: List<Motion?> = emptyList(),
    val bumperMotions: List<Motion?> = emptyList(),
    val shapeMotions: List<Motion?> = emptyList(),
    /** Giro de cada figura de [shapes], en el mismo orden; null (o sin entrada) para las que no giran. */
    val shapeSpins: List<Spin?> = emptyList(),
    /** Vaivén del agujero, alrededor de [hole]; null si está quieto. */
    val holeMotion: Sway? = null,
    /**
     * Los dos extremos del carril por el que se desliza un agujero móvil, para pintarlo. A
     * diferencia de [holeMotion], se conserva en el mundo de cada frame ([at]).
     */
    val holeTrack: Pair<Offset, Offset>? = null,
) {
    /** Paredes laterales: los bordes del marco, o los de la pantalla si el marco se sale de ella. */
    val leftWall: Float get() = maxOf(0f, frame.left)
    val rightWall: Float get() = minOf(screenW, frame.right)

    /** ¿Tiene algún obstáculo móvil? */
    val moves: Boolean
        get() = plankSways.any { it != null } || slopeSways.any { it != null } ||
            pegMotions.any { it != null } || bumperMotions.any { it != null } || shapeMotions.any { it != null } ||
            shapeSpins.any { it != null } || holeMotion != null

    /** Vértices de la figura [i] en el frame [frame] del reloj del juego, movida o girada. */
    fun shapePoints(i: Int, frame: Int): List<Offset> {
        val shape = shapes[i]
        shapeSpins.getOrNull(i)?.let { spin -> return shape.points.map { spin.turn(it, frame) } }
        val o = shapeMotions.getOrNull(i)?.offset(frame) ?: return shape.points
        return shape.points.map { it + o }
    }

    /** Velocidad, en el frame [frame], del punto [p] del borde de la figura [i] (que ya está donde toca). */
    fun shapeSurface(i: Int, frame: Int, p: Offset): Offset =
        shapeSpins.getOrNull(i)?.velocity(p) ?: shapeMotions.getOrNull(i)?.velocity(frame) ?: Offset.Zero

    /**
     * El mundo tal y como está en el frame [frame] del reloj del juego: cada obstáculo móvil en el
     * punto de su recorrido que le toca, ya quieto. Es lo que se pinta y lo que ve la física.
     */
    fun at(frame: Int): World = if (!moves) this else copy(
        hole = holeMotion?.let { hole + it.offset(frame) } ?: hole,
        holeMotion = null,
        obstacles = obstacles.mapIndexed { i, r -> plankSways.getOrNull(i)?.let { r.translate(it.offset(frame)) } ?: r },
        slopes = slopes.mapIndexed { i, s ->
            slopeSways.getOrNull(i)?.offset(frame)?.let { Slope(s.a + it, s.b + it, s.radius) } ?: s
        },
        pegs = pegs.mapIndexed { i, p -> pegMotions.getOrNull(i)?.let { Peg(p.center + it.offset(frame), p.radius) } ?: p },
        bumpers = bumpers.mapIndexed { i, b -> bumperMotions.getOrNull(i)?.let { Peg(b.center + it.offset(frame), b.radius) } ?: b },
        shapes = shapes.mapIndexed { i, s -> s.copy(points = shapePoints(i, frame)) },
        plankSways = emptyList(),
        slopeSways = emptyList(),
        pegMotions = emptyList(),
        bumperMotions = emptyList(),
        shapeMotions = emptyList(),
        shapeSpins = emptyList(),
    )

    companion object {
        const val FRAME_ASPECT = 9f / 16f

        fun of(level: LevelSpec, screenW: Float, screenH: Float): World {
            // Siempre todo el alto: en una pantalla más estrecha sobran los lados del marco y en
            // una más ancha sobra pantalla a los lados
            val frameH = screenH
            val frameW = screenH * FRAME_ASPECT
            val frame = Rect(Offset((screenW - frameW) / 2, (screenH - frameH) / 2),
                Size(frameW, frameH))
            fun at(u: Float, v: Float) = Offset(frame.left + u * frameW, frame.top + v * frameH)
            fun orbit(u: Float, v: Float, orbit: NOrbit?): Motion? =
                orbit?.let { Orbit(at(u, v) - at(it.u, it.v), it.period, it.clockwise) }
            // El recorrido de un círculo va en anchos de marco, sea horizontal o vertical
            fun roundSway(sway: NSway?): Motion? = sway?.let {
                Sway(if (it.vertical) Offset(0f, it.travel * frameW) else Offset(it.travel * frameW, 0f), it.period, it.phase)
            }
            // Las constantes físicas se pensaron para un marco de 2400 px de alto
            val unit = frameH / 2400f
            val gravity = 0.4f * unit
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
                gravity = gravity,
                maxLaunchSpeed = 55f * unit,
                slopes = level.slopes.map { Slope(at(it.u1, it.v1), at(it.u2, it.v2), it.h * frameH / 2) },
                pegs = level.pegs.map { Peg(at(it.u, it.v), it.r * frameW) },
                wind = level.wind * gravity,
                bumpers = level.bumpers.map { Peg(at(it.u, it.v), it.r * frameW) },
                portal = level.portal?.let { Portal(at(it.u1, it.v1), at(it.u2, it.v2), it.r * frameW) },
                shapes = level.shapes.map { shape ->
                    Polygon(shape.vertices().map { (u, v) -> at(u, v) }, shape.rubber, pivot = shape.spin?.let { at(shape.u, shape.v) })
                },
                shapeSpins = level.shapes.map { shape -> shape.spin?.let { Spin(at(shape.u, shape.v), it.period, it.clockwise) } },
                plankSways = level.obstacles.map { p ->
                    p.sway?.let { Sway(Offset(it.travel * frameW, 0f), it.period, it.phase) }
                },
                pegMotions = level.pegs.map { orbit(it.u, it.v, it.orbit) ?: roundSway(it.sway) },
                bumperMotions = level.bumpers.map { orbit(it.u, it.v, it.orbit) ?: roundSway(it.sway) },
                shapeMotions = level.shapes.map { roundSway(it.sway) },
                holeMotion = level.holeSway?.let { Sway(Offset(it.travel * frameW, 0f), it.period, it.phase) },
                holeTrack = level.holeSway?.let {
                    at(level.holeU - it.travel, level.holeV) to at(level.holeU + it.travel, level.holeV)
                },
                slopeSways = level.slopes.map { s ->
                    s.sway?.let {
                        val (du, dv) = s.along(it.travel)
                        Sway(Offset(du * frameW, dv * frameH), it.period, it.phase)
                    }
                },
            )
        }
    }
}

enum class ShotResult { FLYING, HOLED, FELL }

/**
 * [frames] cuenta los frames que lleva el tiro en el aire y [stillFrames] los que lleva seguidos
 * la bola prácticamente parada. [bounces] son los choques con paredes y obstáculos (una bola que
 * rueda o se queda posada sobre uno cuenta un solo choque: [touching] dice que sigue en contacto
 * con un obstáculo y [onWall], con una pared),
 * [portalTrips] las veces que ha cruzado el portal e [inPortal] que sigue dentro de uno de sus aros.
 * [launchedAt] es el frame del reloj del juego en el que salió el tiro: de él depende dónde estaba
 * cada obstáculo móvil.
 */
data class Ball(
    val pos: Offset,
    val vel: Offset,
    val frames: Int = 0,
    val stillFrames: Int = 0,
    val bounces: Int = 0,
    val portalTrips: Int = 0,
    val inPortal: Boolean = false,
    val touching: Boolean = false,
    val launchedAt: Int = 0,
    val onWall: Boolean = false,
) {
    /** Frame del reloj del juego en el que está la bola. */
    val clock: Int get() = launchedAt + frames
}

/** Cómo acabó un tiro completo: resultado, choques por el camino y frames que duró. */
data class Flight(val result: ShotResult, val bounces: Int, val frames: Int)

object Physics {
    /** Velocidad (px/frame) por cada px de arrastre del tirachinas. */
    const val DRAG_TO_VELOCITY = 0.15f

    /**
     * Un tiro que sigue en el aire tras estos frames (15 s) se da por perdido. Es una red de
     * seguridad: sin ella, una bola que se quedara botando en un rincón bloquearía el juego.
     */
    const val MAX_SHOT_FRAMES = 900

    /**
     * Una bola puede quedarse posada encima de un tablón. Si pasa [REST_FRAMES] frames seguidos
     * (0.75 s) más lenta que [REST_SPEED] veces la gravedad, el tiro se da por perdido sin esperar
     * al límite de tiempo.
     */
    const val REST_FRAMES = 45
    const val REST_SPEED = 4f

    /** Parte de la velocidad de choque que conserva la bola al rebotar en un obstáculo. */
    const val BOUNCE = 0.8f

    /**
     * Contactos de la bola con una misma figura que se resuelven en un frame: dos lados de un
     * entrante y una vuelta más por si al salir del segundo vuelve a pisar el primero. Un contacto
     * solo cuenta a partir del segundo si la bola se hunde más de [SHAPE_SLOP] radios.
     */
    const val SHAPE_CONTACTS = 3
    const val SHAPE_SLOP = 0.001f

    /**
     * Un rebotador devuelve la bola con [BUMPER_BOUNCE] veces la velocidad del choque, y como
     * mínimo con [BUMPER_KICK] veces la velocidad máxima de lanzamiento. La bola nunca sale de él
     * más rápida que [BUMPER_MAX_SPEED] veces esa velocidad máxima, para que no se embale.
     */
    const val BUMPER_BOUNCE = 1.3f
    const val BUMPER_KICK = 0.3f
    const val BUMPER_MAX_SPEED = 1.1f

    /**
     * Un portal deja de funcionar para una bola que ya lo ha cruzado estas veces: con un aro
     * encima del otro, la bola caería de uno a otro sin parar.
     */
    const val MAX_PORTAL_TRIPS = 3

    /** Velocidad de salida al soltar el tirachinas, limitada a [World.maxLaunchSpeed]. */
    /** A cuántos radios de la bola, como mucho, hay que apoyar el dedo para agarrarla. */
    const val GRAB_RADII = 3f

    /**
     * ¿Agarra la bola un dedo que se apoya en [touch]? Se mira dónde se apoya, no dónde está
     * cuando se reconoce el arrastre: con la app perdiendo frames, para entonces ya puede ir lejos.
     */
    fun grabsBall(world: World, ball: Offset, touch: Offset): Boolean =
        (touch - ball).getDistance() < world.ballRadius * GRAB_RADII

    fun launchVelocity(world: World, dragStart: Offset, dragEnd: Offset): Offset {
        val v = (dragStart - dragEnd) * DRAG_TO_VELOCITY
        val speed = v.getDistance()
        return if (speed > world.maxLaunchSpeed) v * (world.maxLaunchSpeed / speed) else v
    }

    private fun closestOnSegment(a: Offset, b: Offset, p: Offset): Offset {
        val ab = b - a
        val len2 = ab.x * ab.x + ab.y * ab.y
        val t = if (len2 == 0f) 0f else (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / len2).coerceIn(0f, 1f)
        return a + ab * t
    }

    /** Punto del contorno de un polígono más cercano a [p]. */
    private fun closestOnPolygon(points: List<Offset>, p: Offset): Offset {
        var best = points[0]
        var bestDist = Float.MAX_VALUE
        for (i in points.indices) {
            val c = closestOnSegment(points[i], points[(i + 1) % points.size], p)
            val d = (p - c).getDistance()
            if (d < bestDist) { bestDist = d; best = c }
        }
        return best
    }

    /** ¿Está [p] dentro del polígono? (Regla par-impar: vale para cualquier orden de los vértices.) */
    private fun isInside(points: List<Offset>, p: Offset): Boolean {
        var inside = false
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            if ((a.y > p.y) != (b.y > p.y) && p.x < a.x + (b.x - a.x) * (p.y - a.y) / (b.y - a.y)) inside = !inside
        }
        return inside
    }

    /**
     * Choque de la bola con un obstáculo redondo: [center] es el punto del obstáculo más cercano
     * a la bola y [minDist] la distancia a la que se tocan. Devuelve la bola fuera del obstáculo y
     * rebotada según la dirección del contacto, o null si no se tocan.
     *
     * [accel] es la aceleración de la bola (viento y gravedad). Cuando empuja la bola contra el
     * obstáculo (una bola que cae sobre él), la velocidad del choque se corrige: la bola avanza a
     * saltos de un frame, así que al detectar el choque ya se ha hundido un poco y ha ganado una
     * velocidad que en realidad no llevaba al tocar. Sin la corrección cada bote devolvería esa
     * velocidad de más y una bola posada no llegaría a pararse nunca.
     *
     * [surface] es la velocidad del obstáculo si se mueve: el rebote se calcula respecto a él, así
     * que la punta de un tablón que viene hacia la bola la empuja, y uno que se desliza a lo largo
     * de su cara no la arrastra (no hay rozamiento).
     */
    private fun bounceOff(
        pos: Offset, vel: Offset, center: Offset, minDist: Float, accel: Offset, surface: Offset = Offset.Zero,
    ): Ball? {
        val d = pos - center
        val dist = d.getDistance()
        if (dist >= minDist) return null
        val n = if (dist > 0.0001f) d / dist else Offset(0f, -1f)
        val into = -((vel.x - surface.x) * n.x + (vel.y - surface.y) * n.y) // velocidad hacia el obstáculo
        if (into <= 0f) return Ball(center + n * minDist, vel) // ya se aleja
        val push = -(accel.x * n.x + accel.y * n.y)   // aceleración hacia el obstáculo
        val out = if (push <= 0f) -BOUNCE * into else {
            val centered = into - push / 2
            push / 2 - BOUNCE * sqrt((centered * centered - 2 * push * (minDist - dist)).coerceAtLeast(0f))
        }
        return Ball(center + n * minDist, vel + n * (into - out))
    }

    /**
     * Velocidad de la bola despedida por un rebotador o una figura de goma que la toca en la
     * dirección [n] (de la goma hacia la bola) y se mueve a [surface]: [BUMPER_BOUNCE] veces la
     * velocidad del choque, como mínimo [BUMPER_KICK] y como máximo [BUMPER_MAX_SPEED] veces la
     * velocidad máxima de lanzamiento. Null si la bola ya se aleja.
     */
    private fun kick(world: World, vel: Offset, n: Offset, surface: Offset): Offset? {
        val into = -((vel.x - surface.x) * n.x + (vel.y - surface.y) * n.y)
        if (into <= 0f) return null
        val out = maxOf(into * BUMPER_BOUNCE, world.maxLaunchSpeed * BUMPER_KICK)
        var next = vel + n * (into + out)
        val speed = next.getDistance()
        val max = world.maxLaunchSpeed * BUMPER_MAX_SPEED
        if (speed > max) next *= max / speed
        return next
    }

    /** Avanza un frame (~16 ms). El juego y los tests usan exactamente esta función. */
    fun step(world: World, ball: Ball): Pair<Ball, ShotResult> {
        var pos = ball.pos + ball.vel
        val accel = Offset(world.wind, world.gravity)
        var vel = ball.vel + accel
        val frames = ball.frames + 1
        val r = world.ballRadius
        var bounces = ball.bounces
        var hits = 0 // choques de este frame
        var trips = ball.portalTrips
        var inPortal = ball.inPortal

        // Paredes laterales. La bola sale siempre hacia dentro: si un obstáculo la dejó fuera y ya
        // vuelve, no se la manda otra vez contra la pared
        if (pos.x - r < world.leftWall) {
            pos = pos.copy(x = world.leftWall + r); vel = vel.copy(x = abs(vel.x) * 0.7f); hits++
        } else if (pos.x + r > world.rightWall) {
            pos = pos.copy(x = world.rightWall - r); vel = vel.copy(x = -abs(vel.x) * 0.7f); hits++
        }
        // La pared y los obstáculos llevan cada uno su contacto: tocar uno justo después de
        // haber tocado el otro es un rebote nuevo
        if (hits > 0 && !ball.onWall) bounces++

        if (pos.y > world.screenH) return ball.copy(pos = pos, vel = vel, frames = frames, bounces = bounces) to ShotResult.FELL

        val hole = world.holeMotion?.let { world.hole + it.offset(ball.launchedAt + frames) } ?: world.hole
        if (hypot(pos.x - hole.x, pos.y - hole.y) < world.holeRadius) {
            return ball.copy(pos = pos, vel = vel, frames = frames, bounces = bounces) to ShotResult.HOLED
        }

        // Portal: la bola que mete el centro en un aro aparece en el otro, en el mismo punto del
        // aro y con la misma velocidad. No vuelve a cruzar hasta haber salido del todo
        world.portal?.let { portal ->
            val inA = (pos - portal.a).getDistance() < portal.radius
            val inB = (pos - portal.b).getDistance() < portal.radius
            if (inPortal) {
                inPortal = inA || inB
            } else if ((inA || inB) && trips < MAX_PORTAL_TRIPS) {
                pos = if (inA) portal.b + (pos - portal.a) else portal.a + (pos - portal.b)
                trips++
                inPortal = true
            }
        }

        val wallHits = hits
        // Obstáculos: la bola rebota en la dirección del contacto. Un tablón horizontal es, igual
        // que uno inclinado, un segmento engordado con las puntas redondas
        // Los móviles están donde les toca en este frame del reloj del juego
        val time = ball.launchedAt + frames
        for (i in world.obstacles.indices) {
            val sway = world.plankSways.getOrNull(i)
            val obs = if (sway == null) world.obstacles[i] else world.obstacles[i].translate(sway.offset(time))
            val radius = obs.height / 2
            val mid = (obs.left + obs.right) / 2
            val x = pos.x.coerceIn(minOf(obs.left + radius, mid), maxOf(obs.right - radius, mid))
            bounceOff(pos, vel, Offset(x, (obs.top + obs.bottom) / 2), radius + r, accel, sway?.velocity(time) ?: Offset.Zero)
                ?.let { if (it.vel != vel) hits++; pos = it.pos; vel = it.vel }
        }
        for (i in world.pegs.indices) {
            val peg = world.pegs[i]
            val sway = world.pegMotions.getOrNull(i)
            val center = if (sway == null) peg.center else peg.center + sway.offset(time)
            bounceOff(pos, vel, center, peg.radius + r, accel, sway?.velocity(time) ?: Offset.Zero)
                ?.let { if (it.vel != vel) hits++; pos = it.pos; vel = it.vel }
        }
        for (i in world.slopes.indices) {
            val slope = world.slopes[i]
            val sway = world.slopeSways.getOrNull(i)
            val shift = sway?.offset(time) ?: Offset.Zero
            bounceOff(pos, vel, closestOnSegment(slope.a + shift, slope.b + shift, pos), slope.radius + r, accel,
                sway?.velocity(time) ?: Offset.Zero)
                ?.let { if (it.vel != vel) hits++; pos = it.pos; vel = it.vel }
        }
        for (i in world.shapes.indices) {
            val shape = world.shapes[i]
            if (shape.rubber) continue // las de goma, con los rebotadores
            // Donde está en este frame. Si se mueve o gira, el choque se mide respecto al punto del
            // borde que toca: el que viene hacia la bola la empuja
            val points = world.shapePoints(i, time)
            // En el entrante de una cruz o de una estrella la bola toca dos lados a la vez: al
            // sacarla del más cercano puede seguir hundida en el otro, así que se repite. En una
            // figura convexa la segunda vuelta nunca encuentra nada
            for (contact in 0 until SHAPE_CONTACTS) {
                val edge = closestOnPolygon(points, pos)
                val inside = isInside(points, pos)
                if (contact > 0 && !inside && (pos - edge).getDistance() > r * (1f - SHAPE_SLOP)) break
                // Un tiro muy rápido puede meter el centro de la bola dentro de la figura en un solo
                // frame: se saca por el lado más cercano antes de rebotar
                val from = if (!inside) pos else {
                    val out = edge - pos
                    val depth = out.getDistance()
                    edge + (if (depth > 0.0001f) out / depth else Offset(0f, -1f)) * 0.01f
                }
                val hit = bounceOff(from, vel, edge, r, accel, world.shapeSurface(i, time, edge)) ?: break
                if (hit.vel != vel) hits++
                pos = hit.pos; vel = hit.vel
            }
        }
        if (hits > wallHits && !ball.touching) bounces++
        var bumped = false
        for (i in world.bumpers.indices) {
            val bumper = world.bumpers[i]
            val sway = world.bumperMotions.getOrNull(i)
            val center = if (sway == null) bumper.center else bumper.center + sway.offset(time)
            // Si se mueve, el choque se mide respecto a él: uno que viene hacia la bola la alcanza
            val surface = sway?.velocity(time) ?: Offset.Zero
            val d = pos - center
            val dist = d.getDistance()
            val minDist = bumper.radius + r
            if (dist >= minDist) continue
            val n = if (dist > 0.0001f) d / dist else Offset(0f, -1f)
            pos = center + n * minDist
            vel = kick(world, vel, n, surface) ?: continue // ya se aleja
            bumped = true
            bounces++ // un rebotador siempre cuenta: la bola sale despedida
        }
        // Figuras de goma: como un rebotador, en la dirección de la cara que toca. Son convexas,
        // así que basta con un contacto
        for (i in world.shapes.indices) {
            val shape = world.shapes[i]
            if (!shape.rubber) continue
            val points = world.shapePoints(i, time)
            val edge = closestOnPolygon(points, pos)
            val inside = isInside(points, pos)
            val d = if (inside) edge - pos else pos - edge
            val dist = d.getDistance()
            if (!inside && dist >= r) continue
            val n = if (dist > 0.0001f) d / dist else Offset(0f, -1f)
            pos = edge + n * r
            vel = kick(world, vel, n, world.shapeSurface(i, time, edge)) ?: continue
            bumped = true
            bounces++
        }

        val still = if (vel.getDistance() < REST_SPEED * world.gravity) ball.stillFrames + 1 else 0
        val over = frames >= MAX_SHOT_FRAMES || still >= REST_FRAMES
        return Ball(
            pos, vel, frames, still, bounces, trips, inPortal,
            touching = hits > wallHits || bumped, launchedAt = ball.launchedAt, onWall = wallHits > 0,
        ) to if (over) ShotResult.FELL else ShotResult.FLYING
    }

    /**
     * Simula un lanzamiento completo desde la salida y dice cómo acabó. [launchedAt] es el frame
     * del reloj del juego en el que sale: solo importa si hay obstáculos móviles.
     */
    fun fly(world: World, launchVel: Offset, maxFrames: Int = MAX_SHOT_FRAMES, launchedAt: Int = 0): Flight {
        var ball = Ball(world.start, launchVel, launchedAt = launchedAt)
        repeat(maxFrames) {
            val (next, result) = step(world, ball)
            ball = next
            if (result != ShotResult.FLYING) return Flight(result, ball.bounces, ball.frames)
        }
        return Flight(ShotResult.FELL, ball.bounces, ball.frames)
    }

    /** Simula un lanzamiento completo desde la salida. */
    fun simulate(world: World, launchVel: Offset, maxFrames: Int = MAX_SHOT_FRAMES): ShotResult =
        fly(world, launchVel, maxFrames).result
}

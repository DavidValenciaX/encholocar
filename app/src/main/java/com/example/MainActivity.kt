package com.example

import android.content.Context
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class GameState { WAITING, AIMING, MOVING, LEVEL_CLEARED, GAME_OVER }

const val CHECKPOINT_INTERVAL = 5

/** Stage de checkpoint al que se vuelve tras un game over: 1, 6, 11, ... */
fun checkpointFor(stage: Int) = ((stage - 1) / CHECKPOINT_INTERVAL) * CHECKPOINT_INTERVAL + 1

const val DEV_MODE_STATUS = "🛠️ Modo dev: boceto del puesto, sin IA"

/**
 * ¿Arranca la app en modo dev? En modo dev no se genera ninguna imagen: cada nivel se ve con su
 * boceto, para trabajar en la estructura de los niveles sin esperar ni gastar saldo.
 *
 * Solo existe en builds debug. [flag] es DEV_MODE del .env y [extra] el extra "dev" del intent,
 * que manda si viene.
 */
fun devModeFor(debug: Boolean, flag: String, extra: Boolean?): Boolean =
    debug && (extra ?: flag.trim().equals("true", ignoreCase = true))

/** Colores de las chispas de celebración, uno por cada tinte de [Effects.TINTS]. */
private val SPARK_COLORS = listOf(
    Color(0xFFF1C40F), Color(0xFFE74C3C), Color(0xFF2ECC71), Color(0xFF3498DB), Color.White,
)

private val WIND_COLOR = Color(0xFF7FDBFF)

/** Las ráfagas van casi blancas, sin borde. */
private val GUST_COLOR = Color(0xFFF2FBFF)

/**
 * Indicador del viento: una fila de flechas que apuntan hacia donde empuja. Cuanto más fuerte
 * sopla, más flechas se encienden ([Effects.windArrows]); las demás quedan apagadas de fondo.
 */
@Composable
fun WindIndicator(wind: Float, modifier: Modifier = Modifier) {
    val description = Effects.windDescription(wind) ?: return
    val arrows = Effects.windArrows(wind)
    Canvas(
        modifier.size(width = 13.dp * arrows.size, height = 18.dp)
            .semantics { contentDescription = description }
    ) {
        val step = size.width / arrows.size
        // Punta de la flecha hacia donde empuja el viento
        val (tail, tip) = if (wind > 0f) 0.25f to 0.75f else 0.75f to 0.25f
        arrows.forEachIndexed { i, lit ->
            val x = i * step
            val path = Path().apply {
                moveTo(x + step * tail, size.height * 0.12f)
                lineTo(x + step * tip, size.height * 0.5f)
                lineTo(x + step * tail, size.height * 0.88f)
            }
            drawPath(
                path,
                color = if (lit) WIND_COLOR else Color.White.copy(alpha = 0.25f),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

/**
 * Mueve y apaga las chispas de [sparks] frame a frame, mientras quede alguna.
 *
 * Es un único bucle que espera a que haya chispas, y no un efecto que se relanza cuando la
 * pantalla ve aparecer la primera: si un rebote añadía chispas en el mismo instante en que se
 * apagaban las anteriores, la pantalla no llegaba a ver la lista vacía, el efecto no se
 * relanzaba y las chispas se quedaban congeladas para siempre.
 */
@Composable
internal fun SparkAnimation(sparks: MutableState<List<Spark>>, gravity: Float) {
    val currentGravity by rememberUpdatedState(gravity)
    LaunchedEffect(sparks) {
        while (isActive) {
            snapshotFlow { sparks.value.isNotEmpty() }.first { it }
            while (sparks.value.isNotEmpty()) {
                delay(16L)
                sparks.value = Effects.step(sparks.value, currentGravity)
            }
        }
    }
}

/**
 * Pinta una ráfaga de viento: una cinta clara y afilada ([Effects.gustOutline]) de [width] px en
 * su parte más gruesa.
 */
private fun DrawScope.drawGust(gust: Gust, width: Float) {
    if (gust.alpha <= 0.01f) return
    val length = gust.length * size.width
    val outline = Effects.gustOutline(gust.shape, gust.from, gust.to, width / length)
    if (outline.isEmpty()) return
    val dir = if (gust.toRight) 1f else -1f
    val origin = Offset(gust.u * size.width, gust.v * size.height)
    val path = Path().apply {
        outline.forEachIndexed { i, p ->
            val x = origin.x + dir * p.x * length
            val y = origin.y + p.y * length
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    drawPath(path, color = GUST_COLOR.copy(alpha = gust.alpha.coerceIn(0f, 1f)))
}

/** Intentos por nivel. En modo dev no se gastan. */
const val ATTEMPTS = 3

/** Lo que muestra el marcador de intentos; en modo dev son infinitos. */
fun attemptsLabel(attemptsLeft: Int, devMode: Boolean) = "Intentos: " + if (devMode) "∞" else attemptsLeft

/** Aviso mientras se calcula el nivel de un stage. */
fun preparingLabel(stage: Int) = "Preparando stage $stage…"

private val levelLoader = LevelLoader()

/**
 * Calcula el nivel fuera del hilo principal: hay que medir muchas candidatas y en un móvil puede
 * tardar segundos, lo bastante para que Android dé la app por colgada si se hace en el principal.
 * Los stages que se piden y se dejan de esperar no se siguen calculando ([LevelLoader]).
 */
suspend fun loadLevelInBackground(stage: Int): LevelSpec = levelLoader.load(stage)

/** Los avisos siempre en el hilo principal, se llame desde donde se llame (un Toast lo exige). */
private suspend fun toast(context: Context, text: String, duration: Int = Toast.LENGTH_LONG) =
    withContext(Dispatchers.Main.immediate) { Toast.makeText(context, text, duration).show() }

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    // Solo en debug: empezar en otro stage, saltar los N primeros modelos de la cadena para probar
    // los de reserva (skipModels 1 salta Cloudflare; 2, también FLUX 3) y/o
    // forzar el modo dev (true: bocetos sin IA; false: fondos con IA), p. ej.
    //   adb shell am start -n com.example/.MainActivity --ei stage 4 --ei skipModels 1 --ez dev false
    val startStage = if (BuildConfig.DEBUG) intent.getIntExtra("stage", 1).coerceAtLeast(1) else 1
    if (BuildConfig.DEBUG) AiBackground.debugSkipProviders = intent.getIntExtra("skipModels", 0)
    val devExtra = if (intent.hasExtra("dev")) intent.getBooleanExtra("dev", false) else null
    val devMode = devModeFor(BuildConfig.DEBUG, BuildConfig.DEV_MODE, devExtra)
    setContent {
      MyApplicationTheme {
        EncholocarApp(startStage, devMode, admin = BuildConfig.DEBUG)
      }
    }
  }
}

/**
 * [devMode]: no genera fondos ni texturas; muestra el boceto del puesto con los elementos en color
 * liso, la dificultad medida del nivel y botones
 * para saltar de stage, y los intentos son infinitos.
 *
 * [admin]: añade el botón que abre la pantalla de administración ([AdminScreen]), para repasar y
 * regenerar los fondos y las texturas. Solo se activa en builds debug.
 *
 * El nivel de cada stage se pide con [loadLevel], que no bloquea: mientras llega se sigue viendo
 * (y jugando) el stage anterior. [loadLevel] solo se sustituye en los tests.
 */
@Composable
fun EncholocarApp(
    startStage: Int = 1,
    devMode: Boolean = false,
    admin: Boolean = false,
    loadLevel: suspend (Int) -> LevelSpec = ::loadLevelInBackground,
) {
    // Stage pedido; el que se ve es el de `level`, que va detrás mientras se calcula el nuevo
    var targetStage by remember { mutableIntStateOf(startStage) }
    var level by remember { mutableStateOf(LevelManager.cached(startStage)) }
    var adminOpen by remember { mutableStateOf(false) }
    // Sube al salir de la administración si cambió algún fondo o textura: el juego los recarga
    var assetsVersion by remember { mutableIntStateOf(0) }
    var assetsChanged by remember { mutableStateOf(false) }
    fun closeAdmin() {
        adminOpen = false
        if (assetsChanged) assetsVersion++
        assetsChanged = false
    }

    LaunchedEffect(targetStage) {
        level = LevelManager.cached(targetStage) ?: loadLevel(targetStage)
        // El siguiente se prepara mientras se juega este
        if (LevelManager.cached(targetStage + 1) == null) loadLevel(targetStage + 1)
    }

    val shown = level
    if (shown == null) {
        Box(Modifier.fillMaxSize().background(Color(0xFF2C3E50)), contentAlignment = Alignment.Center) {
            Text(preparingLabel(targetStage), color = Color.White, fontSize = 20.sp)
        }
    } else {
        GameScreen(shown, targetStage, devMode, assetsVersion, loadLevel) { targetStage = it.coerceAtLeast(1) }
    }

    if (admin) {
        if (adminOpen) {
            // Encima del juego, que sigue montado debajo para no perder la partida
            AdminScreen(
                startStage = targetStage,
                loadLevel = loadLevel,
                onClose = { closeAdmin() },
                onPlay = { targetStage = it; closeAdmin() },
                onAssetsChanged = { assetsChanged = true },
            )
        } else {
            Box(Modifier.fillMaxSize().systemBarsPadding().padding(8.dp), contentAlignment = Alignment.TopEnd) {
                TextButton(onClick = { adminOpen = true }) { Text(ADMIN_BUTTON, color = Color.White) }
            }
        }
    }
}

/** El juego en el nivel [level]. [targetStage] es el stage pedido con [goTo], si aún no ha llegado. */
@Composable
private fun GameScreen(
    level: LevelSpec,
    targetStage: Int,
    devMode: Boolean,
    assetsVersion: Int,
    loadLevel: suspend (Int) -> LevelSpec,
    goTo: (Int) -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var screenW by remember { mutableFloatStateOf(1000f) }
    var screenH by remember { mutableFloatStateOf(2000f) }

    val stage = level.stage
    // Estrellas y racha de la partida
    var progress by remember { mutableStateOf(Progress()) }
    // Estrellas del nivel que se acaba de ganar y lo que se celebra de él
    var wonStars by remember { mutableIntStateOf(0) }
    var praise by remember { mutableStateOf(emptyList<String>()) }
    // Solo adorno: chispas de celebración y estela de la bola
    val sparkState = remember { mutableStateOf(emptyList<Spark>()) }
    var sparks by sparkState
    var trail by remember { mutableStateOf(emptyList<Offset>()) }
    // Se incrementa en cada reinicio para regenerar el nivel aunque el stage no cambie
    var runId by remember { mutableIntStateOf(0) }
    // Mayor checkpoint ya anunciado, para no repetir el aviso al reiniciar en él
    var lastCheckpointToast by remember { mutableIntStateOf(1) }
    // El nivel, colocado en la pantalla actual
    val world = remember(level, screenW, screenH) { World.of(level, screenW, screenH) }
    var gameState by remember { mutableStateOf(GameState.WAITING) }

    var ball by remember { mutableStateOf(Ball(Offset(500f, 1800f), Offset.Zero)) }
    // Reloj del juego, en frames: mueve los obstáculos móviles, también entre tiro y tiro
    var clock by remember { mutableIntStateOf(0) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    var dragEnd by remember { mutableStateOf(Offset.Zero) }
    var attemptsLeft by remember { mutableIntStateOf(ATTEMPTS) }
    // Solo se enseña en modo dev, donde fallar no gasta intentos: tiros fallados en este nivel
    var misses by remember { mutableIntStateOf(0) }
    var background by remember { mutableStateOf<ImageBitmap?>(null) }
    // Texturas de los elementos; mientras no llegan (o en modo dev) se pintan en color liso
    var textures by remember { mutableStateOf(AiBackground.Textures.NONE) }
    val brushes = remember(textures, world.frame.width) { levelBrushes(textures, world.frame.width) }
    var bgStatus by remember { mutableStateOf<String?>(null) }
    // Un stage es "virgen" si nadie le ha generado fondo todavía
    var isVirginStage by remember { mutableStateOf(false) }
    // Solo en modo dev: dificultad medida del nivel
    var devInfo by remember { mutableStateOf<String?>(null) }

    // Inicializar nivel
    LaunchedEffect(stage, runId, screenW, screenH) {
        if (screenW > 0) {
            ball = Ball(world.start, Offset.Zero)
            gameState = GameState.WAITING
            attemptsLeft = ATTEMPTS
            misses = 0
            trail = emptyList()
            if (stage == checkpointFor(stage) && stage > lastCheckpointToast) {
                lastCheckpointToast = stage
                toast(context, "🚩 ¡Checkpoint alcanzado! Stage $stage")
            }
        }
    }

    // Fondo IA: si ya existe se reutiliza (stage descubierto); si no, el stage es virgen y se
    // genera una sola vez. Solo depende del stage: reiniciar el mismo stage no lo repite.
    // Las texturas de los elementos se comparten entre stages: solo se generan las que falten.
    // Después se adelantan las del stage siguiente; si se llega a él mientras aún se generan, se
    // espera a esas mismas peticiones en vez de repetirlas.
    // En modo dev no se toca la caché ni se llama a ningún modelo: boceto del puesto y colores lisos.
    LaunchedEffect(stage, devMode, assetsVersion) {
        background = null
        bgStatus = null
        devInfo = null
        if (devMode) {
            isVirginStage = false
            textures = AiBackground.Textures.NONE
            background = AiBackground.sketch()
            bgStatus = DEV_MODE_STATUS
            devInfo = withContext(Dispatchers.Default) { Difficulty.summary(level) }
            return@LaunchedEffect
        }
        background = AiBackground.loadCached(context, stage)
        textures = AiBackground.loadCachedTextures(context, stage)
        isVirginStage = background == null
        if (!isVirginStage) {
            toast(context, "Nivel $stage (ya descubierto)", Toast.LENGTH_SHORT)
        } else {
            toast(context, "🌟 ¡Nivel $stage VIRGEN! Generando fondo con IA...")
            bgStatus = "🌟 Nivel Virgen - Fondo IA Generándose..."
        }
        var error: String? = null
        if (isVirginStage) {
            try {
                background = AiBackground.background(context, level)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Encholocar", "Error generando el fondo del stage $stage", e)
                error = "⚠️ Error al generar fondo: ${e.message}"
                bgStatus = error
            }
        }
        // Si falta alguna textura se genera ahora; la que falle se queda en color liso
        if (!textures.complete) textures = AiBackground.generateTextures(context, stage)
        if (isVirginStage && error == null) bgStatus = "🌟 Fondo IA generado"
        // Con lo de este stage ya listo, se adelanta el fondo y las texturas del siguiente para
        // que al pasar de nivel no haya que esperar a los modelos
        AiBackground.prepare(context, loadLevel(stage + 1))
    }

    // Entre tiro y tiro el reloj avanza solo, al ritmo de la física. Durante el tiro lo lleva la
    // bola, para que los obstáculos se vean justo donde choca con ellos
    val flying = gameState == GameState.MOVING
    LaunchedEffect(world.moves, flying) {
        if (world.moves && !flying) {
            while (isActive) {
                delay(16L)
                clock++
            }
        }
    }

    // Físicas (Game Loop simple)
    LaunchedEffect(gameState) {
        if (gameState == GameState.MOVING) {
            while (isActive && gameState == GameState.MOVING) {
                delay(16L) // ~60fps
                
                val (next, result) = Physics.step(world, ball)
                if (next.bounces > ball.bounces) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    sparks = sparks + Effects.burst(next.pos, Effects.BOUNCE_SPARKS, world.ballRadius * 0.25f, next.frames)
                }
                ball = next
                clock = next.clock
                trail = Effects.trail(trail, next.pos)
                when (result) {
                    ShotResult.HOLED -> {
                        wonStars = Stars.earned(misses, next.bounces, level.challenge)
                        praise = Stars.praise(misses, next.bounces, level.challenge)
                        progress = progress.afterWin(stage, wonStars, firstTry = misses == 0)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        // Desde donde está el agujero en ese momento, por si se mueve
                        sparks = sparks + Effects.burst(world.at(next.clock).hole, Effects.HOLE_SPARKS, world.ballRadius * 0.6f, stage)
                        trail = emptyList()
                        gameState = GameState.LEVEL_CLEARED
                    }
                    ShotResult.FELL -> {
                        misses++
                        trail = emptyList()
                        // En modo dev se prueba el nivel las veces que haga falta
                        if (!devMode) attemptsLeft--
                        if (attemptsLeft <= 0) {
                            progress = progress.afterGameOver()
                            gameState = GameState.GAME_OVER
                        } else {
                            ball = Ball(world.start, Offset.Zero)
                            gameState = GameState.WAITING
                        }
                    }
                    ShotResult.FLYING -> Unit
                }
            }
        }
    }

    // Ráfagas de viento: solo adorno, en bucle mientras el nivel tenga viento
    val gustPhase = if (Effects.windLevel(level.wind) > 0) {
        rememberInfiniteTransition(label = "viento").animateFloat(
            initialValue = 0f, targetValue = 1f, label = "ráfagas",
            animationSpec = infiniteRepeatable(tween(Effects.gustPeriodMillis(level.wind), easing = LinearEasing)),
        )
    } else null

    // Las chispas siguen cayendo aunque el tiro haya terminado
    SparkAnimation(sparkState, world.gravity)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isVirginStage) Color(0xFF1E2838) else Color(0xFF2C3E50))
    ) {
        Canvas(modifier = Modifier
            .fillMaxSize()
            // El tamaño se toma al colocar el lienzo, no al dibujarlo: no depende de que se pinte
            .onSizeChanged {
                screenW = it.width.toFloat()
                screenH = it.height.toFloat()
            }
            .pointerInput(world) {
                awaitEachGesture {
                    // Se mira dónde se apoya el dedo, no dónde va cuando se reconoce el arrastre:
                    // si la app pierde frames, para entonces ya está lejos de la bola
                    val down = awaitFirstDown()
                    if (gameState != GameState.WAITING || !Physics.grabsBall(world, ball.pos, down.position)) {
                        return@awaitEachGesture
                    }
                    val first = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    if (first == null || gameState != GameState.WAITING) return@awaitEachGesture
                    gameState = GameState.AIMING
                    dragStart = ball.pos
                    dragEnd = first.position
                    val released = try {
                        drag(first.id) {
                            dragEnd = it.position
                            it.consume()
                        }
                    } catch (e: CancellationException) {
                        // El nivel cambió a medio apuntar: no se queda apuntando para siempre
                        if (gameState == GameState.AIMING) gameState = GameState.WAITING
                        throw e
                    }
                    if (gameState == GameState.AIMING) {
                        if (released) {
                            // Sling-shot (tirachinas)
                            ball = Ball(dragStart, Physics.launchVelocity(world, dragStart, dragEnd), launchedAt = clock)
                            gameState = GameState.MOVING
                        } else {
                            // El sistema se quedó con el gesto (p. ej. la navegación por gestos
                            // al tirar hasta el borde de abajo): no hay tiro
                            gameState = GameState.WAITING
                        }
                    }
                }
            }
        ) {
            // Fondo en el marco 9:16 del nivel (cubre la pantalla, recortando lo que sobre)
            val frame = world.frame
            background?.let { img ->
                drawImage(
                    image = img,
                    dstOffset = IntOffset(frame.left.roundToInt(), frame.top.roundToInt()),
                    dstSize = IntSize(frame.width.roundToInt(), frame.height.roundToInt())
                )
            }

            // El agujero y los obstáculos los pinta el juego, exactamente donde choca la bola
            drawLevel(world.at(clock), brushes)

            // Ráfagas de viento, por detrás de la bola
            gustPhase?.let { phase -> Effects.gusts(level.wind, phase.value).forEach { drawGust(it, world.ballRadius * 0.6f) } }

            // Estela de la bola: más fina y transparente cuanto más vieja
            trail.forEachIndexed { i, p ->
                val age = (i + 1f) / (trail.size + 1f)
                drawCircle(color = Color(0xFFF1C40F).copy(alpha = 0.35f * age), radius = world.ballRadius * age, center = p)
            }

            // Vector de Apuntado (Guía visual Sling-shot)
            if (gameState == GameState.AIMING) {
                drawAim(dragStart, dragStart + (dragStart - dragEnd))
            }
            
            // Dibujar Bola (al encholocar ya está dentro del agujero)
            if (gameState != GameState.LEVEL_CLEARED) {
                Effects.BALL_SHADING.forEach { shade ->
                    drawCircle(
                        color = shade.color,
                        radius = world.ballRadius * shade.radius,
                        center = ball.pos + shade.offset * world.ballRadius,
                    )
                }
            }

            // Chispas de celebración
            sparks.forEach {
                drawCircle(color = SPARK_COLORS[it.tint % SPARK_COLORS.size].copy(alpha = it.life.coerceIn(0f, 1f)),
                    radius = world.ballRadius * 0.28f * (0.5f + it.life / 2), center = it.pos)
            }
        }
        
        // UI Overlay
        Column(
            modifier = Modifier.padding(top = 40.dp, start = 20.dp)
        ) {
            Text("Stage: $stage", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            // En filas, para que el marcador tape lo menos posible de la pared
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Stars.worldLabel(stage), color = Color.LightGray, fontSize = 14.sp)
                Text("⭐ ${progress.total}" + if (progress.streak >= 2) "   🔥 Racha: ${progress.streak}" else "",
                    color = Color(0xFFF1C40F), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(attemptsLabel(attemptsLeft, devMode), color = Color.LightGray, fontSize = 18.sp)
                Text("Checkpoint: Stage ${checkpointFor(stage)}", color = Color.LightGray, fontSize = 14.sp)
            }
            Text(Stars.challengeLabel(level.challenge), color = Color.White, fontSize = 14.sp)
            if (gameState == GameState.MOVING) Text("Rebotes: ${ball.bounces}", color = Color.White, fontSize = 14.sp)
            windLabel(level.wind)?.let {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, color = WIND_COLOR, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    WindIndicator(level.wind)
                }
            }
            if (targetStage != stage) Text(preparingLabel(targetStage), color = Color.White, fontSize = 14.sp)
            bgStatus?.let {
                val isError = it.startsWith("⚠️")
                Text(it, color = if (isError) Color(0xFFE74C3C) else Color(0xFF2ECC71), fontSize = 14.sp)
            }
        }

        // Panel del modo dev, abajo: ahí no tapa el agujero ni los obstáculos
        if (devMode) {
            Column(modifier = Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 24.dp)) {
                Text("Fallos: $misses", color = Color.White, fontSize = 14.sp)
                devInfo?.let { Text(it, color = Color.White, fontSize = 14.sp) }
                // Para repasar la estructura de los niveles sin tener que ganarlos. Cuentan desde el
                // stage pedido: varios toques seguidos avanzan varios stages aunque aún se estén calculando
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { goTo(targetStage - 1) }, enabled = targetStage > 1) { Text("◀ Stage") }
                    Button(onClick = { goTo(targetStage + 1) }) { Text("Stage ▶") }
                }
            }
        }
        
        if (gameState == GameState.LEVEL_CLEARED) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("¡ENCHOLOCADO!", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    Text(Stars.text(wonStars), color = Color(0xFFF1C40F), fontSize = 44.sp)
                    praise.forEach { Text(it, color = Color.White, fontSize = 18.sp) }
                    if (progress.streak >= 2) {
                        Text("🔥 ${progress.streak} seguidos a la primera", color = Color(0xFFFFB25C), fontSize = 18.sp)
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { goTo(stage + 1) }) {
                        Text("Siguiente Nivel")
                    }
                }
            }
        }
        
        if (gameState == GameState.GAME_OVER) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("FIN DEL JUEGO", color = Color.Red, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    val checkpoint = checkpointFor(stage)
                    Spacer(Modifier.height(8.dp))
                    Text("Volverás al checkpoint: Stage $checkpoint", color = Color.White, fontSize = 16.sp)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = {
                        // Cambiar de stage ya reinicia el nivel; en el mismo stage hay que pedirlo
                        if (checkpoint == stage) runId++ else goTo(checkpoint)
                    }) {
                        Text("Reiniciar desde Stage $checkpoint")
                    }
                }
            }
        }
    }
}

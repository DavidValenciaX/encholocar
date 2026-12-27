package io.github.davidvalenciax.encholocar

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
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
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.davidvalenciax.encholocar.ui.theme.GameColors
import io.github.davidvalenciax.encholocar.ui.theme.MyApplicationTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class GameState { WAITING, AIMING, MOVING, LEVEL_CLEARED, GAME_OVER }

const val CHECKPOINT_INTERVAL = 5

/** Stage de checkpoint al que se vuelve tras un game over: 1, 6, 11, ... */
fun checkpointFor(stage: Int) = ((stage - 1) / CHECKPOINT_INTERVAL) * CHECKPOINT_INTERVAL + 1

const val DEV_MODE_STATUS = "🛠️ Modo dev: boceto del puesto, sin IA"

/** Botones del modo dev para saltar de nivel. */
const val PREV_LEVEL = "◀ Nivel"
const val NEXT_LEVEL_DEV = "Nivel ▶"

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

private val WIND_COLOR = GameColors.Wind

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
fun preparingLabel(stage: Int) = "Preparando nivel $stage…"

private val levelLoader = LevelLoader()

/**
 * Calcula el nivel fuera del hilo principal: hay que medir muchas candidatas y en un móvil puede
 * tardar segundos, lo bastante para que Android dé la app por colgada si se hace en el principal.
 * Los stages que se piden y se dejan de esperar no se siguen calculando ([LevelLoader]).
 */
suspend fun loadLevelInBackground(stage: Int): LevelSpec = levelLoader.load(stage)

/** Aviso del estado del fondo: [text], con ruedita si aún se está generando ([busy]). */
private data class BgStatus(val text: String, val busy: Boolean = false, val error: Boolean = false)

/**
 * Los anuncios de la actividad. En los tests que arrancan la actividad de verdad se cambia por
 * uno sin anuncios ([NoAds]), para no cargar el SDK de AdMob ni pedir anuncios.
 */
internal var adsFor: (MainActivity) -> GameAds = { activity ->
  val units = Ads.unitsFor(
    BuildConfig.DEBUG,
    Ads.Units(BuildConfig.ADMOB_APP_ID, BuildConfig.ADMOB_BANNER_ID, BuildConfig.ADMOB_INTERSTITIAL_ID, BuildConfig.ADMOB_REWARDED_ID),
  )
  if (units.any) AdMobAds(activity, units) else NoAds
}

class MainActivity : ComponentActivity() {
  private var ads: GameAds = NoAds

  override fun onDestroy() {
    (ads as? AdMobAds)?.destroy()
    super.onDestroy()
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    // Solo en debug: empezar en otro stage y/o forzar el modo dev (true: bocetos sin IA; false:
    // fondos con IA), p. ej.
    //   adb shell am start -n io.github.davidvalenciax.encholocar/.MainActivity --ei stage 4 --ez dev false
    val startStage = if (BuildConfig.DEBUG) intent.getIntExtra("stage", 1).coerceAtLeast(1) else 1
    val devExtra = if (intent.hasExtra("dev")) intent.getBooleanExtra("dev", false) else null
    val devMode = devModeFor(BuildConfig.DEBUG, BuildConfig.DEV_MODE, devExtra)
    // La partida guardada, para seguir donde se dejó. En modo dev o al elegir stage a mano no se
    // lee ni se escribe: saltar niveles para probarlos no debe pisar la partida de verdad
    val save = if (devMode || (BuildConfig.DEBUG && intent.hasExtra("stage"))) null else GameSave(this)
    val saved = save?.load() ?: SavedGame(startStage)
    // En modo dev no hay anuncios: se trabaja en los niveles sin interrupciones
    ads = if (devMode) NoAds else adsFor(this)
    setContent {
      // Tema oscuro fijo: el juego tiene su propia paleta ([GameColors]), no la del sistema
      MyApplicationTheme(darkTheme = true, dynamicColor = false) {
        EncholocarApp(
          saved.stage, devMode, admin = BuildConfig.DEBUG, ads = ads,
          startProgress = saved.progress, onSave = { save?.save(it) },
        )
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
 *
 * [ads]: el banner de arriba, el intersticial al pasar de nivel (cuando lo permite [Ads.Pacing],
 * con la hora de [now]) y el recompensado para seguir tras quedarse sin intentos.
 *
 * [startProgress] son las estrellas y la racha con las que se empieza, y [onSave] recibe la partida
 * cada vez que cambia lo que hay que conservar al cerrar la app ([SavedGame]).
 */
@Composable
fun EncholocarApp(
    startStage: Int = 1,
    devMode: Boolean = false,
    admin: Boolean = false,
    loadLevel: suspend (Int) -> LevelSpec = ::loadLevelInBackground,
    ads: GameAds = NoAds,
    now: () -> Long = SystemClock::elapsedRealtime,
    startProgress: Progress = Progress(),
    onSave: (SavedGame) -> Unit = {},
) {
    // Stage pedido; el que se ve es el de `level`, que va detrás mientras se calcula el nuevo.
    // Se guardan con la actividad: si Android la recrea (cambio de tema o de idioma, la app
    // cerrada en segundo plano...) la partida sigue donde estaba, con sus estrellas
    var targetStage by rememberSaveable { mutableIntStateOf(startStage) }
    val progress = rememberSaveable(stateSaver = ProgressSaver) { mutableStateOf(startProgress) }
    var level by remember { mutableStateOf(LevelManager.cached(targetStage)) }
    var adminOpen by remember { mutableStateOf(false) }
    var privacyOpen by rememberSaveable { mutableStateOf(false) }
    var reportOpen by rememberSaveable { mutableStateOf(false) }
    // Cuándo salió el último anuncio a pantalla completa: también sobrevive a recrear la actividad
    var pacing by rememberSaveable(stateSaver = PacingSaver) { mutableStateOf(Ads.Pacing()) }
    // Aviso tras reportar una imagen ([ImageReport.result]); se va solo
    var reportMessage by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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
    val overlay = adminOpen || privacyOpen || reportOpen
    // Al superar un nivel: si toca, un intersticial antes de ir al siguiente
    fun advance(next: Int) {
        pacing = pacing.won()
        if (!pacing.interstitialDue(next, now())) {
            targetStage = next
            return
        }
        ads.showInterstitial { seen ->
            if (seen) pacing = pacing.shown(now())
            targetStage = next
        }
    }
    // El banner va arriba, lejos del tirachinas (abajo), y el nivel ocupa el resto de la pantalla
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        if (ads.hasBanner) ads.Banner(visible = !overlay, Modifier.statusBarsPadding())
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .then(if (ads.hasBanner) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)
        ) {
            if (shown == null) {
                LoadingScreen(preparingLabel(targetStage))
            } else {
                GameScreen(
                    shown, targetStage, progress, devMode, debug = admin, assetsVersion, paused = privacyOpen || reportOpen,
                    canContinue = ads.rewardedReady,
                    watchAdToContinue = { done ->
                        ads.showRewarded { rewarded ->
                            if (rewarded) pacing = pacing.shown(now())
                            done(rewarded)
                        }
                    },
                    advance = ::advance,
                    onSave = onSave,
                ) {
                    targetStage = it.coerceAtLeast(1)
                }
            }
            LaunchedEffect(reportMessage) {
                if (reportMessage != null) {
                    delay(Hud.BANNER_MILLIS)
                    reportMessage = null
                }
            }
            GameBanner(reportMessage, Modifier.fillMaxWidth().wrapContentWidth().statusBarsPadding().padding(top = 132.dp))
        }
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
        }
    }

    if (!overlay) {
        // Accesible también en release y mientras se prepara el primer nivel. Reportar solo tiene
        // sentido con un nivel en pantalla y sus imágenes (en modo dev no hay ninguna)
        Box(Modifier.fillMaxSize().systemBarsPadding().padding(8.dp), contentAlignment = Alignment.BottomEnd) {
            CornerMenu(
                buildList {
                    if (admin) add(CornerAction(ADMIN_ICON, ADMIN_BUTTON) { adminOpen = true })
                    if (shown != null && !devMode) add(CornerAction(ImageReport.ICON, ImageReport.OPEN) { reportOpen = true })
                    add(CornerAction(PrivacyPolicy.ICON, PrivacyPolicy.OPEN) { privacyOpen = true })
                },
            )
        }
    }

    if (privacyOpen) PrivacyScreen(onClose = { privacyOpen = false })

    if (reportOpen) {
        ReportScreen(
            onChoose = { choice ->
                reportOpen = false
                val stage = (shown ?: return@ReportScreen).stage
                // Se oculta al momento y el juego la quita; el aviso al backend va después. Siempre
                // en el hilo principal: es el estado que se está pintando
                scope.launch(Dispatchers.Main) {
                    AiBackground.hideReported(context, stage, choice)
                    assetsVersion++
                    reportMessage = ImageReport.result(AiBackground.sendReport(stage, choice))
                }
            },
            onClose = { reportOpen = false },
        )
    }
}

/** La partida ([Progress]) se guarda con la actividad como una lista de números. */
private val ProgressSaver = Saver<Progress, IntArray>(save = { it.toArray() }, restore = { Progress.fromArray(it) })

private val PacingSaver = Saver<Ads.Pacing, LongArray>(save = { it.toArray() }, restore = { Ads.Pacing.fromArray(it) })

/**
 * El juego en el nivel [level]. [targetStage] es el stage pedido con [goTo], si aún no ha llegado.
 * [progress] es la partida, que vive por encima para que no se pierda mientras se carga un nivel.
 *
 * Al ganar, [advance] lleva al nivel siguiente (con un intersticial si toca). Al quedarse sin
 * intentos, si [canContinue] se ofrece una vez por nivel ver un anuncio ([watchAdToContinue]),
 * que si se ve entero devuelve los intentos sin volver al checkpoint.
 */
@Composable
private fun GameScreen(
    level: LevelSpec,
    targetStage: Int,
    progressState: MutableState<Progress>,
    devMode: Boolean,
    debug: Boolean,
    assetsVersion: Int,
    paused: Boolean,
    canContinue: Boolean,
    watchAdToContinue: (done: (rewarded: Boolean) -> Unit) -> Unit,
    advance: (Int) -> Unit,
    onSave: (SavedGame) -> Unit,
    goTo: (Int) -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var screenW by remember { mutableFloatStateOf(1000f) }
    var screenH by remember { mutableFloatStateOf(2000f) }

    val stage = level.stage
    // Estrellas y racha de la partida
    var progress by progressState
    // Lo que va del nivel se guarda con la actividad (rememberSaveable): si Android la recrea, se
    // sigue con los mismos intentos y, si ya se había ganado o perdido, con la misma tarjeta.
    // Rebotes del tiro que entró; de ellos salen las estrellas del nivel y lo que se celebra
    var wonBounces by rememberSaveable { mutableIntStateOf(0) }
    // Aviso pasajero (p. ej. checkpoint alcanzado); se va solo
    var banner by remember { mutableStateOf<String?>(null) }
    // Solo adorno: chispas de celebración y estela de la bola
    val sparkState = remember { mutableStateOf(emptyList<Spark>()) }
    var sparks by sparkState
    var trail by remember { mutableStateOf(emptyList<Offset>()) }
    // Se incrementa en cada reinicio para regenerar el nivel aunque el stage no cambie
    var runId by rememberSaveable { mutableIntStateOf(0) }
    // Partida del nivel ya empezada ("stage/runId"): al recrear la actividad no se vuelve a empezar
    var startedFor by rememberSaveable { mutableStateOf("") }
    // Mayor checkpoint ya anunciado, para no repetir el aviso al reiniciar en él
    var lastCheckpointBanner by rememberSaveable { mutableIntStateOf(1) }
    // El nivel, colocado en la pantalla actual
    val world = remember(level, screenW, screenH) { World.of(level, screenW, screenH) }
    var gameState by rememberSaveable { mutableStateOf(GameState.WAITING) }

    var ball by remember { mutableStateOf(Ball(Offset(500f, 1800f), Offset.Zero)) }
    // Reloj del juego, en frames: mueve los obstáculos móviles, también entre tiro y tiro
    var clock by remember { mutableIntStateOf(0) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    var dragEnd by remember { mutableStateOf(Offset.Zero) }
    var attemptsLeft by rememberSaveable { mutableIntStateOf(ATTEMPTS) }
    // Solo se enseña en modo dev, donde fallar no gasta intentos: tiros fallados en este nivel
    var misses by rememberSaveable { mutableIntStateOf(0) }
    // Si ya se siguió en este nivel viendo un anuncio: solo se ofrece una vez
    var continued by rememberSaveable { mutableStateOf(false) }
    val wonStars = Stars.earned(misses, wonBounces, level.challenge)
    val checklist = Hud.starChecklist(misses, wonBounces, level.challenge)
    var background by remember { mutableStateOf<ImageBitmap?>(null) }
    // Texturas de los elementos; mientras no llegan (o en modo dev) se pintan en color liso
    var textures by remember { mutableStateOf(AiBackground.Textures.NONE) }
    val brushes = remember(textures, world.frame.width) { levelBrushes(textures, world.frame.width) }
    var bgStatus by remember { mutableStateOf<BgStatus?>(null) }
    // Un stage es "virgen" si nadie le ha generado fondo todavía
    var isVirginStage by remember { mutableStateOf(false) }
    // Solo en modo dev: dificultad medida del nivel
    var devInfo by remember { mutableStateOf<String?>(null) }

    // Empezar el nivel: solo al llegar a un stage o al reiniciarlo, no al recrear la actividad
    LaunchedEffect(stage, runId) {
        val run = "$stage/$runId"
        if (startedFor != run) {
            startedFor = run
            gameState = GameState.WAITING
            attemptsLeft = ATTEMPTS
            misses = 0
            continued = false
            if (stage == checkpointFor(stage) && stage > lastCheckpointBanner) {
                lastCheckpointBanner = stage
                banner = Hud.checkpointBanner(stage)
            }
        }
        ball = Ball(world.start, Offset.Zero)
        trail = emptyList()
    }

    // Va después del efecto anterior y lee el estado aquí dentro: al llegar a un nivel nuevo,
    // gameState ya es el suyo y no la victoria del anterior
    LaunchedEffect(stage, gameState, progress) {
        onSave(SavedGame(SavedGame.resumeStage(stage, gameState), progress))
    }

    // Si cambia la pantalla (multiventana, un plegable que se abre, la actividad recreada) el
    // nivel se recoloca, pero no vuelve a empezar: se conservan los intentos y el game over o la
    // victoria. Un tiro a medias se anula sin gastar intento, porque la bola estaba en píxeles
    // de la pantalla anterior
    LaunchedEffect(screenW, screenH) {
        if (gameState == GameState.MOVING || gameState == GameState.AIMING) gameState = GameState.WAITING
        ball = Ball(world.start, Offset.Zero)
        trail = emptyList()
    }

    LaunchedEffect(banner) {
        if (banner != null) {
            delay(Hud.BANNER_MILLIS)
            banner = null
        }
    }

    // Fondo IA: si ya existe se reutiliza (stage descubierto); si no, el stage es virgen y se
    // genera una sola vez. Solo depende del stage: reiniciar el mismo stage no lo repite.
    // Las texturas de los elementos se comparten entre stages: solo se generan las que falten.
    // Las de los stages siguientes se adelantan en otro efecto; si se llega a uno mientras aún se
    // generan, se espera a esas mismas peticiones en vez de repetirlas.
    // En modo dev no se toca la caché ni se llama a ningún modelo: boceto del puesto y colores lisos.
    LaunchedEffect(stage, devMode, assetsVersion) {
        background = null
        bgStatus = null
        devInfo = null
        if (devMode) {
            isVirginStage = false
            textures = AiBackground.Textures.NONE
            background = AiBackground.sketch()
            bgStatus = BgStatus(DEV_MODE_STATUS)
            devInfo = withContext(Dispatchers.Default) { Difficulty.summary(level) }
            return@LaunchedEffect
        }
        background = AiBackground.loadCached(context, stage)
        textures = AiBackground.loadCachedTextures(context, stage)
        isVirginStage = background == null
        // Al jugador solo se le avisa, sin ruido, mientras se pinta un fondo nuevo
        if (isVirginStage) {
            bgStatus = BgStatus(Hud.PAINTING, busy = true)
            try {
                background = AiBackground.background(context, level)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Encholocar", "Error generando el fondo del stage $stage", e)
                bgStatus = BgStatus(Hud.backgroundError(e.message, debug), error = true)
            }
        }
        // Si falta alguna textura se genera ahora; la que falle se queda en color liso
        if (!textures.complete) textures = AiBackground.generateTextures(context, stage)
        if (bgStatus?.busy == true) bgStatus = null
    }

    // Se adelantan el fondo y las texturas de los siguientes stages, para que al pasar de nivel no
    // haya que esperar a los modelos. Va aparte y desde el principio: no espera a lo de este stage
    // ni a que se calculen los niveles siguientes, porque las imágenes solo dependen del número.
    LaunchedEffect(stage, devMode) {
        if (!devMode) AiBackground.prepareAhead(context, stage)
    }

    // Entre tiro y tiro el reloj avanza solo, al ritmo de la física. Durante el tiro lo lleva la
    // bola, para que los obstáculos se vean justo donde choca con ellos
    val flying = gameState == GameState.MOVING
    LaunchedEffect(world.moves, flying, paused) {
        if (world.moves && !flying && !paused) {
            while (isActive) {
                delay(16L)
                clock++
            }
        }
    }

    // Físicas (Game Loop simple)
    LaunchedEffect(gameState, paused) {
        if (gameState == GameState.MOVING && !paused) {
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
                        wonBounces = next.bounces
                        progress = progress.afterWin(stage, Stars.earned(misses, next.bounces, level.challenge), firstTry = misses == 0)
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
                Effects.ballShadow(gameState, world.ballRadius)?.let { offset ->
                    drawCircle(Color.Black.copy(alpha = Sprites.SHADOW_ALPHA), world.ballRadius, ball.pos + offset)
                }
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
        
        // Marcador: solo la barra va arriba, porque justo debajo puede estar el agujero
        TopBar(
            stage, progress.total, progress.streak, attemptsLeft, devMode,
            Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).testTag(TOP_BAR_TAG),
        )

        GameBanner(banner, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 132.dp))

        // Lo que afecta al tiro, abajo a la izquierda, enfrente del menú: por debajo del mostrador
        // (COUNTER_V) nunca hay agujero ni obstáculos. No pasa de la bola, que sale del centro
        val density = LocalDensity.current
        val chipsWidth = with(density) { (world.start.x - world.ballRadius).toDp() } - 16.dp
        Column(
            Modifier.align(Alignment.BottomStart)
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(
                Modifier.widthIn(max = chipsWidth.coerceAtLeast(0.dp)).testTag(SHOT_INFO_TAG),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (targetStage != stage) StatusChip(preparingLabel(targetStage), busy = true)
                bgStatus?.let { StatusChip(it.text, busy = it.busy, error = it.error) }
                WindChip(level.wind)
                ChallengeChip(level.challenge, bounces = if (gameState == GameState.MOVING) ball.bounces else null)
            }
            if (devMode) {
                Column(
                    Modifier.clip(RoundedCornerShape(16.dp)).background(GameColors.Panel).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Fallos: $misses", color = GameColors.Text, fontSize = 13.sp)
                    devInfo?.let { Text(it, color = GameColors.TextMuted, fontSize = 12.sp) }
                    // Para repasar la estructura de los niveles sin tener que ganarlos. Cuentan desde el
                    // stage pedido: varios toques seguidos avanzan varios stages aunque aún se estén calculando
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { goTo(targetStage - 1) }, enabled = targetStage > 1) { Text(PREV_LEVEL) }
                        OutlinedButton(onClick = { goTo(targetStage + 1) }) { Text(NEXT_LEVEL_DEV) }
                    }
                }
            }
        }

        if (gameState == GameState.LEVEL_CLEARED) {
            WinCard(wonStars, checklist, progress.streak) { advance(stage + 1) }
        }

        if (gameState == GameState.GAME_OVER) {
            val checkpoint = checkpointFor(stage)
            val onContinue = if (canContinue && !continued && !devMode) {
                {
                    watchAdToContinue { rewarded ->
                        // Se sigue en este nivel, con los fallos que lleva (la estrella de «a la
                        // primera» ya no se puede ganar) y el reloj donde estaba
                        if (rewarded && gameState == GameState.GAME_OVER) {
                            continued = true
                            attemptsLeft = ATTEMPTS
                            ball = Ball(world.start, Offset.Zero)
                            gameState = GameState.WAITING
                        }
                    }
                }
            } else null
            GameOverCard(checkpoint, progress.total, onContinue) {
                // Cambiar de stage ya reinicia el nivel; en el mismo stage hay que pedirlo
                if (checkpoint == stage) runId++ else goTo(checkpoint)
            }
        }
    }
}

package com.example

import android.content.Context
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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

const val DEV_MODE_STATUS = "🛠️ Modo dev: boceto del nivel, sin IA"

/**
 * ¿Arranca la app en modo dev? En modo dev no se genera ninguna imagen: cada nivel se ve con su
 * boceto, para trabajar en la estructura de los niveles sin esperar ni gastar saldo.
 *
 * Solo existe en builds debug. [flag] es DEV_MODE del .env y [extra] el extra "dev" del intent,
 * que manda si viene.
 */
fun devModeFor(debug: Boolean, flag: String, extra: Boolean?): Boolean =
    debug && (extra ?: flag.trim().equals("true", ignoreCase = true))

/** Los avisos siempre en el hilo principal, se llame desde donde se llame (un Toast lo exige). */
private suspend fun toast(context: Context, text: String, duration: Int = Toast.LENGTH_LONG) =
    withContext(Dispatchers.Main.immediate) { Toast.makeText(context, text, duration).show() }

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    // Solo en debug: empezar en otro stage, saltar FLUX 3 para probar Gemini (el de reserva) y/o
    // forzar el modo dev (true: bocetos sin IA; false: fondos con IA), p. ej.
    //   adb shell am start -n com.example/.MainActivity --ei stage 4 --ei skipModels 1 --ez dev false
    val startStage = if (BuildConfig.DEBUG) intent.getIntExtra("stage", 1).coerceAtLeast(1) else 1
    if (BuildConfig.DEBUG) AiBackground.debugSkipProviders = intent.getIntExtra("skipModels", 0)
    val devExtra = if (intent.hasExtra("dev")) intent.getBooleanExtra("dev", false) else null
    val devMode = devModeFor(BuildConfig.DEBUG, BuildConfig.DEV_MODE, devExtra)
    setContent {
      MyApplicationTheme {
        EncholocarApp(startStage, devMode)
      }
    }
  }
}

/** [devMode]: no genera fondos; muestra el boceto de cada nivel, su dificultad medida y botones para saltar de stage. */
@Composable
fun EncholocarApp(startStage: Int = 1, devMode: Boolean = false) {
    val context = LocalContext.current
    var screenW by remember { mutableFloatStateOf(1000f) }
    var screenH by remember { mutableFloatStateOf(2000f) }
    
    var stage by remember { mutableIntStateOf(startStage) }
    // Se incrementa en cada reinicio para regenerar el nivel aunque el stage no cambie
    var runId by remember { mutableIntStateOf(0) }
    // Mayor checkpoint ya anunciado, para no repetir el aviso al reiniciar en él
    var lastCheckpointToast by remember { mutableIntStateOf(1) }
    // Nivel fijo del stage, colocado en la pantalla actual
    val level = remember(stage) { LevelManager.levelFor(stage) }
    val world = remember(level, screenW, screenH) { World.of(level, screenW, screenH) }
    var gameState by remember { mutableStateOf(GameState.WAITING) }

    var ball by remember { mutableStateOf(Ball(Offset(500f, 1800f), Offset.Zero)) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    var dragEnd by remember { mutableStateOf(Offset.Zero) }
    var attemptsLeft by remember { mutableIntStateOf(3) }
    var background by remember { mutableStateOf<ImageBitmap?>(null) }
    var bgStatus by remember { mutableStateOf<String?>(null) }
    // Un stage es "virgen" si nadie le ha generado fondo todavía
    var isVirginStage by remember { mutableStateOf(false) }
    // Solo en modo dev: dificultad medida del nivel
    var devInfo by remember { mutableStateOf<String?>(null) }

    // Calcular un nivel lleva su tiempo (hay que medirlo): el siguiente se prepara mientras se juega este
    LaunchedEffect(stage) {
        withContext(Dispatchers.Default) { LevelManager.levelFor(stage + 1) }
    }

    // Inicializar nivel
    LaunchedEffect(stage, runId, screenW, screenH) {
        if (screenW > 0) {
            ball = Ball(world.start, Offset.Zero)
            gameState = GameState.WAITING
            attemptsLeft = 3
            if (stage == checkpointFor(stage) && stage > lastCheckpointToast) {
                lastCheckpointToast = stage
                toast(context, "🚩 ¡Checkpoint alcanzado! Stage $stage")
            }
        }
    }

    // Fondo IA: si ya existe se reutiliza (stage descubierto); si no, el stage es virgen y se
    // genera con Gemini una sola vez. Solo depende del stage: reiniciar el mismo stage no lo repite.
    // En modo dev no se toca la caché ni se llama a ningún modelo: el fondo es el boceto del nivel.
    LaunchedEffect(stage, devMode) {
        background = null
        bgStatus = null
        devInfo = null
        if (devMode) {
            isVirginStage = false
            background = AiBackground.sketch(level)
            bgStatus = DEV_MODE_STATUS
            devInfo = withContext(Dispatchers.Default) { Difficulty.summary(level) }
            return@LaunchedEffect
        }
        background = AiBackground.loadCached(context, stage)
        isVirginStage = background == null
        if (!isVirginStage) {
            toast(context, "Nivel $stage (ya descubierto)", Toast.LENGTH_SHORT)
            return@LaunchedEffect
        }
        toast(context, "🌟 ¡Nivel $stage VIRGEN! Generando fondo con IA...")
        bgStatus = "🌟 Nivel Virgen - Fondo IA Generándose..."
        try {
            background = AiBackground.generate(context, level)
            bgStatus = "🌟 Fondo IA generado"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Encholocar", "Error generando el fondo del stage $stage", e)
            bgStatus = "⚠️ Error al generar fondo: ${e.message}"
        }
    }

    // Físicas (Game Loop simple)
    LaunchedEffect(gameState) {
        if (gameState == GameState.MOVING) {
            while (isActive && gameState == GameState.MOVING) {
                delay(16L) // ~60fps
                
                val (next, result) = Physics.step(world, ball)
                ball = next
                when (result) {
                    ShotResult.HOLED -> gameState = GameState.LEVEL_CLEARED
                    ShotResult.FELL -> {
                        attemptsLeft--
                        if (attemptsLeft <= 0) {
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
                detectDragGestures(
                    onDragStart = { offset ->
                        if (gameState == GameState.WAITING) {
                            val distToBall = hypot(offset.x - ball.pos.x, offset.y - ball.pos.y)
                            if (distToBall < world.ballRadius * 3) {
                                gameState = GameState.AIMING
                                dragStart = ball.pos
                                dragEnd = offset
                            }
                        }
                    },
                    onDrag = { change, dragAmount ->
                        if (gameState == GameState.AIMING) {
                            dragEnd += dragAmount
                        }
                    },
                    onDragEnd = {
                        if (gameState == GameState.AIMING) {
                            // Sling-shot (tirachinas)
                            ball = Ball(dragStart, Physics.launchVelocity(world, dragStart, dragEnd))
                            gameState = GameState.MOVING
                        }
                    }
                )
            }
        ) {
            // Fondo IA en el marco 9:16 del nivel (cubre la pantalla, recortando lo que sobre):
            // así el agujero pintado en la imagen coincide con world.hole
            val frame = world.frame
            background?.let { img ->
                drawImage(
                    image = img,
                    dstOffset = IntOffset(frame.left.roundToInt(), frame.top.roundToInt()),
                    dstSize = IntSize(frame.width.roundToInt(), frame.height.roundToInt())
                )
            }

            if (background != null) {
                // El agujero y los obstáculos ya están en la imagen: solo se marca dónde choca la bola
                drawCircle(
                    color = Color.White.copy(alpha = 0.6f), radius = world.holeRadius, center = world.hole,
                    style = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 14f)))
                )
                world.obstacles.forEach {
                    drawRect(color = Color.White.copy(alpha = 0.35f), topLeft = it.topLeft, size = it.size,
                        style = Stroke(width = 3f))
                }
                world.slopes.forEach {
                    drawLine(color = Color.White.copy(alpha = 0.25f), start = it.a, end = it.b,
                        strokeWidth = it.radius * 2, cap = StrokeCap.Round)
                }
                world.pegs.forEach {
                    drawCircle(color = Color.White.copy(alpha = 0.35f), radius = it.radius, center = it.center,
                        style = Stroke(width = 3f))
                }
            } else {
                drawCircle(color = Color.Black, radius = world.holeRadius, center = world.hole)
                drawCircle(color = Color.Gray, radius = world.holeRadius, center = world.hole, style = Stroke(width = 4f))
                world.obstacles.forEach {
                    drawRect(color = Color(0xFFE74C3C), topLeft = it.topLeft, size = it.size)
                }
                world.slopes.forEach {
                    drawLine(color = Color(0xFFE74C3C), start = it.a, end = it.b,
                        strokeWidth = it.radius * 2, cap = StrokeCap.Round)
                }
                world.pegs.forEach { drawCircle(color = Color(0xFFE74C3C), radius = it.radius, center = it.center) }
            }

            // Vector de Apuntado (Guía visual Sling-shot)
            if (gameState == GameState.AIMING) {
                val reverseEnd = dragStart + (dragStart - dragEnd)
                drawLine(
                    color = Color.White.copy(alpha = 0.5f),
                    start = dragStart,
                    end = reverseEnd,
                    strokeWidth = 8f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(20f, 20f))
                )
            }
            
            // Dibujar Bola
            drawCircle(color = Color(0xFFF1C40F), radius = world.ballRadius, center = ball.pos)
        }
        
        // UI Overlay
        Column(
            modifier = Modifier.padding(top = 40.dp, start = 20.dp)
        ) {
            Text("Stage: $stage", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Intentos: $attemptsLeft", color = Color.LightGray, fontSize = 18.sp)
            Text("Checkpoint: Stage ${checkpointFor(stage)}", color = Color.LightGray, fontSize = 14.sp)
            windLabel(level.wind)?.let { Text(it, color = Color(0xFF7FDBFF), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            bgStatus?.let {
                val isError = it.startsWith("⚠️")
                Text(it, color = if (isError) Color(0xFFE74C3C) else Color(0xFF2ECC71), fontSize = 14.sp)
            }
        }

        // Panel del modo dev, abajo: ahí no tapa el agujero ni los obstáculos
        if (devMode) {
            Column(modifier = Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 24.dp)) {
                devInfo?.let { Text(it, color = Color.White, fontSize = 14.sp) }
                // Para repasar la estructura de los niveles sin tener que ganarlos
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { stage-- }, enabled = stage > 1) { Text("◀ Stage") }
                    Button(onClick = { stage++ }) { Text("Stage ▶") }
                }
            }
        }
        
        if (gameState == GameState.LEVEL_CLEARED) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("¡ENCHOLOCADO!", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { stage++ }) {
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
                        stage = checkpoint
                        runId++
                    }) {
                        Text("Reiniciar desde Stage $checkpoint")
                    }
                }
            }
        }
    }
}

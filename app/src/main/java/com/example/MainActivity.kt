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

/** Los avisos siempre en el hilo principal, se llame desde donde se llame (un Toast lo exige). */
private suspend fun toast(context: Context, text: String, duration: Int = Toast.LENGTH_LONG) =
    withContext(Dispatchers.Main.immediate) { Toast.makeText(context, text, duration).show() }

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    // Solo en debug: empezar en otro stage y/o saltar FLUX 3 para probar Gemini (el de reserva), p. ej.
    //   adb shell am start -n com.example/.MainActivity --ei stage 4 --ei skipModels 1
    val startStage = if (BuildConfig.DEBUG) intent.getIntExtra("stage", 1).coerceAtLeast(1) else 1
    if (BuildConfig.DEBUG) AiBackground.debugSkipProviders = intent.getIntExtra("skipModels", 0)
    setContent {
      MyApplicationTheme {
        EncholocarApp(startStage)
      }
    }
  }
}

@Composable
fun EncholocarApp(startStage: Int = 1) {
    val context = LocalContext.current
    var screenW by remember { mutableFloatStateOf(1000f) }
    var screenH by remember { mutableFloatStateOf(2000f) }
    
    var stage by remember { mutableIntStateOf(startStage) }
    // Se incrementa en cada reinicio para regenerar el nivel aunque el stage no cambie
    var runId by remember { mutableIntStateOf(0) }
    // Mayor checkpoint ya anunciado, para no repetir el aviso al reiniciar en él
    var lastCheckpointToast by remember { mutableIntStateOf(1) }
    // Nivel fijo del stage, colocado en la pantalla actual
    val world = remember(stage, screenW, screenH) {
        World.of(LevelManager.levelFor(stage), screenW, screenH)
    }
    var gameState by remember { mutableStateOf(GameState.WAITING) }
    
    var ballPos by remember { mutableStateOf(Offset(500f, 1800f)) }
    var ballVel by remember { mutableStateOf(Offset.Zero) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    var dragEnd by remember { mutableStateOf(Offset.Zero) }
    var attemptsLeft by remember { mutableIntStateOf(3) }
    var background by remember { mutableStateOf<ImageBitmap?>(null) }
    var bgStatus by remember { mutableStateOf<String?>(null) }
    // Un stage es "virgen" si nadie le ha generado fondo todavía
    var isVirginStage by remember { mutableStateOf(false) }


    // Inicializar nivel
    LaunchedEffect(stage, runId, screenW, screenH) {
        if (screenW > 0) {
            ballPos = world.start
            ballVel = Offset.Zero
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
    LaunchedEffect(stage) {
        background = null
        bgStatus = null
        background = AiBackground.loadCached(context, stage)
        isVirginStage = background == null
        if (!isVirginStage) {
            toast(context, "Nivel $stage (ya descubierto)", Toast.LENGTH_SHORT)
            return@LaunchedEffect
        }
        toast(context, "🌟 ¡Nivel $stage VIRGEN! Generando fondo con IA...")
        bgStatus = "🌟 Nivel Virgen - Fondo IA Generándose..."
        try {
            background = AiBackground.generate(context, LevelManager.levelFor(stage))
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
                
                val (ball, result) = Physics.step(world, Ball(ballPos, ballVel))
                ballPos = ball.pos
                ballVel = ball.vel
                when (result) {
                    ShotResult.HOLED -> gameState = GameState.LEVEL_CLEARED
                    ShotResult.FELL -> {
                        attemptsLeft--
                        if (attemptsLeft <= 0) {
                            gameState = GameState.GAME_OVER
                        } else {
                            ballPos = world.start
                            ballVel = Offset.Zero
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
                            val distToBall = hypot(offset.x - ballPos.x, offset.y - ballPos.y)
                            if (distToBall < world.ballRadius * 3) {
                                gameState = GameState.AIMING
                                dragStart = ballPos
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
                            ballVel = Physics.launchVelocity(world, dragStart, dragEnd)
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
                // El agujero y los tablones ya están en la imagen: solo se marca la zona de acierto
                drawCircle(
                    color = Color.White.copy(alpha = 0.6f), radius = world.holeRadius, center = world.hole,
                    style = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 14f)))
                )
                world.obstacles.forEach {
                    drawRect(color = Color.White.copy(alpha = 0.35f), topLeft = it.topLeft, size = it.size,
                        style = Stroke(width = 3f))
                }
            } else {
                drawCircle(color = Color.Black, radius = world.holeRadius, center = world.hole)
                drawCircle(color = Color.Gray, radius = world.holeRadius, center = world.hole, style = Stroke(width = 4f))
                world.obstacles.forEach {
                    drawRect(color = Color(0xFFE74C3C), topLeft = it.topLeft, size = it.size)
                }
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
            drawCircle(color = Color(0xFFF1C40F), radius = world.ballRadius, center = ballPos)
        }
        
        // UI Overlay
        Column(
            modifier = Modifier.padding(top = 40.dp, start = 20.dp)
        ) {
            Text("Stage: $stage", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Intentos: $attemptsLeft", color = Color.LightGray, fontSize = 18.sp)
            Text("Checkpoint: Stage ${checkpointFor(stage)}", color = Color.LightGray, fontSize = 14.sp)
            bgStatus?.let {
                val isError = it.startsWith("⚠️")
                Text(it, color = if (isError) Color(0xFFE74C3C) else Color(0xFF2ECC71), fontSize = 14.sp)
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

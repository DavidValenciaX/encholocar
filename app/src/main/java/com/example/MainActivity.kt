package com.example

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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlin.math.hypot

enum class GameState { WAITING, AIMING, MOVING, LEVEL_CLEARED, GAME_OVER }

data class Level(
    val stageNumber: Int,
    var holePos: Offset = Offset.Zero,
    var obstacles: List<Rect> = emptyList(),
    var isVirginStage: Boolean = false
)

object LevelManager {
    fun generateLevel(stage: Int, w: Float, h: Float): Level {
        val rx = (Math.random() * (w - 200f) + 100f).toFloat()
        val ry = (Math.random() * (h * 0.3f) + 150f).toFloat()
        
        val obstacles = mutableListOf<Rect>()
        if (stage >= 2) {
            val ox = (Math.random() * (w - 300f) + 50f).toFloat()
            obstacles.add(Rect(Offset(ox, h * 0.5f), Size(200f, 40f)))
        }
        if (stage >= 4) {
             val ox2 = (Math.random() * (w - 200f) + 50f).toFloat()
             obstacles.add(Rect(Offset(ox2, h * 0.7f), Size(150f, 40f)))
        }
        // Simulated AI probability logic
        val isVirgin = Math.random() < 0.3f || stage == 1
        return Level(stage, Offset(rx, ry), obstacles, isVirgin)
    }
}

const val CHECKPOINT_INTERVAL = 5

/** Stage de checkpoint al que se vuelve tras un game over: 1, 6, 11, ... */
fun checkpointFor(stage: Int) = ((stage - 1) / CHECKPOINT_INTERVAL) * CHECKPOINT_INTERVAL + 1

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      MyApplicationTheme {
        EncholocarApp()
      }
    }
  }
}

@Composable
fun EncholocarApp() {
    val context = LocalContext.current
    var screenW by remember { mutableFloatStateOf(1000f) }
    var screenH by remember { mutableFloatStateOf(2000f) }
    
    var stage by remember { mutableIntStateOf(1) }
    // Se incrementa en cada reinicio para regenerar el nivel aunque el stage no cambie
    var runId by remember { mutableIntStateOf(0) }
    // Mayor checkpoint ya anunciado, para no repetir el aviso al reiniciar en él
    var lastCheckpointToast by remember { mutableIntStateOf(1) }
    var level by remember { mutableStateOf<Level?>(null) }
    var gameState by remember { mutableStateOf(GameState.WAITING) }
    
    var ballPos by remember { mutableStateOf(Offset(500f, 1800f)) }
    var ballVel by remember { mutableStateOf(Offset.Zero) }
    var dragStart by remember { mutableStateOf(Offset.Zero) }
    var dragEnd by remember { mutableStateOf(Offset.Zero) }
    var attemptsLeft by remember { mutableIntStateOf(3) }
    var background by remember { mutableStateOf<ImageBitmap?>(null) }
    var bgStatus by remember { mutableStateOf<String?>(null) }

    val ballRadius = 35f
    val holeRadius = 55f
    val startPos = Offset(screenW / 2f, screenH - 200f)

    // Inicializar nivel
    LaunchedEffect(stage, runId, screenW, screenH) {
        if (screenW > 0) {
            level = LevelManager.generateLevel(stage, screenW, screenH)
            ballPos = startPos
            ballVel = Offset.Zero
            gameState = GameState.WAITING
            attemptsLeft = 3
            if (stage == checkpointFor(stage) && stage > lastCheckpointToast) {
                lastCheckpointToast = stage
                Toast.makeText(context, "🚩 ¡Checkpoint alcanzado! Stage $stage", Toast.LENGTH_LONG).show()
            } else if (level?.isVirginStage == true) {
                Toast.makeText(context, "🌟 Nivel $stage VIRGEN! Generando fondo con IA...", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(context, "Nivel $stage (Ya descubierto)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Fondo IA: caché si existe; si el nivel es virgen y no hay caché, se genera con Gemini
    LaunchedEffect(stage) {
        background = null
        bgStatus = null
        background = AiBackground.loadCached(context, stage)
        if (background != null) return@LaunchedEffect
        // Esperar a que el nivel del stage actual esté generado
        snapshotFlow { level }.first { it?.stageNumber == stage }
        if (level?.isVirginStage != true) return@LaunchedEffect
        bgStatus = "🌟 Nivel Virgen - Fondo IA Generándose..."
        try {
            background = AiBackground.generate(context, stage)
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
                
                // Actualizar posiciones (Integramos físicas de Euler)
                ballPos += ballVel
                // Gravedad
                ballVel += Offset(0f, 0.4f)
                
                // Colisión paredes
                if (ballPos.x - ballRadius < 0) {
                    ballPos = ballPos.copy(x = ballRadius)
                    ballVel = ballVel.copy(x = -ballVel.x * 0.7f)
                } else if (ballPos.x + ballRadius > screenW) {
                    ballPos = ballPos.copy(x = screenW - ballRadius)
                    ballVel = ballVel.copy(x = -ballVel.x * 0.7f)
                }
                
                // Perder si cae al fondo
                if (ballPos.y > screenH) {
                    attemptsLeft--
                    if (attemptsLeft <= 0) {
                        gameState = GameState.GAME_OVER
                    } else {
                        ballPos = startPos
                        ballVel = Offset.Zero
                        gameState = GameState.WAITING
                    }
                }
                
                // Colisión agujero (Encholocada)
                level?.holePos?.let { hole ->
                    val dist = hypot(ballPos.x - hole.x, ballPos.y - hole.y)
                    if (dist < holeRadius) {
                        gameState = GameState.LEVEL_CLEARED
                    }
                }
                
                // Colisión Obstáculos (Simplificado: rebote vertical)
                level?.obstacles?.forEach { obs ->
                    if (ballPos.x > obs.left && ballPos.x < obs.right && 
                        ballPos.y + ballRadius > obs.top && ballPos.y - ballRadius < obs.bottom) {
                        ballVel = ballVel.copy(y = -ballVel.y * 0.8f)
                        ballPos = ballPos.copy(y = if (ballVel.y < 0) obs.top - ballRadius else obs.bottom + ballRadius)
                    }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (level?.isVirginStage == true) Color(0xFF1E2838) else Color(0xFF2C3E50))
    ) {
        Canvas(modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        if (gameState == GameState.WAITING) {
                            val distToBall = hypot(offset.x - ballPos.x, offset.y - ballPos.y)
                            if (distToBall < ballRadius * 3) {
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
                            val dx = dragStart.x - dragEnd.x
                            val dy = dragStart.y - dragEnd.y
                            ballVel = Offset(dx * 0.15f, dy * 0.15f)
                            gameState = GameState.MOVING
                        }
                    }
                )
            }
        ) {
            screenW = size.width
            screenH = size.height

            // Fondo IA, recortado para cubrir la pantalla (tipo "center crop")
            background?.let { img ->
                val scale = maxOf(size.width / img.width, size.height / img.height)
                val srcW = (size.width / scale).toInt()
                val srcH = (size.height / scale).toInt()
                drawImage(
                    image = img,
                    srcOffset = IntOffset((img.width - srcW) / 2, (img.height - srcH) / 2),
                    srcSize = IntSize(srcW, srcH),
                    dstSize = IntSize(size.width.toInt(), size.height.toInt())
                )
            }
            
            // Dibujar Agujero
            level?.holePos?.let {
                drawCircle(color = Color.Black, radius = holeRadius, center = it)
                drawCircle(color = Color.Gray, radius = holeRadius, center = it, style = Stroke(width = 4f))
            }
            
            // Dibujar Obstáculos
            level?.obstacles?.forEach {
                drawRect(color = Color(0xFFE74C3C), topLeft = it.topLeft, size = it.size)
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
            drawCircle(color = Color(0xFFF1C40F), radius = ballRadius, center = ballPos)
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

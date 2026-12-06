package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.MyApplicationTheme
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val PHONE = "w411dp-h914dp-xxhdpi"

/** Sin claves, la generación del fondo falla al instante y los tests no tocan la red. */
private fun disableAi() {
    AiBackground.config = AiBackground.Config(bflKey = "", geminiKey = "")
}

private fun ComposeTestRule.waitForText(text: String, substring: Boolean = false, timeoutMs: Long = 20_000) =
    waitUntil(timeoutMs) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

/** El mundo tal y como lo coloca la app en la pantalla del test. */
private fun ComposeTestRule.worldFor(stage: Int): World {
    waitForIdle()
    val size = onRoot().fetchSemanticsNode().size
    return World.of(LevelManager.levelFor(stage), size.width.toFloat(), size.height.toFloat())
}

/**
 * Lanza la bola con el tirachinas para que salga con velocidad [vel].
 * El arrastre empieza en pasos de 3 px, como un dedo real: el gesto tiene que reconocerse cerca
 * de la bola (si no, la app lo ignora), y la app suma dos veces lo que el paso que cruza el umbral
 * de arrastre se pasa de él, así que con pasos cortos el error es de un par de píxeles.
 */
private fun ComposeTestRule.shoot(world: World, vel: Offset) {
    val drag = Offset(-vel.x / Physics.DRAG_TO_VELOCITY, -vel.y / Physics.DRAG_TO_VELOCITY)
    onRoot().performTouchInput {
        val length = drag.getDistance()
        down(world.start)
        var moved = 3f
        while (moved < minOf(length, world.ballRadius * 2.5f)) {
            moveTo(world.start + drag * (moved / length))
            moved += 3f
        }
        moveTo(world.start + drag)
        up()
    }
}

/** Tiro flojo hacia arriba: nunca llega al agujero y acaba cayendo. */
private fun ComposeTestRule.weakShot(world: World) = shoot(world, Offset(0f, -world.maxLaunchSpeed * 0.2f))

/**
 * Un tiro que entra, cuyos vecinos (algo más de ángulo o de fuerza) también entran y cuyo
 * arrastre cabe en la pantalla (el dedo no puede salirse por abajo).
 */
private fun robustWinningShot(world: World): Offset {
    fun vel(angle: Int, frac: Float): Offset {
        val rad = angle * PI / 180
        val speed = world.maxLaunchSpeed * frac
        return Offset((cos(rad) * speed).toFloat(), (-sin(rad) * speed).toFloat())
    }
    fun wins(angle: Int, frac: Float) = Physics.simulate(world, vel(angle, frac)) == ShotResult.HOLED
    for (angle in 30..150) for (step in 15..47) {
        val frac = step / 50f
        val dragEnd = world.start - vel(angle, frac) / Physics.DRAG_TO_VELOCITY
        val fits = dragEnd.x in 20f..world.screenW - 20f && dragEnd.y < world.screenH - 20f
        val robust = fits && (-2..2).all { da -> (-2..2).all { df -> wins(angle + da, frac + df * 0.02f) } }
        if (robust) return vel(angle, frac)
    }
    error("no hay ningún tiro ganador con margen")
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class EncholocarAppTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = disableAi()

    @After
    fun tearDown() {
        AiBackground.config = AiBackground.Config()
    }

    private fun launch(startStage: Int = 1) =
        rule.setContent { MyApplicationTheme { EncholocarApp(startStage) } }

    @Test
    fun `al abrir muestra el stage 1 con 3 intentos y su checkpoint`() {
        launch()

        rule.onNodeWithText("Stage: 1").assertIsDisplayed()
        rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
        rule.onNodeWithText("Checkpoint: Stage 1").assertIsDisplayed()
        rule.onNodeWithText("¡ENCHOLOCADO!").assertDoesNotExist()
        rule.onNodeWithText("FIN DEL JUEGO").assertDoesNotExist()
    }

    @Test
    fun `se puede empezar en otro stage y muestra el checkpoint que le toca`() {
        launch(startStage = 7)

        rule.onNodeWithText("Stage: 7").assertIsDisplayed()
        rule.onNodeWithText("Checkpoint: Stage 6").assertIsDisplayed()
    }

    @Test
    fun `un stage sin fondo se anuncia como virgen`() {
        launch()

        rule.waitUntil(20_000) { ShadowToast.showedToast("🌟 ¡Nivel 1 VIRGEN! Generando fondo con IA...") }
    }

    @Test
    fun `si no se puede generar el fondo se avisa en pantalla y se puede seguir jugando`() {
        launch()

        rule.waitForText("⚠️ Error al generar fondo", substring = true)
        rule.onNodeWithText("API key", substring = true).assertIsDisplayed()

        // El juego sigue funcionando sin fondo
        rule.weakShot(rule.worldFor(1))
        rule.waitForText("Intentos: 2")
    }

    @Test
    fun `cada tiro fallado gasta un intento y la bola vuelve a la salida`() {
        launch()
        val world = rule.worldFor(1)

        rule.weakShot(world)
        rule.waitForText("Intentos: 2")
        rule.onNodeWithText("FIN DEL JUEGO").assertDoesNotExist()

        rule.weakShot(world)
        rule.waitForText("Intentos: 1")
        rule.onNodeWithText("Stage: 1").assertIsDisplayed()
    }

    @Test
    fun `al tercer fallo termina el juego y reiniciar devuelve los 3 intentos`() {
        launch()
        val world = rule.worldFor(1)

        repeat(2) { rule.weakShot(world); rule.waitForText("Intentos: ${2 - it}") }
        rule.weakShot(world)
        rule.waitForText("FIN DEL JUEGO")
        rule.onNodeWithText("Volverás al checkpoint: Stage 1").assertIsDisplayed()

        rule.onNodeWithText("Reiniciar desde Stage 1").performClick()

        rule.waitForText("Intentos: 3")
        rule.onNodeWithText("FIN DEL JUEGO").assertDoesNotExist()
        rule.onNodeWithText("Stage: 1").assertIsDisplayed()
    }

    @Test
    fun `tras un game over se vuelve al ultimo checkpoint, no al stage 1`() {
        launch(startStage = 8)
        val world = rule.worldFor(8)

        repeat(2) { rule.weakShot(world); rule.waitForText("Intentos: ${2 - it}") }
        rule.weakShot(world)
        rule.waitForText("FIN DEL JUEGO")

        rule.onNodeWithText("Reiniciar desde Stage 6").performClick()

        rule.waitForText("Stage: 6")
        rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
        rule.onNodeWithText("Checkpoint: Stage 6").assertIsDisplayed()
    }

    @Test
    fun `tocar lejos de la bola no lanza nada`() {
        launch()
        val world = rule.worldFor(1)

        // Arrastre que empieza en la esquina superior, a mucho más de 3 radios de la bola
        rule.onRoot().performTouchInput {
            down(Offset(60f, 60f)); moveTo(Offset(60f, 120f)); moveTo(Offset(60f, 400f)); up()
        }
        rule.mainClock.advanceTimeBy(3_000)

        rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
        // Y después se sigue pudiendo jugar con normalidad
        rule.weakShot(world)
        rule.waitForText("Intentos: 2")
    }

    @Test
    fun `encholocar muestra el aviso y Siguiente Nivel pasa al stage 2 con 3 intentos`() {
        launch()
        val world = rule.worldFor(1)

        rule.weakShot(world)
        rule.waitForText("Intentos: 2")
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText("¡ENCHOLOCADO!")

        rule.onNodeWithText("Siguiente Nivel").performClick()

        rule.waitForText("Stage: 2")
        rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
        rule.onNodeWithText("¡ENCHOLOCADO!").assertDoesNotExist()
    }

    @Test
    fun `al llegar a un checkpoint nuevo se anuncia`() {
        launch(startStage = 5)
        val world = rule.worldFor(5)

        rule.shoot(world, robustWinningShot(world))
        rule.waitForText("¡ENCHOLOCADO!")
        rule.onNodeWithText("Siguiente Nivel").performClick()
        rule.waitForText("Stage: 6")

        rule.waitUntil(20_000) { ShadowToast.showedToast("🚩 ¡Checkpoint alcanzado! Stage 6") }
        rule.onNodeWithText("Checkpoint: Stage 6").assertIsDisplayed()
    }
}

/** La pantalla del juego cuando el fondo se genera bien (con un Gemini falso). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class EncholocarAppBackgroundTest {
    @get:Rule val rule = createComposeRule()
    private val server = MockWebServer()
    private val calls = AtomicInteger()

    private fun backgroundFor(level: LevelSpec): String {
        val bmp = Bitmap.createBitmap(180, 320, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(Color.GRAY)
            drawCircle(level.holeU * 180, level.holeV * 320, level.holeR * 180, Paint().apply { color = Color.BLACK })
        }
        val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return Base64.getEncoder().encodeToString(png)
    }

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls.incrementAndGet()
                // El stage va en el prompt a través de su ambientación; aquí basta con el nivel 1 o 2
                val stage = if (BackgroundPrompts.themeFor(2).mural in request.body.readUtf8()) 2 else 1
                return MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """{"candidates": [{"content": {"parts": [{"inlineData": {"mimeType": "image/png", """ +
                        """"data": "${backgroundFor(LevelManager.levelFor(stage))}"}}]}}]}"""
                )
            }
        }
        server.start()
        AiBackground.config = AiBackground.Config(
            geminiUrl = server.url("/gemini").toString(), bflKey = "", geminiKey = "gemini_test",
        )
    }

    @After
    fun tearDown() {
        AiBackground.config = AiBackground.Config()
        server.shutdown()
    }

    @Test
    fun `mientras genera lo indica y al terminar confirma el fondo`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }

        rule.waitForText("🌟 Fondo IA generado")

        rule.onNodeWithText("⚠️", substring = true).assertDoesNotExist()
        assertEquals("una sola generación por stage", 1, calls.get())
    }

    @Test
    fun `reiniciar el mismo stage no vuelve a generar el fondo`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        rule.waitForText("🌟 Fondo IA generado")
        val world = rule.worldFor(1)

        repeat(3) { rule.weakShot(world); rule.waitForText(if (it < 2) "Intentos: ${2 - it}" else "FIN DEL JUEGO") }
        rule.onNodeWithText("Reiniciar desde Stage 1").performClick()
        rule.waitForText("Intentos: 3")

        assertEquals(1, calls.get())
    }

    @Test
    fun `cada stage nuevo genera su propio fondo`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        rule.waitForText("🌟 Fondo IA generado")
        val world = rule.worldFor(1)

        rule.shoot(world, robustWinningShot(world))
        rule.waitForText("¡ENCHOLOCADO!")
        rule.onNodeWithText("Siguiente Nivel").performClick()
        rule.waitForText("Stage: 2")
        rule.waitForText("🌟 Fondo IA generado")

        assertEquals(2, calls.get())
        val context: Context = ApplicationProvider.getApplicationContext()
        val cached = context.filesDir.walkTopDown().filter { it.name.startsWith("stage_") }.map { it.name }.toSet()
        assertEquals(setOf("stage_1.img", "stage_2.img"), cached)
    }
}

/** Arranque real de la actividad y sus atajos de depuración (extras del intent). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class MainActivityTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before fun setUp() = disableAi()

    @After
    fun tearDown() {
        AiBackground.config = AiBackground.Config()
        AiBackground.debugSkipProviders = 0
    }

    @Test
    fun `la actividad arranca en el stage 1`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.onNodeWithText("Stage: 1").assertIsDisplayed()
            rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
            assertEquals(0, AiBackground.debugSkipProviders)
        }
    }

    @Test
    fun `en debug el extra stage abre ese stage y skipModels salta modelos`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("stage", 4).putExtra("skipModels", 1)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.onNodeWithText("Stage: 4").assertIsDisplayed()
            rule.onNodeWithText("Checkpoint: Stage 1").assertIsDisplayed()
            assertEquals(1, AiBackground.debugSkipProviders)
        }
    }

    @Test
    fun `un extra stage invalido no rompe la app`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("stage", -3)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.onNodeWithText("Stage: 1").assertIsDisplayed()
        }
    }
}

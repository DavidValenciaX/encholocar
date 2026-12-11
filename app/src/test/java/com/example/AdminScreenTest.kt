package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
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
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pantalla de administración: repaso de stages, fondos y texturas, y su regeneración. Los modelos
 * de imagen son un servidor falso.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class AdminScreenTest {
    @get:Rule(order = 0) val ai = AiConfigRule()
    @get:Rule(order = 1) val snapshots = SnapshotNotificationsRule()
    @get:Rule(order = 2) val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val scenes = AtomicInteger()
    private val textures = AtomicInteger()
    private val failing = AtomicBoolean(false)
    // Cada imagen sale con un ancho distinto, para saber cuál quedó guardada
    private val nextWidth = AtomicInteger(40)
    private var changes = 0
    private var played: Int? = null
    private var closed = false

    private fun image(): String {
        val bmp = Bitmap.createBitmap(nextWidth.getAndIncrement(), 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return Base64.getEncoder().encodeToString(png)
    }

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if ("Seamless tileable texture" in request.body.readUtf8()) textures.incrementAndGet() else scenes.incrementAndGet()
                if (failing.get()) {
                    return MockResponse().setResponseCode(429).setHeader("Content-Type", "application/json")
                        .setBody("""{"error": {"message": "sin cuota"}}""")
                }
                return MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """{"candidates": [{"content": {"parts": [{"inlineData": {"mimeType": "image/png", """ +
                        """"data": "${image()}"}}]}}]}"""
                )
            }
        }
        server.start()
        AiBackground.config = AiBackground.Config(
            geminiUrl = server.url("/gemini").toString(), cloudflareToken = "", bflKey = "", geminiKey = "gemini_test",
        )
    }

    @After
    fun tearDown() = server.shutdown() // la configuración la restaura AiConfigRule

    private fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) =
        waitUntil(20_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun click(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()

    private fun count(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun showAdmin(stage: Int = 1) {
        rule.setContent {
            MyApplicationTheme {
                AdminScreen(stage, ::loadLevelInBackground, onClose = { closed = true }, onPlay = { played = it },
                    onAssetsChanged = { changes++ })
            }
        }
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(stage)))
    }

    private fun cachedBackground(stage: Int) = runBlocking { AiBackground.loadCached(context, stage) }
    private fun cachedTextures(stage: Int) = runBlocking { AiBackground.loadCachedTextures(context, stage) }

    @Test
    fun `el boton dice generar la primera vez y regenerar despues`() {
        assertEquals("Generar fondo", generateLabel("fondo", exists = false))
        assertEquals("Regenerar goma", generateLabel("goma", exists = true))
    }

    @Test
    fun `un stage sin nada generado lo dice y no llama a ningun modelo`() {
        showAdmin()

        rule.onNodeWithText(ADMIN_TITLE).assertIsDisplayed()
        rule.onNodeWithText("Stage 1").assertIsDisplayed()
        rule.onNodeWithContentDescription("Boceto del stage 1").assertExists()
        assertEquals("el fondo y las tres texturas", 4, count(NOT_GENERATED))
        listOf("Generar fondo", "Generar madera", "Generar goma", "Generar metal").forEach { rule.onNodeWithText(it).assertExists() }
        rule.onNodeWithText("Prompt: " + BackgroundPrompts.scene(1)).assertExists()
        Material.entries.forEach { rule.onNodeWithText("Prompt: " + BackgroundPrompts.texture(it, 1)).assertExists() }
        assertEquals(0, scenes.get() + textures.get())
        assertEquals(0, changes)
    }

    @Test
    fun `generar el fondo lo pide, lo guarda y lo muestra`() {
        showAdmin()

        click("Generar fondo")
        rule.waitForText("Regenerar fondo")

        assertEquals(1, scenes.get())
        assertEquals("no genera texturas por su cuenta", 0, textures.get())
        rule.onNodeWithContentDescription("Fondo generado del stage 1").assertExists()
        assertEquals("quedan las tres texturas sin generar", 3, count(NOT_GENERATED))
        assertEquals(40, cachedBackground(1)!!.width)
        assertEquals("avisa al juego", 1, changes)
        rule.onNodeWithContentDescription("Ir al stage 1").assertExists()
    }

    @Test
    fun `regenerar el fondo vuelve a pedirlo y sustituye al anterior`() {
        showAdmin()
        click("Generar fondo")
        rule.waitForText("Regenerar fondo")

        click("Regenerar fondo")
        rule.waitUntil(20_000) { changes == 2 }

        assertEquals(2, scenes.get())
        assertEquals("el segundo fondo", 41, cachedBackground(1)!!.width)
    }

    @Test
    fun `cada textura se genera y se regenera por separado`() {
        showAdmin()

        click("Generar goma")
        rule.waitForText("Regenerar goma")

        assertEquals(1, textures.get())
        assertEquals(0, scenes.get())
        rule.onNodeWithContentDescription("Textura de goma").assertExists()
        rule.onNodeWithText("Generar madera").assertExists()
        rule.onNodeWithText("Generar metal").assertExists()
        assertEquals(40, cachedTextures(1)[Material.RUBBER]!!.width)

        click("Regenerar goma")
        rule.waitUntil(20_000) { changes == 2 }

        assertEquals(2, textures.get())
        assertEquals(41, cachedTextures(1)[Material.RUBBER]!!.width)
        assertEquals(null, cachedTextures(1)[Material.WOOD])
    }

    @Test
    fun `si la regeneracion falla lo avisa y se conserva la imagen anterior`() {
        showAdmin()
        click("Generar fondo")
        rule.waitForText("Regenerar fondo")
        failing.set(true)

        click("Regenerar fondo")
        rule.waitForText("⚠️ No se pudo generar el fondo del stage 1", substring = true)

        rule.onNodeWithText("sin cuota", substring = true).assertExists()
        assertEquals("sigue el fondo bueno", 40, cachedBackground(1)!!.width)
        rule.onNodeWithContentDescription("Fondo generado del stage 1").assertExists()
        assertEquals("solo cuenta la generación que salió bien", 1, changes)

        click("Generar madera")
        rule.waitForText("⚠️ No se pudo generar la textura de madera", substring = true)
        rule.onNodeWithText("Generar madera").assertExists()
    }

    @Test
    fun `mientras se genera una imagen no se puede pedir otra`() {
        val release = CompletableDeferred<Unit>()
        val inner = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                runBlocking { release.await() }
                return inner.dispatch(request)
            }
        }
        showAdmin()

        click("Generar fondo")
        rule.waitForText("⏳ Generando el fondo del stage 1…")

        listOf("Generar fondo", "Generar madera", "Generar goma", "Generar metal").forEach { rule.onNodeWithText(it).assertIsNotEnabled() }
        release.complete(Unit)
        rule.waitForText("Regenerar fondo")
        rule.onNodeWithText("⏳", substring = true).assertDoesNotExist()
        assertEquals(1, scenes.get())
    }

    @Test
    fun `se puede recorrer los stages y saltar a los que ya tienen fondo`() {
        runBlocking { AiBackground.generate(context, LevelManager.levelFor(3)) }
        showAdmin()

        click("▶")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(2)))
        rule.onNodeWithText("Stage 2").assertIsDisplayed()
        rule.onNodeWithText("Generar fondo").assertExists()
        rule.onNodeWithText("Prompt: " + BackgroundPrompts.scene(2)).assertExists()

        rule.onNodeWithContentDescription("Ir al stage 3").performScrollTo().performClick()
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(3)))
        rule.onNodeWithText("Stage 3").assertIsDisplayed()
        rule.onNodeWithText("Regenerar fondo").assertExists()

        click("◀")
        click("◀")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(1)))
        rule.onNodeWithText("◀").assertIsNotEnabled()
        assertEquals("recorrer no genera nada", 1, scenes.get())
    }

    private fun showStrip(stages: List<Int>, picked: (Int) -> Unit = {}) = rule.setContent {
        MyApplicationTheme { StageStrip(stages, current = 1, onPick = picked) }
    }

    private fun arrow(description: String) = rule.onNodeWithContentDescription(description)

    @Test
    fun `si no caben todos los stages la barra lleva flechas que la recorren`() {
        var picked: Int? = null
        showStrip((1..60).toList()) { picked = it }

        arrow(STRIP_FORWARD).assertIsDisplayed().assertIsEnabled()
        arrow(STRIP_BACK).assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithContentDescription("Ir al stage 60").assertIsNotDisplayed()

        arrow(STRIP_FORWARD).performClick()
        arrow(STRIP_BACK).assertIsEnabled()

        var clicks = 1
        while (SemanticsProperties.Disabled !in arrow(STRIP_FORWARD).fetchSemanticsNode().config) {
            arrow(STRIP_FORWARD).performClick()
            assertTrue("la flecha llega al final", ++clicks < 60)
        }
        rule.onNodeWithContentDescription("Ir al stage 60").assertIsDisplayed().performClick()
        assertEquals(60, picked)

        arrow(STRIP_BACK).performClick()
        arrow(STRIP_FORWARD).assertIsEnabled()
    }

    @Test
    fun `si caben todos los stages la barra no lleva flechas`() {
        showStrip(listOf(1, 2))

        rule.onNodeWithContentDescription("Ir al stage 2").assertIsDisplayed()
        arrow(STRIP_FORWARD).assertDoesNotExist()
        arrow(STRIP_BACK).assertDoesNotExist()
    }

    @Test
    fun `jugar y volver avisan con el stage elegido`() {
        showAdmin()
        click("▶")
        rule.waitForText("Stage 2")

        click("Jugar")
        assertEquals(2, played)

        click("Volver al juego")
        assertTrue(closed)
    }

    // ---- Dentro del juego ----

    @Test
    fun `sin permiso de administracion el juego no tiene el boton`() {
        rule.setContent { MyApplicationTheme { EncholocarApp(devMode = true) } }
        rule.waitForText(DEV_MODE_STATUS)

        rule.onNodeWithText(ADMIN_BUTTON).assertDoesNotExist()
    }

    @Test
    fun `el boton abre la administracion sobre el juego y volver la cierra`() {
        rule.setContent { MyApplicationTheme { EncholocarApp(devMode = true, admin = true) } }
        rule.waitForText(DEV_MODE_STATUS)

        rule.onNodeWithText(ADMIN_BUTTON).performClick()
        rule.waitForText(ADMIN_TITLE)
        rule.onNodeWithText("Stage 1").assertIsDisplayed()

        click("Volver al juego")
        rule.waitForText(Hud.title(1))
        rule.onNodeWithText(ADMIN_TITLE).assertDoesNotExist()
        rule.onNodeWithText(ADMIN_BUTTON).assertExists()
    }

    @Test
    fun `jugar un stage desde la administracion lleva el juego a el`() {
        rule.setContent { MyApplicationTheme { EncholocarApp(devMode = true, admin = true) } }
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithText(ADMIN_BUTTON).performClick()
        rule.waitForText(ADMIN_TITLE)

        click("▶")
        rule.waitForText("Stage 2")
        click("Jugar")

        rule.waitForText(Hud.title(2))
        rule.onNodeWithText(ADMIN_TITLE).assertDoesNotExist()
    }

    @Test
    fun `al volver, el juego recarga el fondo regenerado sin generarlo otra vez`() {
        rule.setContent { MyApplicationTheme { EncholocarApp(admin = true) } }
        rule.waitUntil(20_000) {
            cachedBackground(1) != null && rule.onAllNodesWithText(Hud.PAINTING).fetchSemanticsNodes().isEmpty()
        }
        // Se espera a que el juego adelante el stage 2, para contar solo lo que pase después
        rule.waitUntil(20_000) {
            rule.onRoot().fetchSemanticsNode()
            cachedBackground(2) != null && cachedTextures(2).complete
        }
        assertEquals("el del stage 1 y el adelantado del 2", 2, scenes.get())
        assertEquals(Material.entries.size + 1, textures.get())
        rule.onNodeWithText(ADMIN_BUTTON).performClick()
        rule.waitForText("Regenerar fondo")

        click("Regenerar fondo")
        rule.waitUntil(20_000) { scenes.get() == 3 && count("⏳ Generando el fondo del stage 1…") == 0 }
        // El juego sigue debajo, en su stage
        rule.onNodeWithText(Hud.title(1)).assertExists()
        click("Volver al juego")

        // Al volver recarga el stage de la caché, sin ponerse a pintar otra vez
        rule.waitForText(Hud.title(1))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText(Hud.PAINTING).assertDoesNotExist()
        assertEquals("el juego lo toma de la caché", 3, scenes.get())
        assertEquals(Material.entries.size + 1, textures.get())
    }
}

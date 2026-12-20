package io.github.davidvalenciax.encholocar

import android.content.Context
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.platform.ViewRootForTest
import androidx.core.view.drawToBitmap
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.davidvalenciax.encholocar.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pantalla de administración: repaso de stages, fondos y texturas, y su regeneración. El backend
 * es un servidor falso ([FakeWorker]).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class AdminScreenTest {
    @get:Rule(order = 0) val ai = AiConfigRule()
    @get:Rule(order = 1) val snapshots = SnapshotNotificationsRule()
    @get:Rule(order = 2) val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val worker = FakeWorker()
    private val scenes get() = worker.scenes
    private val textures get() = worker.textures
    // Cada imagen sale con un ancho distinto, para saber cuál quedó guardada
    private val nextWidth = AtomicInteger(40)
    private var changes = 0
    private var played: Int? = null
    private var closed = false

    @Before
    fun setUp() {
        worker.image = { FakeWorker.png(w = nextWidth.getAndIncrement(), h = 64) }
        worker.start()
    }

    @After
    fun tearDown() = worker.shutdown() // la configuración la restaura AiConfigRule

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
        worker.fail(429, "No se pudo generar la imagen", "sin cuota")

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
        val release = holdResponses()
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
        runBlocking { AiBackground.background(context, LevelManager.levelFor(3)) }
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

    /** Retiene las respuestas del servidor falso hasta que se complete lo devuelto. */
    private fun holdResponses(): CompletableDeferred<Unit> {
        val release = CompletableDeferred<Unit>()
        worker.beforeResponse = { runBlocking { release.await() } }
        return release
    }

    @Test
    fun `si se cambia de stage mientras se genera el fondo, se queda en el stage nuevo sin el fondo del anterior`() {
        val release = holdResponses()
        showAdmin()
        click("Generar fondo")
        rule.waitForText("⏳ Generando el fondo del stage 1…")

        click("▶")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(2)))
        release.complete(Unit)
        rule.waitUntil(20_000) { changes == 1 }

        rule.onNodeWithText("Stage 2").assertIsDisplayed()
        rule.onNodeWithContentDescription("Fondo generado del stage 2").assertDoesNotExist()
        rule.onNodeWithText("Generar fondo").assertExists()
        assertEquals("el del stage 1 sí quedó guardado", 40, cachedBackground(1)!!.width)
        rule.onNodeWithContentDescription("Ir al stage 1").assertExists()
    }

    @Test
    fun `una textura de goma generada mientras se cambia de stage tambien se ve en el nuevo, porque es la misma`() {
        val release = holdResponses()
        showAdmin()
        click("Generar goma")
        rule.waitForText("⏳ Generando la textura de goma…")

        click("▶")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(2)))
        release.complete(Unit)
        rule.waitUntil(20_000) { changes == 1 }

        rule.onNodeWithText("Stage 2").assertIsDisplayed()
        rule.onNodeWithContentDescription("Textura de goma").assertExists()
        rule.onNodeWithText("Regenerar goma").assertExists()
        assertEquals(40, cachedTextures(2)[Material.RUBBER]!!.width)
    }

    @Test
    fun `una textura de madera generada mientras se cambia de stage no se ve en el nuevo, que tiene otro puesto`() {
        assertTrue(Sprites.cacheName(Material.WOOD, 1) != Sprites.cacheName(Material.WOOD, 2))
        val release = holdResponses()
        showAdmin()
        click("Generar madera")
        rule.waitForText("⏳ Generando la textura de madera…")

        click("▶")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(2)))
        release.complete(Unit)
        rule.waitUntil(20_000) { changes == 1 }

        rule.onNodeWithText("Stage 2").assertIsDisplayed()
        rule.onNodeWithContentDescription("Textura de madera").assertDoesNotExist()
        rule.onNodeWithText("Generar madera").assertExists()
        assertEquals(40, cachedTextures(1)[Material.WOOD]!!.width)
        assertEquals(null, cachedTextures(2)[Material.WOOD])
    }

    @Test
    fun `el boceto y el fondo generado se pintan con el nivel encima`() {
        showAdmin()
        click("Generar fondo")
        rule.waitForText("Regenerar fondo")

        val view = (rule.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        fun pixels(description: String): List<Int> {
            val node = rule.onNodeWithContentDescription(description).performScrollTo().fetchSemanticsNode()
            val bitmap = rule.runOnIdle { view.drawToBitmap() }
            val box = node.boundsInRoot
            return (box.left.toInt() until box.right.toInt() step 7).flatMap { x ->
                (box.top.toInt().coerceAtLeast(0) until box.bottom.toInt().coerceAtMost(bitmap.height) step 7).map { y -> bitmap.getPixel(x, y) }
            }
        }
        fun colors(pixels: List<Int>) = pixels.toSet()
        val sketch = pixels("Boceto del stage 1")
        val painted = pixels("Fondo generado del stage 1")
        assertTrue("el boceto no es un rectángulo negro", colors(sketch).size > 3)
        // El fondo falso es gris liso: lo que no es gris es el nivel pintado encima (el aro rojo del agujero, los tablones)
        assertTrue("hay fondo gris", Color.GRAY in colors(painted))
        assertTrue("el nivel se pinta sobre el fondo", colors(painted).count { it != Color.GRAY } > 3)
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
        // Se espera a que el juego adelante los stages siguientes, para contar solo lo que pase después
        val ahead = 2..1 + AiBackground.PREPARE_AHEAD
        rule.waitUntil(20_000) {
            rule.onRoot().fetchSemanticsNode()
            ahead.all { cachedBackground(it) != null && cachedTextures(it).complete }
        }
        assertEquals("el del stage 1 y los adelantados", 1 + ahead.count(), scenes.get())
        val scenesBefore = scenes.get()
        val texturesBefore = textures.get()
        rule.onNodeWithText(ADMIN_BUTTON).performClick()
        rule.waitForText("Regenerar fondo")

        click("Regenerar fondo")
        rule.waitUntil(20_000) { scenes.get() == scenesBefore + 1 && count("⏳ Generando el fondo del stage 1…") == 0 }
        // El juego sigue debajo, en su stage
        rule.onNodeWithText(Hud.title(1)).assertExists()
        click("Volver al juego")

        // Al volver recarga el stage de la caché, sin ponerse a pintar otra vez
        rule.waitForText(Hud.title(1))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText(Hud.PAINTING).assertDoesNotExist()
        assertEquals("el juego lo toma de la caché", scenesBefore + 1, scenes.get())
        assertEquals("ni pide texturas", texturesBefore, textures.get())
    }

    // ---- Imágenes reportadas ----

    private val oneReport = """{"reports":[
        {"image":"backgrounds/p12/theme_4.img","stage":4,"material":null,"count":3,"lastReported":"2026-12-20"}
    ]}"""
    private fun reportListRequests() = worker.count("/v1/admin/reports")

    @Test
    fun `cada reporte dice que imagen es, cuantas veces y cuando`() {
        assertEquals(
            "Stage 4 · fondo · 3 reportes · último 2026-12-20",
            reportLabel(AiBackground.Report(4, null, 3, "2026-12-20")),
        )
        assertEquals(
            "Stage 8 · textura de ${Sprites.label(Material.WOOD)} · 1 reporte · último 2026-12-19",
            reportLabel(AiBackground.Report(8, Material.WOOD, 1, "2026-12-19")),
        )
    }

    @Test
    fun `sin reportes lo dice`() {
        showAdmin()
        rule.waitForText(NO_REPORTS)
        rule.onNodeWithText(REPORTS_TITLE).assertExists()
    }

    @Test
    fun `muestra las imagenes reportadas y lleva a su stage para revisarla`() {
        worker.reportList = oneReport
        showAdmin()
        val label = reportLabel(AiBackground.Report(4, null, 3, "2026-12-20"))
        rule.waitForText(label)

        click(REPORT_GO)
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(4)))
        rule.onNodeWithText("Stage 4").assertIsDisplayed()
        assertEquals("ver no genera nada", 0, scenes.get() + textures.get())
    }

    @Test
    fun `descartar un reporte lo envia y lo quita de la lista`() {
        worker.reportList = oneReport
        showAdmin()
        rule.waitForText(reportLabel(AiBackground.Report(4, null, 3, "2026-12-20")))

        worker.reportList = """{"reports":[]}"""
        click(REPORT_DISMISS)
        rule.waitForText(NO_REPORTS)
        assertEquals(listOf("stages/4/background"), worker.dismissed.toList())
        assertEquals(0, scenes.get() + textures.get())
    }

    @Test
    fun `regenerar una imagen vuelve a leer los reportes, que el backend ya borro`() {
        showAdmin()
        rule.waitForText(NO_REPORTS)
        val before = reportListRequests()
        click("Generar fondo")
        rule.waitUntil(20_000) { reportListRequests() > before }
    }

    @Test
    fun `si no se pueden leer los reportes lo avisa y lo demas sigue funcionando`() {
        worker.reportList = "esto no es JSON"
        showAdmin()
        rule.waitForText("No se pudieron leer los reportes", substring = true)
        click("Generar fondo")
        rule.waitForText("Regenerar fondo")
    }
}

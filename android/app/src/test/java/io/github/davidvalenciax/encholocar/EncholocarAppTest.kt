package io.github.davidvalenciax.encholocar

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.davidvalenciax.encholocar.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runners.model.Statement
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val PHONE = "w411dp-h914dp-xxhdpi"

/** Sin backend, pedir el fondo falla al instante y los tests no tocan la red. */
private fun disableAi() {
    AiBackground.config = AiBackground.Config(backendUrl = "", adminToken = "")
}

private fun ComposeTestRule.waitForText(text: String, substring: Boolean = false, timeoutMs: Long = 20_000) =
    waitUntil(timeoutMs) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

/** Como [waitForText], para lo que se describe y no se escribe (los intentos son bolitas). */
private fun ComposeTestRule.waitForDescription(description: String, substring: Boolean = false, timeoutMs: Long = 20_000) =
    waitUntil(timeoutMs) { onAllNodesWithContentDescription(description, substring = substring).fetchSemanticsNodes().isNotEmpty() }

/**
 * Avisa a Compose de los cambios de estado en cada test, sin depender de su aviso global.
 *
 * Compose arranca una sola vez por JVM una tarea que, tras cada cambio de estado hecho fuera de una
 * composición (un gesto, el bucle del juego), manda un mensaje al hilo principal para notificarlo.
 * Si Robolectric descarta ese mensaje al limpiar la cola entre dos tests, la tarea se queda
 * esperándolo para siempre: desde ahí la pantalla no se entera de los tiros y los tests que lanzan
 * la bola se cuelgan hasta agotar la espera. Pasaba de forma intermitente, sobre todo con la
 * máquina cargada.
 *
 * Toda clase de tests con Compose debe llevar esta regla.
 */
class SnapshotNotificationsRule : ExternalResource() {
    private var handle: ObserverHandle? = null

    // Lleva también la trampa del fallo intermitente de hilos de Compose ([ThreadTrap])
    override fun apply(base: Statement, description: Description): Statement {
        val trapped = object : Statement() {
            override fun evaluate() = ThreadTrap.guard("${description.className}.${description.methodName}") { base.evaluate() }
        }
        return super.apply(trapped, description)
    }

    override fun before() {
        // Un mensaje por cambio, sin agrupar: así uno perdido no deja mudos a los siguientes
        val handler = Handler(Looper.getMainLooper())
        handle = Snapshot.registerGlobalWriteObserver { handler.post { Snapshot.sendApplyNotifications() } }
    }

    override fun after() {
        handle?.dispose()
        handle = null
    }
}

/**
 * Restaura `AiBackground.config` al acabar el test, ya desmontada la pantalla, y antes cancela
 * las imágenes que se estuvieran generando.
 *
 * Con un `@After` no basta: se ejecuta con la pantalla aún montada, y el juego puede ponerse
 * entonces a adelantar el stage siguiente ([AiBackground.prepare]) contra el backend real, que
 * gasta cuota si genera. Debe ir por fuera de la regla de Compose: `@get:Rule(order = 0)` y la de
 * Compose con un orden mayor.
 */
class AiConfigRule : ExternalResource() {
    override fun after() {
        AiBackground.cancelPending()
        AiBackground.config = AiBackground.Config()
    }
}

/**
 * La marca con la que Compose recuerda que ya tiene en camino el aviso de cambios de estado. Cuando
 * Robolectric tira ese aviso al limpiar la cola del hilo principal entre dos tests, la marca se
 * queda puesta y Compose no vuelve a mandar ninguno en lo que queda de JVM.
 *
 * Los tests ponen la marca a mano para simularlo. No se vacía la cola de verdad
 * (`ShadowPausedLooper.resetLooperToInitialState`): a mitad de un test deja el hilo principal sin
 * poder atender a Espresso y el test se cuelga para siempre, sin que salte ninguna espera.
 */
private val composeNotificationSent: AtomicBoolean =
    Class.forName("androidx.compose.ui.platform.GlobalSnapshotManager").getDeclaredField("sent")
        .apply { isAccessible = true }.get(null) as AtomicBoolean

/** El mundo tal y como lo coloca la app en la pantalla del test. */
private fun ComposeTestRule.worldFor(stage: Int): World {
    waitForIdle()
    val size = onRoot().fetchSemanticsNode().size
    return World.of(LevelManager.levelFor(stage), size.width.toFloat(), size.height.toFloat())
}

/**
 * Lanza la bola con el tirachinas para que salga con velocidad [vel].
 * El dedo se apoya en la bola (si se apoya lejos, la app ignora el gesto) y el arrastre empieza en
 * pasos de 3 px, como un dedo real. El tiro sale según dónde se suelta.
 * Con [release] a false se mantiene el dedo apoyado para comprobar el indicador de apuntado.
 * [at] es dónde empieza el nivel en la pantalla, si no arriba del todo (con banner).
 */
private fun ComposeTestRule.shoot(world: World, vel: Offset, release: Boolean = true, at: Offset = Offset.Zero) {
    val drag = Offset(-vel.x / Physics.DRAG_TO_VELOCITY, -vel.y / Physics.DRAG_TO_VELOCITY)
    val start = world.start + at
    onRoot().performTouchInput {
        val length = drag.getDistance()
        down(start)
        var moved = 3f
        while (moved < minOf(length, world.ballRadius * 2.5f)) {
            moveTo(start + drag * (moved / length))
            moved += 3f
        }
        moveTo(start + drag)
        if (release) up()
    }
}

/**
 * El mundo cuando hay banner: el nivel ocupa la pantalla menos la franja de arriba. Devuelve
 * también dónde empieza, para [shoot].
 */
private fun ComposeTestRule.worldBelowBanner(stage: Int): Pair<World, Offset> {
    waitForIdle()
    val root = onRoot().fetchSemanticsNode().size
    val banner = onNodeWithTag(AdMobAds.BANNER_TAG).fetchSemanticsNode().boundsInRoot
    return World.of(LevelManager.levelFor(stage), root.width.toFloat(), root.height - banner.bottom) to Offset(0f, banner.bottom)
}

/** Gana el nivel [stage] en pantalla y pulsa «Siguiente nivel». */
private fun ComposeTestRule.winAndAdvance(stage: Int) {
    val world = worldFor(stage)
    shoot(world, robustWinningShot(world))
    waitForText(Hud.WIN_TITLE)
    onNodeWithText(Hud.NEXT_LEVEL).performClick()
    waitForText("Nivel ${stage + 1}")
}

/** Falla los intentos que quedan con tiros flojos hasta el game over. */
private fun ComposeTestRule.loseAllAttempts(world: World) {
    repeat(ATTEMPTS - 1) { weakShot(world); waitForDescription("Intentos: ${ATTEMPTS - 1 - it}") }
    weakShot(world)
    waitForText(Hud.GAME_OVER_TITLE)
}

/** Tiro flojo hacia arriba: nunca llega al agujero y acaba cayendo. */
private fun ComposeTestRule.weakShot(world: World) = shoot(world, Offset(0f, -world.maxLaunchSpeed * 0.2f))

/**
 * Un tiro que entra, cuyos vecinos (algo más de ángulo o de fuerza) también entran y cuyo
 * arrastre cabe en la pantalla (el dedo no puede salirse por abajo).
 */
private fun robustWinningShot(world: World): Offset =
    robustWinningShotOrNull(world) ?: error("no hay ningún tiro ganador con margen")

private fun robustWinningShotOrNull(world: World): Offset? {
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
    return null
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class EncholocarAppTest {
    @get:Rule(order = 0) val ai = AiConfigRule()
    @get:Rule(order = 1) val snapshots = SnapshotNotificationsRule()
    @get:Rule(order = 2) val rule = createComposeRule()

    @Before fun setUp() = disableAi()

    @Test
    fun `aunque se pierda el aviso de cambios de estado de Compose, el juego se sigue viendo`() {
        // Regresión: cuando Robolectric descartaba ese aviso entre dos tests, la pantalla dejaba de
        // enterarse de los tiros y todos los tests posteriores que lanzaban la bola se colgaban 60 s
        launch()
        val world = rule.worldFor(1)
        composeNotificationSent.set(true) // Compose cree que su aviso va en camino, pero se perdió
        try {
            rule.weakShot(world)

            rule.waitForDescription("Intentos: 2")
        } finally {
            composeNotificationSent.set(false)
        }
    }

    /** Abre la app y espera a que el nivel esté calculado y en pantalla. */
    private fun launch(startStage: Int = 1, devMode: Boolean = false, admin: Boolean = false, ads: GameAds = NoAds) {
        rule.setContent { MyApplicationTheme { EncholocarApp(startStage, devMode, admin, ads = ads) } }
        rule.waitForText("Nivel $startStage")
    }

    @Test
    fun `la politica de privacidad se puede consultar sin administracion ni conexion`() {
        launch()

        rule.onNodeWithText("Privacidad").assertIsDisplayed().performClick()
        rule.onNodeWithText("Política de privacidad").assertIsDisplayed()
        // La política tapa toda la pantalla: su propio botón no queda debajo
        rule.onNodeWithText("Privacidad").assertDoesNotExist()
        rule.onNodeWithText("Volver al juego").performClick()

        rule.onNodeWithText("Política de privacidad").assertDoesNotExist()
        rule.onNodeWithText("Nivel 1").assertIsDisplayed()
    }

    @Test
    fun `consultar la politica conserva el nivel las estrellas y los intentos gastados`() {
        launch()
        val first = rule.worldFor(1)
        rule.shoot(first, robustWinningShot(first))
        rule.waitForText(Hud.WIN_TITLE)
        val stars = shownStars()
        rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()
        rule.waitForText("Nivel 2")
        rule.weakShot(rule.worldFor(2))
        rule.waitForDescription("Intentos: 2")

        rule.onNodeWithText("Privacidad").performClick()
        rule.onNodeWithText("Volver al juego").performClick()

        rule.onNodeWithText("Nivel 2").assertIsDisplayed()
        rule.onNodeWithText("★ $stars").assertIsDisplayed()
        rule.onNodeWithContentDescription("Intentos: 2").assertIsDisplayed()
    }

    @Test
    fun `reportar una imagen solo se ofrece con un nivel en pantalla y fuera del modo dev`() {
        val stage = 25_001
        var devMode by mutableStateOf(false)
        val gate = CompletableDeferred<Unit>()
        rule.setContent {
            MyApplicationTheme {
                // Al abrir la compuerta llega un nivel ya conocido: calcular el 25 001 tardaría
                EncholocarApp(stage, devMode, loadLevel = { gate.await(); LevelManager.levelFor(1) })
            }
        }
        rule.waitForText(preparingLabel(stage))
        rule.onNodeWithText(ImageReport.OPEN).assertDoesNotExist()

        gate.complete(Unit)
        rule.waitForText("Nivel 1")
        rule.onNodeWithText(ImageReport.OPEN).assertIsDisplayed()

        devMode = true
        rule.waitForIdle()
        rule.onNodeWithText(ImageReport.OPEN).assertDoesNotExist()
    }

    @Test
    fun `la pantalla de reportar tapa el menu y se cierra sin enviar nada`() {
        launch()
        rule.onNodeWithText(ImageReport.OPEN).performClick()
        rule.onNodeWithText(ImageReport.TITLE).assertIsDisplayed()
        rule.onNodeWithText(PrivacyPolicy.OPEN).assertDoesNotExist()
        rule.onNodeWithText(ImageReport.CANCEL).performClick()

        rule.onNodeWithText(ImageReport.TITLE).assertDoesNotExist()
        rule.onNodeWithText("Nivel 1").assertIsDisplayed()
        val context: Context = ApplicationProvider.getApplicationContext()
        assertFalse(AiBackground.isHidden(context, 1))
    }

    @Test
    fun `reportar pausa el tiro y al volver este continua`() {
        launch()
        val world = rule.worldFor(1)
        rule.mainClock.autoAdvance = false
        try {
            rule.weakShot(world)
            repeat(3) {
                rule.waitForIdle()
                rule.mainClock.advanceTimeByFrame()
            }
            rule.onNodeWithText(ImageReport.OPEN).performClick()
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeBy(20_000)
            rule.waitForIdle()
            rule.onNodeWithContentDescription("Intentos: 3").assertExists()
            rule.onNodeWithText(ImageReport.CANCEL).performClick()
            rule.mainClock.advanceTimeByFrame()
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.waitForDescription("Intentos: 2")
    }

    @Test
    fun `la politica se puede abrir aunque el primer nivel siga cargando`() {
        val stage = 25_001
        rule.setContent { MyApplicationTheme { EncholocarApp(stage, loadLevel = gatedLoader) } }
        rule.waitForText(preparingLabel(stage))

        rule.onNodeWithText("Privacidad").performClick()
        rule.onNodeWithText("Política de privacidad").assertIsDisplayed()
        rule.onNodeWithText("Volver al juego").performClick()

        rule.onNodeWithText(preparingLabel(stage)).assertIsDisplayed()
    }

    @Test
    fun `consultar la politica pausa el tiro y al volver este continua`() {
        launch()
        val world = rule.worldFor(1)
        rule.mainClock.autoAdvance = false
        try {
            rule.weakShot(world)
            repeat(3) {
                rule.waitForIdle()
                rule.mainClock.advanceTimeByFrame()
            }
            rule.onNodeWithText("Privacidad").performClick()
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeBy(20_000)
            rule.waitForIdle()
            rule.onNodeWithContentDescription("Intentos: 3").assertExists()
            rule.onNodeWithText("Volver al juego").performClick()
            rule.mainClock.advanceTimeByFrame()
        } finally {
            rule.mainClock.autoAdvance = true
        }

        rule.onNodeWithText("Política de privacidad").assertDoesNotExist()
        rule.waitForDescription("Intentos: 2")
    }

    /**
     * Cargador de niveles que no entrega el de un stage hasta que el test lo suelta con [release].
     * Los tests que lo usan trabajan con stages que ningún otro test toca, para que no estén ya
     * calculados.
     */
    private val gates = ConcurrentHashMap<Int, CompletableDeferred<Unit>>()
    private fun gate(stage: Int) = gates.getOrPut(stage) { CompletableDeferred() }
    private fun release(stage: Int) = gate(stage).complete(Unit)
    private val gatedLoader: suspend (Int) -> LevelSpec = { stage ->
        gate(stage).await()
        loadLevelInBackground(stage)
    }

    @Test
    fun `al abrir muestra el stage 1 con 3 intentos y su checkpoint`() {
        launch()

        rule.onNodeWithText("Nivel 1").assertIsDisplayed()
        rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()
        rule.onNodeWithContentDescription("Checkpoint: nivel 1", substring = true).assertIsDisplayed()
        rule.onNodeWithText(Hud.WIN_TITLE).assertDoesNotExist()
        rule.onNodeWithText(Hud.GAME_OVER_TITLE).assertDoesNotExist()
    }

    @Test
    fun `la pelota muestra un brillo amarillo claro y conserva su contorno amarillo`() {
        launch()
        val world = rule.worldFor(1)
        val view = (rule.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val bitmap = rule.runOnIdle { view.drawToBitmap() }
        // Captura para revisar también el acabado visual, además de comprobar los píxeles.
        val screenshot = java.io.File("build/outputs/tests/ball-highlight.png")
        screenshot.parentFile?.mkdirs()
        screenshot.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fun colorAt(x: Float, y: Float) = bitmap.getPixel(
            (world.start.x + x * world.ballRadius).roundToInt(),
            (world.start.y + y * world.ballRadius).roundToInt(),
        )

        assertEquals("reflejo pequeño arriba a la izquierda", 0xFFFFF4B0.toInt(), colorAt(-0.28f, -0.315f))
        assertEquals("tono intermedio en el centro", 0xFFFBE67E.toInt(), colorAt(0f, 0f))
        assertEquals("el borde conserva el amarillo original", 0xFFF1C40F.toInt(), colorAt(0.92f, 0f))
        assertEquals("el brillo no sale de la pelota", colorAt(-1.15f, 0f), colorAt(1.15f, 0f))
        assertTrue("fuera de la pelota se ve el fondo", colorAt(1.15f, 0f) != 0xFFF1C40F.toInt())
    }

    @Test
    fun `al apuntar los segmentos tienen extremos redondos y se acortan hacia la punta`() {
        launch()
        val world = rule.worldFor(1)
        val speed = world.maxLaunchSpeed * 0.8f
        try {
            rule.shoot(world, Offset(0f, -speed), release = false)
            val view = (rule.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
            val bitmap = rule.runOnIdle { view.drawToBitmap() }
            val screenshot = java.io.File("build/outputs/tests/aim-indicator.png")
            screenshot.parentFile?.mkdirs()
            screenshot.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

            // Recorre el indicador desde fuera de la bola hasta su punta y localiza cada trazo.
            val x = world.start.x.toInt()
            val runs = mutableListOf<MutableList<Int>>()
            var insideDash = false
            val from = (world.ballRadius * 1.4f).roundToInt()
            val to = (speed / Physics.DRAG_TO_VELOCITY + 16f).roundToInt()
            for (distance in from..to) {
                val y = world.start.y.roundToInt() - distance
                val painted = Color.red(bitmap.getPixel(x, y)) > 100
                if (painted) {
                    if (!insideDash) runs.add(mutableListOf())
                    runs.last().add(y)
                }
                insideDash = painted
            }
            // El primero puede estar cortado por el comienzo del recorrido o por la propia bola.
            val dashes = runs.drop(1)
            assertTrue("se ven varios segmentos separados", dashes.size >= 3)
            val lengths = dashes.map { it.size }
            assertTrue("longitudes decrecientes: $lengths", lengths.zipWithNext().all { (a, b) -> b < a })

            val dash = dashes.first()
            val side = Color.red(bitmap.getPixel(x + 3, dash[dash.size / 2]))
            val tip = Color.red(bitmap.getPixel(x, dash.last()))
            val corner = Color.red(bitmap.getPixel(x + 3, dash.last()))
            assertTrue("el centro mantiene el grosor", side > 100)
            assertTrue("el extremo se curva y deja libre la esquina", corner < tip - 20)
        } finally {
            rule.onRoot().performTouchInput { cancel() }
        }
    }

    /** Píxeles claros en la línea por la que sale el indicador al apuntar recto hacia arriba con [speed]. */
    private fun aimPixels(world: World, speed: Float): Int {
        val view = (rule.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val bitmap = rule.runOnIdle { view.drawToBitmap() }
        val from = (world.ballRadius * 1.4f).roundToInt()
        val to = (speed / Physics.DRAG_TO_VELOCITY).roundToInt()
        return (from..to).count { Color.red(bitmap.getPixel(world.start.x.toInt(), world.start.y.roundToInt() - it)) > 100 }
    }

    @Test
    fun `un arrastre que se aleja de golpe de la bola tambien apunta y lanza`() {
        // Regresión: con la app perdiendo frames (niveles avanzados, niveles calculándose de fondo)
        // el primer movimiento que llega ya está lejos de la bola. Antes se medía ahí la distancia
        // a la bola y el gesto se ignoraba: ni indicador ni tiro
        launch()
        val world = rule.worldFor(1)
        val speed = world.maxLaunchSpeed * 0.8f
        val pull = Offset(0f, speed / Physics.DRAG_TO_VELOCITY)
        assertTrue("el salto es mayor que el alcance de la bola", pull.y > world.ballRadius * Physics.GRAB_RADII * 2)
        val idle = aimPixels(world, speed)
        try {
            rule.onRoot().performTouchInput {
                down(world.start)
                moveTo(world.start + pull)
            }
            assertTrue("se ve el indicador", aimPixels(world, speed) > idle + 20)
        } finally {
            rule.onRoot().performTouchInput { cancel() }
        }

        // Y el tiro sale: hacia un lado, que nunca entra y gasta un intento
        val side = Offset(-world.maxLaunchSpeed * 0.5f / Physics.DRAG_TO_VELOCITY, 0f)
        rule.onRoot().performTouchInput {
            down(world.start)
            moveTo(world.start + side)
            up()
        }
        rule.waitForDescription("Intentos: 2")
    }

    @Test
    fun `apoyar el dedo lejos de la bola no apunta aunque el arrastre pase por ella`() {
        launch()
        val world = rule.worldFor(1)
        val far = Offset(0f, world.ballRadius * (Physics.GRAB_RADII + 1f))
        rule.onRoot().performTouchInput {
            down(world.start - far)
            var moved = 0f
            while (moved < far.y * 3) {
                moved += 3f
                moveTo(world.start - far + Offset(0f, moved))
            }
            up()
        }
        rule.mainClock.advanceTimeBy(3_000)

        rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()
    }

    @Test
    fun `si el sistema cancela el arrastre se deja de apuntar y no hay tiro`() {
        // Pasa al tirar hasta el borde de abajo con navegación por gestos. Antes el juego se
        // quedaba apuntando, con el indicador congelado
        launch()
        val world = rule.worldFor(1)
        val speed = world.maxLaunchSpeed * 0.8f
        val idle = aimPixels(world, speed)
        rule.shoot(world, Offset(0f, -speed), release = false)
        assertTrue("apuntando se ve el indicador", aimPixels(world, speed) > idle + 20)

        rule.onRoot().performTouchInput { cancel() }

        assertEquals("el indicador desaparece", idle, aimPixels(world, speed))
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()
        // Y se puede volver a tirar con normalidad
        rule.weakShot(world)
        rule.waitForDescription("Intentos: 2")
    }

    @Test
    fun `los obstaculos moviles se mueven solos entre tiro y tiro, y se puede seguir jugando`() {
        val stage = LevelManager.FIRST_MOVING_PLANK_STAGE
        // Ya calculado: la app no tiene que esperarlo
        LevelManager.levelFor(stage)
        launch(startStage = stage)
        val world = rule.worldFor(stage)
        assertTrue("el stage lleva un tablón móvil", world.plankSways.first() != null)
        val view = (rule.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        // La franja de pantalla por la que va y viene el tablón
        val y = world.obstacles.first().center.y.roundToInt()
        fun strip() = rule.runOnIdle { view.drawToBitmap() }.let { bitmap -> (0 until bitmap.width).map { bitmap.getPixel(it, y) } }

        val before = strip()
        rule.mainClock.advanceTimeBy(1_000)
        assertTrue("sin tocar nada, el tablón ha cambiado de sitio", strip() != before)

        rule.weakShot(world)
        rule.waitForDescription("Intentos: 2")
        val afterShot = strip()
        rule.mainClock.advanceTimeBy(1_000)
        assertTrue("tras el tiro sigue moviéndose", strip() != afterShot)
    }

    @Test
    fun `en un stage sin obstaculos moviles el nivel se queda quieto`() {
        launch()
        val world = rule.worldFor(1)
        assertFalse(world.moves)
        val view = (rule.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val before = rule.runOnIdle { view.drawToBitmap() }

        rule.mainClock.advanceTimeBy(1_000)

        assertTrue(rule.runOnIdle { view.drawToBitmap() }.sameAs(before))
    }

    @Test
    fun `se puede empezar en otro stage y muestra el checkpoint que le toca`() {
        launch(startStage = 7)

        rule.onNodeWithText("Nivel 7").assertIsDisplayed()
        rule.onNodeWithContentDescription("Checkpoint: nivel 6", substring = true).assertIsDisplayed()
    }

    @Test
    fun `si no se puede generar el fondo se avisa en pantalla, sin detalles tecnicos, y se puede seguir jugando`() {
        launch()

        rule.waitForText(Hud.backgroundError(null, debug = false))
        rule.onNodeWithText("BACKEND_URL", substring = true).assertDoesNotExist()

        // El juego sigue funcionando sin fondo
        rule.weakShot(rule.worldFor(1))
        rule.waitForDescription("Intentos: 2")
    }

    @Test
    fun `en los builds de desarrollo el aviso de error lleva el detalle tecnico`() {
        launch(admin = true)

        rule.waitForText("BACKEND_URL no configurada", substring = true)
        rule.onNodeWithText(Hud.backgroundError(null, debug = false), substring = true).assertIsDisplayed()
    }

    @Test
    fun `cada tiro fallado gasta un intento y la bola vuelve a la salida`() {
        launch()
        val world = rule.worldFor(1)

        rule.weakShot(world)
        rule.waitForDescription("Intentos: 2")
        rule.onNodeWithText(Hud.GAME_OVER_TITLE).assertDoesNotExist()

        rule.weakShot(world)
        rule.waitForDescription("Intentos: 1")
        rule.onNodeWithText("Nivel 1").assertIsDisplayed()
    }

    @Test
    fun `al tercer fallo termina el juego y reiniciar devuelve los 3 intentos`() {
        launch()
        val world = rule.worldFor(1)

        repeat(2) { rule.weakShot(world); rule.waitForDescription("Intentos: ${2 - it}") }
        rule.weakShot(world)
        rule.waitForText(Hud.GAME_OVER_TITLE)
        rule.onNodeWithText(Hud.backToCheckpoint(1)).assertIsDisplayed()

        rule.onNodeWithText(Hud.retry(1)).performClick()

        rule.waitForDescription("Intentos: 3")
        rule.onNodeWithText(Hud.GAME_OVER_TITLE).assertDoesNotExist()
        rule.onNodeWithText("Nivel 1").assertIsDisplayed()
    }

    /**
     * Abre la app en una caja que el test puede encoger con [small] (multiventana, un plegable),
     * pegada arriba a la izquierda para que los toques valgan igual. Devuelve el mundo grande.
     */
    private fun launchResizable(small: androidx.compose.runtime.MutableState<Boolean>): World {
        rule.setContent {
            MyApplicationTheme {
                Box(if (small.value) Modifier.fillMaxSize(0.8f) else Modifier.fillMaxSize()) { EncholocarApp() }
            }
        }
        rule.waitForText("Nivel 1")
        return rule.worldFor(1)
    }

    @Test
    fun `si cambia el tamano de la pantalla no se recuperan los intentos gastados`() {
        val small = mutableStateOf(false)
        val world = launchResizable(small)
        rule.weakShot(world)
        rule.waitForDescription("Intentos: 2")

        small.value = true
        rule.waitForIdle()

        rule.onNodeWithContentDescription("Intentos: 2").assertIsDisplayed()
        // Y se sigue jugando en el tamaño nuevo, con la bola en su salida
        val smaller = World.of(LevelManager.levelFor(1), world.screenW * 0.8f, world.screenH * 0.8f)
        rule.weakShot(smaller)
        rule.waitForDescription("Intentos: 1")
    }

    @Test
    fun `si cambia el tamano de la pantalla tras un game over sigue el game over`() {
        val small = mutableStateOf(false)
        val world = launchResizable(small)
        repeat(2) { rule.weakShot(world); rule.waitForDescription("Intentos: ${2 - it}") }
        rule.weakShot(world)
        rule.waitForText(Hud.GAME_OVER_TITLE)

        small.value = true
        rule.waitForIdle()

        rule.onNodeWithText(Hud.GAME_OVER_TITLE).assertIsDisplayed()
        rule.onNodeWithContentDescription("Intentos: 0").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    fun `en horizontal la bola se ve, se agarra y se lanza`() {
        launch()
        val world = rule.worldFor(1)
        assertTrue("la salida debe verse: ${world.start}", world.start.y + world.ballRadius < world.screenH)

        // Un tiro a media fuerza hacia arriba, que no llega al agujero y cae. En una pantalla tan
        // baja el de weakShot se arrastra tan poco que no siempre se reconoce como arrastre
        val vel = Offset(0f, -world.maxLaunchSpeed * 0.5f)
        assertEquals(ShotResult.FELL, Physics.simulate(world, vel))
        rule.shoot(world, vel)

        rule.waitForDescription("Intentos: 2")
    }

    @Test
    fun `tras un game over se vuelve al ultimo checkpoint, no al stage 1`() {
        launch(startStage = 8)
        val world = rule.worldFor(8)

        repeat(2) { rule.weakShot(world); rule.waitForDescription("Intentos: ${2 - it}") }
        rule.weakShot(world)
        rule.waitForText(Hud.GAME_OVER_TITLE)

        rule.onNodeWithText(Hud.retry(6)).performClick()

        rule.waitForText("Nivel 6")
        rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()
        rule.onNodeWithContentDescription("Checkpoint: nivel 6", substring = true).assertIsDisplayed()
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

        rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()
        // Y después se sigue pudiendo jugar con normalidad
        rule.weakShot(world)
        rule.waitForDescription("Intentos: 2")
    }

    @Test
    fun `con anuncios el banner va arriba, el nivel ocupa el resto y se juega igual`() {
        launch(ads = FakeAds(hasBanner = true))

        val banner = rule.onNodeWithTag(AdMobAds.BANNER_TAG).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(0f, banner.top)
        assertEquals(with(rule.density) { FakeAds.BANNER_HEIGHT.toPx() }, banner.height, 0.5f)
        val title = rule.onNodeWithText("Nivel 1").fetchSemanticsNode().boundsInRoot
        assertTrue("el marcador va debajo del banner", title.top >= banner.bottom)

        // La bola sale donde la coloca el nivel encogido, no donde iría sin banner
        val (world, at) = rule.worldBelowBanner(1)
        rule.shoot(world, robustWinningShot(world), at = at)
        rule.waitForText(Hud.WIN_TITLE)
    }

    /**
     * Regresión: los chips del reto y del viento iban bajo la barra de arriba y en muchos niveles
     * tapaban el agujero. Se miden en pantalla con el banner puesto (lo que menos sitio deja) y se
     * comparan con todos los niveles que trae la app, en varios momentos si algo se mueve.
     */
    private fun assertHudClear(fontScale: Float = 1f) {
        val stage = 40 // con viento y un reto de los largos; sin backend sale también el aviso del fondo
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MyApplicationTheme { EncholocarApp(stage, ads = FakeAds(hasBanner = true)) }
            }
        }
        rule.waitForText("Nivel $stage")
        rule.waitForText("No se pudo pintar el puesto")
        fun bounds(tag: String) = rule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val (shown, origin) = rule.worldBelowBanner(stage)
        val bar = bounds(TOP_BAR_TAG).translate(-origin)
        val info = bounds(SHOT_INFO_TAG).translate(-origin)
        val menu = rule.onNodeWithText(PrivacyPolicy.OPEN).fetchSemanticsNode().boundsInRoot.translate(-origin)
        assertTrue("dentro de la pantalla: $info", info.left >= 0 && info.bottom <= shown.screenH)
        assertFalse("los chips no pisan el menú: $info $menu", info.overlaps(menu))
        assertFalse("los chips no pisan la bola: $info", info.overlaps(Rect(shown.start, shown.ballRadius)))

        assertEquals(LevelPack.STAGES, LevelPack.bundled.size)
        LevelPack.bundled.forEach { (n, level) ->
            val world = World.of(level, shown.screenW, shown.screenH)
            for (frame in if (world.moves) 0..600 step 20 else 0..0) {
                val now = world.at(frame)
                val hole = Rect(now.hole, now.holeRadius * LevelManager.HOLE_RING)
                assertFalse("nivel $n: la barra tapa el agujero ($bar, $hole)", bar.overlaps(hole))
                assertFalse("nivel $n: los chips tapan el agujero ($info, $hole)", info.overlaps(hole))
                val obstacles = now.obstacles + (now.pegs + now.bumpers).map { Rect(it.center, it.radius) } +
                    now.slopes.flatMap { listOf(Rect(it.a, it.radius), Rect(it.b, it.radius)) } +
                    now.shapes.flatMap { shape -> shape.points.map { Rect(it, 1f) } } +
                    listOfNotNull(now.portal).flatMap { listOf(Rect(it.a, it.radius), Rect(it.b, it.radius)) }
                obstacles.forEach { assertFalse("nivel $n: los chips tapan un obstáculo ($info, $it)", info.overlaps(it)) }
            }
        }
    }

    @Test
    fun `el marcador no tapa el agujero ni los obstaculos en ningun nivel`() = assertHudClear()

    @Test
    @Config(qualifiers = "w360dp-h592dp-xhdpi")
    fun `en un movil pequeno el marcador tampoco tapa el agujero ni los obstaculos`() = assertHudClear()

    @Test
    fun `con la letra grande el marcador tampoco tapa el agujero ni los obstaculos`() = assertHudClear(fontScale = 1.3f)

    @Test
    fun `sin anuncios no hay franja de banner`() {
        launch()
        rule.onNodeWithTag(AdMobAds.BANNER_TAG).assertDoesNotExist()
    }

    @Test
    fun `el banner se vacia mientras la politica o reportar tapan el juego, sin mover el nivel`() {
        launch(ads = FakeAds(hasBanner = true))
        rule.onNodeWithText(FakeAds.BANNER_TEXT).assertIsDisplayed()

        rule.onNodeWithText(PrivacyPolicy.OPEN).performClick()
        rule.onNodeWithText(FakeAds.BANNER_TEXT).assertDoesNotExist()
        rule.onNodeWithTag(AdMobAds.BANNER_TAG).assertExists() // la franja sigue, vacía
        rule.onNodeWithText(PrivacyPolicy.CLOSE).performClick()
        rule.onNodeWithText(FakeAds.BANNER_TEXT).assertIsDisplayed()

        rule.onNodeWithText(ImageReport.OPEN).performClick()
        rule.onNodeWithText(FakeAds.BANNER_TEXT).assertDoesNotExist()
        rule.onNodeWithText(ImageReport.CANCEL).performClick()
        rule.onNodeWithText(FakeAds.BANNER_TEXT).assertIsDisplayed()
    }

    @Test
    fun `el primer intersticial sale al pasar al nivel 4, y si no hay ninguno cargado se pasa igual`() {
        val ads = FakeAds(interstitialReady = false)
        launch(ads = ads)

        rule.winAndAdvance(1)
        rule.winAndAdvance(2)
        assertEquals("los primeros niveles no tienen intersticial", 0, ads.interstitials)

        // Al pasar al 4 tocaba, pero no había ninguno cargado: se llega igual y se reintenta
        rule.winAndAdvance(3)
        assertEquals(0, ads.interstitials)
        rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()

        ads.interstitialReady = true
        rule.winAndAdvance(4)
        assertEquals(1, ads.interstitials)
    }

    @Test
    fun `tras un game over se puede ver un anuncio y seguir en el mismo nivel, una sola vez`() {
        val ads = FakeAds(rewardedReady = true)
        launch(ads = ads)
        val world = rule.worldFor(1)
        rule.loseAllAttempts(world)

        rule.onNodeWithText(Hud.CONTINUE_WITH_AD).assertIsDisplayed().performClick()

        assertEquals(1, ads.rewardedShown)
        rule.waitForDescription("Intentos: $ATTEMPTS")
        rule.onNodeWithText(Hud.GAME_OVER_TITLE).assertDoesNotExist()
        rule.onNodeWithText("Nivel 1").assertIsDisplayed()

        // Al volver a perder ya no se ofrece: queda volver al checkpoint
        rule.loseAllAttempts(world)
        rule.onNodeWithText(Hud.CONTINUE_WITH_AD).assertDoesNotExist()
        rule.onNodeWithText(Hud.retry(1)).performClick()
        rule.waitForDescription("Intentos: $ATTEMPTS")

        // Reiniciar el nivel vuelve a ofrecerlo
        rule.loseAllAttempts(world)
        rule.onNodeWithText(Hud.CONTINUE_WITH_AD).assertIsDisplayed()
    }

    @Test
    fun `si se cierra el recompensado antes de tiempo se sigue sin intentos`() {
        val ads = FakeAds(rewardedReady = true, rewards = false)
        launch(ads = ads)
        rule.loseAllAttempts(rule.worldFor(1))

        rule.onNodeWithText(Hud.CONTINUE_WITH_AD).performClick()

        assertEquals(1, ads.rewardedShown)
        rule.onNodeWithText(Hud.GAME_OVER_TITLE).assertIsDisplayed()
        rule.onNodeWithContentDescription("Intentos: 0").assertIsDisplayed()
    }

    @Test
    fun `sin recompensado cargado no se ofrece seguir con un anuncio`() {
        val ads = FakeAds(rewardedReady = false)
        launch(ads = ads)
        rule.loseAllAttempts(rule.worldFor(1))

        rule.onNodeWithText(Hud.CONTINUE_WITH_AD).assertDoesNotExist()

        // Si llega mientras se mira la tarjeta, aparece el botón
        ads.rewardedReady = true
        rule.waitForText(Hud.CONTINUE_WITH_AD)
    }

    @Test
    fun `encholocar muestra el aviso y Siguiente Nivel pasa al stage 2 con 3 intentos`() {
        launch()
        val world = rule.worldFor(1)

        rule.weakShot(world)
        rule.waitForDescription("Intentos: 2")
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)

        rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()

        rule.waitForText("Nivel 2")
        rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()
        rule.onNodeWithText(Hud.WIN_TITLE).assertDoesNotExist()
    }

    @Test
    fun `el marcador muestra el mundo, las estrellas y el reto del nivel`() {
        launch()

        rule.onNodeWithContentDescription("Mundo 1 · 1/10", substring = true).assertIsDisplayed()
        rule.onNodeWithText("★ 0").assertIsDisplayed()
        rule.onNodeWithText(LevelManager.levelFor(1).challenge.label).assertIsDisplayed()
        rule.onNodeWithContentDescription("Racha", substring = true).assertDoesNotExist()
    }

    @Test
    fun `el ultimo stage de un mundo se anuncia como jefe`() {
        launch(startStage = 10)

        rule.onNodeWithContentDescription("Mundo 1 · 10/10 · 👑 Jefe", substring = true).assertIsDisplayed()
        rule.onNodeWithText(LevelManager.levelFor(10).challenge.label).assertIsDisplayed()
    }

    /** Estrellas que hay en pantalla, según la tarjeta de la victoria. */
    private fun shownStars(): Int = (1..Stars.MAX).single {
        rule.onAllNodesWithContentDescription(Stars.text(it)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `encholocar a la primera da al menos dos estrellas y se suman al marcador`() {
        launch()
        val world = rule.worldFor(1)

        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)

        rule.onNodeWithContentDescription("A la primera: conseguida").assertIsDisplayed()
        val stars = shownStars()
        assertTrue("estrellas: $stars", stars >= 2)
        // La tercera solo si se marca el reto como conseguido, y al revés
        val challengeLine = Stars.challengeLabel(LevelManager.levelFor(1).challenge)
        val challengeMet = rule.onAllNodesWithContentDescription("$challengeLine: conseguida").fetchSemanticsNodes().isNotEmpty()
        assertEquals(challengeMet, stars == 3)
        rule.onNodeWithText("★ $stars").assertIsDisplayed()

        rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()
        rule.waitForText("Nivel 2")
        rule.onNodeWithText("★ $stars").assertIsDisplayed()
        rule.onNodeWithText(LevelManager.levelFor(2).challenge.label).assertIsDisplayed()
    }

    @Test
    fun `encholocar despues de fallar no da la estrella de a la primera`() {
        launch()
        val world = rule.worldFor(1)

        rule.weakShot(world)
        rule.waitForDescription("Intentos: 2")
        rule.onNodeWithText("★ 0").assertIsDisplayed()
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)

        rule.onNodeWithContentDescription("A la primera: sin conseguir").assertIsDisplayed()
        val stars = shownStars()
        assertTrue("estrellas: $stars", stars in 1..2)
        rule.onNodeWithText("★ $stars").assertIsDisplayed()
        rule.onNodeWithText("seguidos a la primera", substring = true).assertDoesNotExist()
    }

    @Test
    fun `al llegar a un checkpoint nuevo se anuncia`() {
        launch(startStage = 5)
        val world = rule.worldFor(5)

        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)
        rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()
        rule.waitForText("Nivel 6")

        rule.waitForText(Hud.checkpointBanner(6))
        rule.onNodeWithContentDescription("Checkpoint: nivel 6", substring = true).assertIsDisplayed()
    }

    @Test
    fun `el aviso de checkpoint se quita solo pasado su tiempo`() {
        launch(startStage = 5)
        val world = rule.worldFor(5)
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)
        rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()
        rule.waitForText(Hud.checkpointBanner(6))

        rule.mainClock.advanceTimeBy(Hud.BANNER_MILLIS / 2)
        rule.onNodeWithText(Hud.checkpointBanner(6)).assertExists()
        rule.mainClock.advanceTimeBy(Hud.BANNER_MILLIS)
        rule.waitUntil(5_000) { rule.onAllNodesWithText(Hud.checkpointBanner(6)).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("Nivel 6").assertIsDisplayed()
    }

    @Test
    fun `en modo dev el boceto del puesto se pinta en el marco del nivel`() {
        launch(devMode = true)
        rule.waitForText(DEV_MODE_STATUS)
        val world = rule.worldFor(1)
        val view = (rule.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val bitmap = rule.runOnIdle { view.drawToBitmap() }
        val sketch = AiBackground.sketch().asAndroidBitmap()
        fun close(a: Int, b: Int) = listOf(Color::red, Color::green, Color::blue).all { abs(it(a) - it(b)) <= 12 }

        // Puntos por todo lo que se ve del marco: casi todos son el boceto; alguno cae en un
        // elemento del nivel o en el marcador
        val points = (1..9).flatMap { i -> (1..19).map { j -> i / 10f to j / 20f } }
            .map { (u, v) -> Offset(world.frame.left + u * world.frame.width, world.frame.top + v * world.frame.height) }
            .filter { it.x >= 0f && it.x < bitmap.width }
        val matching = points.count { p ->
            val su = ((p.x - world.frame.left) / world.frame.width * sketch.width).toInt().coerceIn(0, sketch.width - 1)
            val sv = ((p.y - world.frame.top) / world.frame.height * sketch.height).toInt().coerceIn(0, sketch.height - 1)
            close(bitmap.getPixel(p.x.toInt(), p.y.toInt()), sketch.getPixel(su, sv))
        }
        assertTrue("$matching de ${points.size} puntos son del boceto", matching > points.size * 0.6)
    }

    @Test
    fun `la bola en vuelo deja una estela detras`() {
        launch()
        val world = rule.worldFor(1)
        val view = (rule.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val x = world.start.x.roundToInt()
        // La columna por la que sube la bola, por encima de donde está al empezar
        val rows = (world.ballRadius * 1.2f).roundToInt()..(world.ballRadius * 8f).roundToInt()
        fun column() = rule.runOnIdle { view.drawToBitmap() }.let { b -> rows.map { b.getPixel(x, world.start.y.roundToInt() - it) } }
        val before = column()

        rule.mainClock.autoAdvance = false
        try {
            rule.shoot(world, Offset(0f, -world.maxLaunchSpeed * 0.35f))
            // Con el reloj parado, cada frame se avanza a mano y se deja a la pantalla enterarse
            repeat(14) {
                rule.waitForIdle()
                rule.mainClock.advanceTimeByFrame()
            }
            val changed = column().zip(before).count { (a, b) -> a != b }
            // La bola sola ocupa su diámetro; con la estela por debajo, bastante más
            assertTrue("cambiaron $changed filas; la bola mide ${2 * world.ballRadius}", changed > 2 * world.ballRadius * 1.3f)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `un stage con viento lo indica en el marcador`() {
        val windy = LevelManager.FIRST_WIND_STAGE
        launch(startStage = windy)

        rule.onNodeWithText(windLabel(LevelManager.levelFor(windy).wind)!!).assertIsDisplayed()
    }

    @Test
    fun `un stage con viento muestra las flechas con su fuerza y su sentido`() {
        val windy = LevelManager.FIRST_WIND_STAGE
        launch(startStage = windy)

        val description = Effects.windDescription(LevelManager.levelFor(windy).wind)!!
        rule.onNodeWithContentDescription(description).assertIsDisplayed()
    }

    @Test
    fun `el stage 1 no muestra viento`() {
        launch()

        rule.onNodeWithText("Nivel 1").assertIsDisplayed()
        rule.onNodeWithText("Viento", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Viento", substring = true).assertDoesNotExist()
    }

    @Test
    fun `el indicador de viento describe la fuerza y el sentido que recibe`() {
        var wind by mutableStateOf(0.24f)
        rule.setContent { WindIndicator(wind) }
        rule.onNodeWithContentDescription("Viento de fuerza 3 de 5 hacia la derecha").assertIsDisplayed()

        wind = -0.40f
        rule.onNodeWithContentDescription("Viento de fuerza 5 de 5 hacia la izquierda").assertExists()

        wind = 0f
        rule.onNodeWithContentDescription("Viento", substring = true).assertDoesNotExist()
    }

    @Test
    fun `un nivel con tablon inclinado, clavija y viento se juega y se gana`() {
        // El primer stage que lleva de todo y tiene un tiro con margen en la pantalla del test
        // (411x914 dp a densidad 3)
        val stage = (LevelManager.FIRST_WIND_STAGE..60).first {
            val level = LevelManager.levelFor(it)
            level.slopes.isNotEmpty() && level.pegs.isNotEmpty() && level.wind != 0f &&
                robustWinningShotOrNull(World.of(level, 1233f, 2742f)) != null
        }
        launch(startStage = stage)
        val world = rule.worldFor(stage)
        assertEquals("la pantalla del test no es la que se supuso al elegir el stage", 1233f, world.screenW, 0f)
        assertEquals(2742f, world.screenH, 0f)
        assertEquals(1, world.slopes.size.coerceAtMost(1))
        assertTrue(world.pegs.isNotEmpty() && world.wind != 0f)

        rule.weakShot(world)
        rule.waitForDescription("Intentos: 2")
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)
    }

    @Test
    fun `fuera del modo dev no hay botones para saltar de stage ni datos de dificultad`() {
        launch()

        rule.waitForText(Hud.backgroundError(null, debug = false), substring = true)
        rule.onNodeWithText(NEXT_LEVEL_DEV).assertDoesNotExist()
        rule.onNodeWithText(PREV_LEVEL).assertDoesNotExist()
        rule.onNodeWithText("Entra el", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Fallos", substring = true).assertDoesNotExist()
        rule.onNodeWithText(DEV_MODE_STATUS).assertDoesNotExist()
    }

    @Test
    fun `en modo dev se ve el boceto con la dificultad medida, sin intentar generar el fondo`() {
        launch(devMode = true)

        rule.waitForText(DEV_MODE_STATUS)
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(1)))
        // Sin claves, intentar generar habría dejado el aviso de error
        rule.onNodeWithText(Hud.backgroundError(null, debug = false), substring = true).assertDoesNotExist()
        rule.onNodeWithText(Hud.PAINTING).assertDoesNotExist()
    }

    @Test
    fun `un stage con figuras se abre, las cuenta en el resumen y se puede jugar`() {
        val stage = LevelManager.FIRST_SHAPE_STAGE
        launch(startStage = stage, devMode = true)

        val summary = Difficulty.summary(LevelManager.levelFor(stage))
        assertTrue(summary, "1 figura" in summary)
        rule.waitForText(summary)
        val world = rule.worldFor(stage)
        assertEquals(1, world.shapes.size)
        rule.weakShot(world)
        rule.waitForText("Fallos: 1")
    }

    @Test
    fun `en modo dev se salta de stage adelante y atras sin tener que ganar`() {
        launch(devMode = true)
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithText(PREV_LEVEL).assertIsNotEnabled() // no hay stage 0

        rule.onNodeWithText(NEXT_LEVEL_DEV).performClick()
        rule.waitForText("Nivel 2")
        rule.onNodeWithText(NEXT_LEVEL_DEV).performClick()
        rule.waitForText("Nivel 3")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(3)))
        rule.onNodeWithContentDescription("Intentos: ∞").assertIsDisplayed()

        rule.onNodeWithText(PREV_LEVEL).assertIsEnabled().performClick()
        rule.waitForText("Nivel 2")
        rule.onNodeWithText(DEV_MODE_STATUS).assertIsDisplayed()
    }

    @Test
    fun `en modo dev se juega igual - se falla, se gana y se pasa de nivel`() {
        launch(devMode = true)
        rule.waitForText(DEV_MODE_STATUS)
        val world = rule.worldFor(1)

        rule.weakShot(world)
        rule.waitForText("Fallos: 1")
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)
        rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()

        rule.waitForText("Nivel 2")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(2)))
        rule.onNodeWithText("Fallos: 0").assertIsDisplayed()
    }

    @Test
    fun `en modo dev los intentos son infinitos`() {
        launch(devMode = true)
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithContentDescription("Intentos: ∞").assertIsDisplayed()
        val world = rule.worldFor(1)

        // Más fallos de los que caben en una partida normal
        repeat(ATTEMPTS + 2) {
            rule.weakShot(world)
            rule.waitForText("Fallos: ${it + 1}")
            rule.onNodeWithText(Hud.GAME_OVER_TITLE).assertDoesNotExist()
            rule.onNodeWithContentDescription("Intentos: ∞").assertIsDisplayed()
        }

        // Y se sigue pudiendo tirar: la bola volvió a la salida cada vez
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)
    }

    @Test
    fun `el marcador de intentos muestra los que quedan, o infinito en modo dev`() {
        assertEquals("Intentos: 3", attemptsLabel(3, devMode = false))
        assertEquals("Intentos: 0", attemptsLabel(0, devMode = false))
        assertEquals("Intentos: ∞", attemptsLabel(3, devMode = true))
        assertEquals(3, ATTEMPTS)
    }

    @Test
    fun `al abrir en un stage sin calcular se avisa y el nivel no se calcula en el hilo de la interfaz`() {
        val stage = 7001
        rule.setContent { MyApplicationTheme { EncholocarApp(stage, loadLevel = gatedLoader) } }
        rule.waitForIdle()

        rule.onNodeWithText(preparingLabel(stage)).assertIsDisplayed()
        rule.onNodeWithText("Nivel $stage").assertDoesNotExist()
        assertNull("componer la pantalla no debe calcular el nivel", LevelManager.cached(stage))

        release(stage)

        rule.waitForText("Nivel $stage")
        rule.onNodeWithText(preparingLabel(stage)).assertDoesNotExist()
        rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()
    }

    @Test
    fun `al saltar a un stage sin calcular se sigue viendo el actual hasta que llega`() {
        val stage = 7101
        release(stage)
        rule.setContent { MyApplicationTheme { EncholocarApp(stage, devMode = true, loadLevel = gatedLoader) } }
        rule.waitForText("Nivel $stage")
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithText("Preparando", substring = true).assertDoesNotExist()

        rule.onNodeWithText(NEXT_LEVEL_DEV).performClick()
        rule.waitForIdle()

        // Antes esto calculaba el nivel en el hilo de la interfaz y Android daba la app por colgada
        rule.onNodeWithText(preparingLabel(stage + 1)).assertIsDisplayed()
        rule.onNodeWithText("Nivel $stage").assertIsDisplayed()
        assertNull(LevelManager.cached(stage + 1))

        // Otro toque sin esperar: se pide el siguiente y el de en medio ya no hace falta
        rule.onNodeWithText(NEXT_LEVEL_DEV).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(preparingLabel(stage + 2)).assertIsDisplayed()
        rule.onNodeWithText("Nivel $stage").assertIsDisplayed()

        release(stage + 2)

        rule.waitForText("Nivel ${stage + 2}")
        rule.onNodeWithText("Preparando", substring = true).assertDoesNotExist()
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(stage + 2)))
        assertNull("el stage que se saltó no se llega a calcular", LevelManager.cached(stage + 1))
    }

    @Test
    fun `volver atras mientras se calcula un stage cancela el salto`() {
        val stage = 7201
        release(stage)
        rule.setContent { MyApplicationTheme { EncholocarApp(stage, devMode = true, loadLevel = gatedLoader) } }
        rule.waitForText("Nivel $stage")

        rule.onNodeWithText(NEXT_LEVEL_DEV).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(preparingLabel(stage + 1)).assertIsDisplayed()
        rule.onNodeWithText(PREV_LEVEL).performClick()
        rule.waitForIdle()

        rule.onNodeWithText("Preparando", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Nivel $stage").assertIsDisplayed()
        release(stage + 1)
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Nivel $stage").assertIsDisplayed()
    }

    @Test
    fun `saltar de stage en modo dev deja el nivel nuevo listo para jugar`() {
        launch(devMode = true)
        rule.waitForText(DEV_MODE_STATUS)
        // Se salta con la bola en el aire
        rule.weakShot(rule.worldFor(1))

        rule.onNodeWithText(NEXT_LEVEL_DEV).performClick()

        rule.waitForText("Nivel 2")
        val world = rule.worldFor(2)
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)
    }
}

/** La pantalla del juego cuando el fondo se genera bien (con un Cloudflare falso). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class SparkAnimationTest {
    @get:Rule(order = 0) val ai = AiConfigRule()
    @get:Rule(order = 1) val snapshots = SnapshotNotificationsRule()
    @get:Rule(order = 2) val rule = createComposeRule()

    private fun burst(seed: Int) = Effects.burst(Offset(100f, 100f), Effects.BOUNCE_SPARKS, 2f, seed)

    @Test
    fun `las chispas se apagan solas`() {
        val sparks = mutableStateOf(burst(1))
        rule.setContent { SparkAnimation(sparks, gravity = 1f) }

        rule.waitUntil(20_000) { sparks.value.isEmpty() }
    }

    @Test
    fun `las chispas de un rebote que llega justo al apagarse las anteriores tambien se apagan`() {
        val sparks = mutableStateOf(burst(1))
        var bursts = 1
        rule.setContent {
            SparkAnimation(sparks, gravity = 1f)
            // Como el bucle de la física: otro rebote en el mismo instante en que se apagan las
            // chispas del anterior, antes de que la pantalla se entere de que no quedaba ninguna
            LaunchedEffect(Unit) {
                snapshotFlow { sparks.value.isEmpty() }.collect { empty ->
                    if (empty && bursts < 3) {
                        bursts++
                        sparks.value = burst(bursts)
                    }
                }
            }
        }

        rule.waitUntil(20_000) { bursts == 3 }
        rule.waitUntil(20_000) { sparks.value.isEmpty() }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class EncholocarAppBackgroundTest {
    @get:Rule(order = 0) val ai = AiConfigRule()
    @get:Rule(order = 1) val snapshots = SnapshotNotificationsRule()
    @get:Rule(order = 2) val rule = createComposeRule()
    private val worker = FakeWorker()
    // Peticiones al backend: fondos de stage y texturas de materiales, por separado
    private val scenes get() = worker.scenes
    private val textures get() = worker.textures
    // Si no es null, los fondos de stage no se entregan hasta que el test lo suelte
    @Volatile private var holdScenes: CountDownLatch? = null
    // Si no es null, solo el fondo del stage 1 se retiene hasta que el test lo suelte
    @Volatile private var holdFirstScene: CountDownLatch? = null

    @Before
    fun setUp() {
        worker.beforeResponse = { request ->
            val path = request.path!!
            if ("/background" in path) holdScenes?.await(20, TimeUnit.SECONDS)
            if (path == "/v1/stages/1/background") holdFirstScene?.await(20, TimeUnit.SECONDS)
        }
        worker.start()
    }

    @After
    fun tearDown() {
        holdScenes?.countDown()
        holdFirstScene?.countDown()
        worker.shutdown() // la configuración la restaura AiConfigRule
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun cachedFiles() = context.filesDir.walkTopDown().filter { it.isFile }.map { it.name }.toSet()

    /**
     * Espera a [condition] dejando que la pantalla avance mientras tanto: `waitUntil` con una
     * condición que no mira la interfaz no hace correr los efectos de Compose.
     */
    private fun waitWhilePlaying(condition: () -> Boolean) = rule.waitUntil(20_000) {
        rule.onRoot().fetchSemanticsNode()
        condition()
    }

    /** Espera a que esté el fondo del stage 1 y se haya quitado el aviso de que se está pintando. */
    private fun waitForBackground() = waitWhilePlaying {
        "stage_1.img" in cachedFiles() && rule.onAllNodesWithText(Hud.PAINTING).fetchSemanticsNodes().isEmpty()
    }

    /** Espera a que el fondo y las texturas que se adelantan de [stage] estén guardados. */
    private fun waitForPrepared(stage: Int) = waitWhilePlaying { prepared(stage) }

    private fun prepared(stage: Int) =
        "stage_$stage.img" in cachedFiles() && runBlocking { AiBackground.loadCachedTextures(context, stage) }.complete

    /** Los stages que se adelantan estando en [stage]. */
    private fun ahead(stage: Int) = stage + 1..stage + AiBackground.PREPARE_AHEAD

    /** Archivos de caché de los fondos y texturas de [stages]: cada textura, una vez. */
    private fun filesFor(stages: IntRange) =
        stages.map { "stage_$it.img" }.toSet() + stages.flatMap { s -> Material.entries.map { Sprites.cacheName(it, s) } }

    @Test
    fun `mientras genera el fondo lo indica y al terminar quita el aviso`() {
        holdScenes = CountDownLatch(1)
        rule.setContent { MyApplicationTheme { EncholocarApp() } }

        rule.waitForText(Hud.PAINTING)
        holdScenes?.countDown()
        waitForBackground()

        rule.onNodeWithText(Hud.backgroundError(null, debug = false), substring = true).assertDoesNotExist()
        assertTrue("el fondo del stage 1, antes que el del siguiente", scenes.get() >= 1)
    }

    @Test
    fun `al empezar el stage adelanta el fondo y las texturas de los tres siguientes`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        waitForBackground()

        ahead(1).forEach(::waitForPrepared)

        rule.onNodeWithText("Nivel 1").assertIsDisplayed()
        assertEquals(3, AiBackground.PREPARE_AHEAD)
        assertEquals("el del stage 1 y los de los tres siguientes", 4, scenes.get())
        // Cada tipo de puesto estrena su madera; la goma y el metal son los mismos para todos
        val expected = filesFor(1..4)
        assertEquals(expected, cachedFiles())
        assertEquals("cada textura, una sola vez", expected.size - 4, textures.get())
    }

    @Test
    fun `adelanta las imagenes sin esperar al fondo del stage ni a calcular los niveles siguientes`() {
        holdFirstScene = CountDownLatch(1)
        // Los niveles de los stages siguientes no llegan nunca: las imágenes no los necesitan
        val onlyFirst: suspend (Int) -> LevelSpec = { if (it == 1) loadLevelInBackground(1) else awaitCancellation() }
        rule.setContent { MyApplicationTheme { EncholocarApp(loadLevel = onlyFirst) } }
        rule.waitForText(Hud.PAINTING)

        waitWhilePlaying { ahead(1).all(::prepared) }

        assertFalse("el fondo del stage 1 sigue retenido", "stage_1.img" in cachedFiles())
        rule.onNodeWithText(Hud.PAINTING).assertIsDisplayed()
        holdFirstScene?.countDown()
        waitForBackground()
        assertEquals("cada fondo, una sola vez", 4, scenes.get())
    }

    @Test
    fun `reiniciar el mismo stage no vuelve a generar el fondo`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        waitForBackground()
        ahead(1).forEach(::waitForPrepared)
        val world = rule.worldFor(1)

        repeat(3) { rule.weakShot(world); if (it < 2) rule.waitForDescription("Intentos: ${2 - it}") else rule.waitForText(Hud.GAME_OVER_TITLE) }
        rule.onNodeWithText(Hud.retry(1)).performClick()
        rule.waitForDescription("Intentos: 3")

        assertEquals(4, scenes.get())
        assertEquals(filesFor(1..4).size - 4, textures.get())
    }

    @Test
    fun `el stage siguiente sale con el fondo ya hecho y adelanta uno mas`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        waitForBackground()
        ahead(1).forEach(::waitForPrepared)
        val world = rule.worldFor(1)

        rule.shoot(world, robustWinningShot(world))
        rule.waitForText(Hud.WIN_TITLE)
        rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()
        rule.waitForText("Nivel 2")
        ahead(2).forEach(::waitForPrepared)

        rule.onNodeWithText(Hud.PAINTING).assertDoesNotExist() // no se espera a los modelos
        assertEquals("cada stage, una sola vez: solo el 5 es nuevo", 5, scenes.get())
        assertEquals("cada textura, una sola vez", filesFor(1..5).size - 5, textures.get())
    }

    /** Abre la pantalla de reportar y elige [choice]. */
    private fun reportFromGame(choice: ImageReport.Choice) {
        rule.onNodeWithText(ImageReport.OPEN).performClick()
        rule.onNodeWithText(choice.label).performClick()
    }

    @Test
    fun `reportar el fondo lo quita al momento, avisa al backend y da las gracias`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        waitForBackground()

        reportFromGame(ImageReport.Choice.BACKGROUND)
        rule.waitForText(ImageReport.SENT)

        assertEquals(listOf("stages/1/background"), worker.reported.toList())
        assertTrue(AiBackground.isHidden(context, 1))
        rule.onNodeWithText("Nivel 1").assertIsDisplayed()
        rule.onNodeWithText(Hud.PAINTING).assertDoesNotExist()
        assertEquals("no se vuelve a pedir", 1, worker.count("/v1/stages/1/background"))
        // El aviso se va solo
        rule.mainClock.advanceTimeBy(Hud.BANNER_MILLIS + 1_000)
        rule.waitUntil(5_000) { rule.onAllNodesWithText(ImageReport.SENT).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `reportar los materiales los oculta todos y no los vuelve a pedir`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        waitForBackground()
        // Las de este stage y las de los que se adelantan: luego no se pide ninguna más
        ahead(1).forEach(::waitForPrepared)
        val requested = textures.get()

        reportFromGame(ImageReport.Choice.TEXTURES)
        rule.waitForText(ImageReport.SENT)

        Material.entries.forEach { assertTrue(it.name, AiBackground.isHidden(context, 1, it)) }
        assertEquals(3, worker.reported.size)
        assertFalse("el fondo sigue", AiBackground.isHidden(context, 1))
        assertEquals("el juego no vuelve a pedir las texturas ocultas", requested, textures.get())
    }

    @Test
    fun `al reportar, el juego se actualiza y da las gracias desde el hilo principal`() {
        // Desde otro hilo, el cambio se perdía a veces si coincidía con la pantalla pintándose, y
        // el aviso no salía nunca (una de cada 70 veces, en los tests)
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        waitForBackground()
        ahead(1).forEach(::waitForPrepared)
        val main = Looper.getMainLooper().thread
        val writes = CopyOnWriteArrayList<Pair<Thread, String>>()
        val observer = Snapshot.registerGlobalWriteObserver { writes += Thread.currentThread() to "$it" }
        try {
            reportFromGame(ImageReport.Choice.TEXTURES)
            rule.waitForText(ImageReport.SENT)
        } finally {
            observer.dispose()
        }

        // Los dos cambios del reporte: la versión de las imágenes (un entero) y el aviso. Las
        // cargas de imágenes no cuentan: en los tests también vuelven por otro hilo
        val report = writes.filter { (_, state) -> "MutableIntState" in state || ImageReport.SENT in state }
        assertTrue("no se ha visto el aviso", report.any { ImageReport.SENT in it.second })
        assertEquals(emptyList<Any>(), report.filter { it.first != main })
    }

    @Test
    fun `si el aviso no llega, la imagen queda oculta y se avisa con amabilidad`() {
        worker.reportFailure = okhttp3.mockwebserver.MockResponse().setResponseCode(500)
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        waitForBackground()

        reportFromGame(ImageReport.Choice.BACKGROUND)
        rule.waitForText(ImageReport.NOT_SENT)

        assertTrue(AiBackground.isHidden(context, 1))
        rule.onNodeWithText("HTTP", substring = true).assertDoesNotExist()
    }

    @Test
    fun `en modo dev no se llama a ningun modelo ni se guarda ningun fondo, aunque haya claves`() {
        rule.setContent { MyApplicationTheme { EncholocarApp(devMode = true) } }
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithText(NEXT_LEVEL_DEV).performClick()
        rule.waitForText("Nivel 2")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(2)))
        rule.mainClock.advanceTimeBy(2_000)

        assertEquals("ninguna petición a los modelos", 0, scenes.get() + textures.get())
        val context: Context = ApplicationProvider.getApplicationContext()
        assertTrue("nada en caché", context.filesDir.walkTopDown().none { it.name.endsWith(".img") })
        rule.onNodeWithText(Hud.PAINTING).assertDoesNotExist()
    }

    @Test
    fun `el modo dev no usa un fondo que ya estuviera en cache`() {
        // Primero se genera el fondo del stage 1 de forma normal...
        val context: Context = ApplicationProvider.getApplicationContext()
        kotlinx.coroutines.runBlocking { AiBackground.background(context, LevelManager.levelFor(1)) }
        assertEquals(1, scenes.get())

        // ...y en modo dev se sigue viendo el boceto, no ese fondo
        rule.setContent { MyApplicationTheme { EncholocarApp(devMode = true) } }
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithText(Hud.PAINTING).assertDoesNotExist()
        assertEquals(1, scenes.get())
        assertEquals("ni se generan texturas", 0, textures.get())
    }
}

/** Arranque real de la actividad y sus atajos de depuración (extras del intent). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class MainActivityTest {
    @get:Rule(order = 0) val ai = AiConfigRule()
    @get:Rule(order = 1) val snapshots = SnapshotNotificationsRule()
    @get:Rule(order = 2) val rule = createEmptyComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val realAds = adsFor
    private var adsCreated = 0

    @Before
    fun setUp() {
        disableAi()
        // Nunca el SDK de AdMob en un test: anuncios falsos, sin banner para que el nivel ocupe
        // toda la pantalla como en el resto de tests
        adsFor = { adsCreated++; FakeAds() }
    }

    @After
    fun tearDown() {
        adsFor = realAds
    }

    @Test
    fun `fuera del modo dev la actividad pone anuncios y en modo dev no`() {
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).putExtra("dev", true)).use {
            rule.waitForText(DEV_MODE_STATUS)
        }
        assertEquals("en modo dev no se crean anuncios", 0, adsCreated)

        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).putExtra("dev", false)).use {
            rule.waitForText("Nivel 1")
        }
        assertEquals(1, adsCreated)
    }

    @Test
    fun `la actividad arranca en el stage 1`() {
        // Con el extra, para no depender de lo que diga DEV_MODE en el .env de cada uno
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Nivel 1")
            rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()
        }
    }

    @Test
    fun `en debug el extra stage abre ese stage`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("stage", 4)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Nivel 4")
            rule.onNodeWithContentDescription("Checkpoint: nivel 1", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun `el extra dev activa el modo dev`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", true)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText(DEV_MODE_STATUS)
            rule.onNodeWithText(NEXT_LEVEL_DEV).assertIsDisplayed()
            rule.onNodeWithContentDescription("Intentos: ∞").assertIsDisplayed()
        }
    }

    @Test
    fun `el extra dev a false genera los fondos aunque DEV_MODE este activo`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false)
        ActivityScenario.launch<MainActivity>(intent).use {
            // Sin claves la generación falla, pero eso prueba que se intentó
            rule.waitForText(Hud.backgroundError(null, debug = false), substring = true)
            rule.onNodeWithText(DEV_MODE_STATUS).assertDoesNotExist()
            rule.onNodeWithText(NEXT_LEVEL_DEV).assertDoesNotExist()
        }
    }

    @Test
    fun `el modo dev sale de DEV_MODE, lo cambia el extra del intent y no existe fuera de debug`() {
        assertTrue(devModeFor(debug = true, flag = "true", extra = null))
        assertTrue("sin distinguir mayúsculas ni espacios", devModeFor(debug = true, flag = " TRUE ", extra = null))
        assertFalse(devModeFor(debug = true, flag = "false", extra = null))
        assertFalse("sin definir, apagado", devModeFor(debug = true, flag = "", extra = null))
        assertFalse("cualquier otro texto, apagado", devModeFor(debug = true, flag = "1", extra = null))

        assertTrue("el extra manda sobre el .env", devModeFor(debug = true, flag = "false", extra = true))
        assertFalse(devModeFor(debug = true, flag = "true", extra = false))

        assertFalse("nunca en release", devModeFor(debug = false, flag = "true", extra = null))
        assertFalse(devModeFor(debug = false, flag = "true", extra = true))
    }

    @Test
    fun `el juego va siempre en vertical`() {
        val info = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, info.screenOrientation)
    }

    @Test
    fun `al cerrar la app tras ganar y volver a abrirla se sigue en el nivel siguiente con las estrellas`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false)
        var stars = ""
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Nivel 1")
            val world = rule.worldFor(1)
            rule.shoot(world, robustWinningShot(world))
            rule.waitForText(Hud.WIN_TITLE)
            stars = "★ " + (1..Stars.MAX).single { rule.onAllNodesWithText("★ $it").fetchSemanticsNodes().isNotEmpty() }
        }

        // Una actividad nueva, sin estado guardado: como quitar la app de recientes y abrirla
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Nivel 2")
            rule.onNodeWithText(stars).assertIsDisplayed()
            rule.onNodeWithContentDescription("Intentos: 3").assertIsDisplayed()
        }
    }

    @Test
    fun `cerrar la app tras un game over no evita volver al checkpoint`() {
        val best = Progress(best = mapOf(1 to 3, 7 to 2), streak = 4)
        GameSave(context).save(SavedGame(8, best))
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Nivel 8")
            val world = rule.worldFor(8)
            rule.weakShot(world)
            rule.waitForDescription("Intentos: 2")
            rule.weakShot(world)
            rule.waitForDescription("Intentos: 1")
            assertEquals("a medio nivel se sigue en él", SavedGame(8, best), GameSave(context).load())
            rule.weakShot(world)
            rule.waitForText(Hud.GAME_OVER_TITLE)
        }

        assertEquals("sin racha, con sus estrellas", SavedGame(6, best.copy(streak = 0)), GameSave(context).load())
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Nivel 6")
            rule.onNodeWithText("★ 5").assertIsDisplayed()
        }
    }

    @Test
    fun `el modo dev y elegir stage a mano no pisan la partida guardada`() {
        val saved = SavedGame(3, Progress(best = mapOf(1 to 2, 2 to 3), streak = 1))
        GameSave(context).save(saved)
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).putExtra("dev", true)).use {
            rule.waitForText("Nivel 1")
            rule.onNodeWithText(NEXT_LEVEL_DEV).performClick()
            rule.waitForText("Nivel 2")
        }
        assertEquals(saved, GameSave(context).load())

        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false).putExtra("stage", 5)
        ActivityScenario.launch<MainActivity>(intent).use { rule.waitForText("Nivel 5") }
        assertEquals(saved, GameSave(context).load())
    }

    @Test
    fun `si Android recrea la actividad se sigue en el mismo nivel, con las estrellas y los intentos`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            rule.waitForText("Nivel 1")
            val world = rule.worldFor(1)
            rule.shoot(world, robustWinningShot(world))
            rule.waitForText(Hud.WIN_TITLE)
            rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()
            rule.waitForText("Nivel 2")
            val stars = "★ " + (1..Stars.MAX).single { rule.onAllNodesWithText("★ $it").fetchSemanticsNodes().isNotEmpty() }
            rule.weakShot(rule.worldFor(2))
            rule.waitForDescription("Intentos: 2")

            scenario.recreate() // como al cambiar de tema o de idioma, o al volver tras cerrarla el sistema

            rule.waitForText("Nivel 2")
            rule.onNodeWithText(stars).assertIsDisplayed()
            rule.onNodeWithContentDescription("Intentos: 2").assertIsDisplayed()
        }
    }

    @Test
    fun `si Android recrea la actividad tras ganar se sigue viendo la victoria`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            rule.waitForText("Nivel 1")
            val world = rule.worldFor(1)
            rule.shoot(world, robustWinningShot(world))
            rule.waitForText(Hud.WIN_TITLE)

            scenario.recreate()

            rule.waitForText(Hud.WIN_TITLE)
            rule.onNodeWithContentDescription("A la primera: conseguida").assertIsDisplayed()
            rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()
            rule.waitForText("Nivel 2")
        }
    }

    @Test
    fun `un extra stage invalido no rompe la app`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("stage", -3)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Nivel 1")
        }
    }

    @Test
    fun `si Android recrea la actividad la politica sigue abierta y se puede cerrar`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            rule.waitForText("Nivel 1")
            rule.weakShot(rule.worldFor(1))
            rule.waitForDescription("Intentos: 2")
            rule.onNodeWithText("Privacidad").performClick()

            scenario.recreate()

            rule.waitForText("Política de privacidad")
            rule.onNodeWithText("Volver al juego").performClick()
            rule.onNodeWithText("Nivel 1").assertIsDisplayed()
            rule.onNodeWithContentDescription("Intentos: 2").assertIsDisplayed()
        }
    }
}

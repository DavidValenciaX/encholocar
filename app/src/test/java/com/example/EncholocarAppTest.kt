package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val PHONE = "w411dp-h914dp-xxhdpi"

/** Sin claves, la generación del fondo falla al instante y los tests no tocan la red. */
private fun disableAi() {
    AiBackground.config = AiBackground.Config(cloudflareToken = "", bflKey = "", geminiKey = "")
}

private fun ComposeTestRule.waitForText(text: String, substring: Boolean = false, timeoutMs: Long = 20_000) =
    waitUntil(timeoutMs) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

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
 * entonces a adelantar el stage siguiente ([AiBackground.prepare]) con las claves reales, que
 * cuestan dinero. Debe ir por fuera de la regla de Compose: `@get:Rule(order = 0)` y la de
 * Compose con un orden mayor.
 */
class AiConfigRule : ExternalResource() {
    override fun after() {
        AiBackground.cancelPending()
        AiBackground.config = AiBackground.Config()
        AiBackground.debugSkipProviders = 0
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
 */
private fun ComposeTestRule.shoot(world: World, vel: Offset, release: Boolean = true) {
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
        if (release) up()
    }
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

            rule.waitForText("Intentos: 2")
        } finally {
            composeNotificationSent.set(false)
        }
    }

    /** Abre la app y espera a que el nivel esté calculado y en pantalla. */
    private fun launch(startStage: Int = 1, devMode: Boolean = false) {
        rule.setContent { MyApplicationTheme { EncholocarApp(startStage, devMode) } }
        rule.waitForText("Stage: $startStage")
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

        rule.onNodeWithText("Stage: 1").assertIsDisplayed()
        rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
        rule.onNodeWithText("Checkpoint: Stage 1").assertIsDisplayed()
        rule.onNodeWithText("¡ENCHOLOCADO!").assertDoesNotExist()
        rule.onNodeWithText("FIN DEL JUEGO").assertDoesNotExist()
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
        rule.waitForText("Intentos: 2")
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

        rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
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
        rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
        // Y se puede volver a tirar con normalidad
        rule.weakShot(world)
        rule.waitForText("Intentos: 2")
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
        rule.waitForText("Intentos: 2")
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
    fun `el marcador muestra el mundo, las estrellas y el reto del nivel`() {
        launch()

        rule.onNodeWithText("Mundo 1 · 1/10").assertIsDisplayed()
        rule.onNodeWithText("⭐ 0").assertIsDisplayed()
        rule.onNodeWithText(Stars.challengeLabel(LevelManager.levelFor(1).challenge)).assertIsDisplayed()
        rule.onNodeWithText("Racha", substring = true).assertDoesNotExist()
    }

    @Test
    fun `el ultimo stage de un mundo se anuncia como jefe`() {
        launch(startStage = 10)

        rule.onNodeWithText("Mundo 1 · 10/10 · 👑 Jefe").assertIsDisplayed()
        rule.onNodeWithText(Stars.challengeLabel(LevelManager.levelFor(10).challenge)).assertIsDisplayed()
    }

    /** Estrellas que hay en pantalla, según el texto de la celebración. */
    private fun shownStars(): Int = (1..Stars.MAX).single {
        rule.onAllNodesWithText(Stars.text(it)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `encholocar a la primera da al menos dos estrellas y se suman al marcador`() {
        launch()
        val world = rule.worldFor(1)

        rule.shoot(world, robustWinningShot(world))
        rule.waitForText("¡ENCHOLOCADO!")

        rule.onNodeWithText("¡A la primera!").assertIsDisplayed()
        val stars = shownStars()
        assertTrue("estrellas: $stars", stars >= 2)
        // La tercera solo si se celebra el reto, y al revés
        val challengeMet = rule.onAllNodesWithText("¡Reto conseguido", substring = true).fetchSemanticsNodes().isNotEmpty()
        assertEquals(challengeMet, stars == 3)
        rule.onNodeWithText("⭐ $stars").assertIsDisplayed()

        rule.onNodeWithText("Siguiente Nivel").performClick()
        rule.waitForText("Stage: 2")
        rule.onNodeWithText("⭐ $stars").assertIsDisplayed()
        rule.onNodeWithText(Stars.challengeLabel(LevelManager.levelFor(2).challenge)).assertIsDisplayed()
    }

    @Test
    fun `encholocar despues de fallar no da la estrella de a la primera`() {
        launch()
        val world = rule.worldFor(1)

        rule.weakShot(world)
        rule.waitForText("Intentos: 2")
        rule.onNodeWithText("⭐ 0").assertIsDisplayed()
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText("¡ENCHOLOCADO!")

        rule.onNodeWithText("¡A la primera!").assertDoesNotExist()
        val stars = shownStars()
        assertTrue("estrellas: $stars", stars in 1..2)
        rule.onNodeWithText("⭐ $stars").assertIsDisplayed()
        rule.onNodeWithText("seguidos a la primera", substring = true).assertDoesNotExist()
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

        rule.onNodeWithText("Stage: 1").assertIsDisplayed()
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
        rule.waitForText("Intentos: 2")
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText("¡ENCHOLOCADO!")
    }

    @Test
    fun `fuera del modo dev no hay botones para saltar de stage ni datos de dificultad`() {
        launch()

        rule.waitForText("⚠️ Error al generar fondo", substring = true)
        rule.onNodeWithText("Stage ▶").assertDoesNotExist()
        rule.onNodeWithText("◀ Stage").assertDoesNotExist()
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
        rule.onNodeWithText("⚠️", substring = true).assertDoesNotExist()
        assertFalse(ShadowToast.showedToast("🌟 ¡Nivel 1 VIRGEN! Generando fondo con IA..."))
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
        rule.onNodeWithText("◀ Stage").assertIsNotEnabled() // no hay stage 0

        rule.onNodeWithText("Stage ▶").performClick()
        rule.waitForText("Stage: 2")
        rule.onNodeWithText("Stage ▶").performClick()
        rule.waitForText("Stage: 3")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(3)))
        rule.onNodeWithText("Intentos: ∞").assertIsDisplayed()

        rule.onNodeWithText("◀ Stage").assertIsEnabled().performClick()
        rule.waitForText("Stage: 2")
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
        rule.waitForText("¡ENCHOLOCADO!")
        rule.onNodeWithText("Siguiente Nivel").performClick()

        rule.waitForText("Stage: 2")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(2)))
        rule.onNodeWithText("Fallos: 0").assertIsDisplayed()
    }

    @Test
    fun `en modo dev los intentos son infinitos`() {
        launch(devMode = true)
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithText("Intentos: ∞").assertIsDisplayed()
        val world = rule.worldFor(1)

        // Más fallos de los que caben en una partida normal
        repeat(ATTEMPTS + 2) {
            rule.weakShot(world)
            rule.waitForText("Fallos: ${it + 1}")
            rule.onNodeWithText("FIN DEL JUEGO").assertDoesNotExist()
            rule.onNodeWithText("Intentos: ∞").assertIsDisplayed()
        }

        // Y se sigue pudiendo tirar: la bola volvió a la salida cada vez
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText("¡ENCHOLOCADO!")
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
        rule.onNodeWithText("Stage: $stage").assertDoesNotExist()
        assertNull("componer la pantalla no debe calcular el nivel", LevelManager.cached(stage))

        release(stage)

        rule.waitForText("Stage: $stage")
        rule.onNodeWithText(preparingLabel(stage)).assertDoesNotExist()
        rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
    }

    @Test
    fun `al saltar a un stage sin calcular se sigue viendo el actual hasta que llega`() {
        val stage = 7101
        release(stage)
        rule.setContent { MyApplicationTheme { EncholocarApp(stage, devMode = true, loadLevel = gatedLoader) } }
        rule.waitForText("Stage: $stage")
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithText("Preparando", substring = true).assertDoesNotExist()

        rule.onNodeWithText("Stage ▶").performClick()
        rule.waitForIdle()

        // Antes esto calculaba el nivel en el hilo de la interfaz y Android daba la app por colgada
        rule.onNodeWithText(preparingLabel(stage + 1)).assertIsDisplayed()
        rule.onNodeWithText("Stage: $stage").assertIsDisplayed()
        assertNull(LevelManager.cached(stage + 1))

        // Otro toque sin esperar: se pide el siguiente y el de en medio ya no hace falta
        rule.onNodeWithText("Stage ▶").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(preparingLabel(stage + 2)).assertIsDisplayed()
        rule.onNodeWithText("Stage: $stage").assertIsDisplayed()

        release(stage + 2)

        rule.waitForText("Stage: ${stage + 2}")
        rule.onNodeWithText("Preparando", substring = true).assertDoesNotExist()
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(stage + 2)))
        assertNull("el stage que se saltó no se llega a calcular", LevelManager.cached(stage + 1))
    }

    @Test
    fun `volver atras mientras se calcula un stage cancela el salto`() {
        val stage = 7201
        release(stage)
        rule.setContent { MyApplicationTheme { EncholocarApp(stage, devMode = true, loadLevel = gatedLoader) } }
        rule.waitForText("Stage: $stage")

        rule.onNodeWithText("Stage ▶").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(preparingLabel(stage + 1)).assertIsDisplayed()
        rule.onNodeWithText("◀ Stage").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("Preparando", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Stage: $stage").assertIsDisplayed()
        release(stage + 1)
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Stage: $stage").assertIsDisplayed()
    }

    @Test
    fun `saltar de stage en modo dev deja el nivel nuevo listo para jugar`() {
        launch(devMode = true)
        rule.waitForText(DEV_MODE_STATUS)
        // Se salta con la bola en el aire
        rule.weakShot(rule.worldFor(1))

        rule.onNodeWithText("Stage ▶").performClick()

        rule.waitForText("Stage: 2")
        val world = rule.worldFor(2)
        rule.shoot(world, robustWinningShot(world))
        rule.waitForText("¡ENCHOLOCADO!")
    }
}

/** La pantalla del juego cuando el fondo se genera bien (con un Gemini falso). */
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
    private val server = MockWebServer()
    // Peticiones a los modelos: fondos de stage y texturas de materiales, por separado
    private val scenes = AtomicInteger()
    private val textures = AtomicInteger()

    private fun anyImage(): String {
        val bmp = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return Base64.getEncoder().encodeToString(png)
    }

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if ("Seamless tileable texture" in request.body.readUtf8()) textures.incrementAndGet() else scenes.incrementAndGet()
                return MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """{"candidates": [{"content": {"parts": [{"inlineData": {"mimeType": "image/png", """ +
                        """"data": "${anyImage()}"}}]}}]}"""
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

    /** Espera a que el fondo y las texturas que se adelantan de [stage] estén guardados. */
    private fun waitForPrepared(stage: Int) = waitWhilePlaying {
        "stage_$stage.img" in cachedFiles() && runBlocking { AiBackground.loadCachedTextures(context, stage) }.complete
    }

    @Test
    fun `mientras genera lo indica y al terminar confirma el fondo`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }

        rule.waitForText("🌟 Fondo IA generado")

        rule.onNodeWithText("⚠️", substring = true).assertDoesNotExist()
        assertTrue("el fondo del stage 1, antes que el del siguiente", scenes.get() >= 1)
    }

    @Test
    fun `al terminar el stage adelanta el fondo y las texturas del siguiente`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        rule.waitForText("🌟 Fondo IA generado")

        waitForPrepared(2)

        rule.onNodeWithText("Stage: 1").assertIsDisplayed()
        assertEquals("el del stage 1 y el del 2", 2, scenes.get())
        // El stage 2 es otro tipo de puesto: estrena madera, pero la goma y el metal ya estaban
        assertEquals(Material.entries.size + 1, textures.get())
        assertEquals(setOf("stage_1.img", "stage_2.img", "wood_0.img", "wood_1.img", "rubber_0.img", "metal_0.img"), cachedFiles())
    }

    @Test
    fun `reiniciar el mismo stage no vuelve a generar el fondo`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        rule.waitForText("🌟 Fondo IA generado")
        waitForPrepared(2)
        val world = rule.worldFor(1)

        repeat(3) { rule.weakShot(world); rule.waitForText(if (it < 2) "Intentos: ${2 - it}" else "FIN DEL JUEGO") }
        rule.onNodeWithText("Reiniciar desde Stage 1").performClick()
        rule.waitForText("Intentos: 3")

        assertEquals(2, scenes.get())
        assertEquals(Material.entries.size + 1, textures.get())
    }

    @Test
    fun `el stage siguiente sale con el fondo ya hecho y adelanta el suyo`() {
        rule.setContent { MyApplicationTheme { EncholocarApp() } }
        rule.waitForText("🌟 Fondo IA generado")
        waitForPrepared(2)
        val world = rule.worldFor(1)

        rule.shoot(world, robustWinningShot(world))
        rule.waitForText("¡ENCHOLOCADO!")
        rule.onNodeWithText("Siguiente Nivel").performClick()
        rule.waitForText("Stage: 2")
        waitWhilePlaying { ShadowToast.showedToast("Nivel 2 (ya descubierto)") }
        waitForPrepared(3)

        assertFalse("no se espera a los modelos", ShadowToast.showedToast("🌟 ¡Nivel 2 VIRGEN! Generando fondo con IA..."))
        assertEquals("cada stage, una sola vez", 3, scenes.get())
        assertEquals("solo la madera del stage 3 es nueva", Material.entries.size + 2, textures.get())
    }

    @Test
    fun `en modo dev no se llama a ningun modelo ni se guarda ningun fondo, aunque haya claves`() {
        rule.setContent { MyApplicationTheme { EncholocarApp(devMode = true) } }
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithText("Stage ▶").performClick()
        rule.waitForText("Stage: 2")
        rule.waitForText(Difficulty.summary(LevelManager.levelFor(2)))
        rule.mainClock.advanceTimeBy(2_000)

        assertEquals("ninguna petición a los modelos", 0, scenes.get() + textures.get())
        val context: Context = ApplicationProvider.getApplicationContext()
        assertTrue("nada en caché", context.filesDir.walkTopDown().none { it.name.endsWith(".img") })
        rule.onNodeWithText("🌟", substring = true).assertDoesNotExist()
    }

    @Test
    fun `el modo dev no usa un fondo que ya estuviera en cache`() {
        // Primero se genera el fondo del stage 1 de forma normal...
        val context: Context = ApplicationProvider.getApplicationContext()
        kotlinx.coroutines.runBlocking { AiBackground.generate(context, LevelManager.levelFor(1)) }
        assertEquals(1, scenes.get())

        // ...y en modo dev se sigue viendo el boceto, no ese fondo
        rule.setContent { MyApplicationTheme { EncholocarApp(devMode = true) } }
        rule.waitForText(DEV_MODE_STATUS)
        rule.onNodeWithText("Nivel 1 (ya descubierto)").assertDoesNotExist()
        assertFalse(ShadowToast.showedToast("Nivel 1 (ya descubierto)"))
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

    @Before fun setUp() = disableAi()

    @Test
    fun `la actividad arranca en el stage 1`() {
        // Con el extra, para no depender de lo que diga DEV_MODE en el .env de cada uno
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Stage: 1")
            rule.onNodeWithText("Intentos: 3").assertIsDisplayed()
            assertEquals(0, AiBackground.debugSkipProviders)
        }
    }

    @Test
    fun `en debug el extra stage abre ese stage y skipModels salta modelos`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("stage", 4).putExtra("skipModels", 1)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Stage: 4")
            rule.onNodeWithText("Checkpoint: Stage 1").assertIsDisplayed()
            assertEquals(1, AiBackground.debugSkipProviders)
        }
    }

    @Test
    fun `el extra dev activa el modo dev`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", true)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText(DEV_MODE_STATUS)
            rule.onNodeWithText("Stage ▶").assertIsDisplayed()
            rule.onNodeWithText("Intentos: ∞").assertIsDisplayed()
        }
    }

    @Test
    fun `el extra dev a false genera los fondos aunque DEV_MODE este activo`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("dev", false)
        ActivityScenario.launch<MainActivity>(intent).use {
            // Sin claves la generación falla, pero eso prueba que se intentó
            rule.waitForText("⚠️ Error al generar fondo", substring = true)
            rule.onNodeWithText(DEV_MODE_STATUS).assertDoesNotExist()
            rule.onNodeWithText("Stage ▶").assertDoesNotExist()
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
    fun `un extra stage invalido no rompe la app`() {
        val intent = Intent(context, MainActivity::class.java).putExtra("stage", -3)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitForText("Stage: 1")
        }
    }
}

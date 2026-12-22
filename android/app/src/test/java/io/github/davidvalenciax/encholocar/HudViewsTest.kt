package io.github.davidvalenciax.encholocar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.davidvalenciax.encholocar.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Piezas del marcador ([HudViews]): barra de arriba, chips, aviso pasajero y tarjetas de victoria y
 * game over. Las capturas (`build/outputs/roborazzi/`) son para revisar a ojo cómo se ven: la
 * calidad visual no se comprueba sola.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
@OptIn(ExperimentalLayoutApi::class)
class HudViewsTest {
    @get:Rule(order = 0) val snapshots = SnapshotNotificationsRule()
    @get:Rule(order = 1) val rule = createComposeRule()

    /** Como en el juego: tema oscuro fijo sobre una pared cualquiera. */
    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) = rule.setContent {
        MyApplicationTheme(darkTheme = true, dynamicColor = false) {
            Box(Modifier.fillMaxSize().background(Color(0xFF6B4F3A))) { content() }
        }
    }

    private fun capture(name: String) = rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    @Test
    fun `las entradas del menu de la esquina se ven iguales y solo se lee su nombre`() {
        val opened = mutableListOf<String>()
        show {
            Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = androidx.compose.ui.Alignment.BottomEnd) {
                CornerMenu(
                    listOf(
                        CornerAction(ADMIN_ICON, ADMIN_BUTTON) { opened += "admin" },
                        CornerAction(PrivacyPolicy.ICON, PrivacyPolicy.OPEN) { opened += "privacidad" },
                    ),
                )
            }
        }

        val admin = rule.onNodeWithText(ADMIN_BUTTON).assertIsDisplayed().getBoundsInRoot()
        val privacy = rule.onNodeWithText(PrivacyPolicy.OPEN).assertIsDisplayed().getBoundsInRoot()
        // El mismo ancho, alineadas a la izquierda: no una más estrecha y desplazada
        assertEquals(admin.left, privacy.left)
        assertEquals(admin.right, privacy.right)
        // Los iconos son decorativos
        rule.onNodeWithText(ADMIN_ICON).assertDoesNotExist()
        rule.onNodeWithText(PrivacyPolicy.ICON).assertDoesNotExist()
        capture("menu_esquina")

        rule.onNodeWithText(PrivacyPolicy.OPEN).performClick()
        rule.onNodeWithText(ADMIN_BUTTON).performClick()
        assertEquals(listOf("privacidad", "admin"), opened)
    }

    @Test
    fun `la barra dice el nivel, el mundo, las estrellas y los intentos`() {
        show {
            Column(Modifier.padding(12.dp)) {
                TopBar(stage = 7, starsTotal = 12, streak = 0, attemptsLeft = 2, devMode = false)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChallengeChip(Challenge(atMost = false, bounces = 3), bounces = null)
                }
            }
        }

        rule.onNodeWithText("Nivel 7").assertIsDisplayed()
        rule.onNodeWithText("★ 12").assertIsDisplayed()
        rule.onNodeWithContentDescription("Intentos: 2").assertIsDisplayed()
        rule.onNodeWithContentDescription(Hud.worldDescription(7)).assertIsDisplayed()
        rule.onNodeWithContentDescription("Racha", substring = true).assertDoesNotExist()
        rule.onNodeWithText("con 3 rebotes o más").assertIsDisplayed()
        // Con la bola parada no hay contador de rebotes
        (0..3).forEach { rule.onNodeWithText(Hud.bounceCount(Challenge.NONE, it).text).assertDoesNotExist() }
        capture("hud_barra")
    }

    @Test
    fun `en un jefe con viento, racha y la bola en vuelo se ve todo`() {
        show {
            Column(Modifier.padding(12.dp)) {
                TopBar(stage = 10, starsTotal = 25, streak = 3, attemptsLeft = 3, devMode = false)
                // Como en el juego: si no caben en una fila, bajan a la siguiente
                FlowRow(
                    Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ChallengeChip(Challenge(atMost = true, bounces = 1), bounces = 1)
                    WindChip(-0.12f)
                    StatusChip(Hud.PAINTING, busy = true)
                }
            }
        }

        rule.onNodeWithContentDescription("Racha: 3").assertIsDisplayed()
        rule.onNodeWithContentDescription("👑 Jefe", substring = true).assertIsDisplayed()
        rule.onNodeWithText("1 rebote").assertIsDisplayed()
        rule.onNodeWithText(windLabel(-0.12f)!!).assertIsDisplayed()
        rule.onNodeWithContentDescription(Effects.windDescription(-0.12f)!!).assertIsDisplayed()
        rule.onNodeWithText(Hud.PAINTING).assertIsDisplayed()
        capture("hud_jefe_viento")
    }

    @Test
    fun `en modo dev los intentos son infinitos`() {
        show { TopBar(stage = 1, starsTotal = 0, streak = 0, attemptsLeft = 3, devMode = true) }

        rule.onNodeWithContentDescription("Intentos: ∞").assertIsDisplayed()
    }

    @Test
    fun `sin viento no hay chip de viento`() {
        show { WindChip(0f) }

        rule.onNodeWithText("Viento", substring = true).assertDoesNotExist()
    }

    @Test
    fun `el aviso pasajero aparece y se va cuando se quita`() {
        var text by mutableStateOf<String?>(null)
        show { GameBanner(text) }
        rule.onNodeWithText(Hud.checkpointBanner(6)).assertDoesNotExist()

        text = Hud.checkpointBanner(6)
        rule.onNodeWithText(Hud.checkpointBanner(6)).assertIsDisplayed()

        text = null
        rule.waitForIdle()
        rule.onNodeWithText(Hud.checkpointBanner(6)).assertDoesNotExist()
    }

    @Test
    fun `la tarjeta de victoria marca que estrella falto y lleva al siguiente nivel`() {
        var next = 0
        val lines = Hud.starChecklist(misses = 1, bounces = 4, challenge = Challenge(atMost = false, bounces = 3))
        show { WinCard(stars = 2, checklist = lines, streak = 0) { next++ } }

        rule.onNodeWithText(Hud.WIN_TITLE).assertIsDisplayed()
        rule.onNodeWithContentDescription(Stars.text(2)).assertIsDisplayed()
        rule.onNodeWithContentDescription("Encholocado: conseguida").assertIsDisplayed()
        rule.onNodeWithContentDescription("A la primera: sin conseguir").assertIsDisplayed()
        rule.onNodeWithContentDescription("Reto: entra con 3 rebotes o más: conseguida").assertIsDisplayed()
        rule.onNodeWithText("seguidos a la primera", substring = true).assertDoesNotExist()
        rule.mainClock.advanceTimeBy(2_000) // que las estrellas terminen de aparecer
        capture("tarjeta_victoria")

        rule.onNodeWithText(Hud.NEXT_LEVEL).performClick()
        assertEquals(1, next)
    }

    @Test
    fun `la tarjeta de victoria celebra la racha`() {
        show { WinCard(stars = 3, checklist = Hud.starChecklist(0, 0, Challenge.NONE), streak = 4) {} }

        rule.onNodeWithText(Hud.streakLabel(4)!!).assertIsDisplayed()
    }

    @Test
    fun `la tarjeta de game over dice a donde se vuelve y que las estrellas se conservan`() {
        var retries = 0
        show { GameOverCard(checkpoint = 6, starsTotal = 12) { retries++ } }

        rule.onNodeWithText(Hud.GAME_OVER_TITLE).assertIsDisplayed()
        rule.onNodeWithText(Hud.backToCheckpoint(6)).assertIsDisplayed()
        rule.onNodeWithText(Hud.starsKept(12)).assertIsDisplayed()
        capture("tarjeta_game_over")

        rule.onNodeWithText(Hud.retry(6)).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `la tarjeta de game over solo ofrece el anuncio recompensado si se le pasa`() {
        var continues = 0
        var retries = 0
        show { GameOverCard(checkpoint = 1, starsTotal = 3, onContinue = { continues++ }) { retries++ } }

        rule.onNodeWithText(Hud.CONTINUE_WITH_AD).assertIsDisplayed()
        capture("tarjeta_game_over_anuncio")
        rule.onNodeWithText(Hud.CONTINUE_WITH_AD).performClick()
        assertEquals(1, continues)
        assertEquals("reintentar sigue siendo otro botón", 0, retries)
        rule.onNodeWithText(Hud.retry(1)).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `sin recompensado la tarjeta de game over no habla de anuncios`() {
        show { GameOverCard(checkpoint = 6, starsTotal = 12) {} }

        rule.onNodeWithText(Hud.retry(6)).assertIsDisplayed()
        rule.onNodeWithText(Hud.CONTINUE_WITH_AD).assertDoesNotExist()
    }

    @Test
    fun `la pantalla de carga dice que nivel se prepara`() {
        show { LoadingScreen(preparingLabel(3)) }

        rule.onNodeWithText("Preparando nivel 3…").assertIsDisplayed()
    }
}

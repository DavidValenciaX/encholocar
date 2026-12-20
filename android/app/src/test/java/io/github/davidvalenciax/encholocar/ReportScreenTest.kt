package io.github.davidvalenciax.encholocar

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.davidvalenciax.encholocar.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class ReportScreenTest {
    @get:Rule(order = 0) val snapshots = SnapshotNotificationsRule()
    @get:Rule(order = 1) val rule = createComposeRule()

    private val chosen = mutableListOf<ImageReport.Choice>()
    private var closed = 0

    private fun show(fontScale: Float = 1f, insets: WindowInsets? = null) {
        RuntimeEnvironment.setFontScale(fontScale)
        rule.setContent {
            MyApplicationTheme(darkTheme = true, dynamicColor = false) {
                if (insets == null) ReportScreen(onChoose = { chosen += it }, onClose = { closed++ })
                else ReportScreen(insets = insets, onChoose = { chosen += it }, onClose = { closed++ })
            }
        }
    }

    @Test
    fun `explica que se oculta y se revisa, y ofrece el fondo o los materiales`() {
        show()
        rule.onNodeWithText(ImageReport.TITLE).assertIsDisplayed()
        rule.onNodeWithText(ImageReport.INTRO).assertIsDisplayed()
        ImageReport.Choice.entries.forEach {
            rule.onNodeWithText(it.label).assertIsDisplayed()
            rule.onNodeWithText(it.detail).assertIsDisplayed()
        }
        rule.onNodeWithText(ImageReport.PRIVACY_NOTE).assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/reportar.png")
    }

    @Test
    fun `elegir una opcion la devuelve, una vez y sin cerrar por su cuenta`() {
        show()
        rule.onNodeWithText(ImageReport.Choice.BACKGROUND.label).performClick()
        assertEquals(listOf(ImageReport.Choice.BACKGROUND), chosen)
        rule.onNodeWithText(ImageReport.Choice.TEXTURES.detail).performClick()
        assertEquals(listOf(ImageReport.Choice.BACKGROUND, ImageReport.Choice.TEXTURES), chosen)
        assertEquals(0, closed)
    }

    @Test
    fun `se vuelve al juego con su boton o con Atras, sin reportar nada`() {
        show()
        rule.onNodeWithText(ImageReport.CANCEL).performClick()
        Espresso.pressBack()
        rule.waitForIdle()
        assertEquals(2, closed)
        assertTrue(chosen.isEmpty())
    }

    @Test
    fun `con letra grande todo se puede leer y elegir, y volver sigue a la vista`() {
        show(fontScale = 2f)
        ImageReport.Choice.entries.forEach { rule.onNodeWithText(it.label).performScrollTo().assertIsDisplayed() }
        rule.onNodeWithText(ImageReport.PRIVACY_NOTE).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(ImageReport.CANCEL).assertIsDisplayed()
        rule.onNodeWithText(ImageReport.Choice.TEXTURES.label).performClick()
        assertEquals(listOf(ImageReport.Choice.TEXTURES), chosen)
    }

    @Test
    fun `el boton de volver queda por encima de la barra de navegacion y el titulo bajo la de estado`() {
        show(insets = WindowInsets(top = 24.dp, bottom = 48.dp))
        val screen = rule.onRoot().getBoundsInRoot()
        val close = rule.onNodeWithText(ImageReport.CANCEL).getBoundsInRoot()
        val title = rule.onNodeWithText(ImageReport.TITLE).getBoundsInRoot()
        assertTrue("botón ${close.bottom} con pantalla ${screen.bottom}", close.bottom <= screen.bottom - 48.dp)
        assertTrue("título en ${title.top}", title.top >= 24.dp)
    }
}

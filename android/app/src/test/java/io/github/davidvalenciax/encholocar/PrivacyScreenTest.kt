package io.github.davidvalenciax.encholocar

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import io.github.davidvalenciax.encholocar.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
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
class PrivacyScreenTest {
    @get:Rule(order = 0) val snapshots = SnapshotNotificationsRule()
    @get:Rule(order = 1) val rule = createComposeRule()

    private var closed = 0

    private fun show(fontScale: Float = 1f, insets: WindowInsets? = null) {
        RuntimeEnvironment.setFontScale(fontScale)
        rule.setContent {
            MyApplicationTheme(darkTheme = true, dynamicColor = false) {
                if (insets == null) PrivacyScreen(onClose = { closed++ })
                else PrivacyScreen(insets = insets, onClose = { closed++ })
            }
        }
    }

    @Test
    fun `muestra la politica local con su fecha responsable y contacto`() {
        show()

        rule.onNodeWithText(PrivacyPolicy.TITLE).assertIsDisplayed()
        rule.onNodeWithText(PrivacyPolicy.UPDATED).assertIsDisplayed()
        rule.onNodeWithText(PrivacyPolicy.RESPONSIBLE, substring = true).assertIsDisplayed()
        rule.onNodeWithText(PrivacyPolicy.sections.first().body).assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/privacidad.png")
    }

    @Test
    fun `todas las secciones se pueden leer desplazando el texto y siempre se puede volver`() {
        show()

        PrivacyPolicy.sections.forEach { section ->
            rule.onNodeWithText(section.title).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(section.body).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(PrivacyPolicy.CLOSE).assertIsDisplayed()
        }
        rule.onNodeWithText(PrivacyPolicy.CLOSE).performClick()
        assertEquals(1, closed)
    }

    @Test
    fun `el boton de volver queda por encima de la barra de navegacion y el titulo bajo la de estado`() {
        show(insets = WindowInsets(top = 24.dp, bottom = 48.dp))

        val screen = rule.onRoot().getBoundsInRoot()
        val close = rule.onNodeWithText(PrivacyPolicy.CLOSE).getBoundsInRoot()
        val title = rule.onNodeWithText(PrivacyPolicy.TITLE).getBoundsInRoot()
        assertTrue("botón ${close.bottom} con pantalla ${screen.bottom}", close.bottom <= screen.bottom - 48.dp)
        assertTrue("título en ${title.top}", title.top >= 24.dp)
        rule.onNodeWithText(PrivacyPolicy.CLOSE).performClick()
        assertEquals(1, closed)
    }

    @Test
    fun `atras cierra la politica`() {
        show()

        Espresso.pressBack()

        assertEquals(1, closed)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun `en una pantalla estrecha con letra grande se puede llegar al final y cerrar`() {
        show(fontScale = 2f)

        rule.onNodeWithText(PrivacyPolicy.TITLE).assertIsDisplayed()
        rule.onNodeWithText(PrivacyPolicy.sections.last().title).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(PrivacyPolicy.sections.last().body).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(PrivacyPolicy.CLOSE).assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/privacidad_letra_grande.png")
        rule.onNodeWithText(PrivacyPolicy.CLOSE).performClick()
        assertEquals(1, closed)
    }
}

package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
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

    private fun show(fontScale: Float = 1f) {
        // El diálogo toma la densidad de su propia ventana, por eso se cambia la del sistema.
        RuntimeEnvironment.setFontScale(fontScale)
        rule.setContent {
            MyApplicationTheme(darkTheme = true, dynamicColor = false) {
                PrivacyScreen(onClose = { closed++ })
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
        rule.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/privacidad.png")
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
        rule.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/privacidad_letra_grande.png")
        rule.onNodeWithText(PrivacyPolicy.CLOSE).performClick()
        assertEquals(1, closed)
    }
}

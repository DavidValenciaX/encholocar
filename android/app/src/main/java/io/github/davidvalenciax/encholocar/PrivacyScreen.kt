package io.github.davidvalenciax.encholocar

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.davidvalenciax.encholocar.ui.theme.GameColors

/**
 * Se superpone a la partida sin desmontarla; el botón de volver permanece fuera del texto
 * desplazable. Es una capa de la propia actividad, no un `Dialog`: la ventana de un diálogo no
 * recibe el hueco de la barra de navegación y el botón quedaba tapado por ella. [insets] son las
 * barras del sistema que hay que dejar libres; solo se cambian en los tests.
 */
@Composable
fun PrivacyScreen(insets: WindowInsets = WindowInsets.systemBars, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    // Un Surface sin onClick se queda con los toques: no llegan al juego de debajo
    Surface(Modifier.fillMaxSize(), color = GameColors.Card) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(insets).padding(20.dp)) {
            Text(
                PrivacyPolicy.TITLE, color = GameColors.Text, fontSize = 24.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(8.dp))
            Text(PrivacyPolicy.UPDATED, color = GameColors.TextMuted, fontSize = 13.sp)
            Spacer(Modifier.height(20.dp))
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                PrivacyPolicy.sections.forEach { section ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            section.title, color = GameColors.Gold, fontSize = 18.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() },
                        )
                        SelectionContainer {
                            Text(section.body, color = GameColors.Text, fontSize = 16.sp, lineHeight = 24.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onClose,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GameColors.Gold, contentColor = GameColors.OnGold),
            ) { Text(PrivacyPolicy.CLOSE, fontWeight = FontWeight.Bold) }
        }
    }
}

package io.github.davidvalenciax.encholocar

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.davidvalenciax.encholocar.ui.theme.GameColors

/**
 * Pantalla para reportar una imagen del nivel ([ImageReport]): el jugador elige el fondo o los
 * materiales ([onChoose]) o vuelve al juego ([onClose], también con Atrás). Como [PrivacyScreen],
 * es una capa de la propia actividad que tapa la partida sin desmontarla; [insets] solo se cambian
 * en los tests.
 */
@Composable
fun ReportScreen(
    insets: WindowInsets = WindowInsets.systemBars,
    onChoose: (ImageReport.Choice) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    // Un Surface sin onClick se queda con los toques: no llegan al juego de debajo
    Surface(Modifier.fillMaxSize(), color = GameColors.Card) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(insets).padding(20.dp)) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    ImageReport.TITLE, color = GameColors.Text, fontSize = 24.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() },
                )
                Text(ImageReport.INTRO, color = GameColors.Text, fontSize = 16.sp, lineHeight = 24.sp)
                ImageReport.Choice.entries.forEach { choice ->
                    OutlinedButton(
                        onClick = { onChoose(choice) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.Start) {
                            Text(choice.label, color = GameColors.Gold, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text(choice.detail, color = GameColors.TextMuted, fontSize = 14.sp)
                        }
                    }
                }
                Text(ImageReport.PRIVACY_NOTE, color = GameColors.TextMuted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onClose,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GameColors.Gold, contentColor = GameColors.OnGold),
            ) { Text(ImageReport.CANCEL, fontWeight = FontWeight.Bold) }
        }
    }
}

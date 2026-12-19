package com.example

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.GameColors

/** Se superpone a la partida sin desmontarla; el botón de volver permanece fuera del texto desplazable. */
@Composable
fun PrivacyScreen(onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = GameColors.Card) {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp)) {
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
}

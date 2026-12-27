package io.github.davidvalenciax.encholocar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.davidvalenciax.encholocar.ui.theme.GameColors
import kotlinx.coroutines.delay

/** Etiquetas de la barra de arriba y de los chips del tiro, para medirlos en los tests. */
const val TOP_BAR_TAG = "barra"
const val SHOT_INFO_TAG = "tiro"

private val PanelShape = RoundedCornerShape(16.dp)
private val ChipShape = RoundedCornerShape(50)
private val CardShape = RoundedCornerShape(24.dp)

/** Fondo común del marcador: translúcido, redondeado y con un borde fino. */
private fun Modifier.panel(shape: androidx.compose.ui.graphics.Shape = PanelShape) =
    clip(shape).background(GameColors.Panel).border(1.dp, GameColors.Outline, shape)

/**
 * Barra de arriba: el nivel, cómo va el mundo, las estrellas de la partida, la racha y los
 * intentos que quedan.
 */
@Composable
fun TopBar(stage: Int, starsTotal: Int, streak: Int, attemptsLeft: Int, devMode: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().panel().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(Hud.title(stage), color = GameColors.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            WorldProgress(stage)
        }
        Column(horizontalAlignment = Alignment.End) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (streak >= 2) {
                    Text("🔥 $streak", color = GameColors.Streak, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { contentDescription = "Racha: $streak" })
                }
                Text("★ $starsTotal", color = GameColors.Gold, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            AttemptDots(attemptsLeft, devMode)
        }
    }
}

/**
 * Los stages del mundo como segmentos: hechos, el actual y los que faltan. Los checkpoints
 * llevan una bandera encima y el jefe una corona.
 */
@Composable
fun WorldProgress(stage: Int, modifier: Modifier = Modifier) {
    val world = Difficulty.worldOf(stage)
    Row(
        modifier.clearAndSetSemantics { contentDescription = Hud.worldDescription(stage) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Mundo $world", color = GameColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Hud.worldSlots(stage).forEach { slot ->
                // El checkpoint de mitad de mundo, con una bandera delante (el del principio no hace falta)
                if (slot.checkpoint && (slot.stage - 1) % Difficulty.WORLD_SIZE != 0) {
                    Text("⚑", color = GameColors.TextMuted, fontSize = 10.sp)
                }
                val color = when (slot.progress) {
                    Hud.Progress.DONE -> GameColors.Gold.copy(alpha = 0.75f)
                    Hud.Progress.CURRENT -> GameColors.Gold
                    Hud.Progress.PENDING -> GameColors.TextFaint
                }
                Box(contentAlignment = Alignment.Center) {
                    when {
                        slot.boss -> Text("👑", fontSize = 11.sp,
                            color = if (slot.progress == Hud.Progress.PENDING) Color.White.copy(alpha = 0.6f) else Color.White)
                        else -> Box(
                            Modifier
                                .size(width = if (slot.progress == Hud.Progress.CURRENT) 16.dp else 10.dp, height = 5.dp)
                                .clip(ChipShape)
                                .background(color)
                        )
                    }
                }
            }
        }
    }
}

/** Una bolita por intento, encendida si aún queda; en modo dev, infinitos. */
@Composable
fun AttemptDots(attemptsLeft: Int, devMode: Boolean, modifier: Modifier = Modifier) {
    val dots = Hud.attemptDots(attemptsLeft, devMode)
    val description = attemptsLabel(attemptsLeft, devMode)
    Row(
        modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dots == null) {
            Text("∞", color = GameColors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        } else dots.forEach { left ->
            Box(
                Modifier.size(11.dp).clip(CircleShape)
                    .background(if (left) GameColors.Gold else Color.Transparent)
                    .border(1.5.dp, if (left) GameColors.Gold else GameColors.TextFaint, CircleShape)
            )
        }
    }
}

/** Píldora de información del tiro: viento, estado del fondo... */
@Composable
fun InfoChip(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.panel().padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun ChipText(text: String, color: Color = GameColors.Text, bold: Boolean = false, maxLines: Int = Int.MAX_VALUE) =
    Text(text, color = color, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** Una entrada del [CornerMenu]: [icon] es decorativo, el lector de pantalla solo lee [label]. */
data class CornerAction(val icon: String, val label: String, val onClick: () -> Unit)

/**
 * Menú de la esquina (privacidad y, en debug, administración). Todas las entradas salen de aquí,
 * con el mismo icono a la izquierda, la misma letra y el mismo ancho, para que se vean iguales.
 */
@Composable
fun CornerMenu(actions: List<CornerAction>, modifier: Modifier = Modifier) {
    Column(modifier.width(IntrinsicSize.Max).panel()) {
        actions.forEach { action ->
            TextButton(onClick = action.onClick, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(action.icon, fontSize = 13.sp, modifier = Modifier.clearAndSetSemantics {})
                    ChipText(action.label)
                }
            }
        }
    }
}

/**
 * El reto del nivel, en dos líneas para que quepa entre el borde y la bola. Mientras la bola vuela
 * ([bounces] no nulo) lleva arriba los rebotes del tiro, en verde si con ellos ya se cumple.
 */
@Composable
fun ChallengeChip(challenge: Challenge, bounces: Int?, modifier: Modifier = Modifier) {
    Column(modifier.panel().padding(horizontal = 10.dp, vertical = 5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ChipText("🎯 Reto", color = GameColors.Gold, bold = true)
            if (bounces != null) {
                val count = Hud.bounceCount(challenge, bounces)
                Box(Modifier.width(1.dp).height(14.dp).background(GameColors.Outline))
                ChipText(count.text, color = if (count.meetsChallenge) GameColors.Success else GameColors.TextMuted, bold = true)
            }
        }
        ChipText(challenge.label)
    }
}

/** El viento del nivel: su fuerza y las flechas de [WindIndicator]. Sin viento no se pinta. */
@Composable
fun WindChip(wind: Float, modifier: Modifier = Modifier) {
    val label = windLabel(wind) ?: return
    InfoChip(modifier) {
        ChipText(label, color = GameColors.Wind, bold = true)
        WindIndicator(wind)
    }
}

/** Aviso de estado (preparando el nivel, pintando el fondo, error...), con ruedita si espera. */
@Composable
fun StatusChip(text: String, busy: Boolean = false, error: Boolean = false, modifier: Modifier = Modifier) {
    InfoChip(modifier) {
        if (busy) CircularProgressIndicator(Modifier.size(12.dp), color = GameColors.TextMuted, strokeWidth = 1.5.dp)
        // En debug el error trae el detalle técnico, que puede ser larguísimo (entero, en el registro)
        ChipText(text, color = if (error) GameColors.Danger else GameColors.TextMuted, maxLines = 3)
    }
}

/** Aviso pasajero que baja desde arriba, como el del checkpoint. Con [text] nulo se va. */
@Composable
fun GameBanner(text: String?, modifier: Modifier = Modifier) {
    // Se recuerda el último texto para que se vea mientras se va
    val shown = remember { mutableListOf("") }
    if (text != null) shown[0] = text
    AnimatedVisibility(
        visible = text != null,
        modifier = modifier,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
    ) {
        Text(
            shown[0],
            color = GameColors.OnGold,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.shadow(8.dp, ChipShape).clip(ChipShape).background(GameColors.Gold)
                .padding(horizontal = 18.dp, vertical = 9.dp),
        )
    }
}

/** Tarjeta centrada sobre el juego oscurecido, para la victoria y el game over. */
@Composable
private fun ResultCard(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(GameColors.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(24.dp).widthIn(max = 360.dp).fillMaxWidth()
                .shadow(16.dp, CardShape).clip(CardShape).background(GameColors.Card)
                .border(1.dp, GameColors.Outline, CardShape)
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = GameColors.Gold, contentColor = GameColors.OnGold),
    ) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
}

/**
 * Tarjeta de nivel superado: las estrellas ganadas, que aparecen una tras otra, la lista de qué
 * da cada estrella (así se ve cuál faltó) y la racha.
 */
@Composable
fun WinCard(stars: Int, checklist: List<Hud.StarLine>, streak: Int, onNext: () -> Unit) = ResultCard {
    Text(Hud.WIN_TITLE, color = GameColors.Text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(12.dp))
    Row(
        Modifier.clearAndSetSemantics { contentDescription = Stars.text(stars) },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(Stars.MAX) { i ->
            val scale = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                delay(150L + 220L * i)
                scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow))
            }
            Text(
                "★",
                color = if (i < stars) GameColors.Gold else GameColors.TextFaint,
                fontSize = if (i == 1) 54.sp else 44.sp,
                modifier = Modifier.scale(scale.value),
            )
        }
    }
    Spacer(Modifier.height(16.dp))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        checklist.forEach { line ->
            Row(
                Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = line.description },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(20.dp).clip(CircleShape)
                        .background(if (line.earned) GameColors.Gold else Color.Transparent)
                        .border(1.5.dp, if (line.earned) GameColors.Gold else GameColors.TextFaint, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (line.earned) Text("✓", color = GameColors.OnGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Text(line.text, color = if (line.earned) GameColors.Text else GameColors.TextMuted, fontSize = 15.sp)
            }
        }
    }
    Hud.streakLabel(streak)?.let {
        Spacer(Modifier.height(14.dp))
        Text(it, color = GameColors.Streak, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(22.dp))
    PrimaryButton(Hud.NEXT_LEVEL, onNext)
}

/**
 * Tarjeta de game over: a qué checkpoint se vuelve y que las estrellas no se pierden. Con
 * [onContinue], ofrece además ver un anuncio para seguir en este nivel ([Hud.CONTINUE_WITH_AD]):
 * un botón secundario, debajo, que dice claramente que es un anuncio.
 */
@Composable
fun GameOverCard(checkpoint: Int, starsTotal: Int, onContinue: (() -> Unit)? = null, onRetry: () -> Unit) = ResultCard {
    Text(Hud.GAME_OVER_TITLE, color = GameColors.Danger, fontSize = 30.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(12.dp))
    Text(Hud.backToCheckpoint(checkpoint), color = GameColors.Text, fontSize = 16.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(4.dp))
    Text(Hud.starsKept(starsTotal), color = GameColors.TextMuted, fontSize = 14.sp, textAlign = TextAlign.Center)
    Spacer(Modifier.height(22.dp))
    PrimaryButton(Hud.retry(checkpoint), onRetry)
    if (onContinue != null) {
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onContinue,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, GameColors.Outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = GameColors.Text),
        ) { Text(Hud.CONTINUE_WITH_AD, fontSize = 15.sp, textAlign = TextAlign.Center) }
    }
}

/** Pantalla mientras llega el primer nivel. */
@Composable
fun LoadingScreen(text: String) {
    Box(Modifier.fillMaxSize().background(Color(0xFF1B2631)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.size(36.dp), color = GameColors.Gold, strokeWidth = 3.dp)
            Spacer(Modifier.height(16.dp))
            Text(text, color = GameColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        }
    }
}

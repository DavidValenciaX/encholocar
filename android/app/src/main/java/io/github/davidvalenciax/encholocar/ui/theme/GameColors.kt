package io.github.davidvalenciax.encholocar.ui.theme

import androidx.compose.ui.graphics.Color

/** Colores de la interfaz del juego: marcador, avisos y tarjetas de victoria y game over. */
object GameColors {
    /** Fondo de las tarjetas y chips, translúcido para que se adivine la pared detrás. */
    val Panel = Color(0xFF101820).copy(alpha = 0.78f)
    /** Fondo de las tarjetas que tapan el juego (victoria, game over). */
    val Card = Color(0xFF17212B)
    /** Lo que oscurece el juego detrás de una tarjeta. */
    val Scrim = Color.Black.copy(alpha = 0.55f)
    val Outline = Color.White.copy(alpha = 0.12f)

    val Text = Color(0xFFF4F6F8)
    val TextMuted = Color(0xFFA9B4C0)
    val TextFaint = Color.White.copy(alpha = 0.28f)

    val Gold = Color(0xFFF5C542)
    val OnGold = Color(0xFF241B00)
    val Streak = Color(0xFFFFA24C)
    val Wind = Color(0xFF7FDBFF)
    val Success = Color(0xFF4CD787)
    val Danger = Color(0xFFFF7A6B)
}

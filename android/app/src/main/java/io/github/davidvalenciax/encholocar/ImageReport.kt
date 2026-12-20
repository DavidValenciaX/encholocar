package io.github.davidvalenciax.encholocar

/**
 * Reportar una imagen inapropiada desde el juego, como pide la política de contenido generado por
 * IA de Google Play. El jugador elige qué le parece mal ([Choice]); la app la oculta en su
 * dispositivo al momento y avisa al backend, que guarda el reporte para que lo revise el
 * administrador (ver `backend/src/reports.ts`). Reportar no regenera nada por sí solo.
 *
 * Solo lógica y textos, sin Android: la pantalla es [ReportScreen] y el envío, [AiBackground.report].
 */
object ImageReport {
    const val ICON = "🚩"
    const val OPEN = "Reportar imagen"
    const val TITLE = "Reportar una imagen"
    const val INTRO =
        "Las imágenes de los puestos se crean con inteligencia artificial y se revisan antes de " +
            "mostrarlas, pero alguna podría colarse. Si ves algo ofensivo o inapropiado en este nivel, " +
            "dinos qué es: lo ocultaremos en tu dispositivo y lo revisaremos."
    const val PRIVACY_NOTE = "Solo se envía qué imagen es. Ningún dato tuyo."
    const val CANCEL = "Volver al juego"
    const val SENT = "Gracias. La hemos ocultado y la revisaremos."
    const val NOT_SENT = "La hemos ocultado, pero no se pudo enviar el aviso. Revisa tu conexión."

    /** Qué imagen se reporta. Los materiales van juntos: en el juego no se distinguen bien. */
    enum class Choice(val label: String, val detail: String) {
        BACKGROUND("El fondo", "El puesto y el mural de la pared."),
        TEXTURES("Los materiales", "La madera, la goma y el metal de los obstáculos."),
    }

    /** Materiales a los que se refiere [choice]: ninguno si es el fondo. */
    fun materials(choice: Choice): List<Material> =
        if (choice == Choice.BACKGROUND) emptyList() else Material.entries

    /** Rutas del backend (tras `/v1/`) que reciben el reporte de [choice] en [stage]. */
    fun paths(stage: Int, choice: Choice): List<String> = when (choice) {
        Choice.BACKGROUND -> listOf("stages/$stage/background/report")
        Choice.TEXTURES -> materials(choice).map { "stages/$stage/textures/${it.name.lowercase()}/report" }
    }

    /** Aviso para el jugador cuando termina el envío. */
    fun result(sent: Boolean) = if (sent) SENT else NOT_SENT
}

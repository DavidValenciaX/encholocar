package com.example

import kotlin.math.roundToInt

/**
 * Prompts para generar el fondo de un nivel. Sin dependencias de Android, para poder probarlos.
 *
 * Punto de partida: "Crea una imagen 'Ball toss game' desde una perspectiva POV". Solo con texto
 * los modelos ponen el objetivo donde quieren, así que siempre se acompaña de un boceto del nivel
 * (ver AiBackground.sketchFor) y, en FLUX, de cajas con la posición de cada elemento.
 */
object BackgroundPrompts {
    /** Ambientaciones del puesto de feria; cada stage usa una (se repiten de forma cíclica). */
    private val THEMES = listOf(
        "a classic red-and-white striped booth at dusk, warm bulb lights, plush prizes hanging",
        "a rustic weathered wooden booth with hand-painted cartoon faces, golden hour sunlight",
        "a neon-lit night arcade booth with glowing tubes in pink and cyan, rainy reflections",
        "a seaside boardwalk booth, pastel colors, ocean and pier lights in the background",
        "a spooky Halloween fair booth with carved pumpkins, purple lights and fog",
        "a snowy winter-market booth with garlands, fairy lights and falling snow",
        "a pirate-themed booth made of ship planks, ropes, barrels and treasure prizes",
        "a retro space-age booth with chrome, rockets and starry night sky",
        "a tropical tiki booth with bamboo, palm leaves and torches at sunset",
        "a Wild West fair booth with wanted-poster style decorations and dusty light",
    )

    fun themeFor(stage: Int) = THEMES[(stage - 1).mod(THEMES.size)]

    /** Elemento de la escena con su caja [arriba, izquierda, abajo, derecha] en una rejilla 0..1000. */
    data class Element(val id: String, val box: List<Int>, val desc: String)

    private fun box(u0: Float, v0: Float, u1: Float, v1: Float) = listOf(
        (v0 * 1000).roundToInt(), (u0 * 1000).roundToInt(),
        (v1 * 1000).roundToInt(), (u1 * 1000).roundToInt(),
    ).map { it.coerceIn(0, 1000) }

    /** Elementos del nivel con sus cajas, en el formato de FLUX 3. */
    fun elementsFor(level: LevelSpec): List<Element> {
        // holeR es fracción del ancho; en un marco 9:16 ocupa menos fracción del alto
        val rv = level.holeR * World.FRAME_ASPECT
        val elements = mutableListOf(
            Element("wall_1", box(0.06f, 0.12f, 0.94f, LevelManager.COUNTER_V),
                "back wall of the booth, covered edge to edge with vivid, detailed hand-painted " +
                    "artwork in the style of the theme (figures, animals, scenery and ornamental " +
                    "patterns in several bright colors); never bare or plain boards; no lettering; " +
                    "no holes in it other than hole_1"),
            Element("hole_1",
                box(level.holeU - level.holeR, level.holeV - rv, level.holeU + level.holeR, level.holeV + rv),
                "the single target: a perfectly round, pitch-black hole cut through the wall, " +
                    "filling this box exactly, with a painted red ring around it"),
        )
        level.obstacles.forEachIndexed { i, o ->
            elements += Element("plank_${i + 1}", box(o.u, o.v, o.u + o.w, o.v + o.h),
                "a short, separate horizontal wooden plank floating in front of the wall, both ends " +
                    "visible, exactly this length and thickness, nothing resting on it")
        }
        elements += Element("counter_1", box(0f, LevelManager.COUNTER_V, 1f, 1f),
            "plain wooden counter seen from the player's side, empty")
        return elements
    }

    /**
     * Prompt para FLUX 3 Image en modo edición: el boceto va como imagen de referencia
     * y cada elemento lleva su caja ("src_bbox" = "tgt_bbox": se queda donde está).
     * En pruebas, boceto + cajas dio el agujero exacto y ningún hueco o tablón de más.
     */
    fun flux(level: LevelSpec): String {
        val n = level.obstacles.size
        val planks = if (n == 0) "No planks or shelves cross the wall. " else
            "In front of the wall float exactly $n short wooden plank(s)" +
                (1..n).joinToString("") { " <plank_$it>" } +
                " and no other planks or shelves crossing the wall. "
        val caption = "In <ref_image_0>, turn this rough color sketch into a finished image keeping " +
            "every element exactly where it is: photorealistic, highly detailed first-person POV " +
            "of a carnival \"ball toss\" game, ${themeFor(level.stage)}. " +
            "The player stands at the counter <counter_1> looking at the back wall <wall_1>. " +
            "The wall has exactly one target, the round black hole <hole_1>; there are no other " +
            "holes, openings or targets anywhere. " + planks +
            "The whole wall is a colorful painted mural that matches the theme. Prizes and lights " +
            "only at the sides. No people in front of the booth, no balls anywhere, no hands. " +
            "Absolutely no text, letters, words, signs or numbers anywhere in the image."
        // JSON a mano (sin org.json) para que funcione en tests JVM; las descripciones no llevan comillas
        val rows = elementsFor(level).joinToString(", ") {
            """{"id": "${it.id}", "from": "ref_image_0", "src_bbox": ${it.box}, """ +
                """"tgt_bbox": ${it.box}, "desc": "${it.desc}"}"""
        }
        return "$caption [$rows]"
    }

    /**
     * Prompt para Gemini: boceto + texto. No tiene un parámetro de cajas como FLUX, pero entiende
     * coordenadas [ymin, xmin, ymax, xmax] en 0..1000 (el mismo orden que usa FLUX), así que se
     * añaden al texto: en pruebas redujo los huecos y repisas de más.
     */
    fun gemini(level: LevelSpec): String {
        val obstacles = if (level.obstacles.isEmpty()) "" else
            "Each light-tan horizontal bar is a short, separate wooden plank floating in front of " +
                "the wall: keep every one at exactly its position, length and thickness, with both " +
                "ends visible; it must not extend into a full-width shelf, and nothing rests on it. "
        return "Turn this rough color sketch into a finished, photorealistic, highly detailed " +
            "image while keeping its composition EXACTLY: every element must stay in the same " +
            "place and size as in the sketch. " +
            "Scene: first-person POV of a carnival \"ball toss\" game, ${themeFor(level.stage)}. " +
            "The player stands at the counter (the bottom band of the sketch) looking at the back wall. " +
            "The back wall must be richly decorated: painted artwork and patterns, colorful trim, " +
            "prizes on the side shelves; never a plain empty wall. " +
            "The black disk with the red ring is the one and only target: render it as a dark round " +
            "hole or opening (for example a hole cut through the painted board, the open mouth of a " +
            "bucket or of a funny painted face) at EXACTLY that position and size. Do not move it, " +
            "do not add other holes or targets. " +
            obstacles +
            "Add booth details around it (prizes, lights, decorations, a crowd far behind) without " +
            "covering the target. No balls anywhere, no hands, no readable text or numbers. " +
            "Exact layout, as boxes [ymin, xmin, ymax, xmax] on a 0-1000 grid of the image: " +
            elementsFor(level).joinToString("; ") { "${it.id} ${it.box}: ${it.desc}" } + ". " +
            "These boxes are only instructions: never draw boxes, outlines, labels or coordinates. " +
            "Besides hole_1 there must be no other hole or opening, and besides the listed planks " +
            "no other plank or shelf may cross the wall."
    }
}

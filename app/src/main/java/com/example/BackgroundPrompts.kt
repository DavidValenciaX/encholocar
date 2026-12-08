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
    /**
     * Ambientación de un stage: cómo es el puesto ([booth], con su iluminación) y qué hay pintado
     * en la pared ([mural]).
     */
    data class Theme(val booth: String, val mural: String)

    /*
     * La ambientación se compone de tres piezas independientes que se recorren en ciclo. Los
     * tamaños de las listas (10, 31 y 7) no comparten divisores, así que la combinación completa
     * no se repite hasta el stage 10 * 31 * 7 + 1 = 2171, y un mismo mural tarda 31 stages en volver.
     * AL AÑADIR PIEZAS hay que mantener tamaños sin divisores comunes (lo comprueba un test).
     */

    /** Tipos de puesto, sin hora del día (la pone [LIGHTS]). */
    private val BOOTHS = listOf(
        "a classic red-and-white striped booth",
        "a rustic weathered wooden booth",
        "an arcade booth trimmed with glowing neon tubes in pink and cyan",
        "a pastel-colored seaside boardwalk booth, with the ocean and a pier in the background",
        "a spooky Halloween fair booth with carved pumpkins and purple lanterns",
        "a winter-market booth with garlands, fairy lights and snow on its roof",
        "a booth built like an old sailing ship, with ship planks, ropes, barrels and treasure chests",
        "a retro space-age booth with chrome trim and rocket-shaped ornaments",
        "a tropical tiki booth with bamboo, palm leaves and torches",
        "a Wild West fair booth of sun-bleached wood",
    )

    /**
     * Motivos del mural. Cada uno es UN motivo concreto y sin personas ni animales. Pedir "figuras
     * y animales" para llenar toda la pared hacía que el modelo rellenara con copias (dos vaqueros
     * iguales, tres gitanas iguales...). Un sujeto en singular no deja hueco que rellenar, y
     * funciona mejor decir qué pintar que prohibir lo que no se quiere.
     */
    private val MURALS = listOf(
        "one vintage circus big-top tent under a starry dusk sky with a crescent moon",
        "a sunny countryside of rolling hills with one red barn and one big sunflower",
        "a retro-futuristic city skyline at night with one glowing comet crossing the sky",
        "a calm sea with one lighthouse on a cliff and one sailboat",
        "a moonlit forest of twisted bare trees with one haunted house on a hill under a full moon",
        "a snowy mountain valley with one wooden cabin under green northern lights",
        "one galleon sailing a stormy sea toward a small treasure island",
        "one ringed planet and one rocket among stars and a colorful nebula",
        "a tropical beach at sunset with palm trees and one volcano on the horizon",
        "a desert canyon at sunset with tall cacti and one steam train on a trestle bridge",
        "a green jungle gorge with one waterfall and one rope bridge",
        "one hot-air balloon floating over patchwork fields",
        "one medieval castle on a hill above a winding river",
        "one windmill among tulip fields under a blue sky",
        "an autumn forest with one old stone bridge over a mountain stream",
        "a field of lavender with one lone tree at sunset",
        "one Ferris wheel lit up against a deep blue night sky",
        "an arctic sea with one iceberg under a pale sun",
        "a garden with one red arched bridge over a pond and one cherry tree in bloom",
        "a mountain lake reflecting one snowy peak",
        "a harbor town of colorful houses with one fishing boat at the dock",
        "a vineyard on a hillside with one stone farmhouse",
        "an enchanted forest at night with one giant glowing mushroom",
        "a desert oasis with one pool and palm trees under a starry sky",
        "one pagoda on a misty mountain at dawn",
        "a savanna at sunset with one acacia tree",
        "one observatory dome on a hilltop under the Milky Way",
        "a valley of rice terraces with one small hut",
        "one paddle steamer on a wide river at sunset",
        "a pumpkin field at harvest time with one old wooden cart",
        "one airship floating above a city of domes and towers",
    )

    /** Hora del día y luz del puesto. */
    private val LIGHTS = listOf(
        "at dusk, with warm bulb lights",
        "in golden hour sunlight",
        "at night, with colorful string lights",
        "on a bright, clear afternoon",
        "on a foggy evening, with softly glowing lights",
        "at sunrise, in soft pink light",
        "under an overcast sky after rain, with wet reflections",
    )

    /** Tamaños de las listas, para que un test vigile que siguen sin divisores comunes. */
    val pieceCounts get() = listOf(BOOTHS.size, MURALS.size, LIGHTS.size)

    /** Siempre devuelve la misma ambientación para el mismo stage. */
    fun themeFor(stage: Int): Theme {
        val i = stage - 1
        return Theme(
            booth = BOOTHS[i.mod(BOOTHS.size)] + " " + LIGHTS[i.mod(LIGHTS.size)],
            mural = MURALS[i.mod(MURALS.size)],
        )
    }

    /** Elemento de la escena con su caja [arriba, izquierda, abajo, derecha] en una rejilla 0..1000. */
    data class Element(val id: String, val box: List<Int>, val desc: String)

    private fun box(u0: Float, v0: Float, u1: Float, v1: Float) = listOf(
        (v0 * 1000).roundToInt(), (u0 * 1000).roundToInt(),
        (v1 * 1000).roundToInt(), (u1 * 1000).roundToInt(),
    ).map { it.coerceIn(0, 1000) }

    /**
     * Elementos del nivel con sus cajas, en el formato de FLUX 3: pared, agujero, tablones
     * horizontales (plank), tablones inclinados (ramp), clavijas (peg), rebotadores (bumper),
     * los dos aros del portal (hoop), figuras geométricas (shape) y mostrador.
     */
    /** Nombre en inglés de cada figura, para los prompts. */
    fun shapeName(kind: ShapeKind) = when (kind) {
        ShapeKind.TRIANGLE -> "triangle"
        ShapeKind.RHOMBUS -> "diamond (rhombus)"
        ShapeKind.TRAPEZOID -> "trapezoid"
        ShapeKind.RHOMBOID -> "slanted parallelogram"
        ShapeKind.PENTAGON -> "regular pentagon"
    }

    fun elementsFor(level: LevelSpec): List<Element> {
        // holeR es fracción del ancho; en un marco 9:16 ocupa menos fracción del alto
        val rv = level.holeR * World.FRAME_ASPECT
        val elements = mutableListOf(
            Element("wall_1", box(0.06f, 0.12f, 0.94f, LevelManager.COUNTER_V),
                "back wall of the booth, entirely covered by one continuous hand-painted mural in " +
                    "vivid colors: ${themeFor(level.stage).mural}, inside an ornamental painted " +
                    "border; a single scene in which each object appears only once; no people, " +
                    "faces, characters or animals; no lettering; never bare boards; no holes in it " +
                    "other than hole_1"),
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
        level.slopes.forEachIndexed { i, s ->
            val hv = s.h / 2                         // medio grosor, en alto y en ancho del marco
            val hu = hv / World.FRAME_ASPECT
            // v crece hacia abajo: si v2 > v1 el tablón baja de izquierda a derecha
            val (from, to) = if ((s.v2 > s.v1) == (s.u2 > s.u1)) "top-left" to "bottom-right" else "bottom-left" to "top-right"
            elements += Element("ramp_${i + 1}",
                box(minOf(s.u1, s.u2) - hu, minOf(s.v1, s.v2) - hv, maxOf(s.u1, s.u2) + hu, maxOf(s.v1, s.v2) + hv),
                "a short, separate wooden plank with rounded ends floating in front of the wall, " +
                    "tilted: one straight board running from the $from corner of this box to its " +
                    "$to corner, exactly this length, angle and thickness, nothing resting on it")
        }
        level.pegs.forEachIndexed { i, p ->
            val rv = p.r * World.FRAME_ASPECT
            elements += Element("peg_${i + 1}", box(p.u - p.r, p.v - rv, p.u + p.r, p.v + rv),
                "a round wooden peg, a smooth knob sticking straight out of the wall, seen from " +
                    "the front as a disc filling this box exactly; it is solid wood, not a hole")
        }
        level.bumpers.forEachIndexed { i, b ->
            val rv = b.r * World.FRAME_ASPECT
            elements += Element("bumper_${i + 1}", box(b.u - b.r, b.v - rv, b.u + b.r, b.v + rv),
                "a round green rubber pinball bumper mounted on the wall, a solid domed disc seen " +
                    "from the front filling this box exactly; it is solid rubber, not a hole")
        }
        level.portal?.let { p ->
            val rv = p.r * World.FRAME_ASPECT
            elements += Element("hoop_1", box(p.u1 - p.r, p.v1 - rv, p.u1 + p.r, p.v1 + rv),
                "a thin blue metal hoop fixed flat against the wall, a ring filling this box " +
                    "exactly, with the painted wall visible through its middle; not a hole")
            elements += Element("hoop_2", box(p.u2 - p.r, p.v2 - rv, p.u2 + p.r, p.v2 + rv),
                "a thin orange metal hoop fixed flat against the wall, a ring filling this box " +
                    "exactly, with the painted wall visible through its middle; not a hole")
        }
        level.shapes.forEachIndexed { i, s ->
            val points = s.vertices()
            val corners = points.joinToString(", ") { (u, v) ->
                "(${(u * 1000).roundToInt()}, ${(v * 1000).roundToInt()})"
            }
            elements += Element("shape_${i + 1}",
                box(points.minOf { it.first }, points.minOf { it.second }, points.maxOf { it.first }, points.maxOf { it.second }),
                "a flat solid wooden block cut in the shape of a ${shapeName(s.kind)}, floating in " +
                    "front of the wall, with straight edges and its ${points.size} corners exactly at " +
                    "(x, y) = $corners on the 0-1000 grid; solid wood, not a hole, nothing resting on it")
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
        fun tags(prefix: String, count: Int) = (1..count).joinToString("") { " <${prefix}_$it>" }
        val ramps = if (level.slopes.isEmpty()) "" else
            "There are also exactly ${level.slopes.size} tilted wooden plank(s)" + tags("ramp", level.slopes.size) +
                ", each a straight board with rounded ends at exactly the angle shown, and no other tilted boards. "
        val pegs = if (level.pegs.isEmpty()) "" else
            "Exactly ${level.pegs.size} round wooden peg(s)" + tags("peg", level.pegs.size) +
                " stick out of the wall, and no other pegs or knobs. "
        val bumpers = if (level.bumpers.isEmpty()) "" else
            "Exactly ${level.bumpers.size} round green rubber bumper(s)" + tags("bumper", level.bumpers.size) +
                " are mounted on the wall, and no other bumpers. "
        val shapes = if (level.shapes.isEmpty()) "" else
            "Exactly ${level.shapes.size} flat wooden block(s) with straight edges float in front of the wall:" +
                level.shapes.mapIndexed { i, s -> " a ${shapeName(s.kind)} <shape_${i + 1}>" }.joinToString(",") +
                ", each with exactly the shape, size and rotation shown, and no other blocks. "
        val hoops = if (level.portal == null) "" else
            "Two thin metal hoops are fixed flat against the wall, a blue one <hoop_1> and an " +
                "orange one <hoop_2>; the wall shows through them and they are not holes. "
        val caption = "In <ref_image_0>, turn this rough color sketch into a finished image keeping " +
            "every element exactly where it is: photorealistic, highly detailed first-person POV " +
            "of a carnival \"ball toss\" game, ${themeFor(level.stage).booth}. " +
            "The player stands at the counter <counter_1> looking at the back wall <wall_1>. " +
            "The wall has exactly one target, the round black hole <hole_1>; there are no other " +
            "holes, openings or targets anywhere. " + planks + ramps + pegs + bumpers + hoops + shapes +
            "The whole wall is one painted mural: ${themeFor(level.stage).mural}. It is a landscape " +
            "without any people, faces, characters or animals, and nothing in it is repeated. " +
            "Prizes and lights only at the sides. No people in front of the booth, no balls " +
            "anywhere, no hands. " +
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
    fun gemini(level: LevelSpec): String =
        sketchProse(level) +
            "Exact layout, as boxes [ymin, xmin, ymax, xmax] on a 0-1000 grid of the image: " +
            elementsFor(level).joinToString("; ") { "${it.id} ${it.box}: ${it.desc}" } + ". " +
            "These boxes are only instructions: never draw boxes, outlines, labels or coordinates. " +
            "Besides hole_1 there must be no other hole or opening, and besides the listed planks " +
            "no other plank or shelf may cross the wall." +
            (if (level.slopes.isEmpty() && level.pegs.isEmpty()) "" else
                " Besides the listed ramps and pegs there must be no other tilted board, peg or knob.") +
            (if (level.bumpers.isEmpty() && level.portal == null) "" else
                " Besides the listed bumpers and hoops there must be no other bumper, ring or hoop.") +
            if (level.shapes.isEmpty()) "" else
                " Besides the listed shapes there must be no other wooden block on the wall."

    /**
     * Prompt para FLUX.2 klein (Cloudflare Workers AI): solo el boceto y su descripción. Este
     * modelo no entiende cajas de coordenadas, así que no se le envían: el boceto manda.
     */
    fun klein(level: LevelSpec): String =
        sketchProse(level) +
            "There is exactly one hole in the whole image, and nothing crosses the wall except " +
            "what the sketch shows."

    /** Qué es cada cosa del boceto y cómo debe quedar; común a los modelos que lo "editan". */
    private fun sketchProse(level: LevelSpec): String {
        val obstacles = if (level.obstacles.isEmpty()) "" else
            "Each light-tan horizontal bar is a short, separate wooden plank floating in front of " +
                "the wall: keep every one at exactly its position, length and thickness, with both " +
                "ends visible; it must not extend into a full-width shelf, and nothing rests on it. "
        val slopes = if (level.slopes.isEmpty()) "" else
            "Each light-tan slanted bar with rounded ends is a separate wooden plank tilted at " +
                "exactly that angle: keep its position, angle, length and thickness, with nothing " +
                "resting on it. "
        val pegs = if (level.pegs.isEmpty()) "" else
            "Each small light-tan disc is a round wooden peg sticking out of the wall: keep " +
                "every one at exactly its position and size, as solid wood and never as a hole. "
        val bumpers = if (level.bumpers.isEmpty()) "" else
            "Each green disc is a round green rubber pinball bumper mounted on the wall: keep " +
                "every one at exactly its position and size, as solid rubber and never as a hole. "
        val shapes = if (level.shapes.isEmpty()) "" else
            "Each light-tan polygon with straight edges is a flat solid wooden block floating in " +
                "front of the wall (" + level.shapes.joinToString(", ") { "a ${shapeName(it.kind)}" } +
                "): keep every one with exactly its shape, corners, size and rotation, as solid " +
                "wood and never as a hole. "
        val hoops = if (level.portal == null) "" else
            "The blue ring and the orange ring are two thin metal hoops fixed flat against the " +
                "wall: keep each at exactly its position and size, with the painted wall visible " +
                "through its middle; they are never holes. "
        return "Turn this rough color sketch into a finished, photorealistic, highly detailed " +
            "image while keeping its composition EXACTLY: every element must stay in the same " +
            "place and size as in the sketch. " +
            "Scene: first-person POV of a carnival \"ball toss\" game, ${themeFor(level.stage).booth}. " +
            "The player stands at the counter (the bottom band of the sketch) looking at the back wall. " +
            "The back wall is entirely covered by one hand-painted mural: " +
            "${themeFor(level.stage).mural}; a landscape without people, faces, characters or " +
            "animals, with nothing repeated; never a plain empty wall. " +
            "The black disk with the red ring is the one and only target: render it as a dark round " +
            "hole cut through the painted board at EXACTLY that position and size. Do not move it, " +
            "do not add other holes or targets. " +
            obstacles + slopes + pegs + bumpers + hoops + shapes +
            "Add booth details at the sides (prizes, lights, decorations) without " +
            "covering the target. No balls anywhere, no hands, no readable text or numbers. "
    }
}

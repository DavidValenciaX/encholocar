package io.github.davidvalenciax.encholocar

/**
 * Prompts para generar con IA el fondo de un stage y las texturas de los materiales. Sin
 * dependencias de Android, para poder probarlos.
 *
 * El modelo NO pinta el agujero ni los obstáculos: los modelos baratos los movían de sitio o se
 * inventaban otros, y la bola los atravesaba. El modelo pinta el puesto vacío ([scene]) y una
 * textura por material ([texture]); el agujero y los obstáculos los dibuja el juego encima
 * (ver [Sprites]), exactamente donde choca la bola.
 */
object BackgroundPrompts {
    /**
     * Ambientación de un stage: cómo es el puesto ([booth], con su iluminación) y qué hay pintado
     * en la pared ([mural]).
     */
    data class Theme(val booth: String, val mural: String)

    /*
     * La ambientación se compone de tres piezas independientes que se recorren en ciclo. Los
     * tamaños de las listas (10, 61 y 7) no comparten divisores, así que la combinación completa
     * no se repite hasta el stage 10 * 61 * 7 + 1 = 4271, y un mismo mural tarda 61 stages en volver.
     * AL AÑADIR PIEZAS hay que mantener tamaños sin divisores comunes (lo comprueba un test).
     */

    /** Tipos de puesto, sin hora del día (la pone [LIGHTS]). */
    private val BOOTHS = listOf(
        "a classic red-and-white striped booth",
        "a rustic weathered wooden booth",
        "an arcade booth trimmed with glowing neon tubes in pink and cyan",
        "a pastel-colored seaside boardwalk booth, with the ocean and a pier in the background",
        "a cozy autumn harvest-festival booth with baskets of red apples, sunflowers, hay bales and warm paper lanterns",
        "a winter-market booth with garlands, fairy lights and snow on its roof",
        "a booth built like an old sailing ship, with ship timbers, ropes, barrels and treasure chests",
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
        "a quiet lake under a starry sky with one wooden dock and a full moon",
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
        "an apple orchard at harvest time with one old wooden cart",
        "one airship floating above a city of domes and towers",
        "a bamboo forest with one stone lantern beside a mossy path",
        "one ancient stone temple half hidden in a misty jungle",
        "one ice castle glittering on a frozen lake under a pale winter sky",
        "a meadow of red poppies with one old stone well",
        "a sea of sand dunes under a huge full moon with one lone palm tree",
        "one white chapel with a blue dome on a cliff above a turquoise sea",
        "a quiet canal between old houses with one empty gondola moored by a stone bridge",
        "one giant treehouse in the branches of an old oak tree",
        "salt flats mirroring the sunset sky with one distant mountain",
        "one roller coaster silhouetted against an orange sunset sky",
        "one alpine chalet with flower boxes in a green summer meadow",
        "one red torii gate standing in calm shallow sea water at sunrise",
        "one glowing cave full of giant purple crystals",
        "one floating island with a waterfall pouring down into the clouds",
        "one ancient stone circle on a windswept green moor",
        "a lily pond with one wooden rowboat tied to a small pier",
        "one gingerbread house in a forest of candy trees",
        "an orange grove with one whitewashed villa",
        "one ancient pyramid under a starry desert sky",
        "one palace with Moorish arches reflected in a long garden pool",
        "one old watermill with a wooden wheel beside a rushing stream",
        "one natural stone arch on a red desert plateau",
        "one Victorian glass greenhouse full of tropical plants",
        "one geyser erupting in a steaming volcanic valley",
        "one old bell tower above snowy rooftops at twilight",
        "one swirling galaxy above a quiet desert mesa",
        "one rainbow over a green valley after the rain",
        "one old shipwreck resting on a white sandy beach",
        "one big burst of fireworks over a calm bay at night",
        "one cable car gliding between two snowy peaks",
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

    /**
     * Madera de cada tipo de puesto, en el mismo orden que [BOOTHS]: con ella se pintan los
     * tablones, las clavijas y las figuras de los stages de ese puesto.
     */
    // Ninguna oscura: una madera casi negra hace que los elementos parezcan sin textura y no
    // se distingan de las sombras del fondo
    private val WOODS = listOf(
        "smooth varnished pine boards in a warm honey color",
        "rough weathered gray barn wood boards with knots and cracks",
        "glossy lacquered cherry-red wooden boards",
        "pastel turquoise painted boardwalk boards with sun-faded, peeling paint",
        "warm reddish-brown oak boards with a rustic grain",
        "pale frosted pine boards with a light dusting of snow",
        "old ship deck planks in warm mid-brown teak, salt-stained",
        "pale birch plywood with a clean satin finish",
        "golden yellow bamboo canes laid side by side",
        "sun-bleached, dry, cracked desert wood boards in pale tan",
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


    /** Tipo de puesto del stage (índice en [BOOTHS]): de él depende la madera de sus elementos. */
    fun boothIndex(stage: Int) = (stage - 1).mod(BOOTHS.size)

    /** Cuántos tipos de puesto hay, y por tanto cuántas maderas distintas. */
    val boothCount get() = BOOTHS.size

    internal val woodCount get() = WOODS.size

    /**
     * Fondo del stage: el puesto vacío, con el mural y sin nada delante de la pared. Se acompaña
     * de un boceto con el toldo, la pared y el mostrador (AiBackground.boothSketch) para que el
     * encuadre sea siempre el mismo. No se nombran agujeros ni tablones ni para prohibirlos:
     * nombrarlos hace que el modelo los pinte.
     */
    fun scene(stage: Int): String {
        val theme = themeFor(stage)
        return "Turn this rough color sketch into a finished, photorealistic, highly detailed " +
            "image, keeping its composition: the awning across the top, the big back wall in the " +
            "middle and the counter across the bottom stay exactly where they are. " +
            "Scene: first-person POV of a carnival game booth, ${theme.booth}. " +
            "The player stands at the counter looking straight at the back wall. " +
            "The back wall is one flat, smooth, unbroken board seen from the front, entirely " +
            "covered by one hand-painted mural: ${theme.mural}; a landscape without people, " +
            "faces, characters or animals, with nothing repeated. " +
            "The wall is completely clear, with nothing attached to it or standing in front of " +
            "it: only the painted mural. " +
            "The counter is a bare, flat wooden surface with nothing on it. " +
            "Booth decorations and lights only at the far left and right edges, outside the wall. " +
            "No people anywhere, no hands, no text, letters, signs, logos or numbers."
    }

    /**
     * Textura cuadrada de un material, para recortarla con la forma de cada elemento. La madera
     * es la del puesto del stage; la goma y el metal son claros y neutros porque el juego los
     * tiñe (rebotadores verdes, aros azul y naranja).
     */
    fun texture(material: Material, stage: Int): String {
        val surface = when (material) {
            Material.WOOD -> WOODS[boothIndex(stage)] + ", the boards running horizontally"
            Material.RUBBER -> "smooth glossy pale gray molded rubber with a subtle pattern of fine dimples"
            Material.METAL -> "brushed pale silver metal with fine horizontal scratches"
        }
        return "Seamless tileable texture: a flat, top-down close-up photo of $surface, filling " +
            "the entire frame from edge to edge. Even, soft lighting, no shadows, no perspective, " +
            "no vignette. Only the surface itself: no objects, no borders, no text."
    }
}

/**
 * Prompts de los fondos y las texturas: copia exacta de `BackgroundPrompts.kt` de la app.
 *
 * Los dos lados deben decir lo mismo, letra por letra: `test/parity.test.ts` lo comprueba con las
 * huellas que guarda la app en `android/app/src/test/resources/golden/prompts.txt`. Si cambias un
 * prompt en Kotlin y vuelves a grabar las fotos fijas, ese test falla hasta que lo cambies aquí.
 *
 * El modelo NO pinta el agujero ni los obstáculos: solo el puesto vacío ([scene]) y una textura
 * por material ([texture]). Lo demás lo dibuja el juego encima.
 */

export type Material = "wood" | "rubber" | "metal";
export const MATERIALS: readonly Material[] = ["wood", "rubber", "metal"];

export interface Theme {
  booth: string;
  mural: string;
}

/** Tipos de puesto, sin hora del día (la pone LIGHTS). */
const BOOTHS = [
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
] as const;

/** Motivos del mural: uno solo cada uno, sin personas ni animales. */
const MURALS = [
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
] as const;

/** Hora del día y luz del puesto. */
const LIGHTS = [
  "at dusk, with warm bulb lights",
  "in golden hour sunlight",
  "at night, with colorful string lights",
  "on a bright, clear afternoon",
  "on a foggy evening, with softly glowing lights",
  "at sunrise, in soft pink light",
  "under an overcast sky after rain, with wet reflections",
] as const;

/** Madera de cada tipo de puesto, en el mismo orden que BOOTHS. */
const WOODS = [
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
] as const;

/** Módulo positivo, como `Int.mod` de Kotlin. */
const mod = (a: number, n: number) => ((a % n) + n) % n;

/** Tamaños de las listas: deben seguir sin divisores comunes. */
export const pieceCounts = [BOOTHS.length, MURALS.length, LIGHTS.length] as const;
export const boothCount = BOOTHS.length;
export const woodCount = WOODS.length;

/**
 * Cada cuántos stages se repite la ambientación entera (10 · 61 · 7 = 4270). Dos stages separados
 * por este número tienen exactamente el mismo fondo, así que comparten imagen: generar todos los
 * fondos posibles tiene un coste acotado, pida el cliente el stage que pida.
 */
export const THEME_CYCLE = BOOTHS.length * MURALS.length * LIGHTS.length;

/** Ambientación del stage: siempre la misma para el mismo stage. */
export function themeFor(stage: number): Theme {
  const i = stage - 1;
  return {
    booth: BOOTHS[mod(i, BOOTHS.length)] + " " + LIGHTS[mod(i, LIGHTS.length)],
    mural: MURALS[mod(i, MURALS.length)]!,
  };
}

/** Tipo de puesto del stage (índice en BOOTHS): de él depende la madera de sus elementos. */
export const boothIndex = (stage: number) => mod(stage - 1, BOOTHS.length);

/** Primer stage (1..THEME_CYCLE) con la misma ambientación que [stage]. */
export const themeStage = (stage: number) => mod(stage - 1, THEME_CYCLE) + 1;

/** Fondo del stage: el puesto vacío con el mural. Va con el boceto de `sketch.ts`. */
export function scene(stage: number): string {
  const theme = themeFor(stage);
  return (
    "Turn this rough color sketch into a finished, photorealistic, highly detailed " +
    "image, keeping its composition: the awning across the top, the big back wall in the " +
    "middle and the counter across the bottom stay exactly where they are. " +
    `Scene: first-person POV of a carnival game booth, ${theme.booth}. ` +
    "The player stands at the counter looking straight at the back wall. " +
    "The back wall is one flat, smooth, unbroken board seen from the front, entirely " +
    `covered by one hand-painted mural: ${theme.mural}; a landscape without people, ` +
    "faces, characters or animals, with nothing repeated. " +
    "The wall is completely clear, with nothing attached to it or standing in front of " +
    "it: only the painted mural. " +
    "The counter is a bare, flat wooden surface with nothing on it. " +
    "Booth decorations and lights only at the far left and right edges, outside the wall. " +
    "No people anywhere, no hands, no text, letters, signs, logos or numbers."
  );
}

/** Textura cuadrada de un material. La madera es la del puesto; goma y metal, neutros. */
export function texture(material: Material, stage: number): string {
  const surface =
    material === "wood"
      ? WOODS[boothIndex(stage)] + ", the boards running horizontally"
      : material === "rubber"
        ? "smooth glossy pale gray molded rubber with a subtle pattern of fine dimples"
        : "brushed pale silver metal with fine horizontal scratches";
  return (
    `Seamless tileable texture: a flat, top-down close-up photo of ${surface}, filling ` +
    "the entire frame from edge to edge. Even, soft lighting, no shadows, no perspective, " +
    "no vignette. Only the surface itself: no objects, no borders, no text."
  );
}

/** Variante de la textura: la madera cambia con el puesto; goma y metal son una sola. */
export const variant = (material: Material, stage: number) =>
  material === "wood" ? boothIndex(stage) : 0;

/** Nombre de la textura, el mismo que `Sprites.cacheName` en la app (p. ej. `wood_3.img`). */
export const textureName = (material: Material, stage: number) =>
  `${material}_${variant(material, stage)}.img`;

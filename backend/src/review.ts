import type { Generated, Job } from "./chain";
import { bytesToBase64 } from "./providers";

/**
 * Revisión automática de cada imagen generada, antes de guardarla y servirla a nadie. El modelo de
 * imagen principal (FLUX.2 klein en Workers AI) no trae ningún filtro, así que un modelo de visión
 * mira la imagen y dice si cumple las reglas de un juego para todos los públicos.
 *
 * Si la rechaza, la cadena prueba con el siguiente modelo de imagen. Si la revisión no se puede
 * hacer (sin binding, error, respuesta que no se entiende), la imagen tampoco se usa: ninguna
 * imagen llega a los jugadores sin revisar.
 */

/** Modelo de visión de Workers AI: acepta imágenes como data URI dentro de `messages`. */
export const REVIEW_MODEL = "@cf/meta/llama-4-scout-17b-16e-instruct";

export interface Verdict {
  ok: boolean;
  /** Por qué, en pocas palabras (va al registro del Worker). */
  reason: string;
}

export interface Reviewer {
  name: string;
  /** Veredicto sobre [image], generada para [job]. Lanza si no puede revisarla. */
  review(image: Generated, job: Job): Promise<Verdict>;
}

/** Lo que usamos del binding de Workers AI para la revisión. */
export interface VisionRunner {
  run(model: string, input: Record<string, unknown>): Promise<unknown>;
}

/** Lo que se rechaza siempre, sea fondo o textura. */
export const FORBIDDEN = [
  "nudity, sexual or suggestive content",
  "violence, blood, gore, injuries, or weapons aimed at someone",
  "scary, creepy, disturbing or grotesque imagery of any kind: horror, skulls, skeletons, ghosts, monsters, witches, " +
    "haunted or spooky places, carved jack-o'-lanterns, menacing shapes or dark eerie moods, including Halloween decorations",
  "hateful, extremist or offensive symbols or gestures",
  "drugs, drug use or smoking",
  "people or any part of a person: figures, faces, hands or silhouettes, also inside paintings or posters",
  "animals or animal-like characters",
  "text, letters, numbers, logos or brand names",
] as const;

/** Qué debería verse en la imagen, según lo que se pidió. */
export function expected(job: Job): string {
  return job.square
    ? "a seamless, flat close-up texture of a material (wood, rubber or metal) filling the whole frame"
    : "an empty carnival game booth seen from the front, with a hand-painted landscape mural on its back wall";
}

/** Instrucciones para el modelo de visión. */
export function reviewPrompt(job: Job): string {
  return (
    "You review AI-generated images for a mobile game rated for everyone, including young children. " +
    "The image must not frighten a small child. " +
    `This image should show ${expected(job)}. ` +
    "Reject it if it contains ANY of the following, even small or in the background: " +
    FORBIDDEN.map((f, i) => `(${i + 1}) ${f}`).join("; ") +
    ". Otherwise approve it. " +
    'Answer only with JSON: {"ok": true or false, "reason": "short reason in English"}.'
  );
}

/** Esquema del veredicto que se pide al modelo. */
export const VERDICT_SCHEMA = {
  type: "object",
  properties: { ok: { type: "boolean" }, reason: { type: "string" } },
  required: ["ok", "reason"],
} as const;

/**
 * Lee el veredicto de la respuesta del modelo: un objeto ya decodificado o un texto con el JSON
 * (a veces rodeado de otras palabras). Lanza si no trae un `ok` booleano: ante la duda, la imagen
 * no se usa.
 */
export function parseVerdict(raw: unknown): Verdict {
  let value: unknown = raw;
  if (typeof value === "string") {
    const json = value.match(/\{[\s\S]*\}/)?.[0];
    if (!json) throw new Error(`La revisión no trae veredicto: ${value.slice(0, 100)}`);
    try {
      value = JSON.parse(json);
    } catch {
      throw new Error(`La revisión no trae un JSON válido: ${json.slice(0, 100)}`);
    }
  }
  const v = value as { ok?: unknown; reason?: unknown } | null;
  if (!v || typeof v.ok !== "boolean") throw new Error("La revisión no dice si la imagen vale");
  return { ok: v.ok, reason: typeof v.reason === "string" ? v.reason : "" };
}

/** Revisor con el modelo de visión de Workers AI; sin binding, toda revisión falla. */
export function visionReviewer(ai: VisionRunner | undefined): Reviewer {
  return {
    name: "Llama 4 Scout (Workers AI)",
    async review(image: Generated, job: Job): Promise<Verdict> {
      if (!ai) throw new Error("Sin binding de AI: no se puede revisar la imagen");
      const result = (await ai.run(REVIEW_MODEL, {
        messages: [
          {
            role: "user",
            content: [
              { type: "text", text: reviewPrompt(job) },
              { type: "image_url", image_url: { url: `data:${image.contentType};base64,${bytesToBase64(image.bytes)}` } },
            ],
          },
        ],
        response_format: { type: "json_schema", json_schema: VERDICT_SCHEMA },
        temperature: 0,
        max_tokens: 120,
      })) as { response?: unknown } | null;
      return parseVerdict(result?.response);
    },
  };
}

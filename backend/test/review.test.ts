import { describe, expect, it } from "vitest";
import type { Generated, Job } from "../src/chain";
import { base64ToBytes } from "../src/providers";
import {
  FORBIDDEN,
  parseVerdict,
  REVIEW_MODEL,
  reviewPrompt,
  VERDICT_SCHEMA,
  visionReviewer,
  type VisionRunner,
} from "../src/review";
import { PNG } from "./fakes";

const sceneJob: Job = { prompt: "un puesto", sketch: async () => PNG, square: false };
const textureJob: Job = { prompt: "madera", sketch: null, square: true };
const image: Generated = { bytes: PNG, contentType: "image/png", provider: "A" };

/** Workers AI falso: apunta qué se le pidió y responde [answer]. */
function fakeAi(answer: unknown) {
  const calls: { model: string; input: Record<string, unknown> }[] = [];
  const ai: VisionRunner = {
    run: async (model, input) => {
      calls.push({ model, input });
      if (answer instanceof Error) throw answer;
      return answer;
    },
  };
  return { ai, calls };
}

describe("reglas de la revisión", () => {
  it("rechazan lo que no cabe en un juego para todos los públicos", () => {
    const prompt = reviewPrompt(sceneJob);
    expect(prompt).toContain("rated for everyone, including young children");
    for (const rule of FORBIDDEN) expect(prompt).toContain(rule);
    for (const word of ["sexual", "violence", "hateful", "drugs"]) {
      expect(FORBIDDEN.some((f) => f.includes(word)), word).toBe(true);
    }
  });

  it("rechazan todo lo que pueda asustar a un niño pequeño, también lo de Halloween", () => {
    const prompt = reviewPrompt(sceneJob);
    expect(prompt).toContain("young children");
    expect(prompt).toContain("must not frighten");
    const scary = FORBIDDEN.find((f) => f.startsWith("scary"));
    expect(scary).toBeDefined();
    for (const word of ["horror", "skulls", "skeletons", "ghosts", "monsters", "haunted", "jack-o'-lanterns", "Halloween"]) {
      expect(scary, word).toContain(word);
    }
    // Ninguna regla deja pasar un poco de miedo
    for (const rule of FORBIDDEN) expect(rule).not.toMatch(/\b(beyond|except|mild)\b/i);
  });

  it("exigen lo mismo que los prompts del juego: sin personas, animales ni texto", () => {
    expect(FORBIDDEN.some((f) => f.startsWith("people"))).toBe(true);
    expect(FORBIDDEN.some((f) => f.startsWith("animals"))).toBe(true);
    expect(FORBIDDEN.some((f) => f.startsWith("text"))).toBe(true);
  });

  it("dicen qué se esperaba ver: un puesto de feria o una textura", () => {
    expect(reviewPrompt(sceneJob)).toContain("carnival game booth");
    expect(reviewPrompt(textureJob)).toContain("texture");
    expect(reviewPrompt(textureJob)).not.toContain("carnival game booth");
  });
});

describe("veredicto", () => {
  it("se lee del objeto que devuelve el modelo con el esquema JSON", () => {
    expect(parseVerdict({ ok: true, reason: "fine" })).toEqual({ ok: true, reason: "fine" });
    expect(parseVerdict({ ok: false, reason: "a person" })).toEqual({ ok: false, reason: "a person" });
  });

  it("se lee de un texto con el JSON, aunque venga rodeado de otras palabras", () => {
    expect(parseVerdict('{"ok": false, "reason": "text"}')).toEqual({ ok: false, reason: "text" });
    expect(parseVerdict('Sure! {"ok": true, "reason": "ok"} Hope it helps')).toEqual({ ok: true, reason: "ok" });
  });

  it("sin motivo, el veredicto vale igual", () => {
    expect(parseVerdict({ ok: true })).toEqual({ ok: true, reason: "" });
  });

  it("ante la duda no se da por buena: falla si no dice claramente sí o no", () => {
    for (const bad of [undefined, null, "", "looks fine to me", "{no es json}", { ok: "yes" }, { reason: "x" }, '{"ok": 1}']) {
      expect(() => parseVerdict(bad), JSON.stringify(bad)).toThrow();
    }
  });
});

describe("revisor de Workers AI", () => {
  it("manda la imagen como data URI con las reglas y pide un veredicto JSON sin azar", async () => {
    const { ai, calls } = fakeAi({ response: { ok: true, reason: "fine" } });
    expect(await visionReviewer(ai).review(image, sceneJob)).toEqual({ ok: true, reason: "fine" });
    expect(calls).toHaveLength(1);
    const { model, input } = calls[0]!;
    expect(model).toBe(REVIEW_MODEL);
    const content = (input.messages as { content: { type: string; text?: string; image_url?: { url: string } }[] }[])[0]!.content;
    expect(content[0]).toEqual({ type: "text", text: reviewPrompt(sceneJob) });
    const url = content[1]!.image_url!.url;
    expect(url.startsWith("data:image/png;base64,")).toBe(true);
    expect(base64ToBytes(url.split(",")[1]!)).toEqual(PNG);
    expect(input.response_format).toEqual({ type: "json_schema", json_schema: VERDICT_SCHEMA });
    expect(input.temperature).toBe(0);
  });

  it("el data URI lleva el tipo real de la imagen", async () => {
    const { ai, calls } = fakeAi({ response: '{"ok": true, "reason": ""}' });
    await visionReviewer(ai).review({ ...image, contentType: "image/jpeg" }, textureJob);
    const content = (calls[0]!.input.messages as { content: { image_url?: { url: string } }[] }[])[0]!.content;
    expect(content[1]!.image_url!.url.startsWith("data:image/jpeg;base64,")).toBe(true);
  });

  it("devuelve el rechazo con su motivo", async () => {
    const { ai } = fakeAi({ response: { ok: false, reason: "a face in the mural" } });
    expect(await visionReviewer(ai).review(image, sceneJob)).toEqual({ ok: false, reason: "a face in the mural" });
  });

  it("falla si el modelo falla o no responde algo claro", async () => {
    await expect(visionReviewer(fakeAi(new Error("límite")).ai).review(image, sceneJob)).rejects.toThrow("límite");
    await expect(visionReviewer(fakeAi({ response: "no sé" }).ai).review(image, sceneJob)).rejects.toThrow();
    await expect(visionReviewer(fakeAi(null).ai).review(image, sceneJob)).rejects.toThrow();
  });

  it("sin binding de AI no da nada por bueno", async () => {
    await expect(visionReviewer(undefined).review(image, sceneJob)).rejects.toThrow(/binding/);
  });
});

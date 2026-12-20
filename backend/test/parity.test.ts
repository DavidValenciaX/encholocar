import { describe, expect, it } from "vitest";
// Archivos de la app: las fotos fijas de los prompts y las constantes que el backend copia.
import goldenPrompts from "../../android/app/src/test/resources/golden/prompts.txt?raw";
import aiBackgroundKt from "../../android/app/src/main/java/io/github/davidvalenciax/encholocar/AiBackground.kt?raw";
import gameKt from "../../android/app/src/main/java/io/github/davidvalenciax/encholocar/Game.kt?raw";
import { PROMPT_VERSION, TEXTURE_VERSION } from "../src/images";
import { boothCount, boothIndex, MATERIALS, pieceCounts, scene, texture, textureName, themeFor, woodCount } from "../src/prompts";
import { COUNTER_V } from "../src/sketch";

/**
 * Huella de `Fingerprint.of` en los tests de la app: SHA-256 de la longitud del texto (entero de
 * 32 bits, big-endian) seguida del texto en UTF-8, recortada a [chars] caracteres hex.
 */
async function fingerprint(text: string, chars = 16): Promise<string> {
  const utf8 = new TextEncoder().encode(text);
  const data = new Uint8Array(4 + utf8.length);
  new DataView(data.buffer).setInt32(0, text.length);
  data.set(utf8, 4);
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", data));
  return [...digest].map((b) => b.toString(16).padStart(2, "0")).join("").slice(0, chars);
}

/** Líneas `clave<TAB>valor` de un archivo de fotos fijas. */
function golden(text: string): Map<string, string> {
  return new Map(
    text
      .split(/\r?\n/)
      .filter((l) => l.includes("\t"))
      .map((l) => [l.slice(0, l.indexOf("\t")), l.slice(l.indexOf("\t") + 1)] as const),
  );
}

const lines = golden(goldenPrompts);
const stages = [...lines.keys()].filter((k) => k.startsWith("stage ")).map((k) => Number(k.slice(6)));

describe("paridad con los prompts de la app (golden/prompts.txt)", () => {
  it("la foto fija trae los 300 stages", () => {
    expect(stages).toHaveLength(300);
  });

  it("cada stage tiene el mismo prompt de fondo, puesto, mural y madera que en Kotlin", async () => {
    const differences: string[] = [];
    for (const stage of stages) {
      const [sceneHash, booth, muralHash, booth_i, textures] = lines.get(`stage ${stage}`)!.split(" | ");
      const theme = themeFor(stage);
      const ours = [
        await fingerprint(scene(stage)),
        theme.booth,
        await fingerprint(theme.mural, 8),
        String(boothIndex(stage)),
        (
          await Promise.all(
            MATERIALS.map(async (m) => `${await fingerprint(texture(m, stage), 8)}:${textureName(m, stage)}`),
          )
        ).join(","),
      ];
      const theirs = [sceneHash, booth, muralHash, booth_i, textures];
      ours.forEach((value, i) => {
        if (value !== theirs[i]) differences.push(`stage ${stage}, campo ${i}: backend «${value}» / app «${theirs[i]}»`);
      });
    }
    expect(differences.slice(0, 5)).toEqual([]);
  });

  it("las listas de temas tienen los mismos tamaños", () => {
    expect(lines.get("counts")).toBe(`[${pieceCounts.join(", ")}] ${boothCount} ${woodCount}`);
  });

  it("las versiones de las imágenes son las de AiBackground.kt", () => {
    const constant = (name: string) => Number(new RegExp(`const val ${name} = (\\d+)`).exec(aiBackgroundKt)?.[1]);
    expect(PROMPT_VERSION).toBe(constant("PROMPT_VERSION"));
    expect(TEXTURE_VERSION).toBe(constant("TEXTURE_VERSION"));
  });

  it("el mostrador del boceto empieza donde LevelManager.COUNTER_V", () => {
    const counter = Number(/const val COUNTER_V = ([\d.]+)f/.exec(gameKt)?.[1]);
    expect(COUNTER_V).toBe(counter);
  });

  it("la huella detecta un cambio de una sola letra", async () => {
    // Si fingerprint no fuera la de la app, el test de arriba no probaría nada
    const [sceneHash] = lines.get("stage 1")!.split(" | ");
    expect(await fingerprint(scene(1))).toBe(sceneHash);
    expect(await fingerprint(scene(1) + " ")).not.toBe(sceneHash);
  });
});

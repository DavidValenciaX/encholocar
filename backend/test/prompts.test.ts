import { describe, expect, it } from "vitest";
import { boothIndex, pieceCounts, scene, texture, textureName, THEME_CYCLE, themeFor, themeStage, variant } from "../src/prompts";

const gcd = (a: number, b: number): number => (b === 0 ? a : gcd(b, a % b));

describe("prompts", () => {
  it("los tamaños de las listas de temas no comparten divisores", () => {
    const [b, m, l] = pieceCounts;
    expect([gcd(b, m), gcd(b, l), gcd(m, l)]).toEqual([1, 1, 1]);
  });

  it("la ambientación se repite exactamente cada THEME_CYCLE stages, y no antes", () => {
    expect(THEME_CYCLE).toBe(4270);
    expect(themeFor(1 + THEME_CYCLE)).toEqual(themeFor(1));
    expect(scene(57 + THEME_CYCLE)).toBe(scene(57));
    const seen = new Set<string>();
    for (let s = 1; s <= THEME_CYCLE; s++) seen.add(JSON.stringify(themeFor(s)));
    expect(seen.size).toBe(THEME_CYCLE);
  });

  it("themeStage lleva cada stage al primero con su misma ambientación", () => {
    expect(themeStage(1)).toBe(1);
    expect(themeStage(THEME_CYCLE)).toBe(THEME_CYCLE);
    expect(themeStage(THEME_CYCLE + 1)).toBe(1);
    expect(themeStage(2 * THEME_CYCLE + 5)).toBe(5);
  });

  it("ningún puesto, mural, luz ni madera da miedo: el juego es para todas las edades", () => {
    const scary =
      /\b(spooky|haunted|halloween|horror|creepy|eerie|ghosts?|skulls?|skeletons?|witch(es)?|monsters?|zombies?|vampires?|graveyards?|cemetery|twisted|carved pumpkins?|jack-o)\b/i;
    for (let s = 1; s <= Math.max(...pieceCounts); s++) {
      expect(scene(s)).not.toMatch(scary);
      for (const material of ["wood", "rubber", "metal"] as const) expect(texture(material, s)).not.toMatch(scary);
    }
  });

  it("el prompt del fondo no nombra elementos del juego", () => {
    for (let s = 1; s <= 50; s++) {
      expect(scene(s)).not.toMatch(/\b(hole|plank|peg|bumper|portal|ball)s?\b/i);
    }
  });

  it("la madera cambia con el puesto; la goma y el metal son una sola textura", () => {
    expect(boothIndex(1)).toBe(0);
    expect(boothIndex(11)).toBe(0);
    expect(textureName("wood", 3)).toBe("wood_2.img");
    expect(texture("wood", 3)).not.toBe(texture("wood", 4));
    expect(texture("wood", 3)).toBe(texture("wood", 13));
    expect([variant("rubber", 7), variant("metal", 99)]).toEqual([0, 0]);
    expect(textureName("rubber", 7)).toBe(textureName("rubber", 1));
  });
});

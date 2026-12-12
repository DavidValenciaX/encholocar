import { describe, expect, it } from "vitest";
import { crc32, encodePng } from "../src/png";
import { COLORS, COUNTER_V, sketchPng, sketchPixels } from "../src/sketch";
import { decodePng } from "./pngdecode";

const pixel = (rgb: Uint8Array, w: number, x: number, y: number) => {
  const i = (y * w + x) * 3;
  return (rgb[i]! << 16) | (rgb[i + 1]! << 8) | rgb[i + 2]!;
};

describe("PNG", () => {
  it("crc32 da el valor de referencia", () => {
    expect(crc32(new TextEncoder().encode("123456789"))).toBe(0xcbf43926);
  });

  it("codifica una imagen que se lee igual", async () => {
    const rgb = new Uint8Array([255, 0, 0, 0, 255, 0, 0, 0, 255, 10, 20, 30]);
    const png = await encodePng(2, 2, rgb);
    expect([...png.subarray(0, 8)]).toEqual([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
    expect(await decodePng(png)).toEqual({ width: 2, height: 2, rgb });
  });

  it("rechaza píxeles que no cuadran con el tamaño", async () => {
    await expect(encodePng(2, 2, new Uint8Array(5))).rejects.toThrow();
  });
});

describe("boceto del puesto", () => {
  const w = 288;
  const h = 512;
  const rgb = sketchPixels(w, h);
  const at = (u: number, v: number) => pixel(rgb, w, Math.floor(u * w), Math.floor(v * h));

  it("tiene la composición del puesto: toldo, pared, mostrador y feria a los lados", () => {
    expect(at(0.5, 0.4)).toBe(COLORS.wall);
    expect(at(0.5, 0.85)).toBe(COLORS.counter);
    expect(at(0.02, 0.4)).toBe(COLORS.fair);
    expect(at(0.98, 0.4)).toBe(COLORS.fair);
    expect(at(0.5, COUNTER_V)).toBe(COLORS.edge);
  });

  it("el toldo lleva rayas rojas y blancas", () => {
    const stripe = Math.floor(w / 9);
    expect(pixel(rgb, w, Math.floor(stripe / 4), 10)).toBe(COLORS.stripe);
    expect(pixel(rgb, w, Math.floor(stripe * 0.75), 10)).toBe(COLORS.awning);
  });

  it("es el mismo a cualquier tamaño, en proporción", () => {
    const big = sketchPixels(576, 1024);
    expect(pixel(big, 576, 288, 410)).toBe(at(0.5, 0.4));
    expect(pixel(big, 576, 288, 870)).toBe(at(0.5, 0.85));
  });

  it("se codifica como PNG válido del tamaño pedido, siempre con los mismos bytes", async () => {
    const png = await sketchPng(w, h);
    const decoded = await decodePng(png);
    expect([decoded.width, decoded.height]).toEqual([w, h]);
    expect(decoded.rgb).toEqual(rgb);
    expect(await sketchPng(w, h)).toEqual(png);
  });
});

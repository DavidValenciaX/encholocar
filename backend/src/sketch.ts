import { encodePng } from "./png";

/**
 * Boceto 9:16 del puesto vacío (toldo, pared y mostrador) que acompaña al prompt del fondo para
 * que el encuadre sea siempre el mismo. Reproduce `AiBackground.boothSketch` de la app, con los
 * mismos colores y proporciones; no hace falta que coincida píxel a píxel, solo la composición.
 */

/** Altura (fracción del alto) donde empieza el mostrador: `LevelManager.COUNTER_V` en la app. */
export const COUNTER_V = 0.7;

export const COLORS = {
  fair: 0x281e32, // feria de fondo
  awning: 0xaa2828, // toldo
  stripe: 0xe6dcd2, // rayas del toldo
  wall: 0x78502d, // pared/tablero
  counter: 0x5a371e, // mostrador
  edge: 0xc8a05a, // borde dorado del mostrador
} as const;

/** Píxeles RGB del boceto, con los bordes de cada rectángulo suavizados según lo que cubren. */
export function sketchPixels(w: number, h: number): Uint8Array {
  const rgb = new Uint8Array(w * h * 3);
  const fill = (color: number, l: number, t: number, r: number, b: number) => {
    const cr = (color >> 16) & 0xff, cg = (color >> 8) & 0xff, cb = color & 0xff;
    for (let y = Math.max(0, Math.floor(t)); y < Math.min(h, Math.ceil(b)); y++) {
      const cy = Math.min(b, y + 1) - Math.max(t, y);
      for (let x = Math.max(0, Math.floor(l)); x < Math.min(w, Math.ceil(r)); x++) {
        const a = cy * (Math.min(r, x + 1) - Math.max(l, x));
        const i = (y * w + x) * 3;
        rgb[i] = Math.round(rgb[i]! + (cr - rgb[i]!) * a);
        rgb[i + 1] = Math.round(rgb[i + 1]! + (cg - rgb[i + 1]!) * a);
        rgb[i + 2] = Math.round(rgb[i + 2]! + (cb - rgb[i + 2]!) * a);
      }
    }
  };
  fill(COLORS.fair, 0, 0, w, h);
  fill(COLORS.awning, 0, 0, w, 0.12 * h);
  const stripe = Math.floor(w / 9);
  for (let i = 0; i < w; i += stripe) fill(COLORS.stripe, i, 0, i + stripe / 2, 0.12 * h);
  fill(COLORS.wall, 0.06 * w, 0.12 * h, 0.94 * w, COUNTER_V * h);
  fill(COLORS.counter, 0, COUNTER_V * h, w, h);
  fill(COLORS.edge, 0, (COUNTER_V - 0.004) * h, w, (COUNTER_V + 0.004) * h);
  return rgb;
}

/** El boceto en PNG. Los mismos tamaños dan siempre los mismos bytes. */
export const sketchPng = (w: number, h: number) => encodePng(w, h, sketchPixels(w, h));

import { backgroundKey, textureKey, PROMPT_VERSION, TEXTURE_VERSION, type Bucket } from "./images";
import type { Material } from "./prompts";

/**
 * Reportes de imágenes inapropiadas, que los jugadores envían desde el juego (lo pide la política
 * de contenido generado por IA de Google Play). Se guardan en R2, uno por imagen, para que el
 * administrador los revise y decida: regenerar la imagen o descartar el reporte.
 *
 * Un reporte no cambia nada por sí solo: si regenerara la imagen, cualquiera podría hacernos pagar
 * generaciones sin fin. Tampoco guarda nada del jugador: solo cuántas veces se reportó la imagen,
 * desde qué stage la última vez y en qué día.
 */

/** Reportes que se cuentan por imagen como mucho: a partir de ahí no se escribe nada más en R2. */
export const MAX_REPORTS = 100;

/** Qué imagen: el fondo del stage (sin material) o la textura de un material que usa. */
export interface Target {
  stage: number;
  material: Material | null;
}

export interface Report {
  /** Clave de la imagen en R2. */
  image: string;
  /** Stage desde el que se reportó la última vez. */
  stage: number;
  material: Material | null;
  count: number;
  /** Día del último reporte, `AAAA-MM-DD`. */
  lastReported: string;
}

/** Clave de la imagen a la que se refiere [target]. */
export const imageKey = (target: Target) =>
  target.material ? textureKey(target.material, target.stage) : backgroundKey(target.stage);

/** Clave en R2 del reporte de una imagen. */
export const reportKey = (image: string) => `reports/${image}.json`;

/** Prefijos de los reportes de las imágenes actuales: los de versiones viejas ya no se sirven. */
export const CURRENT_PREFIXES = [
  `reports/backgrounds/p${PROMPT_VERSION}/`,
  `reports/textures/p${PROMPT_VERSION}_t${TEXTURE_VERSION}/`,
] as const;

const today = () => new Date().toISOString().slice(0, 10);

export class Reports {
  constructor(
    private readonly bucket: Bucket,
    private readonly now: () => string = today,
  ) {}

  /**
   * Apunta un reporte de la imagen. Devuelve false si esa imagen no existe (nadie la ha visto, así
   * que no hay nada que revisar).
   */
  async report(target: Target): Promise<boolean> {
    const image = imageKey(target);
    if (!(await this.bucket.head(image))) return false;
    const previous = await this.read(reportKey(image));
    if (previous && previous.count >= MAX_REPORTS) return true;
    const report: Report = {
      image,
      stage: target.stage,
      material: target.material,
      count: (previous?.count ?? 0) + 1,
      lastReported: this.now(),
    };
    await this.bucket.put(reportKey(image), new TextEncoder().encode(JSON.stringify(report)), {
      httpMetadata: { contentType: "application/json" },
    });
    return true;
  }

  /** Los reportes de las imágenes actuales, primero los de más reportes. */
  async list(): Promise<Report[]> {
    const reports: Report[] = [];
    for (const prefix of CURRENT_PREFIXES) {
      let cursor: string | undefined;
      do {
        const page = await this.bucket.list({ prefix, cursor });
        for (const { key } of page.objects) {
          const report = await this.read(key);
          if (report) reports.push(report);
        }
        cursor = page.truncated ? page.cursor : undefined;
      } while (cursor);
    }
    return reports.sort((a, b) => b.count - a.count || a.stage - b.stage);
  }

  /** Olvida los reportes de la imagen: se descartaron o la imagen se regeneró. */
  async clear(target: Target): Promise<void> {
    await this.bucket.delete(reportKey(imageKey(target)));
  }

  private async read(key: string): Promise<Report | null> {
    const object = await this.bucket.get(key);
    if (!object) return null;
    try {
      return JSON.parse(new TextDecoder().decode(await object.arrayBuffer())) as Report;
    } catch {
      return null;
    }
  }
}

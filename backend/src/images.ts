import { runChain, type Generated, type Job, type Provider } from "./chain";
import { scene, texture, textureName, themeStage, type Material } from "./prompts";
import type { Reviewer } from "./review";
import { sketchPng } from "./sketch";

/**
 * Versiones de las imágenes, las mismas que `AiBackground.PROMPT_VERSION` y `TEXTURE_VERSION` en
 * la app (lo vigila `test/parity.test.ts`). Subirlas hace que se generen imágenes nuevas: las
 * viejas se quedan en R2 con otra clave y nadie las vuelve a pedir.
 */
export const PROMPT_VERSION = 12;
export const TEXTURE_VERSION = 2;

/** Lo que usamos de R2 (el binding real lo cumple). */
export interface Bucket {
  get(key: string): Promise<{ arrayBuffer(): Promise<ArrayBuffer>; httpMetadata?: { contentType?: string } } | null>;
  put(key: string, value: Uint8Array, options?: { httpMetadata?: { contentType?: string } }): Promise<unknown>;
  /** Si existe la clave, sin leer su contenido; null si no. */
  head(key: string): Promise<unknown | null>;
  list(options: { prefix: string; cursor?: string }): Promise<{ objects: { key: string }[]; truncated: boolean; cursor?: string }>;
  delete(key: string): Promise<unknown>;
}

export interface Image {
  bytes: Uint8Array;
  contentType: string;
}

/**
 * Clave en R2 del fondo de un stage. Stages con la misma ambientación (cada `THEME_CYCLE`)
 * comparten imagen, así que hay un número finito de fondos.
 */
export const backgroundKey = (stage: number) => `backgrounds/p${PROMPT_VERSION}/theme_${themeStage(stage)}.img`;

/** Clave en R2 de una textura: la madera de un mismo puesto, la goma y el metal se comparten. */
export const textureKey = (material: Material, stage: number) =>
  `textures/p${PROMPT_VERSION}_t${TEXTURE_VERSION}/${textureName(material, stage)}`;

/**
 * Fondos y texturas compartidos por todos los jugadores: se sirven de R2 y, si aún no existen, se
 * generan una vez, se revisan y se guardan. Lo que la revisión rechaza no se guarda.
 *
 * Si se pide a la vez una imagen que ya se está generando, se espera a esa misma petición en vez
 * de pagar otra. Ojo: eso vale dentro de una misma instancia del Worker; dos instancias distintas
 * podrían generar la misma imagen a la vez (coste acotado: una imagen de más).
 */
export class Images {
  private readonly inFlight = new Map<string, Promise<Image>>();

  constructor(
    private readonly bucket: Bucket,
    private readonly providers: Provider[],
    /** Revisa cada imagen nueva antes de guardarla (ver `review.ts`). */
    private readonly reviewer: Reviewer,
    private readonly log: (msg: string) => void = () => {},
  ) {}

  /** El fondo del stage: el guardado, o uno nuevo si aún no existe. */
  background(stage: number): Promise<Image> {
    return this.stored(backgroundKey(stage), () => this.sceneJob(stage));
  }

  /** La textura de [material] que usa el stage: la guardada, o una nueva si aún no existe. */
  texture(material: Material, stage: number): Promise<Image> {
    return this.stored(textureKey(material, stage), () => this.textureJob(material, stage));
  }

  /** Vuelve a generar el fondo aunque exista. Si falla, se conserva el anterior. */
  regenerateBackground(stage: number): Promise<Image> {
    return this.shared(backgroundKey(stage), () => this.generate(backgroundKey(stage), this.sceneJob(stage)));
  }

  /** Vuelve a generar la textura aunque exista. Si falla, se conserva la anterior. */
  regenerateTexture(material: Material, stage: number): Promise<Image> {
    const key = textureKey(material, stage);
    return this.shared(key, () => this.generate(key, this.textureJob(material, stage)));
  }

  private sceneJob(stage: number): Job {
    return { prompt: scene(stage), sketch: sketchPng, square: false };
  }

  private textureJob(material: Material, stage: number): Job {
    return { prompt: texture(material, stage), sketch: null, square: true };
  }

  private async load(key: string): Promise<Image | null> {
    const object = await this.bucket.get(key);
    if (!object) return null;
    return {
      bytes: new Uint8Array(await object.arrayBuffer()),
      contentType: object.httpMetadata?.contentType ?? "application/octet-stream",
    };
  }

  private async stored(key: string, job: () => Job): Promise<Image> {
    return (await this.load(key)) ?? this.shared(key, async () => (await this.load(key)) ?? this.generate(key, job()));
  }

  /** Genera la imagen y la guarda. Solo a través de [shared]. */
  private async generate(key: string, job: Job): Promise<Image> {
    const result: Generated = await runChain(this.providers, job, this.reviewer, (msg) => this.log(`${key}: ${msg}`));
    this.log(`${key}: generada con ${result.provider} (${Math.round(result.bytes.length / 1024)} KB)`);
    await this.bucket.put(key, result.bytes, { httpMetadata: { contentType: result.contentType } });
    return { bytes: result.bytes, contentType: result.contentType };
  }

  private shared(key: string, make: () => Promise<Image>): Promise<Image> {
    const running = this.inFlight.get(key);
    if (running) {
      this.log(`${key}: ya se está generando; se espera a esa`);
      return running;
    }
    const work = make().finally(() => this.inFlight.delete(key));
    this.inFlight.set(key, work);
    return work;
  }
}

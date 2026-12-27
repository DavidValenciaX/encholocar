import type { Reviewer } from "./review";

/**
 * Cadena de modelos de imagen con reserva, como `GenerationChain.kt` de la app: se prueban en
 * orden hasta que uno devuelve una imagen válida que además pasa la revisión.
 */

export const KEY_PLACEHOLDER = "PON_AQUI_TU_CLAVE";

/** Qué se pide: el texto, un boceto opcional de referencia y si es cuadrada (texturas). */
export interface Job {
  prompt: string;
  /** Boceto de referencia al tamaño pedido, o null si no lleva (texturas). */
  sketch: ((w: number, h: number) => Promise<Uint8Array>) | null;
  square: boolean;
}

export interface Provider {
  name: string;
  /** Vacía o con el marcador: el modelo se omite. */
  key: string;
  /** Si la revisión rechaza su imagen, genera otra (una sola vez) antes de pasar al siguiente. */
  retryRejected?: boolean;
  request(job: Job): Promise<Uint8Array>;
}

export interface Generated {
  bytes: Uint8Array;
  contentType: string;
  provider: string;
}

/** Tipo de imagen por sus primeros bytes, o null si no es PNG, JPEG ni WebP. */
export function imageType(bytes: Uint8Array): string | null {
  const b = (i: number) => bytes[i];
  if (b(0) === 0x89 && b(1) === 0x50 && b(2) === 0x4e && b(3) === 0x47) return "image/png";
  if (b(0) === 0xff && b(1) === 0xd8 && b(2) === 0xff) return "image/jpeg";
  const ascii = (from: number, to: number) => String.fromCharCode(...bytes.subarray(from, to));
  if (bytes.length >= 12 && ascii(0, 4) === "RIFF" && ascii(8, 12) === "WEBP") return "image/webp";
  return null;
}

export class NoImageError extends Error {}

/** Cuánto se espera antes de cada reintento cuando Workers AI está saturado. */
export const BUSY_WAITS_MS = [2_000, 5_000];

/**
 * ¿Es la saturación pasajera de Workers AI (código 3040)? La cuota diaria agotada (3036) también
 * habla de un límite superado, pero no se arregla esperando unos segundos.
 */
const isBusy = (e: unknown) => /\b3040\b|capacity temporarily exceeded/i.test(messageOf(e));

export type Sleep = (ms: number) => Promise<void>;
const realSleep: Sleep = (ms) => new Promise<void>((r) => setTimeout(r, ms));

/** Hace [call] y, mientras el modelo esté saturado, la repite tras cada espera de [BUSY_WAITS_MS]. */
async function whileBusy<T>(call: () => Promise<T>, name: string, log: (msg: string) => void, sleep: Sleep): Promise<T> {
  for (const wait of BUSY_WAITS_MS) {
    try {
      return await call();
    } catch (e) {
      if (!isBusy(e)) throw e;
      log(`${name}: ${messageOf(e)}; reintento en ${wait / 1000} s`);
      await sleep(wait);
    }
  }
  return call();
}

/**
 * Recorre [providers] en orden:
 *  - sin clave configurada: se omite;
 *  - si está saturado, él o el revisor: espera unos segundos y lo repite ([BUSY_WAITS_MS]);
 *  - si la petición falla por otra cosa (sin saldo, cuota, red...): pasa al siguiente, sin reintentar;
 *  - si lo que llega no es una imagen: pasa al siguiente;
 *  - si [reviewer] la rechaza: la descarta y, si el modelo lleva `retryRejected`, le pide otra una
 *    sola vez; si no, o si también se rechaza, pasa al siguiente;
 *  - si [reviewer] no la puede revisar: la descarta y pasa al siguiente. Ninguna imagen sale de
 *    aquí sin revisar.
 * Si ninguno devuelve una imagen aprobada, lanza [NoImageError] con los errores de todos, en orden.
 */
export async function runChain(
  providers: Provider[],
  job: Job,
  reviewer: Reviewer,
  log: (msg: string) => void = () => {},
  sleep: Sleep = realSleep,
): Promise<Generated> {
  const errors: string[] = [];
  for (const provider of providers) {
    if (!provider.key || provider.key === KEY_PLACEHOLDER) {
      log(`${provider.name}: sin clave; se omite`);
      continue;
    }
    for (let retries = provider.retryRejected ? 1 : 0; ; retries--) {
      const result = await attempt(provider, job, reviewer, log, sleep);
      if ("generated" in result) return result.generated;
      const error = `${provider.name}: ${result.problem}`;
      errors.push(error);
      if (!result.rejected || retries === 0) {
        log(`${error}; paso al siguiente modelo`);
        break;
      }
      log(`${error}; genero otra con el mismo modelo`);
    }
  }
  throw new NoImageError(errors.join("; ") || "No hay ningún modelo de imagen configurado");
}

const messageOf = (e: unknown) => (e instanceof Error ? e.message : String(e));

/** Una generación con su revisión: la imagen aprobada, o qué falló y si fue un rechazo. */
async function attempt(
  provider: Provider,
  job: Job,
  reviewer: Reviewer,
  log: (msg: string) => void,
  sleep: Sleep,
): Promise<{ generated: Generated } | { problem: string; rejected: boolean }> {
  let bytes: Uint8Array;
  try {
    bytes = await whileBusy(() => provider.request(job), provider.name, log, sleep);
  } catch (e) {
    return { problem: messageOf(e), rejected: false };
  }
  const contentType = imageType(bytes);
  if (!contentType) return { problem: "la respuesta no es una imagen", rejected: false };
  const generated: Generated = { bytes, contentType, provider: provider.name };
  try {
    const verdict = await whileBusy(() => reviewer.review(generated, job), reviewer.name, log, sleep);
    return verdict.ok ? { generated } : { problem: `rechazada por la revisión (${verdict.reason})`, rejected: true };
  } catch (e) {
    return { problem: `no se pudo revisar (${messageOf(e)})`, rejected: false };
  }
}

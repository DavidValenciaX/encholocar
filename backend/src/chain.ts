/**
 * Cadena de modelos de imagen con reserva, como `GenerationChain.kt` de la app: se prueban en
 * orden hasta que uno devuelve una imagen válida.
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

/**
 * Recorre [providers] en orden:
 *  - sin clave configurada: se omite;
 *  - si la petición falla (sin saldo, límite, red...): pasa al siguiente, sin reintentar;
 *  - si lo que llega no es una imagen: pasa al siguiente.
 * Si ninguno devuelve imagen, lanza [NoImageError] con el último error.
 */
export async function runChain(providers: Provider[], job: Job, log: (msg: string) => void = () => {}): Promise<Generated> {
  let lastError = "No hay ningún modelo de imagen configurado";
  for (const provider of providers) {
    if (!provider.key || provider.key === KEY_PLACEHOLDER) {
      log(`${provider.name}: sin clave; se omite`);
      continue;
    }
    let bytes: Uint8Array;
    try {
      bytes = await provider.request(job);
    } catch (e) {
      lastError = `${provider.name}: ${e instanceof Error ? e.message : String(e)}`;
      log(`${lastError}; paso al siguiente modelo`);
      continue;
    }
    const contentType = imageType(bytes);
    if (!contentType) {
      lastError = `${provider.name}: la respuesta no es una imagen`;
      log(`${lastError}; paso al siguiente modelo`);
      continue;
    }
    return { bytes, contentType, provider: provider.name };
  }
  throw new NoImageError(lastError);
}

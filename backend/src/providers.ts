import type { Job, Provider } from "./chain";

/**
 * Los modelos de imagen, en orden de preferencia (como `AiBackground.providers` en la app):
 *  1. FLUX.2 klein 4B en Workers AI, por el binding de la cuenta: sin token, el más barato.
 *  2. FLUX 3 Image de Black Forest Labs, con BFL_API_KEY: reserva.
 */

export const CLOUDFLARE_MODEL = "@cf/black-forest-labs/flux-2-klein-4b";
/** Workers AI exige imágenes de entrada de 512 px como mucho: el boceto va a 288x512 (9:16). */
export const CLOUDFLARE_SKETCH = { w: 288, h: 512 } as const;
export const BFL_SKETCH = { w: 576, h: 1024 } as const;
export const SCENE_SIZE = { w: 576, h: 1024 } as const;
export const TEXTURE_SIZE = 512;
/**
 * Moderación de BFL, de 0 (la más estricta) a 6: revisa el prompt, el boceto y la imagen. Las
 * imágenes son para un juego de todos los públicos, así que va al mínimo. Si bloquea algo, la tarea
 * acaba en "Request Moderated" o "Content Moderated" y cuenta como un fallo más del modelo.
 */
export const BFL_SAFETY_TOLERANCE = 0;

/** Lo que usamos del binding de Workers AI. */
export interface AiRunner {
  run(model: string, input: { multipart: { body: ReadableStream | null; contentType: string } }): Promise<unknown>;
}

export function base64ToBytes(b64: string): Uint8Array {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

export function bytesToBase64(bytes: Uint8Array): string {
  let bin = "";
  for (let i = 0; i < bytes.length; i += 0x8000) bin += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(bin);
}

/**
 * FLUX.2 klein: un formulario multipart con el prompt, el tamaño y, si lo hay, el boceto como
 * imagen de referencia ("input_image_0"). La imagen llega en base64.
 */
export function cloudflareProvider(ai: AiRunner | undefined): Provider {
  return {
    name: "FLUX.2 klein (Workers AI)",
    key: ai ? "binding" : "",
    // Es barato y cada imagen sale distinta: la segunda suele pasar la revisión.
    retryRejected: true,
    async request(job: Job) {
      const form = new FormData();
      form.append("prompt", job.prompt);
      form.append("width", String(job.square ? TEXTURE_SIZE : SCENE_SIZE.w));
      form.append("height", String(job.square ? TEXTURE_SIZE : SCENE_SIZE.h));
      if (job.sketch) {
        const png = await job.sketch(CLOUDFLARE_SKETCH.w, CLOUDFLARE_SKETCH.h);
        form.append("input_image_0", new Blob([png], { type: "image/png" }), "sketch.png");
      }
      const encoded = new Response(form);
      const result = (await ai!.run(CLOUDFLARE_MODEL, {
        multipart: { body: encoded.body, contentType: encoded.headers.get("content-type")! },
      })) as { image?: unknown } | null;
      const image = result?.image;
      if (typeof image !== "string" || !image) throw new Error("La respuesta no trae imagen");
      return base64ToBytes(image);
    },
  };
}

export interface BflOptions {
  url?: string;
  fetch?: typeof fetch;
  sleep?: (ms: number) => Promise<void>;
  pollIntervalMs?: number;
  pollTimeoutMs?: number;
  now?: () => number;
}

/**
 * FLUX 3 Image: API asíncrona. Se envía la tarea y se consulta polling_url hasta "Ready"; la
 * imagen se descarga de una URL que caduca pronto y que no debe recibir la clave.
 */
export function bflProvider(apiKey: string | undefined, opts: BflOptions = {}): Provider {
  const url = opts.url ?? "https://api.bfl.ai/v1";
  const doFetch = opts.fetch ?? ((input, init) => fetch(input, init));
  const sleep = opts.sleep ?? ((ms) => new Promise<void>((r) => setTimeout(r, ms)));
  const interval = opts.pollIntervalMs ?? 1500;
  const timeout = opts.pollTimeoutMs ?? 120_000;
  const now = opts.now ?? Date.now;
  const key = apiKey ?? "";

  async function json(resp: Response): Promise<Record<string, unknown>> {
    const text = await resp.text();
    if (!resp.ok) {
      let detail = text.slice(0, 200);
      try {
        const parsed = JSON.parse(text) as { detail?: unknown };
        if (parsed.detail != null) detail = String(parsed.detail);
      } catch {
        /* no es JSON: se queda el texto */
      }
      throw new Error(`HTTP ${resp.status}: ${detail}`);
    }
    return JSON.parse(text) as Record<string, unknown>;
  }

  return {
    name: "FLUX 3 (Black Forest Labs)",
    key,
    async request(job: Job) {
      const body: Record<string, unknown> = {
        prompt: job.prompt,
        aspect_ratio: job.square ? "1:1" : "9:16",
        resolution: "1k",
        safety_tolerance: BFL_SAFETY_TOLERANCE,
      };
      if (job.sketch) body.images = [bytesToBase64(await job.sketch(BFL_SKETCH.w, BFL_SKETCH.h))];
      const submitted = await json(
        await doFetch(`${url}/flux-3-image`, {
          method: "POST",
          headers: { "x-key": key, "content-type": "application/json" },
          body: JSON.stringify(body),
        }),
      );
      const pollingUrl = String(submitted.polling_url ?? "");
      if (!pollingUrl) throw new Error("La respuesta no trae polling_url");

      const deadline = now() + timeout;
      for (;;) {
        await sleep(interval);
        const result = await json(await doFetch(pollingUrl, { headers: { "x-key": key } }));
        const status = String(result.status ?? "");
        if (status === "Pending" || status === "Reasoning" || status === "Generating") {
          if (now() >= deadline) throw new Error("tiempo de espera agotado");
          continue;
        }
        if (status === "Ready") {
          const sample = (result.result as { sample?: unknown } | undefined)?.sample;
          if (typeof sample !== "string") throw new Error("Ready sin imagen");
          const image = await doFetch(sample);
          if (!image.ok) throw new Error(`HTTP ${image.status} al descargar la imagen`);
          return new Uint8Array(await image.arrayBuffer());
        }
        throw new Error(`${status} ${result.details ?? ""}`.trim());
      }
    },
  };
}

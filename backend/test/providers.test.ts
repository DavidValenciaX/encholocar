import { describe, expect, it } from "vitest";
import type { Job } from "../src/chain";
import {
  base64ToBytes,
  bflProvider,
  BFL_SAFETY_TOLERANCE,
  BFL_SKETCH,
  bytesToBase64,
  cloudflareProvider,
  CLOUDFLARE_MODEL,
  CLOUDFLARE_SKETCH,
  type AiRunner,
} from "../src/providers";
import { PNG } from "./fakes";

const sketchSizes: string[] = [];
const scene: Job = {
  prompt: "un puesto",
  sketch: async (w, h) => {
    sketchSizes.push(`${w}x${h}`);
    return new Uint8Array([w % 256, h % 256]);
  },
  square: false,
};
const textureJob: Job = { prompt: "madera", sketch: null, square: true };

/** Workers AI falso: guarda el formulario que recibe y responde [answer]. */
function fakeAi(answer: unknown) {
  const calls: { model: string; form: FormData }[] = [];
  const ai: AiRunner = {
    async run(model, input) {
      const form = await new Response(input.multipart.body, {
        headers: { "content-type": input.multipart.contentType },
      }).formData();
      calls.push({ model, form });
      return answer;
    },
  };
  return { ai, calls };
}

describe("base64", () => {
  it("ida y vuelta sin perder bytes, también en imágenes grandes", () => {
    const big = new Uint8Array(100_000).map((_, i) => (i * 7) % 256);
    expect(base64ToBytes(bytesToBase64(big))).toEqual(big);
  });
});

describe("FLUX.2 klein en Workers AI", () => {
  it("envía prompt, tamaño 9:16 y el boceto a 288x512; devuelve la imagen decodificada", async () => {
    const { ai, calls } = fakeAi({ image: bytesToBase64(PNG) });
    sketchSizes.length = 0;
    const bytes = await cloudflareProvider(ai).request(scene);
    expect(bytes).toEqual(PNG);
    expect(calls[0]!.model).toBe(CLOUDFLARE_MODEL);
    const form = calls[0]!.form;
    expect([form.get("prompt"), form.get("width"), form.get("height")]).toEqual(["un puesto", "576", "1024"]);
    const sketch = form.get("input_image_0") as File;
    expect(new Uint8Array(await sketch.arrayBuffer())).toEqual(new Uint8Array([288 % 256, 512 % 256]));
    expect(sketchSizes).toEqual([`${CLOUDFLARE_SKETCH.w}x${CLOUDFLARE_SKETCH.h}`]);
  });

  it("las texturas van cuadradas y sin boceto", async () => {
    const { ai, calls } = fakeAi({ image: bytesToBase64(PNG) });
    await cloudflareProvider(ai).request(textureJob);
    const form = calls[0]!.form;
    expect([form.get("width"), form.get("height"), form.get("input_image_0")]).toEqual(["512", "512", null]);
  });

  it("falla si la respuesta no trae imagen", async () => {
    const { ai } = fakeAi({ errors: ["algo"] });
    await expect(cloudflareProvider(ai).request(textureJob)).rejects.toThrow(/no trae imagen/);
  });

  it("sin binding de AI se trata como modelo sin clave", () => {
    expect(cloudflareProvider(undefined).key).toBe("");
    expect(cloudflareProvider(fakeAi({}).ai).key).not.toBe("");
  });
});

describe("FLUX 3 de Black Forest Labs", () => {
  /** Servidor BFL falso: responde según la URL y apunta qué se pidió y con qué cabeceras. */
  function fakeBfl(statuses: string[], opts: { submit?: Response; download?: Response } = {}) {
    const requests: { url: string; key: string | null; body?: Record<string, unknown> }[] = [];
    const queue = [...statuses];
    const doFetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const key = new Headers(init?.headers).get("x-key");
      const body = init?.body ? (JSON.parse(String(init.body)) as Record<string, unknown>) : undefined;
      requests.push({ url, key, body });
      if (url.endsWith("/flux-3-image")) return opts.submit ?? Response.json({ polling_url: "https://poll/1" });
      if (url === "https://poll/1") {
        const status = queue.shift() ?? "Ready";
        return Response.json(status === "Ready" ? { status, result: { sample: "https://cdn/img" } } : { status, details: "malo" });
      }
      if (url === "https://cdn/img") return opts.download ?? new Response(PNG);
      return new Response("no", { status: 404 });
    }) as typeof fetch;
    return { doFetch, requests };
  }
  const noWait = { sleep: async () => {} };

  it("envía la tarea, espera a que esté lista y descarga la imagen sin enviar la clave", async () => {
    const { doFetch, requests } = fakeBfl(["Pending", "Generating", "Ready"]);
    sketchSizes.length = 0;
    const bytes = await bflProvider("bfl_test", { fetch: doFetch, ...noWait }).request(scene);
    expect(bytes).toEqual(PNG);
    const submit = requests[0]!;
    expect(submit.key).toBe("bfl_test");
    expect(submit.body).toMatchObject({ prompt: "un puesto", aspect_ratio: "9:16", resolution: "1k", safety_tolerance: 0 });
    expect((submit.body!.images as string[])).toHaveLength(1);
    expect(sketchSizes).toEqual([`${BFL_SKETCH.w}x${BFL_SKETCH.h}`]);
    expect(requests.filter((r) => r.url === "https://poll/1")).toHaveLength(3);
    expect(requests.at(-1)).toEqual({ url: "https://cdn/img", key: null, body: undefined });
  });

  it("las texturas van 1:1 y sin imágenes de referencia", async () => {
    const { doFetch, requests } = fakeBfl(["Ready"]);
    await bflProvider("bfl_test", { fetch: doFetch, ...noWait }).request(textureJob);
    expect(requests[0]!.body).toEqual({ prompt: "madera", aspect_ratio: "1:1", resolution: "1k", safety_tolerance: 0 });
  });

  it("da el detalle del error de la API", async () => {
    const submit = Response.json({ detail: "Insufficient credits" }, { status: 402 });
    const { doFetch } = fakeBfl([], { submit });
    await expect(bflProvider("bfl_test", { fetch: doFetch, ...noWait }).request(textureJob)).rejects.toThrow(
      "HTTP 402: Insufficient credits",
    );
  });

  it("pide la moderación más estricta de BFL, en lo que entra y en lo que sale", async () => {
    expect(BFL_SAFETY_TOLERANCE).toBe(0);
    const { doFetch, requests } = fakeBfl(["Ready"]);
    await bflProvider("bfl_test", { fetch: doFetch, ...noWait }).request(scene);
    expect(requests[0]!.body!.safety_tolerance).toBe(BFL_SAFETY_TOLERANCE);
  });

  it("una imagen que la moderación de BFL bloquea cuenta como fallo y no se usa", async () => {
    for (const status of ["Request Moderated", "Content Moderated"]) {
      const { doFetch, requests } = fakeBfl([status]);
      await expect(bflProvider("bfl_test", { fetch: doFetch, ...noWait }).request(textureJob)).rejects.toThrow(status);
      expect(requests.some((r) => r.url === "https://cdn/img")).toBe(false);
    }
  });

  it("falla si la tarea acaba con otro estado", async () => {
    const { doFetch } = fakeBfl(["Content Moderated"]);
    await expect(bflProvider("bfl_test", { fetch: doFetch, ...noWait }).request(textureJob)).rejects.toThrow(
      "Content Moderated malo",
    );
  });

  it("deja de esperar al agotarse el tiempo", async () => {
    const { doFetch } = fakeBfl(Array(100).fill("Pending"));
    let clock = 0;
    const provider = bflProvider("bfl_test", {
      fetch: doFetch,
      sleep: async (ms) => void (clock += ms),
      now: () => clock,
      pollIntervalMs: 1000,
      pollTimeoutMs: 5000,
    });
    await expect(provider.request(textureJob)).rejects.toThrow(/tiempo de espera/);
    expect(clock).toBe(5000);
  });

  it("falla si no se puede descargar la imagen", async () => {
    const { doFetch } = fakeBfl(["Ready"], { download: new Response("caducada", { status: 403 }) });
    await expect(bflProvider("bfl_test", { fetch: doFetch, ...noWait }).request(textureJob)).rejects.toThrow(
      "HTTP 403 al descargar la imagen",
    );
  });

  it("sin clave se omite en la cadena", () => {
    expect(bflProvider(undefined).key).toBe("");
  });
});

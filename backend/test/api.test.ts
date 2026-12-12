import { describe, expect, it } from "vitest";
import { handle, MAX_STAGE } from "../src/api";
import { backgroundKey, Images, PROMPT_VERSION, textureKey } from "../src/images";
import { scene, texture } from "../src/prompts";
import { FakeBucket, FakeProvider, JPEG, PNG, pngWith } from "./fakes";

const ADMIN = "admin_test";

function setup(answer: () => Promise<Uint8Array> | Uint8Array = () => PNG, adminToken = ADMIN) {
  const bucket = new FakeBucket();
  const model = new FakeProvider("A", answer);
  const images = new Images(bucket, [model]);
  const call = (path: string, init?: RequestInit) => handle(new Request(`https://api.test${path}`, init), { images, adminToken });
  return { bucket, model, call };
}

const post = (token?: string): RequestInit => ({
  method: "POST",
  headers: token ? { authorization: `Bearer ${token}` } : {},
});

describe("API pública", () => {
  it("/health dice que está viva y con qué versión de prompts", async () => {
    const res = await setup().call("/health");
    expect(res.status).toBe(200);
    expect(await res.json()).toMatchObject({ ok: true, promptVersion: PROMPT_VERSION });
  });

  it("sirve el fondo del stage como imagen, con caché de un día", async () => {
    const { call, model } = setup();
    const res = await call("/v1/stages/12/background");
    expect(res.status).toBe(200);
    expect(res.headers.get("content-type")).toBe("image/png");
    expect(res.headers.get("cache-control")).toBe("public, max-age=86400");
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(PNG);
    expect(model.jobs[0]!.prompt).toBe(scene(12));
  });

  it("sirve la textura de cada material", async () => {
    const { call, model, bucket } = setup();
    bucket.objects.set(textureKey("metal", 1), { bytes: JPEG, contentType: "image/jpeg" });
    const metal = await call("/v1/stages/40/textures/metal");
    expect(metal.headers.get("content-type")).toBe("image/jpeg");
    await call("/v1/stages/3/textures/wood");
    expect(model.jobs.map((j) => j.prompt)).toEqual([texture("wood", 3)]);
  });

  it("el cliente no puede mandar su propio prompt: solo elige stage y material", async () => {
    const { call, model } = setup();
    await call("/v1/stages/2/background?prompt=un+gato", { headers: { "x-prompt": "un gato" } });
    expect(model.jobs[0]!.prompt).toBe(scene(2));
  });

  it("rechaza stages que no son un número del 1 al máximo", async () => {
    const { call, model } = setup();
    for (const bad of ["0", "-1", "abc", "1.5", String(MAX_STAGE + 1), "99999999999"]) {
      const res = await call(`/v1/stages/${bad}/background`);
      expect(res.status, bad).toBe(400);
    }
    expect((await call(`/v1/stages/${MAX_STAGE}/background`)).status).toBe(200);
    expect(model.jobs).toHaveLength(1);
  });

  it("rechaza materiales desconocidos", async () => {
    const res = await setup().call("/v1/stages/1/textures/oro");
    expect(res.status).toBe(400);
    expect(await res.json()).toMatchObject({ error: expect.stringContaining("wood, rubber, metal") });
  });

  it("responde 404 a rutas que no existen", async () => {
    const { call } = setup();
    for (const path of ["/", "/v1", "/v1/stages/1", "/v1/stages/1/foo", "/v1/stages/1/textures", "/v1/stages/1/background/regenerate", "/otra"]) {
      expect((await call(path)).status, path).toBe(404);
    }
  });

  it("solo acepta GET en las rutas públicas", async () => {
    const res = await setup().call("/v1/stages/1/background", { method: "POST" });
    expect(res.status).toBe(405);
  });

  it("si ningún modelo puede generar la imagen responde 502 con el motivo", async () => {
    const res = await setup(() => Promise.reject(new Error("sin saldo"))).call("/v1/stages/1/background");
    expect(res.status).toBe(502);
    expect(await res.json()).toEqual({ error: "No se pudo generar la imagen", detail: "A: sin saldo" });
  });
});

describe("API de administración", () => {
  it("regenera el fondo con la clave correcta", async () => {
    let n = 0;
    const { call, bucket } = setup(() => pngWith(++n));
    await call("/v1/stages/5/background");
    const res = await call("/v1/admin/stages/5/background/regenerate", post(ADMIN));
    expect(res.status).toBe(200);
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(pngWith(2));
    expect(bucket.objects.get(backgroundKey(5))!.bytes).toEqual(pngWith(2));
  });

  it("regenera texturas", async () => {
    const { call, model } = setup();
    const res = await call("/v1/admin/stages/8/textures/rubber/regenerate", post(ADMIN));
    expect(res.status).toBe(200);
    expect(model.jobs[0]!.prompt).toBe(texture("rubber", 8));
  });

  it("sin clave o con una equivocada responde 401 y no genera nada", async () => {
    const { call, model } = setup();
    expect((await call("/v1/admin/stages/5/background/regenerate", post())).status).toBe(401);
    expect((await call("/v1/admin/stages/5/background/regenerate", post("otra"))).status).toBe(401);
    expect((await call("/v1/admin/stages/5/background/regenerate", post(ADMIN + "x"))).status).toBe(401);
    // Misma longitud, una letra distinta: tiene que compararse entera
    expect((await call("/v1/admin/stages/5/background/regenerate", post("admin_tesT"))).status).toBe(401);
    expect(model.jobs).toHaveLength(0);
  });

  it("si el servidor no tiene ADMIN_TOKEN, la administración está desactivada", async () => {
    for (const token of ["", "PON_AQUI_TU_CLAVE"]) {
      const { call, model } = setup(() => PNG, token);
      expect((await call("/v1/admin/stages/5/background/regenerate", post(token))).status).toBe(403);
      expect(model.jobs).toHaveLength(0);
    }
  });

  it("regenerar solo con POST", async () => {
    expect((await setup().call("/v1/admin/stages/5/background/regenerate")).status).toBe(405);
  });

  it("las rutas de administración sin /regenerate no existen", async () => {
    expect((await setup().call("/v1/admin/stages/5/background", post(ADMIN))).status).toBe(404);
  });
});

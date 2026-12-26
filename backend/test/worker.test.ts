import { describe, expect, it, vi } from "vitest";
import worker, { providersFor, reviewerFor, type Env } from "../src/worker";
import { bytesToBase64, CLOUDFLARE_MODEL } from "../src/providers";
import { REVIEW_MODEL } from "../src/review";
import { FakeBucket, PNG } from "./fakes";

/**
 * Env del Worker con R2 en memoria y un Workers AI falso que cuenta las llamadas: genera con el
 * modelo de imagen y revisa con el de visión, que responde [verdict].
 */
function env(extra: Partial<Env> = {}, verdict: unknown = { ok: true, reason: "fine" }) {
  const bucket = new FakeBucket();
  let aiCalls = 0;
  const models: string[] = [];
  const ai = {
    run: async (model: string) => {
      models.push(model);
      if (model === REVIEW_MODEL) return { response: verdict };
      aiCalls++;
      return { image: bytesToBase64(PNG) };
    },
  };
  const e = { IMAGES: bucket, AI: ai, ...extra } as unknown as Env;
  return { env: e, bucket, aiCalls: () => aiCalls, models };
}

describe("Worker", () => {
  it("usa Workers AI primero y FLUX 3 de reserva; sin BFL_API_KEY la reserva se omite", () => {
    const withKey = providersFor(env({ BFL_API_KEY: "bfl_test" }).env);
    expect(withKey.map((p) => p.name)).toEqual(["FLUX.2 klein (Workers AI)", "FLUX 3 (Black Forest Labs)"]);
    expect(withKey.map((p) => p.key !== "")).toEqual([true, true]);
    expect(providersFor(env().env)[1]!.key).toBe("");
  });

  it("genera con el binding de AI, guarda en R2 y lo sirve", async () => {
    const { env: e, bucket, aiCalls } = env();
    const res = await worker.fetch(new Request("https://api.test/v1/stages/1/background"), e);
    expect(res.status).toBe(200);
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(PNG);
    expect(bucket.objects.size).toBe(1);
    await worker.fetch(new Request("https://api.test/v1/stages/1/background"), e);
    expect(aiCalls()).toBe(1);
  });

  it("sus avisos no incluyen la IP, las cabeceras ni la ubicación del jugador", async () => {
    const logs: string[] = [];
    const spy = vi.spyOn(console, "log").mockImplementation((...args: unknown[]) => {
      logs.push(args.map(String).join(" "));
    });
    try {
      const { env: e } = env();
      const req = new Request("https://api.test/v1/stages/7/textures/wood", {
        headers: {
          "cf-connecting-ip": "203.0.113.77",
          "x-forwarded-for": "203.0.113.77",
          "user-agent": "okhttp/9.9.9-prueba",
          "cf-ipcountry": "ZZ",
        },
      });
      expect((await worker.fetch(req, e)).status).toBe(200);
    } finally {
      spy.mockRestore();
    }
    // Sin avisos, el test no probaría nada: la generación siempre deja alguno.
    expect(logs.length).toBeGreaterThan(0);
    for (const line of logs) {
      expect(line).not.toContain("203.0.113.77");
      expect(line).not.toContain("okhttp");
      expect(line).not.toContain("ZZ");
    }
  });

  it("revisa cada imagen nueva con el modelo de visión del mismo binding, antes de guardarla", async () => {
    const { env: e, models } = env();
    expect(reviewerFor(e).name).toBe("Llama 4 Scout (Workers AI)");
    await worker.fetch(new Request("https://api.test/v1/stages/3/background"), e);
    expect(models).toEqual([CLOUDFLARE_MODEL, REVIEW_MODEL]);
    // Ya guardada: se sirve sin generar ni revisar otra vez
    await worker.fetch(new Request("https://api.test/v1/stages/3/background"), e);
    expect(models).toHaveLength(2);
  });

  it("si la revisión rechaza la imagen, prueba otra vez con klein y no la guarda ni la sirve", async () => {
    const { env: e, bucket, models } = env({}, { ok: false, reason: "a person in the mural" });
    const res = await worker.fetch(new Request("https://api.test/v1/stages/3/background"), e);
    expect(res.status).toBe(502);
    expect(JSON.stringify(await res.json())).toContain("a person in the mural");
    expect(models).toEqual([CLOUDFLARE_MODEL, REVIEW_MODEL, CLOUDFLARE_MODEL, REVIEW_MODEL]);
    expect(bucket.objects.size).toBe(0);
  });

  it("guarda los reportes en la misma R2 y la administración los ve", async () => {
    const { env: e, bucket } = env({ ADMIN_TOKEN: "admin_test" });
    await worker.fetch(new Request("https://api.test/v1/stages/2/background"), e);
    const report = await worker.fetch(new Request("https://api.test/v1/stages/2/background/report", { method: "POST" }), e);
    expect(report.status).toBe(202);
    expect([...bucket.objects.keys()].some((k) => k.startsWith("reports/"))).toBe(true);
    const list = await worker.fetch(
      new Request("https://api.test/v1/admin/reports", { headers: { authorization: "Bearer admin_test" } }),
      e,
    );
    expect(((await list.json()) as { reports: unknown[] }).reports).toHaveLength(1);
  });

  it("toma ADMIN_TOKEN de los secretos", async () => {
    const { env: e } = env({ ADMIN_TOKEN: "admin_test" });
    const req = (token: string) =>
      new Request("https://api.test/v1/admin/stages/1/textures/metal/regenerate", {
        method: "POST",
        headers: { authorization: `Bearer ${token}` },
      });
    expect((await worker.fetch(req("admin_test"), e)).status).toBe(200);
    expect((await worker.fetch(req("otra"), e)).status).toBe(401);
    const { env: sinToken } = env();
    expect((await worker.fetch(req(""), sinToken)).status).toBe(403);
  });
});

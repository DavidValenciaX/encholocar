import { describe, expect, it } from "vitest";
import worker, { providersFor, type Env } from "../src/worker";
import { bytesToBase64 } from "../src/providers";
import { FakeBucket, PNG } from "./fakes";

/** Env del Worker con R2 en memoria y un Workers AI falso que cuenta las llamadas. */
function env(extra: Partial<Env> = {}) {
  const bucket = new FakeBucket();
  let aiCalls = 0;
  const ai = {
    run: async () => {
      aiCalls++;
      return { image: bytesToBase64(PNG) };
    },
  };
  const e = { IMAGES: bucket, AI: ai, ...extra } as unknown as Env;
  return { env: e, bucket, aiCalls: () => aiCalls };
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

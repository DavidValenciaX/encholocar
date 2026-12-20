import { describe, expect, it } from "vitest";
import { backgroundKey, Images, PROMPT_VERSION, textureKey, TEXTURE_VERSION } from "../src/images";
import { scene, texture, THEME_CYCLE } from "../src/prompts";
import { approve, FakeBucket, FakeProvider, FakeReviewer, gate, JPEG, PNG, pngWith } from "./fakes";

describe("claves en R2", () => {
  it("llevan la versión de los prompts y, las texturas, también la suya", () => {
    expect(backgroundKey(3)).toBe(`backgrounds/p${PROMPT_VERSION}/theme_3.img`);
    expect(textureKey("wood", 3)).toBe(`textures/p${PROMPT_VERSION}_t${TEXTURE_VERSION}/wood_2.img`);
  });

  it("los stages con la misma ambientación comparten fondo", () => {
    expect(backgroundKey(5 + THEME_CYCLE)).toBe(backgroundKey(5));
    expect(backgroundKey(6)).not.toBe(backgroundKey(5));
  });

  it("la madera se comparte entre stages del mismo puesto; la goma y el metal, entre todos", () => {
    expect(textureKey("wood", 13)).toBe(textureKey("wood", 3));
    expect(textureKey("wood", 4)).not.toBe(textureKey("wood", 3));
    expect(textureKey("rubber", 9)).toBe(textureKey("rubber", 1));
    expect(textureKey("metal", 9)).toBe(textureKey("metal", 1));
  });
});

describe("Images", () => {
  it("sirve la imagen guardada sin llamar a ningún modelo", async () => {
    const bucket = new FakeBucket();
    bucket.objects.set(backgroundKey(1), { bytes: JPEG, contentType: "image/jpeg" });
    const model = new FakeProvider("A", () => PNG);
    const img = await new Images(bucket, [model], approve()).background(1);
    expect(img).toEqual({ bytes: JPEG, contentType: "image/jpeg" });
    expect(model.jobs).toHaveLength(0);
  });

  it("si no existe, la genera con el prompt del stage y el boceto, y la guarda", async () => {
    const bucket = new FakeBucket();
    const model = new FakeProvider("A", () => PNG);
    const img = await new Images(bucket, [model], approve()).background(4);
    expect(img).toEqual({ bytes: PNG, contentType: "image/png" });
    expect(model.jobs[0]).toMatchObject({ prompt: scene(4), square: false });
    expect(model.jobs[0]!.sketch).not.toBeNull();
    expect(bucket.objects.get(backgroundKey(4))).toEqual({ bytes: PNG, contentType: "image/png" });
  });

  it("las texturas se generan cuadradas, sin boceto y con el prompt de su material", async () => {
    const bucket = new FakeBucket();
    const model = new FakeProvider("A", () => PNG);
    await new Images(bucket, [model], approve()).texture("rubber", 7);
    expect(model.jobs[0]).toEqual({ prompt: texture("rubber", 7), sketch: null, square: true });
    expect(bucket.objects.has(textureKey("rubber", 1))).toBe(true);
  });

  it("una imagen generada para un jugador la reciben los demás sin volver a generarla", async () => {
    const bucket = new FakeBucket();
    const model = new FakeProvider("A", () => PNG);
    await new Images(bucket, [model], approve()).texture("metal", 1);
    // Otra instancia del Worker, con la misma R2
    await new Images(bucket, [model], approve()).texture("metal", 50);
    expect(model.jobs).toHaveLength(1);
  });

  it("si la piden varios a la vez, se genera una sola vez y todos reciben la misma", async () => {
    const bucket = new FakeBucket();
    const ready = gate<Uint8Array>();
    const model = new FakeProvider("A", () => ready.promise);
    const images = new Images(bucket, [model], approve());
    const requests = [images.background(2), images.background(2), images.background(2 + THEME_CYCLE)];
    await Promise.resolve();
    ready.open(PNG);
    const results = await Promise.all(requests);
    expect(model.jobs).toHaveLength(1);
    expect(bucket.puts).toBe(1);
    results.forEach((r) => expect(r.bytes).toEqual(PNG));
  });

  it("si la generación falla, no guarda nada y la siguiente petición vuelve a intentarlo", async () => {
    const bucket = new FakeBucket();
    let fail = true;
    const model = new FakeProvider("A", () => (fail ? Promise.reject(new Error("sin saldo")) : PNG));
    const images = new Images(bucket, [model], approve());
    await expect(images.background(3)).rejects.toThrow("A: sin saldo");
    expect(bucket.objects.size).toBe(0);
    fail = false;
    expect((await images.background(3)).bytes).toEqual(PNG);
    expect(model.jobs).toHaveLength(2);
  });

  it("si R2 no puede guardar, la petición falla en vez de dar por buena una imagen perdida", async () => {
    const bucket = new FakeBucket();
    bucket.failPuts = true;
    await expect(new Images(bucket, [new FakeProvider("A", () => PNG)], approve()).background(1)).rejects.toThrow("R2 no disponible");
  });

  it("regenerar sustituye la imagen aunque ya exista", async () => {
    const bucket = new FakeBucket();
    bucket.objects.set(backgroundKey(1), { bytes: JPEG, contentType: "image/jpeg" });
    const images = new Images(bucket, [new FakeProvider("A", () => pngWith(7))], approve());
    expect((await images.regenerateBackground(1)).bytes).toEqual(pngWith(7));
    expect(bucket.objects.get(backgroundKey(1))!.bytes).toEqual(pngWith(7));
    await images.regenerateTexture("wood", 3);
    expect(bucket.objects.get(textureKey("wood", 3))!.bytes).toEqual(pngWith(7));
  });

  it("si regenerar falla, se conserva la imagen anterior", async () => {
    const bucket = new FakeBucket();
    bucket.objects.set(textureKey("metal", 1), { bytes: JPEG, contentType: "image/jpeg" });
    const images = new Images(bucket, [new FakeProvider("A", () => Promise.reject(new Error("caído")))], approve());
    await expect(images.regenerateTexture("metal", 1)).rejects.toThrow("caído");
    expect(bucket.objects.get(textureKey("metal", 1))!.bytes).toEqual(JPEG);
  });

  it("revisa cada imagen nueva con lo que se pidió; la que ya estaba guardada no se vuelve a revisar", async () => {
    const bucket = new FakeBucket();
    bucket.objects.set(backgroundKey(1), { bytes: JPEG, contentType: "image/jpeg" });
    const reviewer = new FakeReviewer();
    const images = new Images(bucket, [new FakeProvider("A", () => PNG)], reviewer);
    await images.background(1);
    await images.texture("metal", 1);
    expect(reviewer.reviewed.map((r) => r.job)).toEqual([{ prompt: texture("metal", 1), sketch: null, square: true }]);
  });

  it("una imagen que la revisión rechaza no se guarda ni se sirve", async () => {
    const bucket = new FakeBucket();
    const images = new Images(bucket, [new FakeProvider("A", () => PNG)], new FakeReviewer(() => ({ ok: false, reason: "a face" })));
    await expect(images.background(5)).rejects.toThrow("rechazada por la revisión (a face)");
    expect(bucket.objects.size).toBe(0);
  });

  it("al regenerar desde la administración también se revisa: si se rechaza, se conserva la anterior", async () => {
    const bucket = new FakeBucket();
    bucket.objects.set(backgroundKey(2), { bytes: JPEG, contentType: "image/jpeg" });
    const images = new Images(bucket, [new FakeProvider("A", () => PNG)], new FakeReviewer(() => ({ ok: false, reason: "text" })));
    await expect(images.regenerateBackground(2)).rejects.toThrow("rechazada por la revisión");
    expect(bucket.objects.get(backgroundKey(2))!.bytes).toEqual(JPEG);
  });
});

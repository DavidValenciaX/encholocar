import { describe, expect, it } from "vitest";
import { backgroundKey, textureKey } from "../src/images";
import { CURRENT_PREFIXES, imageKey, MAX_REPORTS, reportKey, Reports } from "../src/reports";
import { FakeBucket, PNG } from "./fakes";
import { THEME_CYCLE } from "../src/prompts";

/** R2 con el fondo del stage 1 y las texturas de madera y metal del stage 3 ya generados. */
function setup(day = "2026-12-20") {
  const bucket = new FakeBucket();
  for (const key of [backgroundKey(1), textureKey("wood", 3), textureKey("metal", 3)]) {
    bucket.objects.set(key, { bytes: PNG, contentType: "image/png" });
  }
  let today = day;
  const reports = new Reports(bucket, () => today);
  return { bucket, reports, setDay: (d: string) => (today = d) };
}

describe("reportes de imágenes", () => {
  it("se guardan junto a la imagen que señalan, con su versión", () => {
    expect(imageKey({ stage: 1, material: null })).toBe(backgroundKey(1));
    expect(imageKey({ stage: 3, material: "wood" })).toBe(textureKey("wood", 3));
    expect(reportKey(backgroundKey(1))).toBe(`reports/${backgroundKey(1)}.json`);
    expect(CURRENT_PREFIXES.some((p) => reportKey(backgroundKey(1)).startsWith(p))).toBe(true);
    expect(CURRENT_PREFIXES.some((p) => reportKey(textureKey("rubber", 1)).startsWith(p))).toBe(true);
  });

  it("apunta el reporte con el stage, el material, el día y cuántas veces se reportó", async () => {
    const { reports, setDay } = setup();
    expect(await reports.report({ stage: 1, material: null })).toBe(true);
    setDay("2026-12-21");
    await reports.report({ stage: 1, material: null });
    expect(await reports.list()).toEqual([
      { image: backgroundKey(1), stage: 1, material: null, count: 2, lastReported: "2026-12-21" },
    ]);
  });

  it("no guarda nada del jugador: solo la imagen, el stage, el recuento y el día", async () => {
    const { bucket, reports } = setup();
    await reports.report({ stage: 3, material: "metal" });
    const stored = JSON.parse(new TextDecoder().decode(bucket.objects.get(reportKey(textureKey("metal", 3)))!.bytes));
    expect(Object.keys(stored).sort()).toEqual(["count", "image", "lastReported", "material", "stage"]);
  });

  it("una imagen compartida se reporta una sola vez, desde cualquier stage que la use", async () => {
    const { reports } = setup();
    await reports.report({ stage: 3, material: "metal" });
    await reports.report({ stage: 40, material: "metal" });
    const [metal] = await reports.list();
    expect(metal).toMatchObject({ image: textureKey("metal", 3), stage: 40, count: 2 });
  });

  it("no apunta reportes de una imagen que no existe", async () => {
    const { bucket, reports } = setup();
    const before = bucket.objects.size;
    expect(await reports.report({ stage: 2, material: null })).toBe(false);
    expect(await reports.report({ stage: 3, material: "rubber" })).toBe(false);
    expect(bucket.objects.size).toBe(before);
  });

  it(`deja de escribir en R2 al llegar a ${MAX_REPORTS} reportes de una imagen`, async () => {
    const { bucket, reports } = setup();
    for (let i = 0; i < MAX_REPORTS + 5; i++) await reports.report({ stage: 1, material: null });
    expect(bucket.puts).toBe(MAX_REPORTS);
    expect((await reports.list())[0]!.count).toBe(MAX_REPORTS);
  });

  it("lista primero los más reportados, y solo los de las imágenes actuales", async () => {
    const { bucket, reports } = setup();
    await reports.report({ stage: 3, material: "wood" });
    await reports.report({ stage: 1, material: null });
    await reports.report({ stage: 1, material: null });
    // De una versión vieja de los prompts: ya nadie ve esa imagen
    bucket.objects.set("reports/backgrounds/p1/theme_1.img.json", { bytes: new TextEncoder().encode("{}") });
    expect((await reports.list()).map((r) => [r.image, r.count])).toEqual([
      [backgroundKey(1), 2],
      [textureKey("wood", 3), 1],
    ]);
  });

  it("lee todas las páginas de R2", async () => {
    const { bucket, reports } = setup();
    bucket.pageSize = 1;
    for (const stage of [1, 2, 4]) {
      bucket.objects.set(backgroundKey(stage), { bytes: PNG });
      await reports.report({ stage, material: null });
    }
    expect(await reports.list()).toHaveLength(3);
  });

  it("descartar olvida los reportes de esa imagen y no toca la imagen", async () => {
    const { bucket, reports } = setup();
    await reports.report({ stage: 1, material: null });
    await reports.clear({ stage: 1 + THEME_CYCLE, material: null });
    expect(await reports.list()).toEqual([]);
    expect(bucket.objects.has(backgroundKey(1))).toBe(true);
  });

  it("un reporte dañado no impide ver los demás", async () => {
    const { bucket, reports } = setup();
    await reports.report({ stage: 1, material: null });
    bucket.objects.set(reportKey(textureKey("wood", 3)), { bytes: new TextEncoder().encode("{roto") });
    expect(await reports.list()).toHaveLength(1);
  });
});

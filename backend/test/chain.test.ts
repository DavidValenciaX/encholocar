import { beforeEach, describe, expect, it } from "vitest";
import { BUSY_WAITS_MS, imageType, KEY_PLACEHOLDER, NoImageError, runChain, type Job } from "../src/chain";
import { approve, FakeProvider, FakeReviewer, JPEG, PNG, pngWith } from "./fakes";

const job: Job = { prompt: "algo", sketch: null, square: true };

describe("imageType", () => {
  it("reconoce PNG, JPEG y WebP por sus primeros bytes", () => {
    expect(imageType(PNG)).toBe("image/png");
    expect(imageType(JPEG)).toBe("image/jpeg");
    expect(imageType(new TextEncoder().encode("RIFF1234WEBPVP8 "))).toBe("image/webp");
  });

  it("no da por imagen un texto ni algo vacío", () => {
    expect(imageType(new TextEncoder().encode('{"error":"sin saldo"}'))).toBeNull();
    expect(imageType(new Uint8Array())).toBeNull();
  });
});

describe("cadena de modelos", () => {
  it("usa el primer modelo si devuelve una imagen, sin llamar a los demás", async () => {
    const first = new FakeProvider("A", () => PNG);
    const second = new FakeProvider("B", () => JPEG);
    const result = await runChain([first, second], job, approve());
    expect(result).toEqual({ bytes: PNG, contentType: "image/png", provider: "A" });
    expect(second.jobs).toHaveLength(0);
  });

  it("si un modelo falla, pasa al siguiente sin reintentar", async () => {
    const failing = new FakeProvider("A", () => Promise.reject(new Error("sin saldo")));
    const backup = new FakeProvider("B", () => JPEG);
    const result = await runChain([failing, backup], job, approve());
    expect(result.provider).toBe("B");
    expect(result.contentType).toBe("image/jpeg");
    expect(failing.jobs).toHaveLength(1);
  });

  it("si un modelo devuelve algo que no es una imagen, pasa al siguiente", async () => {
    const junk = new FakeProvider("A", () => new TextEncoder().encode("<html>"));
    const backup = new FakeProvider("B", () => PNG);
    expect((await runChain([junk, backup], job, approve())).provider).toBe("B");
  });

  it("omite los modelos sin clave o con el marcador de .env", async () => {
    const empty = new FakeProvider("A", () => PNG, "");
    const placeholder = new FakeProvider("B", () => PNG, KEY_PLACEHOLDER);
    const real = new FakeProvider("C", () => PNG);
    expect((await runChain([empty, placeholder, real], job, approve())).provider).toBe("C");
    expect([empty.jobs.length, placeholder.jobs.length]).toEqual([0, 0]);
  });

  it("si ninguno devuelve imagen, el error dice qué le pasó a cada uno", async () => {
    const a = new FakeProvider("A", () => Promise.reject(new Error("límite")));
    const b = new FakeProvider("B", () => Promise.reject(new Error("sin saldo")));
    await expect(runChain([a, b], job, approve())).rejects.toThrow(new NoImageError("A: límite; B: sin saldo"));
  });

  it("sin ningún modelo configurado, lo dice", async () => {
    await expect(runChain([new FakeProvider("A", () => PNG, "")], job, approve())).rejects.toThrow(/ningún modelo/);
  });

  it("deja en el registro por qué se salta cada modelo", async () => {
    const log: string[] = [];
    await runChain([new FakeProvider("A", () => PNG, ""), new FakeProvider("B", () => PNG)], job, approve(), (m) => log.push(m));
    expect(log).toEqual(["A: sin clave; se omite"]);
  });
});

describe("revisión de cada imagen", () => {
  it("revisa la imagen generada, con lo que se pidió, antes de darla por buena", async () => {
    const reviewer = new FakeReviewer();
    const result = await runChain([new FakeProvider("A", () => PNG)], job, reviewer);
    expect(result.provider).toBe("A");
    expect(reviewer.reviewed).toEqual([{ image: { bytes: PNG, contentType: "image/png", provider: "A" }, job }]);
  });

  it("si la revisión la rechaza, la descarta y prueba con el siguiente modelo", async () => {
    const reviewer = new FakeReviewer((image) => ({ ok: image.provider !== "A", reason: "a person" }));
    const first = new FakeProvider("A", () => pngWith(1));
    const second = new FakeProvider("B", () => pngWith(2));
    const result = await runChain([first, second], job, reviewer);
    expect(result).toMatchObject({ provider: "B", bytes: pngWith(2) });
    expect(reviewer.reviewed.map((r) => r.image.provider)).toEqual(["A", "B"]);
  });

  it("si todas se rechazan, no hay imagen y el error dice por qué", async () => {
    const reviewer = new FakeReviewer(() => ({ ok: false, reason: "text on the wall" }));
    await expect(runChain([new FakeProvider("A", () => PNG)], job, reviewer)).rejects.toThrow(
      new NoImageError("A: rechazada por la revisión (text on the wall)"),
    );
  });

  it("un modelo con reintento genera otra imagen si se rechaza la primera", async () => {
    const reviewer = new FakeReviewer((image) => ({ ok: image.bytes.at(-1) === 2, reason: "pumpkins" }));
    let n = 0;
    const first = new FakeProvider("A", () => pngWith(++n), "clave_falsa", true);
    const backup = new FakeProvider("B", () => PNG);
    const log: string[] = [];
    const result = await runChain([first, backup], job, reviewer, (m) => log.push(m));
    expect(result).toMatchObject({ provider: "A", bytes: pngWith(2) });
    expect(backup.jobs).toHaveLength(0);
    expect(log).toEqual(["A: rechazada por la revisión (pumpkins); genero otra con el mismo modelo"]);
  });

  it("solo reintenta una vez, y el error cuenta los dos rechazos y el fallo de la reserva", async () => {
    let n = 0;
    const reviewer = new FakeReviewer(() => ({ ok: false, reason: `motivo ${++n}` }));
    const first = new FakeProvider("A", () => PNG, "clave_falsa", true);
    const backup = new FakeProvider("B", () => Promise.reject(new Error("HTTP 402: Insufficient credits")));
    await expect(runChain([first, backup], job, reviewer)).rejects.toThrow(
      new NoImageError(
        "A: rechazada por la revisión (motivo 1); A: rechazada por la revisión (motivo 2); B: HTTP 402: Insufficient credits",
      ),
    );
    expect([first.jobs.length, backup.jobs.length]).toEqual([2, 1]);
  });

  it("el reintento es solo para rechazos: no si falla la petición, no llega una imagen o no se puede revisar", async () => {
    const failing = new FakeProvider("A", () => Promise.reject(new Error("límite")), "clave_falsa", true);
    const junk = new FakeProvider("B", () => new TextEncoder().encode("<html>"), "clave_falsa", true);
    const unreviewed = new FakeProvider("C", () => PNG, "clave_falsa", true);
    const reviewer = new FakeReviewer(() => Promise.reject(new Error("sin cuota")));
    await expect(runChain([failing, junk, unreviewed], job, reviewer)).rejects.toThrow(NoImageError);
    expect([failing.jobs.length, junk.jobs.length, unreviewed.jobs.length]).toEqual([1, 1, 1]);
  });

  it("si la revisión no se puede hacer, la imagen tampoco se usa", async () => {
    const reviewer = new FakeReviewer(() => Promise.reject(new Error("sin cuota")));
    const backup = new FakeProvider("B", () => JPEG);
    await expect(runChain([new FakeProvider("A", () => PNG)], job, reviewer)).rejects.toThrow(
      new NoImageError("A: no se pudo revisar (sin cuota)"),
    );
    // Con otro modelo detrás, se prueba con él, que también pasa por la revisión
    await expect(runChain([new FakeProvider("A", () => PNG), backup], job, reviewer)).rejects.toThrow(/B: no se pudo revisar/);
  });

  it("no revisa lo que no es una imagen", async () => {
    const reviewer = new FakeReviewer();
    await runChain([new FakeProvider("A", () => new TextEncoder().encode("<html>")), new FakeProvider("B", () => PNG)], job, reviewer);
    expect(reviewer.reviewed.map((r) => r.image.provider)).toEqual(["B"]);
  });

  it("deja en el registro el motivo del rechazo", async () => {
    const log: string[] = [];
    const reviewer = new FakeReviewer((image) => ({ ok: image.provider === "B", reason: "a dog" }));
    await runChain([new FakeProvider("A", () => PNG), new FakeProvider("B", () => PNG)], job, reviewer, (m) => log.push(m));
    expect(log).toEqual(["A: rechazada por la revisión (a dog); paso al siguiente modelo"]);
  });
});

describe("Workers AI saturado", () => {
  const BUSY = "3040: Capacity temporarily exceeded, please try again.";
  /** Falla con [error] las primeras [times] veces y después responde. */
  const failing = <T>(times: number, answer: T, error = BUSY) => {
    let n = 0;
    return () => (n++ < times ? Promise.reject(new Error(error)) : answer);
  };
  const waits: number[] = [];
  const sleep = async (ms: number) => void waits.push(ms);
  beforeEach(() => void (waits.length = 0));

  it("espera unos segundos y vuelve a pedir la imagen al mismo modelo", async () => {
    const model = new FakeProvider("A", failing(1, PNG));
    const backup = new FakeProvider("B", () => JPEG);
    const log: string[] = [];
    const result = await runChain([model, backup], job, approve(), (m) => log.push(m), sleep);
    expect(result.provider).toBe("A");
    expect([model.jobs.length, backup.jobs.length]).toEqual([2, 0]);
    expect(waits).toEqual([BUSY_WAITS_MS[0]]);
    expect(log).toEqual([`A: ${BUSY}; reintento en ${BUSY_WAITS_MS[0]! / 1000} s`]);
  });

  it("si sigue saturado tras todas las esperas, pasa a la reserva y lo cuenta una sola vez", async () => {
    const model = new FakeProvider("A", failing(99, PNG));
    const backup = new FakeProvider("B", () => Promise.reject(new Error("sin saldo")));
    await expect(runChain([model, backup], job, approve(), () => {}, sleep)).rejects.toThrow(
      new NoImageError(`A: ${BUSY}; B: sin saldo`),
    );
    expect(model.jobs).toHaveLength(1 + BUSY_WAITS_MS.length);
    expect(waits).toEqual(BUSY_WAITS_MS);
  });

  it("si lo saturado es la revisión, la repite sin volver a generar la imagen", async () => {
    const model = new FakeProvider("A", () => PNG);
    const reviewer = new FakeReviewer(failing(1, { ok: true, reason: "" }));
    expect((await runChain([model], job, reviewer, () => {}, sleep)).provider).toBe("A");
    expect([model.jobs.length, reviewer.reviewed.length]).toEqual([1, 2]);
    expect(waits).toEqual([BUSY_WAITS_MS[0]]);
  });

  it("no espera por otros fallos, tampoco por la cuota diaria agotada", async () => {
    const quota = "3036: you have used up your daily free allocation; limit exceeded";
    for (const error of [quota, "HTTP 402: Insufficient credits"]) {
      const model = new FakeProvider("A", failing(1, PNG, error));
      await expect(runChain([model], job, approve(), () => {}, sleep)).rejects.toThrow(error);
      expect(model.jobs).toHaveLength(1);
    }
    expect(waits).toEqual([]);
  });

  it("las esperas caben de sobra en los 150 s que aguanta la app", () => {
    // Peor caso: klein dos veces (una rechazada) y la reserva, cada una con su revisión
    expect(BUSY_WAITS_MS.reduce((a, b) => a + b, 0) * 6).toBeLessThan(60_000);
  });
});

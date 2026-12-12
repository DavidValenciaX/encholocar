import { describe, expect, it } from "vitest";
import { imageType, KEY_PLACEHOLDER, NoImageError, runChain, type Job } from "../src/chain";
import { FakeProvider, JPEG, PNG } from "./fakes";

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
    const result = await runChain([first, second], job);
    expect(result).toEqual({ bytes: PNG, contentType: "image/png", provider: "A" });
    expect(second.jobs).toHaveLength(0);
  });

  it("si un modelo falla, pasa al siguiente sin reintentar", async () => {
    const failing = new FakeProvider("A", () => Promise.reject(new Error("sin saldo")));
    const backup = new FakeProvider("B", () => JPEG);
    const result = await runChain([failing, backup], job);
    expect(result.provider).toBe("B");
    expect(result.contentType).toBe("image/jpeg");
    expect(failing.jobs).toHaveLength(1);
  });

  it("si un modelo devuelve algo que no es una imagen, pasa al siguiente", async () => {
    const junk = new FakeProvider("A", () => new TextEncoder().encode("<html>"));
    const backup = new FakeProvider("B", () => PNG);
    expect((await runChain([junk, backup], job)).provider).toBe("B");
  });

  it("omite los modelos sin clave o con el marcador de .env", async () => {
    const empty = new FakeProvider("A", () => PNG, "");
    const placeholder = new FakeProvider("B", () => PNG, KEY_PLACEHOLDER);
    const real = new FakeProvider("C", () => PNG);
    expect((await runChain([empty, placeholder, real], job)).provider).toBe("C");
    expect([empty.jobs.length, placeholder.jobs.length]).toEqual([0, 0]);
  });

  it("si ninguno devuelve imagen, lanza el último error", async () => {
    const a = new FakeProvider("A", () => Promise.reject(new Error("límite")));
    const b = new FakeProvider("B", () => Promise.reject(new Error("sin saldo")));
    await expect(runChain([a, b], job)).rejects.toThrow(new NoImageError("B: sin saldo"));
  });

  it("sin ningún modelo configurado, lo dice", async () => {
    await expect(runChain([new FakeProvider("A", () => PNG, "")], job)).rejects.toThrow(/ningún modelo/);
  });

  it("deja en el registro por qué se salta cada modelo", async () => {
    const log: string[] = [];
    await runChain([new FakeProvider("A", () => PNG, ""), new FakeProvider("B", () => PNG)], job, (m) => log.push(m));
    expect(log).toEqual(["A: sin clave; se omite"]);
  });
});

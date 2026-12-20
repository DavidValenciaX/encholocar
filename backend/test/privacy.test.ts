import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import policyKt from "../../android/app/src/main/java/io/github/davidvalenciax/encholocar/PrivacyPolicy.kt?raw";

const pagePath = new URL("../public/privacy/index.html", import.meta.url);
const page = () => readFileSync(pagePath, "utf8");

/** Las cadenas sencillas de PrivacyPolicy.kt, con sus constantes de nombre y contacto. */
const constants = new Map(
  [...policyKt.matchAll(/const val (\w+) = ("(?:\\.|[^"\\])*")/g)]
    .map((match) => [match[1]!, JSON.parse(match[2]!) as string]),
);

function constant(name: string): string {
  const value = constants.get(name);
  if (value == null) throw new Error(`Falta la constante ${name} en PrivacyPolicy.kt`);
  return value;
}

function kotlinText(expression: string): string {
  return [...expression.matchAll(/"(?:\\.|[^"\\])*"/g)]
    .map((match) => JSON.parse(match[0]) as string)
    .join("")
    .replace(/\$(\w+)/g, (_, name: string) => constant(name));
}

function normalize(text: string): string {
  return text.replace(/\s+/g, " ").trim();
}

function visibleText(html: string): string {
  return normalize(html.replace(/<[^>]*>/g, "")
    .replace(/&lt;/g, "<").replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, "&"));
}

describe("política pública de privacidad", () => {
  it("configura la página como asset estático antes del Worker y conserva el fallback de la API", () => {
    const jsonc = readFileSync(new URL("../wrangler.jsonc", import.meta.url), "utf8");
    const config = JSON.parse(jsonc.replace(/^\s*\/\/.*$/gm, ""));
    expect(config.assets).toMatchObject({
      directory: "./public",
      html_handling: "auto-trailing-slash",
      not_found_handling: "none",
      run_worker_first: false,
    });
    const assets = new URL(`${config.assets.directory}/`, new URL("../", import.meta.url));
    expect(new URL("privacy/index.html", assets)).toEqual(pagePath);
    expect(page()).toContain("<!doctype html>");
  });

  it("guarda solo los avisos propios del Worker, no el registro automático de cada petición", () => {
    const jsonc = readFileSync(new URL("../wrangler.jsonc", import.meta.url), "utf8");
    const config = JSON.parse(jsonc.replace(/^\s*\/\/.*$/gm, ""));
    // El registro automático de cada petición lleva la IP y las cabeceras del jugador; los
    // console.log del Worker, solo qué imagen se generó y con qué proveedor.
    expect(config.observability).toEqual({
      enabled: true,
      logs: { enabled: true, invocation_logs: false, persist: true },
      traces: { enabled: false },
    });
    const text = normalize(policyKt);
    expect(text).not.toContain("Cloudflare puede registrar estos datos");
  });

  it("publica HTML en español con fecha responsable y correo de contacto", () => {
    const html = page();
    expect(html).toContain('<html lang="es">');
    expect(html).toContain('<meta charset="utf-8">');
    expect(html).toContain('<meta name="viewport" content="width=device-width, initial-scale=1">');
    expect(html).toContain(`<h1>${constant("TITLE")}</h1>`);
    expect(html).toContain(constant("UPDATED"));
    expect(html).toContain(constant("RESPONSIBLE"));
    expect(html).toContain(`href="mailto:${constant("CONTACT_EMAIL")}"`);
  });

  it("cada sección tiene el mismo título y texto que la política local de Android", () => {
    const sections = [...policyKt.matchAll(
      /Section\(\s*("(?:\\.|[^"\\])*")\s*,\s*((?:"(?:\\.|[^"\\])*"\s*(?:\+\s*)?)+),\s*\)/g,
    )].map((match) => ({ title: kotlinText(match[1]!), body: kotlinText(match[2]!) }));
    // Si Kotlin cambia a otro formato, el lector debe fallar en vez de ignorar secciones.
    expect(sections.length).toBeGreaterThan(0);
    expect(sections).toHaveLength([...policyKt.matchAll(/^\s*Section\(/gm)].length);
    const htmlSections = [...page().matchAll(/<section\b[^>]*>([\s\S]*?)<\/section>/g)];
    expect(htmlSections).toHaveLength(sections.length);
    sections.forEach((section, i) => {
      const html = htmlSections[i]![1]!;
      const heading = /<h2\b[^>]*>([\s\S]*?)<\/h2>/.exec(html);
      expect(heading, `Falta el título de ${section.title}`).not.toBeNull();
      expect(visibleText(heading![1]!)).toBe(section.title);
      const paragraphs = [...html.matchAll(/<p\b[^>]*>([\s\S]*?)<\/p>/g)];
      expect(paragraphs.map((match) => visibleText(match[1]!))).toEqual(section.body.split("\n\n").map(normalize));
    });
  });

  it("se puede leer sin scripts formularios ni recursos externos", () => {
    const html = page();
    expect(html).not.toMatch(/<(script|iframe|form|img|link)\b/i);
    expect(html).not.toMatch(/\bon\w+\s*=|url\s*\(/i);
    const links = [...html.matchAll(/href="([^"]+)"/g)].map((match) => match[1]);
    expect(links.length).toBeGreaterThan(0);
    expect(links.every((href) => href === `mailto:${constant("CONTACT_EMAIL")}`)).toBe(true);
  });

  it("protege la página con cabeceras sin scripts marcos ni envío de formularios", () => {
    const headers = readFileSync(new URL("../public/_headers", import.meta.url), "utf8");
    expect(headers).toContain("/privacy/*");
    expect(headers).toContain("default-src 'none'");
    expect(headers).toContain("frame-ancestors 'none'");
    expect(headers).toContain("form-action 'none'");
    expect(headers).toContain("X-Content-Type-Options: nosniff");
    expect(headers).toContain("Referrer-Policy: no-referrer");
  });
});

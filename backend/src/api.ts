import { NoImageError } from "./chain";
import { PROMPT_VERSION, TEXTURE_VERSION, type Image, type Images } from "./images";
import { MATERIALS, type Material } from "./prompts";

/**
 * Rutas del backend:
 *
 *   GET  /health                                               estado y versiones
 *   GET  /v1/stages/{stage}/background                         fondo del stage
 *   GET  /v1/stages/{stage}/textures/{material}                textura (wood, rubber, metal)
 *   POST /v1/admin/stages/{stage}/background/regenerate        regenerar fondo   (Bearer ADMIN_TOKEN)
 *   POST /v1/admin/stages/{stage}/textures/{material}/regenerate                 (Bearer ADMIN_TOKEN)
 *
 * El cliente solo dice qué stage y qué material quiere: el prompt lo construye el servidor, así
 * que nadie puede usar este Worker para generar imágenes a su gusto. Como los fondos se repiten
 * cada `THEME_CYCLE` stages, generar todo lo que se pueda pedir tiene un coste acotado.
 */

export interface Deps {
  images: Images;
  /** Clave de las rutas de administración; vacía = administración desactivada. */
  adminToken: string;
}

/** Stage más alto que se acepta: muy por encima de lo jugable, solo para rechazar basura. */
export const MAX_STAGE = 1_000_000;

/** Las imágenes de una misma clave pueden regenerarse: caché de un día, no para siempre. */
const IMAGE_CACHE = "public, max-age=86400";

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json; charset=utf-8" } });

const image = (img: Image) =>
  new Response(img.bytes, { headers: { "content-type": img.contentType, "cache-control": IMAGE_CACHE } });

function parseStage(text: string): number | null {
  if (!/^\d{1,7}$/.test(text)) return null;
  const n = Number(text);
  return n >= 1 && n <= MAX_STAGE ? n : null;
}

const isMaterial = (m: string): m is Material => (MATERIALS as readonly string[]).includes(m);

/** Compara sin cortar en el primer carácter distinto, para no dar pistas por el tiempo. */
function sameSecret(given: string, expected: string): boolean {
  if (given.length !== expected.length) return false;
  let diff = 0;
  for (let i = 0; i < given.length; i++) diff |= given.charCodeAt(i) ^ expected.charCodeAt(i);
  return diff === 0;
}

function authorized(request: Request, adminToken: string): Response | null {
  if (!adminToken || adminToken === "PON_AQUI_TU_CLAVE") return json(403, { error: "Administración desactivada" });
  const header = request.headers.get("authorization") ?? "";
  if (!sameSecret(header, `Bearer ${adminToken}`)) return json(401, { error: "No autorizado" });
  return null;
}

async function serve(make: () => Promise<Image>): Promise<Response> {
  try {
    return image(await make());
  } catch (e) {
    if (e instanceof NoImageError) return json(502, { error: "No se pudo generar la imagen", detail: e.message });
    throw e;
  }
}

export async function handle(request: Request, deps: Deps): Promise<Response> {
  const { pathname } = new URL(request.url);
  const parts = pathname.split("/").filter(Boolean);
  const method = request.method;
  const only = (allowed: string, run: () => Promise<Response> | Response) =>
    method === allowed ? run() : json(405, { error: `Usa ${allowed}` });

  if (pathname === "/health") {
    return only("GET", () => json(200, { ok: true, promptVersion: PROMPT_VERSION, textureVersion: TEXTURE_VERSION }));
  }

  const admin = parts[0] === "v1" && parts[1] === "admin";
  const rest = admin ? parts.slice(2) : parts[0] === "v1" ? parts.slice(1) : null;
  if (!rest || rest[0] !== "stages" || rest.length < 3) return json(404, { error: "No existe" });

  const stage = parseStage(rest[1]!);
  if (stage == null) return json(400, { error: `El stage debe ser un número entre 1 y ${MAX_STAGE}` });

  // [kind, material?, "regenerate"?] tras /stages/{stage}/
  const tail = rest.slice(2);
  const regenerate = admin && tail[tail.length - 1] === "regenerate";
  const target = regenerate ? tail.slice(0, -1) : tail;
  if (admin !== regenerate) return json(404, { error: "No existe" });

  let material: Material | null = null;
  if (target.length === 1 && target[0] === "background") {
    material = null;
  } else if (target.length === 2 && target[0] === "textures") {
    if (!isMaterial(target[1]!)) return json(400, { error: `Material desconocido: usa ${MATERIALS.join(", ")}` });
    material = target[1];
  } else {
    return json(404, { error: "No existe" });
  }

  const { images } = deps;
  if (!regenerate) {
    return only("GET", () =>
      serve(() => (material ? images.texture(material, stage) : images.background(stage))),
    );
  }
  return only("POST", () => {
    const denied = authorized(request, deps.adminToken);
    if (denied) return denied;
    return serve(() => (material ? images.regenerateTexture(material, stage) : images.regenerateBackground(stage)));
  });
}

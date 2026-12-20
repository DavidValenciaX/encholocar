import { handle } from "./api";
import type { Provider } from "./chain";
import { Images, type Bucket } from "./images";
import { bflProvider, cloudflareProvider, type AiRunner } from "./providers";
import { Reports } from "./reports";
import { visionReviewer, type Reviewer, type VisionRunner } from "./review";

/** Bindings y secretos del Worker (ver wrangler.jsonc). */
export interface Env {
  AI?: Ai;
  IMAGES: R2Bucket;
  BFL_API_KEY?: string;
  ADMIN_TOKEN?: string;
}

/** Los modelos en orden de preferencia, con lo que haya configurado en [env]. */
export function providersFor(env: Env): Provider[] {
  return [cloudflareProvider(env.AI as unknown as AiRunner | undefined), bflProvider(env.BFL_API_KEY)];
}

/** El revisor de cada imagen nueva: el modelo de visión de Workers AI. Sin binding, nada se aprueba. */
export function reviewerFor(env: Env): Reviewer {
  return visionReviewer(env.AI as unknown as VisionRunner | undefined);
}

// Una por instancia del Worker: así las peticiones simultáneas de una misma imagen se juntan.
let images: Images | undefined;
let imagesEnv: Env | undefined;

function imagesFor(env: Env): Images {
  if (!images || imagesEnv !== env) {
    images = new Images(env.IMAGES as unknown as Bucket, providersFor(env), reviewerFor(env), (msg) => console.log(msg));
    imagesEnv = env;
  }
  return images;
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const reports = new Reports(env.IMAGES as unknown as Bucket);
    return handle(request, { images: imagesFor(env), reports, adminToken: env.ADMIN_TOKEN ?? "" });
  },
} satisfies ExportedHandler<Env>;

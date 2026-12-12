# Backend de Encholocar (Cloudflare Worker)

Genera con IA los fondos y las texturas del juego, los guarda en R2 y los sirve a todos los
jugadores. La app (`AiBackground.kt`) los pide aquí con `BACKEND_URL` y los guarda en su caché. Cada imagen se genera **una sola vez** para todo el mundo, y las claves de las APIs
nunca salen del servidor.

## API

| Método | Ruta | Qué hace |
| --- | --- | --- |
| GET | `/health` | Estado y versiones de los prompts |
| GET | `/v1/stages/{stage}/background` | Fondo del stage (el puesto vacío con su mural) |
| GET | `/v1/stages/{stage}/textures/{material}` | Textura: `wood`, `rubber` o `metal` |
| POST | `/v1/admin/stages/{stage}/background/regenerate` | Regenera el fondo (`Authorization: Bearer <ADMIN_TOKEN>`) |
| POST | `/v1/admin/stages/{stage}/textures/{material}/regenerate` | Regenera la textura (ídem) |

- Si la imagen está en R2, se sirve tal cual. Si no, se genera (FLUX.2 klein en Workers AI y, de
  reserva, FLUX 3 de Black Forest Labs), se guarda y se sirve. Si ningún modelo puede, `502`.
- El cliente solo elige stage y material: **el prompt lo construye el servidor**, así que nadie
  puede usar el Worker para generar otras imágenes.
- **Coste acotado.** La ambientación se repite cada 2170 stages, y los stages que la comparten
  comparten fondo; las texturas son 12. Generar todo lo que se puede pedir cuesta unos pocos
  dólares con Workers AI, pida quien pida lo que pida.
- Regenerar sustituye la imagen solo si llega la nueva; si falla, se conserva la anterior.

## Desarrollo

```powershell
cd backend
npm install
npm test            # tests (vitest, sin red ni Cloudflare)
npm run typecheck
npm run dev         # wrangler dev; Workers AI necesita `npx wrangler login`
```

Los secretos locales van en `.dev.vars` (copia `.dev.vars.example`).

## Primer despliegue (una sola vez)

1. Crea el bucket: `npx wrangler r2 bucket create encholocar-images`.
2. Pon los secretos del Worker:
   `npx wrangler secret put BFL_API_KEY` y `npx wrangler secret put ADMIN_TOKEN`.
3. En GitHub (Settings → Secrets and variables → Actions) añade `CLOUDFLARE_API_TOKEN` (permisos
   *Workers Scripts: Edit* y *Workers R2 Storage: Edit*) y `CLOUDFLARE_ACCOUNT_ID`.

Desde entonces, cada push a `main` que toque `backend/` pasa los tests y despliega
(`.github/workflows/backend.yml`).

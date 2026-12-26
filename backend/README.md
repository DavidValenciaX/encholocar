# Backend de Encholocar (Cloudflare Worker)

Genera con IA los fondos y las texturas del juego, los guarda en R2 y los sirve a todos los
jugadores. La app (`AiBackground.kt`) los pide aquí con `BACKEND_URL` y los guarda en su caché. Cada imagen se genera **una sola vez** para todo el mundo, y las claves de las APIs
nunca salen del servidor.

## API

| Método | Ruta | Qué hace |
| --- | --- | --- |
| GET | `/privacy/` | Política de privacidad pública, HTML estático |
| GET | `/health` | Estado y versiones de los prompts |
| GET | `/v1/stages/{stage}/background` | Fondo del stage (el puesto vacío con su mural) |
| GET | `/v1/stages/{stage}/textures/{material}` | Textura: `wood`, `rubber` o `metal` |
| POST | `/v1/admin/stages/{stage}/background/regenerate` | Regenera el fondo (`Authorization: Bearer <ADMIN_TOKEN>`) |
| POST | `/v1/admin/stages/{stage}/textures/{material}/regenerate` | Regenera la textura (ídem) |
| POST | `/v1/stages/{stage}/background/report` | Un jugador reporta el fondo (sin clave); `202`, o `404` si esa imagen no existe |
| POST | `/v1/stages/{stage}/textures/{material}/report` | Un jugador reporta la textura |
| GET | `/v1/admin/reports` | Imágenes reportadas, primero las de más reportes (`Bearer <ADMIN_TOKEN>`) |
| POST | `/v1/admin/stages/{stage}/background/dismiss` | Descarta los reportes del fondo (ídem) |
| POST | `/v1/admin/stages/{stage}/textures/{material}/dismiss` | Descarta los reportes de la textura (ídem) |

- Si la imagen está en R2, se sirve tal cual. Si no, se genera (FLUX.2 klein en Workers AI y, de
  reserva, FLUX 3 de Black Forest Labs), se guarda y se sirve. Si ningún modelo puede, `502`.
- El cliente solo elige stage y material: **el prompt lo construye el servidor**, así que nadie
  puede usar el Worker para generar otras imágenes.
- **Coste acotado.** La ambientación se repite cada 4270 stages, y los stages que la comparten
  comparten fondo; las texturas son 12. Generar todo lo que se puede pedir cuesta unos pocos
  dólares con Workers AI, pida quien pida lo que pida.
- Regenerar sustituye la imagen solo si llega la nueva; si falla, se conserva la anterior.
- **Ninguna imagen llega a los jugadores sin revisar.** Cada imagen nueva (también al regenerar)
  la mira un modelo de visión de Workers AI (Llama 4 Scout, `src/review.ts`) con las reglas de un
  juego para todos los públicos: nada sexual, violento, de odio o de drogas, y sin personas,
  animales ni texto. Si la rechaza, FLUX.2 klein genera otra (una sola vez) y, si tampoco vale, se
  prueba con el siguiente modelo de imagen; si no se puede revisar, la imagen tampoco se usa. El
  `detail` del `502` dice qué le pasó a cada modelo. FLUX 3 va además con `safety_tolerance: 0`, su moderación
  más estricta.
- **Reportes** (`src/reports.ts`): se guardan en R2 junto a la imagen (`reports/<clave>.json`),
  con el recuento, el stage y el día del último; nada del jugador. Como mucho 100 por imagen, para
  que reportar sin parar no escriba sin fin en R2. Un reporte no regenera nada: lo decide el
  administrador desde la pantalla de administración de la app. Regenerar la imagen borra sus
  reportes.

## Política de privacidad pública

[`public/privacy/index.html`](public/privacy/index.html) se publica junto al Worker mediante
Workers Static Assets. La URL es la del backend seguida de `/privacy/`; por ejemplo,
`https://encholocar-api.<tu-subdominio>.workers.dev/privacy/`. No necesita un proyecto de Pages ni
un dominio propio. Cloudflare sirve el HTML sin ejecutar el Worker ni llamar a los modelos o a R2.
`/privacy` redirige a `/privacy/`; las rutas de la API siguen llegando al Worker.

El texto debe coincidir con `android/app/src/main/java/io/github/davidvalenciax/encholocar/PrivacyPolicy.kt`.
`test/privacy.test.ts` compara la fecha, el contacto y cada título y párrafo con la app, además de
comprobar la configuración de assets y las cabeceras. Si modificas la política, actualiza ambas
copias; el workflow también se ejecuta al cambiar el texto de Android.

La página usa el estilo del juego, admite móviles y zoom, permite abrir el correo de contacto y
no incluye scripts, formularios ni recursos externos. `_headers` añade las cabeceras de seguridad
y permite comprobar las actualizaciones de la página sin mantener una copia antigua en el navegador.

Para publicarla se usa el despliegue habitual del backend (`npm run deploy`, o el workflow de
GitHub al subir a `main`). Una vez desplegada, comprueba que la URL responde sin iniciar sesión y
pon esa URL en el campo de política de privacidad de Play Console. La lectura dentro de la app
sigue disponible sin conexión.

Referencias: [Workers Static Assets](https://developers.cloudflare.com/workers/static-assets/)
y [requisitos de privacidad de Google Play](https://support.google.com/googleplay/android-developer/answer/10144311?hl=es).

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

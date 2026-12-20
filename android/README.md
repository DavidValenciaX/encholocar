# Encholocar

Juego de encholocamiento basado en físicas e IA. App Android nativa (Kotlin + Jetpack Compose).

## Requisitos

- **JDK 17 o superior** (probado con Temurin 21)
- **Android SDK** en `%LOCALAPPDATA%\Android\Sdk` con:
  - `platforms;android-36`, `build-tools`, `platform-tools`, `emulator`
  - `cmdline-tools;latest` (incluye `sdkmanager` y `avdmanager`)
- Aceleración de hardware para el emulador (WHPX / Windows Hypervisor Platform)

No hace falta Android Studio: el proyecto se compila con el Gradle Wrapper incluido (`gradlew.bat`) y se edita con cualquier editor.

Todo lo de este archivo se hace dentro de `android/` (el proyecto Gradle vive aquí, junto con su
`.env` y su `local.properties`). `dev.ps1` funciona también desde la raíz del repo:
`.\android\dev.ps1 <comando>`.

## Configuración inicial (una sola vez)

1. `local.properties` debe apuntar al SDK (no se sube al repositorio). Usa barras `/`:

   ```properties
   sdk.dir=C:/Users/<usuario>/AppData/Local/Android/Sdk
   ```

2. Copia `.env.example` a `.env` y pon `BACKEND_URL` (la URL del Worker de `backend/`) y, para regenerar imágenes desde la pantalla de administración, `ADMIN_TOKEN` (la misma clave que tiene el Worker; solo entra en los builds debug). La app no lleva claves de los modelos de imagen: los fondos los genera el backend una vez y los comparte entre todos los jugadores. La IA solo pinta el puesto vacío de cada nivel y una textura por material (madera, goma, metal); el agujero y los obstáculos los dibuja el juego con esas texturas, justo donde los tiene la física.
3. Acepta las licencias, instala la imagen del emulador y crea el AVD:

   ```powershell
   .\dev.ps1 setup
   ```

## Ciclo de desarrollo

```powershell
.\dev.ps1 emu     # arranca el emulador (déjalo abierto)
.\dev.ps1 run     # compila, instala y abre la app
.\dev.ps1 logs    # logcat de la app
```

### Cómo se juega

- **Estrellas.** Cada nivel da hasta tres: una por encholocar, otra por hacerlo a la primera y
  otra por cumplir el reto del nivel (entrar con pocos rebotes, o con muchos). El marcador suma
  la mejor marca de cada stage y lleva la racha de niveles resueltos a la primera.
- **Mundos.** Cada 10 stages son un mundo. La dificultad no sube siempre un poco más: después de
  cada checkpoint hay un nivel de respiro y el último de cada mundo es el jefe.
- **Elementos.** Van apareciendo de uno en uno: tablones (stage 2), tablones inclinados (6),
  clavijas (9), viento (12), rebotadores que despiden la bola con más fuerza (14) y portales, dos
  aros por los que la bola pasa de uno a otro (18). Desde el mundo 3, cada mundo estrena una
  figura geométrica que desvía la bola según la cara en la que rebote: triángulo (21), rombo
  (31), trapecio (41), romboide (51), pentágono (61), cruz (71), estrella (81), hexágono (91),
  cuña (101), flecha (111) y estrella de cuatro puntas (121). La cruz, las estrellas y la flecha
  tienen entrantes: una bola que se quede posada en uno pierde el intento. Son grandes, como un
  tablón corto; el rombo, el trapecio, el romboide y la cuña (una rampa) salen siempre derechos y
  las demás, giradas. Desde el 126 hay también figuras de goma, verdes, que despiden la bola como
  un rebotador: solo las que no tienen entrantes, y nunca con una cara casi plana arriba. Y desde
  el 136, figuras que van y vienen, de lado a lado o de arriba abajo, como las clavijas. Desde el
  146, en algunos niveles el agujero se desliza de lado a lado por un carril: hay que calcular
  cuándo lanzar. Y desde el 156, molinillos: figuras que giran sobre un eje, y la cara que sube
  al encuentro de la bola la devuelve con más fuerza.

### Modo dev: niveles sin generar imágenes

Con `DEV_MODE=true` en `.env` (es el valor por defecto de `.env.example`), los builds debug no
piden ninguna imagen al backend ni gastan saldo. Cada nivel se ve con el boceto del puesto y los elementos
en colores lisos, y abajo aparecen la dificultad medida del nivel y dos botones para saltar
de stage sin tener que ganarlo. Los intentos son infinitos: fallar no termina la partida, y un
contador indica cuántos fallos llevas en el nivel.

```powershell
.\dev.ps1 boceto   # reabre la app en modo dev, diga lo que diga .env
.\dev.ps1 ia       # reabre la app generando los fondos con IA (gasta saldo)
```

### Administración de fondos y texturas

En los builds debug hay un botón «🛠️ Admin» arriba a la derecha. Abre una pantalla para repasar
cada stage (boceto, fondo generado, dificultad medida y prompts) y las texturas de sus elementos,
y para generar o regenerar cada imagen por separado. Cada regeneración es una llamada al modelo de
imagen; si falla, se conserva la imagen anterior.

Para dejarlo fijo, cambia `DEV_MODE` en `.env` y vuelve a ejecutar `.\dev.ps1 run`.

Otros comandos:

| Comando           | Qué hace                                               |
|-------------------|--------------------------------------------------------|
| `.\dev.ps1 build` | Genera el APK debug en `app/build/outputs/apk/debug/`  |
| `.\dev.ps1 test`  | Tests unitarios con Robolectric (sin emulador)         |
| `.\dev.ps1 shots` | Capturas de pantallas Compose con Roborazzi            |

También puedes usar Gradle directamente: `.\gradlew.bat installDebug`, `.\gradlew.bat assembleRelease`, etc.

## Política de privacidad

El botón **Privacidad** está disponible en el juego, también en release y mientras se prepara el
primer nivel. Abre una pantalla local que se puede leer sin conexión; el tiro se pausa mientras
está abierta y continúa al volver. La pantalla conserva la partida y permite volver con su botón
o con Atrás.

El texto está en [`PrivacyPolicy.kt`](app/src/main/java/io/github/davidvalenciax/encholocar/PrivacyPolicy.kt), con Oscar
David Valencia como responsable y `davidvalencia0526@gmail.com` como contacto público. Si cambia
el tratamiento de datos, actualiza el texto y su fecha. Los tests de `PrivacyPolicyTest`,
`PrivacyScreenTest` y `EncholocarAppTest` cubren el contenido, la lectura, la navegación y la
conservación de la partida.

Antes de publicar en Google Play:

- Confirmar que el texto coincide con el despliegue real, especialmente los registros de
  Cloudflare, su retención y cualquier exportación de logs. El texto describe una retención de
  hasta siete días en Workers Logs; no presupone que se hayan eliminado al desinstalar la app.
- Revisar las obligaciones aplicables según los países de distribución y las edades del público,
  incluidas las bases legales del tratamiento y las garantías para transferencias internacionales.
- Publicar el mismo texto en una URL pública accesible sin iniciar sesión, enlazarla en Play
  Console y completar la sección Seguridad de los datos de acuerdo con el funcionamiento real.
  La pantalla local cubre el acceso dentro de la app; no publica una página web.

Referencias: [Datos de usuario de Google Play](https://support.google.com/googleplay/android-developer/answer/10144311?hl=es)
y [Workers Logs de Cloudflare](https://developers.cloudflare.com/workers/observability/logs/workers-logs/).

## Build de release

La firma de release lee estas variables de entorno: `KEYSTORE_PATH` (por defecto `my-upload-key.jks` en `android/`), `STORE_PASSWORD` y `KEY_PASSWORD`, con el alias `upload`.

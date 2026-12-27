# AGENTS.md

Instrucciones para cualquier agente (o persona) que modifique Encholocar, un juego Android
nativo en Kotlin + Jetpack Compose.

## Estructura del repositorio (monorepo)

| Carpeta | Qué contiene |
| --- | --- |
| `android/` | La app: proyecto Gradle completo (`app/`, `gradlew.bat`, `dev.ps1`), con su `.env`, `.env.example` y `local.properties`. |
| `backend/` | Worker de Cloudflare (TypeScript) que genera los fondos y texturas, los guarda en R2 y los comparte entre todos los jugadores. Ver la sección «Backend» al final. |

**Todas las rutas de este archivo que hablan de la app (`app/...`, `.env`, `dev.ps1`, `gradlew.bat`)
son relativas a `android/`**, y los comandos de Gradle se ejecutan dentro de esa carpeta: Gradle
busca el proyecto en la carpeta actual. `dev.ps1` entra en ella solo, así que desde la raíz basta
con `.\android\dev.ps1 <comando>`.

Un cambio que toque la app y el backend a la vez va en un solo commit, con los tests de los dos.

## Regla principal: todo cambio lleva su test

Cada **feature**, **fix** o **refactor** se entrega con su test en el mismo cambio. Sin test, el
trabajo no está terminado.

| Tipo de cambio | Qué test se exige |
| --- | --- |
| Feature | Tests del comportamiento nuevo: el caso normal, los límites y los fallos esperables. |
| Fix | Primero un test que reproduzca el bug y falle; después el arreglo que lo pone en verde. |
| Refactor | Los tests existentes deben cubrir lo que se toca. Si no lo cubren, se añaden **antes** de refactorizar, y pasan igual antes y después. |

Además:

- La suite completa pasa antes de dar el cambio por terminado. No se entrega con tests en rojo,
  desactivados (`@Ignore`) ni borrados para que pase.
- Un test que nunca puede fallar no cuenta. Si hay duda, rompe el código a propósito y comprueba
  que el test lo detecta.
- Si algo no se puede probar con tests automáticos (por ejemplo, la calidad visual de una imagen
  generada), dilo expresamente al entregar el cambio, junto con lo que se comprobó a mano.
- Si encuentras un defecto que no vas a arreglar en ese cambio, déjalo fijado con un test que
  documente el comportamiento actual (ejemplo: `los tablones solo se funden en los niveles ya
  conocidos` en `LevelManagerTest`).

## Cómo ejecutar los tests

Desde `android/`:

```powershell
.\dev.ps1 test                      # toda la suite (desde la raíz: .\android\dev.ps1 test)
.\gradlew.bat testDebugUnitTest     # lo mismo, directamente con Gradle
.\gradlew.bat testDebugUnitTest --tests "io.github.davidvalenciax.encholocar.PhysicsTest"   # una sola clase
```

Los resultados quedan en `app/build/test-results/testDebugUnitTest/` (XML) y en
`app/build/reports/tests/testDebugUnitTest/index.html`. No hace falta emulador ni dispositivo:
todos son tests locales de JVM.

En GitHub, `.github/workflows/android.yml` ejecuta la misma suite en Linux en cada push a `main`
y en cada pull request que toque `android/`, sin secretos (usa `.env.example`). Un cambio no está
terminado hasta que esa ejecución sale en verde.

Cobertura: `.\dev.ps1 cover` (o `.\gradlew.bat createDebugUnitTestCoverageReport`) ejecuta la
suite con JaCoCo y deja el informe en `app/build/reports/coverage/test/debug/` (`index.html` y
`report.xml`). Tarda casi el doble que la suite sola.

## Fotos fijas (golden master)

`GoldenMasterTest` compara el comportamiento actual con fotos guardadas en
`app/src/test/resources/golden/`: el nivel de cada stage del 1 al 160, las candidatas de
`candidate` del 1 al 200, el mundo en píxeles en tres pantallas y en varios frames, 18 tiros
simulados fotograma a fotograma en cada nivel y pantalla, la medida de dificultad, la curva y los
estrenos de cada stage, las figuras, los textos del marcador, el viento y los efectos, y los
prompts. Casi todo se guarda como huella (SHA-256 de los bits exactos), así que cambia con
cualquier decimal; al fallar, el test dice qué claves cambiaron y, en niveles, candidatas y
prompts, cómo son ahora.

Junto a ellas, `.\dev.ps1 golden` graba también los niveles precalculados que viajan en el APK
(`app/src/main/resources/encholocar_levels.txt`, ver `LevelPack`). `LevelPackTest` exige que
coincidan bit a bit con lo que calcula `levelFor` en los stages 1 a `LevelPack.STAGES` (300):
cualquier cambio del generador o de la física obliga a volver a grabarlos. Ese test calcula los
300 niveles y tarda unos 5 minutos (con varios hilos tarda más, no los repartas).

- **En un refactor no se tocan**: si alguna cambia, el refactor ha cambiado el juego.
- **Si el cambio de comportamiento es a propósito** (física, generador, textos), vuelve a
  grabarlas con `.\dev.ps1 golden` (`-Pgolden.record=true`), revisa el diff de los archivos
  (qué stages cambiaron, cuántos tiros entran) y súbelas en el mismo cambio. Subir
  `LAYOUT_VERSION` cambia todas las de niveles.

## Dónde va cada test

Todos viven en `app/src/test/java/io/github/davidvalenciax/encholocar/`, un archivo por pieza de la aplicación:

| Código | Tests | Qué cubren |
| --- | --- | --- |
| `Game.kt` → `LevelManager`, checkpoints | `LevelManagerTest` | Zonas del agujero y de cada obstáculo, orden en que aparecen las novedades, solapes, búsqueda por intensidad, disposición fija de cada stage. |
| `Difficulty.kt` | `DifficultyTest` | Medida de la dificultad, curva objetivo, ritmo de los mundos, reto de cada nivel y que cada stage sigue su objetivo. |
| `Stars.kt` | `StarsTest` | Estrellas de cada nivel, textos del reto y del mundo, total y racha de la partida. |
| `Hud.kt` | `HudTest` | Textos del marcador y los avisos (siempre «nivel», nunca «stage»), barra del mundo con checkpoints y jefe, bolitas de intentos, contador de rebotes, lista de estrellas, error del fondo sin detalles técnicos fuera de debug. |
| `HudViews.kt` | `HudViewsTest` | Barra de arriba, chips de reto, viento y estado, aviso pasajero, tarjetas de victoria y game over. Con `-Proborazzi.test.record=true` deja capturas en `app/build/outputs/roborazzi/` para revisarlas a ojo. |
| `Effects.kt` | `EffectsTest` | Chispas de celebración, estela de la bola, fuerza del indicador de viento y ráfagas. |
| `Game.kt` → `World` | `WorldTest` | Colocación del marco 9:16 en cada pantalla, escala de la física y posición de los obstáculos móviles en cada frame. |
| `Game.kt` → `Physics` | `PhysicsTest` | Gravedad, viento, rebotes en tablones, inclinados, clavijas y figuras geométricas, rebotadores, portales, obstáculos móviles, cuenta de rebotes, bola parada, agujero, tirachinas, simulación. |
| Niveles completos | `LevelReachabilityTest` | Que todos los stages se pueden ganar en varias pantallas y que los tiros terminan. |
| Todo el juego | `GoldenMasterTest` (ayudantes en `Golden.kt`) | Fotos fijas del comportamiento actual: niveles, candidatas, mundos, trayectorias, medidas, curva de dificultad, figuras, textos, viento y prompts. |
| `BackgroundPrompts.kt` | `BackgroundPromptsTest` | Prompt del puesto vacío y de cada textura, temas sin personas ni animales, combinaciones sin repetir. |
| `MainActivity.kt` → `SparkAnimation` | `SparkAnimationTest` (en `EncholocarAppTest.kt`) | Que las chispas siempre terminan apagándose. |
| Tests con Compose → `ThreadTrap` (en los tests, la usa `SnapshotNotificationsRule`) | `ThreadTrapTest` | Trampa del fallo intermitente «Detected multithreaded access to SnapshotStateObserver»: vuelca la pila del otro hilo al saltar y, con `-PthreadTrap.sample=true`, vigila qué hilos miden la pantalla fuera del principal. Lo apunta en `app/build/thread-trap.txt`. |
| `AdminScreen.kt` | `AdminScreenTest` | Pantalla de administración: repaso de stages, generar y regenerar fondos y texturas, fallos, imágenes reportadas (ir a su stage, descartar) y su botón en el juego. |
| `ImageReport.kt` | `ImageReportTest` | Textos y opciones de reportar una imagen, y las rutas del backend de cada una. |
| `ReportScreen.kt` | `ReportScreenTest` (reportar desde el juego en `EncholocarAppTest` y `EncholocarAppBackgroundTest`) | Pantalla para elegir el fondo o los materiales, volver con su botón o Atrás, letra grande y barras del sistema. |
| `PrivacyPolicy.kt`, `PrivacyScreen.kt` | `PrivacyPolicyTest`, `PrivacyScreenTest` (acceso desde el juego en `EncholocarAppTest`) | Responsable y contacto, datos y proveedores, lectura sin conexión, desplazamiento, Atrás, letra grande y conservar la partida al consultar la política. |
| `Sprites.kt` | `SpritesTest` | Material de cada elemento, textura que toca a cada stage, nombres de caché, sombra y escala del mosaico. |
| `LevelDrawing.kt` | `LevelDrawingTest` | Que cada elemento se pinta justo donde lo tiene la física, con y sin texturas. |
| `LevelLoader.kt` | `LevelLoaderTest` | Que cada stage se calcula una vez, que los que ya nadie espera dejan de calcularse y que los que trae la app se leen. |
| `LevelPack.kt` | `LevelPackTest` | Que los niveles precalculados del APK son los de `levelFor`, que se leen bit a bit igual que se escriben y que uno dañado o de otra versión se ignora. |
| `AiBackground.kt` | `AiBackgroundTest` (backend falso en `FakeWorker.kt`) | Peticiones HTTP reales al backend falso, sus errores, regenerar con `ADMIN_TOKEN`, caché, peticiones compartidas, ocultar y reportar imágenes, lista de reportes. |
| `Ads.kt` | `AdsTest` | Bloques de AdMob (de prueba en debug, los del `.env` en release), audiencia de menores y ritmo de los intersticiales. |
| `AdMob.kt` | `AdMobTest` (anuncios falsos en `FakeAds.kt`) | Configuración de cada petición (menores, clasificación G), App ID del manifiesto, permisos de publicidad quitados y `NoAds`. |
| `GameSave.kt` | `GameSaveTest` (cerrar y volver a abrir, en `MainActivityTest`) | Partida que se conserva al cerrar la app: ida y vuelta, datos dañados, nivel en el que se sigue. |
| `AndroidManifest.xml` → `allowBackup`, `res/xml/data_extraction_rules.xml` | `BackupRulesTest` | Que la app no entra en las copias de seguridad de Android ni en las transferencias entre dispositivos, como dice la política de privacidad. |
| `app/build.gradle.kts` → `applicationId`, `namespace` | `BuildIdentityTest` | Que el ID de la app es el definitivo de Google Play (no se puede cambiar tras la primera subida) y que el código vive en ese mismo paquete. |
| `MainActivity.kt` | `EncholocarAppTest` (incluye `EncholocarAppBackgroundTest` y `MainActivityTest`) | Interfaz: HUD, viento, intentos, estrellas, reto, mundo, game over, checkpoints, pasar de nivel, estado del fondo, modo dev, banner, intersticial y recompensado. |

Un archivo nuevo de código lleva su archivo de tests con el mismo nombre más `Test`.

## Convenciones

- **Lógica sin Android.** Las reglas del juego (`Game.kt`, `Difficulty.kt`, `Stars.kt`, `Effects.kt`, `Hud.kt`, `BackgroundPrompts.kt`)
  no dependen de Android y se prueban con JUnit puro, que es rápido. La
  lógica nueva va ahí siempre que se pueda; los composables solo pintan y recogen gestos.
- **Nunca se cargan anuncios de verdad en un test.** `EncholocarApp` recibe los anuncios
  (`GameAds`) y por defecto no lleva ninguno (`NoAds`); los tests le pasan `FakeAds`. Los que
  arrancan `MainActivity` cambian `adsFor` por `FakeAds` en su `@Before` y lo restauran en el
  `@After` (ver `MainActivityTest`): si no, la actividad cargaría el SDK de AdMob.
- **Nunca se llama al backend real en un test.** Generar cuesta dinero y hace el test inestable. El
  backend se simula con `FakeWorker` (un `MockWebServer` con sus mismas rutas y errores), que
  apunta `AiBackground.config` a su URL. En las clases que
  montan pantallas, la configuración la restaura `AiConfigRule` (`@get:Rule(order = 0)`, por
  fuera de la de Compose), que antes cancela lo que se esté generando: un `@After` corre con la
  pantalla aún montada, y el juego podría ponerse a adelantar el stage siguiente contra el
  backend real. En los tests sin pantalla se llama a `AiBackground.cancelPending()` y se restaura
  `AiBackground.config = AiBackground.Config()` en el `@After`.
  Al crear un `AiBackground.Config` en un test, da valor a **todos** sus campos (`backendUrl` y
  `adminToken`; vacíos si no intervienen): los que no pongas toman el valor real de `.env` y el
  test llamaría al backend de verdad.
- **Tests con Android**: Robolectric con `@RunWith(RobolectricTestRunner::class)`,
  `@Config(sdk = [36])` y `@GraphicsMode(GraphicsMode.Mode.NATIVE)`. La interfaz se prueba con
  `createComposeRule()`.
- **Toda clase de tests con Compose lleva `SnapshotNotificationsRule`** (está en
  `EncholocarAppTest.kt`): `@get:Rule val snapshots = SnapshotNotificationsRule()`. Sin ella, si
  Robolectric descarta entre dos tests el aviso de cambios de estado de Compose, la pantalla deja
  de enterarse de los tiros y los tests siguientes se cuelgan 60 s con `AppNotIdleException`, de
  forma intermitente.
- **Gestos en tests de interfaz**: usa los ayudantes `shoot`, `weakShot` y `robustWinningShot` de
  `EncholocarAppTest.kt`. El dedo debe apoyarse en la bola (`Physics.grabsBall`): si se apoya
  lejos, la app ignora el gesto. Lo que cuenta es dónde se apoya, no por dónde va después.
- **Nombres de test** en español, entre comillas invertidas, describiendo el comportamiento:
  ``fun `rebota en la pared izquierda perdiendo velocidad`()``.
- **Deterministas**: sin esperas de reloj real (`Thread.sleep`), sin aleatoriedad sin semilla y
  sin depender del orden de ejecución.

## Reglas del proyecto que los tests vigilan

- **Los elementos los pinta el juego, no la IA.** El modelo de imagen solo genera el puesto vacío
  de cada stage (`BackgroundPrompts.scene`) y una textura cuadrada por material
  (`BackgroundPrompts.texture`). El agujero, los tablones y el resto los dibuja `drawLevel`
  (`LevelDrawing.kt`) donde los tiene la física, rellenos con esas texturas. El prompt del puesto
  nunca nombra elementos del juego: si lo hace, el modelo los pinta donde quiere.
- **Texturas por material** (`Sprites.kt`): madera para tablones, inclinados, clavijas, figuras y
  el aro del agujero (una por tipo de puesto, `BOOTHS`); goma para los rebotadores y metal para los
  aros de los portales (una sola para todo el juego, teñida con el color del elemento). Se generan
  una vez y se reutilizan; si falta alguna, el elemento se pinta con su color liso.
- **`LevelManager.LAYOUT_VERSION`**: súbelo cuando cambie la disposición de niveles que ya
  existían, y actualiza los valores fijados en `LevelManagerTest`. Es también la semilla de
  `candidate`, así que subirlo cambia **todos** los niveles y puede romper tests estadísticos que
  dependen de la semilla. Los fondos ya no dependen de él: el puesto vacío sirve para cualquier
  disposición. Los niveles precalculados del APK llevan la versión con la que se grabaron: si no
  es la actual, la app no los usa y calcula todo en el móvil, así que tras subirla vuelve a
  grabarlos con `.\dev.ps1 golden`.
  - **Novedad que solo afecta a stages nuevos** (un elemento o figura que se estrena más allá de
    los stages que ya cambiaban, al final de su lista): no lo subas. Los stages anteriores salen
    idénticos y los jugadores no ven cambiar niveles que ya jugaron. Comprueba que los valores
    fijados de los stages anteriores siguen pasando sin tocarlos, y fija en `LevelManagerTest`
    los del primer stage de cada novedad.
  - Si un cambio altera aunque sea un stage ya existente (rangos del generador, física,
    dificultad, orden de `ShapeKind`), sí hay que subirlo.
- **La dificultad se mide, no se supone.** `levelFor` genera candidatas, mide qué parte de los
  tiros entra (`Difficulty.measure`) y sube o baja la intensidad hasta acercarse a
  `Difficulty.targetEase(stage)`. Para cambiar lo difícil que es el juego se toca esa curva
  (`START_EASE`, `FLOOR_EASE`, `HALF_LIFE`), no los rangos del generador. `DifficultyTest` vigila
  que cada stage quede cerca de su objetivo.
- **La dificultad va por mundos, en dientes de sierra.** Cada 10 stages son un mundo
  (`Difficulty.WORLD_SIZE`) y `Difficulty.RHYTHM` dice cuánto más fácil o difícil es cada puesto:
  respiro justo después de cada checkpoint y un jefe al final. Si cambias `CHECKPOINT_INTERVAL` o
  `WORLD_SIZE`, los respiros tienen que seguir cayendo en los stages de checkpoint.
- **Cada nivel tiene un reto medido.** La tercera estrella pide entrar con pocos o con muchos
  rebotes (`Challenge`); `Difficulty.challengeFor` elige el número midiendo qué tiros entran, para
  que el reto se pueda cumplir pero no lo cumpla cualquier tiro. Si cambias cómo se cuentan los
  rebotes (`Ball.bounces`), los retos cambian con ello.
- **Niveles sin solapes ni rincones.** `levelFor` descarta las candidatas en las que `hasOverlaps`
  detecta elementos encimados o tan juntos que la bola se quedaría encajada. Si añades un tipo de
  elemento nuevo, inclúyelo en esa comprobación, dale material en `Sprites` y píntalo en
  `drawLevel` (`LevelDrawing.kt`), con su test en `LevelDrawingTest`.
- **Figuras geométricas, con y sin entrantes.** `ShapeKind` lleva los vértices de cada una y la
  física las trata como polígonos (`Polygon`). Se estrenan una por mundo desde
  `LevelManager.FIRST_SHAPE_STAGE`, en el orden de `ShapeKind`: una figura nueva va siempre al
  final, para no mover los estrenos anteriores. La cruz, las dos estrellas y la flecha tienen
  entrantes (`concave`); las demás son convexas. En un entrante la bola toca dos lados a la vez, y `Physics.step` los
  resuelve en el mismo frame (`SHAPE_CONTACTS`) contando un solo rebote. Una bola posada en un
  entrante que mira hacia arriba se para y pierde el intento, como sobre un tablón: es un
  resultado válido, y `Difficulty.measure` ya lo cuenta. Una figura nueva con entrantes debe ser
  gruesa (entrantes poco hondos) y pasar los tests de entrantes de `PhysicsTest`, que recorren
  todas las de `ShapeKind`. Su centro (el origen de `outline`) debe quedar a más de 0,3 de
  cualquier lado: `hasOverlaps` tapa ahí un círculo de ese radio. Las únicas que giran son
  los molinillos (ver más abajo).
- **Las figuras son grandes y algunas van derechas.** Miden de `MIN_SHAPE_R` a `MAX_SHAPE_R` (de
  tres a cuatro radios de bola), como un tablón corto: más pequeñas parecen puntos y no estorban.
  Ese tamaño se multiplica por `ShapeKind.size`: ×1,25 el rombo, el trapecio y el romboide y ×1,6
  la cuña, que si no se quedan pequeños al lado de las regulares. La que gira usa
  `ShapeKind.spinSize`: la cuña, a tamaño normal, porque agrandada el círculo que barre no cabe.
  El rombo, el trapecio, el romboide y la cuña (`ShapeKind.upright`) se colocan siempre a 0°; la
  cuña es una rampa que baja hacia la derecha, más empinada de lo que el viento puede sujetar. Las
  demás, con un giro al azar de entre los múltiplos de 45° (`LevelManager.SHAPE_ANGLES`).
- **Ángulos múltiplos de 45°.** Para que el nivel se vea ordenado, todo lo que está quieto o va y
  viene queda derecho, tumbado o en diagonal: tablones horizontales, inclinados siempre a 45°
  (`SLOPE_DEG`, acortados si no caben en su fila) y figuras giradas un múltiplo de 45°; las de
  goma, solo los de `SHAPE_ANGLES` que pasan `rubberFits`. Los vaivenes van de lado a lado, de
  arriba abajo o a lo largo del inclinado. Solo los molinillos y las órbitas pasan por otros
  ángulos, porque giran.
- **Figuras de goma.** Desde `LevelManager.FIRST_RUBBER_SHAPE_STAGE` una figura puede ser de goma
  (`NShape.rubber`): despide la bola como un rebotador (`Physics.kick`, con las mismas
  constantes `BUMPER_*`) y se pinta verde con la textura de goma. Solo las que no tienen entrantes,
  y solo giradas de forma que ninguna cara que mire hacia arriba quede más plana que
  `RUBBER_MIN_TILT_DEG` (`ShapeKind.rubberFits`, `rubberAngles`): sobre una cara plana de goma la
  bola botaría sin fin, cada vez más alto. Lo de goma se sortea solo desde su estreno, y en
  `candidate` el orden de los sorteos de una figura (tamaño, sitio, giro) no se toca: así los
  stages anteriores no cambian.
- **Figuras móviles.** Desde `LevelManager.FIRST_MOVING_SHAPE_STAGE` una figura puede ir y venir
  (`NShape.sway`, de lado a lado o de arriba abajo, sin girar; en píxeles, `World.shapeMotions`).
  Solo las que no tienen entrantes, y de arriba abajo solo sin caras casi planas arriba
  (`ShapeKind.canSway`): si no, la bola iría a cuestas sin pararse y el tiro acabaría por
  tiempo. En `hasOverlaps` cuenta toda la zona que barre (sus lados en los dos extremos, la
  línea que traza cada vértice y el círculo del centro alargado), así que en ningún punto del
  recorrido aplasta la bola contra otra cosa; los lados quedan a `SIDE_MARGIN` y el centro en
  la franja `SHAPE_TOP_V`..`SHAPE_BOTTOM_V`. Como con la goma, lo de moverse se sortea solo
  desde su estreno.
- **Agujero móvil.** Desde `LevelManager.FIRST_MOVING_HOLE_STAGE` el agujero puede ir y venir de
  lado a lado (`LevelSpec.holeSway`; en píxeles, `World.holeMotion`, y `World.holeTrack` es el
  carril que se pinta debajo). La física mira si la bola entra donde está el agujero en ese frame,
  y las chispas de la celebración salen de ahí (`world.at(clock).hole`). Su aro cuenta por todo
  el recorrido en `hasOverlaps`, la clavija que lo vigila se coloca más lejos (lo que recorre) y
  mientras se mueve no hay guardianes en órbita, que giran alrededor de un centro fijo. El centro
  se queda entre `HOLE_MIN_U` y `HOLE_MAX_U` en todo el recorrido. Se sortea solo desde su
  estreno.
- **Molinillos.** Desde `LevelManager.FIRST_SPINNING_SHAPE_STAGE` una figura de madera sin
  entrantes (`ShapeKind.canSpin`) y sin vaivén puede girar sobre su centro (`NShape.spin`; en
  píxeles, `World.shapeSpins`, y `Polygon.pivot` es el eje que se pinta). La física y el dibujo
  la ven girada lo que toca en cada frame (`World.shapePoints`), y el rebote se mide respecto a
  la velocidad del punto del borde que toca (`World.shapeSurface`, `Spin.velocity`): crece con
  la distancia al eje. En `hasOverlaps` cuenta como el círculo entero que barre, de radio `r`, así
  que ninguna esquina aplasta la bola contra otra cosa. Las de entrantes no giran (la bola se
  quedaría atrapada en uno) ni las de goma. Se sortea solo desde su estreno.
- **Los obstáculos móviles van y vienen por una línea que ya ocupan.** Un tablón horizontal se
  mueve de lado a lado y uno inclinado se desliza siguiendo su inclinación (`NSway` en `NRect` y
  `NSlope`), así que su recorrido es un tablón quieto más grande (`swept()`), y eso es lo que
  mira `hasOverlaps`. Dónde está cada uno lo dice el reloj del juego (`Ball.clock`,
  `World.at(frame)`): la física y el dibujo usan el mismo frame. Como un tiro entra o no según
  cuándo se lance, `Difficulty.measure` lanza cada tiro de la rejilla en un frame distinto
  (`launchFrame`). Las clavijas sueltas y los rebotadores también se mueven, de lado a lado o de
  arriba abajo (`NSway.vertical`); su recorrido es una cápsula y, como avanzan de frente y empujan
  la bola, es `hasOverlaps` quien garantiza que a lo largo de todo él la bola cabe entre el círculo
  y cualquier otra cosa.
- **Guardianes en órbita.** La clavija que vigila el agujero, o un rebotador, puede dar vueltas a
  su alrededor (`NOrbit`; en píxeles, `Orbit`, que junto con `Sway` es un `Motion`). Como mucho uno
  por nivel, y solo si la vuelta entera cabe en la pared: lejos de los lados, por debajo de
  `ORBIT_TOP_V` y sin acercarse a nada (`hasOverlaps` la trata como un anillo). Si no cabe, el
  guardián se queda quieto; la clavija guardiana nunca lleva vaivén. Un movimiento nuevo (otra dirección, giros, otro tipo de elemento) necesita su
  propia zona barrida en `hasOverlaps` y, si no es a lo largo de una cara, comprobar que no aplasta
  la bola contra otro obstáculo o contra la pared.
- **El viento se tiene que notar, y no puede sujetar la bola.** Va de `LevelManager.MIN_WIND` a
  `MAX_WIND` (fracción de la gravedad); el más fuerte desvía un tiro directo más de diámetro y
  medio de bola. La tangente de `SLOPE_DEG` (la inclinación de los inclinados) debe superar a
  `MAX_WIND`, o el viento dejaría la bola quieta sobre ellos.
- **El marco 9:16 ocupa siempre todo el alto** (`World.of`). En una pantalla más estrecha recorta
  los lados; en una más ancha (tablet, móvil en horizontal) deja franjas a los lados. Recortar
  arriba y abajo dejaría la salida de la bola fuera de la pantalla. Las paredes son los bordes de
  lo que se ve del marco (`World.leftWall`, `rightWall`), así que una pantalla más ancha que 9:16
  se juega igual que una 9:16, que es donde `Difficulty.winnableEverywhere` mide. La actividad va
  fijada en vertical, pero Android ignora eso en pantallas grandes: el juego tiene que poder
  jugarse en cualquier proporción.
- **Rebotes contados por tipo de contacto.** `Ball.onWall` y `Ball.touching` llevan por separado
  el contacto con la pared y con los obstáculos: tocar uno justo después del otro es un rebote
  nuevo. Una pared siempre devuelve la bola hacia dentro, aunque un obstáculo la haya dejado fuera.
- **La partida sobrevive a que Android recree la actividad.** El stage, las estrellas
  (`Progress.toArray`) y lo que va del nivel (intentos, fallos, si se ganó o se perdió) se
  guardan con `rememberSaveable`. Un nivel solo vuelve a empezar al llegar a él o al reiniciarlo,
  no al recrear la actividad ni al cambiar el tamaño de la pantalla. Un estado nuevo que deba
  durar toda la partida o todo el nivel también se guarda así.
- **Y a que se cierre la app.** El stage, las estrellas y la racha se guardan además en el
  dispositivo (`GameSave`) cada vez que cambian, y al abrir se sigue ahí: tras ganar, en el nivel
  siguiente; tras un game over, en el checkpoint (`SavedGame.resumeStage`). Los intentos del nivel a
  medias no se guardan. El modo dev y el extra `stage` ni leen ni escriben la partida. Si cambia
  qué se guarda, sube la versión del texto en `SavedGame` sin perder las partidas anteriores, y
  revisa «Datos de partida y almacenamiento local» en la política.
- **La caché de imágenes nunca queda a medias.** Se escribe con `AiBackground.saveAtomically`
  (temporal y luego se mueve encima). Toda petición de imagen, también las de la administración,
  pasa por `AiBackground.shared`, para que nadie pague dos veces la misma.
- **Todo tiro termina.** Una bola parada o que lleva 15 s en el aire pierde el intento
  (`Physics.REST_FRAMES`, `MAX_SHOT_FRAMES`). `casi ningun tiro llega al limite de tiempo` vigila
  que el generador no deje rincones donde la bola se quede botando.
- **Modo dev.** Con `DEV_MODE=true` en `.env` (o el extra `--ez dev true`), los builds debug no
  generan fondos ni texturas: muestran el boceto del puesto con los elementos en colores lisos, y
  los intentos son infinitos. Úsalo mientras cambias niveles o física; al terminar, sube
  `LAYOUT_VERSION` si cambiaron stages que ya existían.
- **Administración.** En builds debug el juego lleva el botón «🛠️ Admin», que abre `AdminScreen`:
  cada stage con su boceto, su fondo y sus texturas, y un botón para generar o regenerar cada
  imagen. «Generar» pide al backend la imagen compartida; «Regenerar» le pide una nueva
  (`/v1/admin/...`, con `ADMIN_TOKEN`, que solo existe en builds debug: en release vale ""). Solo
  gasta cuota cuando se pulsa, también en modo dev, y la imagen anterior se conserva si la nueva
  falla. Una imagen nueva del juego (otro material,
  otro tipo de asset) debe poder verse y regenerarse ahí.
- **`levelFor` nunca en el hilo principal.** Calcular un nivel puede tardar segundos en un móvil
  y Android da la app por colgada. La interfaz usa `LevelManager.cached` (no calcula) y pide los
  niveles con `loadLevelInBackground`; mientras llega uno se sigue viendo el anterior.
  `LevelLoader` abandona el cálculo de un stage que ya nadie espera en cuanto se pide otro, para
  que saltar muchos stages seguidos no deje la CPU ocupada y el juego perdiendo frames. La caché
  de `levelFor` calcula fuera del mapa y guarda después (`putIfAbsent`). Con `computeIfAbsent`, un
  cálculo de segundos bloquearía a quien pidiera otro stage de la misma casilla.
- **Los primeros niveles vienen calculados.** `LevelLoader` lee los stages 1 a `LevelPack.STAGES`
  del archivo que trae el APK (`LevelPack.bundled`) y solo calcula en el móvil los que pasan de
  ahí. `levelFor` no lo mira nunca: sigue calculando de verdad, para que las fotos fijas y
  `LevelPackTest` detecten cualquier cambio del generador. El formato es texto, un elemento por
  línea (su diff dice qué stages cambiaron); un tipo de elemento o un campo nuevo de `LevelSpec`
  necesita su línea en `LevelPack.encode`/`decode` y su caso en el test de ida y vuelta.
- **Los stages siguientes se adelantan.** Mientras se juega un stage ya se calcula el nivel del
  siguiente y, desde que se entra en él, se piden a la vez el fondo y las texturas de los
  `AiBackground.PREPARE_AHEAD` (3) siguientes (`AiBackground.prepareAhead`), sin esperar a los del
  actual ni a calcular esos niveles: las imágenes solo dependen del número de stage. Cada imagen se pide una sola vez aunque la quieran a la vez el
  adelanto y el juego: quien llega después espera la misma petición (`AiBackground.background`,
  `generateTextures`). Esas peticiones siguen aunque se deje de esperarlas, porque ya se están
  pagando. En modo dev no se adelanta nada.
- **`AiBackground.PROMPT_VERSION`**: súbelo siempre que cambien los prompts (del puesto o de las
  texturas) o el boceto del puesto, para que los fondos y texturas viejos no se reutilicen. Si solo cambian
  las texturas, basta con subir `AiBackground.TEXTURE_VERSION`, que no descarta los fondos.
  Las dos se suben también en `backend/src/images.ts` (lo exige `parity.test.ts`), y los prompts
  nuevos se copian a `backend/src/prompts.ts`.
- **Listas de temas** (`BOOTHS`, `MURALS`, `LIGHTS`): sus tamaños deben ser coprimos entre sí para
  que las combinaciones no se repitan pronto. Los murales tienen un único motivo y no incluyen
  personas ni animales.
- **Para todas las edades, también niños.** El juego se publica para todos los públicos (política
  de Familias de Google Play). Ningún puesto, mural, luz ni madera nombra nada que dé miedo, ni
  siquiera de Halloween, ni calabazas (la revisión las rechaza) (`BackgroundPromptsTest` y `prompts.test.ts` lo vigilan), y la revisión de
  imágenes (`review.ts`) rechaza todo lo que pueda asustar a un niño pequeño. La política de
  privacidad tiene su sección «Niños y menores de edad»: un SDK, un permiso o un dato nuevo que
  recoja algo del jugador obliga a revisarla. Los anuncios van con AdMob (certificado para Familias)
  y con el trato de menor en cada petición (ver «Anuncios»).
- **Todo stage debe poder ganarse.** Cualquier cambio en niveles o física tiene que seguir pasando
  `LevelReachabilityTest`.

- **Reportar imágenes** (lo exige la política de contenido generado por IA de Google Play). El
  menú de la esquina lleva «🚩 Reportar imagen» con un nivel en pantalla y fuera del modo dev. El
  jugador elige el fondo o los materiales (`ImageReport`); `AiBackground.hideReported` la oculta
  al momento en su dispositivo (un marcador `.hidden` junto al archivo de caché: el fondo pasa a
  ser el boceto y las texturas, color liso, y no se vuelven a descargar) y `sendReport` avisa al
  backend sin ningún dato del jugador. Regenerar la imagen desde la administración la vuelve a
  mostrar. Una imagen nueva del juego debe poder reportarse.
- **Ninguna imagen sin revisar.** El backend revisa cada imagen nueva con un modelo de visión
  antes de guardarla (ver «Backend»). Si cambias qué se pinta (otro tipo de asset, otros temas),
  revisa también las reglas de `backend/src/review.ts`.
- **Nada tapa el agujero.** Arriba solo va la barra (`TopBar`); el reto, el viento y los avisos de
  estado van abajo a la izquierda, por debajo del mostrador y sin llegar a la bola. El test `el
  marcador no tapa el agujero ni los obstaculos en ningun nivel` los mide en pantalla y los compara
  con los 300 niveles que trae la app: un aviso nuevo que se quede fijo va en esa misma columna.
- **Interfaz del juego.** El marcador y los avisos se pintan con las piezas de `HudViews.kt` y
  los colores de `GameColors`; sus textos salen de `Hud`. Al jugador se le habla de «nivel» (en el
  código sigue siendo `stage`), sin Toasts (los avisos pasajeros van en `GameBanner`) y sin
  detalles internos de la IA: solo «Pintando el puesto…» mientras se genera y un error amable si
  falla; el mensaje técnico, solo en builds debug.

- **Anuncios** (`Ads.kt`, `AdMob.kt`). Tres formatos de AdMob: un banner fijo arriba (lejos del
  tirachinas, que está abajo, para que no se pulse sin querer), un intersticial al pasar de nivel
  y un recompensado opcional en la tarjeta de game over que devuelve los intentos del nivel, una
  vez por nivel (`Hud.CONTINUE_WITH_AD`).
  - **Para menores en cada petición.** `AdMobSdk.requestConfiguration` marca todas como dirigidas
    a menores y por debajo de la edad de consentimiento, con clasificación máxima G
    (`Ads.AUDIENCE`): sin anuncios personalizados ni formulario de consentimiento. El manifiesto
    quita el permiso `AD_ID` y los de las APIs de publicidad de Android que añade el SDK.
  - **Ritmo.** Ningún intersticial antes del stage `FIRST_INTERSTITIAL_STAGE`; después, como mucho
    uno cada `INTERSTITIAL_EVERY` niveles y `INTERSTITIAL_GAP_MS` (`Ads.Pacing`, que se guarda con
    la actividad). Ver un recompensado también cuenta como anuncio visto.
  - **El banner reserva su franja** aunque no cargue, para que el nivel no se mueva; el nivel
    ocupa el resto de la pantalla. Mientras la política, reportar o la administración tapan el
    juego, la franja se queda vacía: un anuncio oculto que sigue contando impresiones va contra las
    normas de AdMob.
  - **IDs.** Los builds debug usan siempre los bloques de prueba de Google (`Ads.TEST_UNITS`;
    pulsar anuncios reales propios está prohibido). En release, `ADMOB_*` del `.env`; uno que no
    tenga forma de ID de AdMob apaga su formato. El App ID va en el manifiesto con
    `manifestPlaceholders` (`app/build.gradle.kts`). En modo dev no hay anuncios.
  - **Versión del SDK.** `play-services-ads` 25.6.0 o posterior está compilado con Kotlin 2.4:
    para subirlo hay que subir antes `kotlin` en `gradle/libs.versions.toml`.
  - Cambiar qué datos recibe Google, los formatos o la audiencia obliga a revisar la sección
    «Anuncios» de la política de privacidad.

## Backend (`backend/`)

Worker de Cloudflare en TypeScript. Las mismas reglas de tests que la app: todo cambio lleva su
test, y la suite (`npm test`, más `npm run typecheck`) pasa antes de darlo por terminado. En
GitHub lo ejecuta `.github/workflows/backend.yml`, que además despliega al hacer push a `main`.

| Código (`backend/src/`) | Tests (`backend/test/`) | Qué cubren |
| --- | --- | --- |
| `prompts.ts` | `prompts.test.ts`, `parity.test.ts` | Temas, ciclo de ambientación, texturas por material; paridad con la app. |
| `sketch.ts`, `png.ts` | `sketch.test.ts` | Boceto del puesto y PNG válido (se decodifica y se comprueba cada CRC). |
| `chain.ts` | `chain.test.ts` | Orden de modelos, claves vacías, reserva, respuestas que no son imagen, revisión de cada imagen, reintento tras un rechazo o con Workers AI saturado, error con el fallo de cada modelo. |
| `review.ts` | `review.test.ts` | Reglas de la revisión, petición al modelo de visión, lectura del veredicto, fallos. |
| `reports.ts` | `reports.test.ts` | Reportes en R2: recuento, límite por imagen, imágenes que no existen, lista y descartar. |
| `providers.ts` | `providers.test.ts` | Formulario de Workers AI y API asíncrona de BFL, con dobles. |
| `images.ts` | `images.test.ts` | Claves de R2, servir lo guardado, generar una vez, regenerar sin perder la anterior. |
| `api.ts` | `api.test.ts` | Rutas, validación, códigos de error, autorización de la administración, reportes. |
| `worker.ts` | `worker.test.ts` | Bindings y secretos del entorno. |
| `public/privacy/index.html`, `public/_headers`, `wrangler.jsonc` | `privacy.test.ts` | Política pública, paridad del texto con `PrivacyPolicy.kt`, HTML sin recursos externos, cabeceras y entrega como asset estático sin ejecutar el Worker. |

- **Sin red en los tests.** R2, Workers AI y BFL se sustituyen por dobles en memoria
  (`test/fakes.ts`); el `fetch` y la espera de BFL se inyectan. Nunca se llama a Cloudflare ni a BFL.
- **Los prompts viven en los dos lados y deben coincidir.** `prompts.ts` y el boceto (`sketch.ts`)
  copian `BackgroundPrompts.kt` y `AiBackground.boothSketch`. `parity.test.ts` lee las fotos fijas
  de la app (`golden/prompts.txt`), `AiBackground.kt` y `Game.kt`, y exige los mismos prompts de
  los stages 1 a 300, las mismas `PROMPT_VERSION` / `TEXTURE_VERSION` y el mismo `COUNTER_V`. Si
  cambias un prompt en Kotlin, cámbialo también en `prompts.ts` en el mismo commit.
- **El cliente no elige el prompt.** Las rutas solo aceptan stage y material; el servidor
  construye el texto. Así nadie usa el Worker para generar otras imágenes.
- **Coste acotado.** Los fondos se guardan por ambientación (`themeStage`, que se repite cada
  `THEME_CYCLE` = 4270 stages) y las texturas por material y puesto: hay un número finito de
  imágenes posibles. Una ruta nueva que genere imágenes debe conservar esa propiedad.
- **Cada imagen se genera una vez.** Las peticiones simultáneas de una misma imagen se juntan
  dentro de una instancia del Worker (`Images.shared`); entre instancias distintas puede colarse
  una generación de más, que es un coste aceptado.
- **Ninguna imagen llega a los jugadores sin revisar.** `runChain` pasa cada imagen por el
  revisor (`review.ts`, Llama 4 Scout en Workers AI) antes de darla por buena: si la rechaza o no
  puede revisarla, se descarta y se prueba con el siguiente modelo. Con klein, que es barato, un
  rechazo se reintenta antes una sola vez (`Provider.retryRejected`). Si Workers AI está saturado
  (error 3040, al generar o al revisar), se espera y se repite (`BUSY_WAITS_MS`); la cuota diaria
  agotada (3036) no se reintenta. Si ninguno puede, el error
  del `502` lleva el fallo de todos los modelos, en orden. `Images` lo recibe como
  parámetro obligatorio, así que no hay forma de generar sin revisar. BFL va con
  `safety_tolerance: 0`.
- **Un reporte nunca genera.** Las rutas de reporte solo apuntan en R2 (como mucho
  `MAX_REPORTS` por imagen); regenerar o descartar es cosa de la administración.
- **La administración pide `ADMIN_TOKEN`.** Sin ese secreto, las rutas `/v1/admin/...` responden
  403.

## Secretos

- Las claves del backend son secretos del Worker (`npx wrangler secret put`) y, en local,
  `backend/.dev.vars` (ignorado por git). Las de despliegue son secretos de GitHub Actions.
- Las claves están en `.env` (ignorado por git). No las imprimas, no las copies a tests, logs ni
  mensajes de commit, y no subas `.env`. `.env.example` solo lleva marcadores.
- Los tests usan claves falsas (`"admin_test"`) o vacías.
- **La app no lleva claves de los modelos.** Las genera el backend. `app/build.gradle.kts` ignora
  `CLOUDFLARE_*` y `BFL_API_KEY` aunque sigan en un `.env` antiguo, y `ADMIN_TOKEN` solo entra en
  los builds debug.

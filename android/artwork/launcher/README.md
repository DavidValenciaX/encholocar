# Icono de Encholocar

Emblema propio: la bola dorada del juego entrando en un agujero con aro de madera,
sobre el azul oscuro `#17212B` de las tarjetas del juego.

- `foreground.png`: original transparente generado con la herramienta integrada
  de imágenes de Codex, sin imágenes de referencia.
- `play-store-icon.png`: imagen de 512 × 512 para la ficha de Google Play,
  con fondo opaco y sin esquinas recortadas.
- `../../app/src/main/res/drawable-xxxhdpi/encholocar_icon_art.png`: capa de
  primer plano de 432 × 432 (108 dp), con margen transparente para las máscaras
  de los lanzadores.
- Los recursos `ic_launcher` y `ic_launcher_round` incluyen la versión adaptativa,
  la silueta monocroma y las imágenes de las cinco densidades para Android 7.

La adaptación de tamaños y los fondos se prepararon con ImageMagick a partir del
original, conservando su transparencia. El centro del emblema queda dentro del
círculo seguro de 66 dp. La versión monocroma es un vector con el interior del
agujero transparente para que conserve su forma al teñirse.

Referencias: [iconos adaptativos](https://developer.android.com/develop/ui/views/launch/icon_design_adaptive)
y [especificaciones de Google Play](https://developer.android.com/distribute/google-play/resources/icon-design-specifications).

## Prompt de generación

```text
Use case: logo-brand.
Asset type: original Android game launcher foreground for Encholocar, a carnival ball physics puzzle.
Primary request: Create one polished, memorable emblem of a shiny golden-yellow ball about to drop into a circular dark hole with a thick carved wooden rim. The simple visual idea is a ball entering a hole.
Subject: one large circular honey-colored wood rim seen nearly front-on with only a slight dimensional bevel, a deep charcoal hole, and one smaller golden-yellow sphere overlapping the upper-right rim and partly overlapping the hole. A short curved golden motion stroke behind the sphere suggests a satisfying bouncing shot. Keep the ball clearly visible and the dark hole easy to read.
Style/medium: premium casual mobile game illustration, sculpted toy-like forms, restrained dimensional shading, crisp silhouette, bold simple shapes, subtle wood grain, strong clarity at 48 pixels.
Composition/framing: a SINGLE compact centered emblem on a square transparent canvas. All artwork including the motion stroke must remain in a centered circular region with diameter 85% of the canvas, with clean empty transparent margin around it. The rim is the dominant shape and the whole group feels balanced.
Lighting/mood: warm soft upper-left lighting, playful and tactile.
Color palette: honey brown wood, golden yellow ball and motion stroke, charcoal hole, matching a game with dark navy #17212B interface and golden #F5C542 accents. The navy background will be added in Android; do not paint any background.
Text: none.
Constraints: genuinely transparent alpha background everywhere outside the emblem; the hole interior is dark opaque charcoal, not transparent. No icon container, no rounded-square tile, no border around the entire canvas, no environmental scenery, no cast shadow outside the emblem, no people, no animals, no faces, no robots, no Android mascot or other existing brands, no letters, no watermark. Deliver only the emblem, no presentation sheet or mockup.
```

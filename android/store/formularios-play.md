# Respuestas para Play Console

Respuestas propuestas para «Contenido de la aplicación» y la ficha, según lo que hace la versión
1.0 (diciembre de 2026). Play Console cambia a menudo el orden y la redacción de las preguntas: si
una no coincide, responde por el hecho que se describe aquí. Si cambian los datos, los anuncios o el
público, revisa este archivo junto con la política de privacidad.

## Crear la aplicación

| Campo | Respuesta |
| --- | --- |
| Nombre | El de `es-419/title.txt` |
| Idioma predeterminado | Español (Latinoamérica), es-419 |
| Aplicación o juego | Juego |
| Gratis o de pago | Gratis (una app gratuita no puede pasar después a ser de pago) |
| Categoría | Casual |
| Correo de contacto | El de la política de privacidad |

## Contenido de la aplicación

| Sección | Respuesta | Por qué |
| --- | --- | --- |
| Política de privacidad | `BACKEND_URL` seguida de `/privacy/` | Página pública, sin iniciar sesión |
| Acceso a la aplicación | Todo está disponible sin acceso especial | No hay cuentas; la administración no existe en release |
| Anuncios | Sí, contiene anuncios | Banner, intersticial y recompensado de AdMob |
| ID de publicidad | No lo usa | El manifiesto quita el permiso `AD_ID` |
| App gubernamental, financiera, de salud o de noticias | No / ninguna función | Es un juego |

## Público objetivo

- **Edades:** 6-8, 9-12, 13-15, 16-17 y 18 o más. No marques «5 años o menos»: hay que leer y
  apuntar con precisión, y no está diseñado para esa edad.
- **¿Hay una pantalla neutral de edad?** No. No distinguimos edades: todos reciben el trato de menor.
- **SDK de anuncios:** solo Google AdMob, con todas las peticiones dirigidas a menores, por debajo de
  la edad de consentimiento y con clasificación máxima G (`Ads.AUDIENCE`).
- **Programa «Aprobado por profesores»:** opcional; se puede dejar para más adelante.

Incluir a niños obliga a cumplir la política de Familias.

## Clasificación de contenido (IARC)

Categoría: **juego**.

| Tema | Respuesta |
| --- | --- |
| Violencia, sangre o miedo | No |
| Sexo o desnudez | No |
| Lenguaje ofensivo | No |
| Drogas, alcohol o tabaco | No |
| Apuestas, reales o simuladas | No. La ambientación es de feria, pero solo se ganan estrellas: no hay apuestas, premios ni azar pagado |
| Los usuarios interactúan o comparten contenido | No |
| Comparte la ubicación con otros usuarios | No |
| Compras digitales | No |
| Contenido generado con IA (si lo pregunta) | Sí: fondos y texturas. El jugador no escribe ningún prompt, cada imagen se revisa antes de guardarse y se puede reportar |

## Seguridad de los datos

Preguntas generales:

| Pregunta | Respuesta |
| --- | --- |
| ¿Recopila o comparte datos? | Sí (por el SDK de anuncios) |
| ¿Se cifran todos en tránsito? | Sí |
| ¿Se pueden crear cuentas? | No |
| ¿Se puede pedir que se borren los datos? | No. No guardamos datos que identifiquen al jugador, y no podemos borrar los que trata Google para los anuncios |
| ¿Compromiso con la política de Familias? | Sí |

Tipos de datos que hay que marcar. Todos son **recopilados y compartidos**, **obligatorios** (el
jugador no puede desactivarlos) y **no efímeros**, con estos fines: **publicidad o marketing**,
**analíticas** y **prevención del fraude, seguridad y cumplimiento**.

| Tipo | De dónde sale |
| --- | --- |
| Ubicación aproximada | AdMob puede deducirla de la dirección IP. La app no pide permiso de ubicación |
| Interacciones con la app | Aperturas, toques y vídeos vistos, según AdMob |
| Registros de fallos | Los del SDK de AdMob |
| Diagnóstico | Rendimiento de la app y del SDK, según AdMob |
| ID de dispositivo o de otro tipo | El SDK declara el «app set ID». El de publicidad no: quitamos el permiso |

No marques nada más: ni nombre, ni correo, ni fotos, ni contactos.

**Nuestro servidor.** Para descargar un decorado recibe la IP, el nivel y el tipo de imagen. No
guarda la IP ni deduce la ubicación, y Cloudflare actúa como proveedor de servicio. Los reportes son
un contador por imagen, sin nada del jugador. Por eso no añade ningún tipo de dato a la tabla.

Fuentes: [datos que declara AdMob](https://developers.google.com/admob/android/privacy/play-data-disclosure),
[sección Seguridad de los datos](https://support.google.com/googleplay/android-developer/answer/10787469),
[política de Familias](https://support.google.com/googleplay/android-developer/answer/9893335),
[público objetivo](https://support.google.com/googleplay/android-developer/answer/9867159).

## Material gráfico

| Pieza | Requisito | Estado |
| --- | --- | --- |
| Icono | PNG de 512×512 | Hecho: `es-419/images/icon.png` |
| Gráfico destacado | PNG sin transparencia o JPEG, 1024×500 | Hecho: `es-419/images/featureGraphic.png` |
| Capturas de móvil | De 2 a 8; mejor 4 o más de 1080×1920 | Hecho: 8 de 1080×1920 en `es-419/images/phoneScreenshots/` |
| Capturas de tablet | 4 recomendadas, 9:16 o 16:9, lados desde 1080 px | Hecho: 8 de 1440×2560 en `es-419/images/tenInchScreenshots/`; las mismas sirven para 7" y 10" |

Sin «gratis», «el mejor», «n.º 1» ni «descarga ya» en las imágenes.

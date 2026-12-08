package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pruebas de extremo a extremo de [AiBackground.generate] contra un servidor HTTP falso que hace
 * de FLUX 3 y de Gemini. Ejecutan el código real (peticiones, sondeo de FLUX, decodificación,
 * comprobación del agujero y caché) y provocan los fallos que no se pueden forzar con las APIs
 * de verdad: errores HTTP, tareas fallidas e imágenes con el agujero fuera de sitio.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // BitmapFactory y Canvas reales
@Config(sdk = [36])
class AiBackgroundFallbackTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val level = LevelManager.levelFor(4)
    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()

    // Comportamiento del servidor falso; cada test cambia lo que necesita
    private var fluxSubmit: () -> MockResponse = { json("""{"id": "t1", "polling_url": "${server.url("/poll")}"}""") }
    private val fluxPolls = ArrayDeque<String>()
    private val fluxImages = ArrayDeque<ByteArray>()
    private var gemini: () -> MockResponse = { geminiImage(goodImage()) }
    private var sample: () -> MockResponse = { MockResponse().setBody(Buffer().write(fluxImages.removeFirst())) }

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun geminiImage(png: ByteArray) = json(
        """{"candidates": [{"content": {"parts": [{"inlineData": {"mimeType": "image/png", "data": """ +
            """"${Base64.getEncoder().encodeToString(png)}"}}]}}]}"""
    )

    /** Imagen 9:16 gris con un disco negro del tamaño del agujero, desplazado [du] en horizontal. */
    private fun image(du: Float): ByteArray {
        val w = 180
        val h = 320
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.GRAY)
        canvas.drawCircle((level.holeU + du) * w, level.holeV * h, level.holeR * w, Paint().apply { color = Color.BLACK })
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun goodImage() = image(0f)
    private fun misplacedImage() = image(-0.3f)

    private fun count(path: String) = requests.count { it.path == path }

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.path) {
                    "/v1/flux-3-image" -> fluxSubmit()
                    "/poll" -> json(fluxPolls.removeFirstOrNull() ?: """{"status": "Pending"}""")
                    "/sample" -> sample()
                    "/gemini" -> gemini()
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        AiBackground.config = AiBackground.Config(
            bflUrl = server.url("/v1").toString(),
            geminiUrl = server.url("/gemini").toString(),
            bflKey = "bfl_test",
            geminiKey = "gemini_test",
            pollIntervalMs = 5,
            pollTimeoutMs = 5_000,
        )
    }

    @After
    fun tearDown() {
        AiBackground.config = AiBackground.Config()
        AiBackground.debugSkipProviders = 0
        server.shutdown()
    }

    private fun ready() = """{"status": "Ready", "result": {"sample": "${server.url("/sample")}"}}"""

    private fun generate() = runBlocking { AiBackground.generate(context, level) }
    private fun cached() = runBlocking { AiBackground.loadCached(context, level.stage) }

    @Test
    fun `FLUX 3 funciona - envia boceto y cajas, sondea hasta Ready y no llama a Gemini`() {
        fluxPolls += listOf("""{"status": "Pending"}""", """{"status": "Generating"}""", ready())
        fluxImages += goodImage()

        assertNotNull(generate())

        assertEquals(1, count("/v1/flux-3-image"))
        assertEquals(3, count("/poll"))
        assertEquals(0, count("/gemini"))
        assertNotNull("el fondo queda en caché", cached())

        val submit = requests.first { it.path == "/v1/flux-3-image" }
        assertEquals("bfl_test", submit.getHeader("x-key"))
        val body = JSONObject(submit.body.readUtf8())
        assertEquals("9:16", body.getString("aspect_ratio"))
        assertEquals("el boceto va como imagen de referencia", 1, body.getJSONArray("images").length())
        assertEquals(BackgroundPrompts.flux(level), body.getString("prompt"))
        assertNull("la clave no debe enviarse a la URL de la imagen",
            requests.first { it.path == "/sample" }.getHeader("x-key"))
    }

    @Test
    fun `si FLUX 3 responde con error HTTP se usa Gemini`() {
        fluxSubmit = { json("""{"detail": "Insufficient credits"}""", code = 402) }

        assertNotNull(generate())

        assertEquals("no reintenta un fallo de API", 1, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
        assertNotNull(cached())

        val body = JSONObject(requests.first { it.path == "/gemini" }.body.readUtf8())
        val parts = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertTrue("Gemini recibe el boceto", parts.getJSONObject(0).has("inlineData"))
        assertEquals(BackgroundPrompts.gemini(level), parts.getJSONObject(1).getString("text"))
    }

    @Test
    fun `si la tarea de FLUX 3 falla durante el sondeo se usa Gemini`() {
        fluxPolls += listOf("""{"status": "Pending"}""", """{"status": "Error", "details": {"reason": "x"}}""")

        assertNotNull(generate())

        assertEquals(1, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si FLUX 3 modera el contenido se usa Gemini`() {
        fluxPolls += """{"status": "Content Moderated"}"""

        assertNotNull(generate())

        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si FLUX 3 pone el agujero fuera de sitio reintenta una vez y luego usa Gemini`() {
        fluxPolls += listOf(ready(), ready())
        fluxImages += listOf(misplacedImage(), misplacedImage())

        assertNotNull(generate())

        assertEquals("2 intentos de FLUX 3", 2, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si el segundo intento de FLUX 3 acierta no se llama a Gemini`() {
        fluxPolls += listOf(ready(), ready())
        fluxImages += listOf(misplacedImage(), goodImage())

        assertNotNull(generate())

        assertEquals(2, count("/v1/flux-3-image"))
        assertEquals(0, count("/gemini"))
    }

    @Test
    fun `si FLUX 3 y Gemini fallan se lanza el error y no se guarda nada en cache`() {
        fluxSubmit = { json("""{"detail": "Rate limit"}""", code = 429) }
        gemini = { json("""{"error": {"message": "API key not valid"}}""", code = 401) }

        try {
            generate()
            fail("debía lanzar excepción")
        } catch (e: IllegalStateException) {
            assertTrue(e.message, e.message!!.contains("HTTP 401") && e.message!!.contains("API key not valid"))
        }
        assertNull(cached())
    }

    @Test
    fun `sin clave de BFL se usa Gemini directamente`() {
        AiBackground.config = AiBackground.config.copy(bflKey = GenerationChain.KEY_PLACEHOLDER)

        assertNotNull(generate())

        assertEquals(0, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si FLUX 3 no termina a tiempo se usa Gemini`() {
        // El servidor responde "Pending" indefinidamente
        AiBackground.config = AiBackground.config.copy(pollIntervalMs = 5, pollTimeoutMs = 60)

        assertNotNull(generate())

        assertTrue("debe haber sondeado varias veces antes de rendirse", count("/poll") > 1)
        assertEquals(1, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si FLUX 3 devuelve una imagen corrupta se usa Gemini`() {
        fluxPolls += ready()
        fluxImages += "esto no es una imagen".toByteArray()

        assertNotNull(generate())

        assertEquals("una imagen ilegible no se reintenta", 1, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si la descarga de la imagen de FLUX 3 falla se usa Gemini`() {
        fluxPolls += ready()
        sample = { MockResponse().setResponseCode(500) }

        assertNotNull(generate())

        assertEquals(1, count("/sample"))
        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si el servidor de FLUX 3 es inalcanzable se usa Gemini`() {
        // Puerto cerrado: la conexión se rechaza
        AiBackground.config = AiBackground.config.copy(bflUrl = "http://127.0.0.1:1/v1")

        assertNotNull(generate())

        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si Gemini responde sin imagen el error lo explica`() {
        fluxSubmit = { json("""{"detail": "down"}""", code = 500) }
        gemini = { json("""{"candidates": [{"content": {"parts": [{"text": "No puedo generar esa imagen"}]}}]}""") }

        try {
            generate()
            fail("debía lanzar excepción")
        } catch (e: IllegalStateException) {
            assertTrue(e.message, e.message!!.contains("no trae imagen"))
        }
        assertNull(cached())
    }

    @Test
    fun `si Gemini es el unico modelo y pone el agujero fuera de sitio se usa igualmente su imagen`() {
        fluxSubmit = { json("""{"detail": "down"}""", code = 500) }
        gemini = { geminiImage(misplacedImage()) }

        assertNotNull("mejor un fondo imperfecto que ninguno", generate())

        assertEquals(1, count("/gemini"))
        assertNotNull(cached())
    }

    @Test
    fun `entre dos imagenes imperfectas se guarda la que mas se acerca`() {
        // FLUX: agujero muy desplazado dos veces. Gemini: desplazado solo un poco (parcialmente oscuro)
        fluxPolls += listOf(ready(), ready())
        fluxImages += listOf(image(-0.3f), image(-0.3f))
        val nearMiss = image(level.holeR * 0.9f)
        gemini = { geminiImage(nearMiss) }

        generate()

        val saved = java.io.File(context.filesDir, "").walkTopDown().first { it.name == "stage_${level.stage}.img" }
        assertTrue("debe guardarse la imagen de Gemini", saved.readBytes().contentEquals(nearMiss))
    }

    @Test
    fun `el atajo de depuracion salta FLUX 3`() {
        AiBackground.debugSkipProviders = 1

        assertNotNull(generate())

        assertEquals(0, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `Gemini recibe su clave y el formato vertical`() {
        AiBackground.debugSkipProviders = 1

        generate()

        val request = requests.first { it.path == "/gemini" }
        assertEquals("gemini_test", request.getHeader("x-goog-api-key"))
        val config = JSONObject(request.body.readUtf8()).getJSONObject("generationConfig")
        assertEquals("9:16", config.getJSONObject("imageConfig").getString("aspectRatio"))
        assertEquals("IMAGE", config.getJSONArray("responseModalities").getString(0))
    }

    @Test
    fun `el boceto enviado es un PNG 9 a 16 con el agujero y los tablones del nivel`() {
        fluxPolls += ready()
        fluxImages += goodImage()

        generate()

        val body = JSONObject(requests.first { it.path == "/v1/flux-3-image" }.body.readUtf8())
        val png = Base64.getDecoder().decode(body.getJSONArray("images").getString(0))
        val sketch = BitmapFactory.decodeByteArray(png, 0, png.size)
        assertNotNull(sketch)
        assertEquals(World.FRAME_ASPECT, sketch.width.toFloat() / sketch.height, 0.001f)

        fun pixel(u: Float, v: Float) = sketch.getPixel((u * sketch.width).toInt(), (v * sketch.height).toInt())
        fun luma(c: Int) = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)

        assertTrue("el centro del agujero es negro", luma(pixel(level.holeU, level.holeV)) < 20f)
        // Justo fuera del agujero está el aro rojo
        val ring = pixel(level.holeU + level.holeR * 1.25f, level.holeV)
        assertTrue("aro rojo alrededor", Color.red(ring) > 150 && Color.green(ring) < 100)
        // El propio boceto pasa la comprobación del agujero
        val pixels = IntArray(sketch.width * sketch.height)
        sketch.getPixels(pixels, 0, sketch.width, 0, 0, sketch.width, sketch.height)
        assertEquals(1f, HoleCheck.darkFraction(pixels, sketch.width, sketch.height, level), 0f)

        // Cada tablón está pintado en claro, y la pared de al lado es más oscura
        assertEquals(2, level.obstacles.size)
        level.obstacles.forEach { o ->
            val plank = pixel(o.u + o.w / 2, o.v + o.h / 2)
            assertTrue("tablón claro", luma(plank) > 150f)
        }
        assertTrue("pared", luma(pixel(0.10f, 0.20f)) < 120f)
        assertTrue("mostrador", luma(pixel(0.5f, 0.9f)) < 100f)
    }

    @Test
    fun `las filas de cajas del prompt de FLUX son JSON valido`() {
        for (stage in listOf(1, 4, 30)) {
            val spec = LevelManager.levelFor(stage)
            val prompt = BackgroundPrompts.flux(spec)
            val rows = JSONArray(prompt.substring(prompt.indexOf(" [{") + 1))
            val elements = BackgroundPrompts.elementsFor(spec)
            assertEquals(elements.size, rows.length())
            for (i in elements.indices) {
                val row = rows.getJSONObject(i)
                assertEquals(elements[i].id, row.getString("id"))
                assertEquals("ref_image_0", row.getString("from"))
                assertEquals(elements[i].desc, row.getString("desc"))
                for (key in listOf("src_bbox", "tgt_bbox")) {
                    val box = row.getJSONArray(key)
                    assertEquals(elements[i].box, (0 until box.length()).map { box.getInt(it) })
                }
            }
        }
    }

    @Test
    fun `no hay fondo en cache hasta que se genera, y cada stage tiene el suyo`() {
        assertNull(cached())
        fluxPolls += ready()
        fluxImages += goodImage()

        generate()

        assertNotNull(cached())
        assertNull("otro stage sigue sin fondo", runBlocking { AiBackground.loadCached(context, level.stage + 1) })
    }

    @Test
    fun `el fondo en cache se devuelve sin llamar a ninguna API`() {
        fluxPolls += ready()
        fluxImages += goodImage()
        generate()
        val before = requests.size

        val bitmap = cached()

        assertNotNull(bitmap)
        assertEquals(180, bitmap!!.width)
        assertEquals(320, bitmap.height)
        assertEquals("leer la caché no hace peticiones", before, requests.size)
    }

    /** Nivel hecho a mano con un tablón, un tablón inclinado y una clavija. */
    private val shaped = LevelSpec(
        stage = 77, holeU = 0.3f, holeV = 0.25f, holeR = 0.06f,
        obstacles = listOf(NRect(0.5f, 0.62f, 0.25f, 0.022f)),
        slopes = listOf(NSlope(0.30f, 0.45f, 0.50f, 0.52f, 0.022f)),
        pegs = listOf(NPeg(0.65f, 0.3f, 0.022f)),
    )

    private fun luma(c: Int) = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)

    /** Comprueba que el boceto tiene pintado, en claro sobre la pared oscura, cada obstáculo del nivel. */
    private fun assertSketchShows(sketch: Bitmap, level: LevelSpec) {
        fun pixel(u: Float, v: Float) = sketch.getPixel((u * sketch.width).toInt(), (v * sketch.height).toInt())
        assertEquals(World.FRAME_ASPECT, sketch.width.toFloat() / sketch.height, 0.001f)
        assertTrue("el centro del agujero es negro", luma(pixel(level.holeU, level.holeV)) < 20f)

        level.obstacles.forEach { assertTrue("tablón claro", luma(pixel(it.u + it.w / 2, it.v + it.h / 2)) > 150f) }
        level.slopes.forEach { s ->
            // A lo largo de todo el tablón, de punta a punta
            for (t in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
                assertTrue("tablón inclinado claro en $t", luma(pixel(s.u1 + (s.u2 - s.u1) * t, s.v1 + (s.v2 - s.v1) * t)) > 150f)
            }
            // Está inclinado de verdad: a la altura de una punta, bajo la otra hay pared
            assertTrue("pared junto al tablón inclinado", luma(pixel(s.u2, s.v1)) < 120f && luma(pixel(s.u1, s.v2)) < 120f)
        }
        level.pegs.forEach { p ->
            assertTrue("clavija clara", luma(pixel(p.u, p.v)) > 150f)
            assertTrue("clavija redonda y de su tamaño: fuera de su radio hay pared",
                luma(pixel(p.u + p.r * 1.5f, p.v)) < 120f && luma(pixel(p.u, p.v + p.r * 1.5f * World.FRAME_ASPECT)) < 120f)
            assertTrue("dentro de su radio, clavija", luma(pixel(p.u + p.r * 0.7f, p.v)) > 150f)
        }
    }

    @Test
    fun `el boceto enviado incluye los tablones inclinados y las clavijas`() {
        fluxPolls += ready()
        fluxImages += image(0f) // la imagen de respuesta da igual: aquí se mira lo que se envía

        runBlocking { AiBackground.generate(context, shaped) }

        val body = JSONObject(requests.first { it.path == "/v1/flux-3-image" }.body.readUtf8())
        val png = Base64.getDecoder().decode(body.getJSONArray("images").getString(0))
        assertSketchShows(BitmapFactory.decodeByteArray(png, 0, png.size), shaped)
        assertEquals(BackgroundPrompts.flux(shaped), body.getString("prompt"))
    }

    @Test
    fun `el boceto del modo dev es el mismo dibujo, sin llamar a ninguna API ni guardar nada`() {
        val sketch = AiBackground.sketch(shaped).asAndroidBitmap()

        assertSketchShows(sketch, shaped)
        assertTrue("con más resolución que el que se envía, para verlo en pantalla", sketch.width >= 1080)
        assertEquals("no hace peticiones", 0, requests.size)
        assertNull("no se guarda como fondo", runBlocking { AiBackground.loadCached(context, shaped.stage) })

        // Y el del nivel de siempre sigue teniendo el aro rojo y el mostrador
        val classic = AiBackground.sketch(level).asAndroidBitmap()
        assertSketchShows(classic, level)
        fun pixel(u: Float, v: Float) = classic.getPixel((u * classic.width).toInt(), (v * classic.height).toInt())
        val ring = pixel(level.holeU + level.holeR * 1.25f, level.holeV)
        assertTrue("aro rojo alrededor", Color.red(ring) > 150 && Color.green(ring) < 100)
        assertTrue("mostrador", luma(pixel(0.5f, 0.9f)) < 100f)
        assertTrue("toldo a rayas claras y rojas", luma(pixel(0.02f, 0.05f)) > 180f && Color.red(pixel(0.09f, 0.05f)) > 150)
    }

    @Test
    fun `el boceto pinta los rebotadores en verde y los aros del portal en azul y naranja`() {
        val extras = LevelSpec(20, 0.5f, 0.3f, 0.07f, emptyList(),
            bumpers = listOf(NBumper(0.3f, 0.5f, 0.035f)),
            portal = NPortal(0.3f, 0.62f, 0.7f, 0.5f, 0.045f))
        val sketch = AiBackground.sketch(extras).asAndroidBitmap()
        fun pixel(u: Float, v: Float) = sketch.getPixel((u * sketch.width).toInt(), (v * sketch.height).toInt())
        val wall = pixel(0.5f, 0.6f)

        assertEquals("rebotador", AiBackground.BUMPER_COLOR, pixel(0.3f, 0.5f))
        // El trazo del aro pasa a 0.85 radios del centro
        assertEquals("aro azul", AiBackground.PORTAL_COLOR_A, pixel(0.3f + 0.045f * 0.85f, 0.62f))
        assertEquals("aro naranja", AiBackground.PORTAL_COLOR_B, pixel(0.7f + 0.045f * 0.85f, 0.5f))
        assertEquals("por dentro del aro se ve la pared", wall, pixel(0.3f, 0.62f))
        assertEquals(wall, pixel(0.7f, 0.5f))
        // Y el agujero sigue siendo lo único oscuro
        val pixels = IntArray(sketch.width * sketch.height)
        sketch.getPixels(pixels, 0, sketch.width, 0, 0, sketch.width, sketch.height)
        assertEquals(1f, HoleCheck.darkFraction(pixels, sketch.width, sketch.height, extras), 0f)

        val plain = AiBackground.sketch(extras.copy(bumpers = emptyList(), portal = null)).asAndroidBitmap()
        assertEquals("sin rebotador, ahí hay pared", wall, plain.getPixel((0.3f * plain.width).toInt(), (0.5f * plain.height).toInt()))
    }

    @Test
    fun `el boceto pinta las figuras como bloques claros con su forma`() {
        // Triángulo con la punta hacia arriba, centrado en (0.5, 0.55)
        val shape = NShape(ShapeKind.TRIANGLE, 0.5f, 0.55f, 0.065f, 0f)
        val level = LevelSpec(21, 0.3f, 0.3f, 0.07f, emptyList(), shapes = listOf(shape))
        val sketch = AiBackground.sketch(level).asAndroidBitmap()
        fun pixel(u: Float, v: Float) = sketch.getPixel((u * sketch.width).toInt(), (v * sketch.height).toInt())
        val wall = pixel(0.75f, 0.55f)
        val tan = 0xFFD2B48C.toInt()

        assertEquals("el centro es madera clara", tan, pixel(0.5f, 0.55f))
        assertEquals("y cerca de la base también", tan, pixel(0.5f, 0.55f + 0.065f * 0.4f * World.FRAME_ASPECT))
        // A la altura de la punta, a los lados, ya es pared: es un triángulo, no un disco ni una caja
        val tipV = 0.55f - 0.065f * 0.8f * World.FRAME_ASPECT
        assertEquals(wall, pixel(0.5f - 0.04f, tipV))
        assertEquals(wall, pixel(0.5f + 0.04f, tipV))
        assertEquals("pero en el eje, a esa altura, sigue habiendo figura", tan, pixel(0.5f, tipV))

        val plain = AiBackground.sketch(level.copy(shapes = emptyList())).asAndroidBitmap()
        assertEquals(wall, plain.getPixel((0.5f * plain.width).toInt(), (0.55f * plain.height).toInt()))
    }
}

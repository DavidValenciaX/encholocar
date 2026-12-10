package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Pruebas de extremo a extremo de [AiBackground] contra un servidor HTTP falso que hace de
 * Cloudflare, de FLUX 3 y de Gemini. Ejecutan el código real (peticiones, sondeo de FLUX,
 * decodificación y caché) para el fondo de un stage y para las texturas de los materiales, y
 * provocan los fallos que no se pueden forzar con las APIs de verdad.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // BitmapFactory y Canvas reales
@Config(sdk = [36])
class AiBackgroundFallbackTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val level = LevelManager.levelFor(4)
    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()

    // Comportamiento del servidor falso; cada test cambia lo que necesita. Reciben el cuerpo de la petición
    private var fluxSubmit: (String) -> MockResponse = { json("""{"id": "t1", "polling_url": "${server.url("/poll")}"}""") }
    private val fluxPolls = ArrayDeque<String>()
    private var sample: () -> MockResponse = { MockResponse().setBody(Buffer().write(image())) }
    private var gemini: (String) -> MockResponse = { geminiImage(image()) }
    private var cloudflare: (String) -> MockResponse = { cloudflareImage(image()) }
    private val cloudflarePath = "/cf/acct_test/ai/run/@cf/black-forest-labs/flux-2-klein-4b"

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun geminiImage(png: ByteArray) = json(
        """{"candidates": [{"content": {"parts": [{"inlineData": {"mimeType": "image/png", "data": """ +
            """"${Base64.getEncoder().encodeToString(png)}"}}]}}]}"""
    )

    private fun cloudflareImage(png: ByteArray) = json(
        """{"result": {"image": "${Base64.getEncoder().encodeToString(png)}"}, "success": true, "errors": [], "messages": []}"""
    )

    /** Una imagen cualquiera: en el fondo ya no hay nada del nivel que comprobar. */
    private fun image(color: Int = Color.GRAY, w: Int = 180, h: Int = 320): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun count(path: String) = requests.count { it.path == path }
    private fun body(request: RecordedRequest) = request.body.clone().readString(Charsets.ISO_8859_1)
    private fun bodies(path: String) = requests.filter { it.path == path }.map { body(it) }

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.path) {
                    "/v1/flux-3-image" -> fluxSubmit(body(request))
                    "/poll" -> json(fluxPolls.removeFirstOrNull() ?: ready())
                    "/sample" -> sample()
                    "/gemini" -> gemini(body(request))
                    cloudflarePath -> cloudflare(body(request))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        AiBackground.config = AiBackground.Config(
            bflUrl = server.url("/v1").toString(),
            geminiUrl = server.url("/gemini").toString(),
            cloudflareUrl = server.url("/cf").toString(),
            cloudflareAccount = "acct_test",
            cloudflareToken = "", // desactivado salvo en sus tests: el resto prueban FLUX 3 y Gemini
            bflKey = "bfl_test",
            geminiKey = "gemini_test",
            pollIntervalMs = 5,
            pollTimeoutMs = 5_000,
        )
    }

    @After
    fun tearDown() {
        AiBackground.cancelPending() // antes de volver a las claves reales
        AiBackground.config = AiBackground.Config()
        AiBackground.debugSkipProviders = 0
        server.shutdown()
    }

    /** Cloudflare va el primero de la cadena, pero solo en los tests que lo activan. */
    private fun enableCloudflare(account: String = "acct_test") {
        AiBackground.config = AiBackground.config.copy(cloudflareAccount = account, cloudflareToken = "cf_test")
    }

    private fun ready() = """{"status": "Ready", "result": {"sample": "${server.url("/sample")}"}}"""

    private fun generate(spec: LevelSpec = level) = runBlocking { AiBackground.generate(context, spec) }
    private fun cached(stage: Int = level.stage) = runBlocking { AiBackground.loadCached(context, stage) }
    private fun textures(stage: Int) = runBlocking { AiBackground.generateTextures(context, stage) }
    private fun cachedTextures(stage: Int) = runBlocking { AiBackground.loadCachedTextures(context, stage) }
    private fun files(prefix: String) =
        context.filesDir.walkTopDown().filter { it.isFile && it.parentFile!!.name.startsWith(prefix) }.map { it.name }.toSet()

    /** El PNG que viaja dentro de un cuerpo (multipart o base64 ya decodificado). */
    private fun pngInside(body: ByteArray): Bitmap {
        val signature = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
        val start = (0..body.size - 4).first { i -> signature.indices.all { body[i + it] == signature[it] } }
        return BitmapFactory.decodeByteArray(body, start, body.size - start)
    }

    private fun field(body: String, name: String) =
        body.substringAfter("name=\"$name\"").substringAfter("\r\n\r\n").substringBefore("\r\n")

    // ---- Fondo del stage: FLUX 3 y Gemini ----

    @Test
    fun `FLUX 3 funciona - envia el boceto y el prompt del fondo, sondea hasta Ready y no llama a Gemini`() {
        fluxPolls += listOf("""{"status": "Pending"}""", """{"status": "Generating"}""", ready())

        assertNotNull(generate())

        assertEquals(1, count("/v1/flux-3-image"))
        assertEquals(3, count("/poll"))
        assertEquals(0, count("/gemini"))
        assertNotNull("el fondo queda en caché", cached())

        val submit = requests.first { it.path == "/v1/flux-3-image" }
        assertEquals("bfl_test", submit.getHeader("x-key"))
        val body = JSONObject(body(submit))
        assertEquals("9:16", body.getString("aspect_ratio"))
        assertEquals("el boceto va como imagen de referencia", 1, body.getJSONArray("images").length())
        assertEquals(BackgroundPrompts.scene(level.stage), body.getString("prompt"))
        assertNull("la clave no debe enviarse a la URL de la imagen",
            requests.first { it.path == "/sample" }.getHeader("x-key"))
    }

    @Test
    fun `si FLUX 3 responde con error HTTP se usa Gemini, con el mismo prompt y boceto`() {
        fluxSubmit = { json("""{"detail": "Insufficient credits"}""", code = 402) }

        assertNotNull(generate())

        assertEquals("no reintenta un fallo de API", 1, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
        assertNotNull(cached())

        val request = requests.first { it.path == "/gemini" }
        assertEquals("gemini_test", request.getHeader("x-goog-api-key"))
        val body = JSONObject(body(request))
        val parts = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("image/png", parts.getJSONObject(0).getJSONObject("inlineData").getString("mimeType"))
        assertEquals(BackgroundPrompts.scene(level.stage), parts.getJSONObject(1).getString("text"))
        assertEquals("9:16", body.getJSONObject("generationConfig").getJSONObject("imageConfig").getString("aspectRatio"))
    }

    @Test
    fun `si la tarea de FLUX 3 falla durante el sondeo se usa Gemini`() {
        fluxPolls += listOf("""{"status": "Pending"}""", """{"status": "Error", "details": "boom"}""")

        assertNotNull(generate())

        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si FLUX 3 modera el contenido se usa Gemini`() {
        fluxPolls += """{"status": "Content Moderated"}"""

        assertNotNull(generate())

        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `cualquier imagen vale - ya no se comprueba nada del nivel ni se reintenta`() {
        // Antes se medía si el agujero pintado caía en su sitio y se repetía la generación
        sample = { MockResponse().setBody(Buffer().write(image(Color.WHITE))) }

        assertNotNull(generate())

        assertEquals(1, count("/v1/flux-3-image"))
        assertEquals(0, count("/gemini"))
    }

    @Test
    fun `si FLUX 3 y Gemini fallan se lanza el error y no se guarda nada en cache`() {
        fluxSubmit = { json("""{"detail": "Insufficient credits"}""", code = 402) }
        gemini = { json("""{"error": {"message": "quota exceeded"}}""", code = 429) }

        try {
            generate()
            fail("debía fallar")
        } catch (e: IllegalStateException) {
            assertEquals("HTTP 429: quota exceeded", e.message)
        }
        assertNull(cached())
    }

    @Test
    fun `sin clave de BFL se usa Gemini directamente`() {
        for (key in listOf("", GenerationChain.KEY_PLACEHOLDER)) {
            AiBackground.config = AiBackground.config.copy(bflKey = key)
            assertNotNull(generate())
        }
        assertEquals(0, count("/v1/flux-3-image"))
        assertEquals(2, count("/gemini"))
    }

    @Test
    fun `sin ninguna clave el error lo dice`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "", geminiKey = "")
        try {
            generate()
            fail("debía fallar")
        } catch (e: IllegalStateException) {
            assertEquals("No hay ninguna API key configurada en .env", e.message)
        }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `si FLUX 3 no termina a tiempo se usa Gemini`() {
        AiBackground.config = AiBackground.config.copy(pollTimeoutMs = 40)
        repeat(200) { fluxPolls += """{"status": "Pending"}""" }

        assertNotNull(generate())

        assertEquals(1, count("/gemini"))
        assertTrue("debe dejar de sondear al agotar el tiempo", count("/poll") < 200)
    }

    @Test
    fun `si FLUX 3 devuelve una imagen corrupta se usa Gemini`() {
        sample = { MockResponse().setBody("esto no es una imagen") }

        assertNotNull(generate())

        assertEquals(1, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si la descarga de la imagen de FLUX 3 falla se usa Gemini`() {
        sample = { MockResponse().setResponseCode(500) }

        assertNotNull(generate())

        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si el servidor de FLUX 3 es inalcanzable se usa Gemini`() {
        AiBackground.config = AiBackground.config.copy(bflUrl = "http://127.0.0.1:1/v1")

        assertNotNull(generate())

        assertEquals(1, count("/gemini"))
    }

    @Test
    fun `si Gemini responde sin imagen el error lo explica`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        gemini = { json("""{"candidates": [{"content": {"parts": [{"text": "no puedo"}]}}]}""") }

        try {
            generate()
            fail("debía fallar")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.startsWith("La respuesta no trae imagen"))
        }
        assertNull(cached())
    }

    @Test
    fun `el atajo de depuracion salta los primeros modelos de la cadena`() {
        enableCloudflare()
        AiBackground.debugSkipProviders = 1 // salta Cloudflare
        assertNotNull(generate())
        assertEquals(0, count(cloudflarePath))
        assertEquals(1, count("/v1/flux-3-image"))
        assertEquals(0, count("/gemini"))

        AiBackground.debugSkipProviders = 2 // salta también FLUX 3
        assertNotNull(generate())
        assertEquals(0, count(cloudflarePath))
        assertEquals(1, count("/v1/flux-3-image"))
        assertEquals(1, count("/gemini"))
    }

    // ---- El boceto: el puesto vacío ----

    /** Color del boceto en (u, v). */
    private fun Bitmap.at(u: Float, v: Float) = getPixel((u * width).toInt(), (v * height).toInt())

    @Test
    fun `el boceto enviado es un PNG 9 a 16 del puesto vacio - toldo, pared y mostrador`() {
        generate()

        val b64 = JSONObject(bodies("/v1/flux-3-image").single()).getJSONArray("images").getString(0)
        val sketch = pngInside(Base64.getDecoder().decode(b64))
        assertEquals(576, sketch.width)
        assertEquals(1024, sketch.height)

        val wall = sketch.at(0.5f, 0.4f)
        val counter = sketch.at(0.5f, 0.9f)
        assertTrue("la pared y el mostrador se distinguen", wall != counter)
        assertTrue("el toldo es distinto de la pared", sketch.at(0.03f, 0.05f) != wall)
        // En la pared no hay nada del nivel: ni el agujero ni los tablones
        assertEquals("donde va el agujero solo hay pared", wall, sketch.at(level.holeU, level.holeV))
        level.obstacles.forEach { assertEquals("donde va un tablón solo hay pared", wall, sketch.at(it.u + it.w / 2, it.v + it.h / 2)) }
        assertEquals("el mostrador empieza en COUNTER_V", counter, sketch.at(0.5f, LevelManager.COUNTER_V + 0.02f))
        assertEquals(wall, sketch.at(0.5f, LevelManager.COUNTER_V - 0.02f))
    }

    @Test
    fun `el boceto es el mismo para cualquier nivel`() {
        generate(LevelManager.levelFor(4))
        generate(LevelManager.levelFor(21))

        val sketches = bodies("/v1/flux-3-image").map { JSONObject(it).getJSONArray("images").getString(0) }
        assertEquals(2, sketches.size)
        assertEquals(sketches[0], sketches[1])
    }

    @Test
    fun `el boceto del modo dev es el puesto vacio, sin llamar a ninguna API ni guardar nada`() {
        val sketch = AiBackground.sketch().asAndroidBitmap()

        assertEquals("9:16", 9f / 16f, sketch.width.toFloat() / sketch.height, 0.001f)
        assertEquals("pared despejada", sketch.at(0.5f, 0.4f), sketch.at(level.holeU, level.holeV))
        assertTrue(sketch.at(0.5f, 0.4f) != sketch.at(0.5f, 0.9f))
        assertTrue(requests.isEmpty())
        assertNull(cached())
    }

    // ---- Caché de fondos ----

    @Test
    fun `no hay fondo en cache hasta que se genera, y cada stage tiene el suyo`() {
        assertNull(cached())

        generate()

        assertNotNull(cached())
        assertNull("otro stage sigue sin fondo", cached(level.stage + 1))
        assertEquals(setOf("stage_${level.stage}.img"), files("backgrounds_"))
    }

    @Test
    fun `el fondo en cache se devuelve sin llamar a ninguna API`() {
        generate()
        val calls = requests.size

        val bitmap = cached()!!.asAndroidBitmap()

        assertEquals(calls, requests.size)
        assertEquals(180, bitmap.width)
        assertEquals(320, bitmap.height)
    }

    @Test
    fun `el fondo guardado no depende de la disposicion de los niveles`() {
        // Cambiar los niveles (LAYOUT_VERSION) ya no descarta los fondos: en la imagen no hay nada del nivel
        generate()

        val dir = context.filesDir.listFiles()!!.single { it.name.startsWith("backgrounds_") }
        assertTrue(dir.name, "_l" !in dir.name)
        assertTrue(dir.name, Regex("backgrounds_p\\d+").matches(dir.name))
    }

    // ---- Cloudflare Workers AI (FLUX.2 klein), primer modelo de la cadena ----

    @Test
    fun `Cloudflare funciona - envia prompt y boceto en multipart y no llama a los demas`() {
        enableCloudflare()

        assertNotNull(generate())

        assertEquals(1, count(cloudflarePath))
        assertEquals(0, count("/v1/flux-3-image"))
        assertEquals(0, count("/gemini"))
        assertNotNull("el fondo queda en caché", cached())

        val request = requests.single()
        assertEquals("Bearer cf_test", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = body(request)
        assertTrue("prompt", BackgroundPrompts.scene(level.stage) in body)
        assertEquals(BackgroundPrompts.scene(level.stage), field(body, "prompt"))
        assertTrue("boceto como imagen de referencia", "name=\"input_image_0\"" in body)
        assertEquals("576", field(body, "width"))
        assertEquals("1024", field(body, "height"))
        assertTrue("los pasos de klein son fijos: no se envían", "name=\"steps\"" !in body)
    }

    @Test
    fun `el boceto para Cloudflare cabe en su limite de 512 px`() {
        enableCloudflare()
        generate()

        val sketch = pngInside(requests.single().body.clone().readByteArray())
        assertEquals(288, sketch.width)
        assertEquals(512, sketch.height)
        assertTrue("límite de Cloudflare", sketch.width <= 512 && sketch.height <= 512)
        assertTrue("es el puesto: pared y mostrador", sketch.at(0.5f, 0.4f) != sketch.at(0.5f, 0.9f))
    }

    @Test
    fun `si Cloudflare agota la cuota gratuita se pasa a FLUX 3 sin reintentar`() {
        enableCloudflare()
        cloudflare = { json("""{"result": null, "success": false, "errors": [{"code": 4006, "message": "daily free allocation used up"}]}""", code = 429) }

        assertNotNull(generate())

        assertEquals(1, count(cloudflarePath))
        assertEquals(1, count("/v1/flux-3-image"))
        assertEquals(0, count("/gemini"))
    }

    @Test
    fun `una respuesta de Cloudflare sin imagen cuenta como fallo`() {
        enableCloudflare()
        cloudflare = { json("""{"result": {}, "success": true, "errors": []}""") }

        assertNotNull(generate())

        assertEquals(1, count(cloudflarePath))
        assertEquals(1, count("/v1/flux-3-image"))
    }

    @Test
    fun `Cloudflare tambien vale si responde con la imagen sin envoltorio`() {
        enableCloudflare()
        cloudflare = { json("""{"image": "${Base64.getEncoder().encodeToString(image())}"}""") }

        assertNotNull(generate())

        assertEquals(0, count("/v1/flux-3-image"))
    }

    @Test
    fun `sin id de cuenta o sin token Cloudflare se omite`() {
        for (account in listOf("", GenerationChain.KEY_PLACEHOLDER)) {
            enableCloudflare(account)
            assertNotNull(generate())
        }
        AiBackground.config = AiBackground.config.copy(cloudflareAccount = "acct_test", cloudflareToken = GenerationChain.KEY_PLACEHOLDER)
        assertNotNull(generate())

        assertEquals(0, requests.count { it.path!!.startsWith("/cf") })
        assertEquals(3, count("/v1/flux-3-image"))
    }

    @Test
    fun `si fallan los tres modelos el error es el del ultimo`() {
        enableCloudflare()
        cloudflare = { json("""{"success": false, "errors": [{"message": "cf caido"}]}""", code = 500) }
        fluxSubmit = { json("""{"detail": "Insufficient credits"}""", code = 402) }
        gemini = { json("""{"error": {"message": "quota exceeded"}}""", code = 429) }

        try {
            generate()
            fail("debía fallar")
        } catch (e: IllegalStateException) {
            assertEquals("HTTP 429: quota exceeded", e.message)
        }
        assertEquals(1, count(cloudflarePath))
        assertNull(cached())
    }

    // ---- Texturas de los materiales ----

    @Test
    fun `sin generar no hay ninguna textura`() {
        val none = cachedTextures(1)

        Material.entries.forEach { assertNull("$it", none[it]) }
        assertFalse(none.complete)
        assertFalse(AiBackground.Textures.NONE.complete)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `genera una textura cuadrada por material, solo con texto, y las guarda`() {
        enableCloudflare()
        cloudflare = { cloudflareImage(image(Color.YELLOW, 64, 64)) }

        val set = textures(1)

        assertTrue(set.complete)
        assertEquals(64, set[Material.WOOD]!!.width)
        assertEquals("una petición por material", 3, count(cloudflarePath))
        val sent = bodies(cloudflarePath)
        assertEquals(Material.entries.map { BackgroundPrompts.texture(it, 1) }, sent.map { field(it, "prompt") })
        sent.forEach {
            assertEquals("${AiBackground.TEXTURE_SIZE}", field(it, "width"))
            assertEquals("${AiBackground.TEXTURE_SIZE}", field(it, "height"))
            assertTrue("sin boceto: una textura no tiene composición", "input_image_0" !in it)
        }
        assertEquals(setOf("wood_0.img", "rubber_0.img", "metal_0.img"), files("textures_"))
        assertTrue("las texturas no se mezclan con los fondos", files("backgrounds_").isEmpty())
    }

    @Test
    fun `regenerar una textura pide solo esa y sustituye a la anterior`() {
        sample = { MockResponse().setBody(Buffer().write(image(Color.YELLOW, 64, 64))) }
        textures(1)
        val calls = count("/v1/flux-3-image")
        sample = { MockResponse().setBody(Buffer().write(image(Color.GREEN, 32, 32))) }

        val fresh = runBlocking { AiBackground.regenerateTexture(context, Material.RUBBER, 1) }

        assertEquals(32, fresh.width)
        assertEquals("una sola petición", calls + 1, count("/v1/flux-3-image"))
        assertEquals(BackgroundPrompts.texture(Material.RUBBER, 1), JSONObject(bodies("/v1/flux-3-image").last()).getString("prompt"))
        val cached = cachedTextures(1)
        assertEquals("la nueva queda guardada", 32, cached[Material.RUBBER]!!.width)
        assertEquals("las demás no se tocan", 64, cached[Material.WOOD]!!.width)
        assertEquals(setOf("wood_0.img", "rubber_0.img", "metal_0.img"), files("textures_"))
    }

    @Test
    fun `si regenerar una textura falla se lanza el error y la anterior se conserva`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        gemini = { geminiImage(image(Color.YELLOW, 64, 64)) }
        textures(1)
        gemini = { json("""{"error": {"message": "sin cuota"}}""", code = 429) }

        val error = runCatching { runBlocking { AiBackground.regenerateTexture(context, Material.WOOD, 1) } }.exceptionOrNull()

        assertTrue("debe avisar del fallo: $error", error?.message.orEmpty().contains("sin cuota"))
        assertEquals(64, cachedTextures(1)[Material.WOOD]!!.width)
    }

    @Test
    fun `regenerar el fondo sustituye al anterior, y si falla lo conserva`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        gemini = { geminiImage(image(Color.GRAY, 90, 160)) }
        generate()
        gemini = { geminiImage(image(Color.GREEN, 45, 80)) }

        assertEquals(45, generate().width)
        assertEquals(45, cached()!!.width)

        gemini = { json("""{"error": {"message": "sin cuota"}}""", code = 429) }
        assertTrue(runCatching { generate() }.isFailure)
        assertEquals("sigue el último fondo bueno", 45, cached()!!.width)
    }

    @Test
    fun `sabe que stages tienen ya fondo, en orden`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        gemini = { geminiImage(image()) }
        assertEquals(emptyList<Int>(), runBlocking { AiBackground.cachedStages(context) })

        listOf(12, 3, 21).forEach { generate(LevelManager.levelFor(it)) }
        textures(3)

        assertEquals(listOf(3, 12, 21), runBlocking { AiBackground.cachedStages(context) })
    }

    @Test
    fun `las texturas en cache no vuelven a pedirse`() {
        textures(1)
        val calls = requests.size

        val again = textures(1)
        val loaded = cachedTextures(1)

        assertEquals(calls, requests.size)
        assertTrue(again.complete && loaded.complete)
    }

    @Test
    fun `los stages del mismo puesto comparten madera, y la goma y el metal son de todos`() {
        val booths = BackgroundPrompts.boothCount
        textures(1)
        assertEquals(3, count("/v1/flux-3-image"))

        textures(1 + booths) // mismo puesto que el stage 1
        assertEquals("nada nuevo que generar", 3, count("/v1/flux-3-image"))
        assertTrue(cachedTextures(1 + booths).complete)

        textures(2) // otro puesto: solo cambia la madera
        assertEquals(4, count("/v1/flux-3-image"))
        assertEquals(BackgroundPrompts.texture(Material.WOOD, 2), JSONObject(bodies("/v1/flux-3-image").last()).getString("prompt"))
        assertEquals(setOf("wood_0.img", "wood_1.img", "rubber_0.img", "metal_0.img"), files("textures_"))
    }

    @Test
    fun `FLUX 3 y Gemini reciben las texturas en formato cuadrado y sin imagen de referencia`() {
        textures(1)
        bodies("/v1/flux-3-image").map { JSONObject(it) }.forEach {
            assertEquals("1:1", it.getString("aspect_ratio"))
            assertFalse("sin boceto", it.has("images"))
        }

        AiBackground.config = AiBackground.config.copy(bflKey = "")
        textures(2)
        val body = JSONObject(bodies("/gemini").single())
        val parts = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("solo el texto", 1, parts.length())
        assertEquals(BackgroundPrompts.texture(Material.WOOD, 2), parts.getJSONObject(0).getString("text"))
        assertEquals("1:1", body.getJSONObject("generationConfig").getJSONObject("imageConfig").getString("aspectRatio"))
    }

    @Test
    fun `las texturas tambien pasan al modelo de reserva si el primero falla`() {
        enableCloudflare()
        cloudflare = { json("""{"success": false, "errors": [{"message": "cf caido"}]}""", code = 500) }

        assertTrue(textures(1).complete)

        assertEquals(3, count(cloudflarePath))
        assertEquals(3, count("/v1/flux-3-image"))
        assertEquals(0, count("/gemini"))
    }

    @Test
    fun `si no se puede generar ninguna textura no falla - quedan vacias y no se guarda nada`() {
        fluxSubmit = { json("""{"detail": "Insufficient credits"}""", code = 402) }
        gemini = { json("""{"error": {"message": "quota exceeded"}}""", code = 429) }

        val set = textures(1)

        Material.entries.forEach { assertNull("$it", set[it]) }
        assertTrue(files("textures_").isEmpty())
    }

    @Test
    fun `sin ninguna clave las texturas quedan vacias sin llamar a nadie`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "", geminiKey = "")

        assertFalse(textures(1).complete)

        assertTrue(requests.isEmpty())
    }

    @Test
    fun `si falla una sola textura las demas se guardan y despues solo se pide la que falta`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        val rubber = BackgroundPrompts.texture(Material.RUBBER, 1)
        gemini = { body ->
            if (JSONObject(body).toString().contains("molded rubber")) json("""{"error": {"message": "nope"}}""", code = 500)
            else geminiImage(image(Color.YELLOW, 64, 64))
        }

        val first = textures(1)

        assertNotNull(first[Material.WOOD])
        assertNull(first[Material.RUBBER])
        assertNotNull(first[Material.METAL])
        assertFalse(first.complete)
        assertEquals(setOf("wood_0.img", "metal_0.img"), files("textures_"))
        assertEquals(3, count("/gemini"))

        // Más adelante el modelo vuelve a funcionar
        gemini = { geminiImage(image(Color.GREEN, 64, 64)) }
        val second = textures(1)

        assertTrue(second.complete)
        assertEquals("solo se pide la goma", 4, count("/gemini"))
        assertTrue(rubber in JSONObject(bodies("/gemini").last()).toString())
    }

    // ---- Adelantar el stage siguiente ----

    @Test
    fun `prepare deja listos el fondo y las texturas del stage, y despues ya no pide nada`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")

        runBlocking { AiBackground.prepare(context, level) }

        assertNotNull(cached())
        assertTrue(cachedTextures(level.stage).complete)
        assertEquals("un fondo y una textura por material", 1 + Material.entries.size, count("/gemini"))

        runBlocking { AiBackground.prepare(context, level) }
        assertNotNull(runBlocking { AiBackground.background(context, level) })
        assertEquals("todo sale de la caché", 1 + Material.entries.size, count("/gemini"))
    }

    @Test
    fun `prepare no falla si ningun modelo responde, y no guarda nada`() {
        fluxSubmit = { json("""{"detail": "Insufficient credits"}""", code = 402) }
        gemini = { json("""{"error": {"message": "quota exceeded"}}""", code = 429) }

        runBlocking { AiBackground.prepare(context, level) }

        assertNull(cached())
        assertTrue(files("textures_").isEmpty())
    }

    @Test
    fun `quien pide un fondo que ya se esta generando espera esa misma peticion`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        gemini = { arrived.countDown(); release.await(10, TimeUnit.SECONDS); geminiImage(image()) }
        val joinedBefore = AiBackground.joined.get()

        runBlocking {
            val first = async(Dispatchers.IO) { AiBackground.background(context, level) }
            assertTrue("la primera petición llega al modelo", arrived.await(10, TimeUnit.SECONDS))
            val second = async(Dispatchers.IO) { AiBackground.background(context, level) }
            withTimeout(10_000) { while (AiBackground.joined.get() == joinedBefore) delay(1) }
            release.countDown()
            assertSame("las dos reciben la misma imagen", first.await(), second.await())
        }

        assertEquals("una sola petición", 1, count("/gemini"))
    }

    @Test
    fun `si quien lo pedia deja de esperar, el fondo se termina y se guarda igual`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        gemini = { arrived.countDown(); release.await(10, TimeUnit.SECONDS); geminiImage(image()) }

        runBlocking {
            val first = launch(Dispatchers.IO) { AiBackground.background(context, level) }
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            first.cancelAndJoin()
            release.countDown()
            // Al llegar al stage se aprovecha la que ya estaba pagada
            assertNotNull(AiBackground.background(context, level))
        }

        assertEquals("no se paga otra", 1, count("/gemini"))
        assertNotNull(cached())
    }

    @Test
    fun `una textura corrupta no se guarda`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        gemini = { geminiImage("esto no es una imagen".toByteArray()) }

        assertFalse(textures(1).complete)

        assertTrue(files("textures_").isEmpty())
    }

    // ---- Administración: regenerar mientras el juego ya está generando ----

    /** Gemini se queda esperando hasta [release]; [arrived] avisa de que ya le llegó la petición. */
    private fun holdGemini(arrived: CountDownLatch, release: CountDownLatch, png: () -> ByteArray = { image() }) {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        gemini = { arrived.countDown(); release.await(10, TimeUnit.SECONDS); geminiImage(png()) }
    }

    @Test
    fun `regenerar un fondo que el juego ya esta generando espera esa misma peticion`() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        holdGemini(arrived, release)
        val joinedBefore = AiBackground.joined.get()

        runBlocking {
            val game = async(Dispatchers.IO) { AiBackground.background(context, level) }
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            val admin = async(Dispatchers.IO) { AiBackground.generate(context, level) }
            withTimeout(10_000) { while (AiBackground.joined.get() == joinedBefore) delay(1) }
            release.countDown()
            assertSame(game.await(), admin.await())
        }

        assertEquals("no se paga dos veces", 1, count("/gemini"))
    }

    @Test
    fun `regenerar una textura que el juego ya esta generando espera esa misma peticion`() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        holdGemini(arrived, release) { image(Color.YELLOW, 64, 64) }
        val joinedBefore = AiBackground.joined.get()

        runBlocking {
            // El juego pide madera, goma y metal, una tras otra: la primera es la madera
            val game = async(Dispatchers.IO) { AiBackground.generateTextures(context, 1) }
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            val admin = async(Dispatchers.IO) { AiBackground.regenerateTexture(context, Material.WOOD, 1) }
            withTimeout(10_000) { while (AiBackground.joined.get() == joinedBefore) delay(1) }
            release.countDown()
            assertSame(game.await()[Material.WOOD], admin.await())
        }

        assertEquals("una petición por material, ninguna repetida", Material.entries.size, count("/gemini"))
    }

    // ---- Caché: nunca una imagen a medias ----

    @Test
    fun `guardar una imagen sustituye a la anterior sin dejar temporales`() {
        val dir = File(context.filesDir, "atomic_test").apply { deleteRecursively() }
        val file = File(dir, "stage_1.img")

        AiBackground.saveAtomically(file, byteArrayOf(1, 2, 3))
        AiBackground.saveAtomically(file, byteArrayOf(4, 5))

        assertArrayEquals(byteArrayOf(4, 5), file.readBytes())
        assertEquals(listOf("stage_1.img"), dir.list()!!.toList())
    }

    @Test
    fun `si guardar una imagen falla a medias se conserva la anterior entera`() {
        val dir = File(context.filesDir, "atomic_test").apply { deleteRecursively() }
        val file = File(dir, "stage_1.img")
        AiBackground.saveAtomically(file, byteArrayOf(1, 2, 3))

        // Escribe la mitad y se corta, como si la app se cerrara a mitad de escritura
        val failure = runCatching {
            AiBackground.saveAtomically(file, ByteArray(1000) { 9 }) { target, bytes ->
                target.writeBytes(bytes.copyOf(bytes.size / 2))
                throw java.io.IOException("se cortó")
            }
        }.exceptionOrNull()

        assertEquals("se cortó", failure?.message)
        assertArrayEquals("la anterior sigue entera", byteArrayOf(1, 2, 3), file.readBytes())
        assertEquals("sin restos del intento", listOf("stage_1.img"), dir.list()!!.toList())
    }

    @Test
    fun `una imagen ya leida de la cache se puede regenerar encima`() {
        // Leerla no debe dejar el archivo abierto: en Windows no se podría sustituir
        sample = { MockResponse().setBody(Buffer().write(image(Color.YELLOW, 64, 64))) }
        textures(1)
        assertEquals(64, cachedTextures(1)[Material.RUBBER]!!.width)
        sample = { MockResponse().setBody(Buffer().write(image(Color.GREEN, 32, 32))) }

        assertEquals(32, runBlocking { AiBackground.regenerateTexture(context, Material.RUBBER, 1) }.width)
        assertEquals(32, cachedTextures(1)[Material.RUBBER]!!.width)

        generate()
        assertNotNull(cached())
        assertNotNull(generate())
    }

    @Test
    fun `un fondo guardado que no se puede leer se trata como si no estuviera, sin decir que se cargo`() {
        AiBackground.config = AiBackground.config.copy(bflKey = "")
        generate()
        val saved = context.filesDir.walkTopDown().single { it.isFile && it.parentFile!!.name.startsWith("backgrounds_") }
        saved.writeBytes("no es una imagen".toByteArray())
        ShadowLog.clear()

        assertNull(cached())

        val logs = ShadowLog.getLogsForTag("Encholocar").map { it.msg }
        assertFalse("no debe decir que se cargó: $logs", logs.any { "cargado de caché" in it })
        assertTrue("avisa de que no se puede leer: $logs", logs.any { "no se puede leer" in it })
    }
}

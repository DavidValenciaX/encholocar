package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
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
                    "/poll" -> json(fluxPolls.removeFirst())
                    "/sample" -> MockResponse().setBody(Buffer().write(fluxImages.removeFirst()))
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
}

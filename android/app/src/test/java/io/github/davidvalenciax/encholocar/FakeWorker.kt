package io.github.davidvalenciax.encholocar

import android.graphics.Bitmap
import android.graphics.Color
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * El backend (Worker de Cloudflare) falso para los tests: las mismas rutas, códigos de error y
 * autorización que `backend/src/api.ts`, sin red ni modelos. Cada petición válida devuelve una
 * imagen nueva hecha con [image]; cada test cambia lo que necesita.
 *
 * [start] apunta `AiBackground.config` a este servidor, con todas sus claves (las que no se
 * pusieran tomarían las reales de `.env`).
 */
class FakeWorker {
    val server = MockWebServer()
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    /** Peticiones de fondos (pedirlos o regenerarlos), y de texturas. */
    val scenes = AtomicInteger()
    val textures = AtomicInteger()

    /** La imagen de cada respuesta. */
    @Volatile var image: (RecordedRequest) -> ByteArray = { png() }
    /** Si no es null, responde esto en vez de una imagen (para simular fallos). */
    @Volatile var failure: MockResponse? = null
    /** Se ejecuta antes de responder cada petición de imagen: para retenerla. */
    @Volatile var beforeResponse: (RecordedRequest) -> Unit = {}

    private val adminToken = "admin_test"

    fun start(): FakeWorker {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.path!!.substringBefore('?')
                val admin = path.startsWith("/v1/admin/")
                val route = Regex("^/v1/(?:admin/)?stages/(\\d+)/(background|textures/(wood|rubber|metal))(/regenerate)?$").find(path)
                    ?: return error(404, "No existe")
                val regenerate = route.groupValues[4].isNotEmpty()
                if (admin != regenerate) return error(404, "No existe")
                if (request.method != if (admin) "POST" else "GET") return error(405, "Método no permitido")
                if (admin && request.getHeader("Authorization") != "Bearer $adminToken") return error(401, "No autorizado")
                if (route.groupValues[2] == "background") scenes.incrementAndGet() else textures.incrementAndGet()
                beforeResponse(request)
                failure?.let { return it }
                return MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(image(request)))
            }
        }
        server.start()
        AiBackground.config = AiBackground.Config(backendUrl = server.url("/").toString(), adminToken = adminToken)
        return this
    }

    fun shutdown() = server.shutdown()

    /** Peticiones a [path] (con el `/v1/...`). */
    fun count(path: String) = requests.count { it.path == path }

    /** A partir de ahora, el backend responde con este error como el de verdad: `{"error", "detail"}`. */
    fun fail(code: Int = 502, error: String = "No se pudo generar la imagen", detail: String? = "FLUX.2 klein: sin cuota") {
        failure = json(code, error, detail)
    }

    private fun error(code: Int, message: String) = json(code, message, null)

    private fun json(code: Int, error: String, detail: String?): MockResponse {
        val detailField = detail?.let { ""","detail":"$it"""" }.orEmpty()
        return MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json")
            .setBody("""{"error":"$error"$detailField}""")
    }

    companion object {
        /** Un PNG liso de ese tamaño y color. */
        fun png(color: Int = Color.GRAY, w: Int = 90, h: Int = 160): ByteArray {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
    }
}

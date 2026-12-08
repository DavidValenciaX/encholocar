package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Genera el fondo de cada nivel con IA y lo guarda en caché por stage.
 *
 * Se prueban tres modelos en orden (ver [providers]): si el principal falla o su imagen no deja
 * el agujero en su sitio, se pasa al de reserva. La lógica de la cadena está en [GenerationChain].
 *
 * PROTOTIPO: las API keys van dentro del APK (BuildConfig) y se pueden extraer.
 * Antes de publicar, mover estas llamadas a un backend (p. ej. una Cloud Function).
 */
object AiBackground {
    private const val TAG = "Encholocar"
    // Cambiar PROMPT_VERSION invalida los fondos guardados (p. ej. al cambiar prompts o modelos).
    // También se invalidan al cambiar LevelManager.LAYOUT_VERSION: el agujero estaría en otro sitio.
    private const val PROMPT_VERSION = 11
    /** Colores del boceto para los rebotadores y los dos aros del portal. */
    const val BUMPER_COLOR = 0xFF2E9E4F.toInt()
    const val PORTAL_COLOR_A = 0xFF2F7FE0.toInt()
    const val PORTAL_COLOR_B = 0xFFF08A1C.toInt()
    private const val CACHE_DIR = "backgrounds_l${LevelManager.LAYOUT_VERSION}_p$PROMPT_VERSION"
    private const val GEMINI_MODEL = "gemini-3.1-flash-image"
    private val JSON = "application/json".toMediaType()
    private val PNG = "image/png".toMediaType()
    /** Cloudflare exige imágenes de entrada de 512 px como mucho: el boceto va a 288x512 (9:16). */
    const val CLOUDFLARE_SKETCH_W = 288
    const val CLOUDFLARE_SKETCH_H = 512

    /** Direcciones y claves de las APIs. Los tests lo sustituyen para apuntar a un servidor falso. */
    data class Config(
        val bflUrl: String = "https://api.bfl.ai/v1",
        val geminiUrl: String =
            "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent",
        val cloudflareUrl: String = "https://api.cloudflare.com/client/v4/accounts",
        val cloudflareModel: String = "@cf/black-forest-labs/flux-2-klein-9b",
        /** Cloudflare necesita las dos cosas: el id de la cuenta y un token con permiso de Workers AI. */
        val cloudflareAccount: String = BuildConfig.CLOUDFLARE_ACCOUNT_ID,
        val cloudflareToken: String = BuildConfig.CLOUDFLARE_API_TOKEN,
        val bflKey: String = BuildConfig.BFL_API_KEY,
        val geminiKey: String = BuildConfig.GEMINI_API_KEY,
        /** Cada cuánto se consulta si FLUX ha terminado. */
        val pollIntervalMs: Long = 1500,
        val pollTimeoutMs: Long = 120_000,
    )

    @Volatile
    internal var config = Config()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    /**
     * Orden de preferencia:
     *  1. FLUX.2 klein 9B en Cloudflare Workers AI, solo boceto: ~$0.010-0.017 por imagen y con
     *     una cuota diaria gratuita (10 000 "neurons", unas 10 imágenes). En prueba. Su hermano
     *     pequeño, klein 4B (~$0.0012), se descartó: desplazaba el agujero y no pintaba tablones
     *     ni figuras.
     * Los dos siguientes, según una comparación con 6 niveles (dic. 2026):
     *  2. FLUX 3 Image, boceto + cajas: agujero y tablones exactos, sin huecos ni tablones de más;
     *     ~35 s y ~$0.048 por imagen.
     *  3. Gemini 3.1 Flash Image, boceto + cajas en el texto: ~10 s y ~$0.067; menos fiel al nivel.
     * FLUX 3 Image Klein se descartó: es rápido y barato, pero al jugar se ven artefactos, líneas
     * irregulares y personajes deformes.
     */
    private fun providers(level: LevelSpec, sketch: String): List<GenerationChain.Provider> {
        val cfg = config
        // Sin id de cuenta no se puede llamar a Cloudflare: se trata como si faltara la clave
        val accountMissing = cfg.cloudflareAccount.isBlank() || cfg.cloudflareAccount == GenerationChain.KEY_PLACEHOLDER
        return listOf(
            GenerationChain.Provider(
                "FLUX.2 klein (Cloudflare)", "CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID",
                if (accountMissing) "" else cfg.cloudflareToken, attempts = 2,
            ) { token -> requestCloudflare(cfg, token, level) },
            GenerationChain.Provider("FLUX 3", "BFL_API_KEY", cfg.bflKey, attempts = 2) { key ->
                requestBfl(cfg, "flux-3-image", key, level, sketch)
            },
            GenerationChain.Provider("Gemini 3.1 Flash", "GEMINI_API_KEY", cfg.geminiKey, attempts = 1) { key ->
                requestGemini(cfg, key, level, sketch)
            },
        )
    }

    /**
     * Solo para pruebas (MainActivity lo fija en builds debug): salta los N primeros modelos de
     * la cadena para ejercitar los de reserva (1 salta Cloudflare; 2, también FLUX 3).
     */
    var debugSkipProviders = 0

    // Extensión neutra: según el modelo, la imagen llega en PNG o JPEG (BitmapFactory detecta cuál)
    private fun cacheFile(context: Context, stage: Int) =
        File(context.filesDir, "$CACHE_DIR/stage_$stage.img")

    /** Devuelve el fondo guardado para este stage, o null si aún no existe. */
    suspend fun loadCached(context: Context, stage: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = cacheFile(context, stage)
        if (!file.exists()) return@withContext null
        BitmapFactory.decodeFile(file.path)?.asImageBitmap()
            .also { Log.d(TAG, "Fondo del stage $stage cargado de caché") }
    }

    /**
     * Boceto del nivel listo para pintarlo en pantalla. Lo usa el modo dev para ver la estructura
     * de cada nivel, tal y como la recibirían los modelos, sin generar ninguna imagen.
     */
    fun sketch(level: LevelSpec): ImageBitmap = sketchBitmap(level, 1080, 1920).asImageBitmap()

    /** Boceto en PNG, como se envía a los modelos. */
    private fun sketchFor(level: LevelSpec, w: Int = 576, h: Int = 1024): ByteArray {
        val bmp = sketchBitmap(level, w, h)
        return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
            .also { bmp.recycle() }
    }

    /** Boceto 9:16 con la composición del nivel: el modelo lo respeta al "editarlo". */
    private fun sketchBitmap(level: LevelSpec, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun fill(color: Int, l: Float, t: Float, r: Float, b: Float) {
            p.color = color; c.drawRect(l * w, t * h, r * w, b * h, p)
        }
        c.drawColor(0xFF281E32.toInt())                                   // feria de fondo
        fill(0xFFAA2828.toInt(), 0f, 0f, 1f, 0.12f)                        // toldo
        val stripe = w / 9
        for (i in 0 until w step stripe) { p.color = 0xFFE6DCD2.toInt(); c.drawRect(i.toFloat(), 0f, i + stripe / 2f, 0.12f * h, p) }
        fill(0xFF78502D.toInt(), 0.06f, 0.12f, 0.94f, LevelManager.COUNTER_V) // pared/tablero
        fill(0xFF5A371E.toInt(), 0f, LevelManager.COUNTER_V, 1f, 1f)           // mostrador
        fill(0xFFC8A05A.toInt(), 0f, LevelManager.COUNTER_V - 0.004f, 1f, LevelManager.COUNTER_V + 0.004f)
        // Obstáculos, todos en el mismo color claro: tablones, tablones inclinados y clavijas
        val tan = 0xFFD2B48C.toInt()
        level.obstacles.forEach { fill(tan, it.u, it.v, it.u + it.w, it.v + it.h) }
        p.color = tan
        p.strokeCap = Paint.Cap.ROUND // puntas redondas, como las ve la física
        level.slopes.forEach {
            p.strokeWidth = it.h * h
            c.drawLine(it.u1 * w, it.v1 * h, it.u2 * w, it.v2 * h, p)
        }
        level.pegs.forEach { c.drawCircle(it.u * w, it.v * h, it.r * w, p) }
        // Figuras geométricas: bloques de madera del mismo color, con sus lados rectos
        level.shapes.forEach { shape ->
            val path = android.graphics.Path()
            shape.vertices().forEachIndexed { i, (u, v) -> if (i == 0) path.moveTo(u * w, v * h) else path.lineTo(u * w, v * h) }
            path.close()
            c.drawPath(path, p)
        }
        // Rebotadores: discos verdes, para que no se confundan con las clavijas ni con el agujero
        p.color = BUMPER_COLOR
        level.bumpers.forEach { c.drawCircle(it.u * w, it.v * h, it.r * w, p) }
        // Portal: dos aros, uno azul y otro naranja, con la pared a la vista por dentro
        level.portal?.let {
            p.style = Paint.Style.STROKE
            p.strokeWidth = it.r * w * 0.3f
            p.color = PORTAL_COLOR_A; c.drawCircle(it.u1 * w, it.v1 * h, it.r * w * 0.85f, p)
            p.color = PORTAL_COLOR_B; c.drawCircle(it.u2 * w, it.v2 * h, it.r * w * 0.85f, p)
            p.style = Paint.Style.FILL
        }
        val cx = level.holeU * w
        val cy = level.holeV * h
        val r = level.holeR * w
        p.color = 0xFFC83C32.toInt(); c.drawCircle(cx, cy, r * LevelManager.HOLE_RING, p) // aro pintado
        p.color = 0xFF050505.toInt(); c.drawCircle(cx, cy, r, p)          // boca del agujero
        return bmp
    }

    /** Puntuación de [HoleCheck] para una imagen codificada, o null si no se puede decodificar. */
    private fun holeScore(bytes: ByteArray, level: LevelSpec): Float? {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return HoleCheck.darkFraction(pixels, bitmap.width, bitmap.height, level).also { bitmap.recycle() }
    }

    /**
     * Genera el fondo del nivel a partir de su boceto, probando los modelos en orden hasta que
     * una imagen tenga el agujero en su sitio ([HoleCheck]); la guarda en caché y la devuelve.
     * Si ninguna lo consigue se usa la mejor; si ningún modelo devuelve imagen, lanza el último error.
     */
    suspend fun generate(context: Context, level: LevelSpec): ImageBitmap = withContext(Dispatchers.IO) {
        val stage = level.stage
        val started = System.currentTimeMillis()
        val sketch = Base64.encodeToString(sketchFor(level), Base64.NO_WRAP)

        val result = GenerationChain.run(
            providers = providers(level, sketch).drop(debugSkipProviders),
            minScore = HoleCheck.MIN_DARK_FRACTION,
            log = { Log.d(TAG, "Stage $stage: $it") },
            score = { holeScore(it, level) },
        )
        if (!result.accepted) {
            Log.w(TAG, "Stage $stage: ningún modelo dejó el agujero en su sitio; uso el mejor " +
                "(${result.provider}, ${"%.0f".format(result.score * 100)} %)")
        }
        cacheFile(context, stage).apply { parentFile?.mkdirs() }.writeBytes(result.bytes)
        Log.d(TAG, "Fondo del stage $stage listo con ${result.provider} " +
            "(${result.bytes.size / 1024} KB, ${System.currentTimeMillis() - started} ms)")
        BitmapFactory.decodeByteArray(result.bytes, 0, result.bytes.size).asImageBitmap()
    }

    /** Ejecuta la petición y devuelve el cuerpo; lanza excepción con el error de la API si falla. */
    private fun call(request: Request, errorMessage: (JSONObject) -> String?): String =
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                Log.e(TAG, "HTTP ${resp.code} de ${request.url.host}: ${text.take(500)}")
                val msg = runCatching { errorMessage(JSONObject(text)) }.getOrNull() ?: text.take(200)
                throw IllegalStateException("HTTP ${resp.code}: $msg")
            }
            text
        }

    /**
     * FLUX.2 klein en Cloudflare Workers AI: una sola llamada multipart con el prompt y el boceto
     * como imagen de referencia ("input_image_0"); la imagen llega en base64. Los pasos son fijos (4).
     */
    private fun requestCloudflare(cfg: Config, token: String, level: LevelSpec): ByteArray {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("prompt", BackgroundPrompts.klein(level))
            .addFormDataPart("input_image_0", "sketch.png",
                sketchFor(level, CLOUDFLARE_SKETCH_W, CLOUDFLARE_SKETCH_H).toRequestBody(PNG))
            .addFormDataPart("width", "576")
            .addFormDataPart("height", "1024")
            .build()
        val text = call(
            Request.Builder()
                .url("${cfg.cloudflareUrl}/${cfg.cloudflareAccount}/ai/run/${cfg.cloudflareModel}")
                .header("Authorization", "Bearer $token").post(form).build()
        ) { it.getJSONArray("errors").getJSONObject(0).getString("message") }

        val json = JSONObject(text)
        val b64 = (json.optJSONObject("result") ?: json).optString("image")
        if (b64.isEmpty()) throw IllegalStateException("La respuesta no trae imagen: ${text.take(300)}")
        return Base64.decode(b64, Base64.DEFAULT)
    }

    /**
     * FLUX 3 Image (Black Forest Labs): boceto como imagen de referencia + cajas en el
     * prompt. La API es asíncrona: se envía la tarea y se consulta polling_url hasta "Ready".
     */
    private suspend fun requestBfl(cfg: Config, endpoint: String, apiKey: String, level: LevelSpec, sketch: String): ByteArray {
        val body = JSONObject()
            .put("prompt", BackgroundPrompts.flux(level))
            .put("images", JSONArray().put(sketch))
            .put("aspect_ratio", "9:16")
            .put("resolution", "1k")
            .toString()
        val bflError = { json: JSONObject -> json.opt("detail")?.toString() }
        val submitted = JSONObject(call(
            Request.Builder().url("${cfg.bflUrl}/$endpoint").header("x-key", apiKey)
                .post(body.toRequestBody(JSON)).build(), bflError))
        val pollingUrl = submitted.getString("polling_url")

        val deadline = System.currentTimeMillis() + cfg.pollTimeoutMs
        while (true) {
            delay(cfg.pollIntervalMs)
            val result = JSONObject(call(
                Request.Builder().url(pollingUrl).header("x-key", apiKey).build(), bflError))
            when (val status = result.optString("status")) {
                "Pending", "Reasoning", "Generating" ->
                    check(System.currentTimeMillis() < deadline) { "$endpoint: tiempo de espera agotado" }
                "Ready" -> {
                    // La URL del resultado caduca pronto y no debe recibir la API key
                    val url = result.getJSONObject("result").getString("sample")
                    return client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                        check(resp.isSuccessful) { "$endpoint: HTTP ${resp.code} al descargar la imagen" }
                        resp.body?.bytes() ?: error("$endpoint: imagen vacía")
                    }
                }
                else -> error("$endpoint: $status ${result.opt("details") ?: ""}".trim())
            }
        }
    }

    /** Gemini: boceto + prompt (con las cajas en el texto) en una sola llamada; la imagen llega en base64. */
    private fun requestGemini(cfg: Config, apiKey: String, level: LevelSpec, sketch: String): ByteArray {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
                .put(JSONObject().put("inlineData",
                    JSONObject().put("mimeType", "image/png").put("data", sketch)))
                .put(JSONObject().put("text", BackgroundPrompts.gemini(level))))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("IMAGE"))
                .put("imageConfig", JSONObject().put("aspectRatio", "9:16")))
            .toString()
        val text = call(
            Request.Builder().url(cfg.geminiUrl).header("x-goog-api-key", apiKey)
                .post(body.toRequestBody(JSON)).build()
        ) { it.getJSONObject("error").getString("message") }

        val parts = JSONObject(text).getJSONArray("candidates")
            .getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        val b64 = (0 until parts.length())
            .map { parts.getJSONObject(it) }
            .firstNotNullOfOrNull { it.optJSONObject("inlineData")?.optString("data") }
            ?: throw IllegalStateException("La respuesta no trae imagen: ${text.take(300)}")
        return Base64.decode(b64, Base64.DEFAULT)
    }
}

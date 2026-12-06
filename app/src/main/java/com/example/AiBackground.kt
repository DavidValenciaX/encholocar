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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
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
 * Se prueban varios modelos en orden (ver [providers]): si uno falla o su imagen no deja el
 * agujero en su sitio, se pasa al siguiente.
 *
 * PROTOTIPO: las API keys van dentro del APK (BuildConfig) y se pueden extraer.
 * Antes de publicar, mover estas llamadas a un backend (p. ej. una Cloud Function).
 */
object AiBackground {
    private const val TAG = "Encholocar"
    // Cambiar PROMPT_VERSION invalida los fondos guardados (p. ej. al cambiar prompts o modelos).
    // También se invalidan al cambiar LevelManager.LAYOUT_VERSION: el agujero estaría en otro sitio.
    private const val PROMPT_VERSION = 5
    private const val CACHE_DIR = "backgrounds_l${LevelManager.LAYOUT_VERSION}_p$PROMPT_VERSION"
    private const val BFL_URL = "https://api.bfl.ai/v1"
    private const val GEMINI_MODEL = "gemini-3.1-flash-image"
    private const val GEMINI_URL =
        "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent"
    private const val KEY_PLACEHOLDER = "PON_AQUI_TU_CLAVE"
    private val JSON = "application/json".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    /** Un modelo de la cadena: [attempts] intentos si el agujero no cae en su sitio. */
    private class Provider(
        val name: String,
        val keyName: String,
        val key: String,
        val attempts: Int,
        val request: suspend (key: String, level: LevelSpec, sketch: String) -> ByteArray,
    )

    /**
     * Orden de preferencia, según una comparación con 6 niveles (dic. 2026):
     *  1. FLUX 3 Image Klein, boceto + cajas: agujero y tablones exactos, sin añadidos, ~10 s, ~$0.009.
     *  2. FLUX 3 Image, boceto + cajas: igual de preciso pero ~35 s y ~$0.048; a veces inventa texto.
     *  3. Gemini 3.1 Flash Image, solo boceto: ~10 s, ~$0.067; a veces añade huecos o repisas.
     */
    private val providers = listOf(
        Provider("FLUX 3 Klein", "BFL_API_KEY", BuildConfig.BFL_API_KEY, attempts = 2) { key, level, sketch ->
            requestBfl("flux-3-image-klein", key, level, sketch)
        },
        Provider("FLUX 3", "BFL_API_KEY", BuildConfig.BFL_API_KEY, attempts = 1) { key, level, sketch ->
            requestBfl("flux-3-image", key, level, sketch)
        },
        Provider("Gemini 3.1 Flash", "GEMINI_API_KEY", BuildConfig.GEMINI_API_KEY, attempts = 1) { key, level, sketch ->
            requestGemini(key, level, sketch)
        },
    )

    /**
     * Solo para pruebas (MainActivity lo fija en builds debug): salta los N primeros modelos de
     * la cadena para ejercitar los de reserva.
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

    /** Boceto 9:16 con la composición del nivel: el modelo lo respeta al "editarlo". */
    private fun sketchFor(level: LevelSpec): ByteArray {
        val w = 576
        val h = 1024
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun fill(color: Int, l: Float, t: Float, r: Float, b: Float) {
            p.color = color; c.drawRect(l * w, t * h, r * w, b * h, p)
        }
        c.drawColor(0xFF281E32.toInt())                                   // feria de fondo
        fill(0xFFAA2828.toInt(), 0f, 0f, 1f, 0.12f)                        // toldo
        for (i in 0 until w step 64) { p.color = 0xFFE6DCD2.toInt(); c.drawRect(i.toFloat(), 0f, i + 32f, 0.12f * h, p) }
        fill(0xFF78502D.toInt(), 0.06f, 0.12f, 0.94f, LevelManager.COUNTER_V) // pared/tablero
        fill(0xFF5A371E.toInt(), 0f, LevelManager.COUNTER_V, 1f, 1f)           // mostrador
        fill(0xFFC8A05A.toInt(), 0f, LevelManager.COUNTER_V - 0.004f, 1f, LevelManager.COUNTER_V + 0.004f)
        level.obstacles.forEach { fill(0xFFD2B48C.toInt(), it.u, it.v, it.u + it.w, it.v + it.h) }
        val cx = level.holeU * w
        val cy = level.holeV * h
        val r = level.holeR * w
        p.color = 0xFFC83C32.toInt(); c.drawCircle(cx, cy, r * 1.5f, p)  // aro pintado
        p.color = 0xFF050505.toInt(); c.drawCircle(cx, cy, r, p)          // boca del agujero
        return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
            .also { bmp.recycle() }
    }

    /**
     * Genera el fondo del nivel a partir de su boceto, probando los [providers] en orden hasta
     * que una imagen tenga el agujero en su sitio ([HoleCheck]). Si ninguna lo consigue se usa la
     * mejor; si ningún modelo devuelve imagen, lanza la última excepción.
     */
    suspend fun generate(context: Context, level: LevelSpec): ImageBitmap = withContext(Dispatchers.IO) {
        val stage = level.stage
        val started = System.currentTimeMillis()
        val sketch = Base64.encodeToString(sketchFor(level), Base64.NO_WRAP)

        var best: Pair<ByteArray, Bitmap>? = null
        var bestScore = -1f
        var bestProvider = ""
        var lastError: Exception? = null

        chain@ for (provider in providers.drop(debugSkipProviders)) {
            if (provider.key.isBlank() || provider.key == KEY_PLACEHOLDER) {
                Log.w(TAG, "${provider.name}: ${provider.keyName} no configurada en .env; se omite")
                continue
            }
            for (attempt in 1..provider.attempts) {
                Log.d(TAG, "Generando fondo del stage $stage con ${provider.name} (intento $attempt)...")
                val bytes = try {
                    provider.request(provider.key, level, sketch)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Fallo de la API (sin saldo, límite, red...): reintentar el mismo no suele ayudar
                    Log.e(TAG, "${provider.name} falló: ${e.message}; paso al siguiente modelo")
                    lastError = e
                    continue@chain
                }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap == null) {
                    Log.e(TAG, "${provider.name}: no se pudo decodificar la imagen")
                    lastError = IllegalStateException("${provider.name}: imagen no decodificable")
                    continue@chain
                }
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val score = HoleCheck.darkFraction(pixels, bitmap.width, bitmap.height, level)
                Log.d(TAG, "Stage $stage, ${provider.name} intento $attempt: " +
                    "${"%.0f".format(score * 100)} % oscuro en el objetivo")
                if (score > bestScore) {
                    best?.second?.recycle()
                    best = bytes to bitmap
                    bestScore = score
                    bestProvider = provider.name
                } else {
                    bitmap.recycle()
                }
                if (score >= HoleCheck.MIN_DARK_FRACTION) break@chain
            }
        }

        val (bytes, bitmap) = best
            ?: throw (lastError ?: IllegalStateException("No hay ninguna API key configurada en .env"))
        if (bestScore < HoleCheck.MIN_DARK_FRACTION) {
            Log.w(TAG, "Stage $stage: ningún modelo dejó el agujero en su sitio; uso el mejor " +
                "($bestProvider, ${"%.0f".format(bestScore * 100)} %)")
        }
        cacheFile(context, stage).apply { parentFile?.mkdirs() }.writeBytes(bytes)
        Log.d(TAG, "Fondo del stage $stage listo con $bestProvider (${bytes.size / 1024} KB, " +
            "${System.currentTimeMillis() - started} ms)")
        bitmap.asImageBitmap()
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
     * FLUX 3 Image / Klein (Black Forest Labs): boceto como imagen de referencia + cajas en el
     * prompt. La API es asíncrona: se envía la tarea y se consulta polling_url hasta "Ready".
     */
    private suspend fun requestBfl(endpoint: String, apiKey: String, level: LevelSpec, sketch: String): ByteArray {
        val body = JSONObject()
            .put("prompt", BackgroundPrompts.flux(level))
            .put("images", JSONArray().put(sketch))
            .put("aspect_ratio", "9:16")
            .put("resolution", "1k")
            .toString()
        val bflError = { json: JSONObject -> json.opt("detail")?.toString() }
        val submitted = JSONObject(call(
            Request.Builder().url("$BFL_URL/$endpoint").header("x-key", apiKey)
                .post(body.toRequestBody(JSON)).build(), bflError))
        val pollingUrl = submitted.getString("polling_url")

        val deadline = System.currentTimeMillis() + 120_000
        while (true) {
            delay(1500)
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

    /** Gemini: boceto + prompt en una sola llamada; la imagen llega en base64. */
    private fun requestGemini(apiKey: String, level: LevelSpec, sketch: String): ByteArray {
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
            Request.Builder().url(GEMINI_URL).header("x-goog-api-key", apiKey)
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

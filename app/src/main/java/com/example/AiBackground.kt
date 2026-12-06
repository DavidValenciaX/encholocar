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
 * Genera fondos de nivel con Gemini y los guarda en caché por stage.
 *
 * PROTOTIPO: la API key va dentro del APK (BuildConfig.GEMINI_API_KEY) y se puede extraer.
 * Antes de publicar, mover esta llamada a un backend (p. ej. una Cloud Function).
 */
object AiBackground {
    private const val TAG = "Encholocar"
    // Cambiar PROMPT_VERSION invalida los fondos guardados (p. ej. al cambiar el prompt).
    // También se invalidan al cambiar LevelManager.LAYOUT_VERSION: el agujero estaría en otro sitio.
    private const val PROMPT_VERSION = 4
    private const val CACHE_DIR = "backgrounds_l${LevelManager.LAYOUT_VERSION}_p$PROMPT_VERSION"
    // En pruebas, gemini-3.1-flash-image respeta la composición del boceto con buena calidad;
    // gemini-2.5-flash-image da imágenes más planas.
    private const val MODEL = "gemini-3.1-flash-image"
    private const val URL =
        "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private fun cacheFile(context: Context, stage: Int) =
        File(context.filesDir, "$CACHE_DIR/stage_$stage.png")

    /** Devuelve el fondo guardado para este stage, o null si aún no existe. */
    suspend fun loadCached(context: Context, stage: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = cacheFile(context, stage)
        if (!file.exists()) return@withContext null
        BitmapFactory.decodeFile(file.path)?.asImageBitmap()
            .also { Log.d(TAG, "Fondo del stage $stage cargado de caché") }
    }

    /** Ambientaciones del puesto de feria; cada stage usa una (se repiten de forma cíclica). */
    private val THEMES = listOf(
        "a classic red-and-white striped booth at dusk, warm bulb lights, plush prizes hanging",
        "a rustic weathered wooden booth with hand-painted cartoon faces, golden hour sunlight",
        "a neon-lit night arcade booth with glowing tubes in pink and cyan, rainy reflections",
        "a seaside boardwalk booth, pastel colors, ocean and pier lights in the background",
        "a spooky Halloween fair booth with carved pumpkins, purple lights and fog",
        "a snowy winter-market booth with garlands, fairy lights and falling snow",
        "a pirate-themed booth made of ship planks, ropes, barrels and treasure prizes",
        "a retro space-age booth with chrome, rockets and starry night sky",
        "a tropical tiki booth with bamboo, palm leaves and torches at sunset",
        "a Wild West fair booth with wanted-poster style decorations and dusty light",
    )

    fun themeFor(stage: Int) = THEMES[(stage - 1).mod(THEMES.size)]

    /**
     * Prompt para convertir el boceto del nivel en el fondo final. Basado en
     * "Crea una imagen 'Ball toss game' desde una perspectiva POV", pero atado al boceto:
     * sin boceto el modelo pone el objetivo donde quiere (casi siempre en el centro).
     */
    fun promptFor(level: LevelSpec): String {
        val obstacles = if (level.obstacles.isEmpty()) "" else
            "Each light-tan horizontal bar is a short, separate wooden plank floating in front of " +
                "the wall: keep every one at exactly its position, length and thickness, with both " +
                "ends visible; it must not extend into a full-width shelf, and nothing rests on it. "
        return "Turn this rough color sketch into a finished, photorealistic, highly detailed " +
            "image while keeping its composition EXACTLY: every element must stay in the same " +
            "place and size as in the sketch. " +
            "Scene: first-person POV of a carnival \"ball toss\" game, ${themeFor(level.stage)}. " +
            "The player stands at the counter (the bottom band of the sketch) looking at the back wall. " +
            "The back wall must be richly decorated: painted artwork and patterns, colorful trim, " +
            "prizes on the side shelves; never a plain empty wall. " +
            "The black disk with the red ring is the one and only target: render it as a dark round " +
            "hole or opening (for example a hole cut through the painted board, the open mouth of a " +
            "bucket or of a funny painted face) at EXACTLY that position and size. Do not move it, " +
            "do not add other holes or targets. " +
            obstacles +
            "Add booth details around it (prizes, lights, decorations, a crowd far behind) without " +
            "covering the target. No balls anywhere, no hands, no readable text or numbers."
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

    /** Intentos máximos por fondo: si el agujero no cae en su sitio, se vuelve a generar. */
    private const val MAX_ATTEMPTS = 3

    /**
     * Genera el fondo del nivel con Gemini a partir de su boceto, comprueba que el agujero de la
     * imagen coincide con el del nivel (si no, reintenta), lo guarda en caché y lo devuelve.
     * Lanza excepción si la API falla.
     */
    suspend fun generate(context: Context, level: LevelSpec): ImageBitmap = withContext(Dispatchers.IO) {
        val stage = level.stage
        val apiKey = BuildConfig.GEMINI_API_KEY
        require(apiKey.isNotBlank() && apiKey != "PON_AQUI_TU_CLAVE") {
            "GEMINI_API_KEY no configurada en .env"
        }

        val started = System.currentTimeMillis()
        var best: Pair<ByteArray, Bitmap>? = null
        var bestScore = -1f
        for (attempt in 1..MAX_ATTEMPTS) {
            Log.d(TAG, "Generando fondo del stage $stage con $MODEL (intento $attempt)...")
            val bytes = requestImage(apiKey, level)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw IllegalStateException("No se pudo decodificar la imagen")
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val score = HoleCheck.darkFraction(pixels, bitmap.width, bitmap.height, level)
            Log.d(TAG, "Stage $stage intento $attempt: ${"%.0f".format(score * 100)} % oscuro en el objetivo")
            if (score > bestScore) {
                best?.second?.recycle()
                best = bytes to bitmap
                bestScore = score
            } else {
                bitmap.recycle()
            }
            if (score >= HoleCheck.MIN_DARK_FRACTION) break
        }
        if (bestScore < HoleCheck.MIN_DARK_FRACTION) {
            Log.w(TAG, "Stage $stage: ningún intento dejó el agujero en su sitio; uso el mejor " +
                "(${"%.0f".format(bestScore * 100)} %)")
        }

        val (bytes, bitmap) = best!!
        cacheFile(context, stage).apply { parentFile?.mkdirs() }.writeBytes(bytes)
        Log.d(TAG, "Fondo del stage $stage listo (${bytes.size / 1024} KB, " +
            "${System.currentTimeMillis() - started} ms)")
        bitmap.asImageBitmap()
    }

    /** Una llamada a Gemini: boceto + prompt -> PNG. */
    private fun requestImage(apiKey: String, level: LevelSpec): ByteArray {
        val sketch = Base64.encodeToString(sketchFor(level), Base64.NO_WRAP)
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
                .put(JSONObject().put("inlineData",
                    JSONObject().put("mimeType", "image/png").put("data", sketch)))
                .put(JSONObject().put("text", promptFor(level))))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("IMAGE"))
                .put("imageConfig", JSONObject().put("aspectRatio", "9:16")))
            .toString()

        val request = Request.Builder()
            .url(URL)
            .header("x-goog-api-key", apiKey)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        val text = client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                Log.e(TAG, "Gemini HTTP ${resp.code}: $text")
                val msg = runCatching {
                    JSONObject(text).getJSONObject("error").getString("message")
                }.getOrDefault(text.take(200))
                throw IllegalStateException("HTTP ${resp.code}: $msg")
            }
            text
        }

        val parts = JSONObject(text).getJSONArray("candidates")
            .getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        val b64 = (0 until parts.length())
            .map { parts.getJSONObject(it) }
            .firstNotNullOfOrNull { it.optJSONObject("inlineData")?.optString("data") }
            ?: throw IllegalStateException("La respuesta no trae imagen: ${text.take(300)}")
        return Base64.decode(b64, Base64.DEFAULT)
    }
}

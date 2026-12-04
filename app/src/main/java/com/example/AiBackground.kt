package com.example

import android.content.Context
import android.graphics.BitmapFactory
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
    private const val MODEL = "gemini-2.5-flash-image"
    private const val URL =
        "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private fun cacheFile(context: Context, stage: Int) =
        File(context.filesDir, "backgrounds/stage_$stage.png")

    /** Devuelve el fondo guardado para este stage, o null si aún no existe. */
    suspend fun loadCached(context: Context, stage: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = cacheFile(context, stage)
        if (!file.exists()) return@withContext null
        BitmapFactory.decodeFile(file.path)?.asImageBitmap()
            .also { Log.d(TAG, "Fondo del stage $stage cargado de caché") }
    }

    /** Genera el fondo con Gemini, lo guarda en caché y lo devuelve. Lanza excepción si falla. */
    suspend fun generate(context: Context, stage: Int): ImageBitmap = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        require(apiKey.isNotBlank() && apiKey != "PON_AQUI_TU_CLAVE") {
            "GEMINI_API_KEY no configurada en .env"
        }

        val prompt = "Vertical mobile game background for level $stage of a minigolf-like " +
            "slingshot game. Atmospheric, colorful, slightly dark so a yellow ball and a black " +
            "hole stand out. Theme varies with the level number. No text, no UI, no characters."

        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("IMAGE"))
                .put("imageConfig", JSONObject().put("aspectRatio", "9:16")))
            .toString()

        val request = Request.Builder()
            .url(URL)
            .header("x-goog-api-key", apiKey)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        Log.d(TAG, "Generando fondo del stage $stage con $MODEL...")
        val started = System.currentTimeMillis()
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

        val bytes = Base64.decode(b64, Base64.DEFAULT)
        cacheFile(context, stage).apply { parentFile?.mkdirs() }.writeBytes(bytes)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IllegalStateException("No se pudo decodificar la imagen")
        Log.d(TAG, "Fondo del stage $stage listo (${bytes.size / 1024} KB, " +
            "${System.currentTimeMillis() - started} ms)")
        bitmap.asImageBitmap()
    }
}

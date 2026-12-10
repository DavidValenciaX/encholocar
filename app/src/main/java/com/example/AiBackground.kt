package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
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
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Genera con IA lo que el juego no dibuja por sí mismo, y lo guarda en caché:
 *  - el fondo de cada stage: el puesto vacío con su mural ([generate]);
 *  - la textura de cada material ([generateTextures]), que se comparte entre stages.
 * El agujero y los obstáculos NO van en la imagen: los pinta el juego encima (ver [Sprites]).
 *
 * Se prueban tres modelos en orden (ver [providers]); si uno falla se pasa al siguiente. La
 * lógica de la cadena está en [GenerationChain].
 *
 * PROTOTIPO: las API keys van dentro del APK (BuildConfig) y se pueden extraer.
 * Antes de publicar, mover estas llamadas a un backend (p. ej. una Cloud Function).
 */
object AiBackground {
    private const val TAG = "Encholocar"
    // Cambiar PROMPT_VERSION invalida los fondos y texturas guardados (p. ej. al cambiar prompts
    // o modelos). Ya no dependen de LevelManager.LAYOUT_VERSION: en la imagen no hay nada del nivel.
    private const val PROMPT_VERSION = 12
    private const val CACHE_DIR = "backgrounds_p$PROMPT_VERSION"
    // Las texturas tienen además su versión, para poder cambiarlas sin tirar los fondos
    private const val TEXTURE_VERSION = 2
    private const val TEXTURE_DIR = "textures_p${PROMPT_VERSION}_t$TEXTURE_VERSION"
    private const val GEMINI_MODEL = "gemini-3.1-flash-image"
    private val JSON = "application/json".toMediaType()
    private val PNG = "image/png".toMediaType()
    /** Cloudflare exige imágenes de entrada de 512 px como mucho: el boceto va a 288x512 (9:16). */
    const val CLOUDFLARE_SKETCH_W = 288
    const val CLOUDFLARE_SKETCH_H = 512
    /** Lado de las texturas, cuadradas. */
    const val TEXTURE_SIZE = 512

    /** Direcciones y claves de las APIs. Los tests lo sustituyen para apuntar a un servidor falso. */
    data class Config(
        val bflUrl: String = "https://api.bfl.ai/v1",
        val geminiUrl: String =
            "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent",
        val cloudflareUrl: String = "https://api.cloudflare.com/client/v4/accounts",
        val cloudflareModel: String = "@cf/black-forest-labs/flux-2-klein-4b",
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

    /** Texturas de los materiales; la que no se haya podido generar es null y se pinta en color liso. */
    class Textures(val wood: ImageBitmap? = null, val rubber: ImageBitmap? = null, val metal: ImageBitmap? = null) {
        operator fun get(material: Material) = when (material) {
            Material.WOOD -> wood
            Material.RUBBER -> rubber
            Material.METAL -> metal
        }
        val complete get() = Material.entries.all { get(it) != null }

        companion object {
            val NONE = Textures()
        }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    /** Una petición de imagen: el texto, un boceto opcional de referencia y el formato. */
    private class Job(val prompt: String, val sketch: ((w: Int, h: Int) -> ByteArray)?, val square: Boolean)

    /**
     * Orden de preferencia:
     *  1. FLUX.2 klein 4B en Cloudflare Workers AI: ~$0.0012 por fondo y con una cuota diaria
     *     gratuita (10 000 "neurons"). No sabe colocar agujeros ni tablones (los movía o los
     *     inventaba, igual que klein 9B), pero ya no hace falta: solo pinta el puesto vacío.
     *  2. FLUX 3 Image (Black Forest Labs): ~$0.048 por imagen.
     *  3. Gemini 3.1 Flash Image: ~$0.067 por imagen.
     */
    private fun providers(job: Job): List<GenerationChain.Provider> {
        val cfg = config
        // Sin id de cuenta no se puede llamar a Cloudflare: se trata como si faltara la clave
        val accountMissing = cfg.cloudflareAccount.isBlank() || cfg.cloudflareAccount == GenerationChain.KEY_PLACEHOLDER
        return listOf(
            GenerationChain.Provider(
                "FLUX.2 klein (Cloudflare)", "CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID",
                if (accountMissing) "" else cfg.cloudflareToken, attempts = 1,
            ) { token -> requestCloudflare(cfg, token, job) },
            GenerationChain.Provider("FLUX 3", "BFL_API_KEY", cfg.bflKey, attempts = 1) { key ->
                requestBfl(cfg, "flux-3-image", key, job)
            },
            GenerationChain.Provider("Gemini 3.1 Flash", "GEMINI_API_KEY", cfg.geminiKey, attempts = 1) { key ->
                requestGemini(cfg, key, job)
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

    private fun textureFile(context: Context, material: Material, stage: Int) =
        File(context.filesDir, "$TEXTURE_DIR/${Sprites.cacheName(material, stage)}")

    /**
     * Lee una imagen de la caché, o null si no se puede decodificar. Se leen los bytes y se cierra
     * el archivo antes de decodificar: con `decodeFile` el archivo puede quedar abierto (pasa en
     * los tests en Windows) y entonces no se puede sustituir por una imagen regenerada.
     */
    private fun decodeCached(file: File): ImageBitmap? {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }

    /** Devuelve el fondo guardado para este stage, o null si aún no existe. */
    suspend fun loadCached(context: Context, stage: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = cacheFile(context, stage)
        if (!file.exists()) return@withContext null
        val image = decodeCached(file)
        if (image == null) Log.w(TAG, "El fondo guardado del stage $stage no se puede leer; se generará otro")
        else Log.d(TAG, "Fondo del stage $stage cargado de caché")
        image
    }

    /**
     * Guarda [bytes] en [file] sin que nunca quede a medias: se escriben en un archivo temporal de
     * la misma carpeta y luego se mueve encima del definitivo de una vez. Si la app se cierra a
     * mitad, o dos escriben la misma imagen a la vez, el archivo definitivo es siempre una imagen
     * entera (la anterior o la nueva). Un archivo truncado se podría decodificar a medias, con una
     * franja gris, y se quedaría en la caché para siempre.
     *
     * [write] solo se sustituye en los tests, para simular un fallo a mitad de escritura.
     */
    internal fun saveAtomically(file: File, bytes: ByteArray, write: (File, ByteArray) -> Unit = File::writeBytes) {
        val dir = file.parentFile ?: error("${file.path} no tiene carpeta")
        dir.mkdirs()
        val tmp = File.createTempFile(file.name, ".tmp", dir)
        try {
            write(tmp, bytes)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } else {
                // Antes de Android 8 no hay java.nio.file; en Android, renameTo ya sustituye el
                // archivo de destino de una vez
                check(tmp.renameTo(file)) { "No se pudo guardar ${file.name}" }
            }
        } finally {
            tmp.delete()
        }
    }

    /**
     * Boceto del puesto vacío listo para pintarlo en pantalla: es el fondo del modo dev, sin
     * generar ninguna imagen. Los elementos del nivel los dibuja el juego encima, como siempre.
     */
    fun sketch(): ImageBitmap = boothSketch(1080, 1920).asImageBitmap()

    private fun sketchPng(w: Int, h: Int): ByteArray {
        val bmp = boothSketch(w, h)
        return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
            .also { bmp.recycle() }
    }

    /** Boceto 9:16 del puesto vacío (toldo, pared y mostrador): fija el encuadre del fondo. */
    private fun boothSketch(w: Int, h: Int): Bitmap {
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
        return bmp
    }

    /** Recorre la cadena de modelos y devuelve la primera imagen que se pueda decodificar. */
    private suspend fun run(job: Job, what: String): ByteArray {
        val result = GenerationChain.run(
            providers = providers(job).drop(debugSkipProviders),
            minScore = 0f,
            log = { Log.d(TAG, "$what: $it") },
            // No hay nada que comprobar en la imagen: basta con que sea una imagen
            score = { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { it.recycle(); 1f } },
        )
        Log.d(TAG, "$what: listo con ${result.provider} (${result.bytes.size / 1024} KB)")
        return result.bytes
    }

    /** Stages que ya tienen fondo guardado, de menor a mayor. No llama a ningún modelo. */
    suspend fun cachedStages(context: Context): List<Int> = withContext(Dispatchers.IO) {
        File(context.filesDir, CACHE_DIR).list().orEmpty()
            .mapNotNull { it.removePrefix("stage_").removeSuffix(".img").toIntOrNull() }
            .sorted()
    }

    // Imágenes que se están generando, por archivo de caché: quien pida una que ya está en camino
    // (el juego al llegar a un stage que se adelantaba con [prepare]) espera esa misma petición en
    // vez de pagar otra. Corren fuera de quien las pide: si este deja de esperar, la imagen se
    // termina y se guarda igual, porque ya se está pagando.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = HashMap<String, Deferred<ImageBitmap>>()
    /** Veces que alguien se ha unido a una imagen que ya se estaba generando, en vez de pedirla. */
    internal val joined = AtomicInteger()

    private suspend fun shared(file: File, make: suspend () -> ImageBitmap): ImageBitmap {
        val work = synchronized(inFlight) {
            inFlight[file.path]?.let {
                joined.incrementAndGet()
                Log.d(TAG, "${file.name}: ya se está generando, se espera a esa")
            }
            inFlight.getOrPut(file.path) {
                scope.async {
                    try {
                        make()
                    } finally {
                        // Solo si sigue siendo la suya: tras [cancelPending] puede haber otra
                        val self = coroutineContext.job
                        synchronized(inFlight) { if (inFlight[file.path] === self) inFlight.remove(file.path) }
                    }
                }
            }
        }
        return work.await()
    }

    /**
     * Cancela las imágenes que se estén generando. Los tests lo llaman antes de restaurar
     * [config]: una generación que siguiera en marcha llamaría con las claves reales.
     */
    internal fun cancelPending() = synchronized(inFlight) {
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
    }

    /**
     * El fondo del stage: el guardado si existe; si no, lo genera (o espera al que ya se esté
     * generando) y lo guarda. Lanza el último error si ningún modelo devuelve una imagen.
     */
    suspend fun background(context: Context, level: LevelSpec): ImageBitmap =
        loadCached(context, level.stage) ?: shared(cacheFile(context, level.stage)) {
            loadCached(context, level.stage) ?: paint(context, level)
        }

    /**
     * Deja listos de antemano el fondo y las texturas del stage, para que al llegar a él no haya
     * que esperar a los modelos. No lanza errores (salvo la cancelación): lo que falle se vuelve
     * a intentar al llegar al stage.
     */
    suspend fun prepare(context: Context, level: LevelSpec) {
        try {
            background(context, level)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo adelantar el fondo del stage ${level.stage}: ${e.message}")
        }
        generateTextures(context, level.stage)
    }

    /**
     * Genera el fondo del stage (el puesto vacío con su mural), lo guarda en caché y lo devuelve.
     * Si ningún modelo devuelve una imagen, lanza el último error. Sirve también para regenerar
     * un fondo que ya existe: el anterior solo se sustituye cuando llega el nuevo.
     *
     * Si ese fondo ya se está generando (el juego lo adelanta con [prepare]), espera a esa misma
     * petición en vez de pagar otra: también es una imagen nueva.
     */
    suspend fun generate(context: Context, level: LevelSpec): ImageBitmap =
        shared(cacheFile(context, level.stage)) { paint(context, level) }

    /** Pide el fondo a los modelos y lo guarda. Solo a través de [shared]. */
    private suspend fun paint(context: Context, level: LevelSpec): ImageBitmap = withContext(Dispatchers.IO) {
        val stage = level.stage
        val bytes = run(Job(BackgroundPrompts.scene(stage), ::sketchPng, square = false), "Fondo del stage $stage")
        saveAtomically(cacheFile(context, stage), bytes)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
    }

    private fun cachedTexture(context: Context, material: Material, stage: Int): ImageBitmap? =
        textureFile(context, material, stage).takeIf { it.exists() }
            ?.let(::decodeCached)

    /** Texturas ya guardadas para el stage; las que falten van a null. No llama a ningún modelo. */
    suspend fun loadCachedTextures(context: Context, stage: Int): Textures = withContext(Dispatchers.IO) {
        Textures(
            cachedTexture(context, Material.WOOD, stage),
            cachedTexture(context, Material.RUBBER, stage),
            cachedTexture(context, Material.METAL, stage),
        )
    }

    /**
     * Genera las texturas que le falten al stage y devuelve todas. La madera es la del puesto del
     * stage; la goma y el metal se generan una sola vez para todo el juego. No lanza errores (salvo
     * la cancelación): la textura que no se pueda generar queda a null y se reintenta más adelante.
     */
    suspend fun generateTextures(context: Context, stage: Int): Textures = withContext(Dispatchers.IO) {
        suspend fun texture(material: Material): ImageBitmap? = cachedTexture(context, material, stage) ?: try {
            // La goma y el metal (y la madera de un mismo tipo de puesto) los comparten varios
            // stages: si otro ya la está pidiendo, se espera a esa
            shared(textureFile(context, material, stage)) {
                cachedTexture(context, material, stage) ?: newTexture(context, material, stage)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sin textura ${Sprites.cacheName(material, stage)}: ${e.message}")
            null
        }
        Textures(texture(Material.WOOD), texture(Material.RUBBER), texture(Material.METAL))
    }

    /** Pide la textura a los modelos y la guarda, sustituyendo a la que hubiera. Solo a través de [shared]. */
    private suspend fun newTexture(context: Context, material: Material, stage: Int): ImageBitmap {
        val name = Sprites.cacheName(material, stage)
        val bytes = run(Job(BackgroundPrompts.texture(material, stage), sketch = null, square = true), "Textura $name")
        saveAtomically(textureFile(context, material, stage), bytes)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
    }

    /**
     * Vuelve a generar la textura de [material] que usa el stage, aunque ya exista (pantalla de
     * administración). Si ningún modelo devuelve una imagen lanza el último error y la textura
     * anterior se conserva. Si esa textura ya se está generando, espera a esa misma petición.
     */
    suspend fun regenerateTexture(context: Context, material: Material, stage: Int): ImageBitmap =
        shared(textureFile(context, material, stage)) { newTexture(context, material, stage) }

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
     * FLUX.2 klein en Cloudflare Workers AI: una sola llamada multipart con el prompt y, si lo
     * hay, el boceto como imagen de referencia ("input_image_0"); la imagen llega en base64.
     * Los pasos son fijos (4).
     */
    private fun requestCloudflare(cfg: Config, token: String, job: Job): ByteArray {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("prompt", job.prompt)
            .addFormDataPart("width", if (job.square) "$TEXTURE_SIZE" else "576")
            .addFormDataPart("height", if (job.square) "$TEXTURE_SIZE" else "1024")
        job.sketch?.let {
            form.addFormDataPart("input_image_0", "sketch.png",
                it(CLOUDFLARE_SKETCH_W, CLOUDFLARE_SKETCH_H).toRequestBody(PNG))
        }
        val text = call(
            Request.Builder()
                .url("${cfg.cloudflareUrl}/${cfg.cloudflareAccount}/ai/run/${cfg.cloudflareModel}")
                .header("Authorization", "Bearer $token").post(form.build()).build()
        ) { it.getJSONArray("errors").getJSONObject(0).getString("message") }

        val json = JSONObject(text)
        val b64 = (json.optJSONObject("result") ?: json).optString("image")
        if (b64.isEmpty()) throw IllegalStateException("La respuesta no trae imagen: ${text.take(300)}")
        return Base64.decode(b64, Base64.DEFAULT)
    }

    private fun sketchBase64(job: Job) =
        job.sketch?.let { Base64.encodeToString(it(576, 1024), Base64.NO_WRAP) }

    /**
     * FLUX 3 Image (Black Forest Labs): prompt y, si lo hay, el boceto como imagen de referencia.
     * La API es asíncrona: se envía la tarea y se consulta polling_url hasta "Ready".
     */
    private suspend fun requestBfl(cfg: Config, endpoint: String, apiKey: String, job: Job): ByteArray {
        val body = JSONObject()
            .put("prompt", job.prompt)
            .put("aspect_ratio", if (job.square) "1:1" else "9:16")
            .put("resolution", "1k")
        sketchBase64(job)?.let { body.put("images", JSONArray().put(it)) }
        val bflError = { json: JSONObject -> json.opt("detail")?.toString() }
        val submitted = JSONObject(call(
            Request.Builder().url("${cfg.bflUrl}/$endpoint").header("x-key", apiKey)
                .post(body.toString().toRequestBody(JSON)).build(), bflError))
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

    /** Gemini: prompt y, si lo hay, el boceto, en una sola llamada; la imagen llega en base64. */
    private fun requestGemini(cfg: Config, apiKey: String, job: Job): ByteArray {
        val parts = JSONArray()
        sketchBase64(job)?.let {
            parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/png").put("data", it)))
        }
        parts.put(JSONObject().put("text", job.prompt))
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("IMAGE"))
                .put("imageConfig", JSONObject().put("aspectRatio", if (job.square) "1:1" else "9:16")))
            .toString()
        val text = call(
            Request.Builder().url(cfg.geminiUrl).header("x-goog-api-key", apiKey)
                .post(body.toRequestBody(JSON)).build()
        ) { it.getJSONObject("error").getString("message") }

        val answer = JSONObject(text).getJSONArray("candidates")
            .getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        val b64 = (0 until answer.length())
            .map { answer.getJSONObject(it) }
            .firstNotNullOfOrNull { it.optJSONObject("inlineData")?.optString("data") }
            ?: throw IllegalStateException("La respuesta no trae imagen: ${text.take(300)}")
        return Base64.decode(b64, Base64.DEFAULT)
    }
}

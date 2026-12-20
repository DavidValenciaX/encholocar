package io.github.davidvalenciax.encholocar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fondos y texturas generados con IA, que el juego no dibuja por sí mismo:
 *  - el fondo de cada stage: el puesto vacío con su mural ([background]);
 *  - la textura de cada material ([generateTextures]), que se comparte entre stages.
 * El agujero y los obstáculos NO van en la imagen: los pinta el juego encima (ver [Sprites]).
 *
 * Las imágenes las genera y las guarda el backend (`backend/`, un Worker de Cloudflare), que las
 * comparte entre todos los jugadores: la app solo dice qué stage y qué material quiere, y no lleva
 * ninguna clave de los modelos. Aquí se guardan además en una caché local, para no descargarlas
 * cada vez.
 */
object AiBackground {
    private const val TAG = "Encholocar"
    // Cambiar PROMPT_VERSION invalida los fondos y texturas guardados (p. ej. al cambiar prompts
    // o modelos). Ya no dependen de LevelManager.LAYOUT_VERSION: en la imagen no hay nada del nivel.
    private const val PROMPT_VERSION = 13
    private const val CACHE_DIR = "backgrounds_p$PROMPT_VERSION"
    // Las texturas tienen además su versión, para poder cambiarlas sin tirar los fondos
    private const val TEXTURE_VERSION = 2
    private const val TEXTURE_DIR = "textures_p${PROMPT_VERSION}_t$TEXTURE_VERSION"
    /** Marcador de `.env.example`: cuenta como si la clave no estuviera. */
    const val KEY_PLACEHOLDER = "PON_AQUI_TU_CLAVE"

    /** Dirección del backend y clave de administración. Los tests apuntan a un servidor falso. */
    data class Config(
        /** URL del Worker, p. ej. `https://encholocar-api.<cuenta>.workers.dev`. */
        val backendUrl: String = BuildConfig.BACKEND_URL,
        /** Clave de las rutas de administración (regenerar). Solo existe en builds debug. */
        val adminToken: String = BuildConfig.ADMIN_TOKEN,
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

    // Si el primer modelo falla, el backend espera a la reserva, que puede tardar un par de minutos
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(150, TimeUnit.SECONDS)
        .build()

    // Extensión neutra: según el modelo, la imagen llega en PNG o JPEG (BitmapFactory detecta cuál)
    private fun cacheFile(context: Context, stage: Int) =
        File(context.filesDir, "$CACHE_DIR/stage_$stage.img")

    private fun textureFile(context: Context, material: Material, stage: Int) =
        File(context.filesDir, "$TEXTURE_DIR/${Sprites.cacheName(material, stage)}")

    /** Archivo de caché del fondo del stage (sin [material]) o de la textura que usa. */
    private fun imageFile(context: Context, stage: Int, material: Material?) =
        material?.let { textureFile(context, it, stage) } ?: cacheFile(context, stage)

    /**
     * Marcador de una imagen que el jugador reportó ([report]): mientras exista, la imagen no se
     * muestra ni se descarga. Va junto a su archivo de caché, así que una versión nueva de los
     * prompts (otra carpeta) vuelve a mostrar imágenes nuevas.
     */
    private fun hiddenMarker(file: File) = File(file.path + ".hidden")

    /** ¿Ocultó el jugador el fondo del stage (sin [material]) o esa textura? */
    fun isHidden(context: Context, stage: Int, material: Material? = null) =
        hiddenMarker(imageFile(context, stage, material)).exists()

    /**
     * Lee una imagen de la caché, o null si no se puede decodificar. Se leen los bytes y se cierra
     * el archivo antes de decodificar: con `decodeFile` el archivo puede quedar abierto (pasa en
     * los tests en Windows) y entonces no se puede sustituir por una imagen regenerada.
     */
    private fun decodeCached(file: File): ImageBitmap? {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }

    /**
     * Devuelve el fondo guardado para este stage, o null si aún no existe. Si el jugador lo
     * reportó, el boceto del puesto en su lugar ([sketch]).
     */
    suspend fun loadCached(context: Context, stage: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = cacheFile(context, stage)
        if (hiddenMarker(file).exists()) return@withContext sketch()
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
     * El fondo del stage: el guardado si existe; si no, lo pide al backend (o espera al que ya se
     * esté pidiendo) y lo guarda. El backend lo genera si nadie lo había pedido antes. Lanza el
     * error del backend si no consigue la imagen.
     */
    suspend fun background(context: Context, level: LevelSpec): ImageBitmap = background(context, level.stage)

    /**
     * El fondo de [stage]. Solo depende del número de stage, no de la disposición del nivel: no
     * hace falta calcular el nivel para pedirlo.
     */
    suspend fun background(context: Context, stage: Int): ImageBitmap =
        loadCached(context, stage) ?: shared(cacheFile(context, stage)) {
            loadCached(context, stage) ?: download(cacheFile(context, stage), "stages/$stage/background")
        }

    /**
     * Stages que se adelantan por delante del que se juega ([prepareAhead]). Un nivel rápido se
     * gana en unos 5 s y un fondo nuevo puede tardar 15 s en generarse: con 3 de ventaja da tiempo
     * aunque se encadenen varios niveles rápidos. Más gastaría cuota en stages que quizá nadie juegue.
     */
    const val PREPARE_AHEAD = 3

    /**
     * Deja listos de antemano el fondo y las texturas del stage, para que al llegar a él no haya
     * que esperar a los modelos. No lanza errores (salvo la cancelación): lo que falle se vuelve
     * a intentar al llegar al stage.
     */
    suspend fun prepare(context: Context, stage: Int) {
        try {
            background(context, stage)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo adelantar el fondo del stage $stage: ${e.message}")
        }
        generateTextures(context, stage)
    }

    /**
     * Adelanta a la vez ([prepare]) los [PREPARE_AHEAD] stages que siguen a [stage], sin esperar
     * a que esté lo de [stage] ni a que se calculen sus niveles. Lo que ya esté en caché o en
     * camino no se vuelve a pedir; si quien llama se cancela (se pasó de nivel), las peticiones
     * ya lanzadas terminan y se guardan igual.
     */
    suspend fun prepareAhead(context: Context, stage: Int) = coroutineScope {
        for (next in stage + 1..stage + PREPARE_AHEAD) launch { prepare(context, next) }
    }

    /**
     * Pide al backend un fondo nuevo para el stage aunque ya exista (pantalla de administración),
     * lo guarda y lo devuelve. Si falla, lanza el error y se conserva el anterior, aquí y en el
     * backend. Necesita [Config.adminToken].
     *
     * Si ese fondo ya se está pidiendo (el juego lo adelanta con [prepare]), espera a esa misma
     * petición en vez de pagar otra.
     */
    suspend fun regenerate(context: Context, level: LevelSpec): ImageBitmap =
        shared(cacheFile(context, level.stage)) {
            download(cacheFile(context, level.stage), "admin/stages/${level.stage}/background/regenerate", admin = true)
        }.also { unhide(cacheFile(context, level.stage)) }

    private fun cachedTexture(context: Context, material: Material, stage: Int): ImageBitmap? =
        textureFile(context, material, stage).takeIf { it.exists() && !hiddenMarker(it).exists() }
            ?.let(::decodeCached)

    /** Texturas ya guardadas para el stage; las que falten van a null. No llama al backend. */
    suspend fun loadCachedTextures(context: Context, stage: Int): Textures = withContext(Dispatchers.IO) {
        Textures(
            cachedTexture(context, Material.WOOD, stage),
            cachedTexture(context, Material.RUBBER, stage),
            cachedTexture(context, Material.METAL, stage),
        )
    }

    private fun texturePath(material: Material, stage: Int) = "stages/$stage/textures/${material.name.lowercase()}"

    /**
     * La textura de [material] que usa el stage: la guardada, o la del backend si aún no está
     * aquí. La goma y el metal (y la madera de un mismo tipo de puesto) los comparten varios
     * stages: si otro ya la está pidiendo, se espera a esa. Lanza el error si no la consigue.
     */
    suspend fun texture(context: Context, material: Material, stage: Int): ImageBitmap {
        check(!isHidden(context, stage, material)) { "${Sprites.cacheName(material, stage)}: oculta por un reporte" }
        return cachedTexture(context, material, stage) ?: shared(textureFile(context, material, stage)) {
            cachedTexture(context, material, stage) ?: download(textureFile(context, material, stage), texturePath(material, stage))
        }
    }

    /**
     * Consigue las texturas que le falten al stage y devuelve todas. No lanza errores (salvo la
     * cancelación): la que no se pueda conseguir queda a null y se reintenta más adelante.
     */
    suspend fun generateTextures(context: Context, stage: Int): Textures = withContext(Dispatchers.IO) {
        suspend fun get(material: Material): ImageBitmap? = try {
            texture(context, material, stage)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sin textura ${Sprites.cacheName(material, stage)}: ${e.message}")
            null
        }
        Textures(get(Material.WOOD), get(Material.RUBBER), get(Material.METAL))
    }

    /**
     * Pide al backend una textura nueva de [material] para el stage aunque ya exista (pantalla de
     * administración). Si falla, lanza el error y se conserva la anterior. Si esa textura ya se
     * está pidiendo, espera a esa misma petición.
     */
    suspend fun regenerateTexture(context: Context, material: Material, stage: Int): ImageBitmap =
        shared(textureFile(context, material, stage)) {
            download(textureFile(context, material, stage), "admin/${texturePath(material, stage)}/regenerate", admin = true)
        }.also { unhide(textureFile(context, material, stage)) }

    private fun configured(value: String) = value.isNotBlank() && value != KEY_PLACEHOLDER

    /**
     * Pide una imagen al backend ([path] tras `/v1/`), comprueba que se puede decodificar, la
     * guarda en [file] sin dejarla nunca a medias y la devuelve. Solo a través de [shared].
     */
    private suspend fun download(file: File, path: String, admin: Boolean = false): ImageBitmap = withContext(Dispatchers.IO) {
        val request = request(path, admin = admin, post = admin)
        Log.d(TAG, "Pidiendo ${file.name} al backend ($path)")
        val bytes = client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                val text = resp.body?.string().orEmpty()
                Log.e(TAG, "HTTP ${resp.code} del backend en $path: ${text.take(500)}")
                throw IllegalStateException("HTTP ${resp.code}: ${errorMessage(text)}")
            }
            resp.body?.bytes() ?: error("Respuesta vacía")
        }
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IllegalStateException("La respuesta del backend no es una imagen")
        saveAtomically(file, bytes)
        Log.d(TAG, "${file.name}: lista (${bytes.size / 1024} KB)")
        image.asImageBitmap()
    }

    /**
     * Petición al backend ([path] tras `/v1/`). Con [admin] lleva la clave de administración; con
     * [post], un POST sin cuerpo. Lanza si falta la configuración, sin llamar a nadie.
     */
    private fun request(path: String, admin: Boolean, post: Boolean): Request {
        val cfg = config
        check(configured(cfg.backendUrl)) { "BACKEND_URL no configurada en .env" }
        val request = Request.Builder().url("${cfg.backendUrl.trimEnd('/')}/v1/$path")
        if (admin) {
            check(configured(cfg.adminToken)) { "ADMIN_TOKEN no configurada en .env" }
            request.header("Authorization", "Bearer ${cfg.adminToken}")
        }
        if (post) request.post(ByteArray(0).toRequestBody())
        return request.build()
    }

    /** Ejecuta [request] y devuelve el texto de la respuesta; lanza el error del backend si no es 2xx. */
    private fun text(request: Request): String = client.newCall(request).execute().use { resp: Response ->
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${errorMessage(text)}")
        text
    }

    private fun hide(file: File) {
        file.parentFile?.mkdirs()
        hiddenMarker(file).writeBytes(ByteArray(0))
        file.delete()
    }

    private fun unhide(file: File) {
        hiddenMarker(file).delete()
    }

    /**
     * El jugador reporta [choice] en [stage] ([ImageReport]): [hideReported] y después [sendReport].
     * Devuelve si el aviso llegó; la imagen queda oculta en cualquier caso.
     */
    suspend fun report(context: Context, stage: Int, choice: ImageReport.Choice): Boolean {
        hideReported(context, stage, choice)
        return sendReport(stage, choice)
    }

    /**
     * Oculta [choice] de [stage] en este dispositivo, para siempre: el fondo pasa a ser el boceto
     * del puesto y las texturas, el color liso de cada elemento, y no se vuelven a descargar. No
     * llama a la red: el juego la quita al momento, sin esperar al aviso.
     */
    suspend fun hideReported(context: Context, stage: Int, choice: ImageReport.Choice) = withContext(Dispatchers.IO) {
        val files = if (choice == ImageReport.Choice.BACKGROUND) listOf(cacheFile(context, stage))
            else ImageReport.materials(choice).map { textureFile(context, it, stage) }
        files.forEach(::hide)
    }

    /**
     * Avisa al backend de que el jugador reportó [choice] en [stage], sin ningún dato del jugador.
     * Devuelve si el aviso llegó. Que el backend no tenga esa imagen cuenta como llegado: no hay
     * nada que revisar. Sin conexión devuelve false, sin lanzar.
     */
    suspend fun sendReport(stage: Int, choice: ImageReport.Choice): Boolean = withContext(Dispatchers.IO) {
        ImageReport.paths(stage, choice).map { path ->
            try {
                client.newCall(request(path, admin = false, post = true)).execute().use { it.isSuccessful || it.code == 404 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo enviar el reporte ($path): ${e.message}")
                false
            }
        }.all { it }
    }

    /** Una imagen reportada por los jugadores, como la lista el backend (`GET /v1/admin/reports`). */
    data class Report(val stage: Int, val material: Material?, val count: Int, val lastReported: String)

    /** Imágenes reportadas, primero las de más reportes (pantalla de administración). */
    suspend fun reports(): List<Report> = withContext(Dispatchers.IO) {
        val list = JSONObject(text(request("admin/reports", admin = true, post = false))).getJSONArray("reports")
        (0 until list.length()).map { i ->
            val r = list.getJSONObject(i)
            Report(
                stage = r.getInt("stage"),
                material = r.optString("material").takeIf { !r.isNull("material") && it.isNotEmpty() }
                    ?.let { Material.valueOf(it.uppercase()) },
                count = r.getInt("count"),
                lastReported = r.optString("lastReported"),
            )
        }
    }

    /** Descarta los reportes de una imagen: la administración la revisó y está bien. */
    suspend fun dismissReport(stage: Int, material: Material?) = withContext(Dispatchers.IO) {
        val image = material?.let { texturePath(it, stage) } ?: "stages/$stage/background"
        text(request("admin/$image/dismiss", admin = true, post = true))
        Unit
    }

    /** El mensaje de un error del backend (`{"error": ..., "detail": ...}`), o el principio del texto. */
    private fun errorMessage(text: String): String = runCatching {
        val json = JSONObject(text)
        val error = json.getString("error")
        json.optString("detail").takeIf { it.isNotEmpty() }?.let { "$error ($it)" } ?: error
    }.getOrElse { text.take(200) }
}

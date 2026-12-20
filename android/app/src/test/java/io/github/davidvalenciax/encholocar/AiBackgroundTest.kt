package io.github.davidvalenciax.encholocar

import android.content.Context
import android.graphics.Bitmap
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
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Pruebas de extremo a extremo de [AiBackground] contra un backend falso ([FakeWorker]): las
 * peticiones HTTP, la decodificación y la caché reales, para el fondo de un stage y para las
 * texturas, con los fallos que no se pueden forzar con el backend de verdad.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // BitmapFactory y Canvas reales
@Config(sdk = [36])
class AiBackgroundTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val level = LevelManager.levelFor(4)
    private val worker = FakeWorker()

    private val backgroundPath = "/v1/stages/${level.stage}/background"
    private fun texturePath(material: Material, stage: Int = 1) = "/v1/stages/$stage/textures/${material.name.lowercase()}"

    @Before
    fun setUp() {
        worker.start()
    }

    @After
    fun tearDown() {
        AiBackground.cancelPending() // antes de volver a la configuración real
        AiBackground.config = AiBackground.Config()
        worker.shutdown()
    }

    private fun image(color: Int = Color.GRAY, w: Int = 90, h: Int = 160) {
        worker.image = { FakeWorker.png(color, w, h) }
    }

    private fun background(spec: LevelSpec = level) = runBlocking { AiBackground.background(context, spec) }
    private fun regenerate(spec: LevelSpec = level) = runBlocking { AiBackground.regenerate(context, spec) }
    private fun cached(stage: Int = level.stage) = runBlocking { AiBackground.loadCached(context, stage) }
    private fun textures(stage: Int) = runBlocking { AiBackground.generateTextures(context, stage) }
    private fun cachedTextures(stage: Int) = runBlocking { AiBackground.loadCachedTextures(context, stage) }
    private fun files(prefix: String) =
        context.filesDir.walkTopDown().filter { it.isFile && it.parentFile!!.name.startsWith(prefix) }.map { it.name }.toSet()

    /** Ejecuta [block] esperando un fallo; devuelve el mensaje. */
    private fun failure(block: () -> Any?): String =
        runCatching { block() }.exceptionOrNull()?.message ?: throw AssertionError("debía fallar")

    // ---- Fondo del stage ----

    @Test
    fun `pide el fondo del stage al backend, sin clave, y lo guarda`() {
        assertEquals(90, background().width)

        val request = worker.requests.single()
        assertEquals(backgroundPath, request.path)
        assertEquals("GET", request.method)
        assertNull("la clave de administración no viaja en las peticiones normales", request.getHeader("Authorization"))
        assertNotNull("el fondo queda en caché", cached())
    }

    @Test
    fun `la app no envia ningun prompt - solo el stage`() {
        background()

        val request = worker.requests.single()
        assertEquals(0L, request.bodySize)
        assertFalse("Turn this rough" in request.path!!)
    }

    @Test
    fun `da igual que BACKEND_URL acabe o no en barra`() {
        val url = worker.server.url("/").toString()
        for (base in listOf(url.trimEnd('/'), url)) {
            AiBackground.config = AiBackground.config.copy(backendUrl = base)
            regenerate()
        }
        assertEquals(2, worker.count("/v1/admin/stages/${level.stage}/background/regenerate"))
    }

    @Test
    fun `el fondo en cache se devuelve sin llamar al backend`() {
        image(w = 180, h = 320)
        background()

        val bitmap = background().asAndroidBitmap()

        assertEquals(1, worker.requests.size)
        assertEquals(180, bitmap.width)
        assertEquals(320, bitmap.height)
    }

    @Test
    fun `no hay fondo en cache hasta que se pide, y cada stage tiene el suyo`() {
        assertNull(cached())

        background()

        assertNotNull(cached())
        assertNull("otro stage sigue sin fondo", cached(level.stage + 1))
        assertEquals(setOf("stage_${level.stage}.img"), files("backgrounds_"))
    }

    @Test
    fun `el fondo guardado no depende de la disposicion de los niveles`() {
        background()

        val dir = context.filesDir.listFiles()!!.single { it.name.startsWith("backgrounds_") }
        assertTrue(dir.name, "_l" !in dir.name)
        assertTrue(dir.name, Regex("backgrounds_p\\d+").matches(dir.name))
    }

    @Test
    fun `si el backend no puede generar la imagen se lanza su motivo y no se guarda nada`() {
        worker.fail(502, "No se pudo generar la imagen", "FLUX.2 klein: sin cuota")

        assertEquals("HTTP 502: No se pudo generar la imagen (FLUX.2 klein: sin cuota)", failure { background() })

        assertEquals("no reintenta", 1, worker.requests.size)
        assertNull(cached())
    }

    @Test
    fun `un error del backend sin detalle lleva solo el error`() {
        worker.fail(400, "El stage debe ser un número entre 1 y 1000000", detail = null)

        assertEquals("HTTP 400: El stage debe ser un número entre 1 y 1000000", failure { background() })
    }

    @Test
    fun `un error que no es JSON lleva el principio del texto de la respuesta`() {
        worker.failure = MockResponse().setResponseCode(503).setBody("Service Unavailable " + "x".repeat(400))

        val message = failure { background() }

        assertTrue(message, message.startsWith("HTTP 503: Service Unavailable x"))
        assertEquals("se recorta a 200 caracteres", "HTTP 503: ".length + 200, message.length)
    }

    @Test
    fun `si el backend devuelve algo que no es una imagen es un fallo y no se guarda`() {
        worker.image = { "esto no es una imagen".toByteArray() }

        assertEquals("La respuesta del backend no es una imagen", failure { background() })
        assertNull(cached())
    }

    @Test
    fun `si el backend es inalcanzable es un fallo`() {
        AiBackground.config = AiBackground.config.copy(backendUrl = "http://127.0.0.1:1")

        failure { background() }

        assertTrue(worker.requests.isEmpty())
        assertNull(cached())
    }

    @Test
    fun `sin BACKEND_URL el error lo dice y no se llama a nadie`() {
        for (url in listOf("", AiBackground.KEY_PLACEHOLDER)) {
            AiBackground.config = AiBackground.config.copy(backendUrl = url)
            assertEquals("BACKEND_URL no configurada en .env", failure { background() })
        }
        assertTrue(worker.requests.isEmpty())
    }

    @Test
    fun `un fondo guardado que no se puede leer cuenta como que no hay y se vuelve a pedir`() {
        background()
        val file = context.filesDir.walkTopDown().single { it.isFile && it.name == "stage_${level.stage}.img" }
        file.writeText("esto no es una imagen")

        assertNull("una imagen ilegible no se devuelve", cached())

        assertNotNull(background())
        assertEquals("se pidió otra", 2, worker.count(backgroundPath))
        assertNotNull("y la nueva sí se lee", cached())
    }

    @Test
    fun `sabe que stages tienen ya fondo, en orden`() {
        assertEquals(emptyList<Int>(), runBlocking { AiBackground.cachedStages(context) })

        listOf(12, 3, 21).forEach { background(LevelManager.levelFor(it)) }
        textures(3)

        assertEquals(listOf(3, 12, 21), runBlocking { AiBackground.cachedStages(context) })
    }

    // ---- El boceto del modo dev ----

    /** Color del boceto en (u, v). */
    private fun Bitmap.at(u: Float, v: Float) = getPixel((u * width).toInt(), (v * height).toInt())

    @Test
    fun `el boceto del modo dev es el puesto vacio, sin llamar al backend ni guardar nada`() {
        val sketch = AiBackground.sketch().asAndroidBitmap()

        assertEquals("9:16", 9f / 16f, sketch.width.toFloat() / sketch.height, 0.001f)
        val wall = sketch.at(0.5f, 0.4f)
        val counter = sketch.at(0.5f, 0.9f)
        assertTrue("la pared y el mostrador se distinguen", wall != counter)
        assertTrue("el toldo es distinto de la pared", sketch.at(0.03f, 0.05f) != wall)
        assertEquals("pared despejada donde va el agujero", wall, sketch.at(level.holeU, level.holeV))
        level.obstacles.forEach { assertEquals("donde va un tablón solo hay pared", wall, sketch.at(it.u + it.w / 2, it.v + it.h / 2)) }
        assertEquals("el mostrador empieza en COUNTER_V", counter, sketch.at(0.5f, LevelManager.COUNTER_V + 0.02f))
        assertEquals(wall, sketch.at(0.5f, LevelManager.COUNTER_V - 0.02f))
        assertTrue(worker.requests.isEmpty())
        assertNull(cached())
    }

    // ---- Regenerar el fondo (administración) ----

    @Test
    fun `regenerar pide un fondo nuevo con la clave de administracion y sustituye al anterior`() {
        image(w = 90)
        background()
        image(w = 45)

        assertEquals(45, regenerate().width)

        val request = worker.requests.last()
        assertEquals("/v1/admin/stages/${level.stage}/background/regenerate", request.path)
        assertEquals("POST", request.method)
        assertEquals("Bearer admin_test", request.getHeader("Authorization"))
        assertEquals(45, cached()!!.width)
    }

    @Test
    fun `si regenerar falla se lanza el error y se conserva el fondo anterior`() {
        image(w = 45)
        background()
        worker.fail(detail = "sin cuota")

        assertTrue(failure { regenerate() }.contains("sin cuota"))
        assertEquals("sigue el último fondo bueno", 45, cached()!!.width)
    }

    @Test
    fun `sin ADMIN_TOKEN no se puede regenerar, y no se llama al backend`() {
        for (token in listOf("", AiBackground.KEY_PLACEHOLDER)) {
            AiBackground.config = AiBackground.config.copy(adminToken = token)
            assertEquals("ADMIN_TOKEN no configurada en .env", failure { regenerate() })
            assertEquals(
                "ADMIN_TOKEN no configurada en .env",
                failure { runBlocking { AiBackground.regenerateTexture(context, Material.WOOD, 1) } },
            )
        }
        assertTrue(worker.requests.isEmpty())
    }

    @Test
    fun `con una clave de administracion equivocada el backend la rechaza`() {
        AiBackground.config = AiBackground.config.copy(adminToken = "otra")

        assertEquals("HTTP 401: No autorizado", failure { regenerate() })
        assertNull(cached())
    }

    // ---- Texturas de los materiales ----

    @Test
    fun `sin pedirlas no hay ninguna textura`() {
        val none = cachedTextures(1)

        Material.entries.forEach { assertNull("$it", none[it]) }
        assertFalse(none.complete)
        assertFalse(AiBackground.Textures.NONE.complete)
        assertTrue(worker.requests.isEmpty())
    }

    @Test
    fun `pide una textura por material, cada una a su ruta, y las guarda`() {
        image(Color.YELLOW, 64, 64)

        val set = textures(1)

        assertTrue(set.complete)
        assertEquals(64, set[Material.WOOD]!!.width)
        assertEquals(Material.entries.map { texturePath(it) }, worker.requests.map { it.path })
        assertEquals(setOf("wood_0.img", "rubber_0.img", "metal_0.img"), files("textures_"))
        assertTrue("las texturas no se mezclan con los fondos", files("backgrounds_").isEmpty())
    }

    @Test
    fun `las texturas en cache no vuelven a pedirse`() {
        textures(1)

        val again = textures(1)
        val loaded = cachedTextures(1)

        assertEquals(3, worker.requests.size)
        assertTrue(again.complete && loaded.complete)
    }

    @Test
    fun `los stages del mismo puesto comparten madera, y la goma y el metal son de todos`() {
        val booths = BackgroundPrompts.boothCount
        textures(1)
        assertEquals(3, worker.textures.get())

        textures(1 + booths) // mismo puesto que el stage 1
        assertEquals("nada nuevo que pedir", 3, worker.textures.get())
        assertTrue(cachedTextures(1 + booths).complete)

        textures(2) // otro puesto: solo cambia la madera
        assertEquals(4, worker.textures.get())
        assertEquals(texturePath(Material.WOOD, 2), worker.requests.last().path)
        assertEquals(setOf("wood_0.img", "wood_1.img", "rubber_0.img", "metal_0.img"), files("textures_"))
    }

    @Test
    fun `pedir una sola textura trae solo esa, y si falla lanza el error`() {
        val rubber = runBlocking { AiBackground.texture(context, Material.RUBBER, 1) }

        assertNotNull(rubber)
        assertEquals(listOf(texturePath(Material.RUBBER)), worker.requests.map { it.path })
        assertEquals(setOf("rubber_0.img"), files("textures_"))

        worker.fail(detail = "caído")
        assertTrue(failure { runBlocking { AiBackground.texture(context, Material.METAL, 1) } }.contains("caído"))
    }

    @Test
    fun `si no se puede conseguir ninguna textura no falla - quedan vacias y no se guarda nada`() {
        worker.fail()

        val set = textures(1)

        Material.entries.forEach { assertNull("$it", set[it]) }
        assertTrue(files("textures_").isEmpty())
    }

    @Test
    fun `sin backend las texturas quedan vacias sin llamar a nadie`() {
        AiBackground.config = AiBackground.config.copy(backendUrl = "")

        assertFalse(textures(1).complete)

        assertTrue(worker.requests.isEmpty())
    }

    @Test
    fun `una textura corrupta no se guarda`() {
        worker.image = { "esto no es una imagen".toByteArray() }

        assertFalse(textures(1).complete)

        assertTrue(files("textures_").isEmpty())
    }

    @Test
    fun `si falla una sola textura las demas se guardan y despues solo se pide la que falta`() {
        image(Color.YELLOW, 64, 64)
        val rubber = texturePath(Material.RUBBER)
        worker.beforeResponse = { request ->
            worker.failure = if (request.path == rubber) MockResponse().setResponseCode(502).setBody("""{"error":"nope"}""") else null
        }

        val first = textures(1)

        assertNotNull(first[Material.WOOD])
        assertNull(first[Material.RUBBER])
        assertNotNull(first[Material.METAL])
        assertFalse(first.complete)
        assertEquals(setOf("wood_0.img", "metal_0.img"), files("textures_"))

        // Más adelante el backend vuelve a funcionar
        worker.beforeResponse = { worker.failure = null }
        val second = textures(1)

        assertTrue(second.complete)
        assertEquals("solo se pide la goma", 4, worker.requests.size)
        assertEquals(rubber, worker.requests.last().path)
    }

    @Test
    fun `regenerar una textura pide solo esa y sustituye a la anterior`() {
        image(Color.YELLOW, 64, 64)
        textures(1)
        image(Color.GREEN, 32, 32)

        val fresh = runBlocking { AiBackground.regenerateTexture(context, Material.RUBBER, 1) }

        assertEquals(32, fresh.width)
        assertEquals("/v1/admin/stages/1/textures/rubber/regenerate", worker.requests.last().path)
        assertEquals(4, worker.requests.size)
        val cached = cachedTextures(1)
        assertEquals("la nueva queda guardada", 32, cached[Material.RUBBER]!!.width)
        assertEquals("las demás no se tocan", 64, cached[Material.WOOD]!!.width)
        assertEquals(setOf("wood_0.img", "rubber_0.img", "metal_0.img"), files("textures_"))
    }

    @Test
    fun `si regenerar una textura falla se lanza el error y la anterior se conserva`() {
        image(Color.YELLOW, 64, 64)
        textures(1)
        worker.fail(detail = "sin cuota")

        val message = failure { runBlocking { AiBackground.regenerateTexture(context, Material.WOOD, 1) } }

        assertTrue(message, message.contains("sin cuota"))
        assertEquals(64, cachedTextures(1)[Material.WOOD]!!.width)
    }

    // ---- Adelantar el stage siguiente ----

    @Test
    fun `prepare deja listos el fondo y las texturas del stage, y despues ya no pide nada`() {
        runBlocking { AiBackground.prepare(context, level.stage) }

        assertNotNull(cached())
        assertTrue(cachedTextures(level.stage).complete)
        assertEquals("un fondo y una textura por material", 1 + Material.entries.size, worker.requests.size)

        runBlocking { AiBackground.prepare(context, level.stage) }
        assertNotNull(background())
        assertEquals("todo sale de la caché", 1 + Material.entries.size, worker.requests.size)
    }

    @Test
    fun `prepare no falla si el backend no responde, y no guarda nada`() {
        worker.fail()

        runBlocking { AiBackground.prepare(context, level.stage) }

        assertNull(cached())
        assertTrue(files("textures_").isEmpty())
    }

    @Test
    fun `prepareAhead pide a la vez los fondos de los tres stages siguientes`() {
        val arrived = CountDownLatch(AiBackground.PREPARE_AHEAD)
        val release = CountDownLatch(1)
        hold(arrived, release)

        runBlocking {
            val ahead = launch(Dispatchers.IO) { AiBackground.prepareAhead(context, level.stage) }
            // Con el backend retenido, las tres llegan sin que ninguna haya terminado: van en paralelo
            assertTrue("los tres fondos se piden a la vez", arrived.await(10, TimeUnit.SECONDS))
            release.countDown()
            ahead.join()
        }

        val ahead = level.stage + 1..level.stage + AiBackground.PREPARE_AHEAD
        assertEquals(
            "solo los siguientes, no el propio",
            ahead.map { "/v1/stages/$it/background" }.toSet(),
            worker.requests.map { it.path!! }.filter { it.endsWith("/background") }.toSet(),
        )
        ahead.forEach {
            assertNotNull("fondo del stage $it", cached(it))
            assertTrue("texturas del stage $it", cachedTextures(it).complete)
        }
    }

    @Test
    fun `prepareAhead no vuelve a pedir lo que ya esta guardado`() {
        runBlocking { AiBackground.prepareAhead(context, level.stage) }
        val before = worker.requests.size

        // Un stage más allá: solo es nuevo el último de los tres (y su madera, si estrena puesto)
        runBlocking { AiBackground.prepareAhead(context, level.stage + 1) }

        val newPaths = worker.requests.drop(before).map { it.path!! }
        val last = level.stage + 1 + AiBackground.PREPARE_AHEAD
        assertEquals(listOf("/v1/stages/$last/background"), newPaths.filter { it.endsWith("/background") })
        assertTrue(newPaths.toString(), newPaths.all { "/stages/$last/" in it })
    }

    @Test
    fun `prepareAhead no falla si el backend no responde`() {
        worker.fail()

        runBlocking { AiBackground.prepareAhead(context, level.stage) }

        assertTrue(files("backgrounds_").isEmpty())
        assertTrue(files("textures_").isEmpty())
    }

    /** El backend retiene las peticiones hasta [release]; [arrived] avisa de que llegó la primera. */
    private fun hold(arrived: CountDownLatch, release: CountDownLatch) {
        worker.beforeResponse = { arrived.countDown(); release.await(10, TimeUnit.SECONDS) }
    }

    @Test
    fun `quien pide un fondo que ya se esta pidiendo espera esa misma peticion`() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        hold(arrived, release)
        val joinedBefore = AiBackground.joined.get()

        runBlocking {
            val first = async(Dispatchers.IO) { AiBackground.background(context, level) }
            assertTrue("la primera petición llega al backend", arrived.await(10, TimeUnit.SECONDS))
            val second = async(Dispatchers.IO) { AiBackground.background(context, level) }
            withTimeout(10_000) { while (AiBackground.joined.get() == joinedBefore) delay(1) }
            release.countDown()
            assertSame("las dos reciben la misma imagen", first.await(), second.await())
        }

        assertEquals("una sola petición", 1, worker.requests.size)
    }

    @Test
    fun `si quien lo pedia deja de esperar, el fondo se termina y se guarda igual`() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        hold(arrived, release)

        runBlocking {
            val first = launch(Dispatchers.IO) { AiBackground.background(context, level) }
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            first.cancelAndJoin()
            release.countDown()
            // Al llegar al stage se aprovecha la que ya estaba en camino
            assertNotNull(AiBackground.background(context, level))
        }

        assertEquals("no se pide otra", 1, worker.requests.size)
        assertNotNull(cached())
    }

    @Test
    fun `regenerar un fondo que el juego ya esta pidiendo espera esa misma peticion`() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        hold(arrived, release)
        val joinedBefore = AiBackground.joined.get()

        runBlocking {
            val game = async(Dispatchers.IO) { AiBackground.background(context, level) }
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            val admin = async(Dispatchers.IO) { AiBackground.regenerate(context, level) }
            withTimeout(10_000) { while (AiBackground.joined.get() == joinedBefore) delay(1) }
            release.countDown()
            assertSame(game.await(), admin.await())
        }

        assertEquals("no se paga dos veces", 1, worker.requests.size)
    }

    @Test
    fun `regenerar una textura que el juego ya esta pidiendo espera esa misma peticion`() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        image(Color.YELLOW, 64, 64)
        hold(arrived, release)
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

        assertEquals("una petición por material, ninguna repetida", Material.entries.size, worker.requests.size)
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
        image(Color.YELLOW, 64, 64)
        textures(1)
        assertEquals(64, cachedTextures(1)[Material.RUBBER]!!.width)
        image(Color.GREEN, 32, 32)

        assertEquals(32, runBlocking { AiBackground.regenerateTexture(context, Material.RUBBER, 1) }.width)
        assertEquals(32, cachedTextures(1)[Material.RUBBER]!!.width)

        background()
        assertNotNull(cached())
        assertNotNull(regenerate())
    }

    @Test
    fun `un fondo guardado que no se puede leer se trata como si no estuviera, sin decir que se cargo`() {
        background()
        val saved = context.filesDir.walkTopDown().single { it.isFile && it.parentFile!!.name.startsWith("backgrounds_") }
        saved.writeBytes("no es una imagen".toByteArray())
        ShadowLog.clear()

        assertNull(cached())

        val logs = ShadowLog.getLogsForTag("Encholocar").map { it.msg }
        assertFalse("no debe decir que se cargó: $logs", logs.any { "cargado de caché" in it })
        assertTrue("avisa de que no se puede leer: $logs", logs.any { "no se puede leer" in it })
    }

    // ---- Reportes ----

    private fun report(choice: ImageReport.Choice, stage: Int = level.stage) =
        runBlocking { AiBackground.report(context, stage, choice) }
    private fun hidden(stage: Int = level.stage, material: Material? = null) = AiBackground.isHidden(context, stage, material)
    private fun reportRequests() = worker.requests.filter { it.path!!.endsWith("/report") }

    @Test
    fun `reportar el fondo lo oculta al momento y avisa al backend, sin clave`() {
        background()
        assertFalse(hidden())
        assertTrue(report(ImageReport.Choice.BACKGROUND))

        assertTrue(hidden())
        assertEquals(listOf("stages/${level.stage}/background"), worker.reported.toList())
        val request = reportRequests().single()
        assertEquals("POST", request.method)
        assertNull(request.getHeader("Authorization"))
        assertEquals("el cuerpo no lleva nada del jugador", 0L, request.bodySize)
        // En su lugar se ve el boceto del puesto, y no se vuelve a pedir
        val scenes = worker.scenes.get()
        val shown = cached()!!
        assertEquals(AiBackground.sketch().width, shown.width)
        assertEquals(AiBackground.sketch().width, background().width)
        assertEquals(scenes, worker.scenes.get())
    }

    @Test
    fun `un fondo oculto no se descarga ni se adelanta, aunque no estuviera en cache`() {
        report(ImageReport.Choice.BACKGROUND, stage = 9)
        runBlocking { AiBackground.prepare(context, 9) }
        assertEquals(0, worker.count("/v1/stages/9/background"))
        assertTrue(hidden(9))
    }

    @Test
    fun `reportar los materiales oculta las tres texturas y avisa de cada una`() {
        textures(1)
        assertTrue(cachedTextures(1).complete)
        assertTrue(report(ImageReport.Choice.TEXTURES, stage = 1))

        assertEquals(
            listOf("stages/1/textures/wood", "stages/1/textures/rubber", "stages/1/textures/metal"),
            worker.reported.toList(),
        )
        Material.entries.forEach { assertTrue(it.name, hidden(1, it)) }
        val requested = worker.textures.get()
        val again = textures(1)
        Material.entries.forEach { assertNull("${it.name} se pinta en color liso", again[it]) }
        assertEquals("no se vuelven a pedir", requested, worker.textures.get())
        assertFalse("el fondo no se toca", hidden(1))
    }

    @Test
    fun `ocultar el metal lo oculta en todos los niveles, porque es la misma imagen`() {
        report(ImageReport.Choice.TEXTURES, stage = 1)
        assertTrue(hidden(57, Material.METAL))
        assertTrue(hidden(57, Material.RUBBER))
        assertEquals("la madera depende del puesto", hidden(2, Material.WOOD), Sprites.cacheName(Material.WOOD, 2) == Sprites.cacheName(Material.WOOD, 1))
    }

    @Test
    fun `reportar un nivel no oculta los fondos de los demas`() {
        background(LevelManager.levelFor(5))
        report(ImageReport.Choice.BACKGROUND)
        assertFalse(hidden(5))
        assertEquals(90, cached(5)!!.width)
    }

    @Test
    fun `si el aviso no llega, la imagen queda oculta igual y lo dice`() {
        background()
        worker.reportFailure = MockResponse().setResponseCode(500)
        assertFalse(report(ImageReport.Choice.BACKGROUND))
        assertTrue(hidden())
    }

    @Test
    fun `sin conexion con el backend tambien se oculta`() {
        AiBackground.config = AiBackground.Config(backendUrl = "", adminToken = "")
        assertFalse(report(ImageReport.Choice.BACKGROUND))
        assertTrue(hidden())
        assertTrue(worker.requests.isEmpty())
    }

    @Test
    fun `una imagen que el backend no tiene cuenta como avisada - no hay nada que revisar`() {
        worker.reportFailure = MockResponse().setResponseCode(404).setBody("""{"error":"Esa imagen no existe"}""")
        assertTrue(report(ImageReport.Choice.TEXTURES, stage = 3))
        assertTrue(hidden(3, Material.RUBBER))
    }

    @Test
    fun `regenerar desde la administracion vuelve a mostrar el fondo y la textura ocultos`() {
        background()
        textures(level.stage)
        report(ImageReport.Choice.BACKGROUND)
        report(ImageReport.Choice.TEXTURES)

        image(Color.RED)
        regenerate()
        assertFalse(hidden())
        assertEquals(90, cached()!!.width)

        runBlocking { AiBackground.regenerateTexture(context, Material.WOOD, level.stage) }
        assertFalse(hidden(level.stage, Material.WOOD))
        assertNotNull(cachedTextures(level.stage).wood)
        assertTrue("las demás siguen ocultas", hidden(level.stage, Material.METAL))
    }

    @Test
    fun `si regenerar falla, la imagen sigue oculta`() {
        background()
        report(ImageReport.Choice.BACKGROUND)
        worker.fail()
        failure { regenerate() }
        assertTrue(hidden())
    }

    @Test
    fun `la administracion lee la lista de reportes con su clave`() {
        worker.reportList = """{"reports":[
            {"image":"backgrounds/p12/theme_4.img","stage":4,"material":null,"count":3,"lastReported":"2026-12-20"},
            {"image":"textures/p12_t2/wood_7.img","stage":8,"material":"wood","count":1,"lastReported":"2026-12-19"}
        ]}"""
        val reports = runBlocking { AiBackground.reports() }
        assertEquals(
            listOf(
                AiBackground.Report(stage = 4, material = null, count = 3, lastReported = "2026-12-20"),
                AiBackground.Report(stage = 8, material = Material.WOOD, count = 1, lastReported = "2026-12-19"),
            ),
            reports,
        )
        val request = worker.requests.single()
        assertEquals("/v1/admin/reports", request.path)
        assertEquals("Bearer admin_test", request.getHeader("Authorization"))
    }

    @Test
    fun `sin reportes la lista esta vacia`() {
        assertEquals(emptyList<AiBackground.Report>(), runBlocking { AiBackground.reports() })
    }

    @Test
    fun `descartar un reporte lo envia con la clave de administracion`() {
        runBlocking {
            AiBackground.dismissReport(4, null)
            AiBackground.dismissReport(8, Material.WOOD)
        }
        assertEquals(listOf("stages/4/background", "stages/8/textures/wood"), worker.dismissed.toList())
        assertTrue(worker.requests.all { it.method == "POST" && it.getHeader("Authorization") == "Bearer admin_test" })
    }

    @Test
    fun `sin ADMIN_TOKEN no se piden ni se descartan reportes`() {
        AiBackground.config = AiBackground.Config(backendUrl = worker.server.url("/").toString(), adminToken = "")
        assertTrue(failure { runBlocking { AiBackground.reports() } }.contains("ADMIN_TOKEN"))
        assertTrue(failure { runBlocking { AiBackground.dismissReport(4, null) } }.contains("ADMIN_TOKEN"))
        assertTrue(worker.requests.isEmpty())
    }
}

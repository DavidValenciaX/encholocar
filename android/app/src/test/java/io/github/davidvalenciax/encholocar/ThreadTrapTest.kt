package io.github.davidvalenciax.encholocar

import androidx.compose.runtime.snapshots.SnapshotStateObserver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Trampa de [ThreadTrap] para el fallo intermitente de hilos de Compose. Se reproduce de verdad:
 * un hilo se queda dentro de `observeReads` de un [SnapshotStateObserver] y otro entra en el mismo.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThreadTrapTest {
    @get:Rule val folder = TemporaryFolder()

    private val observer = SnapshotStateObserver { it() }
    private val release = CountDownLatch(1)
    private lateinit var original: File
    private lateinit var report: File
    private var busy: Thread? = null

    @Before
    fun setUp() {
        original = ThreadTrap.reportFile
        report = File(folder.root, "thread-trap.txt")
        ThreadTrap.reportFile = report
        observer.start()
    }

    @After
    fun tearDown() {
        release.countDown()
        busy?.join(5_000)
        observer.stop()
        ThreadTrap.reportFile = original
    }

    /** Arranca un hilo que se queda midiendo (dentro de `observeReads`) hasta [release]. */
    private fun startBusyThread(): Thread {
        val inside = CountDownLatch(1)
        val thread = Thread({
            observer.observeReads("otro", {}) {
                inside.countDown()
                release.await()
            }
        }, "hilo-que-mide")
        thread.start()
        assertTrue("el hilo no llegó a medir", inside.await(5, TimeUnit.SECONDS))
        busy = thread
        return thread
    }

    private fun collide() = observer.observeReads("principal", {}) {}

    @Test
    fun `reconoce el error de hilos de compose, tambien como causa`() {
        val real = assertThrows(IllegalArgumentException::class.java) {
            startBusyThread()
            collide()
        }
        assertTrue(ThreadTrap.isTarget(real))
        assertTrue(ThreadTrap.isTarget(AssertionError("falló", real)))
        assertFalse(ThreadTrap.isTarget(IllegalArgumentException("otro error")))
        assertFalse(ThreadTrap.isTarget(AssertionError("sin causa")))
    }

    @Test
    fun `al saltar el error apunta la pila del otro hilo y deja pasar el fallo`() {
        val other = startBusyThread()
        val thrown = assertThrows(IllegalArgumentException::class.java) {
            ThreadTrap.guard("Clase.test", sample = false) { collide() }
        }
        assertTrue(ThreadTrap.SIGNATURE in thrown.message!!)

        val text = report.readText()
        assertTrue(text, "=== Clase.test: ${ThreadTrap.SIGNATURE}" in text)
        assertTrue("falta el hilo que medía: $text", "Hilo ${other.id} «hilo-que-mide»" in text)
        assertTrue("falta dónde estaba: $text", "SnapshotStateObserver.observeReads" in text)
    }

    @Test
    fun `la regla de los tests con compose lleva la trampa`() {
        val other = startBusyThread()
        val test = object : Statement() {
            override fun evaluate() = collide()
        }
        val statement = SnapshotNotificationsRule().apply(test, Description.createTestDescription("Clase", "conRegla"))
        assertThrows(IllegalArgumentException::class.java) { statement.evaluate() }

        val text = report.readText()
        assertTrue(text, "=== Clase.conRegla: ${ThreadTrap.SIGNATURE}" in text)
        assertTrue(text, "Hilo ${other.id} «hilo-que-mide»" in text)
    }

    @Test
    fun `otros fallos pasan sin apuntar nada`() {
        val error = AssertionError("un test normal que falla")
        val thrown = assertThrows(AssertionError::class.java) { ThreadTrap.guard("Clase.test", sample = false) { throw error } }
        assertSame(error, thrown)
        ThreadTrap.guard("Clase.test", sample = false) {}
        assertFalse(report.exists())
    }

    @Test
    fun `el vigia pilla un hilo que mide fuera del principal aunque no choque`() {
        val other = startBusyThread()
        ThreadTrap.guard("Clase.vigia", sample = true) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!(report.exists() && "hilo-que-mide" in report.readText()) && System.nanoTime() < deadline) Thread.yield()
        }
        val text = report.readText()
        assertTrue(text, "=== Clase.vigia: hilo ${other.id} «hilo-que-mide» observa lecturas de Compose fuera del hilo principal" in text)
        assertTrue(text, "SnapshotStateObserver.observeReads" in text)
        assertEquals("cada pila distinta, una sola vez", 1, Regex("=== ").findAll(text).count())
    }

    @Test
    fun `el vigia no apunta el hilo principal`() {
        ThreadTrap.guard("Clase.principal", sample = true) {
            observer.observeReads("principal", {}) { Thread.sleep(50) }
        }
        assertFalse(report.exists())
    }

    @Test
    fun `el volcado solo lleva hilos dentro de compose, sin el que se excluye`() {
        val compose = arrayOf(StackTraceElement("androidx.compose.ui.node.LayoutNode", "measure", "LayoutNode.kt", 1))
        val other = arrayOf(StackTraceElement("java.lang.Thread", "sleep", "Thread.java", 1))
        val a = Thread("a")
        val b = Thread("b")
        val c = Thread("c")
        val text = ThreadTrap.dump(mapOf(a to compose, b to other, c to compose), except = c)
        assertTrue(text, "«a»" in text && "LayoutNode.measure" in text)
        assertFalse(text, "«b»" in text || "«c»" in text)
    }
}

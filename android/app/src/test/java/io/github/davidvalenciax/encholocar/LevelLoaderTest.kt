package io.github.davidvalenciax.encholocar

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException

class LevelLoaderTest {
    /**
     * Cálculo falso de un stage: no termina hasta que el test lo suelta con [finish] o el cargador
     * lo abandona, igual que el de verdad, que mira `keepGoing` entre candidata y candidata.
     */
    private class FakeBuilds {
        private class Build {
            val started = CountDownLatch(1)
            val abandoned = CountDownLatch(1)
            val finish = CountDownLatch(1)
            val starts = AtomicInteger()
        }

        private val builds = ConcurrentHashMap<Int, Build>()
        private fun of(stage: Int) = builds.getOrPut(stage) { Build() }

        val build: (Int, () -> Boolean) -> LevelSpec = { stage, keepGoing ->
            val build = of(stage)
            build.starts.incrementAndGet()
            build.started.countDown()
            while (!build.finish.await(1, TimeUnit.MILLISECONDS)) {
                if (!keepGoing()) {
                    build.abandoned.countDown()
                    throw CancellationException("abandonado")
                }
            }
            level(stage)
        }

        fun level(stage: Int) = LevelSpec(stage = stage, holeU = 0.5f, holeV = 0.3f, holeR = 0.07f, obstacles = emptyList())
        fun awaitStarted(stage: Int) = assertTrue("el stage $stage empieza a calcularse", of(stage).started.await(10, TimeUnit.SECONDS))
        fun awaitAbandoned(stage: Int) = assertTrue("el stage $stage se abandona", of(stage).abandoned.await(10, TimeUnit.SECONDS))
        fun wasAbandoned(stage: Int) = of(stage).abandoned.count == 0L
        fun finish(stage: Int) = of(stage).finish.countDown()
        fun starts(stage: Int) = of(stage).starts.get()
    }

    private val builds = FakeBuilds()
    private val loader = LevelLoader(build = builds.build)

    /** Todo test acaba o falla en 10 s, sin quedarse colgado si el cargador no responde. */
    private fun test(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) = runBlocking { withTimeout(10_000) { block() } }

    @Test
    fun `devuelve el nivel calculado`() = test {
        builds.finish(3)

        assertEquals(builds.level(3), loader.load(3))
    }

    @Test
    fun `si no se le dice otra cosa, lee los niveles que trae la app`() = test {
        val bundled = LevelPack.bundled.getValue(1)

        assertSame("sin calcularlo", bundled, LevelLoader().load(1))
        assertEquals("y es el mismo que calcularía", LevelManager.levelFor(1), bundled)
    }

    @Test
    fun `dos peticiones del mismo stage lo calculan una sola vez`() = test {
        val first = async(start = CoroutineStart.UNDISPATCHED) { loader.load(3) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { loader.load(3) }
        builds.awaitStarted(3)
        builds.finish(3)

        assertEquals(first.await(), second.await())
        assertEquals(1, builds.starts(3))
    }

    @Test
    fun `un stage que ya nadie espera deja de calcularse al pedir otro`() = test {
        // Como al pasar stages de largo en la administración: se pide el 3 y enseguida el 4
        val passedBy = async(start = CoroutineStart.UNDISPATCHED) { loader.load(3) }
        builds.awaitStarted(3)
        passedBy.cancelAndJoin()
        builds.finish(4)

        assertEquals(builds.level(4), loader.load(4))
        builds.awaitAbandoned(3)
    }

    @Test
    fun `un stage que se deja de esperar se aprovecha si se vuelve a pedir`() = test {
        // Como al pasar de nivel: el siguiente se estaba preparando, se suelta y se pide otra vez
        val preload = async(start = CoroutineStart.UNDISPATCHED) { loader.load(3) }
        builds.awaitStarted(3)
        preload.cancelAndJoin()

        val wanted = async(start = CoroutineStart.UNDISPATCHED) { loader.load(3) }
        builds.finish(3)

        assertEquals(builds.level(3), wanted.await())
        assertEquals("no se empieza de cero", 1, builds.starts(3))
        assertFalse(builds.wasAbandoned(3))
    }

    @Test
    fun `un stage que alguien espera sigue calculandose aunque se pida otro`() = test {
        // El juego espera su nivel mientras en la administración se repasan otros
        val playing = async(start = CoroutineStart.UNDISPATCHED) { loader.load(3) }
        builds.awaitStarted(3)
        builds.finish(4)
        loader.load(4)
        builds.finish(3)

        assertEquals(builds.level(3), playing.await())
        assertEquals(1, builds.starts(3))
        assertFalse(builds.wasAbandoned(3))
    }

    @Test
    fun `si un calculo falla, el siguiente intento empieza de nuevo`() = test {
        var calls = 0
        val flaky = LevelLoader { stage, _ -> if (calls++ == 0) error("fallo") else builds.level(stage) }

        assertTrue(runCatching { flaky.load(3) }.exceptionOrNull() is IllegalStateException)
        assertEquals(builds.level(3), flaky.load(3))
    }
}

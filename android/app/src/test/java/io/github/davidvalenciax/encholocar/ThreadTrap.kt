package io.github.davidvalenciax.encholocar

import java.io.File

/**
 * Trampa para un fallo intermitente de los tests con Compose: «Detected multithreaded access to
 * SnapshotStateObserver». Compose lo lanza cuando un hilo empieza a medir, dibujar o leer la
 * pantalla mientras otro está haciendo lo mismo con ella. El test que falla es el del hilo
 * principal; el otro hilo no deja rastro.
 *
 * - Siempre: si un test falla con ese error, se vuelca en ese mismo instante la pila de los demás
 *   hilos que estén dentro de Compose, para ver qué hacía el otro.
 * - Con `-PthreadTrap.sample=true`: durante cada test, un vigía mira cada [Sampler.intervalMs] ms
 *   si algún hilo que no sea el principal está observando lecturas de Compose (medir, colocar,
 *   dibujar, semántica) y apunta su pila la primera vez, aunque no llegue a chocar con nadie.
 *
 * Todo se escribe en [reportFile] (`app/build/thread-trap.txt`) y en la salida del test.
 * La usa [SnapshotNotificationsRule], que llevan todas las clases de tests con Compose.
 */
object ThreadTrap {
    const val SIGNATURE = "Detected multithreaded access to SnapshotStateObserver"

    private const val OBSERVER = "androidx.compose.runtime.snapshots.SnapshotStateObserver"

    val sampling get() = System.getProperty("threadTrap.sample") == "true"

    /** Relativo a la carpeta del módulo, que es desde donde Gradle lanza los tests. */
    @Volatile var reportFile = File("build/thread-trap.txt")

    /** Si [error], o alguna de sus causas, es el fallo que se busca. */
    fun isTarget(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any { SIGNATURE in (it.message ?: "") }

    fun insideCompose(stack: Array<StackTraceElement>) = stack.any { it.className.startsWith("androidx.compose.") }

    /** Si el hilo está dentro de `SnapshotStateObserver.observeReads`: midiendo, dibujando o leyendo la semántica. */
    fun observing(stack: Array<StackTraceElement>) = stack.any { it.className == OBSERVER && it.methodName == "observeReads" }

    /** Pila de cada hilo de [stacks] que pasa [keep], salvo [except]. */
    fun dump(
        stacks: Map<Thread, Array<StackTraceElement>>,
        except: Thread,
        keep: (Array<StackTraceElement>) -> Boolean = ::insideCompose,
    ): String = stacks.filter { (thread, stack) -> thread != except && keep(stack) }
        .entries.sortedBy { it.key.id }
        .joinToString("\n\n") { (thread, stack) ->
            "Hilo ${thread.id} «${thread.name}»\n" + stack.joinToString("\n") { "    at $it" }
        }

    @Synchronized
    fun record(title: String, text: String) {
        val file = reportFile
        file.absoluteFile.parentFile?.mkdirs()
        file.appendText("=== $title\n$text\n\n")
        println("[ThreadTrap] $title\n$text")
    }

    /**
     * Ejecuta [body] (un test) con la trampa puesta. [main] es el hilo que debe ser el único en
     * tocar la pantalla; el vigía solo corre si [sample].
     */
    fun guard(test: String, main: Thread = Thread.currentThread(), sample: Boolean = sampling, body: () -> Unit) {
        val sampler = if (sample) Sampler(test, main) else null
        try {
            body()
        } catch (e: Throwable) {
            if (isTarget(e)) {
                val others = dump(Thread.getAllStackTraces(), except = Thread.currentThread())
                record("$test: $SIGNATURE", others.ifEmpty { "(ningún otro hilo seguía dentro de Compose)" })
            }
            throw e
        } finally {
            sampler?.close()
        }
    }

    /** Vigía que apunta cada pila distinta de un hilo, salvo [main], que observe lecturas de Compose. */
    class Sampler(private val test: String, private val main: Thread, val intervalMs: Long = 2) : AutoCloseable {
        private val seen = HashSet<String>()
        private val thread = Thread({
            val self = Thread.currentThread()
            while (!self.isInterrupted) {
                Thread.getAllStackTraces().forEach { (thread, stack) ->
                    if (thread != main && thread != self && observing(stack) && seen.add(stack.take(40).joinToString())) {
                        record(
                            "$test: hilo ${thread.id} «${thread.name}» observa lecturas de Compose fuera del hilo principal",
                            dump(mapOf(thread to stack), except = self),
                        )
                    }
                }
                try {
                    Thread.sleep(intervalMs)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "ThreadTrap").apply {
            isDaemon = true
            start()
        }

        override fun close() {
            thread.interrupt()
            thread.join(1_000)
        }
    }
}

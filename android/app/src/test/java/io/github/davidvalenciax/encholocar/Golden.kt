package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.fail
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Fotos fijas («golden master») del comportamiento actual: cada test calcula una lista de líneas
 * `clave → valor` y la compara con la guardada en `src/test/resources/golden/<nombre>.txt`.
 *
 * Sirven para refactorizar con red: si un cambio altera aunque sea un decimal de un nivel, de un
 * tiro o de un texto, el test dice qué claves cambiaron y cómo son ahora.
 *
 * Cuando el cambio es a propósito (un nivel nuevo, otra física), se vuelven a grabar con
 * `.\gradlew.bat testDebugUnitTest --tests "io.github.davidvalenciax.encholocar.GoldenMasterTest" -Pgolden.record=true`
 * y se revisa el diff de los archivos antes de subirlos.
 */
internal object Golden {
    private val dir = File("src/test/resources/golden")

    private val recording get() = System.getProperty("golden.record") == "true"

    /**
     * Compara [lines] con la foto [name]. [explain] da, para una clave que no coincide, el detalle
     * de cómo es ahora (el valor de la foto suele ser solo una huella).
     */
    fun check(name: String, lines: List<Pair<String, String>>, explain: (String) -> String = { "" }) {
        val keys = lines.map { it.first }
        check(keys.size == keys.toSet().size) { "Claves repetidas en la foto $name" }
        val file = File(dir, "$name.txt")
        if (recording) {
            file.parentFile.mkdirs()
            file.writeText(lines.joinToString("") { (k, v) -> "$k\t$v\n" })
            return
        }
        if (!file.exists()) fail("Falta la foto ${file.path}: grábala con -Pgolden.record=true")
        val saved = file.readLines().filter { it.isNotEmpty() }.associate { line ->
            line.substringBefore('\t') to line.substringAfter('\t')
        }
        val now = lines.toMap()
        val changed = keys.filter { it in saved && saved[it] != now[it] }
        val added = keys.filter { it !in saved }
        val removed = saved.keys.filter { it !in now }
        if (changed.isEmpty() && added.isEmpty() && removed.isEmpty()) return
        val report = buildString {
            appendLine("La foto $name ha cambiado: ${changed.size} claves distintas, ${added.size} nuevas, ${removed.size} desaparecidas.")
            for (k in changed.take(MAX_REPORTED)) {
                appendLine("  $k")
                appendLine("    antes: ${saved[k]}")
                appendLine("    ahora: ${now[k]}")
                explain(k).takeIf { it.isNotEmpty() }?.let { appendLine("    detalle: $it") }
            }
            if (added.isNotEmpty()) appendLine("  nuevas: ${added.take(MAX_REPORTED)}")
            if (removed.isNotEmpty()) appendLine("  desaparecidas: ${removed.take(MAX_REPORTED)}")
            append("Si el cambio es a propósito, vuelve a grabarla con -Pgolden.record=true y revisa el diff.")
        }
        fail(report)
    }

    private const val MAX_REPORTED = 8
}

/**
 * Huella (SHA-256 recortado) de una secuencia de valores. Los Float entran con sus bits exactos:
 * cualquier diferencia, por pequeña que sea, cambia la huella.
 */
internal class Fingerprint {
    private val digest = MessageDigest.getInstance("SHA-256")
    private val buffer = ByteBuffer.allocate(8)

    fun add(x: Float) = apply { buffer.clear(); digest.update(buffer.putInt(x.toRawBits()).array(), 0, 4) }
    fun add(x: Int) = apply { buffer.clear(); digest.update(buffer.putInt(x).array(), 0, 4) }
    fun add(x: Boolean) = apply { digest.update(if (x) 1 else 0) }
    fun add(x: String) = apply { add(x.length); digest.update(x.toByteArray()) }
    fun add(o: Offset) = add(o.x).add(o.y)
    fun add(r: Rect) = add(r.left).add(r.top).add(r.right).add(r.bottom)

    /** Una lista: primero cuántos hay, para que [1][2] y [1, 2] no den lo mismo. */
    fun <T> addAll(items: List<T>, each: Fingerprint.(T) -> Unit) = apply { add(items.size); items.forEach { each(it) } }

    fun hex(chars: Int = 16): String = digest.digest().joinToString("") { "%02x".format(it) }.take(chars)

    companion object {
        fun of(text: String, chars: Int = 16) = Fingerprint().add(text).hex(chars)
    }
}

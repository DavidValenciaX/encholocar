package io.github.davidvalenciax.encholocar

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * La app no entra en las copias de seguridad de Android ni en las transferencias entre
 * dispositivos: ni la caché de imágenes, que se vuelve a descargar, ni la partida guardada
 * ([GameSave]), que en otro móvil empieza de cero. Así lo dice la política de privacidad («Datos de partida y almacenamiento local»).
 */
class BackupRulesTest {
    private val android = "http://schemas.android.com/apk/res/android"

    /** Todos los dominios que admiten las reglas de extracción de datos de Android 12+. */
    private val domains = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    private fun xml(path: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(File(path)).documentElement
    }

    private val application
        get() = xml("src/main/AndroidManifest.xml").getElementsByTagName("application").item(0) as Element

    @Test
    fun `la app no permite copias de seguridad`() {
        assertEquals("false", application.getAttributeNS(android, "allowBackup"))
    }

    @Test
    fun `ni la copia en la nube ni la transferencia entre dispositivos se llevan ningun archivo`() {
        val rules = application.getAttributeNS(android, "dataExtractionRules")
        assertEquals("@xml/data_extraction_rules", rules)
        val root = xml("src/main/res/xml/data_extraction_rules.xml")
        listOf("cloud-backup", "device-transfer").forEach { section ->
            val node = root.getElementsByTagName(section).item(0) as Element?
            assertTrue("Falta la sección $section", node != null)
            assertEquals("$section no debe incluir nada", 0, node!!.getElementsByTagName("include").length)
            val excludes = node.getElementsByTagName("exclude")
            val excluded = (0 until excludes.length).map { excludes.item(it) as Element }
                .filter { it.getAttribute("path") == "." }
                .map { it.getAttribute("domain") }.toSet()
            assertEquals("$section debe excluir todos los dominios", domains, excluded)
        }
    }
}

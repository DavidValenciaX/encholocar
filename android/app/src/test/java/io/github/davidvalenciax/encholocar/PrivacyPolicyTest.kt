package io.github.davidvalenciax.encholocar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyPolicyTest {
    private val text = PrivacyPolicy.sections.joinToString("\n") { it.body }

    @Test
    fun `identifica al responsable y ofrece contacto para ejercer los derechos`() {
        assertTrue(text, "Oscar David Valencia" in text)
        assertTrue(text, "davidvalencia0526@gmail.com" in text)
        listOf("acceso", "rectificación", "supresión").forEach { assertTrue(text, it in text) }
        assertFalse(text, "pendiente de completar" in text.lowercase())
    }

    @Test
    fun `explica la conexion las imagenes compartidas y los proveedores sin prometer ausencia de datos`() {
        listOf("dirección IP", "número de nivel", "Cloudflare", "Black Forest Labs", "HTTPS", "países distintos").forEach {
            assertTrue("La política debe explicar $it", it in text)
        }
        assertTrue(text, "se comparten entre jugadores" in text)
        assertTrue(text, "no el detalle de tus tiros ni tus estrellas" in text)
        assertFalse(text, "no recogemos datos" in text.lowercase())
    }

    @Test
    fun `distingue borrar datos locales de los avisos del servidor y las copias de Android`() {
        listOf("copias de seguridad", "desinstalas", "hasta siete días", "no contienen datos que te identifiquen").forEach {
            assertTrue("La política debe explicar $it", it in text)
        }
    }

    @Test
    fun `dice que el servidor no guarda la ip ni un registro de cada peticion`() {
        listOf("no guardamos un registro de cada petición ni tu dirección IP", "no incluyen tu dirección IP").forEach {
            assertTrue("La política debe explicar $it", it in text)
        }
        assertFalse(text, "Cloudflare puede registrar estos datos" in text)
    }

    @Test
    fun `explica la revision automatica de cada imagen nueva`() {
        listOf("revisa automáticamente", "contenido inapropiado").forEach {
            assertTrue("La política debe explicar $it", it in text)
        }
    }

    @Test
    fun `explica que guarda un reporte, que se oculta la imagen y hasta cuando se conserva`() {
        val section = PrivacyPolicy.sections.single { it.title == "Reportes de imágenes" }.body
        listOf(
            ImageReport.OPEN, "qué imagen es", "número de avisos", "día del último",
            "sin tu dirección IP ni datos de tu dispositivo", "se oculta en tu dispositivo",
        ).forEach { assertTrue("La sección de reportes debe explicar $it", it in section) }
        assertTrue(text, "Los reportes de imágenes se conservan hasta que revisamos la imagen" in text)
    }

    @Test
    fun `explica que el juego es para todas las edades y que no pide datos a los menores`() {
        val section = PrivacyPolicy.sections.single { it.title == "Niños y menores de edad" }.body
        listOf(
            "todas las edades", "también niños", "No pedimos a nadie su nombre, su edad, su correo",
            "no hay cuentas, chat", "no incluye anuncios ni herramientas de analítica",
            "no guardamos", "no dicen quién los envía", "No creamos perfiles", "apta para todas las edades",
            "madre, padre o tutor", PrivacyPolicy.CONTACT_EMAIL, "los borraremos",
        ).forEach { assertTrue("La sección de menores debe explicar $it: $section", it in section) }
    }

    @Test
    fun `cita la ley colombiana y explica los plazos de consultas y reclamos`() {
        val section = PrivacyPolicy.sections.single { it.title == "Tus opciones y derechos" }.body
        listOf(
            "Ley 1581 de 2012", "Decreto 1377 de 2013", "Decreto 1074 de 2015",
            "conocer, actualizar y rectificar", "revocar", "gratis",
            "10 días hábiles", "otros 5 días hábiles", "15 días hábiles", "8 días hábiles más",
            "incompleto", "en los 5 días siguientes", "dos meses", "desistido",
            "Superintendencia de Industria y Comercio", PrivacyPolicy.CONTACT_EMAIL,
        ).forEach { assertTrue("La sección de derechos debe explicar $it: $section", it in section) }
    }

    @Test
    fun `la fecha de actualizacion es la del ultimo cambio`() {
        assertTrue(PrivacyPolicy.UPDATED, "21 de diciembre de 2026" in PrivacyPolicy.UPDATED)
    }
}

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
}

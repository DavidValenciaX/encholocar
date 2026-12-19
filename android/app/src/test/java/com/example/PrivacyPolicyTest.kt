package com.example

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
    fun `distingue borrar datos locales de los registros del servidor y las copias de Android`() {
        listOf("copias de seguridad", "desinstalas", "hasta siete días", "no elimina de inmediato esos registros").forEach {
            assertTrue("La política debe explicar $it", it in text)
        }
    }
}

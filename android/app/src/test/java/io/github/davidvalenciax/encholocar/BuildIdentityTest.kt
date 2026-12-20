package io.github.davidvalenciax.encholocar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Identidad de la app en Android y Google Play. El `applicationId` no se puede cambiar después de
 * la primera subida a Play, y Play rechaza los que empiezan por `com.example`.
 */
class BuildIdentityTest {
    private val expected = "io.github.davidvalenciax.encholocar"

    @Test
    fun `el applicationId es el definitivo para Google Play`() {
        assertEquals(expected, BuildConfig.APPLICATION_ID)
        assertFalse(BuildConfig.APPLICATION_ID.startsWith("com.example"))
    }

    @Test
    fun `el codigo vive en el mismo paquete que el applicationId`() {
        assertEquals(expected, BuildConfig::class.java.`package`!!.name)
    }
}

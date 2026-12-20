package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reglas de cómo se pintan los elementos del nivel ([Sprites]). */
class SpritesTest {
    @Test
    fun `la madera se comparte entre los stages del mismo puesto`() {
        val booths = BackgroundPrompts.boothCount
        assertEquals(Sprites.cacheName(Material.WOOD, 1), Sprites.cacheName(Material.WOOD, 1 + booths))
        assertEquals(Sprites.cacheName(Material.WOOD, 3), Sprites.cacheName(Material.WOOD, 3 + booths * 7))
        assertNotEquals(Sprites.cacheName(Material.WOOD, 1), Sprites.cacheName(Material.WOOD, 2))
        assertEquals("una madera por puesto", booths, (1..500).map { Sprites.cacheName(Material.WOOD, it) }.toSet().size)
    }

    @Test
    fun `la goma y el metal son una sola textura para todo el juego`() {
        for (material in listOf(Material.RUBBER, Material.METAL)) {
            assertEquals("$material", 1, (1..500).map { Sprites.cacheName(material, it) }.toSet().size)
            assertEquals(0, Sprites.variant(material, 37))
        }
    }

    @Test
    fun `cada material tiene su nombre y dice que elementos pinta`() {
        assertEquals(listOf("madera", "goma", "metal"), Material.entries.map { Sprites.label(it) })
        assertTrue("Tablones" in Sprites.usage(Sprites.PLANK))
        assertTrue("agujero" in Sprites.usage(Sprites.RING))
        assertEquals("Rebotadores y figuras de goma", Sprites.usage(Sprites.BUMPER))
        assertEquals("Aros del portal", Sprites.usage(Sprites.HOOP))
    }

    @Test
    fun `cada material tiene su propio archivo`() {
        val names = Material.entries.map { Sprites.cacheName(it, 1) }
        assertEquals(Material.entries.size, names.toSet().size)
        assertEquals("wood_0.img", Sprites.cacheName(Material.WOOD, 1))
        assertEquals("wood_1.img", Sprites.cacheName(Material.WOOD, 2))
        assertEquals("rubber_0.img", Sprites.cacheName(Material.RUBBER, 2))
        assertEquals("metal_0.img", Sprites.cacheName(Material.METAL, 2))
    }

    @Test
    fun `la variante de madera coincide con el puesto del stage, tambien en stages raros`() {
        for (stage in listOf(-3, 0, 1, 10, 11, 2171)) {
            assertEquals(BackgroundPrompts.boothIndex(stage), Sprites.variant(Material.WOOD, stage))
        }
    }

    @Test
    fun `cada elemento tiene su material`() {
        assertEquals(Material.WOOD, Sprites.PLANK)
        assertEquals(Material.WOOD, Sprites.PEG)
        assertEquals(Material.WOOD, Sprites.SHAPE)
        assertEquals(Material.WOOD, Sprites.RING)
        assertEquals(Material.RUBBER, Sprites.BUMPER)
        assertEquals("las figuras de goma, como los rebotadores", Material.RUBBER, Sprites.RUBBER_SHAPE)
        assertEquals(Material.METAL, Sprites.HOOP)
    }

    @Test
    fun `los colores base distinguen rebotadores, aros y madera`() {
        val colors = listOf(Sprites.WOOD_COLOR, Sprites.BUMPER_COLOR, Sprites.PORTAL_COLOR_A, Sprites.PORTAL_COLOR_B, Sprites.RING_COLOR)
        assertEquals(colors.size, colors.toSet().size)
        colors.forEach { assertEquals("opaco", 0xFF, it ushr 24) }
        // El rebotador es verde: es como lo reconoce el jugador
        val green = Sprites.BUMPER_COLOR
        assertTrue((green shr 8 and 0xFF) > (green shr 16 and 0xFF) && (green shr 8 and 0xFF) > (green and 0xFF))
    }

    @Test
    fun `la sombra cae abajo a la derecha y crece con la bola`() {
        val small = Sprites.shadowOffset(20f)
        val big = Sprites.shadowOffset(40f)
        assertTrue(small.x > 0f && small.y > 0f)
        assertTrue("más abajo que a la derecha", small.y > small.x)
        assertEquals(small.x * 2, big.x, 0.001f)
        assertEquals(small.y * 2, big.y, 0.001f)
        assertTrue("discreta: menos de media bola", big.getDistance() < 20f)
        assertTrue(Sprites.SHADOW_ALPHA > 0f && Sprites.SHADOW_ALPHA < 0.6f)
    }

    @Test
    fun `la textura se repite en proporcion a la pantalla, no a sus pixeles`() {
        assertEquals(405f, Sprites.tileSize(1350f), 0.01f)
        // Da igual que la textura sea de 512 o de 1024: en pantalla mide lo mismo
        assertEquals(405f, Sprites.textureScale(1350f, 512) * 512, 0.01f)
        assertEquals(405f, Sprites.textureScale(1350f, 1024) * 1024, 0.01f)
        // Y en una pantalla la mitad de grande, la mitad
        assertEquals(Sprites.textureScale(1350f, 512) / 2, Sprites.textureScale(675f, 512), 0.0001f)
        assertTrue("una textura vacía no rompe la cuenta", Sprites.textureScale(1350f, 0).isFinite())
    }

    @Test
    fun `el angulo y el largo de un tablon inclinado salen de sus puntas`() {
        assertEquals(0f, Sprites.slopeAngle(Offset(10f, 50f), Offset(110f, 50f)), 0.001f)
        assertEquals("v crece hacia abajo: baja hacia la derecha", 45f, Sprites.slopeAngle(Offset(0f, 0f), Offset(100f, 100f)), 0.001f)
        assertEquals("sube hacia la derecha", -45f, Sprites.slopeAngle(Offset(0f, 100f), Offset(100f, 0f)), 0.001f)
        assertEquals(500f, Sprites.slopeLength(Offset(0f, 0f), Offset(300f, 400f)), 0.001f)
        assertEquals("da igual el orden de las puntas", Sprites.slopeLength(Offset(3f, 9f), Offset(40f, 2f)),
            Sprites.slopeLength(Offset(40f, 2f), Offset(3f, 9f)), 0.001f)
    }
}

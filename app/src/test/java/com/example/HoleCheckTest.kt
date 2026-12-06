package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Comprobación de que el agujero pintado en el fondo coincide con el del nivel ([HoleCheck]). */
class HoleCheckTest {
    private val level = LevelManager.levelFor(1)
    private val w = 90
    private val h = 160

    /** Imagen gris con un disco negro del tamaño del agujero en (u, v). */
    private fun imageWithHoleAt(u: Float, v: Float): IntArray {
        val px = IntArray(w * h) { 0xFF808080.toInt() }
        val r = level.holeR * w
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - u * w
            val dy = y - v * h
            if (dx * dx + dy * dy <= r * r) px[y * w + x] = 0xFF000000.toInt()
        }
        return px
    }

    @Test
    fun `acepta la imagen con el agujero en su sitio`() {
        val score = HoleCheck.darkFraction(imageWithHoleAt(level.holeU, level.holeV), w, h, level)
        assertTrue("score $score", score >= HoleCheck.MIN_DARK_FRACTION)
    }

    @Test
    fun `rechaza la imagen con el agujero desplazado`() {
        val score = HoleCheck.darkFraction(imageWithHoleAt(level.holeU - 0.3f, level.holeV + 0.2f), w, h, level)
        assertTrue("score $score", score < HoleCheck.MIN_DARK_FRACTION)
    }

    private fun solid(color: Int) = IntArray(w * h) { color }

    @Test
    fun `una imagen toda negra da 1 y una toda blanca da 0`() {
        assertEquals(1f, HoleCheck.darkFraction(solid(0xFF000000.toInt()), w, h, level), 0f)
        assertEquals(0f, HoleCheck.darkFraction(solid(0xFFFFFFFF.toInt()), w, h, level), 0f)
    }

    @Test
    fun `oscuro se decide por luminosidad, no por un solo canal`() {
        // Azul puro: luma = 0.114 * 255 = 29 -> oscuro. Verde puro: 0.587 * 255 = 150 -> claro.
        assertEquals(1f, HoleCheck.darkFraction(solid(0xFF0000FF.toInt()), w, h, level), 0f)
        assertEquals(0f, HoleCheck.darkFraction(solid(0xFF00FF00.toInt()), w, h, level), 0f)
        // Gris justo por debajo y por encima del umbral de luma (60)
        assertEquals(1f, HoleCheck.darkFraction(solid(0xFF3B3B3B.toInt()), w, h, level), 0f) // 59
        assertEquals(0f, HoleCheck.darkFraction(solid(0xFF3D3D3D.toInt()), w, h, level), 0f) // 61
    }

    @Test
    fun `la transparencia del pixel se ignora`() {
        assertEquals(1f, HoleCheck.darkFraction(solid(0x00000000), w, h, level), 0f)
    }

    @Test
    fun `media zona oscura da aproximadamente la mitad`() {
        // Mitad izquierda negra, mitad derecha blanca, con la frontera en el centro del agujero.
        // Imagen grande para que el redondeo a píxeles no distorsione la proporción.
        val bigW = 900
        val bigH = 1600
        val split = (level.holeU * bigW).toInt()
        val px = IntArray(bigW * bigH) { i -> if (i % bigW < split) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val score = HoleCheck.darkFraction(px, bigW, bigH, level)
        assertEquals(0.5f, score, 0.03f)
        assertTrue(score < HoleCheck.MIN_DARK_FRACTION)
    }

    @Test
    fun `solo cuenta el centro del agujero, no el borde`() {
        // Disco negro de la mitad del radio: cubre (0.5 / 0.6)^2 = 69 % de la zona medida
        val big = 900
        val bigH = 1600
        val px = IntArray(big * bigH) { 0xFFFFFFFF.toInt() }
        val cx = level.holeU * big
        val cy = level.holeV * bigH
        val r = level.holeR * big * 0.5f
        for (y in 0 until bigH) for (x in 0 until big) {
            if ((x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r) px[y * big + x] = 0xFF000000.toInt()
        }
        assertEquals(0.69f, HoleCheck.darkFraction(px, big, bigH, level), 0.03f)
    }

    @Test
    fun `el resultado no depende de la resolucion de la imagen`() {
        fun scoreAt(width: Int, height: Int): Float {
            val px = IntArray(width * height) { 0xFF808080.toInt() }
            val r = level.holeR * width
            for (y in 0 until height) for (x in 0 until width) {
                val dx = x - level.holeU * width
                val dy = y - level.holeV * height
                if (dx * dx + dy * dy <= r * r) px[y * width + x] = 0xFF000000.toInt()
            }
            return HoleCheck.darkFraction(px, width, height, level)
        }
        assertEquals(1f, scoreAt(180, 320), 0f)
        assertEquals(1f, scoreAt(768, 1360), 0f)
    }

    @Test
    fun `un agujero fuera de la imagen da 0 en vez de fallar`() {
        val outside = level.copy(holeU = 3f, holeV = 3f)
        assertEquals(0f, HoleCheck.darkFraction(solid(0xFF000000.toInt()), w, h, outside), 0f)
        // Parcialmente fuera: solo cuenta la parte que cae dentro, sin salirse del array
        val edge = level.copy(holeU = 0f, holeV = 0f)
        assertEquals(1f, HoleCheck.darkFraction(solid(0xFF000000.toInt()), w, h, edge), 0f)
    }
}

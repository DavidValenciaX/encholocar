package com.example

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pruebas de la cadena de modelos con reserva, provocando cada tipo de fallo con modelos falsos.
 * La "imagen" es un solo byte y su valor / 100 es la puntuación del agujero (90 -> 0.90).
 */
class GenerationChainTest {
    private val minScore = 0.85f
    private val score: (ByteArray) -> Float? = { it[0] / 100f }
    private fun image(score: Int) = byteArrayOf(score.toByte())

    /** Modelo falso que devuelve, en cada llamada, el siguiente resultado de [script]. */
    private class Fake(val name: String, attempts: Int, key: String = "clave", script: Array<() -> ByteArray>) {
        var calls = 0
        val provider = GenerationChain.Provider(name, "${name}_KEY", key, attempts) { _ ->
            script[calls++]()
        }
    }

    private suspend fun run(vararg fakes: Fake) =
        GenerationChain.run(fakes.map { it.provider }, minScore, score = score)

    @Test
    fun `el registro dice la puntuacion de cada imagen y el minimo que se pide`() = runTest {
        val log = mutableListOf<String>()
        val flux = Fake("flux", 1, script = arrayOf({ image(90) }))

        GenerationChain.run(listOf(flux.provider), minScore, log = { log += it }, score = score)

        // Antes decía "% oscuro en el objetivo", de cuando se comprobaba el agujero en la imagen
        assertTrue("registro: $log", log.any { it == "flux intento 1: puntuación 0.90 (mínimo 0.85)" })
        assertFalse(log.any { "oscuro" in it })
    }

    @Test
    fun `si el principal acierta no se llama al de reserva`() = runTest {
        val flux = Fake("flux", 2, script = arrayOf({ image(100) }))
        val reserva = Fake("reserva", 1, script = arrayOf({ image(100) }))

        val result = run(flux, reserva)

        assertEquals("flux", result.provider)
        assertTrue(result.accepted)
        assertEquals(1, flux.calls)
        assertEquals(0, reserva.calls)
    }

    @Test
    fun `si la API del principal falla se usa el de reserva sin reintentar`() = runTest {
        val flux = Fake("flux", 2, script = arrayOf({ throw IllegalStateException("HTTP 402: sin saldo") }))
        val reserva = Fake("reserva", 1, script = arrayOf({ image(95) }))

        val result = run(flux, reserva)

        assertEquals("reserva", result.provider)
        assertTrue(result.accepted)
        assertEquals("un fallo de API no se reintenta", 1, flux.calls)
        assertEquals(1, reserva.calls)
    }

    @Test
    fun `si el agujero no cae en su sitio reintenta y luego pasa al de reserva`() = runTest {
        val flux = Fake("flux", 2, script = arrayOf({ image(40) }, { image(59) }))
        val reserva = Fake("reserva", 1, script = arrayOf({ image(100) }))

        val result = run(flux, reserva)

        assertEquals("reserva", result.provider)
        assertEquals("agota sus 2 intentos", 2, flux.calls)
        assertEquals(1, reserva.calls)
    }

    @Test
    fun `si el segundo intento del principal acierta no se llama al de reserva`() = runTest {
        val flux = Fake("flux", 2, script = arrayOf({ image(40) }, { image(90) }))
        val reserva = Fake("reserva", 1, script = arrayOf({ image(100) }))

        val result = run(flux, reserva)

        assertEquals("flux", result.provider)
        assertEquals(0.90f, result.score, 0.001f)
        assertEquals(0, reserva.calls)
    }

    @Test
    fun `si ninguna imagen pasa la comprobacion devuelve la mejor sin aceptarla`() = runTest {
        val flux = Fake("flux", 2, script = arrayOf({ image(40) }, { image(70) }))
        val reserva = Fake("reserva", 1, script = arrayOf({ image(55) }))

        val result = run(flux, reserva)

        assertEquals("flux", result.provider)
        assertEquals(0.70f, result.score, 0.001f)
        assertFalse(result.accepted)
    }

    @Test
    fun `si todos los modelos fallan lanza el ultimo error`() = runTest {
        val last = IllegalStateException("HTTP 429: límite")
        val flux = Fake("flux", 2, script = arrayOf({ throw IllegalStateException("HTTP 500") }))
        val reserva = Fake("reserva", 1, script = arrayOf({ throw last }))

        try {
            run(flux, reserva)
            fail("debía lanzar excepción")
        } catch (e: IllegalStateException) {
            assertSame(last, e)
        }
    }

    @Test
    fun `si el de reserva falla se conserva la imagen imperfecta del principal`() = runTest {
        val flux = Fake("flux", 2, script = arrayOf({ image(40) }, { image(30) }))
        val reserva = Fake("reserva", 1, script = arrayOf({ throw IllegalStateException("HTTP 503") }))

        val result = run(flux, reserva)

        assertEquals("flux", result.provider)
        assertEquals(0.40f, result.score, 0.001f)
        assertFalse(result.accepted)
    }

    @Test
    fun `un modelo sin clave se omite sin llamarlo`() = runTest {
        for (missing in listOf("", "  ", GenerationChain.KEY_PLACEHOLDER)) {
            val flux = Fake("flux", 2, key = missing, script = arrayOf({ image(100) }))
            val reserva = Fake("reserva", 1, script = arrayOf({ image(100) }))

            val result = run(flux, reserva)

            assertEquals("reserva", result.provider)
            assertEquals(0, flux.calls)
        }
    }

    @Test
    fun `sin ninguna clave lanza un error que lo explica`() = runTest {
        val flux = Fake("flux", 2, key = "", script = arrayOf({ image(100) }))
        val reserva = Fake("reserva", 1, key = GenerationChain.KEY_PLACEHOLDER, script = arrayOf({ image(100) }))

        try {
            run(flux, reserva)
            fail("debía lanzar excepción")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("API key"))
        }
    }

    @Test
    fun `una imagen ilegible pasa al siguiente modelo`() = runTest {
        val flux = Fake("flux", 2, script = arrayOf({ byteArrayOf(-1) }))
        val reserva = Fake("reserva", 1, script = arrayOf({ image(100) }))

        val result = GenerationChain.run(listOf(flux.provider, reserva.provider), minScore) {
            if (it[0] < 0) null else it[0] / 100f
        }

        assertEquals("reserva", result.provider)
        assertEquals(1, flux.calls)
    }

    @Test
    fun `la cancelacion no se trata como fallo del modelo`() = runTest {
        val flux = Fake("flux", 2, script = arrayOf({ throw CancellationException("cambio de stage") }))
        val reserva = Fake("reserva", 1, script = arrayOf({ image(100) }))

        try {
            run(flux, reserva)
            fail("debía propagar la cancelación")
        } catch (e: CancellationException) {
            assertEquals(0, reserva.calls)
        }
    }
}

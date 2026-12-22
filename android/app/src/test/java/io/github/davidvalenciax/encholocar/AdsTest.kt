package io.github.davidvalenciax.encholocar

import io.github.davidvalenciax.encholocar.Ads.FIRST_INTERSTITIAL_STAGE
import io.github.davidvalenciax.encholocar.Ads.INTERSTITIAL_EVERY
import io.github.davidvalenciax.encholocar.Ads.INTERSTITIAL_GAP_MS
import io.github.davidvalenciax.encholocar.Ads.Pacing
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdsTest {
    private val real = Ads.Units(
        appId = "ca-app-pub-1234567890123456~1234567890",
        banner = "ca-app-pub-1234567890123456/1111111111",
        interstitial = "ca-app-pub-1234567890123456/2222222222",
        rewarded = "ca-app-pub-1234567890123456/3333333333",
    )

    @Test
    fun `en debug se usan siempre los bloques de prueba, aunque haya otros configurados`() {
        assertEquals(Ads.TEST_UNITS, Ads.unitsFor(debug = true, configured = real))
        assertEquals(Ads.TEST_UNITS, Ads.unitsFor(debug = true, configured = Ads.Units.NONE))
    }

    @Test
    fun `en release se usan los bloques configurados`() {
        assertEquals(real, Ads.unitsFor(debug = false, configured = real))
        val spaced = Ads.Units(" ${real.appId} ", "${real.banner}\n", real.interstitial, real.rewarded)
        assertEquals("sin espacios de más", real, Ads.unitsFor(debug = false, configured = spaced))
    }

    @Test
    fun `en release un marcador apaga los anuncios y uno mal copiado solo su formato`() {
        val placeholders = Ads.Units("PON_AQUI_TU_CLAVE", "PON_AQUI_TU_CLAVE", "PON_AQUI_TU_CLAVE", "PON_AQUI_TU_CLAVE")
        assertEquals(Ads.Units.NONE, Ads.unitsFor(debug = false, configured = placeholders))
        assertFalse(Ads.Units.NONE.any)

        val noApp = real.copy(appId = "")
        assertEquals("sin App ID no se pide ninguno", Ads.Units.NONE, Ads.unitsFor(debug = false, configured = noApp))

        // Un bloque con el App ID en su sitio (~ en vez de /) es un error típico al copiar
        val wrongBanner = real.copy(banner = real.appId)
        val units = Ads.unitsFor(debug = false, configured = wrongBanner)
        assertEquals("", units.banner)
        assertEquals(real.interstitial, units.interstitial)
        assertEquals(real.rewarded, units.rewarded)
        assertTrue(units.any)
    }

    @Test
    fun `los bloques de prueba tienen la forma de AdMob y el App ID es el del manifiesto de debug`() {
        assertEquals(Ads.TEST_UNITS, Ads.unitsFor(debug = false, configured = Ads.TEST_UNITS))
        // app/build.gradle.kts lo pone en el manifiesto; si no coincide, los anuncios no cargan
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle, "\"${Ads.TEST_UNITS.appId}\"" in gradle)
    }

    @Test
    fun `los anuncios van dirigidos a menores y solo aptos para todos los publicos`() {
        assertTrue(Ads.AUDIENCE.childDirected)
        assertTrue(Ads.AUDIENCE.underAgeOfConsent)
        assertEquals("G", Ads.AUDIENCE.maxContentRating)
    }

    /** Gana [times] niveles desde [stage] y dice en cuáles saltó un intersticial (siempre carga). */
    private fun play(from: Int, times: Int, start: Pacing = Pacing(), msPerLevel: Long = INTERSTITIAL_GAP_MS): List<Int> {
        var pacing = start
        var now = 1_000_000L
        val shownBefore = mutableListOf<Int>()
        for (stage in from until from + times) {
            now += msPerLevel
            pacing = pacing.won()
            if (pacing.interstitialDue(stage + 1, now)) {
                shownBefore += stage + 1
                pacing = pacing.shown(now)
            }
        }
        return shownBefore
    }

    @Test
    fun `los primeros niveles no tienen intersticial y despues sale uno cada pocos niveles`() {
        assertEquals(4, FIRST_INTERSTITIAL_STAGE)
        assertEquals(3, INTERSTITIAL_EVERY)
        assertEquals(listOf(4, 7, 10, 13), play(from = 1, times = 12))
    }

    @Test
    fun `nunca sale antes del nivel del primer intersticial aunque se hayan ganado muchos`() {
        val pacing = Pacing(wins = 50)
        assertFalse(pacing.interstitialDue(FIRST_INTERSTITIAL_STAGE - 1, now = 0))
        assertTrue(pacing.interstitialDue(FIRST_INTERSTITIAL_STAGE, now = 0))
    }

    @Test
    fun `entre dos anuncios a pantalla completa pasa al menos el tiempo minimo`() {
        val pacing = Pacing().shown(now = 10_000).won().won().won()
        assertFalse(pacing.interstitialDue(20, now = 10_000 + INTERSTITIAL_GAP_MS - 1))
        assertTrue(pacing.interstitialDue(20, now = 10_000 + INTERSTITIAL_GAP_MS))
        // Pasando niveles muy deprisa, salen menos de uno cada tres
        val fast = play(from = 10, times = 30, msPerLevel = 20_000)
        assertTrue(fast.toString(), fast.size <= 1 + 30 * 20_000 / INTERSTITIAL_GAP_MS)
        assertTrue(fast.toString(), fast.size < 30 / INTERSTITIAL_EVERY)
        assertTrue(fast.zipWithNext().all { (a, b) -> b - a >= INTERSTITIAL_EVERY })
    }

    @Test
    fun `si el intersticial no llega a verse se intenta en el siguiente nivel`() {
        var pacing = Pacing().won().won().won()
        assertTrue(pacing.interstitialDue(10, now = 0))
        // No se marca como visto: el siguiente nivel lo vuelve a intentar
        pacing = pacing.won()
        assertTrue(pacing.interstitialDue(11, now = 0))
    }

    @Test
    fun `ver un recompensado tambien aplaza el siguiente intersticial`() {
        val pacing = Pacing(wins = 10).shown(now = 5_000)
        assertEquals(0, pacing.wins)
        assertFalse(pacing.won().won().won().interstitialDue(20, now = 5_000 + INTERSTITIAL_GAP_MS - 1))
    }

    @Test
    fun `el ritmo se guarda con la actividad y lo que no se entiende se descarta`() {
        listOf(Pacing(), Pacing(wins = 2), Pacing(wins = 0, lastShownAt = 123_456L), Pacing(1, 0L)).forEach {
            assertEquals(it, Pacing.fromArray(it.toArray()))
        }
        assertEquals(Pacing(), Pacing.fromArray(null))
        assertEquals(Pacing(), Pacing.fromArray(longArrayOf()))
        assertEquals(Pacing(), Pacing.fromArray(longArrayOf(1, 2, 3)))
        assertEquals(Pacing(), Pacing.fromArray(longArrayOf(-4, 2)))
    }
}

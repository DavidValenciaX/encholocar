package io.github.davidvalenciax.encholocar

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.google.android.gms.ads.RequestConfiguration
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * La parte de Android de los anuncios: la configuración que recibe el SDK de AdMob, el manifiesto
 * y [NoAds]. Ningún test carga anuncios: el juego se prueba con [FakeAds].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `cada peticion va marcada como dirigida a menores y solo con anuncios aptos para todos`() {
        val config = AdMobSdk.requestConfiguration()
        assertEquals(RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_TRUE, config.tagForChildDirectedTreatment)
        assertEquals(RequestConfiguration.TAG_FOR_UNDER_AGE_OF_CONSENT_TRUE, config.tagForUnderAgeOfConsent)
        assertEquals(RequestConfiguration.MAX_AD_CONTENT_RATING_G, config.maxAdContentRating)
    }

    @Test
    fun `la configuracion sale de la audiencia de Ads`() {
        // Que la traducción no esté fija: otra audiencia da otra configuración
        val config = AdMobSdk.requestConfiguration(Ads.Audience(childDirected = false, underAgeOfConsent = false, maxContentRating = "T"))
        assertEquals(RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_FALSE, config.tagForChildDirectedTreatment)
        assertEquals(RequestConfiguration.TAG_FOR_UNDER_AGE_OF_CONSENT_FALSE, config.tagForUnderAgeOfConsent)
        assertEquals(RequestConfiguration.MAX_AD_CONTENT_RATING_T, config.maxAdContentRating)
    }

    @Test
    fun `el manifiesto de debug lleva el App ID de prueba de AdMob`() {
        // Sin él, el SDK de anuncios cierra la app al arrancar
        val info = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        assertEquals(Ads.TEST_UNITS.appId, info.metaData.getString("com.google.android.gms.ads.APPLICATION_ID"))
    }

    @Test
    fun `la app no pide el identificador de publicidad ni las APIs de publicidad de Android`() {
        val removed = listOf(
            "com.google.android.gms.permission.AD_ID",
            "android.permission.ACCESS_ADSERVICES_AD_ID",
            "android.permission.ACCESS_ADSERVICES_ATTRIBUTION",
            "android.permission.ACCESS_ADSERVICES_TOPICS",
        )
        // El manifiesto propio los quita: si no, el del SDK de AdMob los añade al fusionarse
        val manifest = File("src/main/AndroidManifest.xml").readText()
        removed.forEach {
            assertTrue("El manifiesto debe quitar $it", "<uses-permission android:name=\"$it\" tools:node=\"remove\" />" in manifest)
        }
        // Y en el manifiesto fusionado, el que lleva la app, no queda ninguno
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions.orEmpty().toSet()
        removed.forEach { assertFalse("La app no debe pedir $it", it in requested) }
        assertTrue(requested.toString(), "android.permission.INTERNET" in requested)
    }

    @Test
    fun `sin anuncios no hay banner ni recompensado y los anuncios a pantalla completa terminan al momento`() {
        assertFalse(NoAds.hasBanner)
        assertFalse(NoAds.rewardedReady)
        var interstitial: Boolean? = null
        var rewarded: Boolean? = null
        NoAds.showInterstitial { interstitial = it }
        NoAds.showRewarded { rewarded = it }
        assertEquals(false, interstitial)
        assertEquals(false, rewarded)
    }
}

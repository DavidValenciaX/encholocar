package io.github.davidvalenciax.encholocar

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Los anuncios tal como los ve el juego. El juego no sabe de AdMob: en modo dev y en los tests va
 * [NoAds] (o uno falso), y en la app de verdad [AdMobAds].
 */
interface GameAds {
    /** ¿Lleva banner? Si lo lleva, ocupa siempre su franja, para que el nivel no salte al cargar. */
    val hasBanner: Boolean

    /**
     * La franja del banner. Con [visible] a false (la política o la administración tapan el juego)
     * se queda la franja vacía: un anuncio oculto que sigue contando impresiones va contra las
     * normas de AdMob, y quitar la franja recolocaría el nivel.
     */
    @Composable
    fun Banner(visible: Boolean, modifier: Modifier)

    /** ¿Hay un anuncio recompensado listo para enseñar? La interfaz lo observa. */
    val rewardedReady: Boolean

    /**
     * Enseña un intersticial si hay uno cargado. [onDone] se llama siempre, una vez, al cerrarlo o
     * enseguida si no había ninguno, con si llegó a verse.
     */
    fun showInterstitial(onDone: (shown: Boolean) -> Unit)

    /** Enseña el recompensado. [onDone] se llama siempre, una vez, con si se ganó la recompensa. */
    fun showRewarded(onDone: (rewarded: Boolean) -> Unit)
}

/** Sin anuncios: modo dev, tests y builds sin bloques de AdMob configurados. */
object NoAds : GameAds {
    override val hasBanner = false

    @Composable
    override fun Banner(visible: Boolean, modifier: Modifier) = Unit

    override val rewardedReady = false
    override fun showInterstitial(onDone: (shown: Boolean) -> Unit) = onDone(false)
    override fun showRewarded(onDone: (rewarded: Boolean) -> Unit) = onDone(false)
}

/** El SDK de Google Mobile Ads, que se configura una sola vez por proceso. */
object AdMobSdk {
    private val started = AtomicBoolean(false)

    /** [Ads.AUDIENCE] en el formato del SDK. Va en todas las peticiones de la app. */
    fun requestConfiguration(audience: Ads.Audience = Ads.AUDIENCE): RequestConfiguration =
        RequestConfiguration.Builder()
            .setTagForChildDirectedTreatment(
                if (audience.childDirected) RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_TRUE
                else RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_FALSE,
            )
            .setTagForUnderAgeOfConsent(
                if (audience.underAgeOfConsent) RequestConfiguration.TAG_FOR_UNDER_AGE_OF_CONSENT_TRUE
                else RequestConfiguration.TAG_FOR_UNDER_AGE_OF_CONSENT_FALSE,
            )
            .setMaxAdContentRating(audience.maxContentRating)
            .build()

    /**
     * Aplica [requestConfiguration] antes de nada y arranca el SDK fuera del hilo principal. Los
     * anuncios se pueden pedir enseguida: el SDK espera a estar listo.
     */
    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        MobileAds.setRequestConfiguration(requestConfiguration())
        val app = context.applicationContext
        Thread({ MobileAds.initialize(app) }, "admob-init").start()
    }
}

/**
 * Los anuncios de verdad, con AdMob, para la actividad [activity] y los bloques [units]
 * ([Ads.unitsFor]). Tiene siempre cargado un intersticial y un recompensado, y vuelve a pedirlos
 * tras enseñarlos; si una petición falla, la repite pasado [RETRY_MS].
 *
 * Se crea con cada actividad y se libera con [destroy] cuando la actividad se destruye.
 */
class AdMobAds(private val activity: Activity, private val units: Ads.Units) : GameAds {
    private val main = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var interstitial: InterstitialAd? = null
    private var rewarded by mutableStateOf<RewardedAd?>(null)

    init {
        AdMobSdk.start(activity)
        loadInterstitial()
        loadRewarded()
    }

    override val hasBanner = units.banner.isNotEmpty()
    override val rewardedReady get() = rewarded != null

    private fun request() = AdRequest.Builder().build()

    private fun retry(load: () -> Unit) {
        main.postDelayed({ if (!destroyed) load() }, RETRY_MS)
    }

    private fun loadInterstitial() {
        if (units.interstitial.isEmpty() || destroyed) return
        InterstitialAd.load(activity, units.interstitial, request(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) {
                interstitial = ad
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                Log.w(TAG, "Intersticial sin cargar: ${error.message}")
                retry(::loadInterstitial)
            }
        })
    }

    private fun loadRewarded() {
        if (units.rewarded.isEmpty() || destroyed) return
        RewardedAd.load(activity, units.rewarded, request(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedAd) {
                rewarded = ad
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                Log.w(TAG, "Recompensado sin cargar: ${error.message}")
                retry(::loadRewarded)
            }
        })
    }

    /**
     * Avisa con [onClosed] una sola vez, al cerrar el anuncio o si no llega a enseñarse, con si
     * llegó a verse.
     */
    private fun closing(onClosed: (shown: Boolean) -> Unit) = object : FullScreenContentCallback() {
        private var shown = false
        private var done = false
        private fun finish() {
            if (!done) {
                done = true
                onClosed(shown)
            }
        }

        override fun onAdShowedFullScreenContent() {
            shown = true
        }

        override fun onAdDismissedFullScreenContent() = finish()
        override fun onAdFailedToShowFullScreenContent(error: AdError) {
            Log.w(TAG, "Anuncio sin enseñar: ${error.message}")
            finish()
        }
    }

    override fun showInterstitial(onDone: (shown: Boolean) -> Unit) {
        val ad = interstitial
        if (ad == null || destroyed) return onDone(false)
        interstitial = null
        ad.fullScreenContentCallback = closing { shown ->
            loadInterstitial()
            onDone(shown)
        }
        ad.show(activity)
    }

    override fun showRewarded(onDone: (rewarded: Boolean) -> Unit) {
        val ad = rewarded
        if (ad == null || destroyed) return onDone(false)
        rewarded = null
        var earned = false
        // La recompensa se da al cerrar el anuncio, con el juego otra vez en pantalla
        ad.fullScreenContentCallback = closing {
            loadRewarded()
            onDone(earned)
        }
        ad.show(activity) { earned = true }
    }

    @Composable
    override fun Banner(visible: Boolean, modifier: Modifier) {
        if (!hasBanner) return
        val context = LocalContext.current
        BoxWithConstraints(modifier.fillMaxWidth().background(Color.Black)) {
            val width = maxWidth.value.toInt()
            val size = remember(width) { AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, width) }
            Box(Modifier.fillMaxWidth().height(size.height.dp).testTag(BANNER_TAG), contentAlignment = Alignment.Center) {
                if (visible) {
                    AndroidView(
                        factory = {
                            AdView(it).apply {
                                setAdSize(size)
                                adUnitId = units.banner
                                adListener = object : AdListener() {
                                    override fun onAdFailedToLoad(error: LoadAdError) {
                                        Log.w(TAG, "Banner sin cargar: ${error.message}")
                                        retry { if (isAttachedToWindow) loadAd(request()) }
                                    }
                                }
                                loadAd(request())
                            }
                        },
                        onRelease = { it.destroy() },
                    )
                }
            }
        }
    }

    fun destroy() {
        destroyed = true
        main.removeCallbacksAndMessages(null)
        interstitial = null
        rewarded = null
    }

    companion object {
        private const val TAG = "Encholocar"

        /** Espera antes de repetir una petición de anuncio que falló. */
        const val RETRY_MS = 60_000L

        /** Etiqueta de la franja del banner, para los tests. */
        const val BANNER_TAG = "banner-anuncio"
    }
}

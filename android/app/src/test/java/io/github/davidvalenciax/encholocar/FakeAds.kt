package io.github.davidvalenciax.encholocar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * Anuncios falsos para los tests: nunca cargan el SDK de AdMob ni piden nada a la red. Cuentan lo
 * que se enseña y responden al momento, como si el jugador cerrara el anuncio enseguida.
 *
 * [rewards]: si el jugador ve entero el recompensado (si no, lo cierra antes de tiempo).
 */
class FakeAds(
    override val hasBanner: Boolean = false,
    rewardedReady: Boolean = false,
    var interstitialReady: Boolean = true,
    var rewards: Boolean = true,
) : GameAds {
    override var rewardedReady by mutableStateOf(rewardedReady)
    var interstitials = 0
    var rewardedShown = 0

    @Composable
    override fun Banner(visible: Boolean, modifier: Modifier) {
        Box(modifier.fillMaxWidth().height(BANNER_HEIGHT).testTag(AdMobAds.BANNER_TAG)) {
            if (visible) Text(BANNER_TEXT)
        }
    }

    override fun showInterstitial(onDone: (shown: Boolean) -> Unit) {
        if (interstitialReady) interstitials++
        onDone(interstitialReady)
    }

    override fun showRewarded(onDone: (rewarded: Boolean) -> Unit) {
        rewardedShown++
        onDone(rewards)
    }

    companion object {
        val BANNER_HEIGHT = 50.dp
        const val BANNER_TEXT = "Anuncio de prueba"
    }
}

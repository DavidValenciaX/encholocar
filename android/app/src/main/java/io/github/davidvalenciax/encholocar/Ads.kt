package io.github.davidvalenciax.encholocar

/**
 * Reglas de los anuncios, sin nada de Android: qué bloques de AdMob se usan, a quién van
 * dirigidos y cada cuánto puede salir un intersticial. La parte de Android (el SDK, el banner y
 * los anuncios a pantalla completa) está en `AdMob.kt`.
 *
 * Hay tres formatos: un banner fijo arriba (lejos del tirachinas, que está abajo, para que no se
 * pulse sin querer), un intersticial al pasar de nivel, como mucho cada [INTERSTITIAL_EVERY]
 * niveles y [INTERSTITIAL_GAP_MS], y un anuncio recompensado opcional al quedarse sin intentos,
 * que devuelve los intentos del nivel una vez ([Hud.CONTINUE_WITH_AD]).
 */
object Ads {
    /** Identificadores de AdMob: la app y un bloque por formato. Uno vacío, ese formato apagado. */
    data class Units(val appId: String, val banner: String, val interstitial: String, val rewarded: String) {
        val any get() = banner.isNotEmpty() || interstitial.isNotEmpty() || rewarded.isNotEmpty()

        companion object {
            val NONE = Units("", "", "", "")
        }
    }

    /**
     * Los bloques de prueba que publica Google: funcionan sin cuenta de AdMob, enseñan anuncios
     * marcados como de prueba y nunca cobran ni penalizan. El App ID también está en
     * `app/build.gradle.kts`.
     */
    val TEST_UNITS = Units(
        appId = "ca-app-pub-3940256099942544~3347511713",
        banner = "ca-app-pub-3940256099942544/9214589741",
        interstitial = "ca-app-pub-3940256099942544/1033173712",
        rewarded = "ca-app-pub-3940256099942544/5224354917",
    )

    private val APP_ID = Regex("ca-app-pub-\\d{16}~\\d{10}")
    private val UNIT_ID = Regex("ca-app-pub-\\d{16}/\\d{10}")

    /**
     * Los bloques que usa la app. En debug, siempre los de prueba: pulsar anuncios reales propios
     * está prohibido en AdMob y puede cerrar la cuenta. En release, los de [configured] (del .env)
     * que tengan forma de identificador de AdMob; un marcador o un hueco apaga ese formato, y sin
     * App ID válido no hay ninguno.
     */
    fun unitsFor(debug: Boolean, configured: Units): Units {
        if (debug) return TEST_UNITS
        val appId = configured.appId.trim()
        if (!APP_ID.matches(appId)) return Units.NONE
        fun unit(id: String) = id.trim().takeIf { UNIT_ID.matches(it) } ?: ""
        return Units(appId, unit(configured.banner), unit(configured.interstitial), unit(configured.rewarded))
    }

    /**
     * A quién van los anuncios. El juego es para todas las edades, también niños (política de
     * Familias de Google Play): cada petición se marca como dirigida a menores y por debajo de la
     * edad de consentimiento, y solo admite anuncios aptos para todos los públicos (G). Así Google
     * no personaliza los anuncios ni hace remarketing, y no hace falta pedir consentimiento.
     */
    data class Audience(val childDirected: Boolean, val underAgeOfConsent: Boolean, val maxContentRating: String)

    val AUDIENCE = Audience(childDirected = true, underAgeOfConsent = true, maxContentRating = "G")

    /** El primer intersticial puede salir al llegar a este nivel: los primeros son solo juego. */
    const val FIRST_INTERSTITIAL_STAGE = 4

    /** Como mucho un intersticial cada tantos niveles superados... */
    const val INTERSTITIAL_EVERY = 3

    /** ...y nunca dos (ni uno justo después de un recompensado) con menos tiempo entre medias. */
    const val INTERSTITIAL_GAP_MS = 180_000L

    /**
     * Cuándo toca un intersticial: niveles superados desde el último anuncio a pantalla completa
     * ([wins]) y cuándo salió ([lastShownAt], en milisegundos de un reloj que no retrocede).
     */
    data class Pacing(val wins: Int = 0, val lastShownAt: Long? = null) {
        /** Tras superar un nivel. */
        fun won() = copy(wins = wins + 1)

        /** ¿Sale un intersticial antes de ir a [nextStage]? Se pregunta después de [won]. */
        fun interstitialDue(nextStage: Int, now: Long): Boolean =
            nextStage >= FIRST_INTERSTITIAL_STAGE && wins >= INTERSTITIAL_EVERY &&
                (lastShownAt == null || now - lastShownAt >= INTERSTITIAL_GAP_MS)

        /** Tras ver un anuncio a pantalla completa, intersticial o recompensado. */
        fun shown(now: Long) = Pacing(wins = 0, lastShownAt = now)

        /** Para guardarlo con la actividad: los niveles y la hora, o -1 si aún no salió ninguno. */
        fun toArray() = longArrayOf(wins.toLong(), lastShownAt ?: -1L)

        companion object {
            /** Lo contrario de [toArray]. Lo que no se entienda, como recién abierta la app. */
            fun fromArray(saved: LongArray?): Pacing {
                if (saved == null || saved.size != 2 || saved[0] < 0) return Pacing()
                return Pacing(saved[0].toInt(), saved[1].takeIf { it >= 0 })
            }
        }
    }
}

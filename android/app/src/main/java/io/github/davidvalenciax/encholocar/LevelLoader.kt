package io.github.davidvalenciax.encholocar

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive

/**
 * Calcula los niveles fuera del hilo principal sin dejar trabajando los que ya nadie espera.
 *
 * Calcular un nivel es CPU pura y puede tardar segundos en un móvil. Si cada stage por el que se
 * pasa de largo (en la administración o con los botones del modo dev) se calculara hasta el final,
 * saltar unas decenas de stages dejaría todos los núcleos ocupados durante minutos y el juego
 * perdería frames. Por eso:
 *
 * - Un stage se calcula una sola vez aunque lo pidan varios a la vez.
 * - Un cálculo al que ya no espera nadie se abandona en cuanto se pide **otro** stage. No antes:
 *   al pasar de nivel, el siguiente (que se estaba preparando) se queda un instante sin nadie
 *   esperándolo hasta que el juego lo pide, y ese trabajo se aprovecha.
 *
 * Los stages que trae la app ya calculados ([LevelPack]) no se calculan: se leen.
 *
 * [build] recibe el stage y una función que dice si debe seguir; solo se sustituye en los tests.
 */
class LevelLoader(
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val build: (stage: Int, keepGoing: () -> Boolean) -> LevelSpec = LevelPack::level,
) {
    private class Work(val result: Deferred<LevelSpec>, var waiters: Int = 0)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val running = HashMap<Int, Work>()

    /** El nivel de [stage]. Si quien lo pide se cancela, deja de esperarlo. */
    suspend fun load(stage: Int): LevelSpec {
        val work = synchronized(running) {
            val abandoned = running.filter { (other, it) -> it.result.isCompleted || (other != stage && it.waiters == 0) }
            abandoned.forEach { (other, it) ->
                it.result.cancel()
                running.remove(other)
            }
            running.getOrPut(stage) { Work(scope.async { build(stage) { isActive } }) }.also { it.waiters++ }
        }
        try {
            return work.result.await()
        } finally {
            synchronized(running) { work.waiters-- }
        }
    }
}

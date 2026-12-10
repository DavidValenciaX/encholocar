package com.example

import kotlinx.coroutines.CancellationException
import java.util.Locale

/**
 * Cadena de modelos de imagen con reserva: se prueban en orden hasta que uno devuelve una imagen
 * válida. Sin dependencias de Android, para poder probar los fallos con tests unitarios.
 */
object GenerationChain {
    const val KEY_PLACEHOLDER = "PON_AQUI_TU_CLAVE"

    /** Un modelo de la cadena: [attempts] intentos si su imagen no pasa la comprobación. */
    class Provider(
        val name: String,
        val keyName: String,
        val key: String,
        val attempts: Int,
        val request: suspend (key: String) -> ByteArray,
    )

    /** [accepted] es false si ninguna imagen pasó la comprobación y esta es solo la mejor. */
    class Result(val bytes: ByteArray, val provider: String, val score: Float, val accepted: Boolean)

    /**
     * Recorre [providers] en orden:
     *  - sin clave configurada: se omite;
     *  - si la petición lanza una excepción (sin saldo, límite, red...): pasa al siguiente modelo,
     *    porque reintentar el mismo no suele ayudar;
     *  - si [score] devuelve null (imagen ilegible): pasa al siguiente modelo;
     *  - si la puntuación es menor que [minScore]: reintenta hasta agotar sus intentos y sigue.
     *
     * Devuelve la primera imagen que alcanza [minScore] o, si ninguna lo hace, la de mayor
     * puntuación. Si ningún modelo devuelve imagen, lanza el último error.
     */
    suspend fun run(
        providers: List<Provider>,
        minScore: Float,
        log: (String) -> Unit = {},
        score: (ByteArray) -> Float?,
    ): Result {
        var best: Result? = null
        var lastError: Exception? = null

        chain@ for (provider in providers) {
            if (provider.key.isBlank() || provider.key == KEY_PLACEHOLDER) {
                log("${provider.name}: ${provider.keyName} no configurada en .env; se omite")
                continue
            }
            for (attempt in 1..provider.attempts) {
                log("Generando con ${provider.name} (intento $attempt)...")
                val bytes = try {
                    provider.request(provider.key)
                } catch (e: CancellationException) {
                    throw e // el jugador cambió de stage: no es un fallo del modelo
                } catch (e: Exception) {
                    log("${provider.name} falló: ${e.message}; paso al siguiente modelo")
                    lastError = e
                    continue@chain
                }
                val s = score(bytes)
                if (s == null) {
                    log("${provider.name}: imagen no decodificable; paso al siguiente modelo")
                    lastError = IllegalStateException("${provider.name}: imagen no decodificable")
                    continue@chain
                }
                log("${provider.name} intento $attempt: puntuación ${"%.2f".format(Locale.ROOT, s)} (mínimo ${"%.2f".format(Locale.ROOT, minScore)})")
                val result = Result(bytes, provider.name, s, accepted = s >= minScore)
                if (result.accepted) return result
                if (best == null || s > best.score) best = result
            }
        }
        return best
            ?: throw (lastError ?: IllegalStateException("No hay ninguna API key configurada en .env"))
    }
}

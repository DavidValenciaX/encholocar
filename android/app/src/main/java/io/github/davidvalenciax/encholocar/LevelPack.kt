package io.github.davidvalenciax.encholocar

/**
 * Niveles precalculados que trae la app, para no tener que calcularlos en el móvil.
 *
 * Calcular un nivel ([LevelManager.levelFor]) mide cientos de tiros y tarda segundos en un móvil:
 * quien gana varios niveles seguidos muy rápido llega a uno que aún no está. Pero el cálculo es
 * determinista (la semilla es [LevelManager.LAYOUT_VERSION] y el stage), así que sale igual en
 * todos los dispositivos: los [STAGES] primeros se calculan una vez, al grabar las fotos fijas
 * (`.\dev.ps1 golden`), y viajan en el APK ([RESOURCE]). Los que pasan de ahí se siguen
 * calculando en el móvil.
 *
 * El archivo es texto, un elemento por línea, para que su diff diga qué stages cambiaron. Los
 * números van con [Float.toString], que al leerlos devuelve el mismo Float bit a bit. La primera
 * línea útil dice con qué [LevelManager.LAYOUT_VERSION] se generó: si no es la actual, no se usa
 * nada de él. `LevelPackTest` vigila que coincida exactamente con lo que calcula [LevelManager.levelFor].
 *
 * [LevelManager.levelFor] no lo mira nunca: sigue calculando de verdad, para que las fotos fijas
 * detecten cualquier cambio del generador. Lo usa [LevelLoader], a través de [level].
 */
object LevelPack {
    /** Stages que trae el archivo: del 1 a este. */
    const val STAGES = 300

    /** Recurso Java (en `src/main/resources`) con los niveles. Ruta absoluta: no depende del paquete. */
    const val RESOURCE = "/encholocar_levels.txt"

    /**
     * Los niveles que trae la app, por stage. Se leen la primera vez que se piden (lejos del hilo
     * principal: lo hace [LevelLoader]). Si el archivo falta, está dañado o es de otra versión,
     * queda vacío y todo se calcula como antes.
     */
    val bundled: Map<Int, LevelSpec> by lazy {
        read(LevelPack::class.java.getResourceAsStream(RESOURCE)?.use { it.reader(Charsets.UTF_8).readText() })
    }

    /** El nivel del stage: el que trae la app si lo tiene; si no, lo calcula ([LevelManager.levelFor]). */
    fun level(stage: Int, keepGoing: () -> Boolean = { true }): LevelSpec =
        levelFrom(bundled, stage, keepGoing, LevelManager::levelFor)

    internal fun levelFrom(
        pack: Map<Int, LevelSpec>,
        stage: Int,
        keepGoing: () -> Boolean,
        build: (Int, () -> Boolean) -> LevelSpec,
    ): LevelSpec = pack[stage] ?: build(stage, keepGoing)

    /** Lee [text] sin lanzar errores: vacío si no hay texto, si está dañado o si es de otra versión. */
    internal fun read(text: String?, layout: Int = LevelManager.LAYOUT_VERSION): Map<Int, LevelSpec> =
        if (text == null) emptyMap() else runCatching { decode(text, layout) }.getOrDefault(emptyMap())

    // ---- Formato ----

    private const val HEADER = "# Encholocar: niveles precalculados. Lo graba LevelPackTest (.\\dev.ps1 golden); no se edita a mano."

    /** El texto del archivo con [levels], generados con [layout]. */
    fun encode(levels: List<LevelSpec>, layout: Int = LevelManager.LAYOUT_VERSION): String = buildString {
        appendLine(HEADER)
        appendLine("layout $layout")
        for (level in levels) {
            appendLine("stage ${level.stage}")
            appendLine(line("hole", level.holeU, level.holeV, level.holeR) + sway(level.holeSway))
            appendLine(line("wind", level.wind))
            appendLine("challenge ${if (level.challenge.atMost) "most" else "least"} ${level.challenge.bounces}")
            level.obstacles.forEach { appendLine(line("rect", it.u, it.v, it.w, it.h) + sway(it.sway)) }
            level.slopes.forEach { appendLine(line("slope", it.u1, it.v1, it.u2, it.v2, it.h) + sway(it.sway)) }
            level.pegs.forEach { appendLine(line("peg", it.u, it.v, it.r) + sway(it.sway) + orbit(it.orbit)) }
            level.bumpers.forEach { appendLine(line("bumper", it.u, it.v, it.r) + sway(it.sway) + orbit(it.orbit)) }
            level.portal?.let { appendLine(line("portal", it.u1, it.v1, it.u2, it.v2, it.r)) }
            level.shapes.forEach {
                val material = if (it.rubber) "rubber" else "wood"
                appendLine(line("shape ${it.kind.name}", it.u, it.v, it.r, it.angle) + " $material" + sway(it.sway) + spin(it.spin))
            }
            appendLine("end")
        }
    }

    private fun line(tag: String, vararg values: Float) = values.joinToString(" ", prefix = "$tag ") { it.toString() }

    private fun sway(sway: NSway?) =
        sway?.let { " sway ${it.travel} ${it.period} ${it.phase} ${if (it.vertical) "v" else "h"}" }.orEmpty()

    private fun orbit(orbit: NOrbit?) =
        orbit?.let { " orbit ${it.u} ${it.v} ${it.period} ${clockwise(it.clockwise)}" }.orEmpty()

    private fun spin(spin: NSpin?) = spin?.let { " spin ${it.period} ${clockwise(it.clockwise)}" }.orEmpty()

    private fun clockwise(clockwise: Boolean) = if (clockwise) "cw" else "ccw"

    /**
     * Los niveles de [text], por stage. Vacío si se generó con otra [layout]. Lanza
     * [IllegalArgumentException] si el texto está dañado.
     */
    fun decode(text: String, layout: Int = LevelManager.LAYOUT_VERSION): Map<Int, LevelSpec> {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.iterator()
        require(lines.hasNext()) { "Archivo de niveles vacío" }
        val version = lines.next().split(' ')
        require(version.size == 2 && version[0] == "layout") { "Falta la versión del archivo de niveles" }
        if (version[1].toInt() != layout) return emptyMap()

        val levels = LinkedHashMap<Int, LevelSpec>()
        var current: Builder? = null
        for (raw in lines) {
            val t = Tokens(raw)
            val tag = t.word()
            if (tag == "stage") {
                require(current == null) { "Falta el end del stage ${current?.stage}" }
                current = Builder(t.int())
                t.done()
            } else {
                val b = requireNotNull(current) { "«$raw» fuera de un stage" }
                when (tag) {
                    "hole" -> { b.hole = Triple(t.float(), t.float(), t.float()); b.holeSway = t.sway() }
                    "wind" -> b.wind = t.float()
                    "challenge" -> b.challenge = Challenge(atMost = t.choice("most", "least"), bounces = t.int())
                    "rect" -> b.rects += NRect(t.float(), t.float(), t.float(), t.float(), t.sway())
                    "slope" -> b.slopes += NSlope(t.float(), t.float(), t.float(), t.float(), t.float(), t.sway())
                    "peg" -> b.pegs += NPeg(t.float(), t.float(), t.float(), t.sway(), t.orbit())
                    "bumper" -> b.bumpers += NBumper(t.float(), t.float(), t.float(), t.sway(), t.orbit())
                    "portal" -> { require(b.portal == null) { "Dos portales en el stage ${b.stage}" }; b.portal = NPortal(t.float(), t.float(), t.float(), t.float(), t.float()) }
                    "shape" -> b.shapes += NShape(
                        kind = ShapeKind.valueOf(t.word()), u = t.float(), v = t.float(), r = t.float(), angle = t.float(),
                        rubber = t.choice("rubber", "wood"), sway = t.sway(), spin = t.spin(),
                    )
                    "end" -> {
                        require(b.stage !in levels) { "Stage ${b.stage} repetido" }
                        levels[b.stage] = b.build()
                        current = null
                    }
                    else -> throw IllegalArgumentException("Línea desconocida: «$raw»")
                }
                t.done()
            }
        }
        require(current == null) { "Falta el end del stage ${current?.stage}" }
        return levels
    }

    private class Builder(val stage: Int) {
        var hole: Triple<Float, Float, Float>? = null
        var holeSway: NSway? = null
        var wind: Float? = null
        var challenge: Challenge? = null
        val rects = mutableListOf<NRect>()
        val slopes = mutableListOf<NSlope>()
        val pegs = mutableListOf<NPeg>()
        val bumpers = mutableListOf<NBumper>()
        var portal: NPortal? = null
        val shapes = mutableListOf<NShape>()

        fun build(): LevelSpec {
            val (u, v, r) = requireNotNull(hole) { "Al stage $stage le falta el agujero" }
            return LevelSpec(
                stage = stage, holeU = u, holeV = v, holeR = r,
                obstacles = rects, slopes = slopes, pegs = pegs,
                wind = requireNotNull(wind) { "Al stage $stage le falta el viento" },
                bumpers = bumpers, portal = portal,
                challenge = requireNotNull(challenge) { "Al stage $stage le falta el reto" },
                shapes = shapes, holeSway = holeSway,
            )
        }
    }

    /** Las palabras de una línea, leídas en orden. */
    private class Tokens(private val line: String) {
        private val words = line.split(' ').filter { it.isNotEmpty() }
        private var next = 0

        fun word(): String = words.getOrNull(next++) ?: throw IllegalArgumentException("Faltan datos en «$line»")
        fun float(): Float = word().toFloat()
        fun int(): Int = word().toInt()
        fun choice(yes: String, no: String): Boolean = when (word()) {
            yes -> true
            no -> false
            else -> throw IllegalArgumentException("Se esperaba $yes o $no en «$line»")
        }

        /** Lee un bloque opcional que empieza por [tag]. */
        private fun <T> optional(tag: String, read: () -> T): T? =
            if (words.getOrNull(next) == tag) { next++; read() } else null

        fun sway() = optional("sway") { NSway(travel = float(), period = int(), phase = float(), vertical = choice("v", "h")) }
        fun orbit() = optional("orbit") { NOrbit(u = float(), v = float(), period = int(), clockwise = choice("cw", "ccw")) }
        fun spin() = optional("spin") { NSpin(period = int(), clockwise = choice("cw", "ccw")) }

        fun done() = require(next == words.size) { "Sobran datos en «$line»" }
    }
}

package io.github.davidvalenciax.encholocar

import androidx.compose.ui.geometry.Offset
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Fotos fijas del comportamiento actual (ver [Golden]): niveles, disposiciones candidatas, tiros
 * simulados fotograma a fotograma, medidas de dificultad y textos. No dicen si algo está bien,
 * sino que no ha cambiado: son la red para refactorizar sin alterar el juego.
 *
 * Los niveles de los stages 1 a 160 son los mismos que calcula [LevelReachabilityTest]; como la
 * caché de [LevelManager.levelFor] se comparte, solo los paga la primera clase que los pide.
 */
class GoldenMasterTest {
    private val stages = 1..160

    /** Tiros de la rejilla de [Difficulty.measure]: 81 direcciones (de 10° a 170°, de 2 en 2) por 21 fuerzas. */
    private val LAUNCH_SHOTS = 81 * 21

    /** Pantallas: un móvil alargado (recorta los lados), una tablet (deja franjas) y un móvil tumbado. */
    private val screens = listOf(1080f to 2400f, 1600f to 2560f, 2400f to 1080f)

    /** Tiros de la foto de trayectorias: 6 direcciones por 3 fuerzas. */
    private val shots: List<Pair<Int, Float>> = (15..165 step 30).flatMap { a -> listOf(0.55f, 0.75f, 1f).map { a to it } }

    @Test
    fun `los niveles de cada stage no cambian`() {
        Golden.check(
            "levels",
            stages.map { "stage $it" to "${Fingerprint.of(LevelManager.levelFor(it).toString())} ${LevelManager.levelFor(it).challenge.label}" },
        ) { LevelManager.levelFor(it.removePrefix("stage ").toInt()).toString() }
    }

    @Test
    fun `las disposiciones candidatas no cambian`() {
        val intensities = listOf(0f, 0.5f, 1f)
        fun key(stage: Int, attempt: Int, x: Float) = "stage $stage attempt $attempt intensity $x"
        val lines = (1..200).flatMap { stage ->
            (0..2).flatMap { attempt ->
                intensities.map { x ->
                    val level = LevelManager.candidate(stage, attempt, x)
                    key(stage, attempt, x) to "${Fingerprint.of(level.toString())} overlaps=${LevelManager.hasOverlaps(level)}"
                }
            }
        }
        Golden.check("candidates", lines) { k ->
            val parts = k.split(" ")
            LevelManager.candidate(parts[1].toInt(), parts[3].toInt(), parts[5].toFloat()).toString()
        }
    }

    @Test
    fun `el mundo en pixeles de cada nivel no cambia en ninguna pantalla ni en ningun frame`() {
        val frames = listOf(0, 1, 97, 1234)
        val lines = stages.flatMap { stage ->
            val level = LevelManager.levelFor(stage)
            screens.map { (w, h) ->
                val world = World.of(level, w, h)
                val print = Fingerprint().also { fp -> fp.world(world); frames.forEach { fp.world(world.at(it)) } }
                "stage $stage ${w.toInt()}x${h.toInt()}" to "${print.hex()} moves=${world.moves}"
            }
        }
        Golden.check("worlds", lines)
    }

    @Test
    fun `los tiros simulados fotograma a fotograma no cambian`() {
        val levels = stages.map { LevelManager.levelFor(it) } +
            (161..200).map { LevelManager.candidate(it, 0, 1f) }
        val lines = levels.flatMap { level ->
            screens.map { (w, h) ->
                val world = World.of(level, w, h)
                val print = Fingerprint()
                val results = shots.mapIndexed { i, (angle, force) ->
                    val rad = angle * PI / 180
                    val speed = world.maxLaunchSpeed * force
                    val vel = Offset((cos(rad) * speed).toFloat(), (-sin(rad) * speed).toFloat())
                    trajectory(world, vel, if (world.moves) Difficulty.launchFrame(i) else 0, print)
                }
                val holed = results.count { it == ShotResult.HOLED }
                "stage ${level.stage} ${w.toInt()}x${h.toInt()}" to "${print.hex()} holed=$holed/${shots.size}"
            }
        }
        Golden.check("trajectories", lines)
    }

    @Test
    fun `la medida de dificultad de cada nivel no cambia`() {
        val lines = stages.flatMap { stage ->
            val level = LevelManager.levelFor(stage)
            val reference = Difficulty.measure(level)
            val line = "stage $stage" to measured(reference)
            // La pantalla ancha, en uno de cada cinco: cada medida cuesta lo suyo
            if (stage % 5 != 0) listOf(line)
            else listOf(line, "stage $stage wide" to measured(Difficulty.measure(World.of(level, Difficulty.WIDE_W, Difficulty.WIDE_H))))
        }
        Golden.check("measures", lines)
    }

    @Test
    fun `la curva de dificultad y los mundos no cambian`() {
        val lines = (1..300).map { stage ->
            "stage $stage" to listOf(
                Difficulty.baseEase(stage), Difficulty.targetEase(stage), Difficulty.worldOf(stage),
                Difficulty.placeInWorld(stage), Difficulty.isBoss(stage), checkpointFor(stage),
                LevelManager.progress(stage), LevelManager.barsFor(stage), LevelManager.shapeKindsFor(stage).map { it.name },
                LevelManager.introducesShape(stage), LevelManager.introducesMovingPlank(stage),
                LevelManager.introducesMovingSlope(stage), LevelManager.introducesMovingPeg(stage),
                LevelManager.introducesMovingBumper(stage), LevelManager.introducesOrbitingPeg(stage),
                LevelManager.introducesOrbitingBumper(stage), LevelManager.introducesRubberShape(stage),
                LevelManager.introducesMovingShape(stage), LevelManager.introducesMovingHole(stage),
                LevelManager.introducesSpinningShape(stage),
            ).joinToString(" ")
        } + ("launchFrames" to Fingerprint().also { fp -> (0 until LAUNCH_SHOTS).forEach { fp.add(Difficulty.launchFrame(it)) } }.hex())
        Golden.check("difficulty", lines)
    }

    @Test
    fun `las figuras no cambian`() {
        val lines = ShapeKind.entries.map { kind ->
            kind.name to listOf(
                kind.label, kind.plural, kind.concave, kind.upright, kind.size, kind.spinSize, kind.canSpin,
                kind.canBeRubber, kind.rubberAngles,
                LevelManager.SHAPE_ANGLES.filter { kind.canSway(true, it.toFloat()) },
                LevelManager.SHAPE_ANGLES.filter { kind.canSway(false, it.toFloat()) },
                kind.outline.joinToString(";") { (x, y) -> "$x,$y" },
            ).joinToString(" | ")
        }
        Golden.check("shapes", lines)
    }

    @Test
    fun `los textos del marcador no cambian`() {
        val perStage = (1..300).map { stage ->
            "stage $stage" to listOf(
                Hud.title(stage), Hud.worldDescription(stage), Hud.checkpointBanner(stage), Stars.worldLabel(stage),
                Fingerprint.of(Hud.worldSlots(stage).joinToString(",") { "${it.stage}:${it.progress}:${it.checkpoint}:${it.boss}" }, 12),
                Hud.backToCheckpoint(checkpointFor(stage)), Hud.retry(checkpointFor(stage)),
            ).joinToString(" | ")
        }
        val challenges = (0..7).flatMap { listOf(Challenge(true, it), Challenge(false, it)) }
        val perChallenge = challenges.flatMap { c ->
            (0..8).map { bounces ->
                "challenge ${c.atMost} ${c.bounces} bounces $bounces" to listOf(
                    c.label, Stars.challengeLabel(c), c.metBy(bounces), Hud.bounceCount(c, bounces),
                    (0..2).map { misses -> Stars.earned(misses, bounces, c) },
                    Hud.starChecklist(0, bounces, c).map { it.description },
                    Hud.starChecklist(1, bounces, c).map { it.description },
                ).joinToString(" | ")
            }
        }
        val misc = (-1..6).map { n ->
            "n $n" to listOf(
                Stars.text(n), Hud.streakLabel(n), Hud.starsKept(n), Hud.attemptDots(n, false), Hud.attemptDots(n, true),
            ).joinToString(" | ")
        } + listOf(
            "constants" to listOf(Hud.PAINTING, Hud.BANNER_MILLIS, Hud.WIN_TITLE, Hud.NEXT_LEVEL, Hud.GAME_OVER_TITLE).joinToString(" | "),
            "error" to listOf(Hud.backgroundError(null, false), Hud.backgroundError("HTTP 500", false),
                Hud.backgroundError(null, true), Hud.backgroundError("HTTP 500", true)).joinToString(" | "),
        )
        Golden.check("hud", perStage + perChallenge + misc)
    }

    @Test
    fun `el viento y sus efectos no cambian`() {
        val winds = (-45..45).map { it / 100f }
        val lines = winds.map { wind ->
            "wind $wind" to listOf(
                windLabel(wind), Effects.windLevel(wind), Effects.windArrows(wind), Effects.windDescription(wind),
                Effects.gustPeriodMillis(wind),
                Fingerprint().addAll(listOf(0f, 0.25f, 0.5f, 0.99f)) { phase ->
                    addAll(Effects.gusts(wind, phase)) { g ->
                        add(g.u).add(g.v).add(g.length).add(g.toRight).add(g.alpha).add(g.shape.name).add(g.from).add(g.to)
                    }
                }.hex(),
            ).joinToString(" | ")
        }
        val shapes = GustShape.entries.map { shape ->
            "gust ${shape.name}" to Fingerprint()
                .addAll(Effects.gustLine(shape)) { add(it) }
                .addAll(Effects.gustOutline(shape, 0.1f, 0.8f, 12f)) { add(it) }
                .addAll(Effects.gustOutline(shape, -1f, 2f, 5f)) { add(it) }
                .hex()
        }
        val sparks = listOf(
            "burst" to Fingerprint().addAll(Effects.burst(Offset(300f, 500f), Effects.HOLE_SPARKS, 9f, 42)) { spark(it) }.hex(),
            "sparks" to Fingerprint().also { fp ->
                var s = Effects.burst(Offset(10f, 20f), 12, 5f, 7)
                repeat(60) { s = Effects.step(s, 0.4f); fp.addAll(s) { spark(it) } }
            }.hex(),
            "trail" to Fingerprint().also { fp ->
                var t = emptyList<Offset>()
                repeat(30) { t = Effects.trail(t, Offset(it.toFloat(), it * 2f)); fp.addAll(t) { add(it) } }
            }.hex(),
            "aim" to Fingerprint().also { fp ->
                listOf(0f, 3f, 40f, 400f).forEach { len -> fp.addAll(Effects.aimDashes(Offset(5f, 5f), Offset(5f + len, 5f - len / 2), 6f)) { add(it.start).add(it.end) } }
            }.hex(),
            "shading" to Effects.BALL_SHADING.joinToString(";") { "${it.offset.x},${it.offset.y},${it.radius},${it.color}" },
        )
        Golden.check("effects", lines + shapes + sparks)
    }

    @Test
    fun `los prompts y las texturas de cada stage no cambian`() {
        val lines = (1..300).map { stage ->
            val theme = BackgroundPrompts.themeFor(stage)
            "stage $stage" to listOf(
                Fingerprint.of(BackgroundPrompts.scene(stage)), theme.booth, Fingerprint.of(theme.mural, 8), BackgroundPrompts.boothIndex(stage),
                Material.entries.joinToString(",") { "${Fingerprint.of(BackgroundPrompts.texture(it, stage), 8)}:${Sprites.cacheName(it, stage)}" },
            ).joinToString(" | ")
        } + listOf(
            "counts" to "${BackgroundPrompts.pieceCounts} ${BackgroundPrompts.boothCount} ${BackgroundPrompts.woodCount}",
            "materials" to Material.entries.joinToString(",") { "${it.name}:${Sprites.label(it)}:${Sprites.usage(it)}" },
        )
        Golden.check("prompts", lines) { k ->
            k.removePrefix("stage ").toIntOrNull()?.let { BackgroundPrompts.scene(it) } ?: ""
        }
    }

    private fun measured(m: Difficulty.Measure) =
        "shots=${m.shots} wins=${m.wins} ease=${m.ease} bounces=${Fingerprint().addAll(m.winBounces) { add(it) }.hex(12)}"

    /** Simula un tiro como [Physics.fly], metiendo en [print] el estado de la bola en cada frame. */
    private fun trajectory(world: World, vel: Offset, launchedAt: Int, print: Fingerprint): ShotResult {
        var ball = Ball(world.start, vel, launchedAt = launchedAt)
        while (true) {
            val (next, result) = Physics.step(world, ball)
            ball = next
            print.add(ball.pos).add(ball.vel).add(ball.frames).add(ball.stillFrames).add(ball.bounces)
                .add(ball.portalTrips).add(ball.inPortal).add(ball.touching).add(ball.onWall)
            if (result != ShotResult.FLYING) {
                print.add(result.name)
                // Lo mismo que dice Physics.fly, que es lo que usa el juego
                val flight = Physics.fly(world, vel, launchedAt = launchedAt)
                check(flight == Flight(result, ball.bounces, ball.frames)) { "fly no coincide con step" }
                return result
            }
        }
    }

    private fun Fingerprint.spark(s: Spark) { add(s.pos).add(s.vel).add(s.life).add(s.tint) }

    private fun Fingerprint.world(w: World) {
        add(w.screenW).add(w.screenH).add(w.frame).add(w.hole).add(w.holeRadius).add(w.ballRadius).add(w.start)
        add(w.gravity).add(w.maxLaunchSpeed).add(w.wind).add(w.leftWall).add(w.rightWall).add(w.moves)
        addAll(w.obstacles) { add(it) }
        addAll(w.slopes) { add(it.a).add(it.b).add(it.radius) }
        addAll(w.pegs) { add(it.center).add(it.radius) }
        addAll(w.bumpers) { add(it.center).add(it.radius) }
        add(w.portal != null); w.portal?.let { add(it.a).add(it.b).add(it.radius) }
        addAll(w.shapes) { s -> addAll(s.points) { add(it) }; add(s.rubber); add(s.pivot != null); s.pivot?.let { add(it) } }
        add(w.holeTrack != null); w.holeTrack?.let { add(it.first).add(it.second) }
        // Los movimientos se ven en el mundo de cada frame ([World.at]); aquí, cuántos hay de cada uno
        add(w.plankSways.count { it != null }).add(w.slopeSways.count { it != null }).add(w.pegMotions.count { it != null })
        add(w.bumperMotions.count { it != null }).add(w.shapeMotions.count { it != null }).add(w.shapeSpins.count { it != null })
        add(w.holeMotion != null)
    }
}

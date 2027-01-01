package com.github.epsilon.modules.impl.player.notebot

import com.github.epsilon.Constants
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.gui.screen.notebot.NotebotSongsScreen
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
import net.minecraft.tags.ItemTags
import net.minecraft.util.Util
import net.minecraft.world.InteractionHand
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.NoteBlock
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument
import net.minecraft.world.phys.Vec3
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.TimeUnit
import kotlin.io.path.name
import kotlin.math.ceil
import com.github.epsilon.assets.i18n.EpsilonTranslations.Notebot as Text

object Notebot : Module("Notebot", Category.PLAYER) {
    private enum class Mode {
        ExactInstruments,
        AnyInstrument
    }

    private enum class Detection {
        BlockState,
        BelowBlock
    }

    private val sgGeneral = settingGroup("General")
    private val sgNoteMap = settingGroup("Note Map")

    init {
        buttonSetting("Open Songs", { mc.gui.setScreen(NotebotSongsScreen(mc.gui.screen())) })
        buttonSetting("Align Center", ::alignCenter)
        buttonSetting("Pause / Resume", { setPaused(!paused) })
        buttonSetting("Stop", ::stop)
    }

    private val tickDelay by intSetting("Tick Delay", 1, 1..20, 1).group(sgGeneral)
    private val batchSize by intSetting("Concurrent Tune Blocks", 1, 1..20, 1).group(sgGeneral)
    private val mode by enumSetting("Mode", Mode.ExactInstruments).group(sgGeneral)
    private val detection by enumSetting(
        "Instrument Detection",
        Detection.BlockState,
        { mode == Mode.ExactInstruments }).group(sgGeneral)
    private val polyphonic by boolSetting("Polyphonic", true).group(sgGeneral)
    private val rotate by boolSetting("Auto Rotate", true).group(sgGeneral)
    private val autoPlay by boolSetting("Auto Play", false).group(sgGeneral)
    private val transpose by boolSetting("Transpose Out Of Range", false).group(sgGeneral)
    private val swing by boolSetting("Swing Arm", true).group(sgGeneral)
    private val checkDelay by intSetting("Recheck Delay", 10, 1..20, 1).group(sgGeneral)
    private val instruments = Instrument.entries.filterNot { it == Instrument.NONE }.associateWith {
        enumSetting(it.toString(), it, { mode == Mode.ExactInstruments }).group(sgNoteMap)
    }
    private val overlay = NotebotOverlay(this)

    internal val directory: Path get() = ConfigManager.configDir.resolve("notebot")
    private var session: Session? = null
    internal var lastError: String? = null
        private set
    internal val paused get() = session?.paused == true
    internal val elapsedTicks get() = session?.tick ?: 0

    /** 曲库只在元数据或阶段变化时重组。播放位置由进度条绘制时读取，不暴露可变的调音计划。 */
    internal data class Playback(
        val file: Path,
        val preview: Boolean,
        val state: TranslateComponent,
        val title: String?,
        val author: String?,
        val durationTicks: Int,
        val remainingBlocks: Int,
    )

    internal fun playback(): Playback? = session?.let {
        Playback(
            it.file, it.preview, state(it), it.song?.title, it.song?.author,
            it.song?.lastTick?.plus(1) ?: 0, it.plan?.remaining?.size ?: 0,
        )
    }

    /** 每次选曲独立持有加载任务和调音状态，切歌后旧任务无法回写当前曲目。 */
    private class Session(
        val file: Path,
        val preview: Boolean,
        val detection: Detection,
        val options: SongOptions,
    ) {
        val loading: CompletableFuture<Song> =
            CompletableFuture.supplyAsync({ SongDecoder.read(file, options) }, Util.nonCriticalIoPool())
                .orTimeout(60, TimeUnit.SECONDS)
        var song: Song? = null
        var plan: NoteBlockPlan? = null
        var paused = false
        var tick = 0
        var delay = 0
        var waitTicks = 0
        var retries = 0
        var aimTicks = 0
        var heldRotation: Rotation? = null
        var highlighted = emptyList<BlockPos>()
    }

    override fun getInfo(): String? = session?.let { state(it).getTranslatedName() }

    init {
        onEnable {
            stop()
        }

        onDisable {
            stop()
        }

        handler<GameLeftEvent> {
            stop()
        }

        handler<LevelUpdateEvent> {
            stop()
        }

        handler<ClientTickEvent.Pre> {
            session?.highlighted = emptyList()
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.LOWEST) {
            val current = session ?: return@safeEventHandler
            if (current.paused || !rotate) current.heldRotation = null
            if (!current.paused && !mc.isPaused) tick(current)
        }

        safeEventHandler<Render3DEvent> { event ->
            val current = session ?: return@safeEventHandler
            val plan = current.plan ?: return@safeEventHandler
            overlay.boxes(event, level, plan, current.highlighted)
        }

        safeEventHandler<Render2DEvent.Level> { event ->
            val plan = session?.plan ?: return@safeEventHandler
            overlay.labels(event, level, plan)
        }
    }

    internal fun scanSongs(): List<Path> {
        Files.createDirectories(directory)
        return Files.list(directory).use { files ->
            files.filter(SongDecoder::supports).toList().sortedBy { it.name.lowercase() }
        }
    }

    internal fun listSongs(): List<Path> = try {
        scanSongs()
    } catch (e: IOException) {
        Constants.LOGGER.warn("Could not list Notebot songs", e)
        lastError = Text.FOLDER_ERROR.getTranslatedName()
        emptyList()
    }

    internal fun load(name: String, preview: Boolean) {
        // 仅允许选择曲库列出的文件，命令参数不会被当成任意文件系统路径。
        val path = listSongs().firstOrNull { it.name == name }
            ?: return report(Text.NOT_FOUND, name)
        start(path, preview)
    }

    /** 曲库已有目录快照。只复查所选文件，避免每次切歌都重新列出、排序整个目录。 */
    internal fun load(file: Path, preview: Boolean) {
        if (file.parent != directory || !SongDecoder.supports(file)) return report(Text.NOT_FOUND, file.name)
        start(file, preview)
    }

    internal fun randomSong() {
        val songs = listSongs()
        val path = songs.filter { it != session?.file }.randomOrNull() ?: songs.firstOrNull()
        if (path == null) return fail(Text.EMPTY)
        start(path, false)
    }

    private fun start(file: Path, preview: Boolean) {
        if (mc.player == null || mc.level == null) return report(EpsilonTranslations.Command.PLAYER_NOT_IN_WORLD)
        if (!preview && mc.gameMode?.playerMode != GameType.SURVIVAL) return report(Text.SURVIVAL)
        isEnabled = true
        stop()
        val mapping = if (mode == Mode.ExactInstruments) instruments.mapValues { it.value.value } else null
        session = Session(file, preview, detection, SongOptions(mapping, transpose, polyphonic))
    }

    internal fun alignCenter() {
        val player = mc.player ?: return
        val center = Vec3.atBottomCenterOf(player.blockPosition())
        player.setPos(center.x, player.y, center.z)
    }

    internal fun setPaused(value: Boolean) {
        session?.paused = value
    }

    internal fun stop() {
        session?.loading?.cancel(true)
        session = null
        lastError = null
    }

    private fun state(current: Session) = when {
        current.paused -> Text.PAUSED
        current.song == null -> Text.LOADING
        current.waitTicks > 0 -> Text.CHECKING
        current.plan?.remaining?.isNotEmpty() == true -> if (rotate) Text.TUNING else Text.AIM
        current.preview -> Text.PREVIEWING
        else -> Text.PLAYING
    }

    internal fun status(): String {
        val current = session ?: return lastError ?: Text.IDLE.getTranslatedName()
        val song = current.song
        val title = song?.title ?: current.file.name
        val author = song?.author?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        val progress = if (song == null) "" else "  ${current.tick}/${song.lastTick + 1}"
        return "${state(current).getTranslatedName()}$progress · $title$author"
    }

    private fun report(message: TranslateComponent, vararg args: Any) {
        val text = EpsilonTranslations.component(message, *args).string
        lastError = text
        NotificationManager.error(translatedName, text)
    }

    private fun fail(message: TranslateComponent, vararg args: Any) {
        stop()
        report(message, *args)
    }

    private fun NonNullContext.tick(current: Session) {
        if (!player.isAlive) return stop()
        if (!current.preview && (gameMode.playerMode != GameType.SURVIVAL || player.abilities.instabuild)) {
            return fail(Text.SURVIVAL)
        }

        val song = current.song ?: return finishLoading(current)
        val plan = current.plan
        if (plan != null && (current.waitTicks > 0 || plan.remaining.isNotEmpty())) {
            return tune(current, plan)
        }
        if (current.tick > song.lastTick) {
            if (autoPlay && !current.preview) randomSong() else stop()
            return
        }

        val notes = song.notes[current.tick++]
        if (current.preview) {
            for (note in notes.orEmpty()) {
                val instrument =
                    note.instrument?.let { NoteBlockInstrument.valueOf(it.name) } ?: NoteBlock.DEFAULT_INSTRUMENT
                player.playSound(instrument.soundEvent.value(), 2f, NoteBlock.getPitchFromNote(note.pitch))
            }
        } else if (plan != null) {
            playNotes(current, plan, notes?.mapNotNull { plan.blocks[it] }.orEmpty())
        }
    }

    private fun NonNullContext.finishLoading(current: Session) {
        if (!current.loading.isDone) return
        val song = try {
            current.loading.join()
        } catch (e: CompletionException) {
            Constants.LOGGER.warn("Failed to load Notebot song {}", current.file, e.cause)
            return fail(Text.LOAD_ERROR, current.file.name)
        }
        current.song = song
        if (song.skipped > 0) {
            NotificationManager.warning(
                translatedName,
                EpsilonTranslations.component(Text.SKIPPED, song.skipped).string
            )
        }
        if (current.preview) return

        val radius = ceil(player.blockInteractionRange()).toInt() + 1
        val center = player.blockPosition().above()
        val scanned = linkedMapOf<BlockPos, Note>()
        for (pos in BlockPos.betweenClosed(
            center.offset(-radius, -radius, -radius),
            center.offset(radius, radius, radius)
        )) {
            val note = readNote(current, pos) ?: continue
            scanned[pos.immutable()] = note
        }
        if (scanned.isEmpty()) return fail(Text.NO_BLOCKS)
        val plan = NoteBlockPlan(scanned, song.requirements)
        if (plan.blocks.isEmpty()) return fail(Text.NO_INSTRUMENTS)
        val missing = song.requirements.size - plan.blocks.size
        if (missing > 0) {
            NotificationManager.warning(translatedName, EpsilonTranslations.component(Text.MISSING, missing).string)
        }
        current.plan = plan
    }

    private fun NonNullContext.readNote(current: Session, pos: BlockPos): Note? {
        val state = level.getBlockState(pos)
        if (state.block != Blocks.NOTE_BLOCK || !level.getBlockState(pos.above()).isAir ||
            !player.isWithinBlockInteractionRange(pos, 0.0) || !level.worldBorder.isWithinBounds(pos)
        ) return null
        val instrument = when (current.detection) {
            Detection.BlockState -> state.getValue(NoteBlock.INSTRUMENT)
            Detection.BelowBlock -> level.getBlockState(pos.below()).instrument()
                .takeUnless { it.worksAboveNoteBlock() } ?: NoteBlock.DEFAULT_INSTRUMENT
        }
        if (!instrument.isTunable) return null
        val mapped = if (current.options.instruments == null) null else Instrument.valueOf(instrument.name)
        return Note(mapped, state.getValue(NoteBlock.NOTE))
    }

    private fun NonNullContext.updateRotation(current: Session, point: Vec3? = null) {
        if (point != null) current.heldRotation = RotationUtils.calculate(point)
        RotationManager.setRotations(current.heldRotation, 180.0, RotationPriority.Low)
    }

    private fun NonNullContext.tune(current: Session, plan: NoteBlockPlan) {
        if (current.waitTicks > 0) {
            if (--current.waitTicks > 0) return updateRotation(current)
            if (!plan.recheck { readNote(current, it) }) return fail(Text.INVALID_BLOCK)
            if (plan.remaining.isEmpty()) return updateRotation(current)
            if (++current.retries > 5) return fail(Text.TUNE_FAILED)
        }
        if (player.isSecondaryUseActive) return fail(Text.SNEAKING)
        if (player.isUsingItem || gameMode.isDestroying) return

        val target = if (rotate) plan.nextTarget(batchSize) else null
        if (target != null) {
            val aim = noteTarget(target) ?: return fail(Text.INVALID_BLOCK)
            updateRotation(current, aim.location)
        }
        if (current.delay > 0) {
            current.delay--
            return
        }

        val hit = currentNoteHit(target, plan.remaining.keys)
        if (hit == null) {
            if (target != null && ++current.aimTicks > 40) return fail(Text.TUNE_FAILED)
            return
        }
        val pos = hit.blockPos
        val actual = readNote(current, pos) ?: return fail(Text.INVALID_BLOCK)
        if (actual.instrument != plan.scanned[pos]?.instrument) return fail(Text.INVALID_BLOCK)
        if (hit.direction == Direction.UP && player.mainHandItem.`is`(ItemTags.NOTE_BLOCK_TOP_INSTRUMENTS)) {
            return fail(Text.EMPTY_HAND)
        }
        val hand = InteractionHand.MAIN_HAND
        if (!gameMode.useItemOn(player, hand, hit).consumesAction()) return fail(Text.TUNE_FAILED)
        plan.recordClick(pos)
        current.highlighted = listOf(pos)
        if (swing) SwingMode.Both.interactSwing(hand)
        current.aimTicks = 0
        current.delay = tickDelay - 1
        if (plan.remaining.isEmpty()) current.waitTicks = checkDelay
    }

    private fun NonNullContext.playNotes(current: Session, plan: NoteBlockPlan, targets: List<BlockPos>) {
        if (targets.isEmpty()) return updateRotation(current)
        for (pos in targets) {
            val actual = readNote(current, pos) ?: return fail(Text.INVALID_BLOCK)
            if (plan.blocks[actual] != pos) return fail(Text.INVALID_BLOCK)
            if (level.getBlockState(pos).getDestroyProgress(player, level, pos) >= 1f) {
                return fail(Text.INSTANT_BREAK)
            }
            val hit = noteTarget(pos) ?: return fail(Text.INVALID_BLOCK)
            if (rotate && pos == targets.first()) updateRotation(current, hit.location)
            level.blockStatePredictionHandler.startPredicting().use {
                connection.send(
                    ServerboundPlayerActionPacket(
                        START_DESTROY_BLOCK,
                        pos,
                        hit.direction,
                        it.currentSequence()
                    )
                )
            }
        }
        current.highlighted = targets
        if (swing) SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND)
    }
}

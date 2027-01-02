package com.github.epsilon.debugbridge.recorder

import com.github.epsilon.Constants
import com.github.epsilon.debugbridge.DebugBridgeConfig
import com.github.epsilon.debugbridge.ModuleDebugRegistry
import com.github.epsilon.debugbridge.control.MainThreadBridge
import com.github.epsilon.debugbridge.mcp.McpJson
import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.ModuleManager
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.protocol.game.*
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.status.ChunkStatus
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * 本地游戏全量数据录制器（GameRecorder）。
 *
 * 用于在指定时间段内以时间戳对齐方式记录：
 * - 本机玩家运动、输入、状态、完整物品栏（含耐久、附魔、药水）
 * - 对方玩家运动轨迹、速度、朝向、动作标志、装备耐久与附魔
 * - 周边实体（抛射物、掉落物、生物等）
 * - 高精度操作事件流（攻击、交互、挥手、使用物品、切换装备、受击伤害、图腾触发、方块变更、可选原始按键/鼠标输入）
 * - 可选区块体素快照（Palette + RLE 无损压缩，增量去重 + 实时方块变更事件，可重构任意时刻 3D 世界）
 *
 * 所有磁盘写入均通过独立后台写入线程异步落盘，避免阻塞游戏主线程。
 */
object GameRecorder : AlwaysListening {

    const val SCHEMA_VERSION: Int = 1

    private val SESSION_TIME_FMT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneId.systemDefault())
    private val SAFE_NAME_REGEX = Regex("[^a-zA-Z0-9._-]")

    private enum class StreamKind { TICKS, EVENTS, CHUNKS }

    private sealed class WriterCommand {
        data class Line(val stream: StreamKind, val jsonLine: String) : WriterCommand()
        data object Stop : WriterCommand()
    }

    private data class TrackedRemoteState(
        var name: String,
        var usingItem: Boolean,
        var sprinting: Boolean,
        var crouching: Boolean,
        var fallFlying: Boolean,
        var blocking: Boolean,
        var mainHandKey: String,
        var health: Float,
    )

    private class ActiveSession(
        val sessionId: String,
        val options: RecordingOptions,
        val sessionDir: Path,
        val startEpochMs: Long,
        val startNano: Long,
        val startGameTime: Long,
        val dimension: String,
        val serverAddress: String,
        val localPlayerUuid: String,
        val localPlayerName: String,
        val ticksFile: Path,
        val eventsFile: Path,
        val chunksFile: Path?,
    ) {
        val active = AtomicBoolean(true)
        val queue = LinkedBlockingQueue<WriterCommand>()
        val tickCount = AtomicLong(0)
        val rawTickCounter = AtomicLong(0)
        val eventCount = AtomicLong(0)
        val chunkSnapshotCount = AtomicLong(0)
        val blockChangeCount = AtomicLong(0)
        val moduleDebugEventCount = AtomicLong(0)
        val droppedWrites = AtomicLong(0)
        val trackedPlayers = ConcurrentHashMap<String, String>() // uuid -> last known name
        val savedChunks = ConcurrentHashMap.newKeySet<Long>()
        val dirtyChunks = ConcurrentHashMap.newKeySet<Long>()
        val remoteStates = HashMap<Int, TrackedRemoteState>()
        val endEpochMs = AtomicLong(0)
        val endGameTime = AtomicLong(startGameTime)
        @Volatile
        var stopReason: String = ""
        @Volatile
        var writerThread: Thread? = null

        fun relMs(nowMs: Long = System.currentTimeMillis()): Long = (nowMs - startEpochMs).coerceAtLeast(0L)
        fun relNano(): Long = (System.nanoTime() - startNano).coerceAtLeast(0L)

        fun enqueue(stream: StreamKind, payload: JsonObject) {
            if (!active.get()) return
            val line = McpJson.compact.toJson(payload)
            if (!queue.offer(WriterCommand.Line(stream, line))) {
                droppedWrites.incrementAndGet()
            }
        }
    }

    @Volatile
    private var currentSession: ActiveSession? = null

    init {
        handler<ClientTickEvent.Post>(alwaysListening = true) {
            onClientTickPost()
        }
        handler<PacketEvent.Send>(alwaysListening = true) { event ->
            onPacketSend(event)
        }
        handler<PacketEvent.Receive>(alwaysListening = true) { event ->
            onPacketReceive(event)
        }
        handler<TotemPopEvent.Pop>(alwaysListening = true) { event ->
            onTotemPop(event)
        }
        handler<TotemPopEvent.Death>(alwaysListening = true) { event ->
            onTotemDeath(event)
        }
        handler<SwingHandEvent>(alwaysListening = true) {
            onLocalSwing()
        }
        handler<KeyPressEvent>(alwaysListening = true) { event ->
            onRawKeyPress(event)
        }
        handler<MousePressEvent>(alwaysListening = true) { event ->
            onRawMousePress(event)
        }
        handler<GameLeftEvent>(alwaysListening = true) {
            if (currentSession != null) {
                stop("world_disconnected")
            }
        }
        ModuleDebugRegistry.registerActiveSource { isRecording }
        ModuleDebugRegistry.addEventListener { moduleName, eventType, data ->
            onModuleDebugEvent(moduleName, eventType, data)
        }
    }

    fun init() {
        // 触发单例初始化，确保事件监听器已注册
    }

    val isRecording: Boolean
        get() = currentSession?.active?.get() == true

    @Synchronized
    fun start(rawOptions: RecordingOptions = RecordingOptions()): JsonObject {
        if (isRecording) {
            throw IllegalStateException("GameRecorder is already recording session '${currentSession?.sessionId}'. Stop it first.")
        }

        val options = rawOptions.normalized()
        val nowMs = System.currentTimeMillis()
        val nowNano = System.nanoTime()

        val meta = MainThreadBridge.call {
            val level = mc.level ?: throw IllegalStateException("Cannot start GameRecorder while not in a world.")
            val player = mc.player ?: throw IllegalStateException("Cannot start GameRecorder without a local player.")
            val serverAddr = mc.currentServer?.ip ?: if (mc.isLocalServer) "singleplayer" else "unknown"
            SessionInitMeta(
                gameTime = level.gameTime,
                dimension = level.dimension().identifier().toString(),
                serverAddress = serverAddr,
                localPlayerUuid = player.uuid.toString(),
                localPlayerName = player.scoreboardName,
            )
        }

        val rootDir = resolveOutputRoot(options.outputDir)
        Files.createDirectories(rootDir)

        val safeSuffix = options.sessionName?.trim()?.takeIf { it.isNotEmpty() }
            ?.replace(SAFE_NAME_REGEX, "_")
            ?.take(48)
        val baseId = buildString {
            append("rec_")
            append(SESSION_TIME_FMT.format(Instant.ofEpochMilli(nowMs)))
            if (!safeSuffix.isNullOrEmpty()) {
                append('_')
                append(safeSuffix)
            }
        }
        val sessionDir = allocateUniqueDir(rootDir, baseId)
        val sessionId = sessionDir.fileName.toString()
        Files.createDirectories(sessionDir)

        val ext = if (options.compress) "jsonl.gz" else "jsonl"
        val ticksFile = sessionDir.resolve("ticks.$ext")
        val eventsFile = sessionDir.resolve("events.$ext")
        val chunksFile = if (options.recordChunks) sessionDir.resolve("chunks.$ext") else null

        val session = ActiveSession(
            sessionId = sessionId,
            options = options,
            sessionDir = sessionDir,
            startEpochMs = nowMs,
            startNano = nowNano,
            startGameTime = meta.gameTime,
            dimension = meta.dimension,
            serverAddress = meta.serverAddress,
            localPlayerUuid = meta.localPlayerUuid,
            localPlayerName = meta.localPlayerName,
            ticksFile = ticksFile,
            eventsFile = eventsFile,
            chunksFile = chunksFile,
        )

        val writerThread = Thread({ runWriterLoop(session) }, "Epsilon-GameRecorder-$sessionId").apply {
            isDaemon = true
        }
        session.writerThread = writerThread
        currentSession = session
        writerThread.start()

        // 写入初始 manifest，即使异常退出也可读取基本元数据
        writeManifest(session, completed = false)

        // 若启用了区块录制，立即在主线程采集初始半径内的区块快照
        if (options.recordChunks) {
            MainThreadBridge.runAsync {
                captureNearbyChunksOnMainThread(session, reason = "initial", forceAll = true)
            }
        }

        Constants.LOGGER.info("GameRecorder started session '{}' -> {}", sessionId, sessionDir)
        return buildStatusJson(session)
    }

    @Synchronized
    fun stop(reason: String = "manual"): JsonObject {
        val session = currentSession
            ?: return JsonObject().apply {
                addProperty("ok", false)
                addProperty("recording", false)
                addProperty("message", "No active recording session.")
            }

        if (!session.active.compareAndSet(true, false)) {
            return buildStatusJson(session)
        }

        session.endEpochMs.set(System.currentTimeMillis())
        session.stopReason = reason
        session.queue.offer(WriterCommand.Stop)

        val thread = session.writerThread
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(5_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        writeManifest(session, completed = true)
        currentSession = null

        Constants.LOGGER.info(
            "GameRecorder stopped session '{}' (reason={}, ticks={}, events={}, chunks={})",
            session.sessionId,
            reason,
            session.tickCount.get(),
            session.eventCount.get(),
            session.chunkSnapshotCount.get(),
        )

        return buildManifestJson(session, completed = true).apply {
            addProperty("ok", true)
            addProperty("recording", false)
        }
    }

    fun status(): JsonObject {
        val session = currentSession
        return if (session == null || !session.active.get()) {
            JsonObject().apply {
                addProperty("recording", false)
                addProperty("defaultRecordingsDir", DebugBridgeConfig.defaultRecordingsDir.toAbsolutePath().toString())
            }
        } else {
            buildStatusJson(session)
        }
    }

    /**
     * 在当前录制中手动触发一次区块快照；若未在录制中，也可直接导出独立区块快照 JSON 文件。
     */
    fun snapshotChunks(radius: Int? = null, includeBlockProperties: Boolean? = null): JsonObject {
        val session = currentSession
        if (session != null && session.active.get()) {
            val saved = MainThreadBridge.call {
                val effectiveRadius = (radius ?: session.options.chunkRadius).coerceIn(0, 12)
                val includeProps = includeBlockProperties ?: session.options.chunkIncludeBlockProperties
                captureNearbyChunksOnMainThread(
                    session = session,
                    reason = "manual",
                    forceAll = true,
                    overrideRadius = effectiveRadius,
                    overrideIncludeProps = includeProps,
                )
            }
            return JsonObject().apply {
                addProperty("ok", true)
                addProperty("sessionId", session.sessionId)
                addProperty("chunksCaptured", saved)
                addProperty("totalChunkSnapshots", session.chunkSnapshotCount.get())
            }
        }

        // 未开启录制时也支持导出一次性独立区块快照
        val r = (radius ?: 3).coerceIn(0, 8)
        val includeProps = includeBlockProperties ?: true
        val nowMs = System.currentTimeMillis()
        val snapshots = MainThreadBridge.call {
            val level = mc.level ?: throw IllegalStateException("Not in a world.")
            val player = mc.player ?: throw IllegalStateException("No local player.")
            val centerChunk = player.chunkPosition()
            val list = ArrayList<JsonObject>()
            for (dz in -r..r) {
                for (dx in -r..r) {
                    val cx = centerChunk.x() + dx
                    val cz = centerChunk.z() + dz
                    val chunk = level.chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false) ?: continue
                    list.add(
                        ChunkSerializer.serializeChunk(
                            chunk = chunk,
                            epochMs = nowMs,
                            relMs = 0L,
                            gameTime = level.gameTime,
                            reason = "standalone",
                            includeBlockProperties = includeProps,
                        )
                    )
                }
            }
            list
        }

        val outDir = DebugBridgeConfig.defaultRecordingsDir
        Files.createDirectories(outDir)
        val outFile = outDir.resolve("chunks_${SESSION_TIME_FMT.format(Instant.ofEpochMilli(nowMs))}.jsonl")
        Files.newBufferedWriter(
            outFile,
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        ).use { writer ->
            for (obj in snapshots) {
                writer.write(McpJson.compact.toJson(obj))
                writer.newLine()
            }
        }

        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("standalone", true)
            addProperty("chunksCaptured", snapshots.size)
            addProperty("file", outFile.toAbsolutePath().toString())
        }
    }

    fun listSessions(outputDir: String? = null, limit: Int = 50): JsonObject {
        val rootDir = resolveOutputRoot(outputDir)
        val arr = JsonArray()
        if (Files.isDirectory(rootDir)) {
            val dirs = Files.list(rootDir).use { stream ->
                stream.filter { Files.isDirectory(it) }
                    .sorted(Comparator.comparing<Path, String> { it.fileName.toString() }.reversed())
                    .limit(limit.coerceIn(1, 200).toLong())
                    .toList()
            }
            for (dir in dirs) {
                val manifestPath = dir.resolve("manifest.json")
                if (Files.isRegularFile(manifestPath)) {
                    try {
                        val parsed = JsonParser.parseString(Files.readString(manifestPath, StandardCharsets.UTF_8))
                        if (parsed.isJsonObject) {
                            arr.add(parsed.asJsonObject)
                            continue
                        }
                    } catch (_: Exception) {
                    }
                }
                arr.add(JsonObject().apply {
                    addProperty("sessionId", dir.fileName.toString())
                    addProperty("sessionDir", dir.toAbsolutePath().toString())
                    addProperty("missingManifest", true)
                })
            }
        }
        return JsonObject().apply {
            addProperty("recordingsDir", rootDir.toAbsolutePath().toString())
            addProperty("count", arr.size())
            add("sessions", arr)
        }
    }

    fun inspectSession(
        sessionId: String,
        sampleTicks: Int = 3,
        sampleEvents: Int = 10,
        outputDir: String? = null,
    ): JsonObject {
        val rootDir = resolveOutputRoot(outputDir).toAbsolutePath().normalize()
        val sessionDir = rootDir.resolve(sessionId).normalize()
        if (!sessionDir.startsWith(rootDir) || !Files.isDirectory(sessionDir)) {
            throw IllegalArgumentException("Recording session '$sessionId' not found in $rootDir")
        }

        val result = JsonObject().apply {
            addProperty("sessionId", sessionId)
            addProperty("sessionDir", sessionDir.toAbsolutePath().toString())
        }

        val manifestPath = sessionDir.resolve("manifest.json")
        if (Files.isRegularFile(manifestPath)) {
            result.add("manifest", JsonParser.parseString(Files.readString(manifestPath, StandardCharsets.UTF_8)))
        }

        val ticksFile = findDataFile(sessionDir, "ticks")
        if (ticksFile != null && sampleTicks > 0) {
            result.add("sampleTicks", readJsonlHead(ticksFile, sampleTicks.coerceIn(1, 50)))
        }

        val eventsFile = findDataFile(sessionDir, "events")
        if (eventsFile != null && sampleEvents > 0) {
            result.add("sampleEvents", readJsonlHead(eventsFile, sampleEvents.coerceIn(1, 100)))
        }

        val chunksFile = findDataFile(sessionDir, "chunks")
        if (chunksFile != null) {
            result.addProperty("chunksFileSizeBytes", Files.size(chunksFile))
        }

        return result
    }

    private fun onClientTickPost() {
        val session = currentSession ?: return
        if (!session.active.get()) return

        val nowMs = System.currentTimeMillis()
        val opts = session.options

        // 检查定时录制是否到期
        if (opts.durationSeconds > 0.0 && session.relMs(nowMs) >= (opts.durationSeconds * 1000.0).toLong()) {
            stop("duration_reached")
            return
        }

        val level = mc.level
        val player = mc.player
        if (level == null || player == null) {
            return
        }

        session.endGameTime.set(level.gameTime)
        val rawTick = session.rawTickCounter.incrementAndGet()

        // 定期或按脏标记增量采集区块快照
        if (opts.recordChunks && (rawTick % 5L == 0L || session.dirtyChunks.isNotEmpty())) {
            captureNearbyChunksOnMainThread(session, reason = "radius_sync", forceAll = false)
        }

        if ((rawTick - 1L) % opts.sampleIntervalTicks.toLong() != 0L) {
            return
        }

        val seq = session.tickCount.incrementAndGet()
        val frame = JsonObject().apply {
            addProperty("seq", seq)
            addProperty("epochMs", nowMs)
            addProperty("relMs", session.relMs(nowMs))
            addProperty("relNano", session.relNano())
            addProperty("gameTime", level.gameTime)
            addProperty("clockTime", level.defaultClockTime)

            if (opts.recordLocalPlayer) {
                val selfObj = GameDataSerializer.serializeLocalPlayer(player, includeInventory = opts.recordInventory)
                selfObj.addProperty("attackKeyDown", mc.options.keyAttack.isDown)
                selfObj.addProperty("useKeyDown", mc.options.keyUse.isDown)
                add("self", selfObj)
                mc.hitResult?.let { hit ->
                    add("crosshairTarget", GameDataSerializer.serializeHitResult(hit))
                }
            }

            if (opts.recordRemotePlayers) {
                val playersArr = JsonArray()
                val seenIds = HashSet<Int>()
                for (other in level.players()) {
                    if (other.id == player.id) continue
                    val nameLower = other.scoreboardName.lowercase()
                    if (opts.targetPlayers.isNotEmpty() && nameLower !in opts.targetPlayers) continue
                    if (opts.playerRadius > 0.0 && other.distanceTo(player) > opts.playerRadius) continue

                    seenIds.add(other.id)
                    session.trackedPlayers[other.uuid.toString()] = other.scoreboardName
                    playersArr.add(GameDataSerializer.serializeRemotePlayer(other, player, mc.connection))

                    if (opts.recordOperations) {
                        detectRemoteStateTransitions(session, other, nowMs, level.gameTime)
                    }
                }
                if (opts.recordOperations) {
                    cleanupLeftRemotePlayers(session, seenIds, nowMs, level.gameTime)
                }
                add("players", playersArr)
            }

            if (opts.recordEntities) {
                val entitiesArr = JsonArray()
                for (entity in level.entitiesForRendering()) {
                    if (entity is Player) continue
                    if (opts.entityRadius > 0.0 && entity.distanceTo(player) > opts.entityRadius) continue
                    entitiesArr.add(GameDataSerializer.serializeEntity(entity, player))
                }
                add("entities", entitiesArr)
            }

            if (opts.recordActiveModules) {
                val mods = JsonArray()
                for (module in ModuleManager.getModules()) {
                    if (module.isEnabled) mods.add(module.name)
                }
                add("activeModules", mods)
            }

            if (opts.recordModuleDebugData) {
                val moduleDebug = ModuleDebugRegistry.collectAllSnapshots(enabledOnly = true)
                if (!moduleDebug.isEmpty) {
                    add("moduleDebug", moduleDebug)
                }
            }
        }

        session.enqueue(StreamKind.TICKS, frame)

        if (opts.maxTicks > 0 && seq >= opts.maxTicks.toLong()) {
            stop("max_ticks_reached")
        }
    }

    private fun detectRemoteStateTransitions(
        session: ActiveSession,
        other: Player,
        nowMs: Long,
        gameTime: Long,
    ) {
        val mainHandKey = BuiltInRegistries.ITEM.getKey(other.mainHandItem.item).toString()
        val prev = session.remoteStates[other.id]
        if (prev == null) {
            session.remoteStates[other.id] = TrackedRemoteState(
                name = other.scoreboardName,
                usingItem = other.isUsingItem,
                sprinting = other.isSprinting,
                crouching = other.isCrouching,
                fallFlying = other.isFallFlying,
                blocking = other.isBlocking,
                mainHandKey = mainHandKey,
                health = other.health,
            )
            recordEvent(session, "remote_track_enter", "remote", nowMs, gameTime) {
                addProperty("entityId", other.id)
                addProperty("uuid", other.uuid.toString())
                addProperty("playerName", other.scoreboardName)
            }
            return
        }

        if (prev.usingItem != other.isUsingItem) {
            recordEvent(
                session,
                if (other.isUsingItem) "remote_use_item_start" else "remote_use_item_stop",
                "remote",
                nowMs,
                gameTime,
            ) {
                addProperty("entityId", other.id)
                addProperty("playerName", other.scoreboardName)
                if (other.isUsingItem) {
                    addProperty("hand", other.usedItemHand.name)
                    add("item", GameDataSerializer.serializeItemStack(other.useItem))
                }
            }
            prev.usingItem = other.isUsingItem
        }

        if (prev.blocking != other.isBlocking) {
            recordEvent(
                session,
                if (other.isBlocking) "remote_shield_raise" else "remote_shield_lower",
                "remote",
                nowMs,
                gameTime,
            ) {
                addProperty("entityId", other.id)
                addProperty("playerName", other.scoreboardName)
            }
            prev.blocking = other.isBlocking
        }

        if (prev.mainHandKey != mainHandKey) {
            recordEvent(session, "remote_mainhand_change", "remote", nowMs, gameTime) {
                addProperty("entityId", other.id)
                addProperty("playerName", other.scoreboardName)
                addProperty("previousItem", prev.mainHandKey)
                add("item", GameDataSerializer.serializeItemStack(other.mainHandItem))
            }
            prev.mainHandKey = mainHandKey
        }

        if (prev.fallFlying != other.isFallFlying) {
            recordEvent(
                session,
                if (other.isFallFlying) "remote_elytra_start" else "remote_elytra_stop",
                "remote",
                nowMs,
                gameTime,
            ) {
                addProperty("entityId", other.id)
                addProperty("playerName", other.scoreboardName)
            }
            prev.fallFlying = other.isFallFlying
        }

        prev.name = other.scoreboardName
        prev.sprinting = other.isSprinting
        prev.crouching = other.isCrouching
        prev.health = other.health
    }

    private fun cleanupLeftRemotePlayers(
        session: ActiveSession,
        seenIds: Set<Int>,
        nowMs: Long,
        gameTime: Long,
    ) {
        val iter = session.remoteStates.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key !in seenIds) {
                val state = entry.value
                recordEvent(session, "remote_track_leave", "remote", nowMs, gameTime) {
                    addProperty("entityId", entry.key)
                    addProperty("playerName", state.name)
                }
                iter.remove()
            }
        }
    }

    private fun onPacketSend(event: PacketEvent.Send) {
        val session = currentSession ?: return
        if (!session.active.get() || !session.options.recordOperations) return
        val nowMs = System.currentTimeMillis()
        val gameTime = session.endGameTime.get()

        when (val pkt = event.packet) {
            is ServerboundAttackPacket -> {
                recordEvent(session, "self_attack", "self", nowMs, gameTime) {
                    addProperty("targetEntityId", pkt.entityId())
                }
            }
            is ServerboundInteractPacket -> {
                recordEvent(session, "self_interact_entity", "self", nowMs, gameTime) {
                    addProperty("targetEntityId", pkt.entityId())
                    addProperty("hand", pkt.hand().name)
                    addProperty("usingSecondaryAction", pkt.usingSecondaryAction())
                    addProperty("locX", pkt.location().x)
                    addProperty("locY", pkt.location().y)
                    addProperty("locZ", pkt.location().z)
                }
            }
            is ServerboundUseItemPacket -> {
                recordEvent(session, "self_use_item", "self", nowMs, gameTime) {
                    addProperty("hand", pkt.hand().name)
                    addProperty("yaw", pkt.yRot())
                    addProperty("pitch", pkt.xRot())
                }
            }
            is ServerboundUseItemOnPacket -> {
                val hit = pkt.hitResult()
                recordEvent(session, "self_use_item_on", "self", nowMs, gameTime) {
                    addProperty("hand", pkt.hand().name)
                    addProperty("blockX", hit.blockPos.x)
                    addProperty("blockY", hit.blockPos.y)
                    addProperty("blockZ", hit.blockPos.z)
                    addProperty("direction", hit.direction.name)
                    addProperty("hitX", hit.location.x)
                    addProperty("hitY", hit.location.y)
                    addProperty("hitZ", hit.location.z)
                }
            }
            is ServerboundPlayerActionPacket -> {
                recordEvent(session, "self_player_action", "self", nowMs, gameTime) {
                    addProperty("action", pkt.action.name)
                    addProperty("blockX", pkt.pos.x)
                    addProperty("blockY", pkt.pos.y)
                    addProperty("blockZ", pkt.pos.z)
                    addProperty("direction", pkt.direction.name)
                }
            }
            is ServerboundSetCarriedItemPacket -> {
                recordEvent(session, "self_hotbar_change", "self", nowMs, gameTime) {
                    addProperty("slot", pkt.slot)
                }
            }
            is ServerboundPlayerInputPacket -> {
                val inp = pkt.input()
                recordEvent(session, "self_input_packet", "self", nowMs, gameTime) {
                    addProperty("forward", inp.forward())
                    addProperty("backward", inp.backward())
                    addProperty("left", inp.left())
                    addProperty("right", inp.right())
                    addProperty("jump", inp.jump())
                    addProperty("shift", inp.shift())
                    addProperty("sprint", inp.sprint())
                }
            }
        }
    }

    private fun onPacketReceive(event: PacketEvent.Receive) {
        val session = currentSession ?: return
        if (!session.active.get()) return
        val nowMs = System.currentTimeMillis()
        val gameTime = session.endGameTime.get()
        val opts = session.options

        when (val pkt = event.packet) {
            is ClientboundAnimatePacket -> if (opts.recordOperations) {
                recordEvent(session, "entity_animate", "remote", nowMs, gameTime) {
                    addProperty("entityId", pkt.id)
                    addProperty("action", pkt.action)
                }
            }
            is ClientboundSwingAnimationPacket -> if (opts.recordOperations) {
                recordEvent(session, "entity_swing", "remote", nowMs, gameTime) {
                    addProperty("entityId", pkt.entityId())
                    addProperty("hand", pkt.hand().name)
                }
            }
            is ClientboundSetEquipmentPacket -> if (opts.recordOperations) {
                recordEvent(session, "entity_equipment_change", "remote", nowMs, gameTime) {
                    addProperty("entityId", pkt.entity)
                    val slots = JsonArray()
                    for (pair in pkt.slots) {
                        slots.add(JsonObject().apply {
                            addProperty("equipmentSlot", pair.first.name)
                            add("item", GameDataSerializer.serializeItemStack(pair.second))
                        })
                    }
                    add("slots", slots)
                }
            }
            is ClientboundDamageEventPacket -> if (opts.recordOperations) {
                recordEvent(session, "entity_damage", "world", nowMs, gameTime) {
                    addProperty("victimEntityId", pkt.entityId())
                    addProperty("causeEntityId", pkt.sourceCauseId())
                    addProperty("directEntityId", pkt.sourceDirectId())
                    addProperty("damageType", pkt.sourceType().registeredName)
                }
            }
            is ClientboundEntityEventPacket -> if (opts.recordOperations) {
                val eventId = pkt.eventId.toInt() and 0xFF
                // 记录关键战斗/动作事件（35=图腾、2/33/36/37=受击、9=食用完成、29/30=盾牌格挡/破盾、3=死亡）
                if (eventId in setOf(2, 3, 9, 29, 30, 33, 35, 36, 37, 44, 57)) {
                    recordEvent(session, "entity_event", "world", nowMs, gameTime) {
                        addProperty("entityId", pkt.entityId)
                        addProperty("eventId", eventId)
                    }
                }
            }
            is ClientboundBlockUpdatePacket -> if (opts.recordBlockChanges || opts.recordChunks) {
                session.blockChangeCount.incrementAndGet()
                val pos = pkt.pos
                val stateStr = if (opts.chunkIncludeBlockProperties) {
                    BlockStateParser.serialize(pkt.blockState)
                } else {
                    BuiltInRegistries.BLOCK.getKey(pkt.blockState.block).toString()
                }
                recordEvent(session, "block_update", "world", nowMs, gameTime) {
                    addProperty("x", pos.x)
                    addProperty("y", pos.y)
                    addProperty("z", pos.z)
                    addProperty("state", stateStr)
                }
            }
            is ClientboundSectionBlocksUpdatePacket -> if (opts.recordBlockChanges || opts.recordChunks) {
                val changes = JsonArray()
                pkt.runUpdates { pos: BlockPos, state ->
                    session.blockChangeCount.incrementAndGet()
                    val stateStr = if (opts.chunkIncludeBlockProperties) {
                        BlockStateParser.serialize(state)
                    } else {
                        BuiltInRegistries.BLOCK.getKey(state.block).toString()
                    }
                    changes.add(JsonObject().apply {
                        addProperty("x", pos.x)
                        addProperty("y", pos.y)
                        addProperty("z", pos.z)
                        addProperty("state", stateStr)
                    })
                }
                if (!changes.isEmpty) {
                    recordEvent(session, "section_blocks_update", "world", nowMs, gameTime) {
                        add("changes", changes)
                    }
                }
            }
            is ClientboundLevelChunkWithLightPacket -> if (opts.recordChunks) {
                session.dirtyChunks.add(ChunkPos.pack(pkt.x(), pkt.z()))
            }
        }
    }

    private fun onTotemPop(event: TotemPopEvent.Pop) {
        val session = currentSession ?: return
        if (!session.active.get() || !session.options.recordOperations) return
        val nowMs = System.currentTimeMillis()
        recordEvent(session, "totem_pop", "world", nowMs, session.endGameTime.get()) {
            addProperty("entityId", event.player.id)
            addProperty("uuid", event.player.uuid.toString())
            addProperty("playerName", event.player.scoreboardName)
            addProperty("popCount", event.count)
        }
    }

    private fun onTotemDeath(event: TotemPopEvent.Death) {
        val session = currentSession ?: return
        if (!session.active.get() || !session.options.recordOperations) return
        val nowMs = System.currentTimeMillis()
        recordEvent(session, "player_death", "world", nowMs, session.endGameTime.get()) {
            addProperty("entityId", event.player.id)
            addProperty("uuid", event.player.uuid.toString())
            addProperty("playerName", event.player.scoreboardName)
            addProperty("popCount", event.count)
        }
    }

    private fun onLocalSwing() {
        val session = currentSession ?: return
        if (!session.active.get() || !session.options.recordOperations) return
        val nowMs = System.currentTimeMillis()
        recordEvent(session, "self_swing", "self", nowMs, session.endGameTime.get()) {}
    }

    private fun onRawKeyPress(event: KeyPressEvent) {
        val session = currentSession ?: return
        if (!session.active.get() || !session.options.recordRawInputs) return
        val nowMs = System.currentTimeMillis()
        recordEvent(session, "raw_key", "input", nowMs, session.endGameTime.get()) {
            addProperty("key", event.getKey())
            addProperty("keycode", event.keyEvent.keycode())
            addProperty("action", event.action)
            addProperty("modifiers", event.getModifiers())
        }
    }

    private fun onRawMousePress(event: MousePressEvent) {
        val session = currentSession ?: return
        if (!session.active.get() || !session.options.recordRawInputs) return
        val nowMs = System.currentTimeMillis()
        recordEvent(session, "raw_mouse", "input", nowMs, session.endGameTime.get()) {
            addProperty("button", event.button)
            addProperty("action", event.action)
            addProperty("modifiers", event.modifiers)
        }
    }

    private fun onModuleDebugEvent(moduleName: String, eventType: String, data: JsonObject) {
        val session = currentSession ?: return
        if (!session.active.get() || !session.options.recordModuleDebugData) return
        session.moduleDebugEventCount.incrementAndGet()
        val nowMs = System.currentTimeMillis()
        recordEvent(session, "module_debug", "module", nowMs, session.endGameTime.get()) {
            addProperty("module", moduleName)
            addProperty("event", eventType)
            if (!data.isEmpty) {
                add("data", data.deepCopy())
            }
        }
    }

    private fun captureNearbyChunksOnMainThread(
        session: ActiveSession,
        reason: String,
        forceAll: Boolean,
        overrideRadius: Int? = null,
        overrideIncludeProps: Boolean? = null,
    ): Int {
        if (!session.active.get() || session.chunksFile == null) return 0
        val level = mc.level ?: return 0
        val player = mc.player ?: return 0

        val radius = overrideRadius ?: session.options.chunkRadius
        val includeProps = overrideIncludeProps ?: session.options.chunkIncludeBlockProperties
        val center = player.chunkPosition()
        val nowMs = System.currentTimeMillis()
        val relMs = session.relMs(nowMs)
        val gameTime = level.gameTime
        var captured = 0

        for (dz in -radius..radius) {
            for (dx in -radius..radius) {
                val cx = center.x() + dx
                val cz = center.z() + dz
                val packed = ChunkPos.pack(cx, cz)
                val wasDirty = session.dirtyChunks.remove(packed)
                if (!forceAll && !wasDirty && !session.savedChunks.add(packed)) {
                    continue
                }
                val chunk = level.chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false)
                if (chunk == null) {
                    session.savedChunks.remove(packed)
                    continue
                }
                session.savedChunks.add(packed)
                val chunkReason = if (wasDirty && !forceAll) "packet_reload" else reason
                val serialized = ChunkSerializer.serializeChunk(
                    chunk = chunk,
                    epochMs = nowMs,
                    relMs = relMs,
                    gameTime = gameTime,
                    reason = chunkReason,
                    includeBlockProperties = includeProps,
                )
                session.enqueue(StreamKind.CHUNKS, serialized)
                session.chunkSnapshotCount.incrementAndGet()
                captured++
            }
        }
        return captured
    }

    private inline fun recordEvent(
        session: ActiveSession,
        type: String,
        actor: String,
        nowMs: Long,
        gameTime: Long,
        populate: JsonObject.() -> Unit,
    ) {
        val obj = JsonObject().apply {
            addProperty("seq", session.eventCount.incrementAndGet())
            addProperty("epochMs", nowMs)
            addProperty("relMs", session.relMs(nowMs))
            addProperty("relNano", session.relNano())
            addProperty("gameTime", gameTime)
            addProperty("type", type)
            addProperty("actor", actor)
            populate()
        }
        session.enqueue(StreamKind.EVENTS, obj)
    }

    private fun runWriterLoop(session: ActiveSession) {
        val compress = session.options.compress
        var ticksWriter: BufferedWriter? = null
        var eventsWriter: BufferedWriter? = null
        var chunksWriter: BufferedWriter? = null

        try {
            ticksWriter = openWriter(session.ticksFile, compress)
            eventsWriter = openWriter(session.eventsFile, compress)
            chunksWriter = session.chunksFile?.let { openWriter(it, compress) }

            var pendingLines = 0
            while (true) {
                val cmd = session.queue.poll(250, TimeUnit.MILLISECONDS)
                if (cmd == null) {
                    if (pendingLines > 0) {
                        ticksWriter.flush()
                        eventsWriter.flush()
                        chunksWriter?.flush()
                        pendingLines = 0
                    }
                    if (!session.active.get() && session.queue.isEmpty()) break
                    continue
                }
                when (cmd) {
                    is WriterCommand.Stop -> break
                    is WriterCommand.Line -> {
                        val target = when (cmd.stream) {
                            StreamKind.TICKS -> ticksWriter
                            StreamKind.EVENTS -> eventsWriter
                            StreamKind.CHUNKS -> chunksWriter
                        }
                        if (target != null) {
                            target.write(cmd.jsonLine)
                            target.newLine()
                            pendingLines++
                            if (pendingLines >= 64) {
                                ticksWriter.flush()
                                eventsWriter.flush()
                                chunksWriter?.flush()
                                pendingLines = 0
                            }
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            Constants.LOGGER.error("GameRecorder writer error in session '{}'", session.sessionId, e)
        } finally {
            closeQuietly(ticksWriter)
            closeQuietly(eventsWriter)
            closeQuietly(chunksWriter)
        }
    }

    private fun openWriter(path: Path, compress: Boolean): BufferedWriter {
        val rawOut = BufferedOutputStream(
            Files.newOutputStream(
                path,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            ),
            64 * 1024,
        )
        val out = if (compress) GZIPOutputStream(rawOut, 32 * 1024) else rawOut
        return BufferedWriter(OutputStreamWriter(out, StandardCharsets.UTF_8), 64 * 1024)
    }

    private fun closeQuietly(writer: BufferedWriter?) {
        if (writer == null) return
        try {
            writer.flush()
            writer.close()
        } catch (_: Exception) {
        }
    }

    private fun writeManifest(session: ActiveSession, completed: Boolean) {
        try {
            val manifestPath = session.sessionDir.resolve("manifest.json")
            Files.writeString(
                manifestPath,
                McpJson.pretty.toJson(buildManifestJson(session, completed)),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            )
        } catch (e: Exception) {
            Constants.LOGGER.error("Failed to write GameRecorder manifest for '{}'", session.sessionId, e)
        }
    }

    private fun buildManifestJson(session: ActiveSession, completed: Boolean): JsonObject {
        val nowMs = if (completed && session.endEpochMs.get() > 0L) session.endEpochMs.get() else System.currentTimeMillis()
        val durationMs = (nowMs - session.startEpochMs).coerceAtLeast(0L)
        return JsonObject().apply {
            addProperty("schemaVersion", SCHEMA_VERSION)
            addProperty("sessionId", session.sessionId)
            addProperty("completed", completed)
            if (session.stopReason.isNotEmpty()) {
                addProperty("stopReason", session.stopReason)
            }
            addProperty("sessionDir", session.sessionDir.toAbsolutePath().toString())
            addProperty("startEpochMs", session.startEpochMs)
            addProperty("startIso", Instant.ofEpochMilli(session.startEpochMs).toString())
            if (completed) {
                addProperty("endEpochMs", nowMs)
                addProperty("endIso", Instant.ofEpochMilli(nowMs).toString())
            }
            addProperty("durationMs", durationMs)
            addProperty("startGameTime", session.startGameTime)
            addProperty("endGameTime", session.endGameTime.get())
            addProperty("epsilonVersion", Constants.VERSION)
            addProperty("dimension", session.dimension)
            addProperty("serverAddress", session.serverAddress)
            addProperty("localPlayerUuid", session.localPlayerUuid)
            addProperty("localPlayerName", session.localPlayerName)
            add("options", session.options.toJson())

            add("stats", JsonObject().apply {
                addProperty("tickCount", session.tickCount.get())
                addProperty("eventCount", session.eventCount.get())
                addProperty("chunkSnapshotCount", session.chunkSnapshotCount.get())
                addProperty("blockChangeCount", session.blockChangeCount.get())
                addProperty("moduleDebugEventCount", session.moduleDebugEventCount.get())
                addProperty("trackedPlayerCount", session.trackedPlayers.size)
                addProperty("droppedWrites", session.droppedWrites.get())
            })

            val playersArr = JsonArray()
            for ((uuid, name) in session.trackedPlayers) {
                playersArr.add(JsonObject().apply {
                    addProperty("uuid", uuid)
                    addProperty("name", name)
                })
            }
            add("trackedPlayers", playersArr)

            add("files", JsonObject().apply {
                addProperty("manifest", session.sessionDir.resolve("manifest.json").fileName.toString())
                addProperty("ticks", session.ticksFile.fileName.toString())
                addProperty("events", session.eventsFile.fileName.toString())
                session.chunksFile?.let { addProperty("chunks", it.fileName.toString()) }
            })
        }
    }

    private fun buildStatusJson(session: ActiveSession): JsonObject {
        val nowMs = System.currentTimeMillis()
        val elapsedMs = session.relMs(nowMs)
        val targetMs = if (session.options.durationSeconds > 0.0) (session.options.durationSeconds * 1000.0).toLong() else 0L
        return buildManifestJson(session, completed = !session.active.get()).apply {
            addProperty("recording", session.active.get())
            addProperty("elapsedMs", elapsedMs)
            if (targetMs > 0L) {
                addProperty("remainingMs", (targetMs - elapsedMs).coerceAtLeast(0L))
            }
            addProperty("queuedWrites", session.queue.size)
        }
    }

    private fun resolveOutputRoot(rawDir: String?): Path {
        val trimmed = rawDir?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return DebugBridgeConfig.defaultRecordingsDir
        }
        val path = Paths.get(trimmed)
        return if (path.isAbsolute) path.normalize() else DebugBridgeConfig.defaultRecordingsDir.resolve(path).normalize()
    }

    private fun allocateUniqueDir(root: Path, baseName: String): Path {
        var candidate = root.resolve(baseName)
        var index = 1
        while (Files.exists(candidate)) {
            candidate = root.resolve("${baseName}_$index")
            index++
        }
        return candidate
    }

    private fun findDataFile(sessionDir: Path, baseName: String): Path? {
        val plain = sessionDir.resolve("$baseName.jsonl")
        if (Files.isRegularFile(plain)) return plain
        val gz = sessionDir.resolve("$baseName.jsonl.gz")
        if (Files.isRegularFile(gz)) return gz
        return null
    }

    private fun readJsonlHead(path: Path, limit: Int): JsonArray {
        val arr = JsonArray()
        val rawIn = Files.newInputStream(path)
        val stream = if (path.fileName.toString().endsWith(".gz")) GZIPInputStream(rawIn) else rawIn
        BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
            var count = 0
            while (count < limit) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                try {
                    arr.add(JsonParser.parseString(line))
                    count++
                } catch (_: Exception) {
                }
            }
        }
        return arr
    }

    private data class SessionInitMeta(
        val gameTime: Long,
        val dimension: String,
        val serverAddress: String,
        val localPlayerUuid: String,
        val localPlayerName: String,
    )

}

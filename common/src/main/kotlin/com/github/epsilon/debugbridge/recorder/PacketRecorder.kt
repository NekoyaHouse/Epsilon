package com.github.epsilon.debugbridge.recorder

import com.github.epsilon.Constants
import com.github.epsilon.debugbridge.DebugBridgeConfig
import com.github.epsilon.debugbridge.DebugBridgeManager
import com.github.epsilon.debugbridge.control.MainThreadBridge
import com.github.epsilon.debugbridge.mcp.McpJson
import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.minecraft.client.Minecraft
import net.minecraft.network.protocol.Packet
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
 * 本地选择性网络包录制器（PacketRecorder）。
 *
 * 特点：
 * - 独立于 [GameRecorder] 运行，也可与 [GameRecorder] 并行使用并共享统一时间轴（`epochMs`、`relMs`、`relNano`、`gameTime`）。
 * - 监听 `PacketEvent.Send` 与 `PacketEvent.Receive`（最低优先级 `Int.MIN_VALUE`，可捕获最终修改后的包体与取消状态）。
 * - 支持按方向（send/receive）、包名/父类名/PacketType ID/通配符白名单（`includePackets`）与黑名单（`excludePackets`）选择性录制。
 * - 所有磁盘写入均在独立后台线程异步落盘为 `packets.jsonl(.gz)`，不阻塞 Netty IO 线程或渲染主线程。
 */
object PacketRecorder : AlwaysListening {

    const val SCHEMA_VERSION: Int = 1

    private const val MAX_TRACKED_SEEN_TYPES = 1024

    private val SESSION_TIME_FMT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneId.systemDefault())
    private val SAFE_NAME_REGEX = Regex("[^a-zA-Z0-9._-]")

    private sealed class WriterCommand {
        data class Line(val jsonLine: String) : WriterCommand()
        data object Stop : WriterCommand()
    }

    private class SeenTypeCounter(
        val direction: String,
        val packetName: String,
        val packetType: String,
        val packetFlow: String,
        val packetClass: String,
    ) {
        val count = AtomicLong(0)
        val cancelledCount = AtomicLong(0)
        val lastSeenEpochMs = AtomicLong(0)
    }

    private class ActiveSession(
        val sessionId: String,
        val options: PacketRecordingOptions,
        val filter: PacketSerializer.PacketFilter,
        val sessionDir: Path,
        val packetsFile: Path,
        val startEpochMs: Long,
        val startNano: Long,
        val startGameTime: Long,
        val dimension: String,
        val serverAddress: String,
        val localPlayerName: String,
    ) {
        val active = AtomicBoolean(true)
        val queue = LinkedBlockingQueue<WriterCommand>()
        val recordedCount = AtomicLong(0)
        val sendCount = AtomicLong(0)
        val receiveCount = AtomicLong(0)
        val cancelledCount = AtomicLong(0)
        val filteredOutCount = AtomicLong(0)
        val droppedWrites = AtomicLong(0)
        val countsByPacket = ConcurrentHashMap<String, AtomicLong>()
        val endEpochMs = AtomicLong(0)
        val lastGameTime = AtomicLong(startGameTime)

        @Volatile
        var stopReason: String = ""

        @Volatile
        var writerThread: Thread? = null

        fun relMs(nowMs: Long = System.currentTimeMillis()): Long = (nowMs - startEpochMs).coerceAtLeast(0L)
        fun relNano(): Long = (System.nanoTime() - startNano).coerceAtLeast(0L)

        fun enqueue(payload: JsonObject) {
            if (!active.get()) return
            val line = McpJson.compact.toJson(payload)
            if (!queue.offer(WriterCommand.Line(line))) {
                droppedWrites.incrementAndGet()
            }
        }
    }

    @Volatile
    private var currentSession: ActiveSession? = null

    private val seenTypes = ConcurrentHashMap<String, SeenTypeCounter>()

    init {
        handler<PacketEvent.Send>(Int.MIN_VALUE, alwaysListening = true) { event ->
            handlePacket("send", event.packet, event.isCancelled)
        }
        handler<PacketEvent.Receive>(Int.MIN_VALUE, alwaysListening = true) { event ->
            handlePacket("receive", event.packet, event.isCancelled)
        }
        handler<ClientTickEvent.Post>(alwaysListening = true) {
            onClientTickPost()
        }
        handler<GameLeftEvent>(alwaysListening = true) {
            if (currentSession != null) {
                stop("world_disconnected")
            }
        }
    }

    fun init() {
        // 触发单例初始化，确保事件监听器已注册
    }

    val isRecording: Boolean
        get() = currentSession?.active?.get() == true

    @Synchronized
    fun start(rawOptions: PacketRecordingOptions = PacketRecordingOptions()): JsonObject {
        if (isRecording) {
            throw IllegalStateException("PacketRecorder is already recording session '${currentSession?.sessionId}'. Stop it first.")
        }

        val options = rawOptions.normalized()
        if (!options.recordSend && !options.recordReceive) {
            throw IllegalArgumentException("At least one of 'recordSend' or 'recordReceive' must be true.")
        }

        val nowMs = System.currentTimeMillis()
        val nowNano = System.nanoTime()
        val initMeta = captureClientMetaSafe()

        val rootDir = resolveOutputRoot(options.outputDir)
        Files.createDirectories(rootDir)

        val safeSuffix = options.sessionName?.trim()?.takeIf { it.isNotEmpty() }
            ?.replace(SAFE_NAME_REGEX, "_")
            ?.take(48)
        val baseId = buildString {
            append("pkt_")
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
        val packetsFile = sessionDir.resolve("packets.$ext")

        val filter = PacketSerializer.PacketFilter(
            recordSend = options.recordSend,
            recordReceive = options.recordReceive,
            includePatterns = options.includePackets,
            excludePatterns = options.excludePackets,
            includeCancelled = options.includeCancelled,
        )

        val session = ActiveSession(
            sessionId = sessionId,
            options = options,
            filter = filter,
            sessionDir = sessionDir,
            packetsFile = packetsFile,
            startEpochMs = nowMs,
            startNano = nowNano,
            startGameTime = initMeta.gameTime,
            dimension = initMeta.dimension,
            serverAddress = initMeta.serverAddress,
            localPlayerName = initMeta.localPlayerName,
        )

        val writerThread = Thread({ runWriterLoop(session) }, "Epsilon-PacketRecorder-$sessionId").apply {
            isDaemon = true
        }
        session.writerThread = writerThread
        currentSession = session
        writerThread.start()

        writeManifest(session, completed = false)

        Constants.LOGGER.info("PacketRecorder started session '{}' -> {}", sessionId, sessionDir)
        return buildStatusJson(session)
    }

    @Synchronized
    fun stop(reason: String = "manual"): JsonObject {
        val session = currentSession
            ?: return JsonObject().apply {
                addProperty("ok", false)
                addProperty("recording", false)
                addProperty("message", "No active packet recording session.")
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
            "PacketRecorder stopped session '{}' (reason={}, recorded={}, send={}, receive={}, filteredOut={})",
            session.sessionId,
            reason,
            session.recordedCount.get(),
            session.sendCount.get(),
            session.receiveCount.get(),
            session.filteredOutCount.get(),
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
                addProperty("defaultPacketRecordingsDir", DebugBridgeConfig.defaultPacketRecordingsDir.toAbsolutePath().toString())
                addProperty("seenPacketTypeCount", seenTypes.size)
            }
        } else {
            buildStatusJson(session)
        }
    }

    fun listSeenTypes(
        direction: String? = null,
        search: String? = null,
        limit: Int = 100,
        reset: Boolean = false,
    ): JsonObject {
        val dirFilter = direction?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "both" && it != "all" }
        val searchFilter = search?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val clampedLimit = limit.coerceIn(1, 500)

        val snapshot = seenTypes.values.toList()
            .filter { counter ->
                (dirFilter == null || counter.direction == dirFilter) &&
                    (searchFilter == null ||
                        counter.packetName.lowercase().contains(searchFilter) ||
                        counter.packetType.lowercase().contains(searchFilter) ||
                        counter.packetClass.lowercase().contains(searchFilter))
            }
            .sortedByDescending { it.count.get() }

        val arr = JsonArray()
        for (item in snapshot.take(clampedLimit)) {
            arr.add(JsonObject().apply {
                addProperty("direction", item.direction)
                addProperty("packetName", item.packetName)
                addProperty("packetType", item.packetType)
                addProperty("packetFlow", item.packetFlow)
                addProperty("packetClass", item.packetClass)
                addProperty("count", item.count.get())
                addProperty("cancelledCount", item.cancelledCount.get())
                addProperty("lastSeenEpochMs", item.lastSeenEpochMs.get())
            })
        }

        if (reset) {
            seenTypes.clear()
        }

        return JsonObject().apply {
            addProperty("totalMatched", snapshot.size)
            addProperty("returned", arr.size())
            addProperty("resetApplied", reset)
            add("packetTypes", arr)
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
            addProperty("packetRecordingsDir", rootDir.toAbsolutePath().toString())
            addProperty("count", arr.size())
            add("sessions", arr)
        }
    }

    fun inspectSession(
        sessionId: String,
        limit: Int = 20,
        direction: String? = null,
        packetFilter: String? = null,
        outputDir: String? = null,
    ): JsonObject {
        val rootDir = resolveOutputRoot(outputDir).toAbsolutePath().normalize()
        val sessionDir = rootDir.resolve(sessionId).normalize()
        if (!sessionDir.startsWith(rootDir) || !Files.isDirectory(sessionDir)) {
            throw IllegalArgumentException("Packet recording session '$sessionId' not found in $rootDir")
        }

        val result = JsonObject().apply {
            addProperty("sessionId", sessionId)
            addProperty("sessionDir", sessionDir.toAbsolutePath().toString())
        }

        val manifestPath = sessionDir.resolve("manifest.json")
        if (Files.isRegularFile(manifestPath)) {
            result.add("manifest", JsonParser.parseString(Files.readString(manifestPath, StandardCharsets.UTF_8)))
        }

        val packetsFile = findDataFile(sessionDir, "packets")
        if (packetsFile != null && limit > 0) {
            result.add(
                "samplePackets",
                readPacketsPreview(
                    path = packetsFile,
                    limit = limit.coerceIn(1, 200),
                    direction = direction?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "both" },
                    packetFilter = packetFilter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
                )
            )
            result.addProperty("packetsFileSizeBytes", Files.size(packetsFile))
        }

        return result
    }

    internal fun handlePacket(direction: String, packet: Packet<*>, cancelled: Boolean) {
        val session = currentSession
        val recordingActive = session != null && session.active.get()
        if (!recordingActive && !DebugBridgeManager.isRunning) return

        val meta = PacketSerializer.describe(packet)
        val nowMs = System.currentTimeMillis()
        trackSeenType(direction, meta, cancelled, nowMs)

        if (session == null || !session.active.get()) return

        val opts = session.options
        if (opts.durationSeconds > 0.0 && session.relMs(nowMs) >= (opts.durationSeconds * 1000.0).toLong()) {
            stop("duration_reached")
            return
        }

        if (!session.filter.matches(direction, meta, cancelled)) {
            session.filteredOutCount.incrementAndGet()
            return
        }

        val seq = session.recordedCount.incrementAndGet()
        if (opts.maxPackets > 0 && seq > opts.maxPackets.toLong()) {
            session.recordedCount.decrementAndGet()
            stop("max_packets_reached")
            return
        }

        if (direction == "send") session.sendCount.incrementAndGet() else session.receiveCount.incrementAndGet()
        if (cancelled) session.cancelledCount.incrementAndGet()
        val countKey = "$direction:${meta.packetName}"
        session.countsByPacket.computeIfAbsent(countKey) { AtomicLong(0) }.incrementAndGet()

        val entry = JsonObject().apply {
            addProperty("seq", seq)
            addProperty("epochMs", nowMs)
            addProperty("relMs", session.relMs(nowMs))
            addProperty("relNano", session.relNano())
            addProperty("gameTime", session.lastGameTime.get())
            addProperty("direction", direction)
            addProperty("cancelled", cancelled)
            addProperty("packetName", meta.packetName)
            addProperty("packetType", meta.packetType)
            addProperty("packetFlow", meta.packetFlow)
            addProperty("packetClass", meta.packetClass)
            addProperty("thread", Thread.currentThread().name)
            if (opts.includeFields) {
                add(
                    "fields",
                    PacketSerializer.serializeFields(
                        target = packet,
                        maxDepth = opts.maxFieldDepth,
                        maxCollectionItems = opts.maxCollectionItems,
                    )
                )
            }
        }

        session.enqueue(entry)

        if (opts.maxPackets > 0 && seq >= opts.maxPackets.toLong()) {
            stop("max_packets_reached")
        }
    }

    private fun trackSeenType(direction: String, meta: PacketSerializer.PacketMeta, cancelled: Boolean, nowMs: Long) {
        val key = "$direction:${meta.packetName}"
        val counter = seenTypes[key] ?: run {
            if (seenTypes.size >= MAX_TRACKED_SEEN_TYPES) return
            seenTypes.computeIfAbsent(key) {
                SeenTypeCounter(
                    direction = direction,
                    packetName = meta.packetName,
                    packetType = meta.packetType,
                    packetFlow = meta.packetFlow,
                    packetClass = meta.packetClass,
                )
            }
        }
        counter.count.incrementAndGet()
        if (cancelled) counter.cancelledCount.incrementAndGet()
        counter.lastSeenEpochMs.set(nowMs)
    }

    private fun onClientTickPost() {
        val session = currentSession ?: return
        if (!session.active.get()) return

        mc.level?.let { level ->
            session.lastGameTime.set(level.gameTime)
        }

        val opts = session.options
        if (opts.durationSeconds > 0.0 && session.relMs() >= (opts.durationSeconds * 1000.0).toLong()) {
            stop("duration_reached")
        }
    }

    private fun captureClientMetaSafe(): ClientInitMeta {
        val instance = try {
            Minecraft.getInstance()
        } catch (_: Throwable) {
            null
        } ?: return ClientInitMeta(-1L, "", "", "")

        return try {
            MainThreadBridge.call {
                val level = instance.level
                val player = instance.player
                val serverAddr = instance.currentServer?.ip ?: if (instance.isLocalServer) "singleplayer" else ""
                ClientInitMeta(
                    gameTime = level?.gameTime ?: -1L,
                    dimension = level?.dimension()?.identifier()?.toString() ?: "",
                    serverAddress = serverAddr,
                    localPlayerName = player?.scoreboardName ?: "",
                )
            }
        } catch (_: Throwable) {
            ClientInitMeta(-1L, "", "", "")
        }
    }

    private fun runWriterLoop(session: ActiveSession) {
        val compress = session.options.compress
        var writer: BufferedWriter? = null
        try {
            writer = openWriter(session.packetsFile, compress)
            var pendingLines = 0
            while (true) {
                val cmd = session.queue.poll(250, TimeUnit.MILLISECONDS)
                if (cmd == null) {
                    if (pendingLines > 0) {
                        writer.flush()
                        pendingLines = 0
                    }
                    if (!session.active.get() && session.queue.isEmpty()) break
                    continue
                }
                when (cmd) {
                    is WriterCommand.Stop -> break
                    is WriterCommand.Line -> {
                        writer.write(cmd.jsonLine)
                        writer.newLine()
                        pendingLines++
                        if (pendingLines >= 64) {
                            writer.flush()
                            pendingLines = 0
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            Constants.LOGGER.error("PacketRecorder writer error in session '{}'", session.sessionId, e)
        } finally {
            closeQuietly(writer)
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
            Constants.LOGGER.error("Failed to write PacketRecorder manifest for '{}'", session.sessionId, e)
        }
    }

    private fun buildManifestJson(session: ActiveSession, completed: Boolean): JsonObject {
        val nowMs = if (completed && session.endEpochMs.get() > 0L) session.endEpochMs.get() else System.currentTimeMillis()
        val durationMs = (nowMs - session.startEpochMs).coerceAtLeast(0L)
        return JsonObject().apply {
            addProperty("schemaVersion", SCHEMA_VERSION)
            addProperty("recorder", "packet_recorder")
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
            addProperty("endGameTime", session.lastGameTime.get())
            addProperty("epsilonVersion", Constants.VERSION)
            if (session.dimension.isNotEmpty()) addProperty("dimension", session.dimension)
            if (session.serverAddress.isNotEmpty()) addProperty("serverAddress", session.serverAddress)
            if (session.localPlayerName.isNotEmpty()) addProperty("localPlayerName", session.localPlayerName)
            add("options", session.options.toJson())

            add("stats", JsonObject().apply {
                addProperty("recordedCount", session.recordedCount.get())
                addProperty("sendCount", session.sendCount.get())
                addProperty("receiveCount", session.receiveCount.get())
                addProperty("cancelledCount", session.cancelledCount.get())
                addProperty("filteredOutCount", session.filteredOutCount.get())
                addProperty("droppedWrites", session.droppedWrites.get())
                addProperty("distinctPacketTypes", session.countsByPacket.size)
            })

            val countsObj = JsonObject()
            session.countsByPacket.entries
                .sortedByDescending { it.value.get() }
                .forEach { (k, v) -> countsObj.addProperty(k, v.get()) }
            add("countsByPacket", countsObj)

            add("files", JsonObject().apply {
                addProperty("manifest", "manifest.json")
                addProperty("packets", session.packetsFile.fileName.toString())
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
            return DebugBridgeConfig.defaultPacketRecordingsDir
        }
        val path = Paths.get(trimmed)
        return if (path.isAbsolute) path.normalize() else DebugBridgeConfig.defaultPacketRecordingsDir.resolve(path).normalize()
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

    private fun readPacketsPreview(
        path: Path,
        limit: Int,
        direction: String?,
        packetFilter: String?,
    ): JsonArray {
        val arr = JsonArray()
        val rawIn = Files.newInputStream(path)
        val stream = if (path.fileName.toString().endsWith(".gz")) GZIPInputStream(rawIn) else rawIn
        BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
            var count = 0
            while (count < limit) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                try {
                    val el = JsonParser.parseString(line)
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    if (direction != null && obj.get("direction")?.asString?.lowercase() != direction) continue
                    if (packetFilter != null) {
                        val name = obj.get("packetName")?.asString?.lowercase().orEmpty()
                        val type = obj.get("packetType")?.asString?.lowercase().orEmpty()
                        if (!name.contains(packetFilter) && !type.contains(packetFilter)) continue
                    }
                    arr.add(obj)
                    count++
                } catch (_: Exception) {
                }
            }
        }
        return arr
    }

    private data class ClientInitMeta(
        val gameTime: Long,
        val dimension: String,
        val serverAddress: String,
        val localPlayerName: String,
    )

}

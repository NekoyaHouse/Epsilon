package com.github.epsilon.debugbridge

import com.github.epsilon.debugbridge.mcp.*
import com.github.epsilon.debugbridge.recorder.ChunkSerializer
import com.github.epsilon.debugbridge.recorder.PacketRecorder
import com.github.epsilon.debugbridge.recorder.PacketRecordingOptions
import com.github.epsilon.debugbridge.recorder.PacketSerializer
import com.github.epsilon.debugbridge.recorder.RecordingOptions
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.world.phys.Vec3
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DebugBridgeTest {

    @Test
    fun `default port is 9650 and supports system property override`() {
        val prev = System.getProperty(DebugBridgeConfig.PROP_PORT)
        try {
            System.clearProperty(DebugBridgeConfig.PROP_PORT)
            assertEquals(9650, DebugBridgeConfig.DEFAULT_PORT)
            assertEquals(9650, DebugBridgeConfig.resolvePort())

            System.setProperty(DebugBridgeConfig.PROP_PORT, "19650")
            assertEquals(19650, DebugBridgeConfig.resolvePort())

            System.setProperty(DebugBridgeConfig.PROP_PORT, "not-a-number")
            assertEquals(9650, DebugBridgeConfig.resolvePort())
        } finally {
            if (prev == null) System.clearProperty(DebugBridgeConfig.PROP_PORT)
            else System.setProperty(DebugBridgeConfig.PROP_PORT, prev)
        }
    }

    @Test
    fun `mcp protocol handles initialize tools resources image content and notifications`() {
        val registry = McpToolRegistry()
        registry.registerTool(
            name = "echo_tool",
            description = "Echoes message",
            inputSchema = mcpSchema {
                string("message", "Message to echo", required = true)
            },
        ) { args ->
            McpToolResult.json(JsonObject().apply {
                addProperty("echo", args.reqString("message"))
            })
        }
        registry.registerTool(
            name = "fake_screenshot",
            description = "Returns fake png bytes",
            inputSchema = mcpSchema(),
        ) {
            McpToolResult(listOf(McpContent.Image.fromBytes(byteArrayOf(1, 2, 3, 4), "image/png")))
        }
        registry.registerResource(
            uri = "epsilon://test",
            name = "Test Resource",
            description = "A test resource",
        ) { """{"ok":true}""" }

        val protocol = McpProtocol(registry, serverName = "test-bridge", serverVersion = "0.1.0")

        // Initialize
        val initResp = JsonParser.parseString(
            protocol.handleRawMessage(
                """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}"""
            )
        ).asJsonObject
        val initResult = initResp.getAsJsonObject("result")
        assertEquals("2025-03-26", initResult.get("protocolVersion").asString)
        assertEquals("test-bridge", initResult.getAsJsonObject("serverInfo").get("name").asString)

        // Notification returns null
        assertNull(protocol.handleRawMessage("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))

        // tools/list
        val listResp = JsonParser.parseString(
            protocol.handleRawMessage("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        ).asJsonObject
        assertEquals(2, listResp.getAsJsonObject("result").getAsJsonArray("tools").size())

        // tools/call text/json
        val callResp = JsonParser.parseString(
            protocol.handleRawMessage(
                """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"echo_tool","arguments":{"message":"hello"}}}"""
            )
        ).asJsonObject
        val callResult = callResp.getAsJsonObject("result")
        assertFalse(callResult.has("isError"))
        assertEquals("hello", callResult.getAsJsonObject("structuredContent").get("echo").asString)

        // tools/call image
        val imgResp = JsonParser.parseString(
            protocol.handleRawMessage(
                """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"fake_screenshot","arguments":{}}}"""
            )
        ).asJsonObject
        val imgBlock = imgResp.getAsJsonObject("result").getAsJsonArray("content")[0].asJsonObject
        assertEquals("image", imgBlock.get("type").asString)
        assertEquals("image/png", imgBlock.get("mimeType").asString)
        assertEquals(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4)), imgBlock.get("data").asString)

        // resources/read
        val resResp = JsonParser.parseString(
            protocol.handleRawMessage(
                """{"jsonrpc":"2.0","id":5,"method":"resources/read","params":{"uri":"epsilon://test"}}"""
            )
        ).asJsonObject
        assertEquals(
            """{"ok":true}""",
            resResp.getAsJsonObject("result").getAsJsonArray("contents")[0].asJsonObject.get("text").asString
        )
    }

    @Test
    fun `mcp http server serves health streamable http and legacy sse transports`() {
        val registry = McpToolRegistry()
        registry.registerTool("ping_tool", "Returns pong") { McpToolResult.text("pong") }
        val protocol = McpProtocol(registry)
        val server = McpHttpServer(protocol) {
            JsonObject().apply { addProperty("toolCount", registry.toolCount()) }
        }

        // Bind to ephemeral port 0 so test never collides with a running client
        server.start("127.0.0.1", 0)
        try {
            val port = server.boundPort
            assertTrue(port > 0)

            // 1. Health endpoint
            val healthConn = URI("http://127.0.0.1:$port/health").toURL().openConnection() as HttpURLConnection
            assertEquals(200, healthConn.responseCode)
            val healthJson = JsonParser.parseString(healthConn.inputStream.bufferedReader().readText()).asJsonObject
            assertTrue(healthJson.get("running").asBoolean)
            assertEquals(port, healthJson.get("port").asInt)
            assertEquals(1, healthJson.get("toolCount").asInt)

            // 2. Streamable HTTP POST /mcp
            val postConn = (URI("http://127.0.0.1:$port/mcp").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            val payload = """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"ping_tool","arguments":{}}}"""
            postConn.outputStream.use { it.write(payload.toByteArray(StandardCharsets.UTF_8)) }
            assertEquals(200, postConn.responseCode)
            assertNotNull(postConn.getHeaderField("Mcp-Session-Id"))
            val postResp = JsonParser.parseString(postConn.inputStream.bufferedReader().readText()).asJsonObject
            assertEquals(
                "pong",
                postResp.getAsJsonObject("result").getAsJsonArray("content")[0].asJsonObject.get("text").asString
            )

            // 3. Streamable HTTP notification returns 202 Accepted
            val notifConn = (URI("http://127.0.0.1:$port/mcp").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            notifConn.outputStream.use {
                it.write("""{"jsonrpc":"2.0","method":"notifications/initialized"}""".toByteArray(StandardCharsets.UTF_8))
            }
            assertEquals(202, notifConn.responseCode)

            // 4. Legacy SSE transport GET /sse + POST /messages
            val sseConn = (URI("http://127.0.0.1:$port/sse").toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
            }
            assertEquals(200, sseConn.responseCode)
            val sseReader = BufferedReader(InputStreamReader(sseConn.inputStream, StandardCharsets.UTF_8))
            assertEquals("event: endpoint", sseReader.readLine())
            val endpointLine = sseReader.readLine()
            assertTrue(endpointLine.startsWith("data: /messages?sessionId="))
            sseReader.readLine() // blank line

            val messagesPath = endpointLine.removePrefix("data: ").trim()
            val msgConn = (URI("http://127.0.0.1:$port$messagesPath").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            msgConn.outputStream.use { it.write(payload.toByteArray(StandardCharsets.UTF_8)) }
            assertEquals(202, msgConn.responseCode)

            assertEquals("event: message", sseReader.readLine())
            val dataLine = sseReader.readLine()
            assertTrue(dataLine.startsWith("data: "))
            val sseJson = JsonParser.parseString(dataLine.removePrefix("data: ")).asJsonObject
            assertEquals(10, sseJson.get("id").asInt)
            sseConn.disconnect()
        } finally {
            server.stop()
        }
    }

    @Test
    fun `chunk palette rle serializer is lossless for full 4096 block section`() {
        val original = ArrayList<String>(ChunkSerializer.SECTION_VOLUME)
        for (i in 0 until ChunkSerializer.SECTION_VOLUME) {
            val block = when {
                i < 1024 -> "minecraft:bedrock"
                i < 2560 -> "minecraft:stone"
                i % 37 == 0 -> "minecraft:obsidian"
                i % 13 == 0 -> "minecraft:oak_stairs[facing=north,half=bottom]"
                else -> "minecraft:air"
            }
            original.add(block)
        }

        val encoded = ChunkSerializer.encodePaletteRle(original)
        assertEquals(5, encoded.palette.size)
        assertTrue(encoded.rle.size < original.size / 4, "RLE should compact repetitive chunk sections")

        val decoded = ChunkSerializer.decodePaletteRle(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun `recording options normalizes bounds and player filters`() {
        val opts = RecordingOptions(
            durationSeconds = -5.0,
            sampleIntervalTicks = 0,
            chunkRadius = 99,
            targetPlayers = setOf("  PlayerOne ", "", "PLAYER_TWO"),
        ).normalized()

        assertEquals(0.0, opts.durationSeconds)
        assertEquals(1, opts.sampleIntervalTicks)
        assertEquals(12, opts.chunkRadius)
        assertEquals(setOf("playerone", "player_two"), opts.targetPlayers)
        assertTrue(opts.recordModuleDebugData)
        assertTrue(opts.toJson().get("recordModuleDebugData").asBoolean)
    }

    @Test
    fun `module debug builder and registry merge pushed state provider snapshots and events`() {
        val prevForce = ModuleDebugRegistry.forceActive
        try {
            ModuleDebugRegistry.clearAll()
            ModuleDebugRegistry.forceActive = true

            val builder = ModuleDebugBuilder()
                .put("stage", "DIVE")
                .put("fallDistance", 12.5)
                .put("badDouble", Double.NaN)
                .put("badInf", Double.POSITIVE_INFINITY)
                .vec3("vel", Vec3(0.5, -1.2, -0.3))
                .rotation("aim", Rotation(45f, 70f))
                .obj("dive") {
                    put("planHitTicks", 4)
                    put("imminent", true)
                }
            val built = builder.build()
            assertEquals("DIVE", built.get("stage").asString)
            assertEquals(12.5, built.get("fallDistance").asDouble)
            assertFalse(built.has("badDouble"))
            assertFalse(built.has("badInf"))
            assertEquals(-1.2, built.getAsJsonObject("vel").get("y").asDouble)
            assertEquals(70f, built.getAsJsonObject("aim").get("pitch").asFloat)
            assertEquals(4, built.getAsJsonObject("dive").get("planHitTicks").asInt)

            ModuleDebugRegistry.mergeState("TestModule", built)
            ModuleDebugRegistry.registerProvider("TestModule") { out ->
                out.put("fromProvider", true)
            }

            val received = ArrayList<Triple<String, String, JsonObject>>()
            ModuleDebugRegistry.addEventListener { mod, ev, data ->
                if (mod == "TestModule") received.add(Triple(mod, ev, data))
            }
            ModuleDebugRegistry.emitEvent(
                "TestModule",
                "prepare_strike",
                ModuleDebugBuilder().put("swapLeadTicks", 3).build(),
            )

            val (canonical, snapshot) = ModuleDebugRegistry.collectByQuery("testmodule")
            assertEquals("TestModule", canonical)
            assertNotNull(snapshot)
            assertEquals("DIVE", snapshot.get("stage").asString)
            assertTrue(snapshot.get("fromProvider").asBoolean)

            val recent = ModuleDebugRegistry.getRecentEvents("TestModule", limit = 10)
            assertEquals(1, recent.size())
            assertEquals("prepare_strike", recent[0].asJsonObject.get("event").asString)
            assertEquals(1, received.size)
            assertEquals(3, received[0].third.get("swapLeadTicks").asInt)
        } finally {
            ModuleDebugRegistry.unregisterProvider("TestModule")
            ModuleDebugRegistry.clearAll()
            ModuleDebugRegistry.forceActive = prevForce
        }
    }

    @Test
    fun `packet serializer filters by hierarchy type glob direction and serializes fields`() {
        val posRot = ServerboundMovePlayerPacket.PosRot(1.5, 64.0, -2.5, 90f, 15f, true, false)
        val statusOnly = ServerboundMovePlayerPacket.StatusOnly(true, false)
        val attack = ServerboundAttackPacket(42)

        val posRotMeta = PacketSerializer.describe(posRot)
        val statusMeta = PacketSerializer.describe(statusOnly)
        val attackMeta = PacketSerializer.describe(attack)

        assertEquals("ServerboundMovePlayerPacket.PosRot", posRotMeta.packetName)
        assertTrue(posRotMeta.hierarchyNames.contains("ServerboundMovePlayerPacket"))
        assertEquals("minecraft:move_player_pos_rot", posRotMeta.packetType)
        assertEquals("serverbound", posRotMeta.packetFlow)

        // Include superclass + PacketType path, exclude *StatusOnly*
        val filter = PacketSerializer.PacketFilter(
            recordSend = true,
            recordReceive = false,
            includePatterns = listOf("ServerboundMovePlayerPacket", "attack"),
            excludePatterns = listOf("*StatusOnly*"),
            includeCancelled = false,
        )
        assertTrue(filter.matches("send", posRotMeta, cancelled = false))
        assertFalse(filter.matches("send", posRotMeta, cancelled = true))
        assertFalse(filter.matches("receive", posRotMeta, cancelled = false))
        assertFalse(filter.matches("send", statusMeta, cancelled = false))
        assertTrue(filter.matches("send", attackMeta, cancelled = false))

        // Verify field serialization on real MC packets
        val fields = PacketSerializer.serializeFields(posRot)
        assertEquals(1.5, fields.get("x").asDouble)
        assertEquals(64.0, fields.get("y").asDouble)
        assertEquals(-2.5, fields.get("z").asDouble)
        assertEquals(90f, fields.get("yRot").asFloat)
        assertEquals(15f, fields.get("xRot").asFloat)
        assertTrue(fields.get("onGround").asBoolean)

        val attackFields = PacketSerializer.serializeFields(attack)
        assertEquals(42, attackFields.get("entityId").asInt)
    }

    @Test
    fun `packet recorder selectively records compressed packets and supports inspect and seen types`() {
        val tempRoot = Files.createTempDirectory("epsilon-packet-recorder-test-")
        try {
            val started = PacketRecorder.start(
                PacketRecordingOptions(
                    sessionName = "move_and_attack",
                    recordSend = true,
                    recordReceive = true,
                    includePackets = setOf("ServerboundMovePlayerPacket", "*Attack*"),
                    excludePackets = setOf("*StatusOnly*"),
                    includeCancelled = true,
                    includeFields = true,
                    compress = true,
                    outputDir = tempRoot.toAbsolutePath().toString(),
                )
            )
            assertTrue(started.get("recording").asBoolean)
            val sessionId = started.get("sessionId").asString

            PacketRecorder.handlePacket("send", ServerboundMovePlayerPacket.PosRot(10.0, 70.0, 5.0, 45f, 0f, false, false), cancelled = false)
            PacketRecorder.handlePacket("send", ServerboundMovePlayerPacket.StatusOnly(true, false), cancelled = false) // excluded
            PacketRecorder.handlePacket("send", ServerboundAttackPacket(77), cancelled = true)

            val stopped = PacketRecorder.stop("unit_test")
            assertTrue(stopped.get("ok").asBoolean)
            assertFalse(stopped.get("recording").asBoolean)
            val stats = stopped.getAsJsonObject("stats")
            assertEquals(2L, stats.get("recordedCount").asLong)
            assertEquals(2L, stats.get("sendCount").asLong)
            assertEquals(0L, stats.get("receiveCount").asLong)
            assertEquals(1L, stats.get("cancelledCount").asLong)
            assertEquals(1L, stats.get("filteredOutCount").asLong)

            val inspected = PacketRecorder.inspectSession(
                sessionId = sessionId,
                limit = 10,
                outputDir = tempRoot.toAbsolutePath().toString(),
            )
            val samples = inspected.getAsJsonArray("samplePackets")
            assertEquals(2, samples.size())
            assertEquals("ServerboundMovePlayerPacket.PosRot", samples[0].asJsonObject.get("packetName").asString)
            assertEquals(10.0, samples[0].asJsonObject.getAsJsonObject("fields").get("x").asDouble)
            assertEquals("ServerboundAttackPacket", samples[1].asJsonObject.get("packetName").asString)
            assertTrue(samples[1].asJsonObject.get("cancelled").asBoolean)
            assertEquals(77, samples[1].asJsonObject.getAsJsonObject("fields").get("entityId").asInt)

            val seen = PacketRecorder.listSeenTypes(direction = "send", search = "Attack", reset = true)
            assertTrue(seen.get("returned").asInt >= 1)
        } finally {
            if (PacketRecorder.isRecording) PacketRecorder.stop("cleanup")
            tempRoot.toFile().deleteRecursively()
        }
    }

}

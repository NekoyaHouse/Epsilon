package com.github.epsilon.debugbridge

import com.github.epsilon.Constants
import com.github.epsilon.debugbridge.control.InputController
import com.github.epsilon.debugbridge.mcp.McpHttpServer
import com.github.epsilon.debugbridge.mcp.McpProtocol
import com.github.epsilon.debugbridge.mcp.McpToolRegistry
import com.github.epsilon.debugbridge.recorder.GameRecorder
import com.github.epsilon.debugbridge.recorder.PacketRecorder
import com.github.epsilon.modules.impl.ClientSetting
import com.google.gson.JsonObject

/**
 * DebugBridge 顶层生命周期管理器。
 *
 * 负责初始化 MCP 工具注册表、按配置/JVM 参数启动或重启 HTTP/SSE MCP 服务器，
 * 以及初始化/收尾本地 GameRecorder 与 InputController。
 */
object DebugBridgeManager {

    private val registry = McpToolRegistry()
    private val protocol = McpProtocol(
        registry = registry,
        serverName = "epsilon-debug-bridge",
        serverVersion = Constants.VERSION,
    )
    private val server = McpHttpServer(protocol) { buildHealthJson() }

    @Volatile
    private var initialized: Boolean = false

    val isRunning: Boolean
        get() = server.isRunning

    val boundHost: String
        get() = server.boundHost

    val boundPort: Int
        get() = server.boundPort

    @Synchronized
    fun init() {
        if (initialized) return
        initialized = true

        InputController.init()
        ModuleDebugRegistry.init()
        ModuleDebugRegistry.registerActiveSource { isRunning }
        GameRecorder.init()
        PacketRecorder.init()
        registry.clear()
        DebugBridgeTools.registerAll(registry)

        syncWithConfig()
    }

    /**
     * 当 ClientSetting 中的 DebugBridge 开关或端口变化时调用。
     */
    @Synchronized
    fun onSettingChanged() {
        if (!initialized) return
        val enabled = ClientSetting.debugBridgeEnabled
        val targetPort = ClientSetting.debugBridgePort
        val host = DebugBridgeConfig.resolveHost()

        if (!enabled) {
            stop()
            return
        }
        if (!server.isRunning || server.boundPort != targetPort || server.boundHost != host) {
            startSafe(targetPort, host)
        }
    }

    @Synchronized
    fun syncWithConfig() {
        val enabled = DebugBridgeConfig.resolveEnabled(ClientSetting.debugBridgeEnabled)
        val port = DebugBridgeConfig.resolvePort(ClientSetting.debugBridgePort)
        val host = DebugBridgeConfig.resolveHost()

        if (enabled) {
            startSafe(port, host)
        } else {
            stop()
        }
    }

    @Synchronized
    fun start(
        port: Int = DebugBridgeConfig.resolvePort(ClientSetting.debugBridgePort),
        host: String = DebugBridgeConfig.resolveHost(),
    ) {
        if (!initialized) {
            initialized = true
            InputController.init()
            ModuleDebugRegistry.init()
            ModuleDebugRegistry.registerActiveSource { isRunning }
            GameRecorder.init()
            PacketRecorder.init()
            registry.clear()
            DebugBridgeTools.registerAll(registry)
        }
        require(DebugBridgeConfig.isValidPort(port)) {
            "Invalid DebugBridge port $port. Valid range: ${DebugBridgeConfig.MIN_PORT}..${DebugBridgeConfig.MAX_PORT}"
        }
        server.start(host, port)
    }

    @Synchronized
    fun stop() {
        server.stop()
    }

    @Synchronized
    fun restart(
        port: Int = if (boundPort > 0) boundPort else DebugBridgeConfig.resolvePort(ClientSetting.debugBridgePort),
        host: String = if (boundHost.isNotEmpty()) boundHost else DebugBridgeConfig.resolveHost(),
    ) {
        stop()
        start(port, host)
    }

    @Synchronized
    fun shutdown() {
        try {
            if (GameRecorder.isRecording) {
                GameRecorder.stop("client_shutdown")
            }
        } catch (e: Throwable) {
            Constants.LOGGER.warn("Failed to flush GameRecorder on shutdown", e)
        }
        try {
            if (PacketRecorder.isRecording) {
                PacketRecorder.stop("client_shutdown")
            }
        } catch (e: Throwable) {
            Constants.LOGGER.warn("Failed to flush PacketRecorder on shutdown", e)
        }
        try {
            server.stop()
        } catch (e: Throwable) {
            Constants.LOGGER.warn("Failed to stop DebugBridge MCP server on shutdown", e)
        }
    }

    fun buildHealthJson(): JsonObject = JsonObject().apply {
        addProperty("name", "epsilon-debug-bridge")
        addProperty("epsilonVersion", Constants.VERSION)
        addProperty("toolCount", registry.toolCount())
        addProperty("recording", GameRecorder.isRecording)
        addProperty("packetRecording", PacketRecorder.isRecording)
    }

    private fun startSafe(port: Int, host: String) {
        try {
            server.start(host, port)
        } catch (e: Throwable) {
            Constants.LOGGER.error("Failed to start DebugBridge MCP server on {}:{}", host, port, e)
        }
    }

}

package com.github.epsilon.debugbridge

import com.github.epsilon.managers.ConfigManager
import java.nio.file.Path

/**
 * DebugBridge 与本地 GameRecorder 的配置项与默认值解析。
 *
 * 端口与绑定地址支持通过 JVM 系统属性、环境变量或 ClientSetting 配置：
 * - `-Depsilon.debugbridge.port=9650` / `EPSILON_DEBUGBRIDGE_PORT`
 * - `-Depsilon.debugbridge.host=127.0.0.1` / `EPSILON_DEBUGBRIDGE_HOST`
 * - `-Depsilon.debugbridge.enabled=true` / `EPSILON_DEBUGBRIDGE_ENABLED`
 */
object DebugBridgeConfig {

    const val DEFAULT_HOST: String = "127.0.0.1"
    const val DEFAULT_PORT: Int = 9650
    const val MIN_PORT: Int = 1024
    const val MAX_PORT: Int = 65535

    const val PROP_PORT: String = "epsilon.debugbridge.port"
    const val PROP_HOST: String = "epsilon.debugbridge.host"
    const val PROP_ENABLED: String = "epsilon.debugbridge.enabled"

    const val ENV_PORT: String = "EPSILON_DEBUGBRIDGE_PORT"
    const val ENV_HOST: String = "EPSILON_DEBUGBRIDGE_HOST"
    const val ENV_ENABLED: String = "EPSILON_DEBUGBRIDGE_ENABLED"

    val defaultRecordingsDir: Path
        get() = ConfigManager.configDir.resolve("recordings")

    val defaultPacketRecordingsDir: Path
        get() = ConfigManager.configDir.resolve("packet_recordings")

    val defaultScreenshotsDir: Path
        get() = ConfigManager.configDir.resolve("debugbridge").resolve("screenshots")

    fun resolvePort(fallback: Int = DEFAULT_PORT): Int {
        val raw = System.getProperty(PROP_PORT)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: System.getenv(ENV_PORT)?.trim()?.takeIf { it.isNotEmpty() }
        val parsed = raw?.toIntOrNull()
        return if (parsed != null && isValidPort(parsed)) parsed else fallback.coerceIn(MIN_PORT, MAX_PORT)
    }

    fun resolveHost(fallback: String = DEFAULT_HOST): String {
        return System.getProperty(PROP_HOST)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: System.getenv(ENV_HOST)?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallback
    }

    fun resolveEnabled(fallback: Boolean): Boolean {
        val raw = System.getProperty(PROP_ENABLED)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: System.getenv(ENV_ENABLED)?.trim()?.takeIf { it.isNotEmpty() }
        return when (raw?.lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> fallback
        }
    }

    fun hasPortOverride(): Boolean {
        val raw = System.getProperty(PROP_PORT)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: System.getenv(ENV_PORT)?.trim()?.takeIf { it.isNotEmpty() }
        return raw?.toIntOrNull()?.let { isValidPort(it) } == true
    }

    fun isValidPort(port: Int): Boolean = port in MIN_PORT..MAX_PORT

}

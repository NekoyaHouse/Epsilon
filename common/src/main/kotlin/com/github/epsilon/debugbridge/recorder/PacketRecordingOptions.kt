package com.github.epsilon.debugbridge.recorder

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * 本地 [PacketRecorder] 的单次录制与包过滤配置。
 *
 * 过滤规则（`includePackets` / `excludePackets`）同时支持：
 * - 包简化类名或外部类前缀，例如 `ServerboundMovePlayerPacket`（匹配其所有内部子类 `Pos`/`Rot`/`PosRot`/`StatusOnly`）、
 *   `ServerboundMovePlayerPacket.PosRot`、`ClientboundDamageEventPacket`
 * - Minecraft `PacketType` ID 或路径，例如 `minecraft:move_player_pos_rot`、`move_player_pos_rot`、`serverbound/minecraft:move_player_pos_rot`
 * - 大小写不敏感通配符（`*` 与 `?`），例如 `*MovePlayer*`、`Clientbound*Entity*`、`*keep_alive*`
 */
data class PacketRecordingOptions(
    val sessionName: String? = null,
    val durationSeconds: Double = 0.0,
    val maxPackets: Int = 0,
    val recordSend: Boolean = true,
    val recordReceive: Boolean = true,
    val includePackets: Set<String> = emptySet(),
    val excludePackets: Set<String> = emptySet(),
    val includeCancelled: Boolean = true,
    val includeFields: Boolean = true,
    val maxFieldDepth: Int = 3,
    val maxCollectionItems: Int = 32,
    val compress: Boolean = false,
    val outputDir: String? = null,
) {

    fun normalized(): PacketRecordingOptions = copy(
        durationSeconds = durationSeconds.coerceAtLeast(0.0),
        maxPackets = maxPackets.coerceAtLeast(0),
        includePackets = includePackets.map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
        excludePackets = excludePackets.map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
        maxFieldDepth = maxFieldDepth.coerceIn(1, 6),
        maxCollectionItems = maxCollectionItems.coerceIn(1, 256),
    )

    fun toJson(): JsonObject = JsonObject().apply {
        if (!sessionName.isNullOrBlank()) addProperty("sessionName", sessionName)
        addProperty("durationSeconds", durationSeconds)
        addProperty("maxPackets", maxPackets)
        addProperty("recordSend", recordSend)
        addProperty("recordReceive", recordReceive)
        add("includePackets", JsonArray().apply { includePackets.forEach { add(it) } })
        add("excludePackets", JsonArray().apply { excludePackets.forEach { add(it) } })
        addProperty("includeCancelled", includeCancelled)
        addProperty("includeFields", includeFields)
        addProperty("maxFieldDepth", maxFieldDepth)
        addProperty("maxCollectionItems", maxCollectionItems)
        addProperty("compress", compress)
        if (!outputDir.isNullOrBlank()) addProperty("outputDir", outputDir)
    }

}

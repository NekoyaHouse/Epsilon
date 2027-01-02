package com.github.epsilon.debugbridge.recorder

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * 本地 GameRecorder 的单次录制配置。
 */
data class RecordingOptions(
    val sessionName: String? = null,
    val durationSeconds: Double = 0.0,
    val maxTicks: Int = 0,
    val sampleIntervalTicks: Int = 1,
    val recordLocalPlayer: Boolean = true,
    val recordInventory: Boolean = true,
    val recordRemotePlayers: Boolean = true,
    val playerRadius: Double = 128.0,
    val targetPlayers: Set<String> = emptySet(),
    val recordEntities: Boolean = true,
    val entityRadius: Double = 48.0,
    val recordOperations: Boolean = true,
    val recordRawInputs: Boolean = false,
    val recordChunks: Boolean = false,
    val chunkRadius: Int = 3,
    val chunkIncludeBlockProperties: Boolean = true,
    val recordBlockChanges: Boolean = true,
    val recordActiveModules: Boolean = true,
    val recordModuleDebugData: Boolean = true,
    val compress: Boolean = false,
    val outputDir: String? = null,
) {

    fun normalized(): RecordingOptions = copy(
        durationSeconds = durationSeconds.coerceAtLeast(0.0),
        maxTicks = maxTicks.coerceAtLeast(0),
        sampleIntervalTicks = sampleIntervalTicks.coerceIn(1, 200),
        playerRadius = playerRadius.coerceAtLeast(0.0),
        entityRadius = entityRadius.coerceAtLeast(0.0),
        chunkRadius = chunkRadius.coerceIn(0, 12),
        targetPlayers = targetPlayers.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
    )

    fun toJson(): JsonObject = JsonObject().apply {
        if (!sessionName.isNullOrBlank()) addProperty("sessionName", sessionName)
        addProperty("durationSeconds", durationSeconds)
        addProperty("maxTicks", maxTicks)
        addProperty("sampleIntervalTicks", sampleIntervalTicks)
        addProperty("recordLocalPlayer", recordLocalPlayer)
        addProperty("recordInventory", recordInventory)
        addProperty("recordRemotePlayers", recordRemotePlayers)
        addProperty("playerRadius", playerRadius)
        val targetsArr = JsonArray()
        targetPlayers.forEach { targetsArr.add(it) }
        add("targetPlayers", targetsArr)
        addProperty("recordEntities", recordEntities)
        addProperty("entityRadius", entityRadius)
        addProperty("recordOperations", recordOperations)
        addProperty("recordRawInputs", recordRawInputs)
        addProperty("recordChunks", recordChunks)
        addProperty("chunkRadius", chunkRadius)
        addProperty("chunkIncludeBlockProperties", chunkIncludeBlockProperties)
        addProperty("recordBlockChanges", recordBlockChanges)
        addProperty("recordActiveModules", recordActiveModules)
        addProperty("recordModuleDebugData", recordModuleDebugData)
        addProperty("compress", compress)
        if (!outputDir.isNullOrBlank()) addProperty("outputDir", outputDir)
    }

}

package com.github.epsilon.debugbridge.control

import com.github.epsilon.Constants
import com.github.epsilon.debugbridge.recorder.GameDataSerializer
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.ModuleManager
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import kotlin.math.floor

/**
 * 面向 MCP Agent 的实时游戏状态、物品栏、玩家/实体与方块检查器。
 */
object GameStateInspector {

    fun getGameState(): JsonObject = MainThreadBridge.call {
        val level = mc.level
        val player = mc.player
        val screen = mc.gui.screen()
        val window = mc.window

        JsonObject().apply {
            addProperty("timestampMs", System.currentTimeMillis())
            addProperty("epsilonVersion", Constants.VERSION)
            addProperty("fps", mc.fps)
            addProperty("paused", mc.isPaused)
            addProperty("inWorld", level != null && player != null)
            addProperty("windowActive", mc.isWindowActive)
            addProperty("mouseGrabbed", mc.mouseHandler.isMouseGrabbed)
            addProperty("screenClass", screen?.javaClass?.simpleName ?: "")
            addProperty("screenTitle", screen?.title?.string ?: "")
            addProperty("guiScaledWidth", window.guiScaledWidth)
            addProperty("guiScaledHeight", window.guiScaledHeight)
            addProperty("framebufferWidth", window.width)
            addProperty("framebufferHeight", window.height)
            addProperty("guiScale", window.guiScale)

            val serverData = mc.currentServer
            addProperty("singleplayer", mc.isLocalServer)
            addProperty("serverAddress", serverData?.ip ?: if (mc.isLocalServer) "singleplayer" else "")
            addProperty("serverName", serverData?.name ?: "")
            addProperty("accountName", mc.user.name)

            if (level != null) {
                addProperty("dimension", level.dimension().identifier().toString())
                addProperty("gameTime", level.gameTime)
                addProperty("clockTime", level.defaultClockTime)
                addProperty("loadedChunks", level.chunkSource.loadedChunksCount)
                addProperty("playerCount", level.players().size)
            }

            if (player != null) {
                add("player", GameDataSerializer.serializeLocalPlayer(player, includeInventory = false))
                mc.hitResult?.let { hit ->
                    add("crosshairTarget", GameDataSerializer.serializeHitResult(hit))
                }
            }

            val enabledModules = JsonArray()
            for (module in ModuleManager.getModules()) {
                if (module.isEnabled) enabledModules.add(module.name)
            }
            add("enabledModules", enabledModules)
        }
    }

    fun getInventory(includeOpenContainer: Boolean = true): JsonObject = MainThreadBridge.call {
        val player = mc.player ?: throw IllegalStateException("Player is not in a world.")
        val result = GameDataSerializer.serializeFullInventory(player)

        if (includeOpenContainer && player.containerMenu !== player.inventoryMenu) {
            val containerObj = JsonObject().apply {
                addProperty("containerId", player.containerMenu.containerId)
                addProperty("menuClass", player.containerMenu.javaClass.simpleName)
                add("carried", GameDataSerializer.serializeItemStack(player.containerMenu.carried))
                val slotsArr = JsonArray()
                for (slot in player.containerMenu.slots) {
                    val stack = slot.item
                    if (!stack.isEmpty) {
                        slotsArr.add(GameDataSerializer.serializeItemStack(stack, slot.index))
                    }
                }
                add("slots", slotsArr)
            }
            result.add("openContainer", containerObj)
        }

        result
    }

    fun getPlayers(radius: Double = 256.0, includeSelf: Boolean = false): JsonObject = MainThreadBridge.call {
        val level = mc.level ?: throw IllegalStateException("Not in a world.")
        val self = mc.player
        val arr = JsonArray()
        for (p in level.players()) {
            if (!includeSelf && self != null && p.id == self.id) continue
            val dist = if (self != null) p.distanceTo(self).toDouble() else 0.0
            if (radius > 0.0 && self != null && dist > radius) continue
            arr.add(GameDataSerializer.serializeRemotePlayer(p, self, mc.connection))
        }
        JsonObject().apply {
            addProperty("timestampMs", System.currentTimeMillis())
            addProperty("count", arr.size())
            add("players", arr)
        }
    }

    fun getEntities(radius: Double = 64.0, limit: Int = 100, typeFilter: String? = null): JsonObject = MainThreadBridge.call {
        val level = mc.level ?: throw IllegalStateException("Not in a world.")
        val self = mc.player
        val filterLower = typeFilter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val clampedLimit = limit.coerceIn(1, 500)

        val candidates = ArrayList<Pair<Double, JsonObject>>()
        for (entity in level.entitiesForRendering()) {
            if (self != null && entity.id == self.id) continue
            val dist = if (self != null) entity.distanceTo(self).toDouble() else 0.0
            if (radius > 0.0 && self != null && dist > radius) continue
            val typeId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.type).toString()
            if (filterLower != null && !typeId.lowercase().contains(filterLower)) continue
            candidates.add(dist to GameDataSerializer.serializeEntity(entity, self))
        }
        candidates.sortBy { it.first }

        val arr = JsonArray()
        for ((_, obj) in candidates.take(clampedLimit)) {
            arr.add(obj)
        }
        JsonObject().apply {
            addProperty("timestampMs", System.currentTimeMillis())
            addProperty("totalMatched", candidates.size)
            addProperty("returned", arr.size())
            add("entities", arr)
        }
    }

    fun queryBlocks(
        centerX: Int? = null,
        centerY: Int? = null,
        centerZ: Int? = null,
        radius: Int = 2,
        includeAir: Boolean = false,
    ): JsonObject = MainThreadBridge.call {
        val level = mc.level ?: throw IllegalStateException("Not in a world.")
        val player = mc.player
        val cx = centerX ?: floor(player?.x ?: 0.0).toInt()
        val cy = centerY ?: floor(player?.y ?: 0.0).toInt()
        val cz = centerZ ?: floor(player?.z ?: 0.0).toInt()
        val r = radius.coerceIn(0, 8)

        val blocks = JsonArray()
        val cursor = BlockPos.MutableBlockPos()
        for (dy in -r..r) {
            for (dz in -r..r) {
                for (dx in -r..r) {
                    cursor.set(cx + dx, cy + dy, cz + dz)
                    val state = level.getBlockState(cursor)
                    if (!includeAir && state.isAir) continue
                    blocks.add(JsonObject().apply {
                        addProperty("x", cursor.x)
                        addProperty("y", cursor.y)
                        addProperty("z", cursor.z)
                        addProperty("id", BuiltInRegistries.BLOCK.getKey(state.block).toString())
                        addProperty("state", BlockStateParser.serialize(state))
                    })
                }
            }
        }

        JsonObject().apply {
            addProperty("centerX", cx)
            addProperty("centerY", cy)
            addProperty("centerZ", cz)
            addProperty("radius", r)
            addProperty("count", blocks.size())
            add("blocks", blocks)
        }
    }

}

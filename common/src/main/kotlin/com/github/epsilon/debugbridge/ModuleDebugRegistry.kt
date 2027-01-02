package com.github.epsilon.debugbridge

import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.managers.HudElementManager
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Module
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.minecraft.world.phys.Vec3
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 面向模块开发者的结构化调试数据构建器。
 *
 * 自动过滤非有限浮点数（NaN / Infinity），保证输出始终为合法 JSON，
 * 可直接被 DebugBridge MCP 工具与 GameRecorder JSONL 消费。
 */
class ModuleDebugBuilder(
    private val root: JsonObject = JsonObject(),
) {

    fun put(key: String, value: String?): ModuleDebugBuilder {
        if (value != null) root.addProperty(key, value)
        return this
    }

    fun put(key: String, value: Number?): ModuleDebugBuilder {
        if (value == null) return this
        when (value) {
            is Double -> if (!value.isFinite()) return this
            is Float -> if (!value.isFinite()) return this
        }
        root.addProperty(key, value)
        return this
    }

    fun put(key: String, value: Boolean?): ModuleDebugBuilder {
        if (value != null) root.addProperty(key, value)
        return this
    }

    fun put(key: String, value: JsonElement?): ModuleDebugBuilder {
        if (value != null && !value.isJsonNull) root.add(key, value)
        return this
    }

    fun vec3(key: String, x: Double, y: Double, z: Double): ModuleDebugBuilder {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return this
        root.add(key, JsonObject().apply {
            addProperty("x", x)
            addProperty("y", y)
            addProperty("z", z)
        })
        return this
    }

    fun vec3(key: String, vec: Vec3?): ModuleDebugBuilder {
        if (vec != null) vec3(key, vec.x, vec.y, vec.z)
        return this
    }

    fun rotation(key: String, yaw: Float, pitch: Float): ModuleDebugBuilder {
        if (!yaw.isFinite() || !pitch.isFinite()) return this
        root.add(key, JsonObject().apply {
            addProperty("yaw", yaw)
            addProperty("pitch", pitch)
        })
        return this
    }

    fun rotation(key: String, rot: Rotation?): ModuleDebugBuilder {
        if (rot != null) rotation(key, rot.yaw, rot.pitch)
        return this
    }

    fun list(key: String, values: Iterable<String>): ModuleDebugBuilder {
        val arr = JsonArray()
        for (v in values) arr.add(v)
        root.add(key, arr)
        return this
    }

    fun obj(key: String, block: ModuleDebugBuilder.() -> Unit): ModuleDebugBuilder {
        val nested = ModuleDebugBuilder()
        nested.block()
        if (!nested.isEmpty()) {
            root.add(key, nested.build())
        }
        return this
    }

    fun merge(other: JsonObject): ModuleDebugBuilder {
        for ((k, v) in other.entrySet()) {
            if (!v.isJsonNull) {
                root.add(k, v.deepCopy())
            }
        }
        return this
    }

    fun isEmpty(): Boolean = root.isEmpty

    fun build(): JsonObject = root

}

/**
 * 模块自定义调试数据的集中注册与采集中心。
 *
 * 支持三种接入方式：
 * 1. **拉取模式（Pull）**：在 [Module] 子类中覆写 [Module.collectDebugData]，仅在 DebugBridge 查询或 GameRecorder 采样时按需采集。
 * 2. **推送状态（Push State）**：在模块逻辑中调用 [Module.updateDebugData] 写入当前刻决策/中间量，自动与拉取结果合并。
 * 3. **离散事件（Push Event）**：在模块关键决策点调用 [Module.emitDebugEvent]，实时写入 GameRecorder `events.jsonl` 并进入近期事件环。
 *
 * 此外也支持非 [Module] 子系统通过 [registerProvider] 挂载额外调试提供器。
 */
object ModuleDebugRegistry : AlwaysListening {

    private const val MAX_RECENT_EVENTS = 256

    data class DebugEventRecord(
        val epochMs: Long,
        val module: String,
        val event: String,
        val data: JsonObject,
    ) {
        fun toJson(): JsonObject = JsonObject().apply {
            addProperty("epochMs", epochMs)
            addProperty("module", module)
            addProperty("event", event)
            if (!data.isEmpty) {
                add("data", data.deepCopy())
            }
        }
    }

    private val pushedStates = ConcurrentHashMap<String, JsonObject>()
    private val externalProviders = ConcurrentHashMap<String, (ModuleDebugBuilder) -> Unit>()
    private val activeSources = CopyOnWriteArrayList<() -> Boolean>()
    private val eventListeners = CopyOnWriteArrayList<(moduleName: String, eventType: String, data: JsonObject) -> Unit>()

    private val recentEventsLock = Any()
    private val recentEvents = ArrayDeque<DebugEventRecord>(MAX_RECENT_EVENTS)

    @Volatile
    var forceActive: Boolean = false

    init {
        handler<GameLeftEvent>(alwaysListening = true) {
            clearAll()
        }
    }

    fun init() {
        // 触发单例初始化，确保事件监听器已注册
    }

    fun registerActiveSource(source: () -> Boolean) {
        activeSources.addIfAbsent(source)
    }

    fun addEventListener(listener: (moduleName: String, eventType: String, data: JsonObject) -> Unit) {
        eventListeners.addIfAbsent(listener)
    }

    fun isActive(): Boolean {
        if (forceActive) return true
        for (source in activeSources) {
            if (source()) return true
        }
        return false
    }

    fun registerProvider(name: String, provider: (ModuleDebugBuilder) -> Unit) {
        externalProviders[name] = provider
    }

    fun unregisterProvider(name: String) {
        externalProviders.remove(name)
    }

    fun mergeState(moduleName: String, delta: JsonObject) {
        if (delta.isEmpty) return
        pushedStates.compute(moduleName) { _, existing ->
            val target = existing?.deepCopy() ?: JsonObject()
            for ((k, v) in delta.entrySet()) {
                if (!v.isJsonNull) {
                    target.add(k, v.deepCopy())
                }
            }
            target
        }
    }

    fun replaceState(moduleName: String, state: JsonObject) {
        if (state.isEmpty) {
            pushedStates.remove(moduleName)
        } else {
            pushedStates[moduleName] = state.deepCopy()
        }
    }

    fun clearModule(moduleName: String) {
        pushedStates.remove(moduleName)
    }

    fun clearAll() {
        pushedStates.clear()
        synchronized(recentEventsLock) {
            recentEvents.clear()
        }
    }

    fun emitEvent(moduleName: String, eventType: String, data: JsonObject = JsonObject()) {
        if (!isActive()) return
        val copy = data.deepCopy()
        val record = DebugEventRecord(
            epochMs = System.currentTimeMillis(),
            module = moduleName,
            event = eventType,
            data = copy,
        )
        synchronized(recentEventsLock) {
            while (recentEvents.size >= MAX_RECENT_EVENTS) {
                recentEvents.removeFirst()
            }
            recentEvents.addLast(record)
        }
        for (listener in eventListeners) {
            try {
                listener(moduleName, eventType, copy)
            } catch (_: Throwable) {
            }
        }
    }

    fun getRecentEvents(moduleName: String? = null, limit: Int = 50): JsonArray {
        val clamped = limit.coerceIn(0, MAX_RECENT_EVENTS)
        val filterNorm = moduleName?.let(::normalizeName)?.takeIf { it.isNotEmpty() }
        val snapshot = synchronized(recentEventsLock) { recentEvents.toList() }
        val matched = if (filterNorm == null) {
            snapshot
        } else {
            snapshot.filter { normalizeName(it.module) == filterNorm }
        }
        val arr = JsonArray()
        val startIdx = maxOf(0, matched.size - clamped)
        for (i in startIdx until matched.size) {
            arr.add(matched[i].toJson())
        }
        return arr
    }

    /**
     * 采集单个 [Module] 的合并调试数据（推送状态 + [Module.collectDebugData] + 外部提供器）。
     * 若无任何调试字段则返回 `null`。
     */
    fun collectForModule(module: Module): JsonObject? {
        val builder = ModuleDebugBuilder()
        pushedStates[module.name]?.let { builder.merge(it) }
        try {
            module.collectDebugData(builder)
        } catch (_: Throwable) {
        }
        externalProviders[module.name]?.let { provider ->
            try {
                provider(builder)
            } catch (_: Throwable) {
            }
        }
        return if (builder.isEmpty()) null else builder.build()
    }

    /**
     * 采集所有（或仅已启用）模块及外部调试提供器的实时调试快照。
     * 仅返回实际产出了调试字段的条目，避免污染录制帧。
     */
    fun collectAllSnapshots(enabledOnly: Boolean = true): JsonObject {
        val result = JsonObject()
        val seenNames = HashSet<String>()

        val allModules = buildList {
            addAll(ModuleManager.getModules())
            addAll(HudElementManager.getElements())
        }
        for (module in allModules) {
            seenNames.add(module.name)
            if (enabledOnly && !module.isEnabled) continue
            collectForModule(module)?.let { data ->
                result.add(module.name, data)
            }
        }

        // 外部独立调试提供器或未绑定到 Module 的推送键
        for ((name, provider) in externalProviders) {
            if (name in seenNames) continue
            val builder = ModuleDebugBuilder()
            pushedStates[name]?.let { builder.merge(it) }
            try {
                provider(builder)
            } catch (_: Throwable) {
            }
            if (!builder.isEmpty()) {
                result.add(name, builder.build())
                seenNames.add(name)
            }
        }
        for ((name, state) in pushedStates) {
            if (name in seenNames || state.isEmpty) continue
            result.add(name, state.deepCopy())
        }

        return result
    }

    fun collectByQuery(moduleQuery: String): Pair<String, JsonObject?> {
        val allModules = buildList {
            addAll(ModuleManager.getModules())
            addAll(HudElementManager.getElements())
        }
        val target = moduleQuery.trim()
        val norm = normalizeName(target)
        val matched = allModules.firstOrNull { it.name.equals(target, ignoreCase = true) }
            ?: allModules.firstOrNull { it.translatedName.equals(target, ignoreCase = true) }
            ?: allModules.firstOrNull { normalizeName(it.name) == norm }

        if (matched != null) {
            return matched.name to collectForModule(matched)
        }

        val directProvider = externalProviders.entries.firstOrNull { normalizeName(it.key) == norm }
        val directState = pushedStates.entries.firstOrNull { normalizeName(it.key) == norm }
        if (directProvider != null || directState != null) {
            val canonical = directProvider?.key ?: directState!!.key
            val builder = ModuleDebugBuilder()
            directState?.value?.let { builder.merge(it) }
            directProvider?.value?.let { provider ->
                try {
                    provider(builder)
                } catch (_: Throwable) {
                }
            }
            return canonical to (if (builder.isEmpty()) null else builder.build())
        }

        throw IllegalArgumentException("Module or debug provider '$moduleQuery' not found.")
    }

    private fun normalizeName(raw: String): String =
        raw.trim().replace(" ", "").replace("_", "").replace("-", "").lowercase()

}

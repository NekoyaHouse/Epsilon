package com.github.epsilon.debugbridge.recorder

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import io.netty.buffer.ByteBuf
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.Holder
import net.minecraft.core.Vec3i
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Optional
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 网络包的元信息提取、选择性过滤器与安全字段序列化器。
 */
object PacketSerializer {

    data class PacketMeta(
        val packetClass: String,
        val packetName: String,
        val simpleName: String,
        val hierarchyNames: Set<String>,
        val packetType: String,
        val packetTypePath: String,
        val packetFlow: String,
        val flowType: String,
    )

    class PacketFilter(
        private val recordSend: Boolean,
        private val recordReceive: Boolean,
        includePatterns: Collection<String>,
        excludePatterns: Collection<String>,
        private val includeCancelled: Boolean,
    ) {
        private val includes = includePatterns.mapNotNull(::compileRule)
        private val excludes = excludePatterns.mapNotNull(::compileRule)

        fun matches(direction: String, meta: PacketMeta, cancelled: Boolean): Boolean {
            if (cancelled && !includeCancelled) return false
            if (direction == "send" && !recordSend) return false
            if (direction == "receive" && !recordReceive) return false
            if (includes.isNotEmpty() && includes.none { it.matches(meta) }) return false
            if (excludes.isNotEmpty() && excludes.any { it.matches(meta) }) return false
            return true
        }

        private class FilterRule(
            private val rawLower: String,
            private val regex: Regex?,
        ) {
            fun matches(meta: PacketMeta): Boolean {
                if (regex != null) {
                    return regex.matches(meta.packetName) ||
                        regex.matches(meta.simpleName) ||
                        regex.matches(meta.packetClass) ||
                        regex.matches(meta.packetType) ||
                        regex.matches(meta.packetTypePath) ||
                        regex.matches(meta.flowType) ||
                        meta.hierarchyNames.any { regex.matches(it) }
                }
                return meta.packetName.equals(rawLower, ignoreCase = true) ||
                    meta.simpleName.equals(rawLower, ignoreCase = true) ||
                    meta.packetClass.equals(rawLower, ignoreCase = true) ||
                    meta.packetType.equals(rawLower, ignoreCase = true) ||
                    meta.packetTypePath.equals(rawLower, ignoreCase = true) ||
                    meta.flowType.equals(rawLower, ignoreCase = true) ||
                    meta.hierarchyNames.any { it.equals(rawLower, ignoreCase = true) }
            }
        }

        companion object {
            private fun compileRule(pattern: String): FilterRule? {
                val trimmed = pattern.trim()
                if (trimmed.isEmpty()) return null
                val hasGlob = trimmed.contains('*') || trimmed.contains('?')
                val regex = if (hasGlob) globToRegex(trimmed) else null
                return FilterRule(trimmed.lowercase(), regex)
            }

            private fun globToRegex(glob: String): Regex {
                val sb = StringBuilder(glob.length * 2)
                sb.append('^')
                for (ch in glob) {
                    when (ch) {
                        '*' -> sb.append(".*")
                        '?' -> sb.append('.')
                        '\\', '.', '+', '^', '$', '(', ')', '[', ']', '{', '}', '|' -> sb.append('\\').append(ch)
                        else -> sb.append(ch)
                    }
                }
                sb.append('$')
                return Regex(sb.toString(), RegexOption.IGNORE_CASE)
            }
        }
    }

    private const val MAX_STRING_LENGTH = 512
    private val fieldCache = ConcurrentHashMap<Class<*>, List<Field>>()
    private val metaCache = ConcurrentHashMap<Class<*>, PacketMeta>()

    fun describe(packet: Packet<*>): PacketMeta {
        val clazz = packet.javaClass
        return metaCache.computeIfAbsent(clazz) { cls ->
            val type = try {
                packet.type()
            } catch (_: Throwable) {
                null
            }
            val typeId = type?.id()?.toString() ?: ""
            val typePath = type?.id()?.path ?: ""
            val flow = type?.flow()?.id() ?: ""
            val flowType = if (flow.isNotEmpty() && typeId.isNotEmpty()) "$flow/$typeId" else typeId
            buildMetaFromClass(cls, typeId, typePath, flow, flowType)
        }
    }

    fun buildMetaFromClass(
        cls: Class<*>,
        packetType: String,
        packetTypePath: String = packetType.substringAfter(':', packetType),
        packetFlow: String = "",
        flowType: String = if (packetFlow.isNotEmpty() && packetType.isNotEmpty()) "$packetFlow/$packetType" else packetType,
    ): PacketMeta {
        val fullName = cls.name
        val pkgPrefix = cls.packageName.takeIf { it.isNotEmpty() }?.let { "$it." } ?: ""
        val qualifiedSimple = fullName.removePrefix(pkgPrefix).replace('$', '.')
        val hierarchy = LinkedHashSet<String>()
        hierarchy.add(qualifiedSimple)
        if (cls.simpleName.isNotEmpty()) hierarchy.add(cls.simpleName)

        // 记录外部类与父类简化名，便于用 "ServerboundMovePlayerPacket" 匹配所有内部子类
        var enclosing = cls.enclosingClass
        while (enclosing != null) {
            if (enclosing.simpleName.isNotEmpty()) hierarchy.add(enclosing.simpleName)
            enclosing = enclosing.enclosingClass
        }
        var superCls: Class<*>? = cls.superclass
        while (superCls != null && superCls != Any::class.java) {
            val superPkg = superCls.packageName.takeIf { it.isNotEmpty() }?.let { "$it." } ?: ""
            hierarchy.add(superCls.name.removePrefix(superPkg).replace('$', '.'))
            if (superCls.simpleName.isNotEmpty()) hierarchy.add(superCls.simpleName)
            superCls = superCls.superclass
        }

        return PacketMeta(
            packetClass = fullName,
            packetName = qualifiedSimple,
            simpleName = cls.simpleName.ifEmpty { qualifiedSimple },
            hierarchyNames = hierarchy,
            packetType = packetType,
            packetTypePath = packetTypePath,
            packetFlow = packetFlow,
            flowType = flowType,
        )
    }

    fun serializeFields(
        target: Any,
        maxDepth: Int = 3,
        maxCollectionItems: Int = 32,
    ): JsonObject {
        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        visited.add(target)
        return extractObjectFields(target, depth = 0, maxDepth = maxDepth, maxItems = maxCollectionItems, visited = visited)
    }

    private fun extractObjectFields(
        target: Any,
        depth: Int,
        maxDepth: Int,
        maxItems: Int,
        visited: MutableSet<Any>,
    ): JsonObject {
        val obj = JsonObject()
        val fields = getInspectableFields(target.javaClass)
        for (field in fields) {
            val value = try {
                field.get(target)
            } catch (_: Throwable) {
                continue
            }
            obj.add(field.name, serializeValue(value, depth + 1, maxDepth, maxItems, visited))
        }
        return obj
    }

    private fun serializeValue(
        value: Any?,
        depth: Int,
        maxDepth: Int,
        maxItems: Int,
        visited: MutableSet<Any>,
    ): JsonElement {
        if (value == null) return JsonNull.INSTANCE

        return when (value) {
            is Boolean -> JsonPrimitive(value)
            is Char -> JsonPrimitive(value.toString())
            is String -> JsonPrimitive(truncateString(value))
            is Byte, is Short, is Int, is Long -> JsonPrimitive(value as Number)
            is Float -> if (value.isFinite()) JsonPrimitive(value) else JsonPrimitive(value.toString())
            is Double -> if (value.isFinite()) JsonPrimitive(value) else JsonPrimitive(value.toString())
            is Number -> JsonPrimitive(value)
            is Enum<*> -> JsonPrimitive(value.name)
            is UUID -> JsonPrimitive(value.toString())
            is Identifier -> JsonPrimitive(value.toString())
            is ResourceKey<*> -> JsonPrimitive(value.identifier().toString())
            is Component -> JsonPrimitive(truncateString(value.string))
            is Vec3 -> JsonObject().apply {
                addProperty("x", value.x)
                addProperty("y", value.y)
                addProperty("z", value.z)
            }
            is Vec3i -> JsonObject().apply {
                addProperty("x", value.x)
                addProperty("y", value.y)
                addProperty("z", value.z)
            }
            is ChunkPos -> JsonObject().apply {
                addProperty("x", value.x())
                addProperty("z", value.z())
            }
            is BlockState -> JsonPrimitive(BlockStateParser.serialize(value))
            is ItemStack -> try {
                GameDataSerializer.serializeItemStack(value)
            } catch (_: Throwable) {
                JsonPrimitive(truncateString(value.toString()))
            }
            is Holder<*> -> JsonPrimitive(
                try {
                    value.registeredName
                } catch (_: Throwable) {
                    value.toString()
                }
            )
            is Optional<*> -> if (value.isPresent) {
                serializeValue(value.get(), depth, maxDepth, maxItems, visited)
            } else {
                JsonNull.INSTANCE
            }
            is ByteBuf -> JsonObject().apply {
                addProperty("_type", "ByteBuf")
                addProperty("readableBytes", value.readableBytes())
            }
            is ByteArray -> JsonObject().apply {
                addProperty("_type", "byte[]")
                addProperty("length", value.size)
            }
            is IntArray -> serializePrimitiveArray(value.size, maxItems) { JsonPrimitive(value[it]) }
            is LongArray -> serializePrimitiveArray(value.size, maxItems) { JsonPrimitive(value[it]) }
            is ShortArray -> serializePrimitiveArray(value.size, maxItems) { JsonPrimitive(value[it]) }
            is FloatArray -> serializePrimitiveArray(value.size, maxItems) {
                val f = value[it]
                if (f.isFinite()) JsonPrimitive(f) else JsonPrimitive(f.toString())
            }
            is DoubleArray -> serializePrimitiveArray(value.size, maxItems) {
                val d = value[it]
                if (d.isFinite()) JsonPrimitive(d) else JsonPrimitive(d.toString())
            }
            is BooleanArray -> serializePrimitiveArray(value.size, maxItems) { JsonPrimitive(value[it]) }
            is Array<*> -> serializeIterable(value.asIterable(), value.size, depth, maxDepth, maxItems, visited)
            is Collection<*> -> serializeIterable(value, value.size, depth, maxDepth, maxItems, visited)
            is Map<*, *> -> serializeMap(value, depth, maxDepth, maxItems, visited)
            else -> {
                if (depth >= maxDepth || !visited.add(value)) {
                    return JsonPrimitive(safeToString(value))
                }
                try {
                    val cls = value.javaClass
                    // JDK 内部类不深层反射，直接输出摘要
                    if (cls.name.startsWith("java.") || cls.name.startsWith("javax.") || cls.name.startsWith("sun.") || cls.name.startsWith("io.netty.")) {
                        JsonPrimitive(safeToString(value))
                    } else {
                        val nested = extractObjectFields(value, depth, maxDepth, maxItems, visited)
                        if (nested.isEmpty) JsonPrimitive(safeToString(value)) else nested
                    }
                } finally {
                    visited.remove(value)
                }
            }
        }
    }

    private inline fun serializePrimitiveArray(
        size: Int,
        maxItems: Int,
        elementAt: (Int) -> JsonElement,
    ): JsonElement {
        val arr = JsonArray()
        val limit = minOf(size, maxItems)
        for (i in 0 until limit) {
            arr.add(elementAt(i))
        }
        return if (size > maxItems) {
            JsonObject().apply {
                addProperty("_truncated", true)
                addProperty("_totalSize", size)
                add("items", arr)
            }
        } else {
            arr
        }
    }

    private fun serializeIterable(
        iterable: Iterable<*>,
        totalSize: Int,
        depth: Int,
        maxDepth: Int,
        maxItems: Int,
        visited: MutableSet<Any>,
    ): JsonElement {
        if (depth >= maxDepth) {
            return JsonObject().apply {
                addProperty("_type", "collection")
                addProperty("_totalSize", totalSize)
            }
        }
        val arr = JsonArray()
        var count = 0
        for (item in iterable) {
            if (count >= maxItems) break
            arr.add(serializeValue(item, depth + 1, maxDepth, maxItems, visited))
            count++
        }
        return if (totalSize > maxItems) {
            JsonObject().apply {
                addProperty("_truncated", true)
                addProperty("_totalSize", totalSize)
                add("items", arr)
            }
        } else {
            arr
        }
    }

    private fun serializeMap(
        map: Map<*, *>,
        depth: Int,
        maxDepth: Int,
        maxItems: Int,
        visited: MutableSet<Any>,
    ): JsonElement {
        if (depth >= maxDepth) {
            return JsonObject().apply {
                addProperty("_type", "map")
                addProperty("_totalSize", map.size)
            }
        }
        val obj = JsonObject()
        var count = 0
        for ((k, v) in map.entries) {
            if (count >= maxItems) {
                obj.addProperty("_truncated", true)
                obj.addProperty("_totalSize", map.size)
                break
            }
            obj.add(k?.toString() ?: "null", serializeValue(v, depth + 1, maxDepth, maxItems, visited))
            count++
        }
        return obj
    }

    private fun getInspectableFields(clazz: Class<*>): List<Field> {
        return fieldCache.computeIfAbsent(clazz) { cls ->
            val collected = ArrayList<Field>()
            val seenNames = HashSet<String>()
            var current: Class<*>? = cls
            while (current != null && current != Any::class.java) {
                for (field in current.declaredFields) {
                    val mods = field.modifiers
                    if (Modifier.isStatic(mods) || Modifier.isTransient(mods) || field.isSynthetic) continue
                    if (!seenNames.add(field.name)) continue
                    if (field.trySetAccessible()) {
                        collected.add(field)
                    }
                }
                current = current.superclass
            }
            collected
        }
    }

    private fun truncateString(raw: String): String {
        return if (raw.length <= MAX_STRING_LENGTH) raw else raw.substring(0, MAX_STRING_LENGTH) + "...(${raw.length})"
    }

    private fun safeToString(value: Any): String {
        return try {
            truncateString(value.toString())
        } catch (_: Throwable) {
            value.javaClass.name
        }
    }

}

package com.github.epsilon.debugbridge.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.util.Base64

/**
 * MCP 工具调用返回的内容块，支持文本与 Base64 图像（如游戏截图）。
 */
sealed class McpContent {

    abstract fun toJson(): JsonObject

    data class Text(val text: String) : McpContent() {
        override fun toJson(): JsonObject = JsonObject().apply {
            addProperty("type", "text")
            addProperty("text", text)
        }
    }

    data class Image(val base64Data: String, val mimeType: String = "image/png") : McpContent() {
        override fun toJson(): JsonObject = JsonObject().apply {
            addProperty("type", "image")
            addProperty("data", base64Data)
            addProperty("mimeType", mimeType)
        }

        companion object {
            fun fromBytes(bytes: ByteArray, mimeType: String = "image/png"): Image {
                return Image(Base64.getEncoder().encodeToString(bytes), mimeType)
            }
        }
    }

}

/**
 * MCP 工具调用结果。
 */
data class McpToolResult(
    val content: List<McpContent>,
    val isError: Boolean = false,
    val structuredContent: JsonElement? = null,
) {
    fun toJson(): JsonObject = JsonObject().apply {
        val arr = JsonArray()
        for (item in content) {
            arr.add(item.toJson())
        }
        add("content", arr)
        if (isError) {
            addProperty("isError", true)
        }
        if (structuredContent != null) {
            add("structuredContent", structuredContent)
        }
    }

    companion object {
        fun text(message: String): McpToolResult = McpToolResult(listOf(McpContent.Text(message)))

        fun json(element: JsonElement): McpToolResult = McpToolResult(
            content = listOf(McpContent.Text(McpJson.compact.toJson(element))),
            structuredContent = element,
        )

        fun error(message: String): McpToolResult = McpToolResult(
            content = listOf(McpContent.Text(message)),
            isError = true,
        )
    }
}

/**
 * 单个 MCP 工具定义。
 */
data class McpToolDefinition(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val handler: (JsonObject) -> McpToolResult,
) {
    fun toDescriptorJson(): JsonObject = JsonObject().apply {
        addProperty("name", name)
        addProperty("description", description)
        add("inputSchema", inputSchema)
    }
}

/**
 * MCP 只读资源定义（用于 `resources/list` 与 `resources/read`）。
 */
data class McpResourceDefinition(
    val uri: String,
    val name: String,
    val description: String,
    val mimeType: String = "application/json",
    val reader: () -> String,
) {
    fun toDescriptorJson(): JsonObject = JsonObject().apply {
        addProperty("uri", uri)
        addProperty("name", name)
        addProperty("description", description)
        addProperty("mimeType", mimeType)
    }
}

/**
 * JSON Schema 构建器，方便声明 MCP 工具的 `inputSchema`。
 */
class JsonSchemaBuilder {

    private val properties = JsonObject()
    private val required = mutableListOf<String>()

    fun string(
        name: String,
        description: String,
        required: Boolean = false,
        enumValues: List<String>? = null,
        default: String? = null,
    ) {
        val prop = JsonObject().apply {
            addProperty("type", "string")
            addProperty("description", description)
            if (enumValues != null) {
                val arr = JsonArray()
                enumValues.forEach { arr.add(it) }
                add("enum", arr)
            }
            if (default != null) addProperty("default", default)
        }
        properties.add(name, prop)
        if (required) this.required.add(name)
    }

    fun integer(
        name: String,
        description: String,
        required: Boolean = false,
        minimum: Int? = null,
        maximum: Int? = null,
        default: Int? = null,
    ) {
        val prop = JsonObject().apply {
            addProperty("type", "integer")
            addProperty("description", description)
            if (minimum != null) addProperty("minimum", minimum)
            if (maximum != null) addProperty("maximum", maximum)
            if (default != null) addProperty("default", default)
        }
        properties.add(name, prop)
        if (required) this.required.add(name)
    }

    fun number(
        name: String,
        description: String,
        required: Boolean = false,
        minimum: Double? = null,
        maximum: Double? = null,
        default: Double? = null,
    ) {
        val prop = JsonObject().apply {
            addProperty("type", "number")
            addProperty("description", description)
            if (minimum != null) addProperty("minimum", minimum)
            if (maximum != null) addProperty("maximum", maximum)
            if (default != null) addProperty("default", default)
        }
        properties.add(name, prop)
        if (required) this.required.add(name)
    }

    fun boolean(
        name: String,
        description: String,
        required: Boolean = false,
        default: Boolean? = null,
    ) {
        val prop = JsonObject().apply {
            addProperty("type", "boolean")
            addProperty("description", description)
            if (default != null) addProperty("default", default)
        }
        properties.add(name, prop)
        if (required) this.required.add(name)
    }

    fun stringArray(
        name: String,
        description: String,
        required: Boolean = false,
    ) {
        val prop = JsonObject().apply {
            addProperty("type", "array")
            addProperty("description", description)
            add("items", JsonObject().apply { addProperty("type", "string") })
        }
        properties.add(name, prop)
        if (required) this.required.add(name)
    }

    fun any(
        name: String,
        description: String,
        required: Boolean = false,
    ) {
        val prop = JsonObject().apply {
            addProperty("description", description)
        }
        properties.add(name, prop)
        if (required) this.required.add(name)
    }

    fun build(): JsonObject = JsonObject().apply {
        addProperty("type", "object")
        add("properties", properties)
        if (required.isNotEmpty()) {
            val req = JsonArray()
            required.forEach { req.add(JsonPrimitive(it)) }
            add("required", req)
        }
        addProperty("additionalProperties", false)
    }

}

fun mcpSchema(block: JsonSchemaBuilder.() -> Unit = {}): JsonObject {
    return JsonSchemaBuilder().apply(block).build()
}

/**
 * JsonObject 参数读取扩展函数。
 */
fun JsonObject.optString(key: String, default: String? = null): String? {
    val el = get(key) ?: return default
    if (el.isJsonNull) return default
    return if (el.isJsonPrimitive) el.asString else default
}

fun JsonObject.reqString(key: String): String {
    return optString(key)?.takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException("Missing required string parameter: '$key'")
}

fun JsonObject.optInt(key: String, default: Int): Int {
    val el = get(key) ?: return default
    if (el.isJsonNull || !el.isJsonPrimitive) return default
    return try {
        el.asInt
    } catch (_: Exception) {
        default
    }
}

fun JsonObject.optIntOrNull(key: String): Int? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    return try {
        el.asInt
    } catch (_: Exception) {
        null
    }
}

fun JsonObject.optDouble(key: String, default: Double): Double {
    val el = get(key) ?: return default
    if (el.isJsonNull || !el.isJsonPrimitive) return default
    return try {
        el.asDouble
    } catch (_: Exception) {
        default
    }
}

fun JsonObject.optDoubleOrNull(key: String): Double? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    return try {
        el.asDouble
    } catch (_: Exception) {
        null
    }
}

fun JsonObject.optBoolean(key: String, default: Boolean): Boolean {
    val el = get(key) ?: return default
    if (el.isJsonNull || !el.isJsonPrimitive) return default
    return try {
        el.asBoolean
    } catch (_: Exception) {
        default
    }
}

fun JsonObject.optBooleanOrNull(key: String): Boolean? {
    val el = get(key) ?: return null
    if (el.isJsonNull || !el.isJsonPrimitive) return null
    return try {
        el.asBoolean
    } catch (_: Exception) {
        null
    }
}

fun JsonObject.optStringList(key: String): List<String>? {
    val el = get(key) ?: return null
    if (!el.isJsonArray) return null
    val list = ArrayList<String>()
    for (item in el.asJsonArray) {
        if (item != null && item.isJsonPrimitive) {
            list.add(item.asString)
        }
    }
    return list
}

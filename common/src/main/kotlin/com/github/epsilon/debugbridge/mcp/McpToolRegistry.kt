package com.github.epsilon.debugbridge.mcp

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import java.util.Collections
import java.util.LinkedHashMap

object McpJson {
    val compact: Gson = GsonBuilder().disableHtmlEscaping().serializeSpecialFloatingPointValues().create()
    val pretty: Gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeSpecialFloatingPointValues().create()
}

/**
 * MCP 工具与只读资源注册表。
 */
class McpToolRegistry {

    private val tools = Collections.synchronizedMap(LinkedHashMap<String, McpToolDefinition>())
    private val resources = Collections.synchronizedMap(LinkedHashMap<String, McpResourceDefinition>())

    fun registerTool(
        name: String,
        description: String,
        inputSchema: JsonObject = mcpSchema(),
        handler: (JsonObject) -> McpToolResult,
    ) {
        tools[name] = McpToolDefinition(name, description, inputSchema, handler)
    }

    fun registerResource(
        uri: String,
        name: String,
        description: String,
        mimeType: String = "application/json",
        reader: () -> String,
    ) {
        resources[uri] = McpResourceDefinition(uri, name, description, mimeType, reader)
    }

    fun getTool(name: String): McpToolDefinition? = tools[name]

    fun listTools(): List<McpToolDefinition> = synchronized(tools) { tools.values.toList() }

    fun getResource(uri: String): McpResourceDefinition? = resources[uri]

    fun listResources(): List<McpResourceDefinition> = synchronized(resources) { resources.values.toList() }

    fun toolCount(): Int = tools.size

    fun clear() {
        tools.clear()
        resources.clear()
    }

}

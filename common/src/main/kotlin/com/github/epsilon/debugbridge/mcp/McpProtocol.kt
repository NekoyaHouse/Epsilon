package com.github.epsilon.debugbridge.mcp

import com.google.gson.*

/**
 * MCP (Model Context Protocol) JSON-RPC 2.0 协议处理器。
 *
 * 兼容 2025-06-18 / 2025-03-26 (Streamable HTTP) 与 2024-11-05 (HTTP + SSE) 协议版本。
 */
class McpProtocol(
    private val registry: McpToolRegistry,
    private val serverName: String = "epsilon-debug-bridge",
    private val serverVersion: String = "1.0.0",
) {

    companion object {
        val SUPPORTED_PROTOCOL_VERSIONS: List<String> = listOf(
            "2025-06-18",
            "2025-03-26",
            "2024-11-05",
        )
        const val LATEST_PROTOCOL_VERSION: String = "2025-06-18"

        const val ERROR_PARSE: Int = -32700
        const val ERROR_INVALID_REQUEST: Int = -32600
        const val ERROR_METHOD_NOT_FOUND: Int = -32601
        const val ERROR_INVALID_PARAMS: Int = -32602
        const val ERROR_INTERNAL: Int = -32603
    }

    /**
     * 处理单条或批量 JSON-RPC 请求字符串。
     *
     * @return 若请求全部为 notification 则返回 null（对应 HTTP 202 Accepted），否则返回 JSON 响应文本。
     */
    fun handleRawMessage(rawBody: String): String? {
        val parsed: JsonElement = try {
            JsonParser.parseString(rawBody)
        } catch (e: Exception) {
            return McpJson.compact.toJson(errorResponse(JsonNull.INSTANCE, ERROR_PARSE, "Invalid JSON: ${e.message}"))
        }

        if (parsed.isJsonArray) {
            val batch = parsed.asJsonArray
            if (batch.isEmpty) {
                return McpJson.compact.toJson(
                    errorResponse(JsonNull.INSTANCE, ERROR_INVALID_REQUEST, "Empty JSON-RPC batch")
                )
            }
            val responses = JsonArray()
            for (item in batch) {
                if (!item.isJsonObject) {
                    responses.add(
                        errorResponse(
                            JsonNull.INSTANCE,
                            ERROR_INVALID_REQUEST,
                            "Batch item must be a JSON object"
                        )
                    )
                    continue
                }
                val resp = handleRequestObject(item.asJsonObject)
                if (resp != null) {
                    responses.add(resp)
                }
            }
            return if (responses.isEmpty) null else McpJson.compact.toJson(responses)
        }

        if (!parsed.isJsonObject) {
            return McpJson.compact.toJson(
                errorResponse(JsonNull.INSTANCE, ERROR_INVALID_REQUEST, "JSON-RPC payload must be an object or array")
            )
        }

        val response = handleRequestObject(parsed.asJsonObject) ?: return null
        return McpJson.compact.toJson(response)
    }

    fun handleRequestObject(request: JsonObject): JsonObject? {
        val hasId = request.has("id") && !request.get("id").isJsonNull
        val id: JsonElement = if (hasId) request.get("id") else JsonNull.INSTANCE

        val jsonrpc = request.optString("jsonrpc")
        if (jsonrpc != "2.0") {
            return if (hasId) errorResponse(
                id,
                ERROR_INVALID_REQUEST,
                "Unsupported jsonrpc version: $jsonrpc"
            ) else null
        }

        val method = request.optString("method")
        if (method.isNullOrBlank()) {
            return if (hasId) errorResponse(id, ERROR_INVALID_REQUEST, "Missing method") else null
        }

        val paramsElement = request.get("params")
        val params =
            if (paramsElement != null && paramsElement.isJsonObject) paramsElement.asJsonObject else JsonObject()

        // Notification (no id) -> execute silently and return null
        if (!hasId) {
            handleNotification(method, params)
            return null
        }

        return try {
            val result = when (method) {
                "initialize" -> handleInitialize(params)
                "ping" -> JsonObject()
                "tools/list" -> handleToolsList()
                "tools/call" -> handleToolsCall(params)
                "resources/list" -> handleResourcesList()
                "resources/read" -> handleResourcesRead(params)
                "prompts/list" -> JsonObject().apply { add("prompts", JsonArray()) }
                "logging/setLevel" -> JsonObject()
                else -> return errorResponse(id, ERROR_METHOD_NOT_FOUND, "Method not found: $method")
            }
            successResponse(id, result)
        } catch (e: IllegalArgumentException) {
            errorResponse(id, ERROR_INVALID_PARAMS, e.message ?: "Invalid params")
        } catch (e: Throwable) {
            errorResponse(id, ERROR_INTERNAL, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun handleNotification(method: String, @Suppress("UNUSED_PARAMETER") params: JsonObject) {
        when (method) {
            "notifications/initialized",
            "notifications/cancelled",
            "notifications/roots/list_changed" -> Unit
        }
    }

    private fun handleInitialize(params: JsonObject): JsonObject {
        val requestedVersion = params.optString("protocolVersion")
        val negotiatedVersion = if (requestedVersion != null && requestedVersion in SUPPORTED_PROTOCOL_VERSIONS) {
            requestedVersion
        } else {
            LATEST_PROTOCOL_VERSION
        }

        return JsonObject().apply {
            addProperty("protocolVersion", negotiatedVersion)
            add("capabilities", JsonObject().apply {
                add("tools", JsonObject().apply {
                    addProperty("listChanged", false)
                })
                add("resources", JsonObject().apply {
                    addProperty("subscribe", false)
                    addProperty("listChanged", false)
                })
            })
            add("serverInfo", JsonObject().apply {
                addProperty("name", serverName)
                addProperty("version", serverVersion)
            })
            addProperty(
                "instructions",
                "Epsilon Minecraft DebugBridge MCP server. Use tools to inspect game state, capture screenshots, click/type/move in GUI or world, toggle modules/settings, and control the local GameRecorder for AI training datasets."
            )
        }
    }

    private fun handleToolsList(): JsonObject {
        val toolsArray = JsonArray()
        for (tool in registry.listTools()) {
            toolsArray.add(tool.toDescriptorJson())
        }
        return JsonObject().apply {
            add("tools", toolsArray)
        }
    }

    private fun handleToolsCall(params: JsonObject): JsonObject {
        val toolName = params.reqString("name")
        val tool = registry.getTool(toolName)
            ?: throw IllegalArgumentException("Unknown tool: '$toolName'")

        val argsElement = params.get("arguments")
        val arguments = when {
            argsElement == null || argsElement.isJsonNull -> JsonObject()
            argsElement.isJsonObject -> argsElement.asJsonObject
            else -> throw IllegalArgumentException("Tool 'arguments' must be a JSON object")
        }

        val result = try {
            tool.handler(arguments)
        } catch (e: IllegalArgumentException) {
            McpToolResult.error("Invalid arguments for '$toolName': ${e.message}")
        } catch (e: Throwable) {
            McpToolResult.error("Tool '$toolName' failed: ${e.message ?: e.javaClass.simpleName}")
        }
        return result.toJson()
    }

    private fun handleResourcesList(): JsonObject {
        val array = JsonArray()
        for (resource in registry.listResources()) {
            array.add(resource.toDescriptorJson())
        }
        return JsonObject().apply {
            add("resources", array)
        }
    }

    private fun handleResourcesRead(params: JsonObject): JsonObject {
        val uri = params.reqString("uri")
        val resource = registry.getResource(uri)
            ?: throw IllegalArgumentException("Unknown resource URI: '$uri'")
        val text = resource.reader()
        val contents = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("uri", resource.uri)
                addProperty("mimeType", resource.mimeType)
                addProperty("text", text)
            })
        }
        return JsonObject().apply {
            add("contents", contents)
        }
    }

    private fun successResponse(id: JsonElement, result: JsonElement): JsonObject = JsonObject().apply {
        addProperty("jsonrpc", "2.0")
        add("id", id)
        add("result", result)
    }

    private fun errorResponse(id: JsonElement, code: Int, message: String): JsonObject = JsonObject().apply {
        addProperty("jsonrpc", "2.0")
        add("id", id)
        add("error", JsonObject().apply {
            addProperty("code", code)
            addProperty("message", message)
        })
    }

}

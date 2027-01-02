package com.github.epsilon.debugbridge.mcp

import com.github.epsilon.Constants
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 零外部依赖的纯标准库 HTTP/1.1 MCP 服务器（仅依赖 `java.base`）。
 *
 * 同时支持两种标准 MCP HTTP 传输协议，开箱适配各类 Agent 客户端：
 * 1. Streamable HTTP (`2025-03-26` / `2025-06-18`)：`POST /mcp`、`GET /mcp`、`DELETE /mcp`（同时兼容 `POST /`）
 * 2. HTTP + SSE (`2024-11-05`)：`GET /sse` + `POST /messages?sessionId=<id>`
 * 3. 健康检查：`GET /health`
 */
class McpHttpServer(
    private val protocol: McpProtocol,
    private val healthProvider: () -> JsonObject,
) {

    companion object {
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_BODY_BYTES = 16 * 1024 * 1024
        private const val SSE_HEARTBEAT_SECONDS = 15L
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    private class SseSession(
        val id: String,
        val socket: Socket,
        val queue: LinkedBlockingQueue<String> = LinkedBlockingQueue(),
        val open: AtomicBoolean = AtomicBoolean(true),
    )

    private val running = AtomicBoolean(false)
    private val sseSessions = ConcurrentHashMap<String, SseSession>()
    private val streamableSessions = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    @Volatile
    private var workerPool: ExecutorService? = null

    @Volatile
    var boundHost: String = ""
        private set

    @Volatile
    var boundPort: Int = -1
        private set

    val isRunning: Boolean
        get() = running.get()

    @Synchronized
    fun start(host: String, port: Int) {
        if (running.get()) {
            stop()
        }

        val bindAddress = InetAddress.getByName(host)
        val socket = ServerSocket(port, 64, bindAddress)
        socket.reuseAddress = true

        val pool = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "Epsilon-MCP-Worker").apply { isDaemon = true }
        }

        serverSocket = socket
        workerPool = pool
        boundHost = host
        boundPort = socket.localPort
        running.set(true)

        val thread = Thread({ acceptLoop(socket, pool) }, "Epsilon-MCP-Accept-$boundPort").apply {
            isDaemon = true
        }
        acceptThread = thread
        thread.start()
        Constants.LOGGER.info("DebugBridge MCP server listening on http://{}:{}/mcp (SSE: /sse)", boundHost, boundPort)
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) {
            return
        }

        val previousPort = boundPort
        sseSessions.values.forEach { session ->
            session.open.set(false)
            try {
                session.socket.close()
            } catch (_: Exception) {
            }
        }
        sseSessions.clear()
        streamableSessions.clear()

        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null

        workerPool?.shutdownNow()
        workerPool = null
        acceptThread = null
        boundPort = -1
        boundHost = ""

        if (previousPort > 0) {
            Constants.LOGGER.info("DebugBridge MCP server stopped (port {}).", previousPort)
        }
    }

    private fun acceptLoop(socket: ServerSocket, pool: ExecutorService) {
        while (running.get() && !socket.isClosed) {
            try {
                val client = socket.accept()
                client.tcpNoDelay = true
                pool.execute { handleConnection(client) }
            } catch (_: SocketException) {
                if (!running.get()) break
            } catch (e: IOException) {
                if (running.get()) {
                    Constants.LOGGER.warn("DebugBridge MCP accept error", e)
                }
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        try {
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val request = readHttpRequest(input) ?: return

            if (request.method == "OPTIONS") {
                writeResponse(output, 204, "No Content", emptyMap(), ByteArray(0))
                return
            }

            when {
                request.path == "/health" && request.method == "GET" -> {
                    val payload = healthProvider().apply {
                        addProperty("running", isRunning)
                        addProperty("host", boundHost)
                        addProperty("port", boundPort)
                        addProperty("mcpEndpoint", "http://$boundHost:$boundPort/mcp")
                        addProperty("sseEndpoint", "http://$boundHost:$boundPort/sse")
                        val versions = JsonArray()
                        McpProtocol.SUPPORTED_PROTOCOL_VERSIONS.forEach { versions.add(it) }
                        add("protocolVersions", versions)
                    }
                    writeJsonResponse(output, 200, "OK", McpJson.compact.toJson(payload))
                }

                (request.path == "/mcp" || request.path == "/") && request.method == "POST" -> {
                    handleStreamablePost(request, output)
                }

                request.path == "/mcp" && request.method == "DELETE" -> {
                    request.headers["mcp-session-id"]?.let { streamableSessions.remove(it) }
                    writeResponse(output, 204, "No Content", emptyMap(), ByteArray(0))
                }

                request.path == "/mcp" && request.method == "GET" -> {
                    handleSseStream(socket, output, emitLegacyEndpoint = false)
                }

                request.path == "/sse" && request.method == "GET" -> {
                    handleSseStream(socket, output, emitLegacyEndpoint = true)
                }

                request.path == "/messages" && request.method == "POST" -> {
                    handleLegacyMessagesPost(request, output)
                }

                else -> {
                    val err = JsonObject().apply {
                        addProperty("error", "Not Found")
                        addProperty("path", request.path)
                        addProperty("hint", "Use POST /mcp (Streamable HTTP), GET /sse (Legacy SSE), or GET /health")
                    }
                    writeJsonResponse(output, 404, "Not Found", McpJson.compact.toJson(err))
                }
            }
        } catch (_: EOFException) {
            // Client closed connection cleanly
        } catch (e: IOException) {
            if (running.get()) {
                Constants.LOGGER.debug("DebugBridge MCP connection closed: {}", e.message)
            }
        } catch (e: Throwable) {
            Constants.LOGGER.warn("DebugBridge MCP request handler error", e)
            try {
                val err = JsonObject().apply { addProperty("error", e.message ?: "Internal Server Error") }
                writeJsonResponse(socket.getOutputStream(), 500, "Internal Server Error", McpJson.compact.toJson(err))
            } catch (_: Exception) {
            }
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun handleStreamablePost(request: HttpRequest, output: OutputStream) {
        val sessionId = request.headers["mcp-session-id"]?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString().also { streamableSessions.add(it) }
        streamableSessions.add(sessionId)

        val rawBody = String(request.body, StandardCharsets.UTF_8).trim()
        if (rawBody.isEmpty()) {
            writeResponse(output, 400, "Bad Request", mapOf("Mcp-Session-Id" to sessionId), "Empty request body".toByteArray(StandardCharsets.UTF_8))
            return
        }

        val responseJson = protocol.handleRawMessage(rawBody)
        val extraHeaders = mapOf("Mcp-Session-Id" to sessionId)
        if (responseJson == null) {
            writeResponse(output, 202, "Accepted", extraHeaders, ByteArray(0))
        } else {
            writeJsonResponse(output, 200, "OK", responseJson, extraHeaders)
        }
    }

    private fun handleLegacyMessagesPost(request: HttpRequest, output: OutputStream) {
        val sessionId = request.query["sessionId"] ?: request.headers["mcp-session-id"]
        val rawBody = String(request.body, StandardCharsets.UTF_8).trim()
        if (rawBody.isEmpty()) {
            writeResponse(output, 400, "Bad Request", emptyMap(), "Empty request body".toByteArray(StandardCharsets.UTF_8))
            return
        }

        val responseJson = protocol.handleRawMessage(rawBody)
        val session = sessionId?.let { sseSessions[it] }
        if (session != null && session.open.get()) {
            if (responseJson != null) {
                session.queue.offer(formatSseEvent("message", responseJson))
            }
            writeResponse(output, 202, "Accepted", emptyMap(), "Accepted".toByteArray(StandardCharsets.UTF_8))
        } else if (responseJson == null) {
            writeResponse(output, 202, "Accepted", emptyMap(), ByteArray(0))
        } else {
            writeJsonResponse(output, 200, "OK", responseJson)
        }
    }

    private fun handleSseStream(socket: Socket, output: OutputStream, emitLegacyEndpoint: Boolean) {
        socket.soTimeout = 0
        val sessionId = UUID.randomUUID().toString()
        val session = SseSession(sessionId, socket)
        sseSessions[sessionId] = session

        try {
            val header = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: text/event-stream; charset=utf-8\r\n")
                append("Cache-Control: no-cache, no-transform\r\n")
                append("Connection: keep-alive\r\n")
                append("Mcp-Session-Id: ").append(sessionId).append("\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("\r\n")
            }
            output.write(header.toByteArray(StandardCharsets.UTF_8))
            if (emitLegacyEndpoint) {
                output.write(formatSseEvent("endpoint", "/messages?sessionId=$sessionId").toByteArray(StandardCharsets.UTF_8))
            } else {
                output.write(": connected $sessionId\n\n".toByteArray(StandardCharsets.UTF_8))
            }
            output.flush()

            while (running.get() && session.open.get() && !socket.isClosed) {
                val next = session.queue.poll(SSE_HEARTBEAT_SECONDS, TimeUnit.SECONDS)
                if (next != null) {
                    output.write(next.toByteArray(StandardCharsets.UTF_8))
                } else {
                    output.write(": ping\n\n".toByteArray(StandardCharsets.UTF_8))
                }
                output.flush()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: IOException) {
            // SSE client disconnected
        } finally {
            session.open.set(false)
            sseSessions.remove(sessionId)
        }
    }

    private fun formatSseEvent(event: String, data: String): String {
        val sb = StringBuilder()
        sb.append("event: ").append(event).append('\n')
        for (line in data.split('\n')) {
            sb.append("data: ").append(line.trimEnd('\r')).append('\n')
        }
        sb.append('\n')
        return sb.toString()
    }

    private fun readHttpRequest(input: BufferedInputStream): HttpRequest? {
        val headerBytes = readUntilHeaderEnd(input) ?: return null
        val headerText = String(headerBytes, StandardCharsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        if (lines.isEmpty() || lines[0].isBlank()) return null

        val requestLineParts = lines[0].split(' ')
        if (requestLineParts.size < 2) return null

        val method = requestLineParts[0].uppercase()
        val rawTarget = requestLineParts[1]
        val queryIdx = rawTarget.indexOf('?')
        val path = if (queryIdx >= 0) rawTarget.substring(0, queryIdx) else rawTarget
        val query = if (queryIdx >= 0) parseQuery(rawTarget.substring(queryIdx + 1)) else emptyMap()

        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[key] = value
            }
        }

        val transferEncoding = headers["transfer-encoding"]?.lowercase()
        val body = when {
            transferEncoding != null && transferEncoding.contains("chunked") -> readChunkedBody(input)
            headers.containsKey("content-length") -> {
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                if (length < 0 || length > MAX_BODY_BYTES) {
                    throw IOException("Content-Length out of bounds: $length")
                }
                readExactBytes(input, length)
            }
            else -> ByteArray(0)
        }

        return HttpRequest(method, path, query, headers, body)
    }

    private fun readUntilHeaderEnd(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream(512)
        var state = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else throw EOFException("Incomplete HTTP headers")
            }
            out.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) {
                return out.toByteArray()
            }
        }
        throw IOException("HTTP headers exceeded $MAX_HEADER_BYTES bytes")
    }

    private fun readExactBytes(input: InputStream, length: Int): ByteArray {
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read == -1) throw EOFException("Unexpected EOF while reading HTTP body")
            offset += read
        }
        return buffer
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input).trim()
            val semi = sizeLine.indexOf(';')
            val hexPart = if (semi >= 0) sizeLine.substring(0, semi).trim() else sizeLine
            val chunkSize = hexPart.toIntOrNull(16) ?: throw IOException("Invalid chunk size: $sizeLine")
            if (chunkSize == 0) {
                // consume trailing CRLF / trailers
                while (readLine(input).isNotEmpty()) {
                    // skip trailers
                }
                break
            }
            if (out.size() + chunkSize > MAX_BODY_BYTES) {
                throw IOException("Chunked body exceeded $MAX_BODY_BYTES bytes")
            }
            out.write(readExactBytes(input, chunkSize))
            // consume CRLF after chunk
            readLine(input)
        }
        return out.toByteArray()
    }

    private fun readLine(input: InputStream): String {
        val out = ByteArrayOutputStream(64)
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) throw EOFException("Unexpected EOF reading chunked line")
            if (prev == '\r'.code && b == '\n'.code) {
                val bytes = out.toByteArray()
                return String(bytes, 0, maxOf(0, bytes.size - 1), StandardCharsets.ISO_8859_1)
            }
            out.write(b)
            prev = b
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = URLDecoder.decode(if (eq >= 0) pair.substring(0, eq) else pair, StandardCharsets.UTF_8)
            val value = if (eq >= 0) URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8) else ""
            result[key] = value
        }
        return result
    }

    private fun writeJsonResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        json: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val body = json.toByteArray(StandardCharsets.UTF_8)
        val headers = LinkedHashMap<String, String>().apply {
            put("Content-Type", "application/json; charset=utf-8")
            putAll(extraHeaders)
        }
        writeResponse(output, status, reason, headers, body)
    }

    private fun writeResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        headers: Map<String, String>,
        body: ByteArray,
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
        sb.append("Content-Length: ").append(body.size).append("\r\n")
        sb.append("Connection: close\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n")
        sb.append("Access-Control-Allow-Headers: Content-Type, Accept, Mcp-Session-Id, MCP-Protocol-Version\r\n")
        sb.append("Access-Control-Expose-Headers: Mcp-Session-Id\r\n")
        for ((k, v) in headers) {
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
        if (body.isNotEmpty()) {
            output.write(body)
        }
        output.flush()
    }

}

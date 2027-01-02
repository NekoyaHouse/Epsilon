package com.github.epsilon.accounts

import com.github.epsilon.Constants
import com.github.epsilon.kernel.network.Http
import com.google.gson.annotations.SerializedName
import com.mojang.blaze3d.Blaze3D
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

object MicrosoftLogin {

    data class LoginData(
        val mcToken: String? = null,
        val newRefreshToken: String? = null,
        val uuid: String? = null,
        val username: String? = null,
    ) {
        fun isGood(): Boolean =
            !mcToken.isNullOrBlank() && !uuid.isNullOrBlank() && !username.isNullOrBlank()
    }

    private const val CLIENT_ID = "c36a9fb6-4f2a-41ff-90bd-ae7cc92031eb"
    private const val PORT = 9675
    private const val REDIRECT_URI = "http://127.0.0.1:$PORT"

    private val serverLock = Any()

    @Volatile
    private var server: HttpServer? = null

    @Volatile
    private var callback: ((String?) -> Unit)? = null

    fun getRefreshToken(onToken: (String?) -> Unit): String {
        synchronized(serverLock) {
            callback = onToken
            startServerLocked()
        }
        val url = "https://login.live.com/oauth20_authorize.srf?client_id=$CLIENT_ID" +
                "&response_type=code&redirect_uri=$REDIRECT_URI" +
                "&scope=XboxLive.signin%20offline_access&prompt=select_account"
        Blaze3D.openUri(URI.create(url))
        return url
    }

    fun login(refreshToken: String): LoginData {
        // 1. Refresh Microsoft OAuth access token
        val tokenRes = Http.post("https://login.live.com/oauth20_token.srf")
            .bodyForm(
                formParams(
                    "client_id" to CLIENT_ID,
                    "refresh_token" to refreshToken,
                    "grant_type" to "refresh_token",
                    "redirect_uri" to REDIRECT_URI,
                )
            )
            .sendJson<AuthTokenResponse>(AuthTokenResponse::class.java)
            ?: return LoginData()

        val accessToken = tokenRes.accessToken?.takeIf { it.isNotBlank() } ?: return LoginData()
        val currentRefreshToken = tokenRes.refreshToken?.takeIf { it.isNotBlank() } ?: refreshToken

        // 2. Xbox Live authentication
        val xblRes = Http.post("https://user.auth.xboxlive.com/user/authenticate")
            .bodyJson(
                XblAuthRequest(
                    properties = XblAuthProperties(
                        authMethod = "RPS",
                        siteName = "user.auth.xboxlive.com",
                        rpsTicket = "d=$accessToken",
                    ),
                    relyingParty = "http://auth.xboxlive.com",
                    tokenType = "JWT",
                )
            )
            .sendJson<XblXstsResponse>(XblXstsResponse::class.java)
            ?: return LoginData()

        val xblToken = xblRes.token?.takeIf { it.isNotBlank() } ?: return LoginData()
        val userHash = xblRes.displayClaims?.xui?.firstOrNull()?.uhs?.takeIf { it.isNotBlank() }
            ?: return LoginData()

        // 3. XSTS authorization
        val xstsRes = Http.post("https://xsts.auth.xboxlive.com/xsts/authorize")
            .bodyJson(
                XstsAuthRequest(
                    properties = XstsAuthProperties(
                        sandboxId = "RETAIL",
                        userTokens = listOf(xblToken),
                    ),
                    relyingParty = "rp://api.minecraftservices.com/",
                    tokenType = "JWT",
                )
            )
            .sendJson<XblXstsResponse>(XblXstsResponse::class.java)
            ?: return LoginData()

        val xstsToken = xstsRes.token?.takeIf { it.isNotBlank() } ?: return LoginData()

        // 4. Minecraft services login
        val mcRes = Http.post("https://api.minecraftservices.com/authentication/login_with_xbox")
            .bodyJson(McLoginRequest("XBL3.0 x=$userHash;$xstsToken"))
            .sendJson<McResponse>(McResponse::class.java)
            ?: return LoginData()

        val mcToken = mcRes.accessToken?.takeIf { it.isNotBlank() } ?: return LoginData()

        // 5. Verify game ownership
        val ownership = Http.get("https://api.minecraftservices.com/entitlements/mcstore")
            .bearer(mcToken)
            .sendJson<GameOwnershipResponse>(GameOwnershipResponse::class.java)
        if (ownership == null || !ownership.hasGameOwnership()) return LoginData()

        // 6. Fetch Minecraft profile
        val profile = MicrosoftProfileApi.fetchProfile(mcToken)
        if (profile !is ProfileApiResult.Success) return LoginData()
        val id = profile.value.id?.takeIf { it.isNotBlank() } ?: return LoginData()
        val name = profile.value.name?.takeIf { it.isNotBlank() } ?: return LoginData()

        return LoginData(mcToken, currentRefreshToken, id, name)
    }

    private fun startServerLocked() {
        if (server != null) return

        try {
            val newServer = HttpServer.create(InetSocketAddress("127.0.0.1", PORT), 0)
            newServer.createContext("/") { exchange -> handleRequest(exchange) }
            newServer.executor = Executors.newVirtualThreadPerTaskExecutor()
            newServer.start()
            server = newServer
        } catch (e: IOException) {
            Constants.LOGGER.error("Error starting Microsoft login server", e)
            stopServerLocked()
        }
    }

    fun stopServer() {
        synchronized(serverLock) {
            stopServerLocked()
        }
    }

    private fun stopServerLocked() {
        val currentServer = server
        server = null
        callback = null
        currentServer?.stop(0)
    }

    private fun consumeCallback(token: String?) {
        val current = synchronized(serverLock) {
            val handler = callback
            callback = null
            handler
        }
        current?.invoke(token)
    }

    private fun handleRequest(req: HttpExchange) {
        val path = req.requestURI.path
        if (req.requestMethod != "GET" || (path != "/" && path.isNotEmpty())) {
            writeText(req, 404, "Not found.")
            return
        }

        val params = parseQuery(req.requestURI.rawQuery)
        val code = params["code"]
        if (!code.isNullOrBlank()) {
            writeText(req, 200, "You may now close this page.")
            stopServerKeepingCallback()
            handleCode(code)
            return
        }

        writeText(req, 400, "Cannot authenticate.")
        consumeCallback(null)
        stopServer()
    }

    private fun stopServerKeepingCallback() {
        synchronized(serverLock) {
            val currentServer = server
            server = null
            currentServer?.stop(0)
        }
    }

    private fun handleCode(code: String) {
        val res = Http.post("https://login.live.com/oauth20_token.srf")
            .bodyForm(
                formParams(
                    "client_id" to CLIENT_ID,
                    "code" to code,
                    "grant_type" to "authorization_code",
                    "redirect_uri" to REDIRECT_URI,
                )
            )
            .sendJson<AuthTokenResponse>(AuthTokenResponse::class.java)
        consumeCallback(res?.refreshToken)
    }

    private fun writeText(req: HttpExchange, status: Int, text: String) {
        val responseBody = text.toByteArray(StandardCharsets.UTF_8)
        try {
            req.responseHeaders.set("Content-Type", "text/plain; charset=UTF-8")
            req.sendResponseHeaders(status, responseBody.size.toLong())
            req.responseBody.use { out -> out.write(responseBody) }
        } catch (_: IOException) {
        }
    }

    internal fun formParams(vararg entries: Pair<String, String>): String =
        entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, StandardCharsets.UTF_8)}=${URLEncoder.encode(value, StandardCharsets.UTF_8)}"
        }

    internal fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (part in rawQuery.split('&', ';')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            val rawName = if (eq >= 0) part.substring(0, eq) else part
            if (rawName.isEmpty()) continue
            val rawValue = if (eq >= 0) part.substring(eq + 1) else ""
            val name = runCatching { URLDecoder.decode(rawName, StandardCharsets.UTF_8) }.getOrDefault(rawName)
            val value = runCatching { URLDecoder.decode(rawValue, StandardCharsets.UTF_8) }.getOrDefault(rawValue)
            result.putIfAbsent(name, value)
        }
        return result
    }

    private data class XblAuthProperties(
        @field:SerializedName("AuthMethod") val authMethod: String,
        @field:SerializedName("SiteName") val siteName: String,
        @field:SerializedName("RpsTicket") val rpsTicket: String,
    )

    private data class XblAuthRequest(
        @field:SerializedName("Properties") val properties: XblAuthProperties,
        @field:SerializedName("RelyingParty") val relyingParty: String,
        @field:SerializedName("TokenType") val tokenType: String,
    )

    private data class XstsAuthProperties(
        @field:SerializedName("SandboxId") val sandboxId: String,
        @field:SerializedName("UserTokens") val userTokens: List<String>,
    )

    private data class XstsAuthRequest(
        @field:SerializedName("Properties") val properties: XstsAuthProperties,
        @field:SerializedName("RelyingParty") val relyingParty: String,
        @field:SerializedName("TokenType") val tokenType: String,
    )

    private data class McLoginRequest(
        @field:SerializedName("identityToken") val identityToken: String,
    )

    private class AuthTokenResponse {
        @field:SerializedName("access_token")
        var accessToken: String? = null

        @field:SerializedName("refresh_token")
        var refreshToken: String? = null
    }

    private class XblXstsResponse {
        @field:SerializedName("Token")
        var token: String? = null

        @field:SerializedName("DisplayClaims")
        var displayClaims: DisplayClaims? = null

        class DisplayClaims {
            @field:SerializedName("xui")
            var xui: Array<Claim?>? = null

            class Claim {
                @field:SerializedName("uhs")
                var uhs: String? = null
            }
        }
    }

    private class McResponse {
        @field:SerializedName("access_token")
        var accessToken: String? = null
    }

    private class GameOwnershipResponse {
        @field:SerializedName("items")
        var items: Array<Item?>? = null

        class Item {
            @field:SerializedName("name")
            var name: String? = null
        }

        fun hasGameOwnership(): Boolean {
            var hasProduct = false
            var hasGame = false
            for (item in items ?: return false) {
                when (item?.name) {
                    "product_minecraft" -> hasProduct = true
                    "game_minecraft" -> hasGame = true
                }
            }
            return hasProduct && hasGame
        }
    }

}

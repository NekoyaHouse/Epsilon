package com.github.epsilon.accounts.types

import com.github.epsilon.Constants
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
import com.github.epsilon.accounts.TokenAccount
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.network.Http
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import com.mojang.authlib.Environment
import com.mojang.authlib.services.MinecraftServicesDiscoveryService
import com.mojang.util.UndashedUuid
import net.minecraft.SharedConstants
import net.minecraft.client.User
import java.util.*

class TheAlteningAccount(token: String) : Account(AccountType.TheAltening, token), TokenAccount {

    @Volatile
    private var accessToken: String? = null

    override fun fetchInfo(): Boolean {
        try {
            val res = authenticate()
            val selectedProfile = res?.selectedProfile
            val profileId = selectedProfile?.id?.takeIf { it.isNotBlank() }
            val profileName = selectedProfile?.name?.takeIf { it.isNotBlank() }
            val currentAccessToken = res?.accessToken?.takeIf { it.isNotBlank() }
            if (currentAccessToken == null || profileId == null || profileName == null) {
                Constants.LOGGER.error("Invalid TheAltening credentials.")
                return false
            }

            accessToken = currentAccessToken
            cache.username = profileName
            cache.uuid = profileId
            cache.loadHead()
            return true
        } catch (e: Exception) {
            Constants.LOGGER.error("Failed to fetch info for TheAltening account!", e)
            return false
        }
    }

    override fun login(): Boolean {
        val currentAccessToken = accessToken ?: return false
        if (cache.username.isEmpty() || cache.uuid.isEmpty()) return false

        return try {
            val profileUuid = UndashedUuid.fromStringLenient(cache.uuid)
            applySession(
                User(cache.username, profileUuid, currentAccessToken, Optional.empty(), Optional.empty()),
                SERVICE,
            )
            true
        } catch (e: Exception) {
            Constants.LOGGER.error("Failed to login with TheAltening.", e)
            false
        }
    }

    private fun authenticate(): AuthResponse? {
        return Http.post("$API_HOST/authenticate")
            .bodyJson(AuthRequest("MINECRAFT", name, "epsilon", UUID.randomUUID().toString(), true))
            .sendJson(AuthResponse::class.java)
    }

    override fun getToken(): String = name

    override fun write(obj: JsonObject) {
        super.write(obj)
        obj.addProperty("token", name)
    }

    override fun read(obj: JsonObject?): TheAlteningAccount {
        super.read(obj)
        val savedToken = obj?.get("token")?.takeIf { !it.isJsonNull }?.asString
        if (!savedToken.isNullOrEmpty()) name = savedToken
        return this
    }

    override fun equals(other: Any?): Boolean =
        other is TheAlteningAccount && other.name == name

    override fun hashCode(): Int = name.hashCode()

    private data class AuthRequest(
        @field:SerializedName("agent") val agent: String,
        @field:SerializedName("username") val username: String,
        @field:SerializedName("password") val password: String,
        @field:SerializedName("clientToken") val clientToken: String,
        @field:SerializedName("requestUser") val requestUser: Boolean,
    )

    private class AuthResponse {
        @field:SerializedName("accessToken")
        var accessToken: String? = null

        @field:SerializedName("selectedProfile")
        var selectedProfile: AuthProfile? = null
    }

    private class AuthProfile {
        @field:SerializedName("id")
        var id: String? = null

        @field:SerializedName("name")
        var name: String? = null
    }

    companion object {

        /** TheAltening 的账号接口地址，认证请求与 discovery 文档都在该主机下。 */
        private const val API_HOST = "http://authserver.thealtening.com"

        /**
         * authlib 10 的环境只保留 discovery 地址与名称。
         *
         * TheAltening 未提供公开的 discovery 文档说明，这里沿用其账号主机下的 `/discovery` 路径；
         * 若第三方服务调整接口，需要同步更新该地址。
         */
        private val ENVIRONMENT = Environment("$API_HOST/discovery", "The Altening")

        private val SERVICE: MinecraftServicesDiscoveryService by lazy {
            MinecraftServicesDiscoveryService.create(
                mc.proxy,
                true,
                ENVIRONMENT,
                SharedConstants.getCurrentVersion().id(),
            )
        }

    }

}

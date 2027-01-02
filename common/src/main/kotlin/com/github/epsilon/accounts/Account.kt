package com.github.epsilon.accounts

import com.github.epsilon.accounts.types.CrackedAccount
import com.github.epsilon.accounts.types.MicrosoftAccount
import com.github.epsilon.accounts.types.SessionAccount
import com.github.epsilon.accounts.types.TheAlteningAccount
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.google.gson.JsonObject
import com.mojang.authlib.minecraft.UserApiService
import com.mojang.authlib.services.FriendsService
import com.mojang.authlib.services.MinecraftServicesDiscoveryService
import net.minecraft.SharedConstants
import net.minecraft.client.User
import net.minecraft.client.gui.screens.social.PlayerSocialManager
import net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler
import net.minecraft.client.multiplayer.ProfileKeyPairManager
import net.minecraft.client.multiplayer.chat.report.ReportEnvironment
import net.minecraft.client.multiplayer.chat.report.ReportingContext
import net.minecraft.client.renderer.texture.SkinTextureDownloader
import net.minecraft.client.resources.SkinManager
import net.minecraft.server.Services
import net.minecraft.util.Util
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

abstract class Account(
    val type: AccountType,
    protected var name: String,
) {

    val cache: AccountCache = AccountCache()

    abstract fun fetchInfo(): Boolean

    abstract fun login(): Boolean

    open fun loadHead() {
        cache.loadHead()
    }

    val username: String
        get() = cache.username.ifEmpty { name }

    open fun write(obj: JsonObject) {
        obj.addProperty("type", type.name)
        obj.addProperty("name", name)
        val cacheObj = JsonObject()
        cache.write(cacheObj)
        obj.add("cache", cacheObj)
    }

    open fun read(obj: JsonObject?): Account {
        if (obj == null) throw IllegalArgumentException("Invalid account JSON.")
        name = obj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: ""
        val cacheObj = obj.get("cache")?.takeIf { it.isJsonObject }?.asJsonObject
        if (cacheObj != null) cache.read(cacheObj)
        return this
    }

    companion object {

        fun normalizeUuid(uuid: String): String = uuid.replace("-", "").lowercase()

        fun defaultDiscoveryService(): MinecraftServicesDiscoveryService =
            MinecraftServicesDiscoveryService.create(mc.proxy, SharedConstants.getCurrentVersion().id())

        /**
         * 统一应用登录环境与会话。
         *
         * authlib 10 用 [MinecraftServicesDiscoveryService] 取代了 `YggdrasilAuthenticationService`：
         * 会话、资料和好友服务都通过同一份 discovery 服务创建，避免重复初始化；
         * 最终对 [net.minecraft.client.Minecraft] 字段的替换统一投递到主线程，避免渲染线程竞态。
         */
        fun applySession(
            session: User,
            discoveryService: MinecraftServicesDiscoveryService = defaultDiscoveryService(),
        ) {
            val services = Services.create(discoveryService, mc.gameDirectory)
            val apiService: UserApiService = discoveryService.createUserApiService(session.accessToken)
            val friendsService: FriendsService = discoveryService.createFriendsService(session.accessToken)
            val profileKeyPairManager = ProfileKeyPairManager.create(apiService, session, mc.gameDirectory.toPath())
            val reportingContext = ReportingContext.create(ReportEnvironment.local(), apiService)

            mc.executeBlocking {
                val skinCachePath: Path = mc.skinManager.skinTextures.root
                val remoteFriendListUpdateHandler = RemoteFriendListUpdateHandler(friendsService, mc)

                mc.services = services
                mc.skinManager = SkinManager(
                    skinCachePath,
                    services,
                    SkinTextureDownloader(mc.proxy, mc.textureManager, mc),
                    mc,
                )
                mc.user = session
                mc.userApiService = apiService
                mc.playerSocialManager =
                    PlayerSocialManager(mc, apiService, friendsService, remoteFriendListUpdateHandler)
                mc.profileKeyPairManager = profileKeyPairManager
                mc.reportingContext = reportingContext
                mc.profileFuture = CompletableFuture.supplyAsync(
                    { services.sessionService().fetchProfile(session.profileId, true) },
                    Util.ioPool(),
                )
            }
        }

        fun fromJson(obj: JsonObject): Account {
            val typeName = obj.get("type")?.takeIf { !it.isJsonNull }?.asString
                ?: throw IllegalArgumentException("Missing account type in JSON.")
            val type = AccountType.valueOf(typeName)

            return when (type) {
                AccountType.Cracked -> CrackedAccount("").read(obj)
                AccountType.Microsoft -> MicrosoftAccount("").read(obj)
                AccountType.TheAltening -> TheAlteningAccount("").read(obj)
                AccountType.Session -> SessionAccount("").read(obj)
            }
        }

    }

}

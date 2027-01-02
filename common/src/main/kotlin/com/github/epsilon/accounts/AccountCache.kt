package com.github.epsilon.accounts

import com.github.epsilon.graphics.PlayerHeadTexture
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.AsyncManager
import com.github.epsilon.managers.SkinManager
import com.google.gson.JsonObject
import com.mojang.util.UndashedUuid
import net.minecraft.client.resources.DefaultPlayerSkin
import java.util.UUID

class AccountCache {

    var username: String = ""
    var uuid: String = ""

    private var headTexture: PlayerHeadTexture? = null
    private var headRevision: Int = 0

    @Volatile
    private var loadingHead: Boolean = false

    fun getHeadTexture(): PlayerHeadTexture {
        val texture = headTexture
        return texture ?: SkinManager.STEVE_HEAD
    }

    fun loadHead() {
        loadHead(null)
    }

    private var defaultSkinId: UUID? = null

    fun loadDefaultHead(uuid: UUID) {
        if (defaultSkinId == uuid && headTexture != null) return
        val head = runCatching {
            val location = DefaultPlayerSkin.get(uuid).body().texturePath()
            val bytes = mc.resourceManager.getResourceOrThrow(location).open().use { it.readBytes() }
            PlayerHeadTexture.decodeHead(bytes)
        }.getOrNull() ?: return
        mc.execute {
            if (defaultSkinId == uuid && headTexture != null) return@execute
            defaultSkinId = uuid
            headRevision++
            headTexture = PlayerHeadTexture(head)
            loadingHead = false
        }
    }

    var uploadedSkinPng: ByteArray? = null
        private set
    var uploadedSkinRevision: Int = 0
        private set

    fun applyUploadedSkin(skinPng: ByteArray) {
        updateHead(skinPng)
        uploadedSkinPng = skinPng
        uploadedSkinRevision++
    }

    private fun updateHead(skinPng: ByteArray) {
        val head = runCatching { PlayerHeadTexture.decodeHead(skinPng) }.getOrNull() ?: return
        headRevision++
        headTexture = PlayerHeadTexture(head)
        loadingHead = false
    }

    fun loadHead(callback: Runnable?) {
        if (headTexture != null || uuid.isBlank()) {
            if (callback != null) mc.execute(callback)
            return
        }

        if (loadingHead) return

        loadingHead = true

        val revision = headRevision
        AsyncManager.execute {
            val head = SkinManager.fetchHead(UndashedUuid.fromStringLenient(uuid))
            mc.execute {
                if (head != null && revision == headRevision) headTexture = PlayerHeadTexture(head)
                loadingHead = false
                callback?.run()
            }
        }
    }

    fun write(obj: JsonObject) {
        obj.addProperty("username", username)
        obj.addProperty("uuid", uuid)
    }

    fun read(obj: JsonObject) {
        username = obj.get("username").asString
        uuid = obj.get("uuid").asString
        loadHead()
    }

}

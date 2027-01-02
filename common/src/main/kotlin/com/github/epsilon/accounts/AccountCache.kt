package com.github.epsilon.accounts

import com.github.epsilon.graphics.PlayerHeadTexture
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.managers.AsyncManager
import com.github.epsilon.managers.SkinManager
import com.google.gson.JsonObject
import com.mojang.util.UndashedUuid
import net.minecraft.client.resources.DefaultPlayerSkin
import java.util.*

class AccountCache {

    var username: String = ""
    var uuid: String = ""

    private var headTexture: PlayerHeadTexture? = null
    private var headRevision: Int = 0
    private var defaultSkinId: UUID? = null

    @Volatile
    private var loadingHead: Boolean = false

    private var headRetryCount = 0
    private var headRetryScheduled = false

    var uploadedSkinPng: ByteArray? = null
        private set
    var uploadedSkinRevision: Int = 0
        private set

    fun getHeadTexture(): PlayerHeadTexture = headTexture ?: SkinManager.STEVE_HEAD

    fun loadDefaultHead(uuid: UUID) {
        if (defaultSkinId == uuid && headTexture != null) return
        if (loadingHead) return
        loadingHead = true

        val revision = headRevision
        AsyncManager.execute {
            val head = runCatching {
                val location = DefaultPlayerSkin.get(uuid).body().texturePath()
                val bytes = mc.resourceManager.getResourceOrThrow(location).open().use { it.readBytes() }
                PlayerHeadTexture.decodeHead(bytes)
            }.getOrNull()
            mc.execute {
                loadingHead = false
                if (head != null && revision == headRevision && (defaultSkinId != uuid || headTexture == null)) {
                    defaultSkinId = uuid
                    replaceHeadTexture(PlayerHeadTexture(head))
                }
            }
        }
    }

    fun applyUploadedSkin(skinPng: ByteArray) {
        val head = runCatching { PlayerHeadTexture.decodeHead(skinPng) }.getOrNull()
        if (head != null) {
            defaultSkinId = null
            replaceHeadTexture(PlayerHeadTexture(head))
            loadingHead = false
        }
        uploadedSkinPng = skinPng
        uploadedSkinRevision++
    }

    fun loadHead(callback: Runnable? = null) {
        if (headTexture != null || uuid.isBlank()) {
            if (callback != null) mc.execute(callback)
            return
        }

        if (loadingHead) return
        loadingHead = true

        val revision = headRevision
        val rawUuid = uuid
        AsyncManager.execute {
            val head = runCatching {
                SkinManager.fetchHead(UndashedUuid.fromStringLenient(rawUuid))
            }.getOrNull()
            mc.execute {
                loadingHead = false
                if (head != null && revision == headRevision) {
                    defaultSkinId = null
                    headRetryCount = 0
                    replaceHeadTexture(PlayerHeadTexture(head))
                } else if (head == null && revision == headRevision) {
                    scheduleHeadRetry()
                }
                callback?.run()
            }
        }
    }

    private fun scheduleHeadRetry() {
        if (headRetryScheduled || headTexture != null || headRetryCount >= MAX_HEAD_RETRIES) return
        headRetryScheduled = true
        headRetryCount++
        AsyncManager.schedule(HEAD_RETRY_DELAY_MS * headRetryCount) {
            mc.execute {
                headRetryScheduled = false
                if (headTexture == null) loadHead()
            }
        }
    }

    fun release() {
        val existing = headTexture ?: return
        mc.execute {
            headRevision++
            defaultSkinId = null
            loadingHead = false
            val current = headTexture
            headTexture = null
            closeHeadTexture(current ?: existing)
        }
    }

    private fun replaceHeadTexture(next: PlayerHeadTexture) {
        val previous = headTexture
        headRevision++
        headRetryCount = 0
        headTexture = next
        closeHeadTexture(previous)
    }

    private fun closeHeadTexture(texture: PlayerHeadTexture?) {
        if (texture == null || texture === SkinManager.STEVE_HEAD) return
        try {
            texture.close()
        } catch (_: Throwable) {
        }
    }

    fun write(obj: JsonObject) {
        obj.addProperty("username", username)
        obj.addProperty("uuid", uuid)
    }

    fun read(obj: JsonObject) {
        username = obj.get("username")?.takeIf { !it.isJsonNull }?.asString ?: ""
        uuid = obj.get("uuid")?.takeIf { !it.isJsonNull }?.asString ?: ""
    }

    private companion object {
        private const val MAX_HEAD_RETRIES = 3
        private const val HEAD_RETRY_DELAY_MS = 3000L
    }

}

package com.github.epsilon.managers

import com.github.epsilon.Constants
import com.github.epsilon.graphics.PlayerHeadTexture
import com.github.epsilon.kernel.network.Http
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.*

object SkinManager {

    private val GSON = Gson()

    val STEVE_HEAD: PlayerHeadTexture = PlayerHeadTexture()

    fun fetchHead(id: UUID?): ByteArray? {
        if (id == null) return null

        val url = getSkinUrl(id) ?: return null
        return try {
            PlayerHeadTexture.downloadHead(url)
        } catch (e: IOException) {
            Constants.LOGGER.error("Could not fetch player head for {}.", id, e)
            null
        }
    }

    fun getSkinUrl(id: UUID): String? {
        val profile = Http.get("https://sessionserver.mojang.com/session/minecraft/profile/$id")
            .exceptionHandler { e -> Constants.LOGGER.error("无法连接到 Mojang 会话服务器.", e) }
            .sendJson<UuidToProfileResponse>(UuidToProfileResponse::class.java)
            ?: return null

        val base64Textures = profile.getPropertyValue("textures") ?: return null
        return runCatching {
            val decoded = String(Base64.getDecoder().decode(base64Textures), StandardCharsets.UTF_8)
            GSON.fromJson(decoded, TexturesJson::class.java)?.textures?.skin?.url
        }.onFailure {
            Constants.LOGGER.warn("Failed to parse skin textures for {}", id, it)
        }.getOrNull()
    }

    private class UuidToProfileResponse {
        @field:SerializedName("properties")
        var properties: Array<Property>? = null

        fun getPropertyValue(name: String): String? =
            properties?.firstOrNull { it.name == name }?.value

        class Property {
            @field:SerializedName("name")
            var name: String? = null

            @field:SerializedName("value")
            var value: String? = null
        }
    }

    private class TexturesJson {
        @field:SerializedName("textures")
        var textures: Textures? = null

        class Textures {
            @field:SerializedName("SKIN")
            var skin: Texture? = null
        }

        class Texture {
            @field:SerializedName("url")
            var url: String? = null
        }
    }

}

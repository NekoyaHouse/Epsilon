package com.github.epsilon.accounts

import com.github.epsilon.Constants
import com.github.epsilon.accounts.types.MicrosoftAccount
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.google.common.cache.Cache
import com.google.common.collect.ImmutableMultimap
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import com.mojang.authlib.services.ProfileResult
import java.util.Base64
import java.util.concurrent.CompletableFuture

object LocalProfileTextures {

    private val GSON = Gson()

    fun refresh(account: MicrosoftAccount) {
        val data = account.profile ?: return
        val current = runCatching { mc.gameProfile }.getOrNull() ?: return
        val accountUuid = account.cache.uuid.replace("-", "")
        if (!accountUuid.equals(current.id.toString().replace("-", ""), ignoreCase = true)) return
        val textures = readTextures(current)
        data.skin?.let { skin ->
            val node = JsonObject()
            node.addProperty("url", skin.url)
            if (skin.variant.equals("slim", ignoreCase = true)) {
                val metadata = JsonObject()
                metadata.addProperty("model", "slim")
                node.add("metadata", metadata)
            }
            textures.add("SKIN", node)
        }
        textures.remove("ELYTRA")
        val capeUrl = account.capes.firstOrNull { it.active }?.url
        if (capeUrl != null) {
            val node = JsonObject()
            node.addProperty("url", capeUrl)
            textures.add("CAPE", node)
        } else if (account.hasCapesCache) {
            textures.remove("CAPE")
        }
        if (textures.size() == 0) return
        val payload = JsonObject()
        payload.addProperty("timestamp", System.currentTimeMillis())
        payload.addProperty("profileId", current.id.toString().replace("-", ""))
        payload.addProperty("profileName", data.name?.takeIf { it.isNotBlank() } ?: current.name)
        payload.add("textures", textures)
        val encoded = Base64.getEncoder().encodeToString(GSON.toJson(payload).toByteArray(Charsets.UTF_8))
        val updated = withTextures(current, Property("textures", encoded))
        apply(updated)
    }

    private fun readTextures(profile: GameProfile): JsonObject {
        val existing = profile.properties.get("textures").firstOrNull() ?: return JsonObject()
        val json = runCatching { String(Base64.getDecoder().decode(existing.value), Charsets.UTF_8) }.getOrNull()
            ?: return JsonObject()
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return JsonObject()
        val textures = root.get("textures")?.takeIf { it.isJsonObject }?.asJsonObject ?: return JsonObject()
        return textures.deepCopy()
    }

    private fun withTextures(profile: GameProfile, property: Property): GameProfile {
        val builder = ImmutableMultimap.builder<String, Property>()
        for (entry in profile.properties.entries()) {
            if (entry.key == "textures") continue
            builder.put(entry.key, entry.value)
        }
        builder.put("textures", property)
        return GameProfile(profile.id, profile.name, PropertyMap(builder.build()))
    }

    private fun apply(updated: GameProfile) {
        val actions = runCatching { mc.profileResult?.actions() }.getOrNull()
        val result = if (actions != null) ProfileResult(updated, actions) else ProfileResult(updated)
        mc.profileFuture = CompletableFuture.completedFuture(result)
        val connection = mc.connection
        if (connection != null) {
            replaceField(connection, "localGameProfile", updated)
            val info = connection.getPlayerInfo(updated.id)
            if (info != null) {
                replaceField(info, "profile", updated)
                replaceField(info, "skinLookup", null)
            }
        }
        invalidate(mc.playerSkinRenderCache(), "renderInfoCache", "defaultSkinCache")
        invalidate(mc.getSkinManager(), "skinCache")
    }

    private fun replaceField(target: Any, name: String, value: Any?) {
        runCatching {
            val field = target.javaClass.getDeclaredField(name)
            field.isAccessible = true
            field.set(target, value)
        }.onFailure {
            Constants.LOGGER.warn("Failed to update local profile field {}", name, it)
        }
    }

    private fun invalidate(target: Any, vararg names: String) {
        runCatching {
            val type = target.javaClass
            for (name in names) {
                val field = runCatching { type.getDeclaredField(name) }.getOrNull() ?: continue
                field.isAccessible = true
                val cache = field.get(target) as? Cache<*, *> ?: continue
                cache.invalidateAll()
            }
        }
    }

}

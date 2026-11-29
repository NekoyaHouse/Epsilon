package com.github.epsilon.managers

import com.google.gson.JsonObject

/** 旧 Elytra Fly 配置属于 Lite；Motion Mode 是新版保存时始终存在的区分字段。 */
internal object ElytraConfigMigration {
    const val ORIGINAL_NAME = "Elytra Fly"
    const val LITE_NAME = "Elytra Fly Lite"

    fun isLegacy(json: JsonObject): Boolean {
        val settings = json.get("settings")?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        return !settings.has("Motion Mode") &&
            (settings.has("Pitch40 Lower Bounds") || settings.has("NCP Instant Fly") || settings.has("Unbreaking Delay"))
    }
}

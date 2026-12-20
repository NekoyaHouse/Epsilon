package com.github.epsilon.gui.theme

import com.github.epsilon.modules.impl.ClientSetting.ThemeMode
import com.github.epsilon.modules.impl.ClientSetting.ThemePreset
import com.google.gson.JsonObject
import java.awt.Color

internal enum class ThemeSection { ACCENTS, SURFACES, CONTENT, FEEDBACK }

/** 角色名同时是配置键。别名（例如 TEXT_PRIMARY）共用对应的 Material 颜色。 */
internal enum class ThemeRole(val section: ThemeSection) {
    PRIMARY(ThemeSection.ACCENTS),
    ON_PRIMARY(ThemeSection.ACCENTS),
    PRIMARY_CONTAINER(ThemeSection.ACCENTS),
    ON_PRIMARY_CONTAINER(ThemeSection.ACCENTS),
    SECONDARY(ThemeSection.ACCENTS),
    ON_SECONDARY(ThemeSection.ACCENTS),
    SECONDARY_CONTAINER(ThemeSection.ACCENTS),
    ON_SECONDARY_CONTAINER(ThemeSection.ACCENTS),
    TERTIARY(ThemeSection.ACCENTS),
    ON_TERTIARY(ThemeSection.ACCENTS),
    TERTIARY_CONTAINER(ThemeSection.ACCENTS),
    ON_TERTIARY_CONTAINER(ThemeSection.ACCENTS),

    WINDOW_SURFACE(ThemeSection.SURFACES),
    SURFACE(ThemeSection.SURFACES),
    SURFACE_DIM(ThemeSection.SURFACES),
    SURFACE_BRIGHT(ThemeSection.SURFACES),
    SURFACE_CONTAINER_LOWEST(ThemeSection.SURFACES),
    SURFACE_CONTAINER_LOW(ThemeSection.SURFACES),
    SURFACE_CONTAINER(ThemeSection.SURFACES),
    SURFACE_CONTAINER_HIGH(ThemeSection.SURFACES),
    SURFACE_CONTAINER_HIGHEST(ThemeSection.SURFACES),
    INVERSE_SURFACE(ThemeSection.SURFACES),

    ON_SURFACE(ThemeSection.CONTENT),
    ON_SURFACE_VARIANT(ThemeSection.CONTENT),
    TEXT_MUTED(ThemeSection.CONTENT),
    INVERSE_ON_SURFACE(ThemeSection.CONTENT),
    OUTLINE(ThemeSection.CONTENT),
    OUTLINE_VARIANT(ThemeSection.CONTENT),

    SUCCESS(ThemeSection.FEEDBACK),
    ERROR(ThemeSection.FEEDBACK),
    ON_ERROR(ThemeSection.FEEDBACK),
    ERROR_CONTAINER(ThemeSection.FEEDBACK),
    ON_ERROR_CONTAINER(ThemeSection.FEEDBACK),
    SCRIM(ThemeSection.FEEDBACK),
    SHADOW(ThemeSection.FEEDBACK),
}

internal data class ThemeKey(val preset: ThemePreset, val mode: ThemeMode)
internal typealias RoleColors = Map<ThemeRole, Color>
internal typealias ThemeEdits = Map<ThemeKey, RoleColors>

internal data class ThemeProfile(val key: ThemeKey, val edits: ThemeEdits)

internal fun Color.toHex(): String {
    val rgb = (rgb and 0xFFFFFF).toString(16).padStart(6, '0')
    val opacity = if (alpha == 255) "" else alpha.toString(16).padStart(2, '0')
    return "#" + (rgb + opacity).uppercase()
}

internal fun parseThemeColor(text: String): Color? {
    val hex = text.trim().removePrefix("#")
    if (hex.length != 6 && hex.length != 8) return null
    if (!hex.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }) return null
    val rgb = hex.take(6).toIntOrNull(16) ?: return null
    val alpha = if (hex.length == 8) hex.takeLast(2).toIntOrNull(16) ?: return null else 255
    return Color(rgb or (alpha shl 24), true)
}

/** Client Setting.state.themeColors 按预设、明暗模式、角色存储差异，颜色为 #RRGGBB 或 #RRGGBBAA。 */
internal fun ThemeEdits.toThemeState(): JsonObject? {
    if (isEmpty()) return null
    val themes = JsonObject()
    for ((key, colors) in this) {
        val modes = themes.getAsJsonObject(key.preset.name) ?: JsonObject().also { themes.add(key.preset.name, it) }
        val roles = JsonObject()
        for ((role, color) in colors) roles.addProperty(role.name, color.toHex())
        modes.add(key.mode.name, roles)
    }
    return JsonObject().apply { add("themeColors", themes) }
}

internal fun readThemeEdits(state: JsonObject): ThemeEdits = buildMap {
    val themes = state.get("themeColors") as? JsonObject ?: return@buildMap
    for (preset in ThemePreset.entries) {
        val modes = themes.get(preset.name) as? JsonObject ?: continue
        for (mode in ThemeMode.entries) {
            val roles = modes.get(mode.name) as? JsonObject ?: continue
            val colors = buildMap {
                for (role in ThemeRole.entries) {
                    val value = roles.get(role.name) ?: continue
                    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) continue
                    put(role, parseThemeColor(value.asString) ?: continue)
                }
            }
            if (colors.isNotEmpty()) put(ThemeKey(preset, mode), colors)
        }
    }
}

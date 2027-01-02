package com.github.epsilon.debugbridge.control

import com.github.epsilon.debugbridge.ModuleDebugRegistry
import com.github.epsilon.elements.HudModule
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.HudElementManager
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.impl.*
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.awt.Color

/**
 * 面向 MCP Agent 的 Epsilon 模块、HUD 元素、设置项与配置档案控制器。
 */
object ModuleController {

    fun listModules(
        category: String? = null,
        enabledOnly: Boolean? = null,
        search: String? = null,
        includeHud: Boolean = true,
    ): JsonObject = MainThreadBridge.call {
        val all = buildList {
            addAll(ModuleManager.getModules())
            if (includeHud) {
                addAll(HudElementManager.getElements())
            }
        }

        val catFilter = category?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val searchFilter = search?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

        val array = JsonArray()
        for (module in all) {
            val moduleCat = when {
                module is HudModule -> "hud"
                module.category != null -> module.category.name.lowercase()
                else -> "client"
            }
            if (catFilter != null && moduleCat != catFilter) continue
            if (enabledOnly != null && module.isEnabled != enabledOnly) continue
            if (searchFilter != null &&
                !module.name.lowercase().contains(searchFilter) &&
                !module.translatedName.lowercase().contains(searchFilter)
            ) {
                continue
            }

            array.add(summarizeModule(module, moduleCat))
        }

        JsonObject().apply {
            addProperty("count", array.size())
            add("modules", array)
        }
    }

    fun getModuleDetail(name: String): JsonObject = MainThreadBridge.call {
        val module = findModuleOrThrow(name)
        val moduleCat = when {
            module is HudModule -> "hud"
            module.category != null -> module.category.name.lowercase()
            else -> "client"
        }
        summarizeModule(module, moduleCat).apply {
            val settingsArr = JsonArray()
            for (setting in module.settings) {
                settingsArr.add(serializeSettingDescriptor(setting))
            }
            add("settings", settingsArr)
            ModuleDebugRegistry.collectForModule(module)?.let { debugData ->
                add("debugData", debugData)
            }
        }
    }

    fun getModuleDebugData(
        moduleName: String? = null,
        includeDisabled: Boolean = false,
        includeEvents: Boolean = true,
        eventLimit: Int = 50,
    ): JsonObject = MainThreadBridge.call {
        val result = JsonObject().apply {
            addProperty("timestampMs", System.currentTimeMillis())
            addProperty("active", ModuleDebugRegistry.isActive())
        }

        val modulesObj = JsonObject()
        val filterModule: String?
        if (!moduleName.isNullOrBlank()) {
            val (canonicalName, data) = ModuleDebugRegistry.collectByQuery(moduleName)
            filterModule = canonicalName
            result.addProperty("module", canonicalName)
            if (data != null && !data.isEmpty) {
                modulesObj.add(canonicalName, data)
            }
        } else {
            filterModule = null
            val snapshots = ModuleDebugRegistry.collectAllSnapshots(enabledOnly = !includeDisabled)
            for ((k, v) in snapshots.entrySet()) {
                modulesObj.add(k, v)
            }
        }

        result.addProperty("moduleCount", modulesObj.size())
        result.add("modules", modulesObj)
        if (includeEvents) {
            result.add("recentEvents", ModuleDebugRegistry.getRecentEvents(filterModule, eventLimit))
        }
        result
    }

    fun setModuleState(
        name: String,
        enabled: Boolean? = null,
        toggle: Boolean = false,
    ): JsonObject = MainThreadBridge.call {
        val module = findModuleOrThrow(name)
        val previous = module.isEnabled
        when {
            toggle || enabled == null -> module.toggle()
            else -> module.isEnabled = enabled
        }
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("name", module.name)
            addProperty("translatedName", module.translatedName)
            addProperty("previousEnabled", previous)
            addProperty("enabled", module.isEnabled)
        }
    }

    fun setSettingValue(
        moduleName: String,
        settingName: String,
        value: JsonElement?,
    ): JsonObject = MainThreadBridge.call {
        val module = findModuleOrThrow(moduleName)
        val setting = findSettingOrThrow(module, settingName)
        applySettingValue(setting, value)
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("module", module.name)
            add("setting", serializeSettingDescriptor(setting))
        }
    }

    fun manageConfig(action: String, name: String? = null): JsonObject = MainThreadBridge.call {
        val normalized = action.trim().lowercase()
        val result = JsonObject().apply {
            addProperty("ok", true)
            addProperty("action", normalized)
        }
        when (normalized) {
            "list", "status" -> {
                result.addProperty("activeConfig", ConfigManager.activeConfigName)
                val arr = JsonArray()
                ConfigManager.listConfigs().forEach { arr.add(it) }
                result.add("configs", arr)
            }

            "save" -> {
                ConfigManager.saveNow()
                result.addProperty("activeConfig", ConfigManager.activeConfigName)
            }

            "save_as" -> {
                val saved = ConfigManager.saveAsConfig(name)
                result.addProperty("activeConfig", saved)
            }

            "switch", "load" -> {
                ConfigManager.switchConfig(name)
                result.addProperty("activeConfig", ConfigManager.activeConfigName)
            }

            "reload" -> {
                ConfigManager.reloadOrThrow()
                result.addProperty("activeConfig", ConfigManager.activeConfigName)
            }

            "new" -> {
                val created = ConfigManager.newDefaultConfig(name)
                result.addProperty("activeConfig", created)
            }

            else -> throw IllegalArgumentException(
                "Unsupported config action '$action'. Use list, save, save_as, switch, reload, or new."
            )
        }
        result
    }

    private fun findModuleOrThrow(query: String): Module {
        val target = query.trim()
        val all = buildList {
            addAll(ModuleManager.getModules())
            addAll(HudElementManager.getElements())
        }
        val normalized = target.replace(" ", "").replace("_", "").replace("-", "").lowercase()
        return all.firstOrNull { it.name.equals(target, ignoreCase = true) }
            ?: all.firstOrNull { it.translatedName.equals(target, ignoreCase = true) }
            ?: all.firstOrNull {
                it.name.replace(" ", "").replace("_", "").replace("-", "").lowercase() == normalized
            }
            ?: throw IllegalArgumentException("Module '$query' not found.")
    }

    private fun findSettingOrThrow(module: Module, query: String): Setting<*> {
        val target = query.trim()
        val normalized = target.replace(" ", "").replace("_", "").replace("-", "").lowercase()
        return module.settings.firstOrNull { it.name.equals(target, ignoreCase = true) }
            ?: module.settings.firstOrNull { it.displayName.equals(target, ignoreCase = true) }
            ?: module.settings.firstOrNull {
                it.name.replace(" ", "").replace("_", "").replace("-", "").lowercase() == normalized
            }
            ?: throw IllegalArgumentException("Setting '$query' not found in module '${module.name}'.")
    }

    private fun summarizeModule(module: Module, categoryName: String): JsonObject = JsonObject().apply {
        addProperty("name", module.name)
        addProperty("translatedName", module.translatedName)
        addProperty("category", categoryName)
        addProperty("isHud", module is HudModule)
        addProperty("enabled", module.isEnabled)
        addProperty("hidden", module.isHidden)
        addProperty("favorite", module.isFavorite)
        addProperty("keyBind", module.keyBind)
        addProperty("keyBindLabel", KeybindUtils.format(module.keyBind))
        addProperty("bindMode", module.bindMode.name)
        module.getInfo()?.let { addProperty("info", it) }
        module.translatedDescription?.let { addProperty("description", it) }
        addProperty("settingCount", module.settings.size)
    }

    private fun serializeSettingDescriptor(setting: Setting<*>): JsonObject = JsonObject().apply {
        addProperty("name", setting.name)
        addProperty("displayName", setting.displayName)
        setting.groupRef?.let { addProperty("group", it.name) }
        addProperty("visible", setting.isVisible)
        addProperty("supported", setting.isSupported())

        when (setting) {
            is BoolSetting -> {
                addProperty("type", "boolean")
                addProperty("value", setting.value)
            }

            is IntSetting -> {
                addProperty("type", "integer")
                addProperty("value", setting.value)
                addProperty("min", setting.range.first)
                addProperty("max", setting.range.last)
                addProperty("step", setting.step)
            }

            is DoubleSetting -> {
                addProperty("type", "number")
                addProperty("value", setting.value)
                addProperty("min", setting.range.start)
                addProperty("max", setting.range.endInclusive)
                addProperty("step", setting.step)
            }

            is StringSetting -> {
                addProperty("type", "string")
                addProperty("value", setting.value)
            }

            is EnumSetting<*> -> {
                addProperty("type", "enum")
                addProperty("value", setting.value.name)
                addProperty("translatedValue", setting.translatedValue)
                val modes = JsonArray()
                setting.modes.forEach { modes.add(it.name) }
                add("options", modes)
            }

            is KeybindSetting -> {
                addProperty("type", "keybind")
                addProperty("value", setting.value)
                addProperty("label", KeybindUtils.format(setting.value))
            }

            is ColorSetting -> {
                addProperty("type", "color")
                val c = setting.baseColor
                addProperty("hex", String.format("#%08X", c.rgb))
                addProperty("argb", c.rgb)
                addProperty("rainbow", setting.rainbow)
                addProperty("rainbowSpeed", setting.rainbowSpeed)
                addProperty("allowAlpha", setting.isAllowAlpha())
            }

            is StringListSetting -> {
                addProperty("type", "string_list")
                val arr = JsonArray()
                setting.value.forEach { arr.add(it) }
                add("value", arr)
            }

            is RegistryListSetting<*> -> {
                addProperty("type", "registry_list")
                val arr = JsonArray()
                setting.getIds().forEach { arr.add(it) }
                add("value", arr)
            }

            is ButtonSetting -> {
                addProperty("type", "button")
            }

            else -> {
                addProperty("type", setting.javaClass.simpleName)
                addProperty("value", setting.value.toString())
            }
        }
    }

    private fun applySettingValue(setting: Setting<*>, value: JsonElement?) {
        if (setting is ButtonSetting) {
            setting.value.run()
            return
        }
        if (value == null || value.isJsonNull) {
            throw IllegalArgumentException("Setting '${setting.name}' requires a non-null value.")
        }
        when (setting) {
            is BoolSetting -> setting.value = value.asBoolean
            is IntSetting -> setting.value = value.asInt
            is DoubleSetting -> setting.value = value.asDouble
            is StringSetting -> setting.value = value.asString
            is KeybindSetting -> {
                setting.value = if (value.isJsonPrimitive && value.asJsonPrimitive.isNumber) {
                    value.asInt
                } else {
                    val str = value.asString.trim()
                    if (str.equals("none", ignoreCase = true) || str.isEmpty()) {
                        KeybindUtils.NONE
                    } else {
                        InputController.resolveKeyScancode(str)
                    }
                }
            }

            is EnumSetting<*> -> {
                val requested = value.asString
                val before = setting.value
                setting.setMode(requested)
                if (setting.value == before && !before.name.equals(requested, ignoreCase = true) &&
                    !before.toString().equals(requested, ignoreCase = true)
                ) {
                    throw IllegalArgumentException(
                        "Invalid enum value '$requested' for '${setting.name}'. Options: ${setting.modes.joinToString { it.name }}"
                    )
                }
            }

            is ColorSetting -> {
                if (value.isJsonObject) {
                    val obj = value.asJsonObject
                    obj.get("rainbow")?.let { if (it.isJsonPrimitive) setting.rainbow = it.asBoolean }
                    obj.get("rainbowSpeed")?.let { if (it.isJsonPrimitive) setting.rainbowSpeed = it.asFloat }
                    val colorEl = obj.get("hex") ?: obj.get("argb")
                    if (colorEl != null) {
                        setting.value = parseColor(colorEl, setting.isAllowAlpha())
                    }
                } else {
                    setting.value = parseColor(value, setting.isAllowAlpha())
                }
            }

            is StringListSetting -> {
                if (!value.isJsonArray) throw IllegalArgumentException("Setting '${setting.name}' expects a string array.")
                setting.value = value.asJsonArray.map { it.asString }
            }

            is RegistryListSetting<*> -> {
                if (!value.isJsonArray) throw IllegalArgumentException("Setting '${setting.name}' expects a registry ID array.")
                setting.setIds(value.asJsonArray.map { it.asString })
            }

            else -> throw IllegalArgumentException("Unsupported setting type: ${setting.javaClass.simpleName}")
        }
    }

    private fun parseColor(el: JsonElement, allowAlpha: Boolean): Color {
        if (el.isJsonPrimitive && el.asJsonPrimitive.isNumber) {
            return Color(el.asInt, allowAlpha)
        }
        val hex = el.asString.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
        return when (hex.length) {
            6 -> {
                val rgb = hex.toInt(16)
                Color((0xFF shl 24) or rgb, allowAlpha)
            }

            8 -> {
                val argb = hex.toLong(16).toInt()
                Color(argb, allowAlpha)
            }

            else -> throw IllegalArgumentException("Invalid color '$hex'. Use #RRGGBB, #AARRGGBB, or ARGB int.")
        }
    }

}

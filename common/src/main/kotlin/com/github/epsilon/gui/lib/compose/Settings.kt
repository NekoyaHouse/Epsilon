package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.screen.PlatformNoticeScreen
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import kotlin.math.roundToInt

@Composable
@NonRestartableComposable
internal fun Rows.moduleSettings(module: Module) {
    item(module to "bind") { area ->
        val (key, mode, hidden, starred) = area.divide(3f, 2f, 2f, 1f)
        Binding(key, observe { module.keyBind }) { module.keyBind = it }
        val hold = observe { module.bindMode == Module.BindMode.Hold }
        Button(mode, (if (hold) Tr.Keybind.HOLD else Tr.Keybind.TOGGLE).getTranslatedName()) {
            module.bindMode = if (hold) Module.BindMode.Toggle else Module.BindMode.Hold
        }
        val invisible = observe { module.isHidden }
        Button(hidden, (if (invisible) Tr.Module.HIDDEN else Tr.Module.VISIBLE).getTranslatedName()) {
            module.isHidden = !invisible
        }
        Button(starred, "★", observe { module.isFavorite }) { module.isFavorite = !module.isFavorite }
    }
    val visible = observe { module.settings.filter { it.isVisible } }
    settings(visible, module.settingGroups, null)
}

@Composable
@NonRestartableComposable
private fun Rows.settings(values: List<Setting<*>>, groups: List<SettingGroup>, parent: SettingGroup?) {
    for (setting in values.filter { it.groupRef === parent }) key(setting) { setting(setting) }
    for (group in groups) key(group) {
        if (values.any { generateSequence(it.groupRef) { g -> g.parent }.contains(group) }) {
            val collapsed = observe { group.isCollapsed }
            item(group) { Button(it, (if (collapsed) "▸ " else "▾ ") + group.getDisplayName()) { group.toggleCollapsed() } }
            if (!collapsed) settings(values, group.children, group)
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.setting(s: Setting<*>) {
    val name = observe { s.displayName }
    val value = observe { s.value }
    var expanded by remember { mutableStateOf(false) }
    item(s) { area ->
        if (!s.isSupported()) {
            Button(area, "$name · ${s.unsupportedLabel}") { PlatformNoticeScreen.show(s) }
        } else when (s) {
            is BoolSetting -> Button(area, name, value == true) { s.value = !s.value }
            is ButtonSetting -> Button(area, name) { s.value.run() }
            is StringSetting -> {
                val (label, field) = area.divide(2f, 3f)
                Button(label, name) { if (it == InputConstants.MOUSE_BUTTON_RIGHT) s.reset() }
                Field(field, value as String, name) { s.value = it }
            }
            is KeybindSetting -> {
                val (label, field) = area.divide(1f, 1f)
                Button(label, name) { if (it == InputConstants.MOUSE_BUTTON_RIGHT) s.reset() }
                Binding(field, value as Int) { s.value = it }
            }
            is IntSetting -> {
                val from = s.range.first
                val span = (s.range.last - from).coerceAtLeast(1)
                val step = s.step.coerceAtLeast(1)
                Slider(area, "$name   $value", ((value as Int) - from).toFloat() / span, s.isApplyWhenRelease) {
                    s.value = from + (it * span / step).roundToInt() * step
                }
            }
            is DoubleSetting -> {
                val from = s.range.start
                val span = (s.range.endInclusive - from).coerceAtLeast(1e-8)
                Slider(area, "$name   ${"%.3f".format(value)}", (((value as Double) - from) / span).toFloat(), s.isApplyWhenRelease) {
                    val raw = it * span
                    s.value = from + if (s.step > 0) (raw / s.step).roundToInt() * s.step else raw
                }
            }
            is EnumSetting<*> -> Button(area, "$name   ${s.getTranslatedValueUnchecked(s.value)}", expanded) { expanded = !expanded }
            is ColorSetting -> {
                val (button, swatch) = area.divide(5f, 1f)
                Button(button, name, expanded) { expanded = !expanded }
                Element(swatch, Events(press = { _, _ -> expanded = !expanded }), { fill(it, value as Color) })
            }
            else -> Button(area, "$name   ${(value as? List<*>)?.size ?: 0}", expanded) { expanded = !expanded }
        }
    }
    if (!expanded) return
    when (s) {
        is EnumSetting<*> -> s.modes.forEach { mode ->
            if (s.isModeSupportedUnchecked(mode)) item(s to mode) { area ->
                Button(area, s.getTranslatedValueUnchecked(mode), value == mode) { s.setMode(mode.name); expanded = false }
            }
        }
        is ColorSetting -> {
            val color = value as Color
            val channels = intArrayOf(color.red, color.green, color.blue, color.alpha)
            repeat(if (s.isAllowAlpha()) 4 else 3) { index ->
                item(s to index) { area ->
                    Slider(area, "${"RGBA"[index]}   ${channels[index]}", channels[index] / 255f, s.isApplyWhenRelease) {
                        val next = channels.copyOf()
                        next[index] = (it * 255).roundToInt()
                        s.value = Color(next[0], next[1], next[2], next[3])
                    }
                }
            }
        }
        is StringListSetting -> {
            var input by remember { mutableStateOf("") }
            item(s to "add") { area ->
                val (field, add) = area.divide(4f, 1f)
                Field(field, input, Tr.Gui.LIST_TYPE_TO_ADD.getTranslatedName()) { input = it }
                Button(add, "+") { s.add(input); input = "" }
            }
            s.value.forEach { entry -> item(s to entry) { Button(it, "−  $entry") { s.remove(entry) } } }
        }
        is RegistryListSetting<*> -> registry(s)
    }
}

@Composable
@NonRestartableComposable
internal fun <T : Any> Rows.registry(s: RegistryListSetting<T>) {
    var query by remember { mutableStateOf("") }
    val all = remember(s) {
        s.getRegistry()?.filter { s.getFilter()?.test(it) != false }?.map { s.registryType.toId(it) to it }?.sortedBy { it.first }.orEmpty()
    }
    item(s to "query") { Field(it, query, Tr.Gui.LIST_SEARCH.getTranslatedName()) { query = it } }
    val selected = observe { s.value.toSet() }
    for ((id, entry) in all.filter { it.first.contains(query, true) }.sortedByDescending { it.second in selected }) {
        item(s to id) { Button(it, id, entry in selected) { s.toggle(entry) } }
    }
}

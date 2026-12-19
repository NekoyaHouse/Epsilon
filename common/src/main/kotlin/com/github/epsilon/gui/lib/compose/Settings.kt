package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.panel.PanelColorRow
import com.github.epsilon.gui.screen.PlatformNoticeScreen
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants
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
            is ColorSetting -> PanelColorRow(area, name, s)
            is EnumSetting<*> -> PickerRow(area, s, name, s.getTranslatedValueUnchecked(value as Enum<*>))
            is StringListSetting, is RegistryListSetting<*> -> PickerRow(area, s, name, (value as List<*>).size.toString())
        }
    }
}

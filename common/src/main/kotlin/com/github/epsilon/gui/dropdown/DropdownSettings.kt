package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.impl.BoolSetting
import com.github.epsilon.settings.impl.EnumSetting

@Composable
@NonRestartableComposable
internal fun Rows.dropdownSettings(module: Module) {
    val values = observe { module.settings.filter { it.isVisible } }
    dropdownSections(values, module.settingGroups, null, 0)
}

@Composable
@NonRestartableComposable
private fun Rows.dropdownSections(values: List<Setting<*>>, groups: List<SettingGroup>, parent: SettingGroup?, depth: Int) {
    for (value in values.filter { it.groupRef === parent }) key(value) {
        val name = observe { value.displayName }
        when {
            !value.isSupported() -> setting(value)
            value is BoolSetting -> {
                val checked = observe { value.value }
                item(value, 16f) { area ->
                    val progress = motion(if (checked) 1f else 0f, 180)
                    val track = ComposeLayout.box(area.inset(scale), 22f * scale, 12f * scale, Alignment.CenterEnd)
                    val label = area.copy(width = (track.x - area.x).coerceAtLeast(0f))
                    Element(area, Events(press = { _, button -> if (button == 1) value.reset() else value.value = !checked }), {
                        fill(track, MD3Theme.switchTrack(progress), track.height / 2)
                        val size = (6f + 3f * progress) * scale
                        val inside = track.inset(1.5f * scale)
                        val start = ComposeLayout.box(inside, size, size, Alignment.CenterStart)
                        val end = ComposeLayout.box(inside, size, size, Alignment.CenterEnd)
                        fill(start.copy(x = start.x + (end.x - start.x) * progress), MD3Theme.switchKnob(progress), size / 2)
                    }) {
                        Element(label, paint = { label(it, name, MD3Theme.TEXT_PRIMARY, 6.9f * scale) })
                    }
                }
            }
            value is EnumSetting<*> -> {
                var expanded by remember { mutableStateOf(false) }
                val current = observe { value.translatedValue }
                item(value, 30f) { area ->
                    val lines = ComposeLayout.column(area, listOf(12f * scale, 16f * scale), 2f * scale)
                    Element(area, Events(press = { _, code -> if (code == 1) value.reset() else expanded = !expanded }), {
                        label(lines[0], name, MD3Theme.TEXT_PRIMARY, 6.9f * scale)
                        fill(lines[1], MD3Theme.SURFACE_CONTAINER_LOW)
                        label(lines[1], current, MD3Theme.TEXT_SECONDARY, 6.9f * scale)
                        addChevronTriangle(lines[1].right() - 7f * scale, lines[1].y + lines[1].height / 2,
                            2.5f * scale, if (expanded) 1f else 0f, MD3Theme.TEXT_MUTED)
                    })
                }
                if (expanded) for (mode in value.modes.filter { value.isModeSupportedUnchecked(it) }) {
                    item(value to mode, 16f) { area ->
                        Button(area, value.getTranslatedValueUnchecked(mode), mode == value.value) {
                            value.setMode(mode.name)
                            expanded = false
                        }
                    }
                }
            }
            else -> setting(value)
        }
    }
    for (group in groups) key(group) {
        val count = values.count { generateSequence(it.groupRef) { g -> g.parent }.contains(group) }
        if (count > 0) {
            val closed = observe { group.isCollapsed }
            val title = group.getDisplayName()
            item(group, 18f) { area ->
                val card = ComposeLayout.box(area, area.width - minOf(depth, 3) * 8f * scale, area.height, Alignment.Center)
                val parts = card.divide(6f, 1f, 1f, gap = scale)
                Element(card, Events(press = { _, _ -> group.toggleCollapsed() }), {
                    fill(it, MD3Theme.SURFACE_CONTAINER_LOW, 7f * scale)
                    caption(parts[0].inset(2f * scale), title, 5.5f * scale, MD3Theme.TEXT_SECONDARY, Alignment.CenterStart)
                    val chip = ComposeLayout.box(parts[1], 15f * scale, 11f * scale, Alignment.Center)
                    fill(chip, MD3Theme.PRIMARY_CONTAINER)
                    caption(chip, count.toString(), 4.5f * scale, MD3Theme.ON_PRIMARY_CONTAINER)
                    addChevronTriangle(parts[2].x + parts[2].width / 2, it.y + it.height / 2, 2f * scale,
                        if (closed) 0f else 1f, MD3Theme.TEXT_MUTED)
                })
            }
            if (!closed) dropdownSections(values, group.children, group, depth + 1)
        }
    }
}

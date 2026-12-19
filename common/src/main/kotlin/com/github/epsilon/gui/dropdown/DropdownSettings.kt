package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants
import kotlin.math.roundToInt

@Composable
@NonRestartableComposable
internal fun Rows.dropdownSettings(module: Module) {
    val values = observe { module.settings.filter { it.isVisible } }
    val settings = Rows(scale, DropdownTheme.SETTING_GAP * scale, DropdownTheme.SETTING_HEIGHT)
    settings.dropdownSections(values, module.settingGroups, null, 0)
    val startY = entries.sumOf { it.height.toDouble() }.toFloat() + spacing * entries.size
    for (entry in settings.entries) {
        val gap = (settings.spacing - spacing).coerceAtLeast(0f)
        entries.add(Rows.Item(entry.id, entry.height + gap) { bounds ->
            val slot = ComposeLayout.box(bounds, bounds.width, entry.height, Alignment.Center)
            entry.content(slot.padSides(2f * scale))
        })
    }
    appendDecorations(settings, startY)
}

@Composable
@NonRestartableComposable
private fun Rows.dropdownSections(values: List<Setting<*>>, groups: List<SettingGroup>, parent: SettingGroup?, depth: Int) {
    for (value in values.filter { it.groupRef === parent }) key(value) {
        val name = observe { value.displayName }
        val inset = (DropdownTheme.SETTING_PADDING_X + depth.coerceAtMost(3) * 3f) * scale
        val font = DropdownTheme.SETTING_TEXT_SCALE * scale
        when {
            !value.isSupported() -> setting(value)
            value is ButtonSetting -> item(value, 18f) {
                DropdownButton(it, name, scale, align = Alignment.CenterStart, size = DropdownTheme.SETTING_TEXT_SCALE) { value.value.run() }
            }
            value is IntSetting -> {
                val current = observe { value.value }
                val from = value.range.first
                val span = (value.range.last - from).coerceAtLeast(1)
                val step = value.step.coerceAtLeast(1)
                fun number(p: Float) = (from + (p * span / step).roundToInt() * step).coerceIn(value.range)
                item(value, 23f) {
                    DropdownSlider(it.padSides(inset), name, scale, (current - from).toFloat() / span,
                        value.isApplyWhenRelease, { p -> number(p).toString() }) { p -> value.value = number(p) }
                }
            }
            value is DoubleSetting -> {
                val current = observe { value.value }
                val from = value.range.start
                val span = (value.range.endInclusive - from).coerceAtLeast(1e-8)
                fun number(p: Float): Double {
                    val raw = p * span
                    val step = value.step
                    return (from + if (step > 0) (raw / step).roundToInt() * step else raw).coerceIn(value.range)
                }
                item(value, 23f) {
                    DropdownSlider(it.padSides(inset), name, scale, ((current - from) / span).toFloat(),
                        value.isApplyWhenRelease, { p -> "%.3f".format(java.util.Locale.ROOT, number(p)).trimEnd('0').trimEnd('.') }
                    ) { p -> value.value = number(p) }
                }
            }
            value is StringSetting -> {
                val current = observe { value.value }
                item(value, 30f) {
                    val (title, field) = ComposeLayout.column(it.padSides(inset), listOf(12f * scale, 16f * scale), 2f * scale)
                    Element(title, Events(press = { _, button -> if (button == InputConstants.MOUSE_BUTTON_RIGHT) value.reset() }), {
                        dropdownText(it, name, font, DropdownTheme.settingLabel())
                    })
                    DropdownField(field, current, name, scale) { value.value = it }
                }
            }
            value is KeybindSetting -> {
                val code = observe { value.value }
                item(value) { area ->
                    val line = area.padSides(inset)
                    val width = DropdownTheme.KEYBIND_WIDTH * scale
                    val (title, key) = ComposeLayout.row(line, listOf(line.width - width, width), 0f)
                    Element(title, Events(press = { _, button -> if (button == InputConstants.MOUSE_BUTTON_RIGHT) value.reset() }), {
                        dropdownText(it, name, font, DropdownTheme.settingLabel())
                    })
                    DropdownBinding(key, code, scale) { value.value = it }
                }
            }
            value is BoolSetting -> {
                val checked = observe { value.value }
                item(value, 16f) { area ->
                    val target = if (checked) 1f else 0f
                    val progress = motion(target, DropdownTheme.ANIM_TOGGLE, start = target)
                    val track = ComposeLayout.box(area.padSides(inset), 22f * scale, 12f * scale, Alignment.CenterEnd)
                    val bounce = motion(target, 450L, start = target, easing = Easing.EASE_OUT_ELASTIC)
                    val hover = motion(if (pointerPosition() in track.inset(-2f * scale)) 1f else 0f, DropdownTheme.ANIM_HOVER)
                    val label = ComposeLayout.box(area.padSides(inset), area.width - inset * 2 - track.width - 3f * scale,
                        area.height, Alignment.CenterStart)
                    Element(area, Events(press = { _, button -> if (button == InputConstants.MOUSE_BUTTON_RIGHT) value.reset() else value.value = !checked }), {
                        fill(track, MD3Theme.switchTrack(progress), track.height / 2)
                        val outline = MD3Theme.switchTrackOutlineWidth(progress) * scale
                        if (outline > 0.01f) {
                            addOutline(track.x, track.y, track.width, track.height, track.height / 2, outline,
                                MD3Theme.switchTrackOutline(progress, hover))
                        }
                        val size = (6f + 3f * progress) * scale
                        val width = size + 3.5f * scale * 4f * progress * (1f - progress)
                        val inside = track.padSides((3.5f - 1.5f * progress) * scale)
                        val start = ComposeLayout.box(inside, width, size, Alignment.CenterStart)
                        val knob = start.copy(x = start.x + (inside.width - start.width) * bounce)
                        if (hover > 0.02f) {
                            val halo = ComposeLayout.box(knob.inset(-8f * scale), 16f * scale, 16f * scale, Alignment.Center)
                            fill(halo, MD3Theme.stateLayer(MD3Theme.TEXT_PRIMARY, hover, 18), halo.height / 2)
                        }
                        fill(knob, MD3Theme.switchKnob(progress), size / 2)
                    }) {
                        Element(label, paint = { dropdownText(it, name, font, DropdownTheme.settingLabel()) })
                    }
                }
            }
            value is EnumSetting<*> -> {
                var expanded by remember { mutableStateOf(false) }
                val current = observe { value.translatedValue }
                val supported = observe { value.isCurrentValueSupported() }
                val progress = expansion(expanded, DropdownTheme.ANIM_EXPAND, Easing.DECELERATE)
                item(value, 30f) { area ->
                    val (title, box) = ComposeLayout.column(area.padSides(inset), listOf(12f * scale, 16f * scale), 2f * scale)
                    val hover = motion(if (pointerPosition() in box) 1f else 0f, DropdownTheme.ANIM_HOVER)
                    Element(area, Events(press = { _, code -> if (code == InputConstants.MOUSE_BUTTON_RIGHT) value.reset() else expanded = !expanded }), {
                        dropdownText(title, name, font, if (supported) DropdownTheme.settingLabel() else MD3Theme.TEXT_MUTED)
                        val radius = DropdownTheme.INPUT_RADIUS * scale
                        fill(box, if (supported) MD3Theme.filledFieldSurface(expanded, hover) else MD3Theme.SURFACE_CONTAINER_HIGH, radius)
                        dropdownOutline(box, radius, 0.7f * scale,
                            if (supported) MD3Theme.filledFieldIndicator(expanded, hover) else MD3Theme.OUTLINE_SOFT)
                        val text = ComposeLayout.box(box.padSides(5f * scale), box.width - 18f * scale, box.height, Alignment.CenterStart)
                        dropdownText(text, current, font, if (supported) MD3Theme.filledFieldContent(expanded) else MD3Theme.TEXT_MUTED)
                        addChevronTriangle(box.right() - 7f * scale, box.y + box.height / 2,
                            2.5f * scale, progress,
                            if (supported) DropdownTheme.expandArrow(progress) else MD3Theme.TEXT_MUTED)
                    })
                }
                if (progress > 0f) {
                    val options = Rows(scale, spacing, DropdownTheme.SETTING_HEIGHT)
                    for (mode in value.modes.filter { value.isModeSupportedUnchecked(it) }) {
                        options.item(value to mode) { area ->
                            DropdownButton(area.padSides(inset), value.getTranslatedValueUnchecked(mode), scale,
                                mode == value.value, Alignment.CenterStart) {
                                value.setMode(mode.name)
                                expanded = false
                            }
                        }
                    }
                    background(options.height() * progress) {
                        val radius = DropdownTheme.INPUT_RADIUS * scale
                        val list = it.padSides(inset)
                        fill(list, DropdownTheme.settingSurface(), radius)
                        dropdownOutline(list, radius, 0.7f * scale, MD3Theme.withAlpha(MD3Theme.OUTLINE, 96))
                    }
                    reveal(options, progress)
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
            val arrow = expansion(!closed, DropdownTheme.ANIM_GROUP, Easing.EASE_OUT_CUBIC)
            val contents = if (arrow > 0f) Rows(scale, spacing, DropdownTheme.SETTING_HEIGHT) else null
            contents?.dropdownSections(values, group.children, group, depth + 1)
            background(18f * scale + if (contents == null) 0f else spacing + contents.height() * arrow) {
                val radius = DropdownTheme.groupCardRadius(arrow) * scale
                val card = it.padSides(DropdownTheme.groupNestInset(depth, it.width / scale) * scale)
                fill(card, DropdownTheme.groupCardBackground(depth), radius)
                dropdownOutline(card, radius, 0.8f * scale, DropdownTheme.groupCardOutline(depth))
            }
            item(group, 18f) { area ->
                val card = area.padSides(DropdownTheme.groupNestInset(depth, area.width / scale) * scale)
                val hover = motion(if (pointerPosition() in card) 1f else 0f, DropdownTheme.ANIM_HOVER)
                val parts = card.divide(6f, 1f, 1f, gap = scale)
                Element(card, Events(press = { _, _ -> group.toggleCollapsed() }), {
                    val radius = DropdownTheme.groupCardRadius(arrow) * scale
                    fill(it, DropdownTheme.groupHeaderHover(hover), radius)
                    dropdownText(parts[0].padSides(5f * scale), title, 5.5f * scale, DropdownTheme.groupText())
                    val chip = ComposeLayout.box(parts[1], 15f * scale, 11f * scale, Alignment.Center)
                    fill(chip, MD3Theme.PRIMARY_CONTAINER)
                    caption(chip, count.toString(), 4.5f * scale, MD3Theme.ON_PRIMARY_CONTAINER)
                    addChevronTriangle(parts[2].x + parts[2].width / 2, it.y + it.height / 2, 2f * scale,
                        arrow, DropdownTheme.groupChevron(hover))
                })
            }
            if (contents != null) reveal(contents, arrow)
        }
    }
}

@Composable
private fun DropdownSlider(
    area: Bounds, name: String, scale: Float, progress: Float, deferred: Boolean,
    format: (Float) -> String, change: (Float) -> Unit,
) {
    val (labels, controls) = ComposeLayout.column(area, listOf(12f * scale, 9f * scale), 2f * scale)
    val knob = DropdownTheme.SLIDER_KNOB_RADIUS * scale
    val track = ComposeLayout.box(controls, controls.width - knob * 2, DropdownTheme.SLIDER_HEIGHT * scale, Alignment.Center)
    Slider(area, name, progress, deferred, track = track, paint = { _, amount ->
        val number = format(amount)
        val size = DropdownTheme.SETTING_TEXT_SCALE * scale
        val valueWidth = (textMetrics.getWidth(number, size) + scale).coerceAtMost(labels.width * 0.45f)
        val gap = 3f * scale
        val (title, value) = ComposeLayout.row(labels, listOf(labels.width - valueWidth - gap, valueWidth), gap)
        dropdownText(title, name, size, DropdownTheme.settingLabel())
        dropdownText(value, number, size, MD3Theme.TEXT_SECONDARY, Alignment.CenterEnd)
        fill(track, DropdownTheme.sliderTrack(), track.height / 2)
        val filled = track.copy(width = track.width * amount)
        if (filled.width > 0f) fill(filled, DropdownTheme.sliderActive(), track.height / 2)
        val thumb = ComposeLayout.box(controls, knob * 2, knob * 2, Alignment.CenterStart)
        fill(thumb.copy(x = filled.right() - knob), DropdownTheme.sliderKnob(), knob)
    }, update = change)
}

package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.dropdown.padSides
import com.github.epsilon.gui.panel.PanelColorRow
import com.github.epsilon.gui.panel.PanelEnumRow
import com.github.epsilon.gui.panel.PanelField
import com.github.epsilon.gui.panel.PanelSwitch
import com.github.epsilon.gui.screen.PlatformNoticeScreen
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants
import kotlin.math.roundToInt

@Composable
@NonRestartableComposable
internal fun Rows.setting(s: Setting<*>) {
    val name = observe { s.displayName }
    val value = observe { s.value }
    item(s) { area ->
        val line = area.padSides(MD3Theme.ROW_CONTENT_INSET)
        if (!observe { s.isSupported() }) {
            RestrictedSetting(line, s, name, 7.2f, 1f)
        } else when (s) {
            is EnumSetting<*> -> PanelEnumRow(area, name, s, value as Enum<*>)
            is StringListSetting, is RegistryListSetting<*> -> PickerRow(
                area,
                s,
                name,
                (value as List<*>).size.toString()
            )

            is ColorSetting -> PanelColorRow(area, name, s)
            else -> {
                val hover = motion(if (pointerPosition() in area) 1f else 0f, 120L)
                val width = when (s) {
                    is BoolSetting -> MD3Theme.SWITCH_WIDTH
                    is KeybindSetting -> 56f
                    is IntSetting, is DoubleSetting -> 116f
                    is StringSetting -> 120f
                    else -> 0f
                }.coerceAtMost(line.width * 0.66f)
                val (title, trailing) = ComposeLayout.row(line, listOf(line.width - width - 4f, width), 4f)
                val control = ComposeLayout.box(trailing, width, MD3Theme.CONTROL_HEIGHT, Alignment.Center)
                val events = when (s) {
                    is ButtonSetting -> pickerClick { s.value.run() }
                    is BoolSetting -> pickerClick {
                        val next = !s.value
                        s.value = next
                        SoundManager.playInUi(if (next) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                    }

                    else -> Events(press = { _, button -> if (button == InputConstants.MOUSE_BUTTON_RIGHT) s.reset() })
                }
                Element(area, events, {
                    if (s is ButtonSetting) {
                        fill(
                            it,
                            MD3Theme.lerp(MD3Theme.SECONDARY_CONTAINER, MD3Theme.PRIMARY_CONTAINER, hover),
                            MD3Theme.CARD_RADIUS.toFloat()
                        )
                        dropdownText(line, name, 7.2f, MD3Theme.ON_SECONDARY_CONTAINER, Alignment.Center)
                    } else {
                        fill(it, MD3Theme.rowSurface(hover), MD3Theme.CARD_RADIUS.toFloat())
                        dropdownText(title, name, 7.2f, MD3Theme.TEXT_PRIMARY)
                    }
                }) {
                    when (s) {
                        is BoolSetting -> PanelSwitch(trailing, value == true) {
                            val next = !s.value
                            s.value = next
                            SoundManager.playInUi(if (next) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                        }

                        is KeybindSetting -> Binding(control, value as Int, 6.4f) { s.value = it }
                        is StringSetting -> PanelField(control, value as String, name) { s.value = it }
                        is IntSetting -> {
                            val start = s.range.first
                            val span = (s.range.last - start).coerceAtLeast(1)
                            val step = s.step.coerceAtLeast(1)
                            PanelNumber(
                                control,
                                value.toString(),
                                ((value as Int) - start).toFloat() / span,
                                s.isApplyWhenRelease,
                                { p -> (start + (p * span / step).roundToInt() * step).coerceIn(s.range).toString() }
                            ) { it.toIntOrNull()?.let { n -> s.value = n.coerceIn(s.range) } }
                        }

                        is DoubleSetting -> {
                            val start = s.range.start
                            val span = (s.range.endInclusive - start).coerceAtLeast(1e-8)
                            PanelNumber(
                                control,
                                "%.2f".format(java.util.Locale.ROOT, value),
                                (((value as Double) - start) / span).toFloat(),
                                s.isApplyWhenRelease,
                                { p ->
                                    val raw = p * span
                                    (start + if (s.step > 0) (raw / s.step).roundToInt() * s.step else raw).coerceIn(s.range)
                                        .toString()
                                }
                            ) {
                                it.toDoubleOrNull()?.takeIf { n -> n.isFinite() }
                                    ?.let { n -> s.value = n.coerceIn(s.range) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelNumber(
    area: Bounds, value: String, fraction: Float, deferred: Boolean,
    format: (Float) -> String, update: (String) -> Unit
) {
    val fieldWidth = minOf(40f, area.width * 0.4f)
    val (slider, field) = ComposeLayout.row(area, listOf(area.width - fieldWidth - 4f, fieldWidth), 4f)
    val track = ComposeLayout.box(slider.padSides(2f), (slider.width - 4f).coerceAtLeast(1f), 6f, Alignment.Center)
    var draft by remember(value) { mutableStateOf<String?>(null) }
    var pressing by remember { mutableStateOf(false) }
    val scene = LocalScene.current
    val press = motion(if (pressing) 1f else 0f, 120L)
    Slider(slider, value, fraction, deferred, track, onDragChange = { pressing = it }, paint = { _, amount ->
        val centerX = track.x + track.width * amount
        // M3 slider handle: 4dp resting -> 2dp pressed, full-pill radius, 44dp height (scaled to 16f/3.5f/2f).
        val handleWidth = 3.5f - press * 1.5f
        val handleRadius = handleWidth / 2f
        val gap = handleRadius + 2f
        val activeWidth = (centerX - gap - track.x).coerceAtLeast(0f)
        if (activeWidth > 0f) {
            addRoundRect(track.x, track.y, activeWidth, track.height, 3f, 0f, 0f, 3f, MD3Theme.PRIMARY)
        }
        val inactiveStart = centerX + gap
        val inactiveWidth = (track.right() - inactiveStart).coerceAtLeast(0f)
        if (inactiveWidth > 0f) {
            addRoundRect(
                inactiveStart,
                track.y,
                inactiveWidth,
                track.height,
                0f,
                3f,
                3f,
                0f,
                MD3Theme.SECONDARY_CONTAINER
            )
        }
        val handle = ComposeLayout.box(slider, handleWidth, 16f, Alignment.CenterStart)
        fill(handle.copy(x = centerX - handleRadius), MD3Theme.PRIMARY, handleRadius)
    }) { update(format(it)) }
    Field(field, draft ?: value, value, submit = {
        draft?.let(update)
        draft = null
        scene.focus(null)
    }, dismiss = { draft = null; scene.focus(null) }, paint = { box, display, cursor ->
        fill(box, MD3Theme.filledFieldSurface(cursor != null, 0f), MD3Theme.CONTROL_RADIUS)
        dropdownText(
            box.padSides(2f), if (cursor == null) value else display, 6.4f,
            MD3Theme.filledFieldContent(cursor != null), Alignment.Center
        )
    }) { draft = it }
}

@Composable
internal fun RestrictedSetting(area: Bounds, setting: Setting<*>, name: String, font: Float, scale: Float) {
    val requirement = observe { setting.unsupportedLabel }
    val track =
        if (setting is BoolSetting) ComposeLayout.box(area, 22f * scale, 12f * scale, Alignment.CenterEnd) else null
    val line = if (track == null) area else ComposeLayout.box(
        area, area.width - track.width - 6f * scale,
        area.height, Alignment.CenterStart
    )
    Element(area, pickerClick { PlatformNoticeScreen.show(setting) }, {
        restrictedLabel(line, name, font, requirement, scale)
        if (track != null) {
            fill(track, MD3Theme.switchTrack(0f), track.height / 2)
            dropdownOutline(
                track, track.height / 2,
                MD3Theme.switchTrackOutlineWidth(0f) * scale, MD3Theme.switchTrackOutline(0f, 0f)
            )
            val knob = ComposeLayout.box(track.padSides(3.5f * scale), 6f * scale, 6f * scale, Alignment.CenterStart)
            fill(knob, MD3Theme.switchKnob(0f), knob.height / 2)
        }
    })
}

internal fun Canvas2D.restrictedLabel(
    area: Bounds, name: String, font: Float, requirement: String, scale: Float,
    badgeFont: Float = 5.3f, badgeHeight: Float = 12f,
) {
    val size = badgeFont * scale
    val width = minOf(textMetrics.getWidth(requirement, size) + 16f * scale, area.width * 0.65f)
    val gap = 3f * scale
    val [title, trailing] = ComposeLayout.row(area, listOf(area.width - width - gap, width), gap)
    val chip = ComposeLayout.box(trailing, width, badgeHeight * scale, Alignment.Center)
    dropdownText(title, name, font, MD3Theme.TEXT_MUTED)
    fill(chip, MD3Theme.withAlpha(MD3Theme.TERTIARY_CONTAINER, 255), chip.height / 2)
    dropdownText(chip.padSides(2f * scale), requirement, size, MD3Theme.ON_TERTIARY_CONTAINER, Alignment.Center)
}

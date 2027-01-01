package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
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
import java.awt.Color
import kotlin.math.roundToInt

@Composable
internal fun SettingResetButton(size: Float = 16f, keepFocusOnPress: Boolean = false, reset: () -> Unit) {
    val interaction = rememberHoverState()
    val hover = motion(if (interaction.hovered) 1f else 0f, 120L)
    Icon(
        modifier = Modifier
            .size(size.dp)
            .hoverable(interaction)
            .events(
                Events(
                    acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                    keepFocusOnPress = keepFocusOnPress,
                    click = reset
                )
            )
            .background(MD3Theme.hoverLayer(MD3Theme.PRIMARY, hover), (size / 2f).dp),
        glyph = IconMapping.RESTART_ALT,
        size = size * 0.68f,
        color = MD3Theme.lerp(MD3Theme.TEXT_SECONDARY, MD3Theme.PRIMARY, hover)
    )
}

@Composable
@NonRestartableComposable
internal fun Rows.Setting(s: Setting<*>) {
    val name = observe { s.displayName }
    val value = observe { s.value }
    item(s) { area ->
        val line = area.padding(horizontal = MD3Theme.ROW_CONTENT_INSET.dp)
        if (!observe { s.isSupported() }) {
            RestrictedSetting(
                modifier = line,
                setting = s,
                name = name,
                font = 7.2f,
                scale = 1f
            )
        } else when (s) {
            is EnumSetting<*> -> PanelEnumRow(
                modifier = area,
                name = name,
                setting = s,
                selected = value as Enum<*>
            )

            is StringListSetting, is RegistryListSetting<*> -> PickerRow(
                modifier = area,
                setting = s,
                name = name,
                value = (value as List<*>).size.toString()
            )

            is ColorSetting -> PanelColorRow(
                modifier = area,
                name = name,
                setting = s
            )

            else -> {
                val interaction = rememberHoverState()
                val hover = motion(if (interaction.hovered) 1f else 0f, 120L)
                val width = when (s) {
                    is BoolSetting -> MD3Theme.SWITCH_WIDTH
                    is KeybindSetting -> 56f
                    is IntSetting, is DoubleSetting -> 116f
                    is StringSetting -> 120f
                    else -> 0f
                }
                val surface = area.hoverable(interaction)
                val row = when (s) {
                    is ButtonSetting -> surface.clickable { s.value.run() }
                    is BoolSetting -> surface.clickable {
                        val next = !s.value
                        s.value = next
                        SoundManager.playInUi(if (next) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                    }

                    else -> surface
                }
                if (s is ButtonSetting) {
                    Text(
                        modifier = row.background(
                            MD3Theme.lerp(MD3Theme.SECONDARY_CONTAINER, MD3Theme.PRIMARY_CONTAINER, hover),
                            MD3Theme.CARD_RADIUS.dp
                        ),
                        text = name,
                        size = 7.2f,
                        color = MD3Theme.ON_SECONDARY_CONTAINER,
                        ellipsis = true,
                        horizontalInset = MD3Theme.ROW_CONTENT_INSET.dp
                    )
                } else Row(
                    modifier = row
                        .background(MD3Theme.rowSurface(hover), MD3Theme.CARD_RADIUS.dp)
                        .padding(horizontal = MD3Theme.ROW_CONTENT_INSET.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MarqueeText(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        text = name,
                        size = 7.2f,
                        color = MD3Theme.TEXT_PRIMARY
                    )
                    val trailing = Modifier.widthAtMost(width.dp, 0.66f)
                    val control = trailing.height(MD3Theme.CONTROL_HEIGHT.dp)
                    when (s) {
                        is BoolSetting -> PanelSwitch(
                            modifier = trailing.fillMaxHeight(),
                            enabled = value == true
                        ) {
                            val next = !s.value
                            s.value = next
                            SoundManager.playInUi(if (next) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                        }

                        is KeybindSetting -> Binding(
                            modifier = control,
                            code = value as Int,
                            size = 6.4f,
                            clearOnEscape = true
                        ) { s.value = it }

                        is StringSetting -> PanelField(
                            modifier = control,
                            value = value as String,
                            hint = name
                        ) { s.value = it }

                        is IntSetting -> {
                            val start = s.range.first
                            val span = (s.range.last - start).coerceAtLeast(1)
                            val step = s.step.coerceAtLeast(1)
                            PanelNumber(
                                modifier = control,
                                value = value.toString(),
                                fraction = ((value as Int) - start).toFloat() / span,
                                deferred = s.isApplyWhenRelease,
                                format = { p ->
                                    (start + (p * span / step).roundToInt() * step).coerceIn(s.range).toString()
                                }
                            ) { it.toIntOrNull()?.let { n -> s.value = n.coerceIn(s.range) } }
                        }

                        is DoubleSetting -> {
                            val start = s.range.start
                            val span = (s.range.endInclusive - start).coerceAtLeast(1e-8)
                            PanelNumber(
                                modifier = control,
                                value = "%.2f".format(java.util.Locale.ROOT, value),
                                fraction = (((value as Double) - start) / span).toFloat(),
                                deferred = s.isApplyWhenRelease,
                                format = { p ->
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
                    if (s is IntSetting || s is DoubleSetting || s is StringSetting) {
                        SettingResetButton { s.reset() }
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelNumber(
    modifier: Modifier = Modifier,
    value: String,
    fraction: Float,
    deferred: Boolean,
    format: (Float) -> String,
    update: (String) -> Unit
) {
    var draft by remember(value) { mutableStateOf<String?>(null) }
    var pressing by remember { mutableStateOf(false) }
    val scene = LocalScene.current
    val press = motion(if (pressing) 1f else 0f, 120L)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Slider(
            modifier = Modifier.weight(1f),
            progress = fraction,
            deferred = deferred,
            trackInset = 2f,
            onDragChange = { pressing = it },
            update = { update(format(it)) }
        ) { amount ->
            PanelSliderTrack(
                modifier = Modifier.fillMaxSize(),
                amount = amount,
                press = press
            )
        }
        Field(
            modifier = Modifier.widthAtMost(40.dp, 0.4f),
            value = draft ?: value,
            hint = value,
            submit = {
                draft?.let(update)
                scene.focus(null)
            },
            onFocusChange = { focused -> if (!focused) draft = null },
            content = { display, cursor ->
                val focused = cursor != null
                Text(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MD3Theme.filledFieldSurface(focused, 0f), MD3Theme.CONTROL_RADIUS.dp),
                    text = if (focused) display else value,
                    size = 6.4f,
                    color = MD3Theme.filledFieldContent(focused),
                    ellipsis = true,
                    horizontalInset = 2.dp
                )
            }
        ) { draft = it }
    }
}

@Composable
private fun PanelSliderTrack(
    modifier: Modifier = Modifier,
    amount: Float,
    press: Float,
) {
    Canvas(modifier = modifier) { slider ->
        val track =
            ComposeLayout.box(slider.padSides(2f), (slider.width - 4f).coerceAtLeast(1f), 6f, Alignment.Center)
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
    }
}

@Composable
internal fun RestrictedSetting(
    modifier: Modifier = Modifier,
    setting: Setting<*>,
    name: String,
    font: Float,
    scale: Float
) {
    val requirement = observe { setting.unsupportedLabel }
    Row(
        modifier = modifier
            .fillMaxSize()
            .clickable { PlatformNoticeScreen.show(setting) },
        horizontalArrangement = Arrangement.spacedBy((6f * scale).dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingLabel(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            name = name,
            size = font,
            color = MD3Theme.TEXT_MUTED,
            requirement = requirement,
            scale = scale
        )
        if (setting is BoolSetting) {
            val radius = (6f * scale).dp
            Box(
                modifier = Modifier
                    .size((22f * scale).dp, (12f * scale).dp)
                    .background(MD3Theme.switchTrack(0f), radius)
                    .border(
                        (MD3Theme.switchTrackOutlineWidth(0f) * scale).dp,
                        MD3Theme.switchTrackOutline(0f, 0f),
                        radius
                    )
                    .padding(horizontal = (3.5f * scale).dp),
                contentAlignment = Alignment.CenterStart
            ) {
                RoundRect(
                    modifier = Modifier.size((6f * scale).dp),
                    color = MD3Theme.switchKnob(0f),
                    radius = (3f * scale).dp
                )
            }
        }
    }
}

/** 仅受限选项显示提示徽标，最长占行宽的 65%，其余空间留给名称。 */
@Composable
internal fun SettingLabel(
    modifier: Modifier = Modifier,
    name: String,
    size: Float,
    color: Color,
    requirement: String? = null,
    scale: Float = 1f,
    badgeFont: Float = 5.3f,
    badgeHeight: Float = 12f,
) {
    if (requirement == null) {
        MarqueeText(
            modifier = modifier,
            text = name,
            size = size,
            color = color,
            scale = scale
        )
        return
    }
    val font = badgeFont * scale
    val width = observe { textMetrics.getWidth(requirement, font) } + 16f * scale
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy((3f * scale).dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MarqueeText(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            text = name,
            size = size,
            color = MD3Theme.TEXT_MUTED,
            scale = scale
        )
        Text(
            modifier = Modifier
                .widthAtMost(width.dp, 0.65f)
                .height((badgeHeight * scale).dp)
                .background(MD3Theme.TERTIARY_CONTAINER, (badgeHeight * scale / 2).dp),
            text = requirement,
            size = font,
            color = MD3Theme.ON_TERTIARY_CONTAINER,
            ellipsis = true,
            horizontalInset = (2f * scale).dp
        )
    }
}

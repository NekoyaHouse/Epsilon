package com.github.epsilon.gui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.settings.impl.ColorSetting
import java.awt.Color

// 按完整的 RGB 或 RGBA 行预留空间，切换彩虹时保持弹窗高度。
internal fun ColorSetting.panelPickerHeight(): Float {
    val header = 16f + 34f + 8f + RAINBOW_ROW_HEIGHT
    val channel = 4f + 18f
    return header + channel * (if (isAllowAlpha()) 4 else 3)
}

@Composable
internal fun PanelColorPicker(modifier: Modifier = Modifier, setting: ColorSetting, rainbow: Boolean) {
    val editor = remember(setting) { ColorEditor(setting) }
    val color = observe { editor.color }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ColorPreview(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp),
            channels = editor.channels,
            color = setting.previewColor(color, rainbow)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipRainbowControls(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            RainbowControls(
                setting, rainbow, 1f, MD3Theme.TEXT_PRIMARY,
                MD3Theme.SURFACE_CONTAINER_HIGHEST, MD3Theme.PRIMARY
            )
            for (channel in editor.channels) {
                if (rainbow && channel != Channel.A) continue
                key(channel) {
                    PanelChannel(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(18.dp),
                        editor = editor,
                        channel = channel,
                        value = channel.read(color)
                    )
                }
            }
        }
    }
}

@Composable
internal fun PanelColorRow(modifier: Modifier = Modifier, name: String, setting: ColorSetting) {
    val open = LocalOpenPicker.current
    val interaction = rememberHoverState()
    val hover = panelHover(interaction)
    val swatch = remember { LayoutCoordinates() }
    val color = setting.previewColor(observe { setting.baseColor }, observe { setting.rainbow })
    Box(
        modifier = modifier
            .hoverable(interaction)
            .clickable { open(setting, swatch.bounds) }
            .background(MD3Theme.rowSurface(hover), 5.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        ListItemText(
            modifier = Modifier.fillMaxSize(),
            text = name,
            size = 7.2f,
            color = MD3Theme.TEXT_PRIMARY
        )
        RoundRect(
            modifier = Modifier
                .padding(0.dp, 0.dp, MD3Theme.ROW_TRAILING_INSET.dp, 0.dp)
                .size(12.dp)
                .track(swatch)
                .background(MD3Theme.SURFACE_CONTAINER_HIGHEST, 5.dp)
                .background(color, 5.dp),
            color = MD3Theme.withAlpha(MD3Theme.OUTLINE_SOFT, 58),
            radius = 5.dp
        )
    }
}

@Composable
private fun ColorPreview(modifier: Modifier = Modifier, channels: List<Channel>, color: Color) {
    val hex = channels.joinToString("", prefix = "#") { "%02X".format(it.read(color)) }
    val format = channels.joinToString("") { it.name }
    val light = MD3Theme.isLightTheme()
    val surface = if (light) MD3Theme.SURFACE_CONTAINER_HIGH else MD3Theme.SURFACE_CONTAINER
    Row(modifier = modifier.background(surface, 10.dp)) {
        Box(
            modifier = Modifier
                .width(40.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(24.dp)) { swatch ->
                fill(swatch, if (light) MD3Theme.SURFACE_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGHEST, 8f)
                if (Channel.A in channels) {
                    val grid = swatch.inset(2f)
                    repeat(5) { y ->
                        repeat(5) { x ->
                            val cell =
                                if ((x + y) % 2 == 0) MD3Theme.SURFACE_CONTAINER_HIGH else MD3Theme.SURFACE_CONTAINER
                            addRect(grid.x + x * 4f, grid.y + y * 4f, 4f, 4f, cell)
                        }
                    }
                }
                fill(swatch, color, 8f)
                fill(swatch, MD3Theme.withAlpha(MD3Theme.OUTLINE_SOFT, 72), 8f)
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = hex,
                size = 6.8f,
                color = MD3Theme.TEXT_PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp),
                alignment = Alignment.CenterStart
            )
            Text(
                text = format,
                size = 5.5f,
                color = MD3Theme.TEXT_SECONDARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp),
                alignment = Alignment.CenterStart
            )
        }
    }
}

@Composable
private fun PanelChannel(modifier: Modifier = Modifier, editor: ColorEditor, channel: Channel, value: Int) {
    val interaction = rememberHoverState()
    val hovered = interaction.hovered
    var dragging by remember { mutableStateOf(false) }
    val indicator = motion(if (hovered || dragging) 1f else 0f, 120L)
    val position = remember { LayoutCoordinates() }
    Row(
        modifier = modifier
            .hoverable(interaction)
            .drawBehind { row ->
                val track = position.bounds
                val x = track.x + track.width * value / 255f
                val light = MD3Theme.isLightTheme()
                val surface = if (!hovered) MD3Theme.SURFACE_CONTAINER else if (light)
                    MD3Theme.SURFACE_CONTAINER_HIGHEST else MD3Theme.SURFACE_CONTAINER_HIGH
                fill(row, surface, 8f)
                val accent = when (channel) {
                    Channel.R -> Color(239, 83, 80)
                    Channel.G -> Color(102, 187, 106)
                    Channel.B -> Color(66, 165, 245)
                    Channel.A -> MD3Theme.PRIMARY
                }
                fill(track, if (light) MD3Theme.SURFACE_CONTAINER_HIGH else MD3Theme.SURFACE_CONTAINER_HIGHEST)
                if (value > 0) fill(track.copy(width = x - track.x), accent)
                fill(Bounds(x - 2f, track.y - 4f, 4f, 12f), MD3Theme.ON_PRIMARY_CONTAINER, 2f)
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            modifier = Modifier
                .width(18.dp)
                .fillMaxHeight(),
            text = channel.name,
            size = 6.2f,
            color = if (MD3Theme.isLightTheme()) MD3Theme.TEXT_MUTED else MD3Theme.TEXT_SECONDARY
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(14.dp)
                .events(editor.trackEvents(channel, position) { dragging = it }),
            contentAlignment = Alignment.Center
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .track(position)
            )
            if (indicator > 0.01f) Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .outset(32.dp)
            ) {
                val track = position.bounds
                val x = track.x + track.width * value / 255f
                val bubble = Bounds(x - 16f, track.y - 26f - (1f - indicator) * 4f, 32f, 16f)
                val label =
                    ComposeLayout.box(bubble, textMetrics.getWidth(value.toString(), 5.7f) + 12f, 16f, Alignment.Center)
                val alpha = (255 * indicator).toInt()
                fill(label, MD3Theme.withAlpha(MD3Theme.INVERSE_SURFACE, alpha), 8f)
                caption(label, value.toString(), 5.7f, MD3Theme.withAlpha(MD3Theme.INVERSE_ON_SURFACE, alpha))
            }
        }
        Box(
            modifier = Modifier
                .width(30.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            ChannelInput(
                modifier = Modifier.size(18.dp, 16.dp),
                editor = editor,
                channel = channel,
                live = false
            ) { text, focused ->
                val base = if (MD3Theme.isLightTheme()) MD3Theme.SURFACE_CONTAINER else MD3Theme.SURFACE_CONTAINER_HIGH
                val surface = if (focused) MD3Theme.INVERSE_SURFACE
                else MD3Theme.lerp(base, MD3Theme.SURFACE_CONTAINER_HIGHEST, 0.85f)
                Text(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(surface, 6.dp),
                    text = text,
                    size = 5.5f,
                    color = if (focused) MD3Theme.INVERSE_ON_SURFACE else MD3Theme.TEXT_PRIMARY
                )
            }
        }
    }
}

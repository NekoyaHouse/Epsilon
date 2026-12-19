package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.dropdown.padSides
import com.github.epsilon.gui.panel.PanelColorPicker
import com.github.epsilon.gui.screen.PlatformNoticeScreen
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants

internal val LocalOpenPicker = staticCompositionLocalOf<(Setting<*>, Bounds) -> Unit> { error("Missing setting popup host") }

/** 弹窗与滚动列表同级，避免继承列表的裁剪区域和滚动事件。 */
@Composable
internal fun SettingPopupHost(viewport: Bounds, panel: Bounds? = null, content: @Composable () -> Unit) {
    var popup by remember { mutableStateOf<Pair<Setting<*>, Bounds>?>(null) }
    val scene = LocalScene.current
    val open = remember { { setting: Setting<*>, anchor: Bounds -> popup = setting to anchor } }
    CompositionLocalProvider(LocalOpenPicker provides open) { content() }
    val (setting, anchor) = popup ?: return
    val dismiss = remember { { popup = null } }
    DisposableEffect(scene) {
        val previous = scene.shortcuts
        val typing = scene.typeAhead
        scene.typeAhead = {}
        scene.shortcuts = {
            if (it.key() == InputConstants.KEY_ESCAPE) dismiss()
            true
        }
        onDispose {
            scene.shortcuts = previous
            scene.typeAhead = typing
        }
    }
    CompositionLocalProvider(LocalEntrance provides Entrance.None) {
        Element(viewport, Events(press = { _, _ -> dismiss() }, scroll = {}))
    }
    val progress = motion(1f, 160L)
    val frame = panel ?: viewport
    val size = when (setting) {
        is StringListSetting -> ComposeLayout.box(frame.inset(if (panel == null) 14f else 12f),
            300f, if (panel == null) 260f else 220f, Alignment.Center)
        is RegistryListSetting<*> -> ComposeLayout.box(frame.inset(if (panel == null) 14f else 12f),
            360f, if (panel == null) 300f else 246f, Alignment.Center)
        is ColorSetting -> anchored(frame, anchor, 156f, if (setting.isAllowAlpha()) 154f else 130f)
        is EnumSetting<*> -> anchored(frame, anchor, maxOf(108f, anchor.width + 24f), minOf(5, setting.modes.size) * 24f + 12f)
        else -> error("Unsupported popup setting")
    }
    val card = size.at(Offset(size.x, size.y - (1f - progress) * 6f), frame)
    val radius = MD3Theme.CARD_RADIUS.toFloat()
    val blur = MD3Theme.POPUP_SHADOW_BLUR
    Element(card.inset(-blur), paint = {
        addShadow(card.x, card.y, card.width, card.height, radius, blur,
            MD3Theme.withAlpha(MD3Theme.SHADOW, (MD3Theme.POPUP_SHADOW_ALPHA * progress).toInt()))
        fill(card, MD3Theme.withAlpha(MD3Theme.SURFACE_CONTAINER_LOW, 255), radius)
    })
    Element(card, Events(press = { _, _ -> })) {
        when (setting) {
            is ColorSetting -> PanelColorPicker(card, setting)
            is EnumSetting<*> -> EnumPicker(card.inset(6f), setting, dismiss)
            is StringListSetting -> StringPicker(card.inset(8f), setting, dismiss)
            is RegistryListSetting<*> -> RegistryPicker(card.inset(8f), setting, dismiss)
        }
    }
}

private fun anchored(frame: Bounds, anchor: Bounds, width: Float, height: Float): Bounds {
    val limit = frame.inset(MD3Theme.PANEL_VIEWPORT_INSET)
    val size = ComposeLayout.box(limit, width, height, Alignment.TopStart)
    val below = anchor.bottom() + 4f
    val top = if (below + size.height <= limit.bottom()) below else anchor.y - size.height - 4f
    return size.at(Offset(anchor.right() - size.width, top), limit)
}

internal fun pickerClick(action: () -> Unit) = Events(
    acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
    press = { _, _ -> action() },
)

@Composable
internal fun PickerRow(area: Bounds, setting: Setting<*>, name: String, value: String) {
    val open = LocalOpenPicker.current
    val hover = motion(if (pointerPosition() in area) 1f else 0f, 120L)
    val line = ComposeLayout.box(area, area.width - MD3Theme.ROW_TRAILING_INSET, area.height, Alignment.CenterStart)
    val width = (textMetrics.getWidth(value, 6f) + 20f).coerceAtLeast(34f).coerceAtMost(line.width * 0.55f)
    val (title, end) = ComposeLayout.row(line, listOf(line.width - width, width), 0f)
    val chip = ComposeLayout.box(end, width, 16f, Alignment.Center)
    Element(area, pickerClick { open(setting, chip) }, { fill(it, MD3Theme.rowSurface(hover)) }) {
        Element(title, paint = { label(it, name, MD3Theme.TEXT_PRIMARY, 7.2f) })
        Element(chip, paint = {
            fill(it, MD3Theme.SECONDARY_CONTAINER, 8f)
            caption(it, value, 6f, MD3Theme.ON_SECONDARY_CONTAINER)
        })
    }
}

@Composable
private fun EnumPicker(area: Bounds, setting: EnumSetting<*>, dismiss: () -> Unit) {
    val selected = observe { setting.value }
    val rows = Rows(spacing = 0f, itemHeight = 24f)
    for (mode in setting.modes) rows.item(mode) { row ->
        val active = mode == selected
        val supported = setting.isModeSupportedUnchecked(mode)
        val hovered = pointerPosition() in row
        val slot = ComposeLayout.box(row, row.width, 22f, Alignment.Center)
        Element(slot, pickerClick {
            dismiss()
            if (supported) setting.setMode(mode.name) else PlatformNoticeScreen.showOption(setting, mode)
        }, {
            if (active) fill(it, MD3Theme.SECONDARY_CONTAINER)
            else if (hovered) fill(it, MD3Theme.SURFACE_CONTAINER_HIGH)
            val prefix = if (active) "✓  " else ""
            val title = prefix + setting.getTranslatedValueUnchecked(mode)
            if (supported) label(it, title, if (active) MD3Theme.ON_SECONDARY_CONTAINER else MD3Theme.TEXT_PRIMARY, 6.5f)
            else restrictedLabel(it.padSides(5f), title, 6.5f, Tr.PlatformOnly.BADGE.getTranslatedName(), 1f)
        })
    }
    PlaceRows(area, rows, scrollbarSpace = 6f, scrollStep = 24f)
}

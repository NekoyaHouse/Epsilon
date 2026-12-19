package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.dropdown.dropdownOutline
import com.github.epsilon.gui.panel.PanelColorPicker
import com.github.epsilon.gui.panel.PanelEnumMenu
import com.github.epsilon.gui.panel.enumMenuHeight
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.settings.Setting
import com.github.epsilon.settings.impl.*
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent
import kotlin.math.roundToInt

internal val LocalOpenPicker = staticCompositionLocalOf<(Setting<*>, Bounds) -> Unit> { error("Missing setting popup host") }
internal val LocalActivePicker = compositionLocalOf<Setting<*>?> { null }

/** 弹窗与滚动列表同级，避免继承列表的裁剪区域和滚动事件。 */
@Composable
internal fun SettingPopupHost(
    viewport: Bounds, panel: Bounds? = null, pixelScale: Double = 1.0, content: @Composable () -> Unit,
) {
    var popup by remember { mutableStateOf<Pair<Setting<*>, Bounds>?>(null) }
    val open = remember { { setting: Setting<*>, anchor: Bounds -> popup = setting to anchor } }
    val active = popup
    val progress = if (active != null) motion(1f, 160L) else 0f
    val card = active?.let { (setting, anchor) ->
        val bounds = popupBounds(viewport, panel, setting, anchor, progress)
        if (setting is EnumSetting<*>) bounds.alignMenuToPixels(pixelScale) else bounds
    }
    // 仅屏蔽弹窗下方的悬停，包括内边距和选项间隙。弹窗自身仍读取真实指针。
    CompositionLocalProvider(
        LocalOpenPicker provides open,
        LocalActivePicker provides active?.first,
        LocalHoverBlocker provides card?.let(LocalEntrance.current::map),
    ) { content() }
    if (active == null || card == null) return
    val (setting, anchor) = active
    val dismiss = remember { { popup = null } }
    if (setting !is EnumSetting<*>) PopupShortcuts(dismiss)
    CompositionLocalProvider(LocalEntrance provides Entrance.None) {
        Element(viewport, Events(press = { _, _ -> dismiss() }, scroll = {}))
    }
    if (setting is EnumSetting<*>) {
        PanelEnumMenu(card, anchor, setting, progress, dismiss)
        return
    }
    PopupCard(card, progress) {
        when (setting) {
            is ColorSetting -> PanelColorPicker(card, setting)
            is StringListSetting -> StringPicker(card.inset(8f), setting, dismiss)
            is RegistryListSetting<*> -> RegistryPicker(card.inset(8f), setting, dismiss)
        }
    }
}

private fun Bounds.alignMenuToPixels(scale: Double): Bounds {
    fun snap(value: Float) = ((value * scale).roundToInt() / scale).toFloat()
    val left = snap(x)
    val top = -snap(-y)
    return Bounds(left, top, snap(right()) - left, -snap(-bottom()) - top)
}

private fun popupBounds(viewport: Bounds, panel: Bounds?, setting: Setting<*>, anchor: Bounds, progress: Float): Bounds {
    val frame = panel ?: viewport
    val size = when (setting) {
        is StringListSetting -> ComposeLayout.box(frame.inset(if (panel == null) 14f else 12f),
            300f, if (panel == null) 260f else 220f, Alignment.Center)
        is RegistryListSetting<*> -> ComposeLayout.box(frame.inset(if (panel == null) 14f else 12f),
            360f, if (panel == null) 300f else 246f, Alignment.Center)
        is ColorSetting -> anchored(frame, anchor, 156f, if (setting.isAllowAlpha()) 154f else 130f)
        is EnumSetting<*> -> return anchored(frame, anchor, maxOf(108f, anchor.width + 24f),
            enumMenuHeight(frame, anchor, setting.modes.size))
        else -> error("Unsupported popup setting")
    }
    return size.at(Offset(size.x, size.y - (1f - progress) * 6f), frame)
}

@Composable
internal fun PopupCard(card: Bounds, progress: Float, menu: Boolean = false, content: @Composable () -> Unit) {
    val radius = if (menu) MD3Theme.SECTION_RADIUS.toFloat() else MD3Theme.CARD_RADIUS.toFloat()
    val blur = MD3Theme.POPUP_SHADOW_BLUR
    Element(card.inset(-blur), paint = {
        addShadow(card.x, card.y, card.width, card.height, radius, blur,
            MD3Theme.withAlpha(MD3Theme.SHADOW, (MD3Theme.POPUP_SHADOW_ALPHA * progress).toInt()))
        val surface = if (menu) MD3Theme.SURFACE_CONTAINER else MD3Theme.SURFACE_CONTAINER_LOW
        fill(card, MD3Theme.withAlpha(surface, 255), radius)
        if (menu) dropdownOutline(card, radius, 0.5f, MD3Theme.OUTLINE_SOFT)
    })
    Element(card, Events(press = { _, _ -> }), content = content)
}

/** 弹窗独占快捷键和字符输入，关闭时还原宿主的处理器。 */
@Composable
internal fun PopupShortcuts(dismiss: () -> Unit, onKey: (KeyEvent) -> Unit = {}) {
    val scene = LocalScene.current
    val handle by rememberUpdatedState(onKey)
    DisposableEffect(scene, dismiss) {
        val previous = scene.shortcuts
        val typing = scene.typeAhead
        scene.typeAhead = {}
        scene.shortcuts = {
            if (it.isEscape) dismiss() else handle(it)
            true
        }
        onDispose {
            scene.shortcuts = previous
            scene.typeAhead = typing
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

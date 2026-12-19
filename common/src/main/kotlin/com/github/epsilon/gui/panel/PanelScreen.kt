package com.github.epsilon.gui.panel

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.Constants
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.shaders.BlurShader
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.theme.MD3Theme as T

object PanelScreen : ComposeScreen("PanelGui") {
    private var window by mutableStateOf<Bounds?>(null)
    private var focusBounds: Bounds? = null
    private var focusBlur = 0f

    internal override fun finishFrame(target: LuminRenderSystem.LuminRenderTarget) {
        val box = focusBounds ?: return
        val previous = LuminRenderSystem.getActiveTarget()
        try {
            LuminRenderSystem.setActiveTarget(target)
            BlurShader.render(target, box.x, box.y, box.width, box.height, 0f, focusBlur, preserveAlpha = true)
        } finally {
            LuminRenderSystem.setActiveTarget(previous)
        }
    }

    private var category by mutableStateOf<Category?>(Category.COMBAT)
    private var expanded by mutableStateOf(false)
    private var selected by mutableStateOf<Module?>(null)
    private var clientTab by mutableIntStateOf(0)

    fun openClientSettings() = apply {
        category = null
        clientTab = 0
    }

    @Composable
    internal override fun Content(bounds: Bounds) {
        val inset = bounds.inset(6f)
        val space = minOf(HEADER_HEIGHT, inset.height)
        val limit = inset.copy(y = inset.y + space, height = inset.height - space)
        val area = (window ?: panelBounds(bounds)).let {
            it.copy(width = minOf(it.width, limit.width), height = minOf(it.height, limit.height))
                .at(Offset(it.x, it.y), limit)
        }
        val mode = remember { ClientSetting.panelEntranceAnimation }
        val progress = if (mode == ClientSetting.PanelEntranceAnimation.None) 1f else motion(1f, 360L)
        val remaining = 1f - progress
        val entrance = when (mode) {
            ClientSetting.PanelEntranceAnimation.Focus ->
                Entrance.centered(area, 1f - remaining * 0.08f, remaining * 14f, progress)

            ClientSetting.PanelEntranceAnimation.Slide -> Entrance(y = remaining * 32f, alpha = progress)
            else -> Entrance(alpha = progress)
        }
        val dragZone = Bounds(area.x, area.y - space, area.width, space)
        val windowBounds = area.copy(y = dragZone.y, height = area.height + space)
        SideEffect {
            focusBounds = if (mode == ClientSetting.PanelEntranceAnimation.Focus && remaining > 0f)
                entrance.map(windowBounds.inset(-T.PANEL_SHADOW_BLUR)) else null
            focusBlur = remaining * 12f
        }
        Element(
            bounds,
            Events(press = { at, _ -> if (at !in entrance.map(windowBounds) && ClientSetting.closeOnOutside) onClose() })
        )
        CompositionLocalProvider(LocalEntrance provides entrance) {
            val pixelScale = LuminRenderSystem.getGuiScale()
            SettingPopupHost(bounds, area, pixelScale) {
                // 拖动热区始终在面板上方，动画只扩展外框，内容布局始终使用 area。
                var moving by remember { mutableStateOf(false) }
                val move = motion(if (pointerPosition() in dragZone || moving) 1f else 0f, 120L)
                val rise = space * move
                val frame = area.copy(y = area.y - rise, height = area.height + rise)
                val blur = T.PANEL_SHADOW_BLUR
                Element(frame.inset(-blur), paint = {
                    addShadow(
                        frame.x, frame.y, frame.width, frame.height, T.PANEL_RADIUS.toFloat(), blur,
                        T.withAlpha(T.SHADOW, T.PANEL_SHADOW_ALPHA)
                    )
                    fill(frame, T.SURFACE, T.PANEL_RADIUS.toFloat())
                })
                val reveal = expansion(expanded, 240L)
                val current = category
                val columns = panelColumns(area, reveal, current == null)
                columns.forEach { slot ->
                    Element(
                        slot,
                        paint = { fill(it, T.SURFACE_DIM, T.SECTION_RADIUS.toFloat()) })
                }
                Rail(columns.first(), current, reveal, {
                    expanded = !expanded
                    SoundManager.playInUi(if (expanded) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                }) {
                    category = it
                    selected = null
                }
                if (current == null) ClientTabs(columns[1], clientTab) { clientTab = it }
                else key(current) {
                    var query by remember { mutableStateOf("") }
                    val data = filtered(current, query)
                    val module = selected?.takeIf { it in data } ?: data.firstOrNull()
                    ModuleList(columns[1], current.getName(), query, { query = it }, data, module) { selected = it }
                    key(module) { ModuleDetail(columns[2], module, pixelScale) }
                }
                WindowHandles(area, dragZone, limit, move, { moving = it }) { window = it }
            }
        }
    }
}

@Composable
private fun WindowHandles(
    area: Bounds, dragZone: Bounds, limit: Bounds, move: Float,
    onMoving: (Boolean) -> Unit, update: (Bounds) -> Unit,
) {
    // 从按下时的窗口和指针计算总位移，越过边界再拖回时保持抓取点。
    var start by remember { mutableStateOf(area) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    fun handle(resize: Boolean) = Events(
        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
        press = { at, _ ->
            start = area
            pointer = at
            onMoving(!resize)
        },
        release = { onMoving(false) },
        drag = { at, _ ->
            val delta = at - pointer
            update(if (resize) start.resizePanel(delta, limit)
                else start.at(Offset(start.x, start.y) + delta, limit))
        },
    )
    val grip = Bounds(area.right() - 10f, area.bottom() - 10f, 10f, 10f)
    val resize = panelHover(grip)
    Element(dragZone, handle(false), paint = {
        if (move > 0f) {
            val height = it.height * move
            val header = it.copy(y = area.y - height, height = height)
            val bar = ComposeLayout.box(header, 36f * move, 2.5f, Alignment.Center)
            fill(bar, T.withAlpha(T.OUTLINE, (220 * move).toInt()), 1.25f)
        }
    })
    Element(grip, handle(true), paint = {
        if (resize > 0f) {
            val color = T.withAlpha(T.OUTLINE, (240 * resize).toInt())
            for (i in -1..1) {
                val offset = i * 2.5f * resize
                fill(Bounds(it.right() - 6.5f - offset, it.y + 3.5f + offset, 2f, 2f), color, 1f)
            }
        }
    })
}

private const val HEADER_HEIGHT = 13f

internal fun Bounds.resizePanel(delta: Offset, limit: Bounds): Bounds {
    val w = (width + delta.x).coerceAtLeast(468f).coerceAtMost(limit.right() - x)
    val h = (height + delta.y).coerceAtLeast(260f).coerceAtMost(limit.bottom() - y)
    return copy(width = w, height = h)
}

internal fun panelBounds(bounds: Bounds): Bounds = ComposeLayout.box(
    bounds.inset(6f),
    (bounds.width * 0.56f).coerceIn(528f, 584f),
    (bounds.height * 0.56f).coerceIn(300f, 324f),
    Alignment.Center,
)

internal fun panelColumns(area: Bounds, reveal: Float, client: Boolean): List<Bounds> {
    val inner = area.inset(T.OUTER_PADDING)
    val gap = T.SECTION_GAP
    val rail =
        minOf(T.RAIL_COLLAPSED_WIDTH + (T.RAIL_EXPANDED_WIDTH - T.RAIL_COLLAPSED_WIDTH) * reveal, inner.width * 0.32f)
    val list = minOf(164f, area.width * 0.292f)
    val rest = inner.width - gap - rail
    return ComposeLayout.row(inner, if (client) listOf(rail, rest) else listOf(rail, list, rest - gap - list), gap)
}

@Composable
private fun Rail(area: Bounds, category: Category?, progress: Float, toggle: () -> Unit, choose: (Category?) -> Unit) {
    val inner = area.inset(5f)
    val entries = Category.entries + listOf(null)
    val (header, body) = ComposeLayout.column(inner, listOf(34f, (inner.height - 38f).coerceAtLeast(0f)), 4f)
    val gaps = 4f * (entries.size - 1)
    val height = minOf(34f, ((body.height - gaps) / entries.size).coerceAtLeast(0f))
    val buttons = ComposeLayout.column(body, List(entries.size - 1) { height }, 4f) +
            ComposeLayout.box(body, body.width, height, Alignment.BottomStart)
    val target = buttons[entries.indexOf(category)]
    val y = motion(target.y - area.y, 200L, start = target.y - area.y)
    val itemRadius = T.CARD_RADIUS.toFloat()
    Element(area) {
        val (menu, brand) = ComposeLayout.row(header, listOf(32f, inner.width - 33f), 1f)
        val hit = ComposeLayout.box(menu, 28f, 28f, Alignment.TopCenter)
        PanelIcon(hit, IconChars.MENU, false, toggle)
        if (progress > 0f) Element(brand, paint = {
            val (title, version) = ComposeLayout.column(it, listOf(14f, 10f), 1f)
            val alpha = (255 * progress).toInt()
            dropdownText(title, Constants.NAME, 8.3f, T.withAlpha(T.TEXT_PRIMARY, alpha))
            dropdownText(version, Constants.VERSION, 5.5f, T.withAlpha(T.TEXT_SECONDARY, alpha))
        })
        if (progress > 0f) Element(
            ComposeLayout.box(header, inner.width * progress, 1f, Alignment.BottomCenter),
            paint = { fill(it, T.withAlpha(T.OUTLINE, (48 * progress).toInt())) })
        Element(target.copy(y = area.y + y), paint = { fill(it, T.SECONDARY_CONTAINER, itemRadius) })
        entries.forEachIndexed { i, item ->
            val slot = buttons[i]
            val hover = panelHover(slot)
            val count = if (item != null && progress > 0f) observe {
                ModuleManager.getModules().count { it.category == item }
            } else 0
            Element(slot, pickerClick { choose(item) }, {
                val color = if (category == item) T.ON_SECONDARY_CONTAINER else T.TEXT_SECONDARY
                fill(it, T.stateLayer(T.TEXT_PRIMARY, hover, 18), itemRadius)
                val icon = ComposeLayout.box(it, 32f, it.height, Alignment.CenterStart)
                caption(icon, item?.icon ?: IconChars.SETTINGS, 11.9f, color, icon = true)
                if (progress > 0f) {
                    val label = ComposeLayout.box(it, it.width - 33f, it.height, Alignment.CenterEnd)
                    val text = T.withAlpha(color, (progress * 255).toInt())
                    val (name, badge) = ComposeLayout.row(label, listOf(label.width - 22f, 22f), 0f)
                    dropdownText(
                        if (item == null) label else name,
                        item?.getName() ?: Tr.Gui.CLIENT_SETTINGS.getTranslatedName(),
                        6.6f,
                        text
                    )
                    if (item != null) caption(badge, count.toString(), 6.2f, text)
                }
            })
        }
    }
}

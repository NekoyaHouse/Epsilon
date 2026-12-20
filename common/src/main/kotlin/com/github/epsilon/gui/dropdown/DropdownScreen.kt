package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.Constants
import com.github.epsilon.graphics.render2d.Render2DTexture
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.managers.AssetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent
import java.awt.Color
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

object DropdownScreen : ComposeScreen("DropdownGui") {
    @Composable
    internal override fun Content(bounds: Bounds) {
        SettingPopupHost(bounds) {
            DropdownMouseShortcut(bounds, observe { ClientSetting.guiKeybind }, ::onClose) {
                WorkspaceContent(bounds)
            }
        }
    }

    @Composable
    private fun WorkspaceContent(bounds: Bounds) {
        val host = LocalScene.current
        val searchId = remember { Any() }
        var query by remember { mutableStateOf("") }
        val panels = remember {
            val ids = listOf("main") + Category.entries.map { "category:$it" } + listOf("friend", "config")
            ids.map { id ->
                DropdownPanel(id).apply {
                    isOpened = id == "main"
                    isVisible = isOpened
                }
            }.also {
                DropdownLayoutState.load(it)
                it.first().isVisible = true
            }
        }
        val order = remember { panels.toMutableStateList() }
        DisposableEffect(host) {
            host.shortcuts = { event ->
                when {
                    event.key() == InputConstants.KEY_F && event.hasControlDown() -> {
                        host.focus(host.root.findFocus(searchId))
                        true
                    }

                    event.isEscape && query.isNotEmpty() -> {
                        if (!event.repeat()) query = ""
                        true
                    }

                    else -> event.handleDropdownClose(ClientSetting.guiKeybind, ::onClose)
                }
            }
            onDispose {
                host.shortcuts = null
                DropdownLayoutState.save(panels)
            }
        }
        val inner = bounds.inset(minOf(DropdownTheme.PANEL_MARGIN_X, bounds.height * 0.045f))
        val search = ComposeLayout.box(inner, 200f, 20f, Alignment.BottomStart)
        val workspace = inner.copy(height = (search.y - inner.y - 4f).coerceAtLeast(0f))
        val entrance = remember { DropdownEntrance(panels) }
        val time = entrance.time()
        val overlay = entrance.transform(bounds, entrance.progress(time))
        val visible = panels.filter { it.isVisible }
        val maxHeight = bounds.height * observe { ClientSetting.dropdownHeightPercent } / 100f
        val lists = mutableMapOf<DropdownPanel, Rows>()
        val heights = ArrayList<Float>()
        val opening = ArrayList<Float>()
        val reaction = remember { CompanionState() }
        for (panel in visible) key(panel) {
            val category = panel.category
            val spacing = when {
                category != null -> 0f
                panel.id == "main" -> DropdownTheme.SETTING_GAP
                else -> 4f
            }
            val rows = Rows(spacing = spacing, itemHeight = DropdownTheme.MODULE_HEIGHT)
            val progress = expansion(panel.isOpened, DropdownTheme.ANIM_OPEN)
            opening.add(progress)
            if (progress > 0f) {
                when (panel.id) {
                    "main" -> {
                        rows.mainDivider("top")
                        rows.shortcuts(panels, reaction)
                        rows.mainDivider("bottom")
                        rows.dropdownSettings(ClientSetting)
                    }

                    "friend" -> rows.dropdownFriends()
                    "config" -> rows.dropdownConfigs()
                    else -> {
                        val text = query.trim()
                        val categoryMatches = category != null &&
                                (category.getName().contains(text, true) || category.name.contains(text, true))
                        rows.dropdownModules(panel, filtered(category, if (categoryMatches) "" else text), reaction)
                    }
                }
            }
            val limit = observe {
                when (panel.id) {
                    "main" -> ClientSetting.dropdownMainMaxHeight
                    "friend", "config" -> ClientSetting.dropdownUtilityMaxHeight
                    else -> ClientSetting.dropdownCategoryMaxHeight
                }
            }
            lists[panel] = rows
            heights.add(rows.dropdownHeight(panel, minOf(limit.toFloat(), maxHeight), progress))
        }
        val placements = ComposeLayout.windows(workspace, heights, visible.map { it.position })
        val scrim = entrance.scrim(time)
        Element(bounds, paint = { fill(it, Color(0, 0, 0, (DropdownTheme.scrim().alpha * scrim).toInt()), 0f) })
        CompositionLocalProvider(LocalEntrance provides overlay) { CompanionAndHints(bounds, inner, search, reaction) }
        for (panel in order.filter { it.isVisible }) key(panel) {
            val index = visible.indexOf(panel)
            val slot = placements[index]
            val t = entrance.progress(time, panel)
            val reveal = entrance.reveal(t)
            val area = slot.copy(y = slot.y - (1f - reveal) * 10f, height = slot.height * reveal)
            val events = panel.headerEvents(area, workspace, reaction) {
                if (order.last() !== panel) {
                    order.remove(panel); order.add(panel)
                }
            }
            CompositionLocalProvider(LocalEntrance provides entrance.transform(slot, t)) {
                DropdownCard(area, panel, lists.getValue(panel), query, events, opening[index])
            }
        }
        CompositionLocalProvider(LocalEntrance provides overlay) {
            DropdownField(search, query, Tr.Gui.SEARCH.getTranslatedName(), 1f, searchId) {
                query = it; reaction.show("12")
            }
        }
    }
}

internal inline fun KeyEvent.handleDropdownClose(guiKeybind: Int, close: () -> Unit): Boolean {
    if (isEscape && repeat()) return true
    if (key() <= 0 || key() != guiKeybind) return false
    if (!repeat()) close()
    return true
}

@Composable
internal fun DropdownMouseShortcut(
    bounds: Bounds, guiKeybind: Int, close: () -> Unit, content: @Composable () -> Unit,
) {
    val button = guiKeybind.takeIf(KeybindUtils::isMouseButton)?.let(KeybindUtils::decodeMouseButton)
    val events = button?.let { code ->
        Events(acceptsPress = { it == code }, press = { _, _ -> close() })
    }
    if (button != null && button < InputConstants.MOUSE_BUTTON_4) Element(bounds, events)
    content()
    if (button != null && button >= InputConstants.MOUSE_BUTTON_4) Element(bounds, events)
}

@Composable
internal fun DropdownPanel.headerEvents(
    area: Bounds, workspace: Bounds, reaction: CompanionState, raise: () -> Unit = {},
): Events {
    var grab by remember(this) { mutableStateOf<Offset?>(null) }
    return Events(
        press = { point, button ->
            grab = if (button == InputConstants.MOUSE_BUTTON_LEFT) point - Offset(area.x, area.y) else null
            if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
                isOpened = !isOpened
                reaction.show(if (isOpened) "00" else "04")
            }
            raise()
        },
        drag = { point, _ ->
            grab?.let {
                val moved = area.at(point - it, workspace)
                position = Offset(moved.x, moved.y)
                reaction.show("16")
            }
        },
        release = { grab = null }
    )
}

internal class CompanionState {
    var face by mutableStateOf("09")
    var revision by mutableIntStateOf(0)
    fun show(code: String) {
        face = code; revision++
    }
}

@Composable
private fun CompanionAndHints(bounds: Bounds, inner: Bounds, search: Bounds, reaction: CompanionState) {
    var right = inner.right()
    if (observe { ClientSetting.showReisaInDropdown } && AssetManager.isReisaReady()) {
        val ratio = 710f / 1280f
        val height =
            minOf((bounds.height * 0.60f).coerceIn(150f, 520f), bounds.width * 0.24f / ratio, bounds.height * 0.82f)
        val portrait =
            ComposeLayout.box(bounds.copy(width = bounds.width - 9f), height * ratio, height, Alignment.BottomEnd)
        val head = ComposeLayout.box(portrait, portrait.width * 0.48f, portrait.height * 0.30f, Alignment.TopCenter)
        val face = if (pointerPosition() in head) "18" else reaction.face
        LaunchedEffect(reaction.revision) {
            if (reaction.face != "09") {
                val end = withFrameNanos { it } + 660_000_000L
                while (withFrameNanos { it } < end) { /* 等到表情结束。 */
                }
                reaction.face = "09"
            }
        }
        Element(portrait, paint = { area ->
            (AssetManager.reisaTexture(face) ?: AssetManager.reisaTexture("09"))?.let { texture ->
                addTexture(
                    Render2DTexture.IdentifierRef(texture, true), area.x, area.y, area.width, area.height,
                    0f, 0f, 1f, 1f, Color.WHITE
                )
            }
        })
        right = portrait.x - 8f
    }
    if (observe { ClientSetting.dropdownHints } && right - search.right() >= 120f && inner.height >= 220f) {
        val hints = listOf(Tr.Gui.DROPDOWN_HINT_SEARCH, Tr.Gui.DROPDOWN_HINT_PANELS, Tr.Gui.DROPDOWN_HINT_DRAG)
        val block = ComposeLayout.box(
            inner.copy(x = search.right(), width = right - search.right()),
            inner.width, 34f, Alignment.BottomEnd
        )
        val lines = ComposeLayout.column(block, List(hints.size) { 8f }, 5f)
        hints.forEachIndexed { i, hint ->
            val text = hint.getTranslatedName()
            Element(lines[i], paint = { caption(it, text, 6f, Color.WHITE, Alignment.CenterEnd, shadow = true) })
        }
    }
}

internal val DropdownPanel.category get() = Category.entries.firstOrNull { id == "category:$it" }
internal val DropdownPanel.isModuleList get() = id == "hud" || category != null
internal val DropdownPanel.title
    get() = when (id) {
        "main" -> Constants.NAME
        "hud" -> "HUD"
        "friend" -> Tr.Gui.TAB_FRIEND.getTranslatedName()
        "config" -> Tr.Gui.TAB_CONFIG.getTranslatedName()
        else -> requireNotNull(category).getName()
    }
internal val DropdownPanel.icon
    get() = when (id) {
        "hud" -> IconChars.WIDGETS
        "friend" -> IconChars.PEOPLE
        "config" -> IconChars.SETTINGS
        else -> category?.icon
    }

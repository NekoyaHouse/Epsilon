package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.Constants
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.graphics.schedulers.Render2DTexture
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.managers.AssetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color

object DropdownScreen : ComposeScreen("DropdownGui") {
    @Composable
    internal override fun Content(bounds: Bounds) {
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
                    event.isEscape && query.isNotEmpty() -> { query = ""; true }
                    else -> false
                }
            }
            onDispose {
                host.shortcuts = null
                DropdownLayoutState.save(panels)
            }
        }
        val scale = ComposeLayout.dropdownScale(bounds)
        val inner = bounds.inset(minOf(20f * scale, bounds.height * 0.045f))
        val search = ComposeLayout.box(inner, 200f * scale, 20f * scale, Alignment.BottomStart)
        val workspace = inner.copy(height = (search.y - inner.y - 4f * scale).coerceAtLeast(0f))
        val visible = panels.filter { it.isVisible }
        val maxHeight = bounds.height * observe { ClientSetting.dropdownHeightPercent } / 100f
        val lists = mutableMapOf<DropdownPanel, Rows>()
        val heights = ArrayList<Float>()
        val reaction = remember { CompanionState() }
        for (panel in visible) key(panel) {
            val category = panel.category
            val spacing = when {
                category != null -> 0f
                panel.id == "main" -> DropdownTheme.SETTING_GAP
                else -> 4f
            }
            val rows = Rows(scale, spacing * scale, DropdownTheme.MODULE_HEIGHT)
            if (panel.isOpened) {
                when (panel.id) {
                    "main" -> {
                        rows.shortcuts(panels, reaction)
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
            heights.add(rows.dropdownHeight(panel, minOf(limit.toFloat(), maxHeight)))
        }
        val placements = ComposeLayout.windows(workspace, heights, visible.map { it.position }, scale)
        Element(bounds, paint = { fill(it, DropdownTheme.scrim(), 0f) })
        CompanionAndHints(bounds, inner, search, reaction)
        for (panel in order.filter { it.isVisible }) key(panel) {
            val index = visible.indexOf(panel)
            val slot = placements[index]
            val animation = observe { ClientSetting.dropdownEntranceAnimation }
            val duration = observe { ClientSetting.dropdownEntranceDuration }.toLong()
            val stagger = if (animation == ClientSetting.DropdownEntranceAnimation.Focus)
                observe { ClientSetting.dropdownEntranceStagger }.toLong() * index else 0L
            val progress = if (animation == ClientSetting.DropdownEntranceAnimation.None) 1f else motion(1f, duration, stagger)
            val distance = when (animation) {
                ClientSetting.DropdownEntranceAnimation.Slide -> slot.height
                ClientSetting.DropdownEntranceAnimation.Classic -> 0f
                else -> observe { ClientSetting.dropdownEntranceDistance }.toFloat()
            }
            val area = if (panel.position == null) slot.copy(y = slot.y - distance * (1f - progress)) else slot
            val events = panel.headerEvents(area, workspace, reaction) {
                if (order.last() !== panel) { order.remove(panel); order.add(panel) }
            }
            DropdownCard(area, panel, lists.getValue(panel), query, events)
        }
        DropdownField(search, query, Tr.Gui.SEARCH.getTranslatedName(), scale, searchId) { query = it; reaction.show("12") }
    }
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
    fun show(code: String) { face = code; revision++ }
}

@Composable
private fun CompanionAndHints(bounds: Bounds, inner: Bounds, search: Bounds, reaction: CompanionState) {
    var right = inner.right()
    if (observe { ClientSetting.showReisaInDropdown } && AssetManager.isReisaReady()) {
        val ratio = 710f / 1280f
        val height = minOf((bounds.height * 0.60f).coerceIn(150f, 520f), bounds.width * 0.24f / ratio, bounds.height * 0.82f)
        val portrait = ComposeLayout.box(bounds.copy(width = bounds.width - 9f), height * ratio, height, Alignment.BottomEnd)
        val head = ComposeLayout.box(portrait, portrait.width * 0.48f, portrait.height * 0.30f, Alignment.TopCenter)
        val face = if (LocalScene.current.pointer in head) "18" else reaction.face
        LaunchedEffect(reaction.revision) {
            if (reaction.face != "09") {
                val end = withFrameNanos { it } + 660_000_000L
                while (withFrameNanos { it } < end) { /* 等到表情结束。 */ }
                reaction.face = "09"
            }
        }
        Element(portrait, paint = { area ->
            (AssetManager.reisaTexture(face) ?: AssetManager.reisaTexture("09"))?.let { texture ->
                addTexture(Render2DTexture.IdentifierRef(texture, true), area.x, area.y, area.width, area.height,
                    0f, 0f, 1f, 1f, Color.WHITE)
            }
        })
        right = portrait.x - 8f
    }
    if (observe { ClientSetting.dropdownHints } && right - search.right() >= 120f && inner.height >= 220f) {
        val hints = listOf(Tr.Gui.DROPDOWN_HINT_SEARCH, Tr.Gui.DROPDOWN_HINT_PANELS, Tr.Gui.DROPDOWN_HINT_DRAG)
        val block = ComposeLayout.box(inner.copy(x = search.right(), width = right - search.right()),
            inner.width, 34f, Alignment.BottomEnd)
        val lines = ComposeLayout.column(block, List(hints.size) { 8f }, 5f)
        hints.forEachIndexed { i, hint ->
            val text = hint.getTranslatedName()
            Element(lines[i], paint = { caption(it, text, 6f, Color.WHITE, Alignment.CenterEnd, shadow = true) })
        }
    }
}

internal val DropdownPanel.category get() = Category.entries.firstOrNull { id == "category:$it" }
internal val DropdownPanel.isModuleList get() = id == "hud" || category != null
internal val DropdownPanel.title get() = when (id) {
    "main" -> Constants.NAME
    "hud" -> "HUD"
    "friend" -> Tr.Gui.TAB_FRIEND.getTranslatedName()
    "config" -> Tr.Gui.TAB_CONFIG.getTranslatedName()
    else -> requireNotNull(category).getName()
}
internal val DropdownPanel.icon get() = when (id) {
    "hud" -> IconChars.WIDGETS
    "friend" -> IconChars.PEOPLE
    "config" -> IconChars.SETTINGS
    else -> category?.icon
}

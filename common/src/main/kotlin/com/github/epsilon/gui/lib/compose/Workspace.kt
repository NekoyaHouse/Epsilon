package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.dropdown.DropdownLayoutState
import com.github.epsilon.gui.dropdown.DropdownPanel
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.modules.impl.GuiSetting
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import java.awt.Desktop

@Composable
@NonRestartableComposable
internal fun Rows.modules(modules: List<Module>, selected: Module? = null, select: ((Module) -> Unit)? = null) {
    for (module in modules) key(module) {
        var expanded by remember { mutableStateOf(false) }
        val enabled = observe { module.isEnabled }
        val title = observe { (if (module.isFavorite) "★ " else "") + module.translatedName }
        if (compact) item(module) { bounds ->
            val (name, bind) = bounds.divide(5f, 2f, gap = 2f * scale)
            val ink = Ink.current
            Element(bounds, paint = { if (enabled) fill(it, MD3Theme.SURFACE_CONTAINER_HIGHEST, 4f) }) {
                Element(name, Events(press = { _, button ->
                    when (button) {
                        1 -> expanded = !expanded
                        2 -> module.isFavorite = !module.isFavorite
                        else -> module.toggle()
                    }
                }), { label(it, title, ink, 7.4f * scale) })
                Binding(ComposeLayout.box(bind, 34f * scale, 14f * scale, Alignment.CenterEnd),
                    observe { module.keyBind }, 4.8f * scale) { module.keyBind = it }
            }
        } else item(module) { bounds ->
            val (name, toggle) = bounds.divide(5f, 1f)
            Button(name, title, module === selected || enabled) { button ->
                when {
                    button == 2 -> module.isFavorite = !module.isFavorite
                    select != null -> select(module)
                    button == 1 -> expanded = !expanded
                    else -> module.toggle()
                }
            }
            Button(toggle, if (select != null) (if (enabled) "●" else "○") else if (expanded) "−" else "+", enabled) {
                if (select != null) module.toggle() else expanded = !expanded
            }
        }
        if (expanded) moduleSettings(module)
    }
}

@Composable
internal fun filtered(category: Category?, query: String): List<Module> = observe {
    ModuleManager.getModules().filter { it.category == category &&
            (it.name.contains(query, true) || it.translatedName.contains(query, true)) }
        .sortedWith(ClientSetting.moduleSort.comparator())
}

@Composable
@NonRestartableComposable
internal fun Rows.friends() {
    var input by remember { mutableStateOf("") }
    var names by remember { mutableStateOf(FriendManager.getFriends().sorted()) }
    item("friend-input") { area ->
        val (field, plus) = area.divide(4f, 1f)
        Field(field, input, Tr.Gui.FRIEND_INPUT_PLACEHOLDER.getTranslatedName()) { input = it }
        Button(plus, "+") {
            if (input.isNotBlank()) FriendManager.addFriend(input.trim())
            names = FriendManager.getFriends().sorted()
            input = ""
        }
    }
    if (names.isEmpty()) item("friend-empty", 24f) { bounds ->
        val text = Tr.Gui.FRIEND_EMPTY.getTranslatedName()
        Element(bounds, paint = { label(it, text, MD3Theme.TEXT_MUTED) })
    }
    for (name in names) item(name to "friend") { bounds ->
        Button(bounds, "−   $name") {
            FriendManager.removeFriend(name)
            names = FriendManager.getFriends().sorted()
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.configs() {
    var name by remember { mutableStateOf(ConfigManager.activeConfigName) }
    var names by remember { mutableStateOf(ConfigManager.listConfigs()) }
    var status by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<String?>(null) }
    fun change(action: () -> Unit) {
        runCatching {
            action()
            names = ConfigManager.listConfigs()
            name = ConfigManager.activeConfigName
        }.onFailure { status = it.message ?: Tr.Gui.CONFIG_ERROR_TITLE.getTranslatedName() }
    }
    item("config-input") { Field(it, name, Tr.Gui.CONFIG_INPUT_PLACEHOLDER.getTranslatedName()) { name = it } }
    val actions = listOf<Pair<String, () -> Unit>>(
        Tr.Gui.CONFIG_ACTION_SAVE_AS.getTranslatedName() to { ConfigManager.saveAsConfig(name) },
        Tr.Gui.CONFIG_ACTION_NEW.getTranslatedName() to { ConfigManager.newDefaultConfig(name) },
        Tr.Gui.CONFIG_ACTION_RELOAD.getTranslatedName() to { ConfigManager.reloadOrThrow() },
        Tr.Gui.CONFIG_ACTION_OPEN_FOLDER.getTranslatedName() to { Desktop.getDesktop().open(ConfigManager.configsDir.toFile()) },
        Tr.Gui.CONFIG_ACTION_IMPORT.getTranslatedName() to { ConfigManager.importConfigFromZip(name) },
        Tr.Gui.CONFIG_ACTION_EXPORT.getTranslatedName() to { status = ConfigManager.exportActiveConfigToZip(name).toString() }
    )
    actions.chunked(2).forEachIndexed { i, pair ->
        item(i) { area ->
            val parts = area.divide(1f, 1f)
            pair.forEachIndexed { index, (label, action) -> Button(parts[index], label) { change(action) } }
        }
    }
    if (status.isNotEmpty()) item("message") { Button(it, status) { status = "" } }
    for (config in names) item(config to "config") { area ->
        val (label, delete) = area.divide(4f, 1f)
        if (deleting == config) {
            Button(label, Tr.Gui.CONFIG_DELETE_CONFIRM_CONFIRM.getTranslatedName()) {
                change { ConfigManager.deleteConfig(config) }
                deleting = null
            }
            Button(delete, "×") { deleting = null }
        } else {
            Button(label, config, config == ConfigManager.activeConfigName) { change { ConfigManager.switchConfig(config) } }
            if (config != ConfigManager.activeConfigName) Button(delete, "−") { deleting = config }
        }
    }
}

private const val HEADER_HEIGHT = 28f
private const val BODY_PADDING = 4f

internal fun Rows.windowHeight(opened: Boolean) =
    if (opened && entries.isNotEmpty()) (HEADER_HEIGHT + BODY_PADDING * 2) * scale + height() else HEADER_HEIGHT * scale

@Composable
internal fun Window(area: Bounds, title: String, opened: Boolean, toggle: () -> Unit,
                    drag: (Offset) -> Unit, release: () -> Unit, scale: Float = 1f, compact: Boolean = false,
                    hide: (() -> Unit)? = null, content: @Composable (Bounds) -> Unit) {
    val bg = Surface.current
    val accent = Accent.current
    val ink = Ink.current
    val header = area.copy(height = minOf(HEADER_HEIGHT * scale, area.height))
    val surface = if (opened) area else header
    Element(surface, Events(press = { _, _ -> }, scroll = {}), { fill(it, bg, 8f) }) {
        Element(header, Events(
            press = { _, code ->
                if (code == 1) toggle()
                if (code == 2) hide?.invoke()
            },
            drag = { _, delta -> drag(delta) }, release = release
        ), {
            if (compact) {
                val (name, arrow) = it.divide(7f, 1f)
                label(name, title, ink, 8.5f * scale)
                label(arrow, if (opened) "▾" else "▸", MD3Theme.TEXT_MUTED, 8f * scale)
            } else {
                fill(it, accent, 7f)
                label(it, (if (opened) "▾  " else "▸  ") + title, MD3Theme.ON_PRIMARY)
            }
        })
        if (opened && area.height > header.height) {
            content(Bounds(area.x, header.bottom(), area.width, area.height - header.height).inset(BODY_PADDING * scale))
        }
    }
}

@Composable
internal fun Windows(bounds: Bounds, troll: Boolean) {
    val host = LocalScene.current
    var query by remember { mutableStateOf("") }
    val categories = listOf(null) + Category.entries
    val titles = categories.map { it?.getName() ?: Tr.TrollGui.CLIENT.getTranslatedName() } +
            listOf(Tr.Gui.TAB_FRIEND.getTranslatedName(), Tr.Gui.TAB_CONFIG.getTranslatedName())
    val slots = remember {
        val ids = categories.map { if (it == null) "main" else "category:$it" } + listOf("friend", "config")
        ids.mapIndexed { i, id ->
            DropdownPanel(id).apply { isVisible = !troll || i < categories.size }
        }.also { if (!troll) DropdownLayoutState.load(it) }
    }
    val order = remember { slots.toMutableStateList() }
    val visible = slots.filter { it.isVisible }
    val scale = if (troll) 1f else ComposeLayout.dropdownScale(bounds)
    val margin = if (troll) 4f else 20f * scale
    val bar = ComposeLayout.box(bounds.inset(margin), bounds.width, 20f * scale, Alignment.BottomStart)
    val workspace = bounds.inset(margin).let { it.copy(height = (bar.y - it.y - 4f).coerceAtLeast(0f)) }
    val maxHeight = if (troll) 480f else bounds.height * observe { ClientSetting.dropdownHeightPercent } / 100f
    val heights = ArrayList<Float>()
    val lists = ArrayList<Rows>()
    for (panel in visible) key(panel) {
        val index = slots.indexOf(panel)
        val rows = Rows(scale, compact = !troll)
        if (panel.isOpened) {
            when (index) {
                categories.size -> rows.friends()
                categories.size + 1 -> rows.configs()
                0 -> {
                    if (!troll) rows.moduleSettings(ClientSetting, showBinding = false)
                    rows.modules(filtered(null, query).filter { troll || it !== ClientSetting })
                }
                else -> rows.modules(filtered(categories[index], query))
            }
        }
        val limit = if (troll) maxHeight else observe {
            when (index) {
                0 -> ClientSetting.dropdownMainMaxHeight
                in categories.indices -> ClientSetting.dropdownCategoryMaxHeight
                else -> ClientSetting.dropdownUtilityMaxHeight
            }.toFloat()
        }
        lists.add(rows)
        heights.add(minOf(rows.windowHeight(panel.isOpened), limit, maxHeight))
    }
    val placements = ComposeLayout.windows(workspace, heights, visible.map { it.position }, scale, visible.indexOf(slots.first()))
    val save = { if (!troll) DropdownLayoutState.save(slots) }
    DisposableEffect(host) {
        host.shortcuts = { event ->
            if (event.key() == InputConstants.KEY_BACKSPACE || event.isEscape && query.isNotEmpty()) {
                query = ""
                true
            } else false
        }
        if (troll) {
            host.typeAhead = { query += it }
            com.github.epsilon.gui.panel.utils.IMEFocusHelper.activate()
        }
        onDispose {
            save()
            if (troll) com.github.epsilon.gui.panel.utils.IMEFocusHelper.deactivate()
        }
    }
    if (!troll || GuiSetting.background) Element(bounds, paint = { fill(it, Color(0, 0, 0, 110), 0f) })
    for (panel in order.filter { it.isVisible }) key(panel) {
        val index = visible.indexOf(panel)
        val slot = placements[index]
        var dragging by remember { mutableStateOf<Offset?>(null) }
        val area = dragging?.let { slot.at(it, workspace) } ?: slot
        Window(area, titles[slots.indexOf(panel)], panel.isOpened, { panel.isOpened = !panel.isOpened; save() }, { delta ->
            val moved = slot.at((dragging ?: Offset(slot.x, slot.y)) + delta, workspace)
            dragging = Offset(moved.x, moved.y)
            if (order.last() !== panel) { order.remove(panel); order.add(panel) }
        }, {
            dragging?.let { position ->
                // 拖动从实际布局起步，松开时再处理碰撞，避免旧坐标让面板跳回原处。
                visible.forEachIndexed { i, window ->
                    val placed = placements[i]
                    window.position = if (window === panel) position else Offset(placed.x, placed.y)
                }
                dragging = null
                save()
            }
        }, scale, compact = !troll, hide = {
            panel.isVisible = false
            save()
        }) { body -> PlaceRows(body, lists[index]) }
    }
    val buttons = if (troll) slots else slots.filterNot { it.isVisible }
    val searchWidth = if (troll) bar.width * 2 / (2 + slots.size)
        else minOf(200f * scale, if (buttons.isEmpty()) bar.width else bar.width / 2)
    val search = ComposeLayout.box(bar, searchWidth, bar.height, Alignment.CenterStart)
    Field(search, query, Tr.Gui.SEARCH.getTranslatedName()) { query = it }
    val remaining = bar.copy(x = search.right(), width = (bar.width - search.width).coerceAtLeast(0f)).inset(2f)
    val parts = ComposeLayout.row(remaining, List(buttons.size) { minOf(80f, remaining.width / buttons.size - 3f) }, 3f)
    buttons.forEachIndexed { i, panel ->
        Button(parts[i], titles[slots.indexOf(panel)], panel.isVisible) {
            panel.isVisible = !panel.isVisible
            if (panel.isVisible) { panel.isOpened = true; order.remove(panel); order.add(panel) }
            save()
        }
    }
}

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
        item(module) { bounds ->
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

@Composable
internal fun Window(area: Bounds, title: String, opened: Boolean, toggle: () -> Unit,
                    drag: (Offset) -> Unit, release: () -> Unit, content: @Composable (Bounds) -> Unit) {
    val bg = Surface.current
    val accent = Accent.current
    val header = area.copy(height = 24f)
    val surface = if (opened) area else header
    Element(surface, Events(press = { _, _ -> }, scroll = {}), { fill(it, bg, 8f) }) {
        Element(header, Events(
            press = { _, code -> if (code == 1) toggle() },
            drag = { _, delta -> drag(delta) }, release = release
        ), {
            fill(it, accent, 7f)
            label(it, (if (opened) "▾  " else "▸  ") + title, MD3Theme.ON_PRIMARY)
        })
        if (opened) content(Bounds(area.x, header.bottom(), area.width, area.height - header.height).inset(4f))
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
        val count = (bounds.width / 154f).toInt().coerceIn(1, ids.size)
        val width = minOf(174f, (bounds.width - 6f) / count - 5f)
        val rows = ComposeLayout.column(bounds.inset(4f), List((ids.size + count - 1) / count) { 26f }, 2f)
        val columns = ComposeLayout.row(bounds.inset(4f), List(count) { width }, 5f)
        ids.mapIndexed { i, id ->
            DropdownPanel(id, columns[i % count].x, rows[i / count].y).apply {
                isVisible = i < categories.size
                isOpened = i < count
            }
        }.also { if (!troll) DropdownLayoutState.load(it) }
    }
    val order = remember { slots.toMutableStateList() }
    val width = minOf(174f, (bounds.width - 6f) / (bounds.width / 154f).toInt().coerceIn(1, slots.size) - 5f).coerceAtLeast(1f)
    val height = minOf(bounds.height - 42f, if (troll) 480f else bounds.height * ClientSetting.dropdownHeightPercent / 100f)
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
    for (panel in order) key(panel) {
        if (!panel.isVisible) continue
        val index = slots.indexOf(panel)
        val x = panel.x.coerceIn(0f, (bounds.width - width).coerceAtLeast(0f))
        val y = panel.y.coerceIn(0f, (bounds.height - 50f).coerceAtLeast(0f))
        val area = Bounds(x, y, width, minOf(height, bounds.height - y - 28f).coerceAtLeast(24f))
        Window(area, titles[index], panel.isOpened, { panel.isOpened = !panel.isOpened; save() }, { delta ->
            panel.setPosition(panel.x + delta.x, panel.y + delta.y)
            if (order.last() !== panel) { order.remove(panel); order.add(panel) }
        }, save) { body ->
            Column(body) {
                when (index) {
                    categories.size -> friends()
                    categories.size + 1 -> configs()
                    else -> modules(filtered(categories[index], query))
                }
            }
        }
    }
    val bar = ComposeLayout.box(bounds.inset(4f), bounds.width, 22f, Alignment.BottomCenter)
    val parts = bar.divide(2f, *FloatArray(slots.size) { 1f })
    Field(parts.first(), query, Tr.Gui.SEARCH.getTranslatedName()) { query = it }
    slots.forEachIndexed { i, panel ->
        Button(parts[i + 1], titles[i], panel.isVisible) {
            panel.isVisible = !panel.isVisible
            if (panel.isVisible) { panel.isOpened = true; order.remove(panel); order.add(panel) }
            save()
        }
    }
}

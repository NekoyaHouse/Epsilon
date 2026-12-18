package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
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
                    button == InputConstants.MOUSE_BUTTON_MIDDLE -> module.isFavorite = !module.isFavorite
                    select != null -> select(module)
                    button == InputConstants.MOUSE_BUTTON_RIGHT -> expanded = !expanded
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
                    drag: (Offset) -> Unit, release: () -> Unit, content: @Composable (Bounds) -> Unit) {
    val bg = Surface.current
    val accent = Accent.current
    val header = area.copy(height = minOf(HEADER_HEIGHT, area.height))
    val surface = if (opened) area else header
    Element(surface, Events(press = { _, _ -> }, scroll = {}), { fill(it, bg, 8f) }) {
        Element(header, Events(
            press = { _, code -> if (code == InputConstants.MOUSE_BUTTON_RIGHT) toggle() },
            drag = { _, delta -> drag(delta) }, release = release
        ), {
            fill(it, accent, 7f)
            label(it, (if (opened) "▾  " else "▸  ") + title, MD3Theme.ON_PRIMARY)
        })
        if (opened && area.height > header.height) {
            content(Bounds(area.x, header.bottom(), area.width, area.height - header.height).inset(BODY_PADDING))
        }
    }
}

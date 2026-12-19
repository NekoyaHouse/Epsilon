package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.FriendManager
import java.awt.Desktop
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

private fun Bounds.withAction(scale: Float): List<Bounds> {
    val action = 19f * scale
    val gap = 4f * scale
    return ComposeLayout.row(this, listOf(width - action - gap, action), gap)
}

@Composable
@NonRestartableComposable
internal fun Rows.dropdownFriends() {
    var input by remember { mutableStateOf("") }
    var names by remember { mutableStateOf(FriendManager.getFriends().sorted()) }
    item("friend-input") { area ->
        val (field, plus) = area.withAction(scale)
        DropdownField(field, input, Tr.Gui.FRIEND_INPUT_PLACEHOLDER.getTranslatedName(), scale) { input = it }
        DropdownButton(plus, "+", scale, size = 8f) {
            if (input.isNotBlank()) FriendManager.addFriend(input.trim())
            names = FriendManager.getFriends().sorted()
            input = ""
        }
    }
    if (names.isEmpty()) item("friend-empty", 25f) { bounds ->
        val text = Tr.Gui.FRIEND_EMPTY.getTranslatedName()
        Element(bounds, paint = { dropdownText(it, text, 7f * scale, MD3Theme.TEXT_MUTED, Alignment.Center) })
    }
    for (name in names) item(name to "friend") { area ->
        val (label, remove) = area.withAction(scale)
        Element(label, paint = { dropdownText(it.padSides(4f * scale), name, 7f * scale, MD3Theme.TEXT_PRIMARY) })
        DropdownButton(remove, "×", scale) {
            FriendManager.removeFriend(name)
            names = FriendManager.getFriends().sorted()
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.dropdownConfigs() {
    var name by remember { mutableStateOf(ConfigManager.activeConfigName) }
    var names by remember { mutableStateOf(ConfigManager.listConfigs()) }
    var status by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<String?>(null) }
    fun change(action: () -> Unit) {
        status = ""
        runCatching {
            action()
            names = ConfigManager.listConfigs()
            name = ConfigManager.activeConfigName
            deleting = null
        }.onFailure { status = it.message ?: Tr.Gui.CONFIG_ERROR_TITLE.getTranslatedName() }
    }
    item("config-input") { area ->
        DropdownField(area, name, Tr.Gui.CONFIG_INPUT_PLACEHOLDER.getTranslatedName(), scale) { name = it }
    }
    val actions = listOf<Pair<String, () -> Unit>>(
        Tr.Gui.CONFIG_ACTION_SAVE_AS.getTranslatedName() to { ConfigManager.saveAsConfig(name) },
        Tr.Gui.CONFIG_ACTION_RELOAD.getTranslatedName() to { ConfigManager.reloadOrThrow() },
        Tr.Gui.CONFIG_ACTION_EXPORT.getTranslatedName() to {
            status = ConfigManager.exportActiveConfigToZip(name).toString()
        },
        Tr.Gui.CONFIG_ACTION_IMPORT.getTranslatedName() to { ConfigManager.importConfigFromZip(name) },
        Tr.Gui.CONFIG_ACTION_NEW.getTranslatedName() to { ConfigManager.newDefaultConfig(name) },
        Tr.Gui.CONFIG_ACTION_OPEN_FOLDER.getTranslatedName() to {
            Desktop.getDesktop().open(ConfigManager.configsDir.toFile())
        }
    )
    actions.chunked(2).forEachIndexed { i, pair ->
        item(i, 17f) { area ->
            val parts = area.divide(1f, 1f, gap = 4f * scale)
            pair.forEachIndexed { index, (label, action) ->
                DropdownButton(parts[index], label, scale, size = 5.7f) { change(action) }
            }
        }
    }
    if (status.isNotEmpty()) item("message") { DropdownButton(it, status, scale) { status = "" } }
    for (config in names) item(config to "config", 23f) { area ->
        val current = config == ConfigManager.activeConfigName
        val (label, remove) = area.withAction(scale)
        if (deleting == config) {
            DropdownButton(label, Tr.Gui.CONFIG_DELETE_CONFIRM_CONFIRM.getTranslatedName(), scale) {
                change { ConfigManager.deleteConfig(config) }
            }
            DropdownButton(remove, "×", scale) { deleting = null }
        } else {
            DropdownButton(if (current) area else label, config, scale, current, Alignment.CenterStart) {
                change { ConfigManager.switchConfig(config) }
            }
            if (!current) DropdownButton(remove, "×", scale) { deleting = config }
        }
    }
}

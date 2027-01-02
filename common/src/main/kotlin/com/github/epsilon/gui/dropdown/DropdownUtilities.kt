package com.github.epsilon.gui.dropdown

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.FriendManager
import java.awt.Desktop
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

@Composable
private fun ActionRow(
    modifier: Modifier = Modifier,
    scale: Float,
    content: @Composable (Modifier, Modifier) -> Unit
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy((4f * scale).dp)
    ) {
        content(
            Modifier
                .weight(1f)
                .fillMaxHeight(),
            Modifier
                .width((19f * scale).dp)
                .fillMaxHeight()
        )
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.DropdownFriends() {
    var input by remember { mutableStateOf("") }
    val names = observe { FriendManager.getFriends().sorted() }
    item("friend-input") { area ->
        ActionRow(
            modifier = area,
            scale = scale
        ) { field, plus ->
            DropdownField(
                modifier = field,
                value = input,
                hint = observe { Tr.Gui.FRIEND_INPUT_PLACEHOLDER.getTranslatedName() },
                scale = scale
            ) { input = it }
            DropdownButton(
                modifier = plus,
                title = "+",
                scale = scale,
                size = 8f
            ) {
                if (input.isNotBlank()) FriendManager.addFriend(input.trim())
                input = ""
            }
        }
    }
    if (names.isEmpty()) item("friend-empty", 25f) { bounds ->
        val text = observe { Tr.Gui.FRIEND_EMPTY.getTranslatedName() }
        Text(
            modifier = bounds,
            text = text,
            size = 7f * scale,
            color = MD3Theme.TEXT_MUTED,
            ellipsis = true
        )
    }
    for (name in names) item(name to "friend") { area ->
        ActionRow(
            modifier = area,
            scale = scale
        ) { label, remove ->
            Row(
                modifier = label.padding(horizontal = (4f * scale).dp),
                horizontalArrangement = Arrangement.spacedBy((4f * scale).dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PlayerHead(name, Modifier.size((12f * scale).dp))
                Text(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    text = name,
                    size = 7f * scale,
                    color = MD3Theme.TEXT_PRIMARY,
                    alignment = Alignment.CenterStart,
                    ellipsis = true
                )
            }
            DropdownButton(
                modifier = remove,
                title = "×",
                scale = scale
            ) {
                FriendManager.removeFriend(name)
            }
        }
    }
}

@Composable
@NonRestartableComposable
internal fun Rows.DropdownConfigs() {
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
        DropdownField(
            modifier = area,
            value = name,
            hint = observe { Tr.Gui.CONFIG_INPUT_PLACEHOLDER.getTranslatedName() },
            scale = scale
        ) { name = it }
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
            Row(
                modifier = area,
                horizontalArrangement = Arrangement.spacedBy((4f * scale).dp)
            ) {
                for ((label, action) in pair) {
                    DropdownButton(
                        modifier = Modifier.weight(1f),
                        title = label,
                        scale = scale,
                        size = 5.7f
                    ) { change(action) }
                }
            }
        }
    }
    if (status.isNotEmpty()) item("message") {
        DropdownButton(
            modifier = it,
            title = status,
            scale = scale
        ) { status = "" }
    }
    for (config in names) item(config to "config", 23f) { area ->
        val current = config == ConfigManager.activeConfigName
        ActionRow(
            modifier = area,
            scale = scale
        ) { label, remove ->
            if (deleting == config) {
                DropdownButton(
                    modifier = label,
                    title = observe { Tr.Gui.CONFIG_DELETE_CONFIRM_CONFIRM.getTranslatedName() },
                    scale = scale
                ) {
                    change { ConfigManager.deleteConfig(config) }
                }
                DropdownButton(
                    modifier = remove,
                    title = "×",
                    scale = scale
                ) { deleting = null }
            } else {
                DropdownButton(
                    modifier = label,
                    title = config,
                    scale = scale,
                    active = current,
                    align = Alignment.CenterStart
                ) {
                    change { ConfigManager.switchConfig(config) }
                }
                if (!current) DropdownButton(
                    modifier = remove,
                    title = "×",
                    scale = scale
                ) { deleting = config }
            }
        }
    }
}

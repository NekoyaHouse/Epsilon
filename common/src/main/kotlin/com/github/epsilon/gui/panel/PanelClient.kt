package com.github.epsilon.gui.panel

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.dropdown.padSides
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.modules.impl.ClientSetting
import java.awt.Desktop
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.theme.MD3Theme as T

@Composable
internal fun ClientTabs(area: Bounds, selected: Int, select: (Int) -> Unit) {
    val (heading, tabs, _, body) = ComposeLayout.column(area.padSides(6f), listOf(28f, 26f, 4f, area.height - 64f))
    Element(heading, paint = { dropdownText(it, Tr.Gui.CLIENT_SETTINGS.getTranslatedName(), 8.3f, T.TEXT_PRIMARY) })
    val labels = listOf(Tr.Gui.TAB_GENERAL, Tr.Gui.TAB_FRIEND, Tr.Gui.TAB_CONFIG)
    val slots = tabs.divide(1f, 1f, 1f, gap = 0f)
    val index = motion(selected.toFloat(), 180L, start = selected.toFloat())
    Element(tabs, paint = {
        val bar = ComposeLayout.box(slots.first(), minOf(56f, slots.first().width - 24f), 2.5f, Alignment.BottomCenter)
        fill(ComposeLayout.box(it, it.width, 1f, Alignment.BottomCenter), T.withAlpha(T.OUTLINE, 40))
        fill(bar.copy(x = bar.x + slots.first().width * index), T.PRIMARY)
    }) {
        labels.forEachIndexed { i, label ->
            val hover = panelHover(slots[i])
            Element(slots[i], pickerClick { select(i) }, {
                fill(it, T.stateLayer(T.TEXT_PRIMARY, hover, 8), 6f)
                caption(it, label.getTranslatedName(), 6.6f, if (selected == i) T.PRIMARY else T.TEXT_MUTED)
            })
        }
    }
    key(selected) {
        when (selected) {
            0 -> PanelSettings(body, ClientSetting)
            1 -> Friends(body)
            else -> Configs(body)
        }
    }
}

@Composable
private fun Friends(area: Bounds) {
    var input by remember { mutableStateOf("") }
    var names by remember { mutableStateOf(FriendManager.getFriends().sorted()) }
    val (list, bottom) = ComposeLayout.column(area, listOf(area.height - 34f, 28f), 6f)
    val (field, plus) = ComposeLayout.row(bottom, listOf(bottom.width - 34f, 28f), 6f)
    val add = {
        if (input.isNotBlank()) FriendManager.addFriend(input.trim())
        names = FriendManager.getFriends().sorted()
        input = ""
    }
    PanelField(field, input, Tr.Gui.FRIEND_INPUT_PLACEHOLDER.getTranslatedName(), submit = add) { input = it }
    PanelIcon(plus, IconChars.ADD, false, add)
    Column(list) {
        if (names.isEmpty()) item("empty", 30f) { box ->
            Element(box, paint = { caption(it, Tr.Gui.FRIEND_EMPTY.getTranslatedName(), 7f, T.TEXT_MUTED) })
        }
        for (name in names) item(name to "friend", 30f) { row ->
            ClientRow(row, name, false) {
                FriendManager.removeFriend(name)
                names = FriendManager.getFriends().sorted()
            }
        }
    }
}

@Composable
private fun ClientRow(area: Bounds, name: String, active: Boolean, click: () -> Unit = {}, remove: () -> Unit) {
    val hover = panelHover(area)
    Element(area, pickerClick(click), {
        fill(it, if (active) T.SECONDARY_CONTAINER else T.rowSurface(hover), T.CARD_RADIUS.toFloat())
        dropdownText(
            ComposeLayout.box(it.padSides(8f), it.width - 44f, it.height, Alignment.CenterStart),
            name,
            7.2f,
            T.TEXT_PRIMARY
        )
    }) {
        if (!active) PanelIcon(
            ComposeLayout.box(area.padSides(5f), 22f, 22f, Alignment.CenterEnd),
            IconChars.DELETE,
            false,
            remove
        )
    }
}

@Composable
private fun Configs(area: Bounds) {
    var name by remember { mutableStateOf(ConfigManager.activeConfigName) }
    var names by remember { mutableStateOf(ConfigManager.listConfigs()) }
    var active by remember { mutableStateOf(ConfigManager.activeConfigName) }
    var status by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<String?>(null) }
    fun change(action: () -> Unit) {
        runCatching {
            action()
            names = ConfigManager.listConfigs()
            active = ConfigManager.activeConfigName
            name = active
        }.onFailure { status = it.message ?: Tr.Gui.CONFIG_ERROR_TITLE.getTranslatedName() }
    }
    val (list, field, first, second) = ComposeLayout.column(area, listOf(area.height - 98f, 28f, 26f, 26f), 6f)
    PanelField(field, name, Tr.Gui.CONFIG_INPUT_PLACEHOLDER.getTranslatedName()) { name = it.take(200) }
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
    val slots = first.divide(1f, 1f, 1f, 1f, gap = 6f) + second.divide(1f, 1f, gap = 6f)
    actions.forEachIndexed { index, (title, action) ->
        val hover = panelHover(slots[index])
        Element(slots[index], pickerClick { change(action) }, {
            fill(it, T.lerp(T.SECONDARY_CONTAINER, T.PRIMARY_CONTAINER, hover), 8f)
            dropdownText(it, title, 6.6f, T.ON_SECONDARY_CONTAINER, Alignment.Center)
        })
    }
    Column(list) {
        for (config in names) item(config, 36f) { row ->
            ClientRow(row, config, config == active, { change { ConfigManager.switchConfig(config) } }) {
                deleting = config
            }
        }
    }
    val pending = deleting
    if (pending != null || status.isNotEmpty()) {
        val card = ComposeLayout.box(area, 280f, 94f, Alignment.Center)
        Element(area, Events(press = { _, _ -> deleting = null; status = "" }, scroll = {}), {
            fill(it, T.withAlpha(T.SHADOW, 90))
            fill(card, T.SURFACE_CONTAINER_HIGH, 10f)
        }) {
            val (message, buttons) = ComposeLayout.column(card.inset(10f), listOf(42f, 26f), 6f)
            Element(message, paint = {
                val title =
                    if (pending == null) status else Tr.Gui.CONFIG_DELETE_CONFIRM_TITLE.getTranslatedName() + " · " + pending
                dropdownText(it, title, 7f, T.TEXT_PRIMARY, Alignment.Center)
            })
            val (cancel, confirm) = buttons.divide(1f, 1f)
            if (pending != null) Button(cancel, Tr.Gui.CONFIG_DELETE_CONFIRM_CANCEL.getTranslatedName()) {
                deleting = null
            }
            Button(
                confirm,
                (if (pending == null) Tr.Gui.CONFIG_ERROR_OK else Tr.Gui.CONFIG_DELETE_CONFIRM_CONFIRM).getTranslatedName(),
                true
            ) {
                deleting = null
                status = ""
                if (pending != null) change { ConfigManager.deleteConfig(pending) }
            }
        }
    }
}

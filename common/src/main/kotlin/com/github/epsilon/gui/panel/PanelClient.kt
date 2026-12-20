package com.github.epsilon.gui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.modules.impl.ClientSetting
import java.awt.Desktop
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.theme.MD3Theme as T

@Composable
internal fun ClientTabs(modifier: Modifier = Modifier, selected: Int, select: (Int) -> Unit) {
    Column(modifier = modifier.padding(horizontal = 6.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
        ) {
            dropdownText(it, Tr.Gui.CLIENT_SETTINGS.getTranslatedName(), 8.3f, T.TEXT_PRIMARY)
        }
        TabStrip(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp),
            selected = selected,
            select = select
        )
        Spacer(modifier = Modifier.height(4.dp))
        key(selected) {
            val body = Modifier
                .fillMaxWidth()
                .weight(1f)
            when (selected) {
                0 -> PanelSettings(
                    modifier = body,
                    module = ClientSetting
                )

                1 -> Friends(modifier = body)
                else -> Configs(modifier = body)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
private fun TabStrip(modifier: Modifier = Modifier, selected: Int, select: (Int) -> Unit) {
    val labels = listOf(Tr.Gui.TAB_GENERAL, Tr.Gui.TAB_FRIEND, Tr.Gui.TAB_CONFIG)
    val index = motion(selected.toFloat(), 180L, start = selected.toFloat())
    val first = remember { LayoutCoordinates() }
    Row(
        modifier = modifier.drawBehind {
            val slot = first.bounds
            val bar = ComposeLayout.box(slot, minOf(56f, slot.width - 24f), 2.5f, Alignment.BottomCenter)
            fill(ComposeLayout.box(it, it.width, 1f, Alignment.BottomCenter), T.withAlpha(T.OUTLINE, 40))
            fill(bar.copy(x = bar.x + slot.width * index), T.PRIMARY)
        }
    ) {
        labels.forEachIndexed { i, label ->
            val interaction = rememberHoverState()
            val hover = panelHover(interaction)
            val tab = Modifier
                .weight(1f)
                .fillMaxHeight()
                .hoverable(interaction)
                .clickable { select(i) }
            Canvas(modifier = if (i == 0) tab.track(first) else tab) {
                fill(it, T.stateLayer(T.TEXT_PRIMARY, hover, 8), 6f)
                caption(it, label.getTranslatedName(), 6.6f, if (selected == i) T.PRIMARY else T.TEXT_MUTED)
            }
        }
    }
}

@Composable
private fun Friends(modifier: Modifier = Modifier) {
    var input by remember { mutableStateOf("") }
    var names by remember { mutableStateOf(FriendManager.getFriends().sorted()) }
    val add = {
        if (input.isNotBlank()) FriendManager.addFriend(input.trim())
        names = FriendManager.getFriends().sorted()
        input = ""
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LazyColumn(modifier = Modifier.weight(1f)) {
            if (names.isEmpty()) item("empty", 30f) { box ->
                Canvas(
                    modifier = box,
                    paint = { caption(it, Tr.Gui.FRIEND_EMPTY.getTranslatedName(), 7f, T.TEXT_MUTED) }
                )
            }
            for (name in names) item(name to "friend", 30f) { row ->
                ClientRow(
                    modifier = row,
                    name = name,
                    active = false
                ) {
                    FriendManager.removeFriend(name)
                    names = FriendManager.getFriends().sorted()
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PanelField(
                modifier = Modifier.weight(1f),
                value = input,
                hint = Tr.Gui.FRIEND_INPUT_PLACEHOLDER.getTranslatedName(),
                submit = add
            ) {
                input = it
            }
            PanelIcon(
                modifier = Modifier.size(28.dp),
                icon = IconChars.ADD,
                active = false,
                click = add
            )
        }
    }
}

@Composable
private fun ClientRow(
    modifier: Modifier = Modifier,
    name: String,
    active: Boolean,
    click: () -> Unit = {},
    remove: () -> Unit
) {
    val interaction = rememberHoverState()
    val hover = panelHover(interaction)
    Box(
        modifier = modifier
            .hoverable(interaction)
            .clickable(click)
            .drawBehind {
                fill(it, if (active) T.SECONDARY_CONTAINER else T.rowSurface(hover), T.CARD_RADIUS.toFloat())
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp, 0.dp, 36.dp, 0.dp)
        ) {
            dropdownText(it, name, 7.2f, T.TEXT_PRIMARY)
        }
        if (!active) PanelIcon(
            modifier = Modifier
                .size(22.dp)
                .align(Alignment.CenterEnd)
                .offset(x = (-5).dp),
            icon = IconChars.DELETE,
            active = false,
            click = remove
        )
    }
}

@Composable
private fun Configs(modifier: Modifier = Modifier) {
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
    Box(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LazyColumn(modifier = Modifier.weight(1f)) {
                for (config in names) item(config, 36f) { row ->
                    ClientRow(
                        modifier = row,
                        name = config,
                        active = config == active,
                        click = { change { ConfigManager.switchConfig(config) } }
                    ) {
                        deleting = config
                    }
                }
            }
            PanelField(
                modifier = Modifier.height(28.dp),
                value = name,
                hint = Tr.Gui.CONFIG_INPUT_PLACEHOLDER.getTranslatedName()
            ) {
                name = it.take(200)
            }
            for (line in actions.chunked(4)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for ((title, action) in line) {
                        val interaction = rememberHoverState()
                        val hover = panelHover(interaction)
                        Control(
                            modifier = Modifier
                                .weight(1f)
                                .hoverable(interaction),
                            events = pickerClick { change(action) },
                            paint = {
                                fill(it, T.lerp(T.SECONDARY_CONTAINER, T.PRIMARY_CONTAINER, hover), 8f)
                                dropdownText(it, title, 6.6f, T.ON_SECONDARY_CONTAINER, Alignment.Center)
                            }
                        )
                    }
                }
            }
        }
        val pending = deleting
        if (pending != null || status.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .events(Events(press = { _, _ -> deleting = null; status = "" }, scroll = {}))
                    .background(T.withAlpha(T.SHADOW, 90), 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .size(280.dp, 94.dp)
                        .background(T.SURFACE_CONTAINER_HIGH, 10.dp)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                    ) {
                        val title = if (pending == null) status
                        else Tr.Gui.CONFIG_DELETE_CONFIRM_TITLE.getTranslatedName() + " · " + pending
                        dropdownText(it, title, 7f, T.TEXT_PRIMARY, Alignment.Center)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        val action = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                        if (pending == null) Spacer(modifier = action)
                        else Button(
                            modifier = action,
                            title = Tr.Gui.CONFIG_DELETE_CONFIRM_CANCEL.getTranslatedName()
                        ) { deleting = null }
                        val ok = if (pending == null) Tr.Gui.CONFIG_ERROR_OK else Tr.Gui.CONFIG_DELETE_CONFIRM_CONFIRM
                        Button(
                            modifier = action,
                            title = ok.getTranslatedName(),
                            active = true
                        ) {
                            deleting = null
                            status = ""
                            if (pending != null) change { ConfigManager.deleteConfig(pending) }
                        }
                    }
                }
            }
        }
    }
}

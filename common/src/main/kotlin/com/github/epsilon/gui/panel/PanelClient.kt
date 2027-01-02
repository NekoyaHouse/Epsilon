package com.github.epsilon.gui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.graphics.text.IconMapping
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
        Text(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
            text = observe { Tr.Gui.CLIENT_SETTINGS.getTranslatedName() },
            size = 8.3f,
            color = T.TEXT_PRIMARY,
            alignment = Alignment.CenterStart,
            ellipsis = true
        )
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
            Text(
                modifier = (if (i == 0) tab.track(first) else tab)
                    .background(T.stateLayer(T.TEXT_PRIMARY, hover, 8), 6.dp),
                text = observe { label.getTranslatedName() },
                size = 6.6f,
                color = if (selected == i) T.PRIMARY else T.TEXT_MUTED
            )
        }
    }
}

@Composable
private fun Friends(modifier: Modifier = Modifier) {
    var input by remember { mutableStateOf("") }
    val names = observe { FriendManager.getFriends().sorted() }
    val add = {
        if (input.isNotBlank()) FriendManager.addFriend(input.trim())
        input = ""
    }
    val rows = Rows(itemHeight = 30f)
    if (names.isEmpty()) rows.item("empty") { box ->
        Text(
            modifier = box,
            text = observe { Tr.Gui.FRIEND_EMPTY.getTranslatedName() },
            size = 7f,
            color = T.TEXT_MUTED
        )
    }
    for (name in names) rows.item(name to "friend") { row ->
        ClientRow(
            modifier = row,
            name = name,
            active = false,
            leading = { PlayerHead(name, Modifier.size(16.dp)) }
        ) {
            FriendManager.removeFriend(name)
        }
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        PlaceRows(modifier = Modifier.weight(1f), rows = rows)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PanelField(
                modifier = Modifier.weight(1f),
                value = input,
                hint = observe { Tr.Gui.FRIEND_INPUT_PLACEHOLDER.getTranslatedName() },
                submit = add
            ) {
                input = it
            }
            PanelIcon(
                modifier = Modifier.size(28.dp),
                icon = IconMapping.ADD,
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
    leading: (@Composable () -> Unit)? = null,
    click: () -> Unit = {},
    remove: () -> Unit
) {
    val interaction = rememberHoverState()
    val hover = panelHover(interaction)
    Box(
        modifier = modifier
            .hoverable(interaction)
            .clickable(click)
            .background(if (active) T.SECONDARY_CONTAINER else T.rowSurface(hover), T.CARD_RADIUS.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp, 0.dp, 36.dp, 0.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leading?.invoke()
            Text(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                text = name,
                size = 7.2f,
                color = T.TEXT_PRIMARY,
                alignment = Alignment.CenterStart,
                ellipsis = true
            )
        }
        if (!active) PanelIcon(
            modifier = Modifier
                .size(22.dp)
                .align(Alignment.CenterEnd)
                .offset(x = (-5).dp),
            icon = IconMapping.DELETE,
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
                hint = observe { Tr.Gui.CONFIG_INPUT_PLACEHOLDER.getTranslatedName() }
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
                        Text(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .hoverable(interaction)
                                .clickable { change(action) }
                                .background(T.lerp(T.SECONDARY_CONTAINER, T.PRIMARY_CONTAINER, hover), 8.dp),
                            text = title,
                            size = 6.6f,
                            color = T.ON_SECONDARY_CONTAINER,
                            ellipsis = true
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
                    .background(T.scrim(90), 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .size(280.dp, 94.dp)
                        .background(T.SURFACE_CONTAINER_HIGH, 10.dp)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val title = if (pending == null) status
                    else observe { Tr.Gui.CONFIG_DELETE_CONFIRM_TITLE.getTranslatedName() } + " · " + pending
                    Text(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp),
                        text = title,
                        size = 7f,
                        color = T.TEXT_PRIMARY,
                        ellipsis = true
                    )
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
                            title = observe { Tr.Gui.CONFIG_DELETE_CONFIRM_CANCEL.getTranslatedName() }
                        ) { deleting = null }
                        val ok = if (pending == null) Tr.Gui.CONFIG_ERROR_OK else Tr.Gui.CONFIG_DELETE_CONFIRM_CONFIRM
                        Button(
                            modifier = action,
                            title = observe { ok.getTranslatedName() },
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

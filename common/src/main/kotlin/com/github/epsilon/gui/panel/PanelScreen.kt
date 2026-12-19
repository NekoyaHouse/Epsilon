package com.github.epsilon.gui.panel

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import java.awt.Color

object PanelScreen : ComposeScreen("PanelGui") {
    private var tab by mutableIntStateOf(0)
    fun openClientSettings() = apply { tab = Category.entries.size }

    @Composable
    internal override fun Content(bounds: Bounds) {
        var query by remember { mutableStateOf("") }
        var selected by remember { mutableStateOf<Module?>(null) }
        val area = panelBounds(bounds)
        val mode = remember { ClientSetting.panelEntranceAnimation }
        val progress = if (mode == ClientSetting.PanelEntranceAnimation.None) 1f else motion(1f, 360L)
        val remaining = 1f - progress
        val entrance = when (mode) {
            ClientSetting.PanelEntranceAnimation.Focus ->
                Entrance.centered(area, 1f - remaining * 0.08f, remaining * 14f, progress)
            ClientSetting.PanelEntranceAnimation.Slide -> Entrance(y = remaining * 32f, alpha = progress)
            else -> Entrance(alpha = progress)
        }
        val bg = Surface.current
        Element(bounds, Events(press = { at, _ -> if (at !in entrance.map(area) && ClientSetting.closeOnOutside) onClose() }),
            { fill(it, Color(0, 0, 0, (105 * progress).toInt()), 0f) })
        CompositionLocalProvider(LocalEntrance provides entrance) {
            SettingPopupHost(bounds, area) {
                PanelContent(area, bg, query, { query = it }, selected) { selected = it }
            }
        }
    }

    @Composable
    private fun PanelContent(
        area: Bounds, bg: Color, query: String, search: (String) -> Unit, selected: Module?, select: (Module?) -> Unit,
    ) {
        Element(area, paint = { fill(it, bg, 10f) }) {
            val (rail, main) = area.inset(7f).divide(1f, 5f, gap = 6f)
            val labels = Category.entries.map { it.getName() } + listOf(
                Tr.Gui.CLIENT_SETTINGS.getTranslatedName(), Tr.Gui.TAB_FRIEND.getTranslatedName(), Tr.Gui.TAB_CONFIG.getTranslatedName()
            )
            Column(rail) {
                labels.forEachIndexed { index, title ->
                    item(index, 27f) { Button(it, title, index == tab) { tab = index; search(""); select(null) } }
                }
            }
            key(tab) {
                when (tab - Category.entries.size) {
                    0 -> Column(main) { moduleSettings(ClientSetting) }
                    1 -> Column(main) { friends() }
                    2 -> Column(main) { configs() }
                    else -> {
                        val (list, detail) = main.divide(2f, 3f, gap = 6f)
                        val data = filtered(Category.entries[tab], query)
                        val current = selected?.takeIf { it in data } ?: data.firstOrNull()
                        Column(list) {
                            item("search") { Field(it, query, Tr.Gui.SEARCH.getTranslatedName(), change = search) }
                            item("sort") { Button(it, Tr.Gui.MODULES.getTranslatedName()) { ClientSetting.cycleModuleSort() } }
                            modules(data, current) { select(it) }
                        }
                        if (current != null) key(current) {
                            Column(detail) {
                                item("title") { Button(it, current.translatedName, observe { current.isEnabled }) { current.toggle() } }
                                moduleSettings(current)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun panelBounds(bounds: Bounds): Bounds = ComposeLayout.box(
    bounds.inset(6f),
    (bounds.width * 0.56f).coerceIn(528f, 584f),
    (bounds.height * 0.56f).coerceIn(300f, 324f),
    Alignment.Center,
)

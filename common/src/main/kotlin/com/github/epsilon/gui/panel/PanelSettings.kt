package com.github.epsilon.gui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.SettingLayoutPlanner
import com.github.epsilon.settings.SettingLayoutPlanner.Section
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.theme.MD3Theme as T

@Composable
internal fun PanelSettings(modifier: Modifier = Modifier, module: Module) {
    PanelEnumNavigation()
    val sections = observe { SettingLayoutPlanner.plan(module.name, module.settings.filter { it.isVisible }) }
    val rows = Rows(itemHeight = 28f)
    for (section in sections) key(section.key()) { rows.Section(section, 0) }
    if (rows.entries.isEmpty()) rows.item("empty") { slot ->
        Canvas(
            modifier = slot,
            paint = { caption(it, Tr.Gui.NO_SETTINGS.getTranslatedName(), 7f, T.TEXT_MUTED) }
        )
    }
    PlaceRows(
        modifier = modifier,
        rows = rows,
        scrollKey = module,
        scrollDuration = 150L,
        scrollStep = 24f
    )
}

@Composable
@NonRestartableComposable
private fun Rows.Section(section: Section, depth: Int) {
    val grouped = section.hasHeader()
    val open = observe { !section.isCollapsed() }
    val progress = expansion(open, 180L)
    val children = if (grouped) Rows(itemHeight = 28f) else this
    if (progress > 0f) for (entry in section.elements()) when (entry) {
        is Section.SettingElement -> key(entry.setting()) { children.Setting(entry.setting()) }
        is Section.GroupElement -> key(entry.section().key()) { children.Section(entry.section(), depth + 1) }
    }
    if (!grouped) return
    item(section.key(), 30f + (children.height() + 8f) * progress) { card ->
        val interaction = rememberHoverState()
        val hover = panelHover(interaction)
        Column(
            modifier = card
                .clipToBounds()
                .drawBehind {
                    fill(it, T.withAlpha(T.OUTLINE, 45 + depth.coerceAtMost(3) * 10), T.CARD_RADIUS.toFloat())
                    fill(
                        it.inset(1f),
                        T.lerp(T.SURFACE_CONTAINER_LOW, T.SURFACE_CONTAINER, progress),
                        T.CARD_RADIUS - 1f
                    )
                }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .hoverable(interaction)
                    .clickable {
                        section.toggleCollapsed()
                        SoundManager.playInUi(if (section.isCollapsed()) SoundKey.SETTINGS_CLOSE else SoundKey.SETTINGS_OPEN)
                    }
                    .drawBehind {
                        fill(it, T.stateLayer(T.TEXT_PRIMARY, hover, 15), T.CARD_RADIUS.toFloat())
                    }
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) { dropdownText(it, section.title(), 7.2f, T.TEXT_PRIMARY) }
                Canvas(modifier = Modifier.size(22.dp, 14.dp)) {
                    fill(it, T.SECONDARY_CONTAINER, 7f)
                    caption(it, section.totalSettingCount().toString(), 5.8f, T.ON_SECONDARY_CONTAINER)
                }
                Canvas(
                    modifier = Modifier
                        .width(14.dp)
                        .fillMaxHeight()
                ) {
                    addChevronTriangle(it.x + it.width / 2, it.y + it.height / 2, 3f, progress, T.TEXT_SECONDARY)
                }
            }
            if (progress > 0f) RowGroup(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(4.dp),
                rows = children
            )
        }
    }
}

package com.github.epsilon.gui.panel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import com.github.epsilon.gui.dropdown.dropdownText
import com.github.epsilon.gui.dropdown.padSides
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.SettingLayoutPlanner
import com.github.epsilon.settings.SettingLayoutPlanner.Section
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.theme.MD3Theme as T

@Composable
internal fun PanelSettings(area: Bounds, module: Module) {
    PanelEnumNavigation()
    val sections = observe { SettingLayoutPlanner.plan(module.name, module.settings.filter { it.isVisible }) }
    val rows = Rows(itemHeight = 28f)
    for (section in sections) key(section.key()) { rows.section(section, 0) }
    if (rows.entries.isEmpty()) rows.item("empty") { slot ->
        Element(slot, paint = { caption(it, Tr.Gui.NO_SETTINGS.getTranslatedName(), 7f, T.TEXT_MUTED) })
    }
    PlaceRows(area, rows, scrollKey = module, scrollDuration = 150L, scrollStep = 24f)
}

@Composable
@NonRestartableComposable
private fun Rows.section(section: Section, depth: Int) {
    val grouped = section.hasHeader()
    val open = observe { !section.isCollapsed() }
    val progress = expansion(open, 180L)
    val children = if (grouped) Rows(itemHeight = 28f) else this
    if (progress > 0f) for (entry in section.elements()) when (entry) {
        is Section.SettingElement -> key(entry.setting()) { children.setting(entry.setting()) }
        is Section.GroupElement -> key(entry.section().key()) { children.section(entry.section(), depth + 1) }
    }
    if (!grouped) return
    item(section.key(), 30f + (children.height() + 8f) * progress) { card ->
        val (header, content) = ComposeLayout.column(card, listOf(30f, card.height - 30f))
        val hover = panelHover(header)
        Element(card, paint = {
            fill(it, T.withAlpha(T.OUTLINE, 45 + depth.coerceAtMost(3) * 10), T.CARD_RADIUS.toFloat())
            fill(it.inset(1f), T.lerp(T.SURFACE_CONTAINER_LOW, T.SURFACE_CONTAINER, progress), T.CARD_RADIUS - 1f)
        }) {
            Element(header, pickerClick {
                section.toggleCollapsed()
                SoundManager.playInUi(if (section.isCollapsed()) SoundKey.SETTINGS_CLOSE else SoundKey.SETTINGS_OPEN)
            }, {
                fill(it, T.stateLayer(T.TEXT_PRIMARY, hover, 15), T.CARD_RADIUS.toFloat())
                val line = it.padSides(8f)
                val (title, count, arrow) = ComposeLayout.row(line, listOf(line.width - 44f, 22f, 14f), 4f)
                dropdownText(title, section.title(), 7.2f, T.TEXT_PRIMARY)
                val chip = ComposeLayout.box(count, 22f, 14f, Alignment.Center)
                fill(chip, T.SECONDARY_CONTAINER, 7f)
                caption(chip, section.totalSettingCount().toString(), 5.8f, T.ON_SECONDARY_CONTAINER)
                addChevronTriangle(
                    arrow.x + arrow.width / 2,
                    arrow.y + arrow.height / 2,
                    3f,
                    progress,
                    T.TEXT_SECONDARY
                )
            })
            if (content.height > 0f) Element(content) {
                val body = content.copy(height = children.height() + 8f).inset(4f)
                val slots = ComposeLayout.column(body, children.entries.map { it.height }, children.spacing)
                children.entries.forEachIndexed { i, child -> key(child.id) { child.content(slots[i]) } }
            }
        }
    }
}

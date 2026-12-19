package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import com.github.epsilon.graphics.render2d.CanvasItemAtlas
import com.github.epsilon.graphics.render2d.Render2DBounds
import com.github.epsilon.graphics.render2d.Render2DCommand
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.gameplay.world.BlockRegistryUtils
import com.github.epsilon.settings.impl.RegistryListSetting
import com.github.epsilon.settings.impl.StringListSetting
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.EntityType
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.Block
import java.awt.Color
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

@Composable
private fun ListHeader(area: Bounds, title: String, count: Int, registry: Boolean): Pair<Bounds, Bounds> {
    val (header, field, body) = ComposeLayout.column(area, listOf(14f, 18f, area.height - 44f), 6f)
    val (name, summary) = header.divide(2f, 1f)
    Element(name, paint = { caption(it, title, 7f, MD3Theme.TEXT_PRIMARY, Alignment.CenterStart) })
    Element(summary, paint = {
        val suffix = if (registry) Tr.Gui.LIST_SELECTED else Tr.Gui.LIST_ENTRIES
        caption(it, count.toString() + suffix.getTranslatedName(), 5.7f, MD3Theme.TEXT_SECONDARY, Alignment.CenterEnd)
    })
    return field to body
}

@Composable
internal fun StringPicker(area: Bounds, setting: StringListSetting, dismiss: () -> Unit) {
    val entries = observe { setting.value }
    val (field, body) = ListHeader(area, setting.displayName, entries.size, false)
    var input by remember { mutableStateOf("") }
    val submit = {
        if (input.isNotBlank()) {
            setting.add(input.trim())
            input = ""
        }
    }
    val (editor, add) = ComposeLayout.row(field, listOf(field.width - 21f, 18f), 3f)
    Field(editor, input, Tr.Gui.LIST_TYPE_TO_ADD.getTranslatedName(), submit = submit, dismiss = dismiss) {
        if (it.length <= 64) input = it
    }
    Action(add, "+", input.isNotBlank(), submit)
    val rows = Rows(spacing = 2f, itemHeight = 18f)
    entries.forEachIndexed { index, entry ->
        rows.item(entry) { row ->
            val (title, up, down, remove) = ComposeLayout.row(row, listOf(row.width - 51f, 14f, 14f, 14f), 3f)
            fun move(to: Int) {
                setting.value = entries.toMutableList().apply { add(to, removeAt(index)) }
            }
            Element(row, paint = { fill(it, MD3Theme.SURFACE_CONTAINER) }) {
                Element(title, paint = { label(it, entry, MD3Theme.TEXT_PRIMARY, 5.7f) })
                Action(up, "↑", index > 0) { move(index - 1) }
                Action(down, "↓", index < entries.lastIndex) { move(index + 1) }
                Action(remove, "-", true) { setting.remove(entry) }
            }
        }
    }
    PlaceRows(body, rows, scrollStep = 24f)
}

@Composable
private fun Action(area: Bounds, text: String, enabled: Boolean, click: () -> Unit) {
    val hovered = enabled && pointerPosition() in area
    Element(area, if (enabled) pickerClick(click) else null, {
        if (hovered) fill(it, MD3Theme.PRIMARY_CONTAINER, 4f)
        caption(it, text, 6f, if (enabled) MD3Theme.PRIMARY else MD3Theme.TEXT_MUTED)
    })
}

private data class Choice<T>(val entry: T, val id: String, val name: String, val icon: Item?)

private fun <T : Any> choices(setting: RegistryListSetting<T>): Map<T, Choice<T>> {
    val type = setting.registryType
    val enchantments = if (type == RegistryListSetting.Type.ENCHANTMENT)
        mc.level?.registryAccess()?.lookup(Registries.ENCHANTMENT)?.orElse(null) else null
    val source = setting.getRegistry()?.asSequence()
        ?: enchantments?.keySet()?.asSequence()?.mapNotNull { type.fromId<T>(it.toString()) }
        ?: emptySequence()
    return (source + setting.value.asSequence()).distinct().filter { setting.getFilter()?.test(it) != false }
        .map { entry ->
            val id = type.toId(entry)
            val icon = when (entry) {
                is Block -> entry.asItem()
                is Item -> entry
                is EntityType<*> -> BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(id + "_spawn_egg"))
                    .orElseGet { BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(id)).orElse(null) }

                else -> null
            }?.takeIf { it.builtInRegistryHolder().areComponentsBound() }
            val path = id.substringAfter(':')
            val name = when (entry) {
                is Block -> BlockRegistryUtils.displayName(entry)
                is Item -> icon?.defaultInstance?.hoverName?.string
                is EntityType<*> -> entry.description.string
                is String -> enchantments?.getOptional(Identifier.tryParse(id))?.orElse(null)?.description()?.string
                else -> if (type == RegistryListSetting.Type.SOUND_EVENT) path else null
            } ?: path.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
            Choice(entry, id, name, icon)
        }.sortedBy { it.id }.associateBy { it.entry }
}

@Composable
internal fun <T : Any> RegistryPicker(area: Bounds, setting: RegistryListSetting<T>, dismiss: () -> Unit) {
    val entries = remember(setting) { choices(setting) }
    val selected = observe { setting.value }
    var query by remember { mutableStateOf("") }
    val (field, body) = ListHeader(area, setting.displayName, selected.size, true)
    Field(field, query, Tr.Gui.LIST_SEARCH.getTranslatedName(), dismiss = dismiss) {
        if (it.length <= 64) query = it
    }
    val (available, chosen) = body.divide(1f, 1f, gap = 6f)
    val needle = query.trim()
    val matches = remember(entries, needle) {
        entries.filterValues { it.id.contains(needle, true) || it.name.contains(needle, true) }
    }
    val remaining = remember(matches, selected) {
        val used = selected.toSet()
        matches.values.filterNot { it.entry in used }
    }
    val previews = remember { PickerPreviews() }
    DisposableEffect(previews) { onDispose { previews.atlas.close() } }
    Element(body, paint = { previews.prepare() })
    ChoiceColumn(previews, available, Tr.Gui.LIST_AVAILABLE.getTranslatedName(), remaining, needle, false, setting::add)
    ChoiceColumn(
        previews,
        chosen,
        Tr.Gui.LIST_SELECTED_HEADER.getTranslatedName(),
        selected.mapNotNull(matches::get),
        needle,
        true,
        setting::remove
    )
}

@Composable
private fun <T> ChoiceColumn(
    previews: PickerPreviews, area: Bounds, title: String, choices: List<Choice<T>>, query: String,
    selected: Boolean, change: (T) -> Unit
) {
    val (header, body) = ComposeLayout.column(area, listOf(14f, area.height - 14f), 0f)
    Element(header, paint = { caption(it, title, 5.7f, MD3Theme.TEXT_SECONDARY, Alignment.CenterStart) })
    val rows = remember(choices, selected, change) {
        Rows(spacing = 2f, itemHeight = 18f).apply {
            for (choice in choices) item(choice.id) { row ->
                val hover = pointerPosition() in row
                val iconWidth = if (choice.icon == null) 0f else 18f
                val (name, icon, action) = ComposeLayout.row(
                    row,
                    listOf(row.width - iconWidth - 16f, iconWidth, 16f),
                    0f
                )
                val preview = choice.icon?.let { item ->
                    val slot = ComposeLayout.box(icon, 14f, 14f, Alignment.Center)
                    val command = remember(item, slot) {
                        Render2DCommand.Item(
                            0, 0L, Render2DBounds.of(slot.x, slot.y, slot.width, slot.height),
                            null, item.defaultInstance, Color.WHITE, null, 0, false, null, true
                        )
                    }
                    DisposableEffect(command) {
                        previews.visible.add(command)
                        onDispose { previews.visible.remove(command) }
                    }
                    command
                }
                Element(row, pickerClick { change(choice.entry) }, {
                    val base = if (selected) MD3Theme.SECONDARY_CONTAINER else MD3Theme.SURFACE_CONTAINER
                    fill(it, if (hover) MD3Theme.PRIMARY_CONTAINER else base)
                    caption(action, if (selected) "-" else "+", 6f, MD3Theme.PRIMARY)
                    previews.images[preview]?.forEach { image ->
                        if (image is Render2DCommand.Texture) with(image) {
                            addTexture(
                                texture,
                                bounds.x,
                                bounds.y,
                                bounds.width,
                                bounds.height,
                                u0,
                                v0,
                                u1,
                                v1,
                                color,
                                image
                            )
                        }
                    }
                }) {
                    Element(name, paint = { label(it, choice.name, MD3Theme.TEXT_PRIMARY, 5.7f) })
                }
            }
        }
    }
    PlaceRows(body, rows, scrollKey = query, scrollStep = 24f)
}

/** 先批量准备两栏可见物品的图集，再在各行的裁剪区内绘制纹理。 */
private class PickerPreviews {
    val atlas = CanvasItemAtlas(textMetrics)
    val visible = mutableListOf<Render2DCommand.Item>()
    var images = emptyMap<Render2DCommand.Item, List<Render2DCommand>>()
    fun prepare() {
        images = if (visible.isEmpty()) emptyMap() else atlas.prepare(visible)
    }
}

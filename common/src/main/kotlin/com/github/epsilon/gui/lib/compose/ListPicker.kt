package com.github.epsilon.gui.lib.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.entity.EntityType
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.Block
import java.awt.Color
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

@Composable
private fun ListHeader(title: String, count: Int, registry: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            modifier = Modifier
                .weight(2f)
                .fillMaxHeight(),
            text = title,
            size = 7f,
            color = MD3Theme.TEXT_PRIMARY,
            alignment = Alignment.CenterStart
        )
        val suffix = if (registry) Tr.Gui.LIST_SELECTED else Tr.Gui.LIST_ENTRIES
        Text(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            text = observe { count.toString() + suffix.getTranslatedName() },
            size = 5.7f,
            color = MD3Theme.TEXT_SECONDARY,
            alignment = Alignment.CenterEnd
        )
    }
}

@Composable
internal fun StringPicker(modifier: Modifier = Modifier, setting: StringListSetting, dismiss: () -> Unit) {
    val entries = observe { setting.value }
    var input by remember { mutableStateOf("") }
    val submit = {
        if (input.isNotBlank()) {
            setting.add(input.trim())
            input = ""
        }
    }
    val rows = Rows(spacing = 2f, itemHeight = 18f)
    entries.forEachIndexed { index, entry ->
        rows.item(entry) { row ->
            fun move(to: Int) {
                setting.value = entries.toMutableList().apply { add(to, removeAt(index)) }
            }
            Row(
                modifier = row.background(MD3Theme.SURFACE_CONTAINER, 5.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                ListItemText(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    text = entry,
                    size = 5.7f,
                    color = MD3Theme.TEXT_PRIMARY
                )
                val button = Modifier
                    .width(14.dp)
                    .fillMaxHeight()
                Action(
                    modifier = button,
                    text = "↑",
                    enabled = index > 0
                ) { move(index - 1) }
                Action(
                    modifier = button,
                    text = "↓",
                    enabled = index < entries.lastIndex
                ) { move(index + 1) }
                Action(
                    modifier = button,
                    text = "-",
                    enabled = true
                ) { setting.remove(entry) }
            }
        }
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ListHeader(setting.displayName, entries.size, false)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Field(
                modifier = Modifier.weight(1f),
                value = input,
                hint = observe { Tr.Gui.LIST_TYPE_TO_ADD.getTranslatedName() },
                submit = submit,
                dismiss = dismiss
            ) { if (it.length <= 64) input = it }
            Action(
                modifier = Modifier.size(18.dp),
                text = "+",
                enabled = input.isNotBlank(),
                click = submit
            )
        }
        PlaceRows(
            modifier = Modifier.weight(1f),
            rows = rows,
            scrollStep = 24f
        )
    }
}

@Composable
private fun Action(modifier: Modifier = Modifier, text: String, enabled: Boolean, click: () -> Unit) {
    val interaction = rememberHoverState()
    val action = if (enabled) modifier
        .hoverable(interaction)
        .clickable(click) else modifier
    Text(
        modifier = if (enabled && interaction.hovered) action.background(MD3Theme.PRIMARY_CONTAINER, 4.dp) else action,
        text = text,
        size = 6f,
        color = if (enabled) MD3Theme.PRIMARY else MD3Theme.TEXT_MUTED
    )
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
                is MobEffect -> entry.displayName.string
                is String -> enchantments?.getOptional(Identifier.tryParse(id))?.orElse(null)?.description()?.string
                else -> if (type == RegistryListSetting.Type.SOUND_EVENT) path else null
            } ?: path.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
            Choice(entry, id, name, icon)
        }.sortedBy { it.id }.associateBy { it.entry }
}

@Composable
internal fun <T : Any> RegistryPicker(
    modifier: Modifier = Modifier,
    setting: RegistryListSetting<T>,
    dismiss: () -> Unit
) {
    val entries = remember(setting) { choices(setting) }
    val selected = observe { setting.value }
    var query by remember { mutableStateOf("") }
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
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ListHeader(setting.displayName, selected.size, true)
        Field(
            modifier = Modifier.height(18.dp),
            value = query,
            hint = observe { Tr.Gui.LIST_SEARCH.getTranslatedName() },
            dismiss = dismiss
        ) {
            if (it.length <= 64) query = it
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .drawBehind { previews.prepare() },
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val column = Modifier
                .weight(1f)
                .fillMaxHeight()
            ChoiceColumn(
                modifier = column,
                previews = previews,
                title = observe { Tr.Gui.LIST_AVAILABLE.getTranslatedName() },
                choices = remaining,
                query = needle,
                selected = false,
                change = setting::add
            )
            ChoiceColumn(
                modifier = column,
                previews = previews,
                title = observe { Tr.Gui.LIST_SELECTED_HEADER.getTranslatedName() },
                choices = selected.mapNotNull(matches::get),
                query = needle,
                selected = true,
                change = setting::remove
            )
        }
    }
}

@Composable
private fun <T> ChoiceColumn(
    modifier: Modifier = Modifier,
    previews: PickerPreviews,
    title: String,
    choices: List<Choice<T>>,
    query: String,
    selected: Boolean,
    change: (T) -> Unit
) {
    val rows = remember(choices, selected, change) {
        Rows(spacing = 2f, itemHeight = 18f).apply {
            for (choice in choices) item(choice.id) { row ->
                val interaction = rememberHoverState()
                val hover = interaction.hovered
                val base = if (selected) MD3Theme.SECONDARY_CONTAINER else MD3Theme.SURFACE_CONTAINER
                Row(
                    modifier = row
                        .hoverable(interaction)
                        .clickable { change(choice.entry) }
                        .background(if (hover) MD3Theme.PRIMARY_CONTAINER else base, 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ListItemText(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        text = choice.name,
                        size = 5.7f,
                        color = MD3Theme.TEXT_PRIMARY
                    )
                    if (choice.icon != null) Box(
                        modifier = Modifier
                            .width(18.dp)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        ItemPreview(
                            modifier = Modifier.size(14.dp),
                            previews = previews,
                            item = choice.icon
                        )
                    }
                    Text(
                        modifier = Modifier
                            .width(16.dp)
                            .fillMaxHeight(),
                        text = if (selected) "-" else "+",
                        size = 6f,
                        color = MD3Theme.PRIMARY
                    )
                }
            }
        }
    }
    Column(modifier = modifier) {
        Text(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp),
            text = title,
            size = 5.7f,
            color = MD3Theme.TEXT_SECONDARY,
            alignment = Alignment.CenterStart
        )
        PlaceRows(
            modifier = Modifier.weight(1f),
            rows = rows,
            scrollKey = query,
            scrollStep = 24f
        )
    }
}

@Composable
private fun ItemPreview(modifier: Modifier = Modifier, previews: PickerPreviews, item: Item) {
    val position = remember { LayoutCoordinates() }
    val preview = remember(item) { ItemSlot(item, position) }
    DisposableEffect(preview) {
        previews.visible.add(preview)
        onDispose { previews.visible.remove(preview) }
    }
    Canvas(modifier = modifier.track(position)) {
        previews.images[preview.command]?.forEach { image ->
            if (image is Render2DCommand.Texture) with(image) {
                addTexture(
                    texture,
                    bounds.x,
                    bounds.y,
                    bounds.width,
                    bounds.height,
                    u0 = u0,
                    v0 = v0,
                    u1 = u1,
                    v1 = v1,
                    color = color,
                    image = image
                )
            }
        }
    }
}

private class ItemSlot(val item: Item, val position: LayoutCoordinates) {
    private var previous: Bounds? = null
    lateinit var command: Render2DCommand.Item
    fun prepare(): Render2DCommand.Item {
        val slot = position.bounds
        if (previous != slot) {
            previous = slot
            command = Render2DCommand.Item(
                0, 0L, Render2DBounds.of(slot.x, slot.y, slot.width, slot.height),
                null, item.defaultInstance, Color.WHITE, null, 0, false, null, true
            )
        }
        return command
    }
}

/** 先批量准备两栏可见物品的图集，再在各行的裁剪区内绘制纹理。 */
private class PickerPreviews {
    val atlas = CanvasItemAtlas(textMetrics)
    val visible = mutableListOf<ItemSlot>()
    var images = emptyMap<Render2DCommand.Item, List<Render2DCommand>>()
    fun prepare() {
        images = if (visible.isEmpty()) emptyMap() else atlas.prepare(visible.map { it.prepare() })
    }
}

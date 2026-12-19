package com.github.epsilon.elements.impl

import com.github.epsilon.elements.HudModule
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.gui.hudeditor.HudEditorScreen
import com.github.epsilon.gui.lib.Item
import com.github.epsilon.gui.lib.Rect
import com.github.epsilon.gui.lib.TextWithShadow
import com.github.epsilon.gui.lib.UiScope
import com.google.common.base.Suppliers
import net.minecraft.client.DeltaTracker
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.awt.Color
import java.util.*
import java.util.function.Supplier
import kotlin.math.roundToInt

object Armor : HudModule("Armor", 0f, 0f, 120f, 80f) {

    private val scale by doubleSetting("Scale", 1.0, 0.5..2.0, 0.1)
    private val classic by boolSetting("Classic", false)
    private val armorCount by boolSetting("Armor Count", true)
    private val countElytras by boolSetting("Count Elytras", false, { armorCount })
    private val durabilityPercentage by boolSetting("Durability Percentage", true)
    private val durabilityBar by boolSetting("Durability Bar", false)

    private val textRendererSupplier: Supplier<TextMetrics> =
        Suppliers.memoize { TextMetrics() }

    private val armorCounts = IntArray(4)
    private var countsInitialized: Boolean = false

    private var frameEntries: List<ArmorEntry> = emptyList()
    private var frameLayout: Layout? = null

    private var cachedPreviewStacks: Array<ItemStack>? = null

    private fun getPreviewStacksOrNull(): Array<ItemStack>? {
        cachedPreviewStacks?.let { return it }
        val items = arrayOf(
            Items.NETHERITE_HELMET,
            Items.NETHERITE_CHESTPLATE,
            Items.NETHERITE_LEGGINGS,
            Items.NETHERITE_BOOTS,
        )
        if (!items.all { it.builtInRegistryHolder().areComponentsBound() }) {
            return null
        }
        return arrayOf(
            createPreviewStack(items[0], 0.92f),
            createPreviewStack(items[1], 0.68f),
            createPreviewStack(items[2], 0.42f),
            createPreviewStack(items[3], 0.18f),
        ).also { cachedPreviewStacks = it }
    }

    init {
        onEnable {
            resetState()
        }

        onDisable {
            resetState()
        }

        handler<GameLeftEvent> {
            resetState()
        }

        safeEventHandler<PlayerTickEvent.Post> {
            refreshArmorCounts(player)
        }
    }

    override fun measure(deltaTracker: DeltaTracker) {
        val textRenderer = textRendererSupplier.get()
        val s = scale.toFloat()
        val slotStep = BASE_SLOT_STEP * s
        val itemSize = BASE_ITEM_SIZE * s
        val padding = BASE_PADDING * s
        val barHeight = BASE_BAR_HEIGHT * s
        val fontSize = BASE_FONT_SIZE * s
        val countFontSize = BASE_COUNT_FONT_SIZE * s
        val textHeight = textRenderer.getHeight(fontSize)
        val countHeight = textRenderer.getHeight(countFontSize)

        val entries = collectEntries()
        frameEntries = entries

        val totalWidth: Float
        val totalHeight: Float
        if (classic) {
            totalWidth = slotStep * 4.0f
            totalHeight = if (durabilityPercentage) {
                maxOf(
                    36.0f * s,
                    padding + textHeight + padding + itemSize + (if (durabilityBar) barHeight else 0.0f) + padding
                )
            } else {
                padding + itemSize + (if (durabilityBar) barHeight else 0.0f) + padding
            }
        } else {
            var maxTextWidth = 0.0f
            if (durabilityPercentage) {
                for (entry in entries) {
                    if (entry.modernText.isNotEmpty()) {
                        maxTextWidth = maxOf(maxTextWidth, textRenderer.getWidth(entry.modernText, fontSize))
                    }
                }
            }
            totalWidth = if (durabilityPercentage) {
                if (maxTextWidth > 0.0f) {
                    maxTextWidth + MODERN_TEXT_OFFSET * s + padding
                } else {
                    DEFAULT_MODERN_WIDTH * s
                }
            } else {
                slotStep
            }
            totalHeight = slotStep * 4.0f
        }

        frameLayout = Layout(
            scale = s,
            slotStep = slotStep,
            itemSize = itemSize,
            padding = padding,
            barHeight = barHeight,
            fontSize = fontSize,
            countFontSize = countFontSize,
            textHeight = textHeight,
            countHeight = countHeight,
            totalWidth = totalWidth,
            totalHeight = totalHeight,
        )
        setBounds(totalWidth, totalHeight)
    }

    override fun UiScope.drawUi(deltaTracker: DeltaTracker) {
        val layout = frameLayout ?: return
        val entries = frameEntries
        if (entries.isEmpty()) return

        val textRenderer = textRendererSupplier.get()

        if (classic) {
            drawClassic(textRenderer, layout, entries)
        } else {
            drawModern(textRenderer, layout, entries)
        }
    }

    private fun UiScope.drawClassic(
        textRenderer: TextMetrics,
        layout: Layout,
        entries: List<ArmorEntry>,
    ) {
        val labelAbove = verticalAnchor != VerticalAnchor.Top
        val itemY = if (durabilityPercentage && labelAbove) {
            layout.padding + layout.textHeight + layout.padding
        } else {
            layout.padding
        }

        for (entry in entries) {
            if (entry.stack.isEmpty) continue

            val slotX = entry.index * layout.slotStep
            val itemX = slotX + layout.padding

            Item(entry.stack, itemX, itemY, layout.itemSize, decorations = false)
            drawDurabilityBar(layout, entry, itemX, itemY)

            if (durabilityPercentage && entry.damageable) {
                val text = entry.classicText
                val textWidth = textRenderer.getWidth(text, layout.fontSize)
                val duraX = slotX + layout.slotStep * 0.5f - textWidth * 0.5f
                val duraY = if (labelAbove) {
                    layout.padding
                } else {
                    itemY + layout.itemSize + (if (durabilityBar) layout.barHeight else 0.0f) + layout.padding
                }
                TextWithShadow(text, duraX, duraY, layout.fontSize, entry.duraColor)
            }

            drawArmorCount(textRenderer, layout, entry, itemX, itemY)
        }
    }

    private fun UiScope.drawModern(
        textRenderer: TextMetrics,
        layout: Layout,
        entries: List<ArmorEntry>,
    ) {
        val alignRight = horizontalAnchor == HorizontalAnchor.Right
        val itemX = if (!alignRight) {
            layout.padding
        } else {
            layout.totalWidth - layout.itemSize - layout.padding
        }

        for (entry in entries) {
            if (entry.stack.isEmpty) continue

            val slotY = entry.index * layout.slotStep
            val itemY = slotY + layout.padding

            Item(entry.stack, itemX, itemY, layout.itemSize, decorations = false)
            drawDurabilityBar(layout, entry, itemX, itemY)

            if (durabilityPercentage && entry.damageable) {
                val text = entry.modernText
                val textWidth = textRenderer.getWidth(text, layout.fontSize)
                val duraX = if (!alignRight) {
                    MODERN_TEXT_OFFSET * layout.scale
                } else {
                    layout.totalWidth - MODERN_TEXT_OFFSET * layout.scale - textWidth
                }
                val duraY = slotY + layout.slotStep * 0.5f - layout.textHeight * 0.5f
                TextWithShadow(text, duraX, duraY, layout.fontSize, entry.duraColor)
            }

            drawArmorCount(textRenderer, layout, entry, itemX, itemY)
        }
    }

    private fun UiScope.drawDurabilityBar(
        layout: Layout,
        entry: ArmorEntry,
        itemX: Float,
        itemY: Float,
    ) {
        if (!durabilityBar || !entry.damageable) return
        val barY = itemY + layout.itemSize
        val barWidth = (layout.itemSize * entry.duraMultiplier).coerceIn(0.0f, layout.itemSize)
        Rect(itemX, barY, layout.itemSize, layout.barHeight, Color.BLACK)
        if (barWidth > 0.0f) {
            Rect(itemX, barY, barWidth, layout.barHeight, entry.duraColor)
        }
    }

    private fun UiScope.drawArmorCount(
        textRenderer: TextMetrics,
        layout: Layout,
        entry: ArmorEntry,
        itemX: Float,
        itemY: Float,
    ) {
        if (!armorCount) return
        val countText = entry.count.toString()
        val countWidth = textRenderer.getWidth(countText, layout.countFontSize)
        TextWithShadow(
            countText,
            itemX + layout.itemSize - countWidth,
            itemY + layout.itemSize - layout.countHeight,
            layout.countFontSize,
            Color.WHITE,
        )
    }

    private fun collectEntries(): List<ArmorEntry> {
        val player = mc.player
        val inEditor = mc.gui.screen() is HudEditorScreen

        if (player != null) {
            if (!countsInitialized) {
                refreshArmorCounts(player)
            }
            val liveStacks = Array(4) { i -> player.getItemBySlot(ARMOR_SLOTS[i]) }
            val hasAnyArmor = liveStacks.any { !it.isEmpty }
            if (hasAnyArmor || !inEditor) {
                return List(4) { i -> buildEntry(i, liveStacks[i], armorCounts[i]) }
            }
        }

        if (inEditor) {
            val stacks = getPreviewStacksOrNull() ?: return emptyList()
            return List(4) { i -> buildEntry(i, stacks[i], PREVIEW_COUNTS[i]) }
        }

        return emptyList()
    }

    private fun buildEntry(index: Int, stack: ItemStack, count: Int): ArmorEntry {
        if (stack.isEmpty) {
            return ArmorEntry(index, ItemStack.EMPTY, count, false, 0.0f, Color.WHITE, "", "")
        }

        val maxDamage = stack.maxDamage
        if (!stack.isDamageableItem || maxDamage <= 0) {
            return ArmorEntry(index, stack, count, false, 1.0f, Color.WHITE, "", "")
        }

        val dura = (maxDamage - stack.damageValue).coerceAtLeast(0)
        val duraMultiplier = (dura.toFloat() / maxDamage.toFloat()).coerceIn(0.0f, 1.0f)
        val duraPercent = (duraMultiplier * 1000.0f).roundToInt() / 10.0f
        val duraColor = durabilityColor(duraPercent)
        val classicText = duraPercent.toInt().toString()
        val modernText = String.format(Locale.ROOT, "%d/%d  (%.1f%%)", dura, maxDamage, duraPercent)

        return ArmorEntry(index, stack, count, true, duraMultiplier, duraColor, classicText, modernText)
    }

    private fun refreshArmorCounts(player: LocalPlayer) {
        val inventory = player.inventory
        for (i in ARMOR_SLOTS.indices) {
            val equipped = player.getItemBySlot(ARMOR_SLOTS[i])
            if (equipped.isEmpty) {
                armorCounts[i] = 0
                continue
            }
            val targetItem = if (i == 1 && equipped.`is`(Items.ELYTRA) && !countElytras) {
                resolveFallbackChestplate(player)
            } else {
                equipped.item
            }
            armorCounts[i] = inventory.countItem(targetItem)
        }
        countsInitialized = true
    }

    private fun resolveFallbackChestplate(player: LocalPlayer): Item {
        val inventory = player.inventory
        if (inventory.countItem(Items.NETHERITE_CHESTPLATE) > 0) return Items.NETHERITE_CHESTPLATE
        if (inventory.countItem(Items.DIAMOND_CHESTPLATE) > 0) return Items.DIAMOND_CHESTPLATE

        val hasNetheriteArmor = player.getItemBySlot(EquipmentSlot.HEAD).`is`(Items.NETHERITE_HELMET) ||
                player.getItemBySlot(EquipmentSlot.LEGS).`is`(Items.NETHERITE_LEGGINGS) ||
                player.getItemBySlot(EquipmentSlot.FEET).`is`(Items.NETHERITE_BOOTS)
        return if (hasNetheriteArmor) Items.NETHERITE_CHESTPLATE else Items.DIAMOND_CHESTPLATE
    }

    private fun durabilityColor(percent: Float): Color {
        val clamped = percent.coerceIn(0.0f, 100.0f)
        return if (clamped <= 50.0f) {
            lerpColor(DURA_LOW_COLOR, DURA_MID_COLOR, clamped / 50.0f)
        } else {
            lerpColor(DURA_MID_COLOR, DURA_HIGH_COLOR, (clamped - 50.0f) / 50.0f)
        }
    }

    private fun lerpColor(start: Color, end: Color, t: Float): Color {
        val progress = t.coerceIn(0.0f, 1.0f)
        return Color(
            Mth.lerp(progress, start.red.toFloat(), end.red.toFloat()).roundToInt().coerceIn(0, 255),
            Mth.lerp(progress, start.green.toFloat(), end.green.toFloat()).roundToInt().coerceIn(0, 255),
            Mth.lerp(progress, start.blue.toFloat(), end.blue.toFloat()).roundToInt().coerceIn(0, 255),
        )
    }

    private fun createPreviewStack(item: Item, remainingRatio: Float): ItemStack {
        val stack = ItemStack(item)
        val maxDamage = stack.maxDamage
        if (maxDamage > 0) {
            stack.damageValue = (maxDamage * (1.0f - remainingRatio)).roundToInt().coerceIn(0, maxDamage)
        }
        return stack
    }

    private fun resetState() {
        armorCounts.fill(0)
        countsInitialized = false
        frameEntries = emptyList()
        frameLayout = null
    }

    private data class ArmorEntry(
        val index: Int,
        val stack: ItemStack,
        val count: Int,
        val damageable: Boolean,
        val duraMultiplier: Float,
        val duraColor: Color,
        val classicText: String,
        val modernText: String,
    )

    private data class Layout(
        val scale: Float,
        val slotStep: Float,
        val itemSize: Float,
        val padding: Float,
        val barHeight: Float,
        val fontSize: Float,
        val countFontSize: Float,
        val textHeight: Float,
        val countHeight: Float,
        val totalWidth: Float,
        val totalHeight: Float,
    )

    private val ARMOR_SLOTS = arrayOf(
        EquipmentSlot.HEAD,
        EquipmentSlot.CHEST,
        EquipmentSlot.LEGS,
        EquipmentSlot.FEET,
    )
    private val PREVIEW_COUNTS = intArrayOf(2, 1, 2, 3)

    private val DURA_LOW_COLOR = Color(200, 20, 20)
    private val DURA_MID_COLOR = Color(240, 220, 20)
    private val DURA_HIGH_COLOR = Color(20, 232, 20)

    private const val BASE_SLOT_STEP = 20.0f
    private const val BASE_ITEM_SIZE = 16.0f
    private const val BASE_PADDING = 2.0f
    private const val BASE_BAR_HEIGHT = 2.0f
    private const val BASE_FONT_SIZE = 7.5f
    private const val BASE_COUNT_FONT_SIZE = 6.5f
    private const val MODERN_TEXT_OFFSET = 22.0f
    private const val DEFAULT_MODERN_WIDTH = 100.0f

}

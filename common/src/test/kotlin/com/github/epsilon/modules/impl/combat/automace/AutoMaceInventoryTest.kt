package com.github.epsilon.modules.impl.combat.automace

import net.minecraft.ChatFormatting
import net.minecraft.SharedConstants
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.data.registries.VanillaRegistries
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.server.Bootstrap
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoMaceInventoryTest {
    companion object {
        init {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
            // 单元测试没有客户端登录流程，需在构造物品栈前绑定原版物品组件。
            val registries = VanillaRegistries.createWorldLookup()
            BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(registries).forEach { it.apply() }
        }
    }

    @Test
    fun restoresAfterWearButLeavesManuallyChangedGearAlone() {
        val armor = ItemStack(Items.DIAMOND_CHESTPLATE)
        val elytra = ItemStack(Items.ELYTRA)
        val equip = AutoMaceInventory.Exchange(3, armor, elytra)
        elytra.damageValue = 7
        val strike = AutoMaceInventory.Exchange(3, elytra, armor)
        armor.damageValue = 2
        assertTrue(strike.matches(elytra, armor))
        assertTrue(equip.matches(armor, elytra))
        assertFalse(equip.matches(ItemStack(Items.IRON_CHESTPLATE), elytra))
        armor.set(DataComponents.CUSTOM_NAME, Component.literal("Changed"))
        assertFalse(equip.matches(armor, elytra))
        assertFalse(strike.matches(elytra, armor))
    }

    @Test
    fun emptySlotMustStillBeEmptyToRestore() {
        val equipped = ItemStack(Items.ELYTRA)
        val exchange = AutoMaceInventory.Exchange(30, ItemStack.EMPTY, equipped)
        assertTrue(exchange.matches(ItemStack.EMPTY, equipped))
        assertFalse(exchange.matches(ItemStack(Items.STONE), equipped))
        assertFalse(exchange.matches(ItemStack.EMPTY, ItemStack.EMPTY))
    }

    @Test
    fun recognizesMaceAndTheExactCompatibilityName() {
        assertTrue(AutoMaceInventory.isMace(ItemStack(Items.MACE)))
        val substitute = ItemStack(Items.STONE)
        assertFalse(AutoMaceInventory.isMace(substitute))
        val name = Component.literal("1.21 Mace")
        substitute.set(DataComponents.CUSTOM_NAME, name)
        assertFalse(AutoMaceInventory.isMace(substitute))
        substitute.set(DataComponents.CUSTOM_NAME, name.copy().setStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.WHITE)))
        assertTrue(AutoMaceInventory.isMace(substitute))
    }
}

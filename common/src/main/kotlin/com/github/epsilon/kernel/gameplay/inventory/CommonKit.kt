package com.github.epsilon.kernel.gameplay.inventory

import net.minecraft.client.Minecraft
import net.minecraft.core.RegistryAccess
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.util.Prediction
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemContainerContents
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.item.enchantment.Enchantments

internal object CommonKit {
    fun isAvailable(): Boolean {
        val mc = Minecraft.getInstance()
        return mc.player != null && mc.singleplayerServer?.isPublished == false
    }

    fun give() {
        val mc = Minecraft.getInstance()
        val server = mc.singleplayerServer ?: return
        val playerId = mc.player?.uuid ?: return

        server.execute {
            if (server.isPublished) return@execute
            val player = server.playerList.getPlayer(playerId) ?: return@execute
            player.inventory.placeItemBackInInventory(createKit(player.registryAccess()), Prediction.SERVER_ONLY)
        }
    }

    private fun createKit(registries: RegistryAccess): ItemStack {
        val enchantments = registries.lookupOrThrow(Registries.ENCHANTMENT)

        fun gear(item: Item, vararg levels: Pair<ResourceKey<Enchantment>, Int>): ItemStack = ItemStack(item).apply {
            for ((key, level) in levels) {
                enchant(enchantments.getOrThrow(key), level)
            }
            enchant(enchantments.getOrThrow(Enchantments.UNBREAKING), 3)
            enchant(enchantments.getOrThrow(Enchantments.MENDING), 1)
        }

        val contents = listOf(
            gear(
                Items.NETHERITE_HELMET,
                Enchantments.PROTECTION to 4,
                Enchantments.RESPIRATION to 3, Enchantments.AQUA_AFFINITY to 1,
            ),
            gear(Items.NETHERITE_CHESTPLATE, Enchantments.PROTECTION to 4),
            gear(
                Items.NETHERITE_LEGGINGS,
                Enchantments.BLAST_PROTECTION to 4, Enchantments.SWIFT_SNEAK to 3,
            ),
            gear(
                Items.NETHERITE_BOOTS,
                Enchantments.PROTECTION to 4,
                Enchantments.FEATHER_FALLING to 4, Enchantments.DEPTH_STRIDER to 3, Enchantments.SOUL_SPEED to 3,
            ),
            ItemStack(Items.TOTEM_OF_UNDYING),
            ItemStack(Items.TOTEM_OF_UNDYING),
            ItemStack(Items.TOTEM_OF_UNDYING),
            ItemStack(Items.TOTEM_OF_UNDYING),
            ItemStack(Items.TOTEM_OF_UNDYING),

            ItemStack(Items.ENDER_CHEST, 64),
            ItemStack(Items.OBSIDIAN, 64),
            gear(
                Items.NETHERITE_SWORD,
                Enchantments.SHARPNESS to 5, Enchantments.LOOTING to 3, Enchantments.SWEEPING_EDGE to 3,
                Enchantments.KNOCKBACK to 2, Enchantments.FIRE_ASPECT to 2,
            ),
            gear(Items.NETHERITE_PICKAXE, Enchantments.EFFICIENCY to 5, Enchantments.FORTUNE to 3),
            ItemStack(Items.END_CRYSTAL, 64),
            ItemStack(Items.END_CRYSTAL, 64),
            ItemStack(Items.END_CRYSTAL, 64),
            ItemStack(Items.EXPERIENCE_BOTTLE, 64),
            ItemStack(Items.EXPERIENCE_BOTTLE, 64),

            ItemStack(Items.CHORUS_FRUIT, 64),
            ItemStack(Items.ENDER_PEARL, 16),
            gear(Items.ELYTRA),
            ItemStack(Items.ENCHANTED_GOLDEN_APPLE, 64),
            ItemStack(Items.END_CRYSTAL, 64),
            ItemStack(Items.END_CRYSTAL, 64),
            ItemStack(Items.EXPERIENCE_BOTTLE, 64),
            ItemStack(Items.EXPERIENCE_BOTTLE, 64),
            ItemStack(Items.EXPERIENCE_BOTTLE, 64),
        )

        return ItemStack(Items.DYED_SHULKER_BOX.blue()).apply {
            set(DataComponents.CUSTOM_NAME, Component.literal("Epsilon Common Kit"))
            set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents))
        }
    }
}

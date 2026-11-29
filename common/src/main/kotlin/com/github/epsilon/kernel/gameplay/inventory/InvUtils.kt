package com.github.epsilon.kernel.gameplay.inventory

import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import java.util.function.Predicate

/**
 * 背包、快捷栏和副手物品查询。
 */
object InvUtils {

    /**
     * 在主手、副手和快捷栏中查找匹配物品。
     *
     * @param items 待匹配的物品集合
     */
    fun NonNullContext.findInHotbar(vararg items: Item): FindItemResult {
        return findInHotbar { itemStack ->
            items.any { itemStack.item === it }
        }
    }

    /**
     * 在主手、副手和快捷栏中查找匹配物品。
     *
     * @param isGood 物品匹配谓词
     */
    fun NonNullContext.findInHotbar(isGood: Predicate<ItemStack>): FindItemResult {
        val offhand = player.offhandItem
        if (isGood.test(offhand)) {
            return FindItemResult(40, offhand.count, offhand.maxStackSize)
        }
        val mainHand = player.mainHandItem
        if (isGood.test(mainHand)) {
            return FindItemResult(player.inventory.selectedSlot, mainHand.count, mainHand.maxStackSize)
        }

        return find(isGood, 0, 8)
    }

    /**
     * 在背包范围内查找匹配物品并汇总数量。
     *
     * @param items 待匹配的物品集合
     */
    fun NonNullContext.find(vararg items: Item): FindItemResult {
        return find { itemStack ->
            items.any { itemStack.item === it }
        }
    }

    /**
     * 在背包范围内查找匹配物品并汇总数量。
     *
     * @param isGood 物品匹配谓词
     */
    fun NonNullContext.find(isGood: Predicate<ItemStack>): FindItemResult {
        return find(isGood, 0, player.inventory.containerSize)
    }

    /**
     * 在背包范围内查找匹配物品并汇总数量。
     *
     * @param isGood 物品匹配谓词
     * @param start  搜索起始槽位（含）
     * @param end    搜索结束槽位（含）
     */
    fun NonNullContext.find(isGood: Predicate<ItemStack>, start: Int, end: Int): FindItemResult {
        var slot = -1
        var count = 0
        var maxCount = 0
        val inventory = player.inventory

        for (i in start..end) {
            val stack = inventory.getItem(i)

            if (isGood.test(stack)) {
                if (slot == -1) slot = i
                count += stack.count
                maxCount += stack.maxStackSize
            }
        }

        return FindItemResult(slot, count, maxCount)
    }

}

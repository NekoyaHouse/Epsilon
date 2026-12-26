package com.github.epsilon.modules.impl.player

import com.github.epsilon.assets.i18n.EpsilonTranslateComponent
import com.github.epsilon.assets.i18n.I18NFileGenerator
import com.github.epsilon.assets.i18n.I18NJson
import com.github.epsilon.settings.impl.BoolSetting
import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChestSwapTest {

    private enum class FakeItem {
        Empty,
        DiamondChestplate,
        NetheriteChestplate,
        Elytra,
    }

    @Test
    fun selectsChestplateAccordingToPreferenceMode() {
        val mixed = listOf(
            FakeItem.Empty,
            FakeItem.DiamondChestplate,
            FakeItem.Elytra,
            FakeItem.NetheriteChestplate,
        )

        assertEquals(1, find(mixed, ChestSwap.Chestplate.Diamond))
        assertEquals(3, find(mixed, ChestSwap.Chestplate.Netherite))
        assertEquals(1, find(mixed, ChestSwap.Chestplate.PreferDiamond))
        assertEquals(3, find(mixed, ChestSwap.Chestplate.PreferNetherite))

        val diamondOnly = listOf(FakeItem.Empty, FakeItem.DiamondChestplate, FakeItem.DiamondChestplate)
        assertEquals(1, find(diamondOnly, ChestSwap.Chestplate.Diamond))
        assertEquals(-1, find(diamondOnly, ChestSwap.Chestplate.Netherite))
        assertEquals(1, find(diamondOnly, ChestSwap.Chestplate.PreferDiamond))
        assertEquals(2, find(diamondOnly, ChestSwap.Chestplate.PreferNetherite))

        val netheriteOnly = listOf(FakeItem.NetheriteChestplate, FakeItem.Empty, FakeItem.NetheriteChestplate)
        assertEquals(-1, find(netheriteOnly, ChestSwap.Chestplate.Diamond))
        assertEquals(0, find(netheriteOnly, ChestSwap.Chestplate.Netherite))
        assertEquals(2, find(netheriteOnly, ChestSwap.Chestplate.PreferDiamond))
        assertEquals(0, find(netheriteOnly, ChestSwap.Chestplate.PreferNetherite))
    }

    @Test
    fun mapsInventoryIndicesToInventoryMenuSlotIds() {
        assertEquals(36, ChestSwap.toInventoryMenuSlotId(0))
        assertEquals(44, ChestSwap.toInventoryMenuSlotId(8))
        assertEquals(9, ChestSwap.toInventoryMenuSlotId(9))
        assertEquals(35, ChestSwap.toInventoryMenuSlotId(35))
    }

    @Test
    fun respectsStayOnToggleLifecycle() {
        val stayOnSetting = ChestSwap.settings.first { it.name == "Stay On" } as BoolSetting
        try {
            ChestSwap.reset()
            assertFalse(stayOnSetting.value)

            ChestSwap.toggle()
            assertFalse(ChestSwap.isEnabled)

            stayOnSetting.value = true
            ChestSwap.toggle()
            assertTrue(ChestSwap.isEnabled)

            ChestSwap.toggle()
            assertFalse(ChestSwap.isEnabled)
        } finally {
            ChestSwap.reset()
        }
    }

    @Test
    fun emitsExpectedI18nKeys() {
        ChestSwap.initI18n(EpsilonTranslateComponent.create("modules", ChestSwap.name.lowercase()))

        val root = JsonObject()
        I18NFileGenerator.addModuleKeys(root, ChestSwap)

        val flattened = LinkedHashMap<String, String>()
        I18NJson.read(root) { key, element ->
            flattened[key] = element.asString
        }

        assertEquals(
            setOf(
                "epsilon.modules.chest swap",
                "epsilon.modules.chest swap._description",
                "epsilon.modules.chest swap.chestplate",
                "epsilon.modules.chest swap.chestplate.diamond",
                "epsilon.modules.chest swap.chestplate.netherite",
                "epsilon.modules.chest swap.chestplate.preferdiamond",
                "epsilon.modules.chest swap.chestplate.prefernetherite",
                "epsilon.modules.chest swap.stay on",
                "epsilon.modules.chest swap.close inventory",
            ),
            flattened.keys,
        )
    }

    private fun find(items: List<FakeItem>, mode: ChestSwap.Chestplate): Int {
        return ChestSwap.findBestChestplateSlot(
            size = items.size,
            isDiamond = { items[it] == FakeItem.DiamondChestplate },
            isNetherite = { items[it] == FakeItem.NetheriteChestplate },
            mode = mode,
        )
    }

}

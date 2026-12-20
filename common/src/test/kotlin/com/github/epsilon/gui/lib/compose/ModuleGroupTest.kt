package com.github.epsilon.gui.lib.compose

import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import kotlin.test.Test
import kotlin.test.assertEquals

class ModuleGroupTest {
    @Test
    fun favoritesTrackChangesAcrossCategories() {
        val favorites = ModuleGroup.entries.single { it.id == "favorites" }
        val combat = ModuleGroup.entries.single { it.id == "category:combat" }
        val first = Module("First", Category.COMBAT)
        val second = Module("Second", Category.PLAYER)
        val modules = listOf(first, second)

        assertEquals(emptyList(), modules.filter { it in favorites })
        first.isFavorite = true
        second.isFavorite = true
        assertEquals(modules, modules.filter { it in favorites })
        assertEquals(listOf(first), modules.filter { it in combat })
        first.isFavorite = false
        assertEquals(listOf(second), modules.filter { it in favorites })
        assertEquals(listOf(first), modules.filter { it in combat })
    }
}

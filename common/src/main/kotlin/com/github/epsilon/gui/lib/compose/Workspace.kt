package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.managers.HudElementManager
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

/** 分组提供标题、图标和模块来源，排序与筛选由所有模块列表共用。 */
internal class ModuleGroup private constructor(
    val id: String,
    val icon: String,
    private val title: () -> String,
    private val source: () -> List<Module> = { ModuleManager.getModules() },
    private val accepts: (Module) -> Boolean = { true },
) {
    operator fun contains(module: Module) = accepts(module)

    fun matching(query: String) = source().filter { it in this && it.matchesQuery(query) }

    fun getName() = title()

    fun matchesTitle(query: String) =
        getName().contains(query, true) || id.substringAfter(':').contains(query, true)

    companion object {
        val categories = Category.entries.map { category ->
            ModuleGroup("category:$category", category.icon, category::getName) {
                it.category == category
            }
        }
        val favorites = ModuleGroup("favorites", IconMapping.STAR, { Tr.Module.FAVORITE.getTranslatedName() }) {
            it.isFavorite
        }
        val entries = categories + favorites

        // HUD 只在编辑器中提供，不加入主菜单的分类和收藏列表。
        val hud = ModuleGroup(
            "hud", IconMapping.WIDGETS, { Tr.Gui.DROPDOWN_HUD.getTranslatedName() },
            source = { HudElementManager.getElements() }
        )
    }
}

internal fun Module.matchesQuery(query: String): Boolean =
    query.isEmpty() || name.contains(query, true) || translatedName.contains(query, true)

@Composable
internal fun filtered(group: ModuleGroup, query: String): List<Module> = observe {
    group.matching(query).sortedWith(ClientSetting.moduleSort.comparator())
}

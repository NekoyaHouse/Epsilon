package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr

/** 收藏是跨分类的动态列表，模块仍归属原分类。 */
internal class ModuleGroup private constructor(private val category: Category?) {
    val id = if (category == null) "favorites" else "category:$category"
    val icon = category?.icon ?: IconMapping.STAR

    fun getName() = category?.getName() ?: Tr.Module.FAVORITE.getTranslatedName()

    fun matchesTitle(query: String) =
        getName().contains(query, true) || (category?.name ?: id).contains(query, true)

    operator fun contains(module: Module) =
        if (category == null) module.isFavorite else module.category == category

    companion object {
        val categories = Category.entries.map { ModuleGroup(it) }
        val favorites = ModuleGroup(null)
        val entries = categories + favorites
    }
}

internal fun Module.matchesQuery(query: String): Boolean =
    query.isEmpty() || name.contains(query, true) || translatedName.contains(query, true)

@Composable
internal fun filtered(group: ModuleGroup, query: String): List<Module> = observe {
    ModuleManager.getModules().filter {
        it in group && it.matchesQuery(query)
    }
        .sortedWith(ClientSetting.moduleSort.comparator())
}

private const val HEADER_HEIGHT = 28f
private const val BODY_PADDING = 4f

internal fun Rows.windowHeight(opened: Boolean) =
    if (opened && entries.isNotEmpty()) (HEADER_HEIGHT + BODY_PADDING * 2) * scale + height() else HEADER_HEIGHT * scale

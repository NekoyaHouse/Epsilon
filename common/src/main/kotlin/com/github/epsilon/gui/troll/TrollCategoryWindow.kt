package com.github.epsilon.gui.troll

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.gui.lib.*
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import java.util.*

class TrollCategoryWindow(private val category: Category?) : TrollWindow() {

    private val rows: MutableMap<Module, TrollSettingRow> = IdentityHashMap()
    private var visibleModules: List<Module> by mutableStateOf(emptyList())
    private var filterStore: String by mutableStateOf("")

    private fun title(): String {
        return if (category == null) EpsilonTranslations.TrollGui.CLIENT.getTranslatedName() else category.getName()
    }

    fun setSearchFilter(filter: String) {
        if (filterStore == filter) return
        filterStore = filter
        scroll.reset()
    }

    override fun layout(metrics: UiTextMetrics, screenWidth: Float, screenHeight: Float) {
        val order = ClientSetting.moduleSort.comparator()
        val allModules = ModuleManager.getModules().stream()
            .filter { module -> module.category == category }
            .sorted(order)
            .toList()
        visibleModules = if (filterStore.isEmpty()) {
            allModules
        } else {
            allModules.filter { module -> matchesSearch(module) }
        }
        var width = maxOf(120.0f, metrics.textWidth(title(), TrollTheme.TEXT_SCALE) + 30.0f)
        for (module in allModules) {
            val row = rows.getOrPut(module) {
                val created = TrollSettingRow(module, TrollSettingRow.ModuleAction.TOGGLE)
                created.startOpenAnimation()
                created
            }
            width = maxOf(width, row.minimumWidth(metrics) + TrollTheme.xMargin() * 2.0f)
        }
        headerHeight = TrollTheme.headerHeight(metrics)
        size(minOf(minOf(width, 300.0f), screenWidth), minOf(600.0f, screenHeight), screenWidth, screenHeight)
        val step = TrollTheme.rowHeight(metrics) + TrollTheme.yMargin()
        scrollPosition = scroll.update(maxOf(0.0f, visibleModules.size * step + TrollTheme.yMargin() - viewport.height))
        val content = viewport.translate(0f, TrollTheme.yMargin() - scrollPosition)
        val slots = ComposeLayout.column(content, visibleModules.map { TrollTheme.rowHeight(metrics) }, TrollTheme.yMargin())
        visibleModules.forEachIndexed { index, module -> rows.getValue(module).layout(slots[index]) }
    }

    override fun onOpenAnimationStarted() {
        for (row in rows.values) row.startOpenAnimation()
    }

    override fun allowHeaderOnly(): Boolean {
        return true
    }

    @Composable
    override fun ComposeScope.draw(mouseX: Int, mouseY: Int) {
        TrollTheme.run { Window(headerHeight, title()) }
        Clip(viewport.x, viewport.y, viewport.width, viewport.height) {
            for (module in visibleModules) {
                key(rows.getValue(module)) { rows.getValue(module).drawInScope(this, mouseX, mouseY) }
            }
        }
    }

    private fun matchesSearch(module: Module): Boolean {
        return normalizeSearchText(module.name).contains(filterStore, ignoreCase = true) ||
                normalizeSearchText(module.translatedName).contains(filterStore, ignoreCase = true)
    }

    private fun normalizeSearchText(value: String): String {
        return value.filterNot { it.isWhitespace() }
    }

}

package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting

@Composable
internal fun filtered(category: Category?, query: String): List<Module> = observe {
    ModuleManager.getModules().filter {
        it.category == category &&
                (it.name.contains(query, true) || it.translatedName.contains(query, true))
    }
        .sortedWith(ClientSetting.moduleSort.comparator())
}

private const val HEADER_HEIGHT = 28f
private const val BODY_PADDING = 4f

internal fun Rows.windowHeight(opened: Boolean) =
    if (opened && entries.isNotEmpty()) (HEADER_HEIGHT + BODY_PADDING * 2) * scale + height() else HEADER_HEIGHT * scale

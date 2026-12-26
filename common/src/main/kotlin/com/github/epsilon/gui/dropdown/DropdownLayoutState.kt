package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.Constants
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.Bounds
import com.github.epsilon.gui.lib.compose.ModuleGroup
import com.github.epsilon.managers.ConfigManager
import com.github.epsilon.modules.Module
import com.google.gson.*
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** 主面板内的临时页面，不参与窗口定位、吸附和布局持久化。 */
internal enum class DropdownPage { Favorites, Friends, Config }

/** 无固定分组的是主面板，打开收藏页时临时展示收藏分组。 */
internal class DropdownPanel(private val category: ModuleGroup? = null) {
    val id = category?.id ?: "main"
    val isMain = category == null
    val title get() = category?.getName() ?: Constants.NAME
    val icon = category?.icon ?: IconMapping.EPSILON
    val group get() = if (page == DropdownPage.Favorites) ModuleGroup.favorites else category

    var page by mutableStateOf<DropdownPage?>(null)

    // 主面板标题按实际文字大小命中，与悬停背景共用布局范围。
    var titleBounds: Bounds? = null

    var position by mutableStateOf<Offset?>(null)
    var expandedModules by mutableStateOf(emptySet<Module>())
        private set

    fun toggleModule(module: Module): Boolean {
        val open = module !in expandedModules
        expandedModules = if (open) expandedModules + module else expandedModules - module
        return open
    }

    fun collapseAllModules() {
        expandedModules = emptySet()
    }

    var isOpened by mutableStateOf(true)
    var isVisible by mutableStateOf(true)
}

/** 只保存主菜单的面板布局，编辑器每次打开都从左上角开始。 */
internal object DropdownLayoutState {

    private const val LAYOUT_VERSION = 2
    private const val FILE_NAME = "dropdown-layout.json"

    private val GSON: Gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    @Volatile
    private var activePanels: List<DropdownPanel>? = null

    fun attach(panels: List<DropdownPanel>) {
        activePanels = panels
    }

    fun detach(panels: List<DropdownPanel>) {
        if (activePanels === panels) {
            activePanels = null
        }
    }

    fun reset(): Boolean {
        activePanels?.forEach { panel ->
            panel.position = null
            panel.page = null
            panel.isOpened = true
            panel.isVisible = true
            panel.collapseAllModules()
        }
        return try {
            Files.deleteIfExists(getFile())
        } catch (e: IOException) {
            Constants.LOGGER.error("重置 Dropdown GUI 布局失败", e)
            false
        }
    }

    fun load(panels: List<DropdownPanel>) {
        val file = getFile()
        if (!Files.exists(file)) return
        try {
            val parsed = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
            if (parsed == null || !parsed.isJsonObject) return
            val root = parsed.asJsonObject
            val panelStates: JsonObject =
                if (root.has("panels") && root.get("panels").isJsonObject) root.getAsJsonObject("panels") else JsonObject()
            // 按当前窗口 ID 读取，忽略旧版中独立保存的收藏、好友和配置窗口。
            for (panel in panels) {
                val element: JsonElement = panelStates.get(panel.id) ?: continue
                if (!element.isJsonObject) continue
                val obj = element.asJsonObject
                // v1 的绝对坐标对应旧面板宽度。仅恢复开关，首次按新视口重新排列。
                if (root.get("version")?.asInt == LAYOUT_VERSION) {
                    val x = readFloat(obj, "x", Float.NaN)
                    val y = readFloat(obj, "y", Float.NaN)
                    if (x.isFinite() && y.isFinite()) panel.position = Offset(x, y)
                }
                panel.isVisible = readBoolean(obj, "visible", panel.isVisible)
                panel.isOpened = readBoolean(obj, "opened", panel.isOpened)
            }
        } catch (e: Exception) {
            Constants.LOGGER.error("读取 Dropdown GUI 布局失败", e)
        }
    }

    fun save(panels: List<DropdownPanel>) {
        val root = JsonObject()
        root.addProperty("version", LAYOUT_VERSION)
        val panelStates = JsonObject()
        for (panel in panels) {
            val obj = JsonObject()
            panel.position?.let {
                obj.addProperty("x", it.x)
                obj.addProperty("y", it.y)
            }
            obj.addProperty("opened", panel.isOpened)
            obj.addProperty("visible", panel.isVisible)
            panelStates.add(panel.id, obj)
        }
        root.add("panels", panelStates)

        val file = getFile()
        try {
            Files.createDirectories(file.parent)
            Files.writeString(
                file, GSON.toJson(root), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
            )
        } catch (e: IOException) {
            Constants.LOGGER.error("保存 Dropdown GUI 布局失败", e)
        }
    }

    private fun getFile(): Path {
        return ConfigManager.configDir.resolve(FILE_NAME)
    }

    private fun readFloat(obj: JsonObject, key: String, fallback: Float): Float {
        val value = obj.get(key)
        if (value == null || !value.isJsonPrimitive) return fallback
        try {
            return value.asFloat
        } catch (_: Exception) {
            return fallback
        }
    }

    private fun readBoolean(obj: JsonObject, key: String, fallback: Boolean): Boolean {
        val value = obj.get(key)
        if (value == null || !value.isJsonPrimitive) return fallback
        try {
            return value.asBoolean
        } catch (_: Exception) {
            return fallback
        }
    }

}

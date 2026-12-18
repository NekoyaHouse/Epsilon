package com.github.epsilon.gui.troll

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.GuiSetting
import com.github.epsilon.settings.Setting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import com.github.epsilon.kernel.render.animation.Easing
import java.awt.Color

object TrollGuiScreen : ComposeScreen("TrollGui") {
    private val categories = listOf(null) + Category.entries
    private val windows = List(categories.size + 2) { FloatingWindow() }
    private val order = windows.indices.toList().toMutableStateList()
    private val friend get() = categories.size
    private val config get() = friend + 1
    private var friendsOpen by mutableStateOf(false)
    private var configsOpen by mutableStateOf(false)

    override fun beforeUi(graphics: GuiGraphicsExtractor) {
        if (GuiSetting.backgroundBlur) graphics.blurBeforeThisStratum()
    }

    @Composable
    internal override fun Content(bounds: Bounds) {
        val host = LocalScene.current
        var query by remember { mutableStateOf("") }
        var settings by remember { mutableStateOf<Pair<Module, Offset>?>(null) }
        var popup by remember { mutableStateOf<Pair<Setting<*>, Offset>?>(null) }
        val primary = observe { GuiSetting.primaryColor }
        val ink = observe { GuiSetting.textColor }
        val background = observe { GuiSetting.backgroundColor }
        DisposableEffect(host) {
            IMEFocusHelper.activate()
            host.typeAhead = { if (settings == null) query += it }
            host.shortcuts = { event ->
                when {
                    event.isEscape && popup != null -> { popup = null; true }
                    event.isEscape && settings != null -> { settings = null; true }
                    settings != null -> false
                    event.key() == InputConstants.KEY_BACKSPACE || event.key() == InputConstants.KEY_DELETE -> {
                        query = ""
                        true
                    }
                    else -> false
                }
            }
            onDispose {
                host.shortcuts = null
                host.typeAhead = null
                IMEFocusHelper.deactivate()
            }
        }
        CompositionLocalProvider(Accent provides primary, Ink provides ink, Surface provides background) {
            val progress = motion(1f, 400)
            if (observe { GuiSetting.background }) Element(bounds, paint = {
                fill(it, Color(0, 0, 0, (144f * progress).toInt()), 0f)
            })
            val margin = observe { GuiSetting.xMargin.toFloat() }
            val gap = observe { GuiSetting.yMargin.toFloat() }
            val header = textMetrics.getHeight(TEXT_SIZE) + 9f
            val line = textMetrics.getHeight(TEXT_SIZE) + 4.5f
            val groups = categories.map { filtered(it, "") }
            val titles = categories.map { it?.getName() ?: Tr.TrollGui.CLIENT.getTranslatedName() } +
                    listOf(Tr.Gui.TAB_FRIEND.getTranslatedName(), Tr.Gui.TAB_CONFIG.getTranslatedName())
            val widths = groups.mapIndexed { i, modules ->
                val longest = modules.maxOfOrNull { textMetrics.getWidth(it.translatedName, TEXT_SIZE) + 24f } ?: 0f
                windows[i].width ?: maxOf(textMetrics.getWidth(titles[i], TEXT_SIZE) + 30f,
                    maxOf(120f, longest) + 2f * margin).coerceAtMost(300f)
            }
            val frame = bounds.copy(y = bounds.y + bounds.height * (1f - progress))
            val slots = categorySlots(frame, widths, header)
            val filter = query.filterNot { it.isWhitespace() }
            val tools = frame.inset(3f)
            val friends = Rows(spacing = 4f, itemHeight = 18f)
            val configs = Rows(spacing = 4f, itemHeight = 18f)
            if (friendsOpen) friends.friends()
            if (configsOpen) configs.configs()
            val friendArea = ComposeLayout.box(tools, 190f, minOf(header + friends.height() + 12f, 220f), Alignment.TopEnd)
            val configArea = ComposeLayout.box(tools, 240f, minOf(header + configs.height() + 12f, 300f), Alignment.TopEnd)
            val areas = slots + listOf(friendArea, configArea.copy(y = if (friendsOpen) friendArea.bottom() + 3f else tools.y))
            for (index in order) {
                if ((index == friend && !friendsOpen) || (index == config && !configsOpen)) continue
                key(index) {
                    val rows = when (index) {
                        friend -> friends
                        config -> configs
                        else -> {
                            val entries = Rows(spacing = gap, itemHeight = line)
                            val modules = groups[index].filter { module ->
                                module.name.filterNot { it.isWhitespace() }.contains(filter, true) ||
                                    module.translatedName.filterNot { it.isWhitespace() }.contains(filter, true)
                            }
                            for (module in modules) entries.item(module) { area ->
                                ModuleRow(area, module) { settings = module to it }
                            }
                            entries
                        }
                    }
                    TrollWindow(windows[index], frame, areas[index], titles[index], header, {
                        if (order.last() != index) { order.remove(index); order.add(index) }
                    }) { body ->
                        if (index < categories.size) {
                            val viewport = body.copy(x = body.x + margin, y = body.y + gap,
                                width = (body.width - 2 * margin).coerceAtLeast(0f), height = (body.height - gap).coerceAtLeast(0f))
                            key(filter) { PlaceRows(viewport, rows) }
                        } else PlaceRows(body.inset(6f), rows)
                    }
                }
            }
            val buttons = ComposeLayout.box(bounds.inset(10f), 68f, 30f, Alignment.BottomEnd)
            val icons = ComposeLayout.row(buttons, listOf(30f, 30f), 8f)
            Tool(icons[0], IconChars.PEOPLE, friendsOpen) { friendsOpen = !friendsOpen }
            Tool(icons[1], IconChars.SETTINGS, configsOpen) { configsOpen = !configsOpen }
            if (query.isNotBlank()) key(query) {
                val alpha = motion(0f, 5000L, start = 1f, easing = Easing.EASE_IN_CUBIC)
                val label = query
                Element(bounds, paint = { caption(it, label, 21.2f, MD3Theme.withAlpha(ink, (255 * alpha).toInt()), shadow = true) })
            }
            settings?.let { (module, origin) ->
                key(module) {
                    Element(bounds, Events(press = { _, _ -> settings = null }, scroll = {}))
                    SettingsDialog(bounds, module, origin, header, line, gap) { entry, at -> popup = entry to at }
                }
            }
            popup?.let { (entry, at) ->
                key(entry) {
                    Element(bounds, Events(press = { _, _ -> popup = null }, scroll = {}))
                    SettingPopup(bounds, entry, at, header) { popup = null }
                }
            }
        }
    }
}

@Composable
private fun Tool(area: Bounds, icon: String, active: Boolean, toggle: () -> Unit) {
    val color = if (active) Accent.current else Color.BLACK
    val ink = Ink.current
    val hover = motion(if (LocalScene.current.pointer in area) 1f else 0f, 120L)
    Element(area, Events(press = { _, _ -> toggle() }), {
        val alpha = if (active) 205 + (50 * hover).toInt() else 120 + (40 * hover).toInt()
        fill(it, MD3Theme.withAlpha(color, alpha), it.width / 2)
        caption(it, icon, 10.7f, ink, icon = true, shadow = true)
    })
}

@Composable
private fun ModuleRow(area: Bounds, module: Module, edit: (Offset) -> Unit) {
    val text = observe { module.translatedName }
    val favorite = observe { module.isFavorite }
    val progress = motion(if (observe { module.isEnabled }) 1f else 0f, 300)
    val hover = motion(if (LocalScene.current.pointer in area) 1f else 0f, 300)
    val primary = Accent.current
    val ink = Ink.current
    Element(area, Events(press = { point, button ->
        if (button == InputConstants.MOUSE_BUTTON_LEFT && module.category != null) module.toggle() else edit(point)
    }), {
        if (progress > 0f) addRect(it.x, it.y, it.width * progress, it.height, primary)
        if (hover > 0f) addRect(it.x, it.y, it.width, it.height, Color(255, 255, 255, (GuiSetting.hoverAlpha * hover).toInt()))
        caption(it.inset(2f), text, TEXT_SIZE, ink, Alignment.CenterStart, shadow = true)
        if (favorite) caption(it.inset(2f), IconChars.STAR, TEXT_SIZE, ink, Alignment.CenterEnd, icon = true)
    })
}

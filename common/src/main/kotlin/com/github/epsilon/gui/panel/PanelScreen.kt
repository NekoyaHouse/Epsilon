package com.github.epsilon.gui.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.github.epsilon.Constants
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.shaders.BlurShader
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.assets.i18n.EpsilonTranslations as Tr
import com.github.epsilon.gui.theme.MD3Theme as T

object PanelScreen : ComposeScreen("PanelGui") {
    private var window by mutableStateOf<Bounds?>(null)
    private var focusBounds: Bounds? = null
    private var focusBlur = 0f

    internal override fun finishFrame(target: LuminRenderSystem.LuminRenderTarget) {
        val box = focusBounds ?: return
        val previous = LuminRenderSystem.getActiveTarget()
        try {
            LuminRenderSystem.setActiveTarget(target)
            BlurShader.render(target, box.x, box.y, box.width, box.height, 0f, focusBlur, preserveAlpha = true)
        } finally {
            LuminRenderSystem.setActiveTarget(previous)
        }
    }

    private var group by mutableStateOf<ModuleGroup?>(ModuleGroup.entries.first())
    private var expanded by mutableStateOf(false)
    private var selected by mutableStateOf<Module?>(null)
    private var clientTab by mutableIntStateOf(0)

    fun openClientSettings() = apply {
        group = null
        clientTab = 0
    }

    @Composable
    internal override fun Content(bounds: Bounds) {
        var showInfo by remember { mutableStateOf(false) }
        val panel = FloatingWindow(window ?: panelBounds(bounds), bounds.inset(6f), Size(468f, 260f)) { window = it }
        val area = panel.area
        val mode = remember { ClientSetting.panelEntranceAnimation }
        val progress = if (mode == ClientSetting.PanelEntranceAnimation.None) 1f else motion(1f, 360L)
        val remaining = 1f - progress
        val entrance = when (mode) {
            ClientSetting.PanelEntranceAnimation.Focus ->
                Entrance.centered(area, 1f - remaining * 0.08f, remaining * 14f, progress)

            ClientSetting.PanelEntranceAnimation.Slide -> Entrance(y = remaining * 32f, alpha = progress)
            else -> Entrance(alpha = progress)
        }
        SideEffect {
            focusBounds = if (mode == ClientSetting.PanelEntranceAnimation.Focus && remaining > 0f)
                entrance.map(panel.bounds.inset(-T.PANEL_SHADOW_BLUR)) else null
            focusBlur = remaining * 12f
        }
        Box(
            modifier = Modifier.fillMaxSize(),
            events = Events(press = { at, _ -> if (at !in entrance.map(panel.bounds) && ClientSetting.closeOnOutside) onClose() })
        )
        CompositionLocalProvider(LocalEntrance provides entrance) {
            val pixelScale = LuminRenderSystem.getGuiScale()
            SettingPopupHost(bounds, area, pixelScale) {
                val blur = T.PANEL_SHADOW_BLUR
                panel.Content(blur, background = { frame ->
                    addShadow(
                        frame.x, frame.y, frame.width, frame.height, T.PANEL_RADIUS.toFloat(), blur,
                        T.shadow(T.PANEL_SHADOW_ALPHA)
                    )
                    fill(frame, T.WINDOW_SURFACE, T.PANEL_RADIUS.toFloat())
                }) {
                    val reveal = expansion(expanded, 240L)
                    val current = group
                    PanelColumns(
                        modifier = Modifier.fillMaxSize(),
                        reveal = reveal
                    ) { navigation, modules, detail ->
                        Rail(
                            modifier = navigation,
                            group = current,
                            showInfo = showInfo,
                            toggleInfo = { showInfo = !showInfo },
                            progress = reveal,
                            toggle = {
                                expanded = !expanded
                                SoundManager.playInUi(if (expanded) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                            }
                        ) {
                            showInfo = false
                            group = it
                            selected = null
                        }
                        if (showInfo) EpsilonInfo(detail) { showInfo = false }
                        else if (current == null) ClientTabs(
                            modifier = detail,
                            selected = clientTab
                        ) { clientTab = it }
                        else key(current) {
                            var query by remember { mutableStateOf("") }
                            val data = filtered(current, query)
                            val module = selected?.takeIf { it in data } ?: data.firstOrNull()
                            ModuleList(
                                modifier = modules,
                                title = observe { current.getName() },
                                query = query,
                                search = { query = it },
                                modules = data,
                                selected = module
                            ) {
                                selected = it
                            }
                            key(module) {
                                ModuleDetail(
                                    modifier = detail,
                                    module = module,
                                    pixelScale = pixelScale
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun panelBounds(bounds: Bounds): Bounds = bounds.inset(6f).box(
    Modifier
        .sizeIn(minWidth = 528.dp, minHeight = 300.dp, maxWidth = 584.dp, maxHeight = 324.dp)
        .size((bounds.width * 0.56f).dp, (bounds.height * 0.56f).dp),
    Alignment.Center,
)

/** 两列与三列共用相同的导航动画，详情页自动占据剩余宽度。 */
@Composable
internal fun PanelColumns(
    modifier: Modifier = Modifier,
    reveal: Float,
    content: @Composable (navigation: Modifier, modules: Modifier, detail: Modifier) -> Unit,
) {
    val rail = T.RAIL_COLLAPSED_WIDTH + (T.RAIL_EXPANDED_WIDTH - T.RAIL_COLLAPSED_WIDTH) * reveal
    Row(
        modifier = modifier.padding(T.OUTER_PADDING.dp),
        horizontalArrangement = Arrangement.spacedBy(T.SECTION_GAP.dp)
    ) {
        val section = Modifier
            .fillMaxHeight()
            .background(T.SURFACE_CONTAINER_LOWEST, T.SECTION_RADIUS.dp)
        content(
            section.widthAtMost(rail.dp, 0.32f),
            section.widthAtMost(164.dp, 0.292f, outside = (2 * T.OUTER_PADDING).dp),
            section.weight(1f),
        )
    }
}

@Composable
private fun Rail(
    modifier: Modifier = Modifier,
    group: ModuleGroup?,
    showInfo: Boolean,
    toggleInfo: () -> Unit,
    progress: Float,
    toggle: () -> Unit,
    choose: (ModuleGroup?) -> Unit,
) {
    val entries = ModuleGroup.entries + listOf(null)
    val radius = T.CARD_RADIUS.toFloat()
    Column(
        modifier = modifier
            .clipToBounds()
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(32.dp)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    PanelIcon(
                        modifier = Modifier.size(28.dp),
                        icon = IconMapping.MENU,
                        active = false,
                        click = toggle
                    )
                }
                val brand = rememberHoverState()
                val brandHover = panelHover(brand)
                if (progress > 0f) Box(modifier = Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier
                            .hoverable(brand)
                            .clickable(toggleInfo)
                            .background(
                                if (showInfo) T.SECONDARY_CONTAINER else T.hoverLayer(T.ON_SURFACE, brandHover),
                                4.dp
                            )
                            .padding(horizontal = 3.dp, vertical = 1.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        val alpha = (255 * progress).toInt()
                        Text(
                            modifier = Modifier.height(14.dp),
                            text = Constants.NAME,
                            size = 8.3f,
                            color = T.withAlpha(T.TEXT_PRIMARY, alpha),
                            alignment = Alignment.CenterStart
                        )
                        Text(
                            modifier = Modifier.height(10.dp),
                            text = Constants.VERSION,
                            size = 5.5f,
                            color = T.withAlpha(T.TEXT_SECONDARY, alpha),
                            alignment = Alignment.CenterStart,
                            ellipsis = true
                        )
                    }
                }
            }
            if (progress > 0f) RoundRect(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(progress)
                    .height(1.dp),
                color = T.withAlpha(T.OUTLINE, (48 * progress).toInt()),
                radius = 5.dp
            )
        }
        RailItems(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            selected = if (showInfo) -1 else entries.indexOf(group),
            count = entries.size
        ) {
            entries.forEach { item ->
                val interaction = rememberHoverState()
                val hover = panelHover(interaction)
                val count = if (item != null && progress > 0f) observe {
                    ModuleManager.getModules().count { it in item }
                } else 0
                val color = if (!showInfo && group == item) T.ON_SECONDARY_CONTAINER else T.TEXT_SECONDARY
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .hoverable(interaction)
                        .clickable { choose(item) }
                        .clipToBounds()
                        .background(T.hoverLayer(T.ON_SURFACE, hover), radius.dp)
                ) {
                    Icon(
                        modifier = Modifier
                            .width(32.dp)
                            .fillMaxHeight(),
                        glyph = item?.icon ?: IconMapping.SETTINGS,
                        size = 11.9f,
                        color = color
                    )
                    if (progress > 0f) {
                        Spacer(modifier = Modifier.width(1.dp))
                        val text = T.withAlpha(color, (progress * 255).toInt())
                        Text(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            text = observe { item?.getName() ?: Tr.Gui.CLIENT_SETTINGS.getTranslatedName() },
                            size = 6.6f,
                            color = text,
                            alignment = Alignment.CenterStart,
                            ellipsis = true
                        )
                        if (item != null) Text(
                            modifier = Modifier
                                .width(22.dp)
                                .fillMaxHeight(),
                            text = count.toString(),
                            size = 6.2f,
                            color = text
                        )
                    }
                }
            }
        }
    }
}

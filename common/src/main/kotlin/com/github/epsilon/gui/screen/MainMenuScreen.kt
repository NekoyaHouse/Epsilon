package com.github.epsilon.gui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.BuildConfig
import com.github.epsilon.Constants
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.shaders.BlurShader
import com.github.epsilon.graphics.shaders.GlslSandBox
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.screen.accounts.AccountsScreen
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen
import net.minecraft.client.gui.screens.options.OptionsScreen
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import java.awt.Color
import com.github.epsilon.gui.theme.MD3Theme as T

object MainMenuScreen : ComposeScreen("MainMenuScreen") {

    enum class Style { MATERIAL_3, STELLARIS }

    enum class Title { EPSILON, MINECRAFT }

    enum class Background(shader: Identifier? = null) {
        PLANET(GlslSandBox.PLANET),
        BLACK_HOLE(GlslSandBox.BLACK_HOLE),
        MINECRAFT(GlslSandBox.MINECRAFT),
        GALAXY,
        BLUE_GRID,
        BLUE_LANDSCAPE,
        CIRCUITS,
        CUBE_CAVE,
        GREEN_NEBULA,
        GRID_CAVE,
        MATRIX,
        PURPLE_GRID,
        RECT_WAVES,
        RED_LANDSCAPE,
        SPACE,
        TUBE;

        val shader = shader ?: ResourceLocationUtils.getIdentifier("menu/${name.lowercase()}")
    }

    private const val PILL_RADIUS = T.CHIP_RADIUS.toFloat()
    private const val BACKDROP_BLUR_STRENGTH = 14f
    private const val MAX_BLUR_SURFACES = 5

    private var background by mutableStateOf(Background.PLANET)
    private var showAbout by mutableStateOf(false)
    private var username by mutableStateOf("")
    private var allowsMultiplayer by mutableStateOf(true)

    private var blurStyle: Style = Style.MATERIAL_3
    private var blurDockCoords: LayoutCoordinates? = null
    private var blurExitCoords: LayoutCoordinates? = null
    private var blurTopRightCoords: LayoutCoordinates? = null
    private var blurShaderCoords: LayoutCoordinates? = null
    private var blurAboutCoords: LayoutCoordinates? = null
    private var blurDockEntrance: Entrance = Entrance.None
    private var blurShowCorners = false
    private var blurAboutVisible = false
    private val blurRects = FloatArray(MAX_BLUR_SURFACES * 4)
    private val blurRadii = FloatArray(MAX_BLUR_SURFACES)

    override val menuFpsLimit: Int
        get() = ClientSetting.mainMenuFpsLimit

    override fun shouldCloseOnEsc() = false
    override fun canInterruptWithAnotherScreen() = true

    override fun added() {
        super.added()
        showAbout = false
        background = if (ClientSetting.randomMainMenuBackground) Background.entries.random()
        else ClientSetting.mainMenuBackground
    }

    override fun beforeUi(graphics: GuiGraphicsExtractor) {
        username = minecraft.user.name
        allowsMultiplayer = minecraft.allowsMultiplayer()
    }

    internal override fun renderBackground(
        target: LuminRenderSystem.LuminRenderTarget,
        graphics: GuiGraphicsExtractor
    ) {
        val previous = LuminRenderSystem.getActiveTarget()
        try {
            LuminRenderSystem.setActiveTarget(target)
            GlslSandBox.render(
                background.shader,
                LuminRenderSystem.toEpsilonMouseX(graphics.mouseX().toDouble()),
                LuminRenderSystem.toEpsilonMouseY(graphics.mouseY().toDouble())
            )
            val blurCount = collectBlurSurfaces()
            if (blurCount > 0) {
                val width = LuminRenderSystem.getScaledWidth()
                val height = LuminRenderSystem.getScaledHeight()
                if (width > 0f && height > 0f) {
                    BlurShader.render(
                        target,
                        0f,
                        0f,
                        width,
                        height,
                        0f,
                        0f,
                        0f,
                        0f,
                        BACKDROP_BLUR_STRENGTH,
                        blurRects,
                        blurRadii,
                        blurCount
                    )
                }
            }
        } finally {
            LuminRenderSystem.setActiveTarget(previous)
        }
    }

    private fun collectBlurSurfaces(): Int {
        if (blurStyle != Style.MATERIAL_3) return 0
        var count = 0
        fun add(rect: Bounds, radius: Float) {
            if (count >= MAX_BLUR_SURFACES || rect.width <= 0.5f || rect.height <= 0.5f) return
            val base = count * 4
            blurRects[base] = rect.x
            blurRects[base + 1] = rect.y
            blurRects[base + 2] = rect.width
            blurRects[base + 3] = rect.height
            blurRadii[count] = radius
            count++
        }
        blurDockCoords?.takeIf { it.hasBounds }?.let { add(blurDockEntrance.map(it.bounds), PILL_RADIUS) }
        blurExitCoords?.takeIf { it.hasBounds }?.let { add(blurDockEntrance.map(it.bounds), PILL_RADIUS) }
        if (blurShowCorners) {
            blurTopRightCoords?.takeIf { it.hasBounds }?.let { add(it.bounds, PILL_RADIUS) }
            blurShaderCoords?.takeIf { it.hasBounds }?.let { add(it.bounds, PILL_RADIUS) }
        }
        if (blurAboutVisible) {
            blurAboutCoords?.takeIf { it.hasBounds }?.let { add(it.bounds, 20f) }
        }
        return count
    }

    private fun playClick() {
        AbstractWidget.playButtonClickSound(minecraft.soundManager)
    }

    private fun openSingleplayer() {
        playClick()
        minecraft.gui.setScreen(SelectWorldScreen(this))
    }

    private fun openMultiplayer() {
        if (!minecraft.allowsMultiplayer()) return
        playClick()
        val next = if (minecraft.options.skipMultiplayerWarning) {
            JoinMultiplayerScreen(this)
        } else {
            SafetyScreen(this)
        }
        minecraft.gui.setScreen(next)
    }

    private fun openAccounts() {
        playClick()
        minecraft.gui.setScreen(AccountsScreen)
    }

    private fun openGui() {
        playClick()
        minecraft.gui.setScreen(ClientSetting.getGuiScreen())
    }

    private fun openOptions() {
        playClick()
        minecraft.gui.setScreen(OptionsScreen(this, minecraft.options))
    }

    private fun exitGame() {
        playClick()
        minecraft.reportingContext.draftReportHandled(minecraft, this, minecraft::stop, true)
    }

    private fun toggleThemeMode() {
        playClick()
        val next = if (ClientSetting.themeMode == ClientSetting.ThemeMode.Dark) {
            ClientSetting.ThemeMode.Light
        } else {
            ClientSetting.ThemeMode.Dark
        }
        ClientSetting.themeModeSetting.value = next
    }

    private fun cycleBackground() {
        playClick()
        val entries = Background.entries
        val next = if (ClientSetting.randomMainMenuBackground && entries.size > 1) {
            entries.filter { it != background }.random()
        } else {
            entries[(background.ordinal + 1) % entries.size]
        }
        background = next
        if (!ClientSetting.randomMainMenuBackground) {
            ClientSetting.mainMenuBackgroundSetting.value = next
        }
    }

    private fun handleShortcut(event: KeyEvent): Boolean {
        if (showAbout) {
            if (event.isEscape) {
                playClick()
                showAbout = false
                return true
            }
            return false
        }
        if (event.repeat() || event.hasControlDown() || event.hasAltDown() ||
            event.modifiers() and InputConstants.MOD_SUPER != 0
        ) {
            return false
        }
        return when (event.key()) {
            InputConstants.KEY_S -> { openSingleplayer(); true }
            InputConstants.KEY_M -> if (minecraft.allowsMultiplayer()) { openMultiplayer(); true } else false
            InputConstants.KEY_A -> { openAccounts(); true }
            InputConstants.KEY_G -> { openGui(); true }
            InputConstants.KEY_O -> { openOptions(); true }
            InputConstants.KEY_E -> { exitGame(); true }
            else -> false
        }
    }

    @Composable
    internal override fun Content(bounds: Bounds) {
        val host = LocalScene.current
        DisposableEffect(host) {
            host.shortcuts = ::handleShortcut
            onDispose { host.shortcuts = null }
        }

        val style = observe { ClientSetting.mainMenuStyle }
        SideEffect { blurStyle = style }

        if (style == Style.STELLARIS) {
            StellarisContent(bounds)
            return
        }

        val entranceProgress = motion(1f, 400L, easing = Easing.EASE_OUT_CUBIC)
        val remaining = 1f - entranceProgress

        val dockCoords = remember { LayoutCoordinates() }
        val exitCoords = remember { LayoutCoordinates() }
        val topRightCoords = remember { LayoutCoordinates() }
        val shaderCoords = remember { LayoutCoordinates() }
        val aboutCoords = remember { LayoutCoordinates() }

        val compact = bounds.width < 520f || bounds.height < 280f
        val margin = if (compact) 10f else minOf(22f, bounds.width * 0.028f, bounds.height * 0.04f).coerceAtLeast(14f)
        val showCorners = bounds.width >= 380f && bounds.height >= 230f

        val dockEntrance = if (remaining > 0.001f) {
            Entrance(scale = 1f, x = 0f, y = remaining * 18f, alpha = entranceProgress)
        } else {
            Entrance.None
        }

        val aboutProgress = motion(
            if (showAbout) 1f else 0f,
            if (showAbout) 220L else 150L,
            easing = Easing.EASE_OUT_CUBIC
        )

        SideEffect {
            blurDockCoords = dockCoords
            blurExitCoords = exitCoords
            blurTopRightCoords = topRightCoords
            blurShaderCoords = shaderCoords
            blurAboutCoords = aboutCoords
            blurDockEntrance = dockEntrance
            blurShowCorners = showCorners
            blurAboutVisible = aboutProgress > 0.05f
        }

        DescriptionTooltipHost(bounds) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 柔和的顶部与底部电影感暗角，保持中央 90% 区域完全通透展示 Shader。
                Canvas(modifier = Modifier.fillMaxSize()) { area ->
                    val clear = T.withAlpha(T.SCRIM, 0)
                    val topTint = T.scrim(if (T.isLightTheme()) 38 else 86)
                    val bottomTint = T.scrim(if (T.isLightTheme()) 58 else 138)
                    val topH = area.height * 0.24f
                    val bottomH = area.height * 0.30f
                    addRectGradient(area.x, area.y, area.width, topH, topTint, clear, clear, topTint)
                    addRectGradient(
                        area.x,
                        area.bottom() - bottomH,
                        area.width,
                        bottomH,
                        clear,
                        bottomTint,
                        bottomTint,
                        clear
                    )
                }

                CompositionLocalProvider(LocalHoverBlocker provides if (showAbout) bounds else null) {
                    // 左上角：无卡片大字品牌 Hero + MD3 版本徽章
                    HeroTitle(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding((margin + 2f).dp, (margin + 2f).dp, 0.dp, 0.dp),
                        compact = compact
                    )

                    // 右上角：账号 + 快捷功能一体化悬浮胶囊
                    if (showCorners) {
                        TopRightControlCapsule(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(0.dp, margin.dp, margin.dp, 0.dp),
                            capsuleCoords = topRightCoords
                        )
                    }

                    // 底部居中：Material 3 Expressive 悬浮工具栏 + 分离式主 FAB 与退出 FAB
                    CompositionLocalProvider(LocalEntrance provides dockEntrance) {
                        FloatingExpressiveDock(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    margin.dp,
                                    0.dp,
                                    margin.dp,
                                    (if (compact) margin + 4f else margin + 22f).dp
                                ),
                            compact = compact,
                            alpha = entranceProgress,
                            dockCoords = dockCoords,
                            exitCoords = exitCoords
                        )
                    }

                    // 底部角落：左下角 Shader 切换胶囊 & 右下角版本信息
                    if (showCorners && !compact) {
                        BottomCornerBar(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(margin.dp, 0.dp, margin.dp, (margin * 0.65f).dp),
                            shaderCoords = shaderCoords
                        )
                    }
                }

                if (aboutProgress > 0.01f) {
                    AboutModal(
                        bounds = bounds,
                        progress = aboutProgress,
                        cardCoords = aboutCoords,
                        dismiss = {
                            playClick()
                            showAbout = false
                        }
                    )
                }
            }
        }
    }

    @Composable
    private fun HeroTitle(modifier: Modifier, compact: Boolean) {
        val titleText = observe { ClientSetting.mainMenuTitle.translatedValue.uppercase() }
        val face = StaticFontLoader.DEFAULT_BOLD
        val titleSize = if (compact) 20f else 30f
        val letterGap = if (compact) 1.6f else 2.6f
        val titleHeight = observe { textMetrics.getHeight(titleSize, face) }
        val titleWidth = observe {
            titleText.indices.sumOf { i ->
                textMetrics.getWidth(titleText[i].toString(), titleSize, face).toDouble()
            }.toFloat() + letterGap * (titleText.length - 1).coerceAtLeast(0)
        }

        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 7.dp)
        ) {
            Canvas(modifier = Modifier.size((titleWidth + 4f).dp, (titleHeight + 2f).dp)) { area ->
                var x = area.x
                val y = area.y + (area.height - titleHeight) * 0.5f
                val shadowColor = Color(0, 0, 0, 115)
                for (ch in titleText) {
                    val glyph = ch.toString()
                    addText(glyph, x + 1.2f, y + 1.5f, titleSize, shadowColor, face)
                    addText(glyph, x, y, titleSize, Color.WHITE, face)
                    x += textMetrics.getWidth(glyph, titleSize, face) + letterGap
                }
            }

            Row(
                modifier = Modifier
                    .height(if (compact) 15.dp else 18.dp)
                    .background(T.withAlpha(T.PRIMARY_CONTAINER, 224), T.CHIP_RADIUS.dp)
                    .padding(horizontal = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Canvas(modifier = Modifier.size(4.5.dp)) { dot ->
                    fill(dot, T.PRIMARY, dot.width * 0.5f)
                }
                Text(
                    text = "${Constants.VERSION}  /  MC ${BuildConfig.MINECRAFT_VERSION}",
                    size = if (compact) 5.8f else 6.4f,
                    color = T.ON_PRIMARY_CONTAINER,
                    fontLoader = StaticFontLoader.DEFAULT_BOLD
                )
            }
        }
    }

    @Composable
    private fun TopRightControlCapsule(
        modifier: Modifier,
        capsuleCoords: LayoutCoordinates,
    ) {
        val colors = LocalColorScheme.current
        val capsuleSurface = frostedSurface(colors, T.isLightTheme())
        val capsuleOutline = T.withAlpha(T.OUTLINE_VARIANT, 145)
        val isDark = observe { ClientSetting.themeMode == ClientSetting.ThemeMode.Dark }
        val isRandomBg = observe { ClientSetting.randomMainMenuBackground }
        val accountHover = rememberHoverState()
        val accProgress = motion(if (accountHover.hovered) 1f else 0f, 130L)

        Row(
            modifier = modifier
                .height(28.dp)
                .pillShadow(10f, T.shadow(68))
                .track(capsuleCoords)
                .drawBehind { area ->
                    fill(area, capsuleSurface, area.height * 0.5f)
                    innerOutline(area, area.height * 0.5f, 0.85f, capsuleOutline)
                }
                .padding(4.dp, 3.dp, 4.dp, 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .height(22.dp)
                    .hoverable(accountHover)
                    .clickable(::openAccounts)
                    .background(
                        if (accProgress > 0.01f) T.hoverLayer(T.ON_SURFACE, accProgress * 1.4f)
                        else T.withAlpha(T.SURFACE, 0),
                        T.CHIP_RADIUS.dp
                    )
                    .padding(2.dp, 0.dp, 6.dp, 0.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .background(T.PRIMARY_CONTAINER, T.CHIP_RADIUS.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(glyph = IconMapping.PERSON, size = 10f, color = T.ON_PRIMARY_CONTAINER)
                }
                Text(
                    text = username.ifBlank { "Player" },
                    size = 7.0f,
                    color = T.ON_SURFACE,
                    fontLoader = StaticFontLoader.DEFAULT_BOLD
                )
            }

            // 垂直分割线
            Canvas(modifier = Modifier.size(1.dp, 12.dp)) { line ->
                fill(line, T.withAlpha(T.OUTLINE_VARIANT, 140), 0.5f)
            }

            PillIconButton(
                icon = if (isDark) IconMapping.LIGHT_MODE else IconMapping.DARK_MODE,
                onClick = ::toggleThemeMode
            )
            PillIconButton(
                icon = if (isRandomBg) IconMapping.SHUFFLE else IconMapping.WALLPAPER,
                onClick = ::cycleBackground
            )
            PillIconButton(
                icon = IconMapping.INFO,
                active = showAbout,
                onClick = {
                    playClick()
                    showAbout = !showAbout
                }
            )
        }
    }

    @Composable
    private fun FloatingExpressiveDock(
        modifier: Modifier,
        compact: Boolean,
        alpha: Float,
        dockCoords: LayoutCoordinates,
        exitCoords: LayoutCoordinates,
    ) {
        val colors = LocalColorScheme.current
        val dockSurface = frostedSurface(colors, T.isLightTheme(), alphaDelta = 12)
        val dockOutline = T.withAlpha(T.OUTLINE_VARIANT, 165)

        val dockHeight = if (compact) 34f else 42f
        val innerItemHeight = if (compact) 26f else 32f
        val gap = if (compact) 6f else 10f

        val singleplayerLabel = observe { Gui.MENU_SINGLEPLAYER.getTranslatedName() }
        val multiplayerLabel = observe { Gui.MENU_MULTIPLAYER.getTranslatedName() }
        val altManagerLabel = observe { Gui.MENU_ALT_MANAGER.getTranslatedName() }
        val guiLabel = observe { Gui.MENU_GUI.getTranslatedName() }
        val optionsLabel = observe { Gui.MENU_OPTIONS.getTranslatedName() }
        val exitLabel = observe { Gui.MENU_EXIT.getTranslatedName() }
        val multiplayerDisabledTip = remember { Component.translatable("title.multiplayer.disabled").string }

        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(gap.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 统一毛玻璃 Floating Toolbar：左侧合并「单人游戏 + 多人游戏」主入口组，右侧为功能入口
            Row(
                modifier = Modifier
                    .height(dockHeight.dp)
                    .pillShadow(T.PANEL_SHADOW_BLUR, T.shadow(T.PANEL_SHADOW_ALPHA, alpha))
                    .track(dockCoords)
                    .drawBehind { area ->
                        val radius = area.height * 0.5f
                        fill(area, dockSurface, radius)
                        innerOutline(area, radius, 1f, dockOutline)
                    }
                    .padding(horizontal = if (compact) 4.dp else 5.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 单人 + 多人合并组（MD3 Connected Play Pill Group）
                Row(
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DockToolbarItem(
                        height = innerItemHeight,
                        label = singleplayerLabel,
                        icon = IconMapping.PLAY_ARROW,
                        shortcut = "S",
                        primary = true,
                        compact = compact,
                        onClick = ::openSingleplayer
                    )

                    val mpModifier = if (allowsMultiplayer) Modifier
                    else Modifier.descriptionTooltip(
                        owner = "mainmenu.multiplayer.disabled",
                        description = multiplayerDisabledTip
                    )
                    DockToolbarItem(
                        modifier = mpModifier,
                        height = innerItemHeight,
                        label = multiplayerLabel,
                        icon = IconMapping.PUBLIC,
                        shortcut = "M",
                        tonal = true,
                        enabled = allowsMultiplayer,
                        compact = compact,
                        onClick = ::openMultiplayer
                    )
                }

                Canvas(
                    modifier = Modifier
                        .padding(horizontal = if (compact) 1.dp else 2.dp)
                        .size(1.dp, (innerItemHeight * 0.52f).dp)
                ) { line ->
                    fill(line, T.withAlpha(T.OUTLINE_VARIANT, 130), 0.5f)
                }

                DockToolbarItem(
                    height = innerItemHeight,
                    label = altManagerLabel,
                    icon = IconMapping.MANAGE_ACCOUNTS,
                    shortcut = "A",
                    compact = compact,
                    onClick = ::openAccounts
                )
                DockToolbarItem(
                    height = innerItemHeight,
                    label = guiLabel,
                    icon = IconMapping.DASHBOARD,
                    shortcut = "G",
                    compact = compact,
                    onClick = ::openGui
                )
                DockToolbarItem(
                    height = innerItemHeight,
                    label = optionsLabel,
                    icon = IconMapping.SETTINGS,
                    shortcut = "O",
                    compact = compact,
                    onClick = ::openOptions
                )
            }

            // 右侧分离式圆形退出 FAB
            ExitCircleFab(
                size = dockHeight,
                exitLabel = exitLabel,
                alpha = alpha,
                coords = exitCoords,
                onClick = ::exitGame
            )
        }
    }

    @Composable
    private fun DockToolbarItem(
        modifier: Modifier = Modifier,
        height: Float,
        label: String,
        icon: String,
        shortcut: String,
        primary: Boolean = false,
        tonal: Boolean = false,
        enabled: Boolean = true,
        compact: Boolean = false,
        onClick: () -> Unit,
    ) {
        val hoverState = rememberHoverState()
        var pressed by remember { mutableStateOf(false) }
        val hover = motion(if (enabled && hoverState.hovered) 1f else 0f, 140L)
        val press = motion(if (enabled && pressed) 1f else 0f, 90L)
        val active = maxOf(hover, press)

        val stateMix = (hover * T.HOVER_OPACITY + press * T.PRESSED_OPACITY).coerceIn(0f, 0.22f)
        val bg = when {
            !enabled -> T.withAlpha(T.ON_SURFACE, 26)
            primary -> T.lerp(T.PRIMARY, T.ON_PRIMARY, stateMix)
            tonal -> T.lerp(T.SECONDARY_CONTAINER, T.ON_SECONDARY_CONTAINER, stateMix)
            active > 0.01f -> T.withAlpha(T.SURFACE_CONTAINER_HIGHEST, (220 * active).toInt())
            else -> T.withAlpha(T.SURFACE, 0)
        }
        val iconColor = when {
            !enabled -> T.withAlpha(T.ON_SURFACE, 95)
            primary -> T.ON_PRIMARY
            tonal -> T.ON_SECONDARY_CONTAINER
            else -> T.lerp(T.ON_SURFACE_VARIANT, T.PRIMARY, active)
        }
        val textColor = when {
            !enabled -> T.withAlpha(T.ON_SURFACE, 95)
            primary -> T.ON_PRIMARY
            tonal -> T.ON_SECONDARY_CONTAINER
            else -> T.lerp(T.ON_SURFACE_VARIANT, T.ON_SURFACE, 0.5f + 0.5f * active)
        }

        val interaction = if (enabled) {
            Modifier
                .hoverable(hoverState)
                .events(
                    Events(
                        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                        press = { _, _ -> pressed = true },
                        release = { pressed = false },
                        click = onClick
                    )
                )
        } else {
            Modifier
        }

        Row(
            modifier = modifier
                .height(height.dp)
                .then(interaction)
                .drawBehind { area ->
                    val radius = area.height * 0.5f
                    if (primary || tonal || !enabled || active > 0.01f) {
                        fill(area, bg, radius)
                    }
                }
                .padding(horizontal = if (compact) 7.dp else if (primary || tonal) 12.dp else 10.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(glyph = icon, size = if (compact) 9.8f else 10.8f, color = iconColor)
            Text(
                text = label,
                size = if (compact) 6.8f else 7.8f,
                color = textColor,
                fontLoader = if (primary || tonal) StaticFontLoader.DEFAULT_BOLD else StaticFontLoader.DEFAULT_REGULAR
            )
            if (!compact) {
                Text(
                    text = shortcut,
                    size = 5.6f,
                    color = T.withAlpha(textColor, if (enabled) (if (primary) 190 else (95 + 80 * active).toInt()) else 80),
                    fontLoader = StaticFontLoader.DEFAULT_BOLD
                )
            }
        }
    }

    @Composable
    private fun ExitCircleFab(
        size: Float,
        exitLabel: String,
        alpha: Float,
        coords: LayoutCoordinates,
        onClick: () -> Unit,
    ) {
        val colors = LocalColorScheme.current
        val hoverState = rememberHoverState()
        var pressed by remember { mutableStateOf(false) }
        val active = maxOf(
            motion(if (hoverState.hovered) 1f else 0f, 140L),
            motion(if (pressed) 1f else 0f, 90L)
        )
        val resting = frostedSurface(colors, T.isLightTheme(), alphaDelta = 12)
        val bg = T.lerp(resting, T.ERROR_CONTAINER, active * 0.94f)
        val fg = T.lerp(T.ON_SURFACE_VARIANT, T.ON_ERROR_CONTAINER, active)
        val outline = T.lerp(T.withAlpha(T.OUTLINE_VARIANT, 165), T.withAlpha(T.ERROR, 175), active)

        Box(
            modifier = Modifier
                .size(size.dp)
                .pillShadow(T.PANEL_SHADOW_BLUR, T.shadow(T.PANEL_SHADOW_ALPHA, alpha))
                .track(coords)
                .descriptionTooltip(owner = "mainmenu.exit", description = "$exitLabel (E)")
                .hoverable(hoverState)
                .events(
                    Events(
                        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                        press = { _, _ -> pressed = true },
                        release = { pressed = false },
                        click = onClick
                    )
                )
                .drawBehind { area ->
                    val radius = area.height * 0.5f
                    fill(area, bg, radius)
                    innerOutline(area, radius, 1f, outline)
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(glyph = IconMapping.POWER_SETTINGS_NEW, size = 12f, color = fg)
        }
    }

    @Composable
    private fun BottomCornerBar(
        modifier: Modifier,
        shaderCoords: LayoutCoordinates,
    ) {
        val colors = LocalColorScheme.current
        val pillSurface = frostedSurface(colors, T.isLightTheme())
        val pillOutline = T.withAlpha(T.OUTLINE_VARIANT, 130)
        val shaderLabel = observe { ClientSetting.mainMenuBackgroundSetting.getTranslatedValue(background) }
        val shaderHover = rememberHoverState()
        val hover = motion(if (shaderHover.hovered) 1f else 0f, 140L)

        Box(modifier = modifier.height(22.dp)) {
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .height(22.dp)
                    .track(shaderCoords)
                    .hoverable(shaderHover)
                    .clickable(::cycleBackground)
                    .drawBehind { area ->
                        fill(area, T.hoverSurface(pillSurface, T.ON_SURFACE, hover), area.height * 0.5f)
                        innerOutline(area, area.height * 0.5f, 0.8f, pillOutline)
                    }
                    .padding(horizontal = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    glyph = IconMapping.AUTO_AWESOME,
                    size = 8.5f,
                    color = T.lerp(T.PRIMARY, T.ON_SURFACE, hover * 0.25f)
                )
                Text(
                    text = shaderLabel,
                    size = 6.6f,
                    color = T.lerp(T.ON_SURFACE_VARIANT, T.ON_SURFACE, hover)
                )
            }

            Text(
                text = "${Constants.NAME} ${Constants.VERSION}  /  Minecraft ${BuildConfig.MINECRAFT_VERSION}",
                size = 6.4f,
                color = Color(255, 255, 255, 210),
                shadow = true,
                alignment = Alignment.CenterEnd,
                modifier = Modifier.align(Alignment.CenterEnd)
            )
        }
    }

    @Composable
    private fun PillIconButton(
        icon: String,
        active: Boolean = false,
        onClick: () -> Unit,
    ) {
        val hoverState = rememberHoverState()
        val hover = motion(if (hoverState.hovered) 1f else 0f, 130L)
        val bg = when {
            active -> T.PRIMARY_CONTAINER
            hover > 0.01f -> T.hoverLayer(T.ON_SURFACE, hover * 1.4f)
            else -> T.withAlpha(T.SURFACE, 0)
        }
        val tint = if (active) T.ON_PRIMARY_CONTAINER else T.lerp(T.ON_SURFACE_VARIANT, T.ON_SURFACE, hover)

        Box(
            modifier = Modifier
                .size(22.dp)
                .hoverable(hoverState)
                .clickable(onClick)
                .background(bg, T.CHIP_RADIUS.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(glyph = icon, size = 10.5f, color = tint)
        }
    }

    @Composable
    private fun AboutModal(
        bounds: Bounds,
        progress: Float,
        cardCoords: LayoutCoordinates,
        dismiss: () -> Unit,
    ) {
        val modalWidth = minOf(bounds.width - 28f, 344f).coerceAtLeast(220f)
        val modalHeight = minOf(bounds.height - 28f, 224f).coerceAtLeast(160f)
        val modalEntrance = if (progress < 0.999f) {
            val rem = 1f - progress
            Entrance.centered(bounds, 1f - rem * 0.06f, rem * 10f, progress)
        } else {
            Entrance.None
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(T.scrim((150 * progress).toInt()), 0.dp)
                .events(Events(press = { _, _ -> dismiss() }, scroll = {})),
            contentAlignment = Alignment.Center
        ) {
            CompositionLocalProvider(LocalEntrance provides modalEntrance) {
                Box(
                    modifier = Modifier
                        .size(modalWidth.dp, modalHeight.dp)
                        .pillShadow(T.PANEL_SHADOW_BLUR, T.shadow(T.POPUP_SHADOW_ALPHA, progress), radius = 20f)
                        .track(cardCoords)
                        .events(Events(press = { _, _ -> }, scroll = {}))
                        .drawBehind { area ->
                            fill(area, T.SURFACE_CONTAINER_LOW, 20f)
                            innerOutline(area, 20f, 1f, T.OUTLINE_VARIANT)
                        }
                ) {
                    EpsilonInfo(modifier = Modifier.fillMaxSize(), dismiss = dismiss)
                }
            }
        }
    }

    /** 仅向外扩展阴影层的绘制与裁剪边界，再还原控件原有布局与命中区域。 */
    private fun Modifier.pillShadow(blur: Float, color: Color, radius: Float = Float.MAX_VALUE): Modifier =
        outset(blur.dp)
            .drawBehind { area ->
                val rect = area.inset(blur)
                val r = minOf(radius, rect.height * 0.5f, rect.width * 0.5f)
                addShadow(rect.x, rect.y, rect.width, rect.height, r, blur, color)
            }
            .outset((-blur).dp)

    private fun frostedSurface(
        colors: com.github.epsilon.gui.theme.MD3ColorScheme,
        light: Boolean,
        alphaDelta: Int = 0,
    ): Color {
        val base = colors[com.github.epsilon.gui.theme.ThemeRole.SURFACE_CONTAINER_LOW]
        val alpha = ((if (light) 216 else 196) + alphaDelta).coerceIn(0, 255)
        return T.withAlpha(base, alpha)
    }

    private val LayoutCoordinates.hasBounds: Boolean
        get() = try {
            bounds.width > 0f && bounds.height > 0f
        } catch (_: UninitializedPropertyAccessException) {
            false
        }

    @Composable
    private fun StellarisContent(bounds: Bounds) {
        val titleText = observe { ClientSetting.mainMenuTitle.translatedValue.uppercase() }
        val singleplayerLabel = observe { Gui.MENU_SINGLEPLAYER.getTranslatedName() }
        val multiplayerLabel = observe { Gui.MENU_MULTIPLAYER.getTranslatedName() }
        val altManagerLabel = observe { Gui.MENU_ALT_MANAGER.getTranslatedName() }
        val guiLabel = observe { Gui.MENU_GUI.getTranslatedName() }
        val optionsLabel = observe { Gui.MENU_OPTIONS.getTranslatedName() }
        val exitLabel = observe { Gui.MENU_EXIT.getTranslatedName() }
        val multiplayerDisabledTip = remember { Component.translatable("title.multiplayer.disabled").string }

        val w = bounds.width
        val h = bounds.height
        val guiScale = LuminRenderSystem.getGuiScale().toFloat().coerceAtLeast(1f)
        val pxW = w * guiScale
        val pxH = h * guiScale
        val buttonScale = minOf((2f * pxW + pxH) / 5000f + 1.25f, 3f) / guiScale
        val rows = if (pxW < 600f) 2 else 1
        val columns = (6 + rows - 1) / rows
        val buttonWidth = minOf(w * 0.75f / columns, 300f / guiScale)
        val labelSize = 9f * buttonScale
        val buttonHeight = maxOf(30f / guiScale, 8f / guiScale + textMetrics.getHeight(labelSize))
        val gap = 10f / guiScale
        val bottomOffset = ((pxW + 2f * pxH) / 25f).coerceIn(buttonHeight * guiScale + 3f, 150f) / guiScale
        val totalBarWidth = columns * buttonWidth + (columns - 1) * gap

        val items = listOf(
            StellarisAction(singleplayerLabel, true, null, ::openSingleplayer),
            StellarisAction(multiplayerLabel, allowsMultiplayer, multiplayerDisabledTip, ::openMultiplayer),
            StellarisAction(altManagerLabel, true, null, ::openAccounts),
            StellarisAction(guiLabel, true, null, ::openGui),
            StellarisAction(optionsLabel, true, null, ::openOptions),
            StellarisAction(exitLabel, true, null, ::exitGame),
        )

        DescriptionTooltipHost(bounds) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 底部渐暗遮罩与左上角群星风格大标题
                Canvas(modifier = Modifier.fillMaxSize()) { area ->
                    val clear = Color(0, 0, 0, 0)
                    val bottomShade = Color(0, 0, 0, 185)
                    addRectGradient(
                        area.x,
                        area.y + area.height * 0.65f,
                        area.width,
                        area.height * 0.35f,
                        clear,
                        bottomShade,
                        bottomShade,
                        clear
                    )
                    val face = StaticFontLoader.JURA_LIGHT
                    val left = area.width / 15f
                    val top = minOf(left / 2f, area.height / 10f)
                    val baseSize = 128f / guiScale
                    val letterGap = 16f / guiScale
                    val naturalWidth = textMetrics.getWidth(titleText, baseSize, face) +
                        letterGap * (titleText.length - 1).coerceAtLeast(0)
                    val scale = minOf(
                        ((pxW * 2f + pxH) / 6000f + 0.1f).coerceIn(0.5f, 1f),
                        (area.width - 2f * left) / naturalWidth.coerceAtLeast(1f),
                        area.height * 0.45f / textMetrics.getHeight(baseSize, face).coerceAtLeast(1f)
                    )
                    val size = baseSize * scale
                    val stepGap = letterGap * scale
                    val shadowOffset = (4f / guiScale) * scale
                    val textShadow = Color(0, 0, 0, 150)
                    var x = area.x + left
                    val y = area.y + top
                    for (ch in titleText) {
                        val glyph = ch.toString()
                        addText(glyph, x + shadowOffset, y + shadowOffset, size, textShadow, face)
                        addText(glyph, x, y, size, Color.WHITE, face)
                        x += textMetrics.getWidth(glyph, size, face) + stepGap
                    }
                }

                // 底部按钮行
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(0.dp, 0.dp, 0.dp, (bottomOffset - buttonHeight).coerceAtLeast(4f).dp)
                        .width(totalBarWidth.dp),
                    verticalArrangement = Arrangement.spacedBy(gap.dp)
                ) {
                    for (rowIndex in 0 until rows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap.dp)
                        ) {
                            val start = rowIndex * columns
                            val end = minOf(start + columns, items.size)
                            for (i in start until end) {
                                val item = items[i]
                                StellarisMenuButton(
                                    modifier = Modifier.size(buttonWidth.dp, buttonHeight.dp),
                                    label = item.label,
                                    enabled = item.enabled,
                                    disabledTip = item.disabledTip,
                                    buttonScale = buttonScale,
                                    guiScale = guiScale,
                                    onClick = item.onClick
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private data class StellarisAction(
        val label: String,
        val enabled: Boolean,
        val disabledTip: String?,
        val onClick: () -> Unit,
    )

    @Composable
    private fun StellarisMenuButton(
        modifier: Modifier,
        label: String,
        enabled: Boolean,
        disabledTip: String?,
        buttonScale: Float,
        guiScale: Float,
        onClick: () -> Unit,
    ) {
        val hoverState = rememberHoverState()
        var pressed by remember { mutableStateOf(false) }
        val hover = motion(if (enabled && hoverState.hovered) 1f else 0f, 300L, easing = Easing.EASE_OUT_EXPO)
        val press = motion(if (enabled && pressed) 1f else 0f, 160L, easing = Easing.EASE_OUT_EXPO)

        val idleColor = Color(183, 183, 183)
        val hoverColor = Color(215, 121, 39)
        val pressedColor = Color(172, 97, 32)
        val initialColor = Color(230, 158, 42)
        val lineShadow = Color(64, 64, 64, 160)
        val textShadow = Color(0, 0, 0, 150)

        val lineColor = when {
            !enabled -> Color.GRAY
            else -> T.lerp(T.lerp(idleColor, hoverColor, hover), pressedColor, press)
        }

        val interaction = if (enabled) {
            Modifier
                .hoverable(hoverState)
                .events(
                    Events(
                        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT || it == InputConstants.MOUSE_BUTTON_RIGHT },
                        press = { _, _ -> pressed = true },
                        release = { pressed = false },
                        click = onClick
                    )
                )
        } else if (disabledTip != null) {
            Modifier.descriptionTooltip(owner = "stellaris.disabled.$label", description = disabledTip)
        } else {
            Modifier
        }

        Canvas(modifier = modifier.then(interaction)) { area ->
            val px = 1f / guiScale
            val thickness = 2f * buttonScale
            addRect(area.x + px, area.y + px, area.width + px, thickness + px, lineShadow)
            addRect(area.x, area.y, area.width, thickness, lineColor)

            if (label.isEmpty()) return@Canvas
            val size = minOf(9f * buttonScale, area.width / textMetrics.getWidth(label, 1f).coerceAtLeast(1f))
            val first = label.substring(0, label.offsetByCodePoints(0, 1))
            val y = area.y + maxOf(5f / guiScale, thickness)
            addText(label, area.x + px, y + px, size, textShadow)
            addText(first, area.x, y, size, if (enabled) initialColor else Color.GRAY)
            addText(
                label.substring(first.length),
                area.x + textMetrics.getWidth(first, size),
                y,
                size,
                if (enabled) Color.WHITE else idleColor
            )
        }
    }

    override fun removed() {
        blurStyle = Style.MATERIAL_3
        blurDockCoords = null
        blurExitCoords = null
        blurTopRightCoords = null
        blurShaderCoords = null
        blurAboutCoords = null
        blurDockEntrance = Entrance.None
        blurShowCorners = false
        blurAboutVisible = false
        showAbout = false
        super.removed()
    }
}

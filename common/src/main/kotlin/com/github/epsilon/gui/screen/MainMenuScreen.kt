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

    private const val CARD_RADIUS = 24f
    private const val BUTTON_RADIUS = 14f
    private const val PILL_RADIUS = T.CHIP_RADIUS.toFloat()
    private const val BACKDROP_BLUR_STRENGTH = 12f
    private const val MAX_BLUR_SURFACES = 5

    private var background by mutableStateOf(Background.PLANET)
    private var showAbout by mutableStateOf(false)
    private var username by mutableStateOf("")
    private var allowsMultiplayer by mutableStateOf(true)

    private var blurCardCoords: LayoutCoordinates? = null
    private var blurProfileCoords: LayoutCoordinates? = null
    private var blurActionsCoords: LayoutCoordinates? = null
    private var blurShaderCoords: LayoutCoordinates? = null
    private var blurAboutCoords: LayoutCoordinates? = null
    private var blurCardEntrance: Entrance = Entrance.None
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
        blurCardCoords?.takeIf { it.hasBounds }?.let { add(blurCardEntrance.map(it.bounds), CARD_RADIUS) }
        if (blurShowCorners) {
            blurProfileCoords?.takeIf { it.hasBounds }?.let { add(it.bounds, PILL_RADIUS) }
            blurActionsCoords?.takeIf { it.hasBounds }?.let { add(it.bounds, PILL_RADIUS) }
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

        val entranceProgress = motion(1f, 380L, easing = Easing.EASE_OUT_CUBIC)
        val remaining = 1f - entranceProgress

        val cardCoords = remember { LayoutCoordinates() }
        val profileCoords = remember { LayoutCoordinates() }
        val actionsCoords = remember { LayoutCoordinates() }
        val shaderCoords = remember { LayoutCoordinates() }
        val aboutCoords = remember { LayoutCoordinates() }

        val margin = minOf(16f, bounds.width * 0.03f, bounds.height * 0.04f).coerceAtLeast(8f)
        val compact = bounds.height < 285f || bounds.width < 360f
        val showCornerBars = bounds.height >= 245f && bounds.width >= 310f

        val cardWidth = minOf(bounds.width - margin * 2f, if (compact) 236f else 274f).coerceAtLeast(180f)
        val cardEntrance = if (remaining > 0.001f) {
            Entrance.centered(bounds, 1f - remaining * 0.05f, remaining * 12f, entranceProgress)
        } else {
            Entrance.None
        }

        val aboutProgress = motion(
            if (showAbout) 1f else 0f,
            if (showAbout) 220L else 150L,
            easing = Easing.EASE_OUT_CUBIC
        )

        SideEffect {
            blurCardCoords = cardCoords
            blurProfileCoords = profileCoords
            blurActionsCoords = actionsCoords
            blurShaderCoords = shaderCoords
            blurAboutCoords = aboutCoords
            blurCardEntrance = cardEntrance
            blurShowCorners = showCornerBars
            blurAboutVisible = aboutProgress > 0.05f
        }

        DescriptionTooltipHost(bounds) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 柔和的底部与顶部渐晕，确保在明亮 Shader 背景上角落元素保持可读性。
                Canvas(modifier = Modifier.fillMaxSize()) { area ->
                    val clear = T.withAlpha(T.SCRIM, 0)
                    val topEdge = T.scrim(if (T.isLightTheme()) 36 else 72)
                    val bottomEdge = T.scrim(if (T.isLightTheme()) 54 else 118)
                    val topH = area.height * 0.20f
                    val bottomH = area.height * 0.26f
                    addRectGradient(area.x, area.y, area.width, topH, topEdge, clear, clear, topEdge)
                    addRectGradient(
                        area.x,
                        area.bottom() - bottomH,
                        area.width,
                        bottomH,
                        clear,
                        bottomEdge,
                        bottomEdge,
                        clear
                    )
                }

                CompositionLocalProvider(LocalHoverBlocker provides if (showAbout) bounds else null) {
                    if (showCornerBars) {
                        TopBar(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .fillMaxWidth()
                                .padding(horizontal = margin.dp, vertical = margin.dp),
                            profileCoords = profileCoords,
                            actionsCoords = actionsCoords
                        )
                    }

                    CompositionLocalProvider(LocalEntrance provides cardEntrance) {
                        MainMenuCard(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .width(cardWidth.dp)
                                .track(cardCoords),
                            compact = compact,
                            alpha = entranceProgress
                        )
                    }

                    if (showCornerBars) {
                        BottomBar(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(horizontal = margin.dp, vertical = (margin * 0.85f).dp),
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
    private fun TopBar(
        modifier: Modifier,
        profileCoords: LayoutCoordinates,
        actionsCoords: LayoutCoordinates,
    ) {
        val colors = LocalColorScheme.current
        val pillSurface = frostedSurface(colors, T.isLightTheme())
        val pillOutline = T.withAlpha(T.OUTLINE_VARIANT, 145)
        val isDark = observe { ClientSetting.themeMode == ClientSetting.ThemeMode.Dark }
        val isRandomBg = observe { ClientSetting.randomMainMenuBackground }

        Box(modifier = modifier.height(26.dp)) {
            // 左上角：当前账号快捷胶囊
            val profileHover = rememberHoverState()
            val profileProgress = motion(if (profileHover.hovered) 1f else 0f, 140L)
            val profileBg = T.hoverSurface(pillSurface, T.ON_SURFACE, profileProgress)
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .height(26.dp)
                    .track(profileCoords)
                    .hoverable(profileHover)
                    .clickable(::openAccounts)
                    .drawBehind { area ->
                        addShadow(area.x, area.y, area.width, area.height, area.height * 0.5f, 10f, T.shadow(64))
                        fill(area, profileBg, area.height * 0.5f)
                        innerOutline(area, area.height * 0.5f, 0.85f, pillOutline)
                    }
                    .padding(start = 4.dp, top = 3.dp, end = 9.dp, bottom = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .background(T.PRIMARY_CONTAINER, T.CHIP_RADIUS.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        glyph = IconMapping.PERSON,
                        size = 10.5f,
                        color = T.ON_PRIMARY_CONTAINER
                    )
                }
                Text(
                    text = username.ifBlank { "Player" },
                    size = 7.2f,
                    color = T.ON_SURFACE,
                    fontLoader = StaticFontLoader.DEFAULT_BOLD
                )
                Icon(
                    glyph = IconMapping.CHEVRON_RIGHT,
                    size = 9f,
                    color = T.lerp(T.ON_SURFACE_VARIANT, T.PRIMARY, profileProgress)
                )
            }

            // 右上角：主题切换 / 背景切换 / 关于信息
            Row(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .height(26.dp)
                    .track(actionsCoords)
                    .drawBehind { area ->
                        addShadow(area.x, area.y, area.width, area.height, area.height * 0.5f, 10f, T.shadow(64))
                        fill(area, pillSurface, area.height * 0.5f)
                        innerOutline(area, area.height * 0.5f, 0.85f, pillOutline)
                    }
                    .padding(horizontal = 3.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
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
    }

    @Composable
    private fun BottomBar(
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
                    .padding(horizontal = 8.dp),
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
    private fun MainMenuCard(
        modifier: Modifier,
        compact: Boolean,
        alpha: Float,
    ) {
        val colors = LocalColorScheme.current
        val surfaceColor = frostedSurface(colors, T.isLightTheme(), alphaDelta = 12)
        val outlineColor = T.withAlpha(T.OUTLINE_VARIANT, 165)

        val padX = if (compact) 13f else 18f
        val padY = if (compact) 10f else 18f
        val primaryBtnHeight = if (compact) 25f else 34f
        val tileHeight = if (compact) 24f else 34f
        val sectionGap = if (compact) 7f else 14f
        val itemGap = if (compact) 4f else 7f

        val titleText = observe { ClientSetting.mainMenuTitle.translatedValue.uppercase() }
        val singleplayerLabel = observe { Gui.MENU_SINGLEPLAYER.getTranslatedName() }
        val multiplayerLabel = observe { Gui.MENU_MULTIPLAYER.getTranslatedName() }
        val altManagerLabel = observe { Gui.MENU_ALT_MANAGER.getTranslatedName() }
        val guiLabel = observe { Gui.MENU_GUI.getTranslatedName() }
        val optionsLabel = observe { Gui.MENU_OPTIONS.getTranslatedName() }
        val exitLabel = observe { Gui.MENU_EXIT.getTranslatedName() }
        val multiplayerDisabledTip = remember { Component.translatable("title.multiplayer.disabled").string }

        Column(
            modifier = modifier
                .drawBehind { area ->
                    addShadow(
                        area.x,
                        area.y,
                        area.width,
                        area.height,
                        CARD_RADIUS,
                        T.PANEL_SHADOW_BLUR,
                        T.shadow(T.PANEL_SHADOW_ALPHA, alpha)
                    )
                    fill(area, surfaceColor, CARD_RADIUS)
                    innerOutline(area, CARD_RADIUS, 1f, outlineColor)
                }
                .padding(horizontal = padX.dp, vertical = padY.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 顶部品牌标题与版本徽章
            BrandHeader(title = titleText, compact = compact)

            Spacer(modifier = Modifier.height(sectionGap.dp))

            // 主要操作：Singleplayer (MD3 Filled Button)
            PrimaryMenuButton(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(primaryBtnHeight.dp),
                label = singleplayerLabel,
                icon = IconMapping.PLAY_ARROW,
                shortcut = "S",
                emphasized = true,
                enabled = true,
                onClick = ::openSingleplayer
            )

            Spacer(modifier = Modifier.height(itemGap.dp))

            // 主要操作：Multiplayer (MD3 Filled Tonal Button)
            val multiplayerModifier = Modifier
                .fillMaxWidth()
                .height(primaryBtnHeight.dp)
                .let { base ->
                    if (allowsMultiplayer) base
                    else base.descriptionTooltip(
                        owner = "mainmenu.multiplayer.disabled",
                        description = multiplayerDisabledTip
                    )
                }
            PrimaryMenuButton(
                modifier = multiplayerModifier,
                label = multiplayerLabel,
                icon = IconMapping.PUBLIC,
                shortcut = "M",
                emphasized = false,
                enabled = allowsMultiplayer,
                onClick = ::openMultiplayer
            )

            Spacer(modifier = Modifier.height((itemGap + 2f).dp))

            // 分隔线
            HorizontalDivider(
                color = T.withAlpha(T.OUTLINE_VARIANT, 110),
                thickness = 0.75.dp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )

            Spacer(modifier = Modifier.height((itemGap + 2f).dp))

            // 次级操作 2x2 MD3 卡片网格
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(itemGap.dp)
            ) {
                SecondaryMenuTile(
                    modifier = Modifier
                        .weight(1f)
                        .height(tileHeight.dp),
                    label = altManagerLabel,
                    icon = IconMapping.MANAGE_ACCOUNTS,
                    shortcut = "A",
                    onClick = ::openAccounts
                )
                SecondaryMenuTile(
                    modifier = Modifier
                        .weight(1f)
                        .height(tileHeight.dp),
                    label = guiLabel,
                    icon = IconMapping.DASHBOARD,
                    shortcut = "G",
                    onClick = ::openGui
                )
            }

            Spacer(modifier = Modifier.height(itemGap.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(itemGap.dp)
            ) {
                SecondaryMenuTile(
                    modifier = Modifier
                        .weight(1f)
                        .height(tileHeight.dp),
                    label = optionsLabel,
                    icon = IconMapping.SETTINGS,
                    shortcut = "O",
                    onClick = ::openOptions
                )
                SecondaryMenuTile(
                    modifier = Modifier
                        .weight(1f)
                        .height(tileHeight.dp),
                    label = exitLabel,
                    icon = IconMapping.POWER_SETTINGS_NEW,
                    shortcut = "E",
                    destructive = true,
                    onClick = ::exitGame
                )
            }
        }
    }

    @Composable
    private fun BrandHeader(title: String, compact: Boolean) {
        val face = StaticFontLoader.DEFAULT_BOLD
        val titleSize = if (compact) 15.5f else 22f
        val letterGap = if (compact) 1.2f else 1.8f
        val titleHeight = observe { textMetrics.getHeight(titleSize, face) }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 6.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((titleHeight + 2f).dp)
            ) { area ->
                val naturalWidth = title.indices.sumOf { i ->
                    textMetrics.getWidth(title[i].toString(), titleSize, face).toDouble()
                }.toFloat() + letterGap * (title.length - 1).coerceAtLeast(0)
                val fitScale = if (naturalWidth > area.width && naturalWidth > 0f) {
                    area.width / naturalWidth
                } else {
                    1f
                }
                val size = titleSize * fitScale
                val gap = letterGap * fitScale
                val totalW = naturalWidth * fitScale
                val glyphH = textMetrics.getHeight(size, face)
                var x = area.x + (area.width - totalW) * 0.5f
                val y = area.y + (area.height - glyphH) * 0.5f
                val color = T.ON_SURFACE
                for (ch in title) {
                    val glyph = ch.toString()
                    addText(glyph, x, y, size, color, face)
                    x += textMetrics.getWidth(glyph, size, face) + gap
                }
            }

            // MD3 Tonal 版本徽章
            Row(
                modifier = Modifier
                    .height(if (compact) 15.dp else 17.dp)
                    .background(T.withAlpha(T.PRIMARY_CONTAINER, 220), T.CHIP_RADIUS.dp)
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
    private fun PrimaryMenuButton(
        modifier: Modifier,
        label: String,
        icon: String,
        shortcut: String,
        emphasized: Boolean,
        enabled: Boolean,
        onClick: () -> Unit,
    ) {
        val hoverState = rememberHoverState()
        var pressed by remember { mutableStateOf(false) }
        val hover = motion(if (enabled && hoverState.hovered) 1f else 0f, 140L)
        val press = motion(if (enabled && pressed) 1f else 0f, 90L)

        val baseBg = when {
            !enabled -> T.withAlpha(T.ON_SURFACE, 30)
            emphasized -> T.PRIMARY
            else -> T.SECONDARY_CONTAINER
        }
        val contentColor = when {
            !enabled -> T.withAlpha(T.ON_SURFACE, 98)
            emphasized -> T.ON_PRIMARY
            else -> T.ON_SECONDARY_CONTAINER
        }
        val stateMix = (hover * T.HOVER_OPACITY + press * T.PRESSED_OPACITY).coerceIn(0f, 0.22f)
        val bg = if (enabled) T.lerp(baseBg, contentColor, stateMix) else baseBg
        val badgeBg = T.withAlpha(contentColor, if (enabled) (28 + 16 * hover).toInt() else 18)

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
                .then(interaction)
                .drawBehind { area ->
                    if (enabled && emphasized && hover > 0.01f) {
                        addShadow(
                            area.x,
                            area.y,
                            area.width,
                            area.height,
                            BUTTON_RADIUS,
                            10f,
                            T.withAlpha(T.PRIMARY, (82 * hover).toInt())
                        )
                    }
                    fill(area, bg, BUTTON_RADIUS)
                    if (!emphasized && enabled) {
                        innerOutline(
                            area,
                            BUTTON_RADIUS,
                            0.75f,
                            T.withAlpha(T.OUTLINE_VARIANT, (90 + 70 * hover).toInt())
                        )
                    }
                }
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                glyph = icon,
                size = 11.5f,
                color = contentColor
            )
            Text(
                text = label,
                size = 8.4f,
                color = contentColor,
                fontLoader = StaticFontLoader.DEFAULT_BOLD,
                alignment = Alignment.CenterStart,
                ellipsis = true,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .background(badgeBg, 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = shortcut,
                    size = 6.2f,
                    color = T.withAlpha(contentColor, if (enabled) 220 else 110),
                    fontLoader = StaticFontLoader.DEFAULT_BOLD
                )
            }
        }
    }

    @Composable
    private fun SecondaryMenuTile(
        modifier: Modifier,
        label: String,
        icon: String,
        shortcut: String,
        destructive: Boolean = false,
        onClick: () -> Unit,
    ) {
        val hoverState = rememberHoverState()
        var pressed by remember { mutableStateOf(false) }
        val hover = motion(if (hoverState.hovered) 1f else 0f, 140L)
        val press = motion(if (pressed) 1f else 0f, 90L)
        val active = maxOf(hover, press)

        val restingSurface = T.withAlpha(T.SURFACE_CONTAINER_HIGH, 224)
        val targetSurface = if (destructive) {
            T.lerp(restingSurface, T.ERROR_CONTAINER, active * 0.92f)
        } else {
            T.hoverSurface(
                T.lerp(restingSurface, T.SURFACE_CONTAINER_HIGHEST, active),
                T.ON_SURFACE,
                press
            )
        }
        val iconColor = if (destructive) {
            T.lerp(T.ON_SURFACE_VARIANT, T.ON_ERROR_CONTAINER, active)
        } else {
            T.lerp(T.ON_SURFACE_VARIANT, T.PRIMARY, active)
        }
        val textColor = if (destructive) {
            T.lerp(T.ON_SURFACE, T.ON_ERROR_CONTAINER, active)
        } else {
            T.ON_SURFACE
        }
        val outlineColor = if (destructive) {
            T.lerp(T.withAlpha(T.OUTLINE_VARIANT, 105), T.withAlpha(T.ERROR, 155), active)
        } else {
            T.lerp(T.withAlpha(T.OUTLINE_VARIANT, 105), T.withAlpha(T.OUTLINE, 150), active)
        }

        Row(
            modifier = modifier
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
                    fill(area, targetSurface, BUTTON_RADIUS)
                    innerOutline(area, BUTTON_RADIUS, 0.75f, outlineColor)
                }
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                glyph = icon,
                size = 10.5f,
                color = iconColor
            )
            Text(
                text = label,
                size = 7.6f,
                color = textColor,
                alignment = Alignment.CenterStart,
                ellipsis = true,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = shortcut,
                size = 5.8f,
                color = T.withAlpha(textColor, (95 + 65 * active).toInt()),
                fontLoader = StaticFontLoader.DEFAULT_BOLD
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
                        .track(cardCoords)
                        .events(Events(press = { _, _ -> }, scroll = {}))
                        .drawBehind { area ->
                            addShadow(
                                area.x,
                                area.y,
                                area.width,
                                area.height,
                                20f,
                                T.PANEL_SHADOW_BLUR,
                                T.shadow(T.POPUP_SHADOW_ALPHA, progress)
                            )
                            fill(area, T.SURFACE_CONTAINER_LOW, 20f)
                            innerOutline(area, 20f, 1f, T.OUTLINE_VARIANT)
                        }
                ) {
                    EpsilonInfo(modifier = Modifier.fillMaxSize(), dismiss = dismiss)
                }
            }
        }
    }

    private fun frostedSurface(
        colors: com.github.epsilon.gui.theme.MD3ColorScheme,
        light: Boolean,
        alphaDelta: Int = 0,
    ): Color {
        val base = colors[com.github.epsilon.gui.theme.ThemeRole.SURFACE_CONTAINER_LOW]
        val alpha = ((if (light) 216 else 198) + alphaDelta).coerceIn(0, 255)
        return T.withAlpha(base, alpha)
    }

    private val LayoutCoordinates.hasBounds: Boolean
        get() = try {
            bounds.width > 0f && bounds.height > 0f
        } catch (_: UninitializedPropertyAccessException) {
            false
        }

    override fun removed() {
        blurCardCoords = null
        blurProfileCoords = null
        blurActionsCoords = null
        blurShaderCoords = null
        blurAboutCoords = null
        blurCardEntrance = Entrance.None
        blurShowCorners = false
        blurAboutVisible = false
        showAbout = false
        super.removed()
    }
}

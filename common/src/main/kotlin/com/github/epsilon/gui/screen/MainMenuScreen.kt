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

    private const val SHEET_RADIUS = 24f
    private const val PILL_RADIUS = T.CHIP_RADIUS.toFloat()
    private const val BACKDROP_BLUR_STRENGTH = 14f
    private const val MAX_BLUR_SURFACES = 4

    private var background by mutableStateOf(Background.PLANET)
    private var showAbout by mutableStateOf(false)
    private var username by mutableStateOf("")
    private var allowsMultiplayer by mutableStateOf(true)

    private var blurSheetCoords: LayoutCoordinates? = null
    private var blurActionsCoords: LayoutCoordinates? = null
    private var blurShaderCoords: LayoutCoordinates? = null
    private var blurAboutCoords: LayoutCoordinates? = null
    private var blurSheetEntrance: Entrance = Entrance.None
    private var blurShowRightControls = false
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
        blurSheetCoords?.takeIf { it.hasBounds }?.let { add(blurSheetEntrance.map(it.bounds), SHEET_RADIUS) }
        if (blurShowRightControls) {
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

        val sheetCoords = remember { LayoutCoordinates() }
        val actionsCoords = remember { LayoutCoordinates() }
        val shaderCoords = remember { LayoutCoordinates() }
        val aboutCoords = remember { LayoutCoordinates() }

        val compact = bounds.height < 285f || bounds.width < 460f
        val margin = if (compact) 8f else minOf(18f, bounds.width * 0.025f, bounds.height * 0.035f).coerceAtLeast(12f)
        val sheetWidth = minOf(if (compact) 208f else 238f, bounds.width - margin * 2f).coerceAtLeast(172f)
        val showRightControls = bounds.width - sheetWidth - margin * 3f >= 130f

        val sheetEntrance = if (remaining > 0.001f) {
            Entrance(scale = 1f, x = -remaining * 22f, y = 0f, alpha = entranceProgress)
        } else {
            Entrance.None
        }

        val aboutProgress = motion(
            if (showAbout) 1f else 0f,
            if (showAbout) 220L else 150L,
            easing = Easing.EASE_OUT_CUBIC
        )

        SideEffect {
            blurSheetCoords = sheetCoords
            blurActionsCoords = actionsCoords
            blurShaderCoords = shaderCoords
            blurAboutCoords = aboutCoords
            blurSheetEntrance = sheetEntrance
            blurShowRightControls = showRightControls
            blurAboutVisible = aboutProgress > 0.05f
        }

        DescriptionTooltipHost(bounds) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 柔和的左侧与底部暗角，让右侧 Shader 全景通透、文字与胶囊保持高对比度。
                Canvas(modifier = Modifier.fillMaxSize()) { area ->
                    val clear = T.withAlpha(T.SCRIM, 0)
                    val leftTint = T.scrim(if (T.isLightTheme()) 26 else 72)
                    val bottomTint = T.scrim(if (T.isLightTheme()) 46 else 108)
                    val leftW = minOf(area.width * 0.36f, sheetWidth + margin * 3f)
                    val bottomH = area.height * 0.22f
                    addRectGradient(area.x, area.y, leftW, area.height, leftTint, leftTint, clear, clear)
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
                    // 左侧悬浮 MD3 Expressive Navigation Sheet
                    CompositionLocalProvider(LocalEntrance provides sheetEntrance) {
                        NavigationSheet(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(margin.dp, margin.dp, 0.dp, margin.dp)
                                .width(sheetWidth.dp)
                                .fillMaxHeight()
                                .track(sheetCoords),
                            compact = compact,
                            alpha = entranceProgress
                        )
                    }

                    // 右侧全景 Shader 区角落悬浮控件
                    if (showRightControls) {
                        RightQuickToolbar(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(0.dp, margin.dp, margin.dp, 0.dp),
                            actionsCoords = actionsCoords
                        )
                        RightFooter(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(0.dp, 0.dp, margin.dp, margin.dp),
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
    private fun NavigationSheet(
        modifier: Modifier,
        compact: Boolean,
        alpha: Float,
    ) {
        val colors = LocalColorScheme.current
        val sheetSurface = frostedSurface(colors, T.isLightTheme(), alphaDelta = 10)
        val outlineColor = T.withAlpha(T.OUTLINE_VARIANT, 160)

        val padX = if (compact) 12f else 16f
        val padY = if (compact) 10f else 18f
        val fabHeight = if (compact) 26f else 38f
        val tonalHeight = if (compact) 24f else 34f
        val navHeight = if (compact) 22f else 31f
        val sectionGap = if (compact) 6f else 14f
        val itemGap = if (compact) 3.5f else 6f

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
                        SHEET_RADIUS,
                        T.PANEL_SHADOW_BLUR,
                        T.shadow(T.PANEL_SHADOW_ALPHA, alpha)
                    )
                    fill(area, sheetSurface, SHEET_RADIUS)
                    innerOutline(area, SHEET_RADIUS, 1f, outlineColor)
                }
                .padding(horizontal = padX.dp, vertical = padY.dp)
        ) {
            // 顶部品牌区（左对齐，MD3 Expressive Editorial 风格）
            SheetHeader(title = titleText, compact = compact)

            Spacer(modifier = Modifier.height(sectionGap.dp))

            // 核心游戏入口：Singleplayer（MD3 Extended FAB 胶囊）
            SheetPrimaryPill(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(fabHeight.dp),
                label = singleplayerLabel,
                icon = IconMapping.PLAY_ARROW,
                shortcut = "S",
                emphasized = true,
                enabled = true,
                onClick = ::openSingleplayer
            )

            Spacer(modifier = Modifier.height(itemGap.dp))

            // 核心游戏入口：Multiplayer（MD3 Filled Tonal 胶囊）
            val multiplayerModifier = Modifier
                .fillMaxWidth()
                .height(tonalHeight.dp)
                .let { base ->
                    if (allowsMultiplayer) base
                    else base.descriptionTooltip(
                        owner = "mainmenu.multiplayer.disabled",
                        description = multiplayerDisabledTip
                    )
                }
            SheetPrimaryPill(
                modifier = multiplayerModifier,
                label = multiplayerLabel,
                icon = IconMapping.PUBLIC,
                shortcut = "M",
                emphasized = false,
                enabled = allowsMultiplayer,
                onClick = ::openMultiplayer
            )

            Spacer(modifier = Modifier.height(sectionGap.dp))

            HorizontalDivider(
                color = T.withAlpha(T.OUTLINE_VARIANT, 105),
                thickness = 0.75.dp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )

            Spacer(modifier = Modifier.height((sectionGap * 0.75f).dp))

            // MD3 Navigation Drawer 列表项
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)
            ) {
                DrawerNavItem(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(navHeight.dp),
                    label = altManagerLabel,
                    icon = IconMapping.MANAGE_ACCOUNTS,
                    shortcut = "A",
                    onClick = ::openAccounts
                )
                DrawerNavItem(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(navHeight.dp),
                    label = guiLabel,
                    icon = IconMapping.DASHBOARD,
                    shortcut = "G",
                    onClick = ::openGui
                )
                DrawerNavItem(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(navHeight.dp),
                    label = optionsLabel,
                    icon = IconMapping.SETTINGS,
                    shortcut = "O",
                    onClick = ::openOptions
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // 底部账号与退出操作条
            BottomAccountAndExit(
                compact = compact,
                exitLabel = exitLabel
            )
        }
    }

    @Composable
    private fun SheetHeader(title: String, compact: Boolean) {
        val face = StaticFontLoader.DEFAULT_BOLD
        val titleSize = if (compact) 15f else 22f
        val letterGap = if (compact) 1.0f else 1.6f
        val titleHeight = observe { textMetrics.getHeight(titleSize, face) }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 6.dp)
        ) {
            // 顶部细强调条 + 标题
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Canvas(modifier = Modifier.size(3.5.dp, (titleHeight * 0.78f).dp)) { bar ->
                    fill(bar, T.PRIMARY, bar.width * 0.5f)
                }
                Canvas(
                    modifier = Modifier
                        .weight(1f)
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
                    val glyphH = textMetrics.getHeight(size, face)
                    var x = area.x
                    val y = area.y + (area.height - glyphH) * 0.5f
                    val color = T.ON_SURFACE
                    for (ch in title) {
                        val glyph = ch.toString()
                        addText(glyph, x, y, size, color, face)
                        x += textMetrics.getWidth(glyph, size, face) + gap
                    }
                }
            }

            Row(
                modifier = Modifier
                    .height(if (compact) 14.dp else 17.dp)
                    .background(T.withAlpha(T.PRIMARY_CONTAINER, 215), T.CHIP_RADIUS.dp)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Canvas(modifier = Modifier.size(4.dp)) { dot ->
                    fill(dot, T.PRIMARY, dot.width * 0.5f)
                }
                Text(
                    text = "${Constants.VERSION}  /  MC ${BuildConfig.MINECRAFT_VERSION}",
                    size = if (compact) 5.6f else 6.2f,
                    color = T.ON_PRIMARY_CONTAINER,
                    fontLoader = StaticFontLoader.DEFAULT_BOLD
                )
            }
        }
    }

    @Composable
    private fun SheetPrimaryPill(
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
        val badgeBg = T.withAlpha(contentColor, if (enabled) (30 + 18 * hover).toInt() else 18)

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
                    val radius = area.height * 0.5f
                    if (enabled && emphasized && hover > 0.01f) {
                        addShadow(
                            area.x,
                            area.y,
                            area.width,
                            area.height,
                            radius,
                            12f,
                            T.withAlpha(T.PRIMARY, (90 * hover).toInt())
                        )
                    }
                    fill(area, bg, radius)
                }
                .padding(horizontal = 13.dp),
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
                    .background(badgeBg, T.CHIP_RADIUS.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = shortcut,
                    size = 6.0f,
                    color = T.withAlpha(contentColor, if (enabled) 225 else 110),
                    fontLoader = StaticFontLoader.DEFAULT_BOLD
                )
            }
        }
    }

    @Composable
    private fun DrawerNavItem(
        modifier: Modifier,
        label: String,
        icon: String,
        shortcut: String,
        onClick: () -> Unit,
    ) {
        val hoverState = rememberHoverState()
        var pressed by remember { mutableStateOf(false) }
        val hover = motion(if (hoverState.hovered) 1f else 0f, 140L)
        val press = motion(if (pressed) 1f else 0f, 90L)
        val active = maxOf(hover, press)

        val bg = if (active > 0.01f) {
            T.withAlpha(T.SURFACE_CONTAINER_HIGHEST, (215 * active).toInt())
        } else {
            T.withAlpha(T.SURFACE, 0)
        }
        val iconColor = T.lerp(T.ON_SURFACE_VARIANT, T.PRIMARY, active)
        val textColor = T.lerp(T.ON_SURFACE_VARIANT, T.ON_SURFACE, 0.45f + 0.55f * active)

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
                    if (active > 0.01f) {
                        fill(area, bg, area.height * 0.5f)
                    }
                }
                .padding(horizontal = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                glyph = icon,
                size = 11f,
                color = iconColor
            )
            Text(
                text = label,
                size = 8.0f,
                color = textColor,
                alignment = Alignment.CenterStart,
                ellipsis = true,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = shortcut,
                size = 6.0f,
                color = T.withAlpha(T.ON_SURFACE_VARIANT, (90 + 95 * active).toInt()),
                fontLoader = StaticFontLoader.DEFAULT_BOLD
            )
        }
    }

    @Composable
    private fun BottomAccountAndExit(
        compact: Boolean,
        exitLabel: String,
    ) {
        val accountHover = rememberHoverState()
        val accProgress = motion(if (accountHover.hovered) 1f else 0f, 140L)
        val exitHover = rememberHoverState()
        var exitPressed by remember { mutableStateOf(false) }
        val exitProgress = maxOf(
            motion(if (exitHover.hovered) 1f else 0f, 140L),
            motion(if (exitPressed) 1f else 0f, 90L)
        )

        val accountSurface = T.hoverSurface(
            T.withAlpha(T.SURFACE_CONTAINER_HIGH, 228),
            T.ON_SURFACE,
            accProgress
        )
        val exitSurface = T.lerp(
            T.withAlpha(T.SURFACE_CONTAINER_HIGH, 228),
            T.ERROR_CONTAINER,
            exitProgress * 0.94f
        )
        val exitFg = T.lerp(T.ON_SURFACE_VARIANT, T.ON_ERROR_CONTAINER, exitProgress)
        val rowH = if (compact) 26f else 34f

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowH.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 账号卡片
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .hoverable(accountHover)
                    .clickable(::openAccounts)
                    .drawBehind { area ->
                        fill(area, accountSurface, 14f)
                        innerOutline(
                            area,
                            14f,
                            0.75f,
                            T.withAlpha(T.OUTLINE_VARIANT, (100 + 60 * accProgress).toInt())
                        )
                    }
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 16.dp else 20.dp)
                        .background(T.PRIMARY_CONTAINER, T.CHIP_RADIUS.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        glyph = IconMapping.PERSON,
                        size = if (compact) 9.5f else 11f,
                        color = T.ON_PRIMARY_CONTAINER
                    )
                }
                Text(
                    text = username.ifBlank { "Player" },
                    size = if (compact) 6.8f else 7.4f,
                    color = T.ON_SURFACE,
                    fontLoader = StaticFontLoader.DEFAULT_BOLD,
                    alignment = Alignment.CenterStart,
                    ellipsis = true,
                    modifier = Modifier.weight(1f)
                )
            }

            // 退出按钮（带悬停提示 + 红色危险态）
            Box(
                modifier = Modifier
                    .size(rowH.dp)
                    .descriptionTooltip(owner = "mainmenu.exit", description = "$exitLabel (E)")
                    .hoverable(exitHover)
                    .events(
                        Events(
                            acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                            press = { _, _ -> exitPressed = true },
                            release = { exitPressed = false },
                            click = ::exitGame
                        )
                    )
                    .drawBehind { area ->
                        fill(area, exitSurface, 14f)
                        innerOutline(
                            area,
                            14f,
                            0.75f,
                            T.lerp(T.withAlpha(T.OUTLINE_VARIANT, 100), T.withAlpha(T.ERROR, 165), exitProgress)
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    glyph = IconMapping.POWER_SETTINGS_NEW,
                    size = if (compact) 10f else 11.5f,
                    color = exitFg
                )
            }
        }
    }

    @Composable
    private fun RightQuickToolbar(
        modifier: Modifier,
        actionsCoords: LayoutCoordinates,
    ) {
        val colors = LocalColorScheme.current
        val pillSurface = frostedSurface(colors, T.isLightTheme())
        val pillOutline = T.withAlpha(T.OUTLINE_VARIANT, 145)
        val isDark = observe { ClientSetting.themeMode == ClientSetting.ThemeMode.Dark }
        val isRandomBg = observe { ClientSetting.randomMainMenuBackground }

        Row(
            modifier = modifier
                .height(28.dp)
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

    @Composable
    private fun RightFooter(
        modifier: Modifier,
        shaderCoords: LayoutCoordinates,
    ) {
        val colors = LocalColorScheme.current
        val pillSurface = frostedSurface(colors, T.isLightTheme())
        val pillOutline = T.withAlpha(T.OUTLINE_VARIANT, 135)
        val shaderLabel = observe { ClientSetting.mainMenuBackgroundSetting.getTranslatedValue(background) }
        val shaderHover = rememberHoverState()
        val hover = motion(if (shaderHover.hovered) 1f else 0f, 140L)

        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${Constants.NAME} ${Constants.VERSION}  /  Minecraft ${BuildConfig.MINECRAFT_VERSION}",
                size = 6.4f,
                color = Color(255, 255, 255, 210),
                shadow = true
            )
            Row(
                modifier = Modifier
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
        val alpha = ((if (light) 216 else 196) + alphaDelta).coerceIn(0, 255)
        return T.withAlpha(base, alpha)
    }

    private val LayoutCoordinates.hasBounds: Boolean
        get() = try {
            bounds.width > 0f && bounds.height > 0f
        } catch (_: UninitializedPropertyAccessException) {
            false
        }

    override fun removed() {
        blurSheetCoords = null
        blurActionsCoords = null
        blurShaderCoords = null
        blurAboutCoords = null
        blurSheetEntrance = Entrance.None
        blurShowRightControls = false
        blurAboutVisible = false
        showAbout = false
        super.removed()
    }
}

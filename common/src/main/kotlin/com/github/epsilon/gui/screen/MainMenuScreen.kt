package com.github.epsilon.gui.screen

import com.github.epsilon.Constants
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.shaders.GlslSandBox
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.video.VideoPlayer
import com.github.epsilon.gui.lib.*
import com.github.epsilon.gui.lib.scene.LayerOffset
import com.github.epsilon.gui.lib.scene.UiLayer
import com.github.epsilon.gui.lib.scene.UiScene
import com.github.epsilon.gui.screen.accounts.AccountsScreen
import com.github.epsilon.gui.theme.EpsilonUiTheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.AssetManager
import com.github.epsilon.managers.VideoManager
import com.github.epsilon.modules.impl.ClientSetting
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen
import net.minecraft.client.gui.screens.options.OptionsScreen
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.util.Mth
import net.minecraft.util.Util
import java.awt.Color
import kotlin.math.roundToInt

object MainMenuScreen : Screen(Component.literal("MainMenuScreen")) {

    enum class Background {
        SEA_LEVEL,
        CLOUDS,
        ALIEN_TERRAIN,
        INFERNO,
        PLANET,
        BLACK_HOLE,
        MINECRAFT,
    }

    private const val MENU_REFERENCE_WIDTH = 1600.0f
    private const val MENU_REFERENCE_HEIGHT = 900.0f
    private const val COLUMBINA_TITLE_DELAY_MS = 80L
    private const val COLUMBINA_TITLE_DURATION_MS = 680L
    private const val COLUMBINA_MENU_DELAY_MS = 190L
    private const val COLUMBINA_ITEM_STAGGER_MS = 78L
    private const val COLUMBINA_ITEM_DURATION_MS = 560L
    private const val COLUMBINA_ITEM_ENTER_OFFSET = 28.0f
    private const val COLUMBINA_ITEM_ENTER_RISE = 10.0f

    private val scene = UiScene(EpsilonUiTheme)

    private val entries: MutableList<MenuEntry> = ArrayList()

    private var backgroundRenderTarget: LuminRenderSystem.LuminRenderTarget? = null
    private var uiRenderTarget: LuminRenderSystem.LuminRenderTarget? = null

    private var introStartMs: Long = 0L
    private var initialized: Boolean = false

    init {
        entries.add(MenuEntry("Singleplayer") { minecraft.gui.setScreen(SelectWorldScreen(this)) })
        entries.add(
            MenuEntry("Multiplayer") {
                val minecraft = minecraft
                val screen: Screen = if (minecraft.options.skipMultiplayerWarning) {
                    JoinMultiplayerScreen(this)
                } else {
                    SafetyScreen(this)
                }
                minecraft.gui.setScreen(screen)
            }
        )
        entries.add(MenuEntry("Accounts") { minecraft.gui.setScreen(AccountsScreen) })
        entries.add(MenuEntry("GUI") { minecraft.gui.setScreen(ClientSetting.getGuiScreen()) })
        entries.add(
            MenuEntry("Options") {
                minecraft.gui.setScreen(OptionsScreen(this, minecraft.options))
            }
        )
        entries.add(
            MenuEntry("Quit") {
                minecraft.stop()
            }
        )
    }

    override fun init() {
        super.init()
        val assets = AssetManager
        val columbinaStyle = ClientSetting.mainMenuStyle == ClientSetting.MainMenuStyle.Columbina
        updateBackgroundVideo()
        if (columbinaStyle && assets.isVideoSupported()) {
            // 视频叠层光效可以独立缺失，缺失时补提示；已就绪或本会话已拒绝时不会重复弹窗。
            assets.requestDownload(
                listOf(
                    AssetManager.Asset.VIDEO,
                    AssetManager.Asset.LIGHT_TRAILS,
                    AssetManager.Asset.FFMPEG
                )
            )
        }
        if (!initialized) {
            initialized = true
            introStartMs = Util.getMillis()
            GlslSandBox.resetTime()
            for (entry in entries) {
                entry.hoverProgress = 0.0f
                entry.setBounds(0.0f, 0.0f, 0.0f, 0.0f)
            }
        }
    }

    private fun updateBackgroundVideo() {
        val assets = AssetManager
        val columbinaStyle = ClientSetting.mainMenuStyle == ClientSetting.MainMenuStyle.Columbina
        if (!columbinaStyle || !assets.isVideoSupported()) {
            if (columbinaStyle) {
                ClientSetting.mainMenuStyle = ClientSetting.MainMenuStyle.Classic
            }
            if (!VideoPlayer.isStopped()) {
                VideoPlayer.stop()
            }
            return
        }
        if (!VideoPlayer.isStopped()) {
            VideoPlayer.resume()
            return
        }

        val downloadJob = assets.activeJob()
        if (downloadJob != null && downloadJob.isRunning()) return

        val videoReady = assets.isVideoReady()
        val ffmpegReady = assets.isFfmpegReady()
        if (videoReady && ffmpegReady) {
            try {
                VideoManager.loadBackground()
            } catch (exception: Exception) {
                Constants.LOGGER.error("Unable to load the Columbina main-menu video", exception)
            }
            if (VideoPlayer.isStopped()) {
                ClientSetting.mainMenuStyle = ClientSetting.MainMenuStyle.Classic
            }
        } else if ((!videoReady && assets.isDeclinedThisSession(AssetManager.Asset.VIDEO)) ||
            (!ffmpegReady && assets.isDeclinedThisSession(AssetManager.Asset.FFMPEG))
        ) {
            ClientSetting.mainMenuStyle = ClientSetting.MainMenuStyle.Classic
        }
    }

    override fun tick() {
        super.tick()
        updateBackgroundVideo()
    }

    override fun extractBackground(graphics: GuiGraphicsExtractor) {
        val mouseX = graphics.mouseX()
        val mouseY = graphics.mouseY()
        val minecraft = this.minecraft
        val window = minecraft.window
        if (backgroundRenderTarget == null) {
            backgroundRenderTarget =
                LuminRenderSystem.LuminRenderTarget.create("main-menu-background", window.width, window.height)
        }

        backgroundRenderTarget!!.resize(window.width, window.height)
        backgroundRenderTarget!!.clear()
        LuminRenderSystem.setActiveTarget(backgroundRenderTarget)

        if (ClientSetting.mainMenuStyle == ClientSetting.MainMenuStyle.Columbina && drawColumbinaBackground()) {
            LuminRenderSystem.setActiveTarget(null)
            graphics.blit(
                backgroundRenderTarget!!.getIdentifier(),
                0,
                0,
                window.guiScaledWidth,
                window.guiScaledHeight,
                0.0f,
                1.0f,
                1.0f,
                0.0f
            )
        } else {
            val background = when (ClientSetting.mainMenuBackground) {
                Background.SEA_LEVEL -> GlslSandBox.SEA_LEVEL
                Background.CLOUDS -> GlslSandBox.CLOUDS
                Background.ALIEN_TERRAIN -> GlslSandBox.ALIEN_TERRAIN
                Background.INFERNO -> GlslSandBox.INFERNO
                Background.PLANET -> GlslSandBox.PLANET
                Background.BLACK_HOLE -> GlslSandBox.BLACK_HOLE
                Background.MINECRAFT -> GlslSandBox.MINECRAFT
            }

            GlslSandBox.render(
                background,
                LuminRenderSystem.toEpsilonMouseX(mouseX).toDouble(),
                LuminRenderSystem.toEpsilonMouseY(mouseY).toDouble()
            )

            LuminRenderSystem.setActiveTarget(null)
            graphics.blit(
                backgroundRenderTarget!!.getIdentifier(),
                0,
                0,
                window.guiScaledWidth,
                window.guiScaledHeight,
                0.0f,
                1.0f,
                1.0f,
                0.0f
            )
        }
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor) {
        val mouseX = graphics.mouseX()
        val mouseY = graphics.mouseY()
        val minecraft = this.minecraft
        val window = minecraft.window
        if (uiRenderTarget == null) {
            uiRenderTarget = LuminRenderSystem.LuminRenderTarget.create("main-menu-ui", window.width, window.height)
        }

        uiRenderTarget!!.resize(window.width, window.height)
        uiRenderTarget!!.clear()
        LuminRenderSystem.setActiveTarget(uiRenderTarget)

        if (ClientSetting.mainMenuStyle == ClientSetting.MainMenuStyle.Columbina) {
            drawColumbinaMenu(LuminRenderSystem.toEpsilonMouseX(mouseX), LuminRenderSystem.toEpsilonMouseY(mouseY))
        } else {
            scene.beginFrame()
            drawClassicMenu(LuminRenderSystem.toEpsilonMouseX(mouseX), LuminRenderSystem.toEpsilonMouseY(mouseY))
            scene.endFrame()
        }

        LuminRenderSystem.setActiveTarget(null)
        graphics.blit(
            uiRenderTarget!!.getIdentifier(),
            0,
            0,
            window.guiScaledWidth,
            window.guiScaledHeight,
            0.0f,
            1.0f,
            1.0f,
            0.0f
        )
    }

    private fun drawColumbinaBackground(): Boolean {
        val texture = VideoPlayer.getGuiTexture() ?: return false
        val textureWidth = VideoPlayer.getGuiTextureWidth()
        val textureHeight = VideoPlayer.getGuiTextureHeight()
        if (textureWidth <= 0 || textureHeight <= 0) {
            return false
        }

        val width = LuminRenderSystem.getScaledWidthInt()
        val height = LuminRenderSystem.getScaledHeightInt()
        val sourceAspect = textureWidth / textureHeight.toFloat()
        val targetAspect = width / maxOf(1, height).toFloat()
        var u0 = 0.0f
        var u1 = 1.0f
        var v0 = 0.0f
        var v1 = 1.0f
        if (sourceAspect > targetAspect) {
            val visible = targetAspect / sourceAspect
            u0 = (1.0f - visible) * 0.5f
            u1 = u0 + visible
        } else {
            val visible = sourceAspect / targetAspect
            v0 = (1.0f - visible) * 0.5f
            v1 = v0 + visible
        }

        val finalU0 = u0
        val finalU1 = u1
        val finalV0 = v0
        val finalV1 = v1
        val lightTrails = AssetManager.videoOverlayTexture()
        val backgroundTree = UiTree.build { scope ->
            scope.layer(MenuZ.Video) { layer ->
                layer.texture(
                    texture, 0.0f, 0.0f, width.toFloat(), height.toFloat(),
                    finalU0, finalV0, finalU1, finalV1, Color.WHITE, true
                )
                if (lightTrails != null) {
                    layer.texture(
                        lightTrails,
                        0.0f,
                        0.0f,
                        width.toFloat(),
                        height.toFloat(),
                        0.0f,
                        0.0f,
                        1.0f,
                        1.0f,
                        Color.WHITE,
                        true
                    )
                }
            }
            scope.layer(MenuZ.Shade) { layer ->
                layer.rectHorizontalGradient(
                    width * 0.42f, 0.0f, width * 0.58f, height.toFloat(),
                    Color(14, 20, 45, 0), Color(7, 11, 30, 150)
                )
                layer.rectVerticalGradient(
                    0.0f,
                    0.0f,
                    width.toFloat(),
                    height.toFloat(),
                    Color(7, 10, 25, 20),
                    Color(4, 7, 18, 88)
                )
            }
        }
        scene.beginFrame()
        scene.submit(UiLayer.CONTENT, backgroundTree)
        scene.endFrame()
        return true
    }

    private fun drawColumbinaMenu(mouseX: Int, mouseY: Int) {
        val clientName = Constants.NAME.uppercase()
        val now = Util.getMillis()
        val width = LuminRenderSystem.getScaledWidthInt()
        val height = LuminRenderSystem.getScaledHeightInt()
        val scaleX = width / MENU_REFERENCE_WIDTH
        val scaleY = height / MENU_REFERENCE_HEIGHT
        val scale = minOf(scaleX, scaleY)
        val layoutWidth = width
        val layoutHeight = height
        val layoutX = 0.0f
        val layoutY = 0.0f
        val layoutMouseX = mouseX.toFloat()
        val layoutMouseY = mouseY.toFloat()
        val introElapsed = maxOf(0L, now - introStartMs)
        val titleProgress = Easing.EASE_OUT_CUBIC.function.apply(
            ((introElapsed - COLUMBINA_TITLE_DELAY_MS) / COLUMBINA_TITLE_DURATION_MS.toFloat()).coerceIn(0.0f, 1.0f)
        )
        val subtitleProgress = Easing.EASE_OUT_CUBIC.function.apply(
            ((introElapsed - COLUMBINA_TITLE_DELAY_MS - 70L) / (COLUMBINA_TITLE_DURATION_MS - 70L).toFloat()).coerceIn(
                0.0f,
                1.0f
            )
        )
        val rightMargin = maxOf(46.5f * scaleX, layoutWidth * 0.055f)
        val menuWidth = (layoutWidth * 0.25f).coerceIn(294.5f * scaleX, 418.5f * scaleX)
        val menuX = layoutWidth - rightMargin - menuWidth
        val titleCenterX = menuX + menuWidth * 0.53f
        val titleBlurBase = 8.6025f * scale
        val titleFontSize = 89.3f * scale
        val metrics = scene.scheduler().textMetrics()
        val titleWidth = metrics.getWidth(clientName, titleFontSize, StaticFontLoader.CINZEL_DECORATIVE)
        val titleHeight = metrics.getHeight(titleFontSize, StaticFontLoader.CINZEL_DECORATIVE)
        val referenceTitleHeight = metrics.getHeight(89.3f * scaleY, StaticFontLoader.CINZEL_DECORATIVE)
        val titleX = titleCenterX - titleWidth * 0.5f + (1.0f - titleProgress) * 18.6f * scaleX
        val titleBaseY = maxOf(37.2f * scaleY, layoutHeight * 0.095f) + (referenceTitleHeight - titleHeight) * 0.5f
        val titleY = titleBaseY + (1.0f - titleProgress) * 4.65f * scaleY
        val subtitleBlurBase = 1.705f * scale
        val subtitleFontSize = 18.1f * scale
        val subtitle = "COLUMBINA / " + Constants.VERSION
        val subtitleWidth = metrics.getWidth(subtitle, subtitleFontSize)
        val subtitleX = titleCenterX - subtitleWidth * 0.5f + (1.0f - subtitleProgress) * 18.6f * scaleX
        val subtitleBaseY = titleBaseY + titleHeight - 6.2f * scale
        val subtitleY = subtitleBaseY + (1.0f - subtitleProgress) * 4.65f * scaleY
        val menuTop = maxOf(layoutHeight * 0.315f, subtitleBaseY + 52.7f * scale)
        val footerReserve = 52.7f * scaleY
        val availableRows = maxOf(1.0f, layoutHeight - menuTop - footerReserve)
        val rowStride = minOf(80.6f * scaleY, availableRows / entries.size)
        val rowHeight = minOf(58.9f * scaleY, rowStride * 0.78f)

        scene.beginFrame()
        val tree =
            scene.LuminUITree(UiRect(0f, 0f, width.toFloat(), height.toFloat()), "menu", immediate = true) { scope ->
                scope.pushAbsolute(layoutX, layoutY) { content ->
                    val titleStart = applyAlpha(Color(158, 181, 222), titleProgress * 0.98f)
                    val titleEnd = applyAlpha(Color(242, 247, 255), titleProgress)
                    val titleOuterGlow = applyAlpha(Color(112, 158, 235), titleProgress * 0.66f)
                    val titleInnerGlow = applyAlpha(Color(205, 226, 255), titleProgress * 0.90f)
                    val subtitleStart = applyAlpha(Color(180, 198, 226), subtitleProgress * 0.92f)
                    val subtitleEnd = applyAlpha(Color(224, 233, 246), subtitleProgress * 0.96f)
                    val subtitleGlow = applyAlpha(Color(184, 207, 239), subtitleProgress * 0.52f)
                    val secondary = applyAlpha(Color(178, 197, 224), subtitleProgress * 0.88f)

                    content.layer(MenuZ.Glow) { layer ->
                        layer.blurredText(
                            clientName, titleX, titleY, titleFontSize, titleOuterGlow, titleBlurBase * 2.0f, 3,
                            StaticFontLoader.CINZEL_DECORATIVE
                        )
                        layer.blurredText(
                            clientName, titleX, titleY, titleFontSize, titleInnerGlow, titleBlurBase * 0.90f, 4,
                            StaticFontLoader.CINZEL_DECORATIVE
                        )
                        layer.gradientText(
                            clientName,
                            titleX,
                            titleY,
                            titleFontSize,
                            titleStart,
                            titleEnd,
                            StaticFontLoader.CINZEL_DECORATIVE
                        )
                        layer.blurredText(
                            subtitle,
                            subtitleX,
                            subtitleY,
                            subtitleFontSize,
                            subtitleBlurBase * 1.25f,
                            2,
                            subtitleGlow
                        )
                        layer.gradientText(subtitle, subtitleX, subtitleY, subtitleFontSize, subtitleStart, subtitleEnd)
                    }

                    for (index in entries.indices) {
                        val entry = entries[index]
                        val itemDelay = COLUMBINA_MENU_DELAY_MS + index * COLUMBINA_ITEM_STAGGER_MS
                        val itemProgress = Easing.EASE_OUT_CUBIC.function.apply(
                            ((introElapsed - itemDelay) / COLUMBINA_ITEM_DURATION_MS.toFloat()).coerceIn(0.0f, 1.0f)
                        )
                        val itemVisibility = itemProgress
                        val rowY =
                            menuTop + index * rowStride + (1.0f - itemProgress) * COLUMBINA_ITEM_ENTER_RISE * scaleY
                        val offsets = floatArrayOf(-31.0f, 57.35f, 90.0f, 80.0f, 48.0f, -15.0f)
                        val rowX = menuX + menuWidth * 0.20f + offsets[index] * scaleX +
                                (1.0f - itemProgress) * COLUMBINA_ITEM_ENTER_OFFSET * scaleX
                        if (itemProgress <= 0.001f) {
                            entry.setBounds(0.0f, 0.0f, 0.0f, 0.0f)
                        } else {
                            entry.setBounds(
                                rowX - 12.4f * scale, rowY - 6.2f * scale, menuWidth * 0.78f, rowHeight + 12.4f * scale
                            )
                        }
                        content.asUiScope(metrics).Interaction(entry, entry.bounds()) {
                            onClick { entry.action.run(); true }
                        }
                        val hovered = entry.isHovered(layoutMouseX.toDouble(), layoutMouseY.toDouble())
                        entry.hoverProgress =
                            Mth.lerp(if (hovered) 0.26f else 0.16f, entry.hoverProgress, if (hovered) 1.0f else 0.0f)
                        val hover = entry.hoverProgress
                        val animatedRowX = rowX + hover * 7.75f * scale
                        val labelStart = MD3Theme.lerp(
                            applyAlpha(Color(226, 234, 247), itemVisibility * 0.96f),
                            applyAlpha(Color(243, 247, 255), itemVisibility), hover
                        )
                        val labelEnd = MD3Theme.lerp(
                            applyAlpha(Color(177, 199, 232), itemVisibility * 0.94f),
                            applyAlpha(Color(213, 226, 246), itemVisibility * 0.98f), hover
                        )
                        val numberStart = MD3Theme.lerp(
                            applyAlpha(Color(202, 216, 238), itemVisibility * 0.88f),
                            applyAlpha(Color(232, 240, 252), itemVisibility * 0.96f), hover
                        )
                        val numberEnd = MD3Theme.lerp(
                            applyAlpha(Color(151, 177, 216), itemVisibility * 0.86f),
                            applyAlpha(Color(195, 216, 242), itemVisibility * 0.94f), hover
                        )
                        val labelGlow = MD3Theme.lerp(
                            applyAlpha(Color(163, 196, 241), itemVisibility * 0.50f),
                            applyAlpha(Color(205, 225, 252), itemVisibility * 0.76f), hover
                        )
                        val numberGlow = MD3Theme.lerp(
                            applyAlpha(Color(146, 181, 231), itemVisibility * 0.34f),
                            applyAlpha(Color(191, 215, 247), itemVisibility * 0.56f), hover
                        )
                        val numberShadow = applyAlpha(Color(3, 7, 20), itemVisibility * (0.30f + hover * 0.06f))
                        val labelBlurBase = (2.976f + hover * 0.124f) * scale
                        val labelFontSize = (31.6f + hover * 1.3f) * scale
                        val textHeight = metrics.getHeight(labelFontSize)
                        val textY = rowY + (rowHeight - textHeight) * 0.5f
                        val numberBlurBase = (1.829f + hover * 0.0775f) * scale
                        val numberFontSize = (19.4f + hover * 0.8f) * scale
                        val numberHeight = metrics.getHeight(numberFontSize)
                        val numberY = rowY + (rowHeight - numberHeight) * 0.5f
                        val numberShadowBlur = 4.65f * scale

                        val numberLabel = "0" + (index + 1)
                        val labelText = localizedTitle(entry.title)
                        val labelX = animatedRowX + 46.5f * scale
                        val labelWidth = metrics.getWidth(labelText, labelFontSize)
                        content.layer(MenuZ.Glow) { layer ->
                            layer.blurredText(
                                numberLabel,
                                animatedRowX,
                                numberY + 1.55f * scale,
                                numberFontSize,
                                numberShadowBlur,
                                1,
                                numberShadow
                            )
                            layer.blurredText(
                                numberLabel,
                                animatedRowX,
                                numberY,
                                numberFontSize,
                                numberBlurBase * 0.85f,
                                1,
                                numberGlow
                            )
                            layer.gradientText(
                                numberLabel,
                                animatedRowX,
                                numberY,
                                numberFontSize,
                                numberStart,
                                numberEnd
                            )
                            layer.blurredText(
                                labelText,
                                labelX,
                                textY,
                                labelFontSize,
                                labelBlurBase * 1.35f,
                                1,
                                labelGlow
                            )
                            layer.gradientText(labelText, labelX, textY, labelFontSize, labelStart, labelEnd)
                            if (hover > 0.001f) {
                                layer.roundRect(
                                    labelX, rowY + rowHeight - 2.3f * scale,
                                    labelWidth * (0.18f + hover * 0.28f), maxOf(1.0f, 1.55f * scale),
                                    maxOf(0.8f, 0.78f * scale),
                                    applyAlpha(Color(210, 229, 255), itemVisibility * hover * 0.78f)
                                )
                            }
                        }
                    }

                    val footerY = layoutHeight - maxOf(27.9f * scaleY, layoutHeight * 0.045f)
                    val user = this.minecraft.user.name
                    content.layer(MenuZ.Glow) { layer ->
                        val userFontSize = 16.4f * scale
                        val userWidth = metrics.getWidth(user, userFontSize)
                        val userX = layoutWidth - rightMargin - userWidth + 50.0f * scaleX
                        layer.blurredText(
                            user, userX, footerY - 6.2f * scaleY, userFontSize, 3.1f * scale, 2,
                            applyAlpha(secondary, 0.42f)
                        )
                        layer.text(user, userX, footerY - 6.2f * scaleY, userFontSize, secondary)
                    }
                }
            }
        scene.submit(UiLayer.CONTENT, tree)
        scene.endFrame()
    }

    private fun drawClassicMenu(mouseX: Int, mouseY: Int) {
        val now = Util.getMillis()
        val introProgress = Easing.EASE_OUT_CUBIC.function.apply(((now - introStartMs) / 650.0f).coerceIn(0.0f, 1.0f))
        val width = LuminRenderSystem.getScaledWidthInt()
        val height = LuminRenderSystem.getScaledHeightInt()
        val scale = resolutionScale(width, height)
        val layoutWidth = (MENU_REFERENCE_WIDTH * scale).roundToInt()
        val layoutHeight = (MENU_REFERENCE_HEIGHT * scale).roundToInt()
        val layoutX = (width - layoutWidth) * 0.5f
        val layoutY = (height - layoutHeight) * 0.5f
        val layoutMouseX = mouseX - layoutX
        val layoutMouseY = mouseY - layoutY

        // LOGO 仍以左上角为锚点，整体等比放大，标题、副标题、强调线与间距一起缩放。
        val logoScale = 1.5f
        val titleX = maxOf(18.6f * scale, layoutWidth / 15.0f)
        val titleY = maxOf(12.4f * scale, titleX * 0.5f)
        val titleFontSize = 43.3f * logoScale * scale
        val subtitleFontSize = 10.2f * logoScale * scale
        val titleSubtitleGap = 18.6f * logoScale * scale
        val titleAccentGap = 9.3f * logoScale * scale
        val titleAccentWidth = 105.4f * logoScale * scale
        val titleAccentHeight = maxOf(1.6f, 2.79f * logoScale * scale)

        val titleColor = applyAlpha(Color(230, 224, 233), 0.96f)
        val subtitleColor = applyAlpha(Color(202, 196, 208), 0.90f)
        val accentColor = applyAlpha(Color(208, 188, 255), 0.95f)

        val title = Constants.NAME.uppercase()
        val subtitle = Constants.VERSION

        val metrics = scene.scheduler().textMetrics()
        val titleHeight = metrics.getHeight(titleFontSize, StaticFontLoader.DEFAULT_BOLD)
        val subtitleY = titleY + titleHeight + titleSubtitleGap

        // Classic 菜单入口在左下角纵向排列：文字在上、横条在下，与标题左对齐。
        val buttonColumnX = titleX
        val buttonWidth = 230.0f * scale
        val buttonLineHeight = maxOf(2.0f, 3.875f * scale)
        val buttonStride = 70.0f * scale
        val buttonHitPaddingX = 12.4f * scale
        val buttonHitPaddingTop = 12.4f * scale
        val buttonRevealDistance = 34.1f * scale
        val buttonHoverShiftX = 6.2f * scale
        val preferredButtonFontSize = 27.0f * scale
        val buttonTextHeight = metrics.getHeight(preferredButtonFontSize)
        val buttonTextToLineGap = 5.0f * scale
        val buttonListHeight = maxOf(0, entries.size - 1) * buttonStride +
                buttonTextHeight + buttonTextToLineGap + buttonLineHeight
        val buttonsY = layoutHeight - 74.4f * scale - buttonListHeight

        val tree =
            scene.LuminUITree(UiRect(0f, 0f, width.toFloat(), height.toFloat()), "menu", immediate = true) { scope ->
                scope.pushAbsolute(layoutX, layoutY) { content ->
                    content.layer(MenuZ.Surface) { layer ->
                        layer.rect(
                            titleX,
                            titleY + titleHeight + titleAccentGap,
                            titleAccentWidth,
                            titleAccentHeight,
                            accentColor
                        )
                    }
                    content.layer(MenuZ.Content) { layer ->
                        layer.text(title, titleX, titleY, titleFontSize, titleColor, StaticFontLoader.DEFAULT_BOLD)
                        layer.text(subtitle, titleX, subtitleY, subtitleFontSize, subtitleColor)
                    }
                    for (index in entries.indices) {
                        val entry = entries[index]
                        val staged = ((introProgress - index * 0.08f) / 0.52f).coerceIn(0.0f, 1.0f)
                        val appear = Easing.EASE_OUT_CUBIC.function.apply(staged)
                        if (appear <= 0.001f) {
                            entry.setBounds(0.0f, 0.0f, 0.0f, 0.0f)
                            continue
                        }

                        val drawX = buttonColumnX - (1.0f - appear) * buttonRevealDistance
                        val buttonY = buttonsY + index * buttonStride
                        val hovered = entry.isHovered(layoutMouseX.toDouble(), layoutMouseY.toDouble())
                        entry.hoverProgress =
                            Mth.lerp(if (hovered) 0.24f else 0.16f, entry.hoverProgress, if (hovered) 1.0f else 0.0f)

                        val hover = entry.hoverProgress
                        val hoveredX = drawX + hover * buttonHoverShiftX
                        entry.setBounds(
                            drawX - buttonHitPaddingX,
                            buttonY - buttonHitPaddingTop,
                            buttonWidth + buttonHitPaddingX * 2.0f,
                            buttonStride
                        )

                        content.asUiScope(metrics).Interaction(entry, entry.bounds()) {
                            onClick { entry.action.run(); true }
                        }
                        val lineBase = applyAlpha(Color(147, 143, 153), 0.70f * appear)
                        val lineHover = applyAlpha(Color(208, 188, 255), 0.98f * appear)
                        val labelColor = MD3Theme.lerp(
                            applyAlpha(Color(230, 224, 233), 0.94f * appear),
                            applyAlpha(Color(234, 221, 255), 0.98f * appear),
                            hover * 0.68f
                        )

                        val lineY = buttonY + buttonTextHeight + buttonTextToLineGap
                        content.layer(MenuZ.Surface) { layer ->
                            layer.rect(
                                hoveredX + 1.55f * scale, lineY + 1.55f * scale, buttonWidth + scale * 0.775f,
                                buttonLineHeight + 1.55f * scale, applyAlpha(MD3Theme.SURFACE, 0.70f * appear)
                            )
                            layer.rect(
                                hoveredX,
                                lineY,
                                buttonWidth,
                                buttonLineHeight,
                                MD3Theme.lerp(lineBase, lineHover, hover)
                            )
                        }

                        val label = localizedTitle(entry.title)
                        val labelWidth = metrics.getWidth(label, preferredButtonFontSize)
                        val buttonFontSize = if (labelWidth > buttonWidth && labelWidth > 0.0f) {
                            preferredButtonFontSize * buttonWidth / labelWidth
                        } else {
                            preferredButtonFontSize
                        }
                        content.layer(MenuZ.Content) { layer ->
                            layer.text(
                                label,
                                hoveredX,
                                buttonY,
                                buttonFontSize,
                                labelColor
                            )
                        }
                    }
                }
            }

        scene.submit(UiLayer.CONTENT, tree)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        return scene.input.mouseClicked(
            LuminRenderSystem.toEpsilonMouseEvent(event),
            doubleClick
        )
    }

    override fun removed() {
        scene.resetComposition()

        super.removed()
        if (!VideoPlayer.isStopped()) {
            VideoPlayer.pause()
        }
        initialized = false
        if (backgroundRenderTarget != null) {
            backgroundRenderTarget!!.close()
            backgroundRenderTarget = null
        }
        if (uiRenderTarget != null) {
            uiRenderTarget!!.close()
            uiRenderTarget = null
        }
        scene.close()
    }

    override fun shouldCloseOnEsc(): Boolean {
        return false
    }

    override fun isPauseScreen(): Boolean {
        return false
    }

    private fun resolutionScale(width: Int, height: Int): Float {
        return minOf(width / MENU_REFERENCE_WIDTH, height / MENU_REFERENCE_HEIGHT)
    }

    private fun localizedTitle(title: String): String {
        return when (title) {
            "Singleplayer" -> EpsilonTranslations.Gui.MAINMENU_SINGLEPLAYER.getTranslatedName()
            "Multiplayer" -> EpsilonTranslations.Gui.MAINMENU_MULTIPLAYER.getTranslatedName()
            "Accounts" -> EpsilonTranslations.Gui.MAINMENU_ACCOUNTS.getTranslatedName()
            "Options" -> EpsilonTranslations.Gui.MAINMENU_OPTIONS.getTranslatedName()
            "Quit" -> EpsilonTranslations.Gui.MAINMENU_QUIT.getTranslatedName()
            else -> title
        }
    }

    private fun applyAlpha(color: Color, alphaFactor: Float): Color {
        val factor = alphaFactor.coerceIn(0.0f, 1.0f)
        return Color(color.red, color.green, color.blue, (color.alpha * factor).roundToInt())
    }

    private class MenuEntry(val title: String, val action: Runnable) {

        private var x: Float = 0f
        private var y: Float = 0f
        private var width: Float = 0f
        private var height: Float = 0f

        var hoverProgress: Float = 0f

        fun bounds() = UiRect(x, y, width, height)

        fun setBounds(x: Float, y: Float, width: Float, height: Float) {
            this.x = x
            this.y = y
            this.width = width
            this.height = height
        }

        fun isHovered(mouseX: Double, mouseY: Double): Boolean {
            return mouseX >= x && mouseX <= x + width && mouseY >= y && mouseY <= y + height
        }

    }

}

/**
 * Columbina 主菜单的层叠语义。
 *
 * 数值本身来自历史 z 序；这里给出名字后，遮挡关系的意图不再依赖读者猜测。
 */
private object MenuZ {

    /** 背景视频画面。 */
    val Video = LayerOffset(0)

    /** 压在视频上的渐变遮罩。 */
    val Shade = LayerOffset(1)

    /** 菜单表面装饰：标题强调条、按钮外壳。 */
    val Surface = LayerOffset(0)

    /** 标题 / 菜单行 / 页脚的发光文字 pass。 */
    val Glow = LayerOffset(-50)

    /** 压在装饰之上的正文文字。 */
    val Content = LayerOffset(10)

}

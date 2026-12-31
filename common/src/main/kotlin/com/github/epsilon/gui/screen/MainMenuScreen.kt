package com.github.epsilon.gui.screen

import com.github.epsilon.Constants
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.shaders.GlslSandBox
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.Interaction
import com.github.epsilon.gui.lib.LuminUITree
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.gui.lib.asUiScope
import com.github.epsilon.gui.lib.scene.LayerOffset
import com.github.epsilon.gui.lib.scene.UiLayer
import com.github.epsilon.gui.lib.scene.UiScene
import com.github.epsilon.gui.screen.accounts.AccountsScreen
import com.github.epsilon.gui.theme.EpsilonUiTheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.render.animation.Easing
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
        PLANET,
        BLACK_HOLE,
        MINECRAFT,
    }

    private const val MENU_REFERENCE_WIDTH = 1600.0f
    private const val MENU_REFERENCE_HEIGHT = 900.0f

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

        val background = when (ClientSetting.mainMenuBackground) {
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
        backgroundRenderTarget!!.blitToScreen(graphics)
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

        scene.beginFrame()
        drawClassicMenu(LuminRenderSystem.toEpsilonMouseX(mouseX), LuminRenderSystem.toEpsilonMouseY(mouseY))
        scene.endFrame()

        LuminRenderSystem.setActiveTarget(null)
        uiRenderTarget!!.blitToScreen(graphics)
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

    override fun mouseReleased(event: MouseButtonEvent): Boolean =
        scene.input.mouseReleased(LuminRenderSystem.toEpsilonMouseEvent(event))

    override fun removed() {
        scene.resetComposition()

        super.removed()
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
 * 主菜单的层叠语义。
 *
 * 数值本身来自历史 z 序；这里给出名字后，遮挡关系的意图不再依赖读者猜测。
 */
private object MenuZ {

    /** 菜单表面装饰：标题强调条、按钮外壳。 */
    val Surface = LayerOffset(0)

    /** 压在装饰之上的正文文字。 */
    val Content = LayerOffset(10)

}

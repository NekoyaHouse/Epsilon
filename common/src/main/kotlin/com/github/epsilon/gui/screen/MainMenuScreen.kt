package com.github.epsilon.gui.screen

import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.assets.resources.ResourceLocationUtils
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.LuminRenderSystem.LuminRenderTarget
import com.github.epsilon.graphics.render2d.Canvas2D
import com.github.epsilon.graphics.render2d.Renderer2D
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.graphics.shaders.GlslSandBox
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.screen.accounts.AccountsScreen
import com.github.epsilon.kernel.render.ColorUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.FramerateLimitTracker.FramerateThrottleReason
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen
import net.minecraft.client.gui.screens.options.OptionsScreen
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen
import net.minecraft.client.input.InputWithModifiers
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.util.Util
import java.awt.Color
import kotlin.math.roundToInt

object MainMenuScreen : Screen(Component.literal("MainMenuScreen")) {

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

    private val idle = Color(183, 183, 183)
    private val hover = Color(215, 121, 39)
    private val pressed = Color(172, 97, 32)
    private val initial = Color(230, 158, 42)
    private val lineShadow = Color(64, 64, 64, 160)
    private val textShadow = Color(0, 0, 0, 150)
    private val transparent = Color(0, 0, 0, 0)
    private val bottomShade = Color(0, 0, 0, 185)
    private val metrics = TextMetrics()
    private var renderer: Renderer2D? = null
    private var target: LuminRenderTarget? = null
    private var background = Background.PLANET
    private var buttons = emptyList<MenuButton>()
    private var held: MenuButton? = null
    private var heldMouseButton = 0
    private var buttonScale = 1f

    override fun shouldCloseOnEsc() = false
    override fun isPauseScreen() = false
    override fun canInterruptWithAnotherScreen() = true

    override fun added() {
        super.added()
        background = if (ClientSetting.randomMainMenuBackground) Background.entries.random()
        else ClientSetting.mainMenuBackground
    }

    override fun init() {
        held = null
        buttons = listOf(
            MenuButton(InputConstants.KEY_S, Gui.MENU_SINGLEPLAYER) {
                minecraft.gui.setScreen(SelectWorldScreen(this))
            },
            MenuButton(InputConstants.KEY_M, Gui.MENU_MULTIPLAYER) {
                val next =
                    if (minecraft.options.skipMultiplayerWarning) JoinMultiplayerScreen(this) else SafetyScreen(this)
                minecraft.gui.setScreen(next)
            }.apply {
                active = minecraft.allowsMultiplayer()
                if (!active) setTooltip(Tooltip.create(Component.translatable("title.multiplayer.disabled")))
            },
            MenuButton(InputConstants.KEY_A, Gui.MENU_ALT_MANAGER) {
                minecraft.gui.setScreen(AccountsScreen)
            },
            MenuButton(InputConstants.KEY_G, Gui.MENU_GUI) {
                minecraft.gui.setScreen(ClientSetting.getGuiScreen())
            },
            MenuButton(InputConstants.KEY_O, Gui.MENU_OPTIONS) {
                minecraft.gui.setScreen(OptionsScreen(this, minecraft.options))
            },
            MenuButton(InputConstants.KEY_E, Gui.MENU_EXIT) {
                minecraft.reportingContext.draftReportHandled(minecraft, this, minecraft::stop, true)
            }
        )

        val window = minecraft.window
        val w = window.width.toFloat()
        val h = window.height.toFloat()
        val guiScale = window.guiScale
        buttonScale = minOf((2f * w + h) / 5000f + 1.25f, 3f)
        // 小窗口分两行，避免较长的英文标签被压缩到难以辨认。
        val rows = if (w < 600f) 2 else 1
        val columns = (buttons.size + rows - 1) / rows
        val buttonWidth = minOf(w * 0.75f / columns, 300f)
        val buttonHeight = maxOf(30f, 8f + metrics.getHeight(9f * buttonScale))
        val gap = 10f
        val left = (w - columns * buttonWidth - (columns - 1) * gap) / 2f
        val bottomRow = h - ((w + 2f * h) / 25f).coerceIn(buttonHeight + 3f, 150f)
        val top = bottomRow - (rows - 1) * (buttonHeight + gap)
        for ([index, button] in buttons.withIndex()) {
            val x = left + index % columns * (buttonWidth + gap)
            val y = top + index / columns * (buttonHeight + gap)
            button.setRectangle(
                (buttonWidth / guiScale).roundToInt(), (buttonHeight / guiScale).roundToInt(),
                (x / guiScale).roundToInt(), (y / guiScale).roundToInt()
            )
            addRenderableWidget(button)
        }
    }

    override fun extractBackground(graphics: GuiGraphicsExtractor) = Unit

    override fun extractRenderState(graphics: GuiGraphicsExtractor) {
        val window = minecraft.window
        val w = window.width
        val h = window.height
        if (w <= 0 || h <= 0) return

        if (minecraft.gui.screen() === this &&
            minecraft.framerateLimitTracker.throttleReason == FramerateThrottleReason.OUT_OF_LEVEL_MENU
        ) {
            minecraft.gameRenderer.gameRenderState().framerateLimit = ClientSetting.mainMenuFpsLimit
        }
        super.extractRenderState(graphics)
        val buffer = target ?: LuminRenderTarget.create("main-menu", w, h).also { target = it }
        buffer.resize(w, h)
        val backend = renderer ?: Renderer2D().also { renderer = it }
        backend.render(buffer) {
            GlslSandBox.render(
                background.shader,
                LuminRenderSystem.toEpsilonMouseX(graphics.mouseX().toDouble()),
                LuminRenderSystem.toEpsilonMouseY(graphics.mouseY().toDouble())
            )
            setState(0, 0, w, h, 1f / LuminRenderSystem.getGuiScale().toFloat(), 0f, 0f, 1f)
            addRectGradient(0f, h * 0.65f, w.toFloat(), h * 0.35f, transparent, bottomShade, bottomShade, transparent)
            drawTitle(w.toFloat(), h.toFloat())
            val now = Util.getMillis()
            for (button in buttons) button.draw(this, window.guiScale.toFloat(), now)
        }
        buffer.blitToScreen(graphics)
    }

    private fun Canvas2D.drawTitle(w: Float, h: Float) {
        val text = ClientSetting.mainMenuTitle.translatedValue.uppercase()
        val face = StaticFontLoader.JURA_LIGHT
        val left = w / 15f
        val top = minOf(left / 2f, h / 10f)
        val width = metrics.getWidth(text, 128f, face) + 16f * (text.length - 1)
        val scale = minOf(
            ((w * 2f + h) / 6000f + 0.1f).coerceIn(0.5f, 1f),
            (w - 2f * left) / width.coerceAtLeast(1f),
            h * 0.45f / metrics.getHeight(128f, face)
        )
        var x = left
        for (letter in text) {
            val glyph = letter.toString()
            addText(glyph, x + 4f * scale, top + 4f * scale, 128f * scale, textShadow, face)
            addText(glyph, x, top, 128f * scale, Color.WHITE, face)
            x += metrics.getWidth(glyph, 128f * scale, face) + 16f * scale
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if ((!event.isLeftMouse && !event.isRightMouse) || held != null) return false
        val button = buttons.firstOrNull { it.isMouseOver(event.x(), event.y()) } ?: return false
        held = button
        heldMouseButton = event.button()
        setFocused(button)
        return true
    }

    override fun mouseMoved(x: Double, y: Double) {
        if (held?.isMouseOver(x, y) == false) held = null
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        val button = held ?: return false
        if (event.button() != heldMouseButton) return false
        held = null
        if (button.isMouseOver(event.x(), event.y())) button.activate(event)
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (!event.repeat() && !event.hasControlDown() && !event.hasAltDown() &&
            event.modifiers() and InputConstants.MOD_SUPER == 0
        ) {
            val button = buttons.firstOrNull { it.shortcut == event.key() && it.isActive }
            if (button != null) {
                button.activate(event)
                return true
            }
        }
        return super.keyPressed(event)
    }

    override fun removed() {
        held = null
        renderer?.close()
        renderer = null
        target?.close()
        target = null
        super.removed()
    }

    private class MenuButton(val shortcut: Int, val label: TranslateComponent, action: () -> Unit) :
        Button(0, 0, 0, 0, Component.literal(label.getTranslatedName()), { action() }, DEFAULT_NARRATION) {
        private var from = idle
        private var to = idle
        private var changedAt = 0L

        override fun extractContents(graphics: GuiGraphicsExtractor) = Unit

        fun activate(input: InputWithModifiers) {
            playDownSound(minecraft.soundManager)
            onPress(input)
        }

        private fun lineColor(now: Long): Color {
            val next = when {
                !active -> Color.GRAY
                held === this -> pressed
                isHighlighted -> hover
                else -> idle
            }
            val progress = ((now - changedAt) / 300f).coerceIn(0f, 1f)
            val current = if (progress == 1f) to
            else ColorUtils.interpolateColor(from, to, Easing.EASE_OUT_EXPO.function.apply(progress))
            if (next != to) {
                from = current
                to = next
                changedAt = now
            }
            return current
        }

        fun draw(canvas: Canvas2D, scale: Float, now: Long) {
            val left = x * scale
            val top = y * scale
            val length = width * scale
            val thickness = 2f * buttonScale
            canvas.addRect(left + 1f, top + 1f, length + 1f, thickness + 1f, lineShadow)
            canvas.addRect(left, top, length, thickness, lineColor(now))

            val text = label.getTranslatedName()
            if (text.isEmpty()) return
            val size = minOf(9f * buttonScale, length / metrics.getWidth(text, 1f).coerceAtLeast(1f))
            val first = text.substring(0, text.offsetByCodePoints(0, 1))
            val y = top + maxOf(5f, thickness)
            canvas.addText(text, left + 1f, y + 1f, size, textShadow)
            canvas.addText(first, left, y, size, if (active) initial else Color.GRAY)
            canvas.addText(
                text.substring(first.length), left + metrics.getWidth(first, size), y, size,
                if (active) Color.WHITE else idle
            )
        }
    }

}

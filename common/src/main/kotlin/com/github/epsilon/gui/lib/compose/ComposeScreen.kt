package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.render2d.Renderer2D
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.FramerateLimitTracker.FramerateThrottleReason
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.IMEPreeditOverlay
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.PreeditEvent
import net.minecraft.network.chat.Component

/** 每次打开创建一个 Compose 根。Minecraft 只负责转发设备事件与合成 Lumin 纹理。 */
abstract class ComposeScreen(title: String) : Screen(Component.literal(title)) {
    private var scene: ComposeScene? = null
    private var renderer: Renderer2D? = null
    private var target: LuminRenderSystem.LuminRenderTarget? = null
    private var overlayTarget: LuminRenderSystem.LuminRenderTarget? = null
    private var preedit: IMEPreeditOverlay? = null

    @Composable
    internal abstract fun Content(bounds: Bounds)

    protected open val menuFpsLimit: Int get() = ClientSetting.guiFpsLimit

    protected open fun beforeUi(graphics: GuiGraphicsExtractor) {}

    /** 在 Compose 节点绘制前向界面纹理写入自定义背景（如 GLSL Shader 或背景模糊）。 */
    internal open fun renderBackground(target: LuminRenderSystem.LuminRenderTarget, graphics: GuiGraphicsExtractor) {}

    /** Lumin 合成完成后、提交给游戏前处理界面纹理。 */
    internal open fun finishFrame(target: LuminRenderSystem.LuminRenderTarget) {}

    /** The optional overlay is a direct child drawn above native Minecraft content. */
    internal open fun overlay(root: Node): Node? = null
    internal open fun drawNativeContent(graphics: GuiGraphicsExtractor) {}

    override fun extractRenderState(graphics: GuiGraphicsExtractor) {
        if (minecraft.gui.screen() === this && minecraft.framerateLimitTracker.throttleReason == FramerateThrottleReason.OUT_OF_LEVEL_MENU) {
            minecraft.gameRenderer.gameRenderState().framerateLimit = menuFpsLimit
        }
        MD3Theme.syncFromSettings()
        beforeUi(graphics)
        val window = minecraft.window
        val area = Bounds(0f, 0f, LuminRenderSystem.getScaledWidth(), LuminRenderSystem.getScaledHeight())
        val host = scene ?: ComposeScene().also { host ->
            scene = host
            host.viewport = area
            host.setContent {
                CompositionLocalProvider(LocalScene provides host) {
                    ProvideTheme { Content(host.viewport) }
                }
            }
        }
        host.viewport = area
        host.pointer = position(graphics.mouseX().toDouble(), graphics.mouseY().toDouble())
        host.frame(System.nanoTime())
        val buffer = target ?: LuminRenderSystem.LuminRenderTarget.create("compose", window.width, window.height)
            .also { target = it }
        buffer.resize(window.width, window.height)
        buffer.clear()
        renderBackground(buffer, graphics)
        val backend = renderer ?: Renderer2D().also { renderer = it }
        val popup = overlay(host.root)
        backend.render(buffer) {
            for (child in host.root.children) if (child !== popup) child.draw(this, area)
        }
        finishFrame(buffer)
        buffer.blitToScreen(graphics)
        drawNativeContent(graphics)
        if (popup != null) {
            val layer = overlayTarget ?: LuminRenderSystem.LuminRenderTarget.create(
                "compose-overlay",
                window.width,
                window.height
            )
                .also { overlayTarget = it }
            layer.resize(window.width, window.height)
            layer.clear()
            backend.render(layer) { popup.draw(this, area) }
            graphics.nextStratum()
            layer.blitToScreen(graphics)
        }
        val focus = host.focused?.let { it.entrance.map(it.bounds) }
        if (focus != null) {
            val x = LuminRenderSystem.toMinecraftGuiX(focus.x.toDouble()).toInt()
            val y = LuminRenderSystem.toMinecraftGuiY(focus.bottom().toDouble()).toInt()
            preedit?.let { it.updateInputPosition(x, y); graphics.setPreeditOverlay(it) }
        }
    }

    private fun position(x: Double, y: Double) = Offset(
        LuminRenderSystem.toEpsilonMouseX(x).toFloat(), LuminRenderSystem.toEpsilonMouseY(y).toFloat()
    )

    final override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean) =
        scene?.press(position(event.x(), event.y()), event.button()) == true

    final override fun mouseReleased(event: MouseButtonEvent) =
        scene?.release(position(event.x(), event.y()), event.button()) == true

    final override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double) =
        scene?.drag(position(event.x(), event.y()), position(dx, dy), event.button()) == true

    final override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val scroll = scene?.root?.hit(position(x, y)) { it.scroll != null }?.input?.scroll ?: return false
        scroll(scrollY.toFloat())
        return true
    }

    final override fun keyPressed(event: KeyEvent): Boolean =
        scene?.focused?.input?.key?.invoke(event) == true || scene?.shortcuts?.invoke(event) == true || super.keyPressed(
            event
        )

    final override fun charTyped(event: CharacterEvent): Boolean {
        val callback = scene?.focused?.input?.text ?: scene?.typeAhead ?: return false
        callback(event.codepointAsString())
        return true
    }

    final override fun preeditUpdated(event: PreeditEvent?): Boolean {
        preedit = event?.let { IMEPreeditOverlay(it, font, 10) }
        return true
    }

    final override fun isPauseScreen() = false

    override fun removed() {
        scene?.close()
        scene = null
        renderer?.close()
        renderer = null
        target?.close()
        target = null
        overlayTarget?.close()
        overlayTarget = null
        preedit = null
        IMEFocusHelper.forceDeactivate()
        super.removed()
    }
}

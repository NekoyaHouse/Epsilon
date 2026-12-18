package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.schedulers.Render2DScheduler
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.IMEPreeditOverlay
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.*
import net.minecraft.network.chat.Component

/** 每次打开创建一个 Compose 根。Minecraft 只负责转发设备事件与合成 Lumin 纹理。 */
abstract class ComposeScreen(title: String) : Screen(Component.literal(title)) {
    private var scene: ComposeScene? = null
    private var scheduler: Render2DScheduler? = null
    private var target: LuminRenderSystem.LuminRenderTarget? = null
    private var preedit: IMEPreeditOverlay? = null

    @Composable
    internal abstract fun Content(bounds: Bounds)

    protected open fun beforeUi(graphics: GuiGraphicsExtractor) {}

    final override fun extractRenderState(graphics: GuiGraphicsExtractor) {
        beforeUi(graphics)
        val window = minecraft.window
        val area = Bounds(0f, 0f, LuminRenderSystem.getScaledWidth(), LuminRenderSystem.getScaledHeight())
        val host = scene ?: ComposeScene().also { host ->
            scene = host
            host.viewport = area
            host.setContent { CompositionLocalProvider(LocalScene provides host) { Content(host.viewport) } }
        }
        host.viewport = area
        host.pointer = position(graphics.mouseX().toDouble(), graphics.mouseY().toDouble())
        host.frame(System.nanoTime())
        val buffer = target ?: LuminRenderSystem.LuminRenderTarget.create("compose", window.width, window.height)
            .also { target = it }
        buffer.resize(window.width, window.height)
        buffer.clear()
        val renderer = scheduler ?: Render2DScheduler().also { scheduler = it }
        val previous = LuminRenderSystem.getActiveTarget()
        try {
            LuminRenderSystem.setActiveTarget(buffer)
            renderer.beginFrame()
            host.root.draw(renderer, area)
            renderer.flush()
            renderer.endFrame()
        } finally {
            renderer.clear()
            LuminRenderSystem.setActiveTarget(previous)
        }
        graphics.blit(buffer.getIdentifier(), 0, 0, window.guiScaledWidth, window.guiScaledHeight, 0f, 1f, 1f, 0f)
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

    final override fun mouseReleased(event: MouseButtonEvent) = scene?.release(event.button()) == true

    final override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double) =
        scene?.drag(position(event.x(), event.y()), position(dx, dy), event.button()) == true

    final override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val scroll = scene?.root?.hit(position(x, y)) { it.scroll != null }?.input?.scroll ?: return false
        scroll(scrollY.toFloat())
        return true
    }

    final override fun keyPressed(event: KeyEvent): Boolean =
        scene?.focused?.input?.key?.invoke(event) == true || scene?.shortcuts?.invoke(event) == true || super.keyPressed(event)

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
        scheduler?.close()
        scheduler = null
        target?.close()
        target = null
        preedit = null
        IMEFocusHelper.forceDeactivate()
        super.removed()
    }
}

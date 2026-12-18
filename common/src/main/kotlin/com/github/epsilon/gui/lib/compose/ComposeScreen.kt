package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.gui.lib.scene.UiScene
import com.github.epsilon.gui.panel.popup.PanelPopupHost
import com.github.epsilon.gui.theme.EpsilonUiTheme
import net.minecraft.client.gui.components.IMEPreeditOverlay
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.*
import net.minecraft.network.chat.Component

/** Minecraft 事件边界。模态弹窗优先，其次是组合声明的预览、控件和冒泡处理。 */
abstract class ComposeScreen(title: Component, private val imeSize: Int = 10) : Screen(title) {
    protected val scene by lazy { UiScene(EpsilonUiTheme) }
    protected val popupHost = PanelPopupHost { scene.input }
    protected var preeditOverlay: IMEPreeditOverlay? = null
        private set

    protected class Events {
        var mapX: (Double) -> Double = LuminRenderSystem::toEpsilonMouseX
        var mapY: (Double) -> Double = LuminRenderSystem::toEpsilonMouseY
        var scale: () -> Float = { 1f }
        var previewPress: (MouseButtonEvent) -> Boolean = { false }
        var afterPress: (MouseButtonEvent, Boolean) -> Unit = { _, _ -> }
        var afterRelease: () -> Unit = {}
        var previewScroll: () -> Boolean = { false }
        var afterScroll: (Double) -> Unit = {}
        var previewKey: (KeyEvent) -> Boolean = { false }
        var onKey: (KeyEvent) -> Boolean = { false }
        var onText: (CharacterEvent) -> Boolean = { false }
    }

    private val defaults = Events()
    private var events: () -> Events = { defaults }

    @Composable
    protected fun ScreenEvents(configure: Events.() -> Unit) {
        val current = rememberUpdatedState(Events().apply(configure))
        DisposableEffect(this) {
            events = { current.value }
            onDispose { events = { defaults } }
        }
    }

    private fun pointer(event: MouseButtonEvent): MouseButtonEvent {
        val handlers = events()
        return MouseButtonEvent(handlers.mapX(event.x()), handlers.mapY(event.y()), event.buttonInfo())
    }

    final override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mouse = pointer(event)
        if (popupHost.activePopup != null) return popupHost.mouseClicked(mouse, doubleClick)
        val handlers = events()
        if (handlers.previewPress(mouse)) return true
        val handled = scene.input.mouseClicked(mouse, doubleClick)
        handlers.afterPress(mouse, handled)
        return handled
    }

    final override fun mouseReleased(event: MouseButtonEvent): Boolean {
        val mouse = pointer(event)
        if (popupHost.activePopup != null) return popupHost.mouseReleased(mouse)
        return scene.input.mouseReleased(mouse).also { if (it) events().afterRelease() }
    }

    final override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val scale = events().scale()
        val x = LuminRenderSystem.toEpsilonMouseX(dx) / scale
        val y = LuminRenderSystem.toEpsilonMouseY(dy) / scale
        val mouse = pointer(event)
        return if (popupHost.activePopup != null) popupHost.mouseDragged(mouse, x, y)
        else scene.input.mouseDragged(mouse, x, y)
    }

    final override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val handlers = events()
        val mx = handlers.mapX(x)
        val my = handlers.mapY(y)
        if (popupHost.activePopup != null) return popupHost.mouseScrolled(mx, my, scrollX, scrollY)
        if (handlers.previewScroll()) return true
        return scene.input.mouseScrolled(mx, my, scrollX, scrollY).also { if (it) handlers.afterScroll(scrollY) }
    }

    final override fun keyPressed(event: KeyEvent): Boolean {
        if (popupHost.activePopup != null) return popupHost.keyPressed(event)
        val handlers = events()
        return handlers.previewKey(event) || scene.input.keyPressed(event) || handlers.onKey(event) || super.keyPressed(event)
    }

    final override fun charTyped(event: CharacterEvent): Boolean {
        if (popupHost.activePopup != null) return popupHost.charTyped(event)
        return scene.input.charTyped(event) || events().onText(event) || super.charTyped(event)
    }

    final override fun preeditUpdated(event: PreeditEvent?): Boolean {
        if (popupHost.activePopup != null) popupHost.preeditUpdated(event) else scene.input.preeditUpdated(event)
        preeditOverlay = event?.let { IMEPreeditOverlay(it, font, imeSize) }
        return true
    }

    final override fun isPauseScreen() = false

    override fun removed() {
        preeditOverlay = null
        super.removed()
    }
}

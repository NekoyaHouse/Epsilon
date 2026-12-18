package com.github.epsilon.gui.hudeditor

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.elements.HudModule
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.lib.scene.UiLayer
import com.github.epsilon.gui.lib.scene.UiScene
import com.github.epsilon.gui.lib.state.prepareLuminDataSources
import com.github.epsilon.gui.theme.EpsilonUiTheme
import com.github.epsilon.managers.HudElementManager
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.KeyEvent
import java.awt.Color
import kotlin.math.abs

object HudEditorScreen : ComposeScreen("HudEditor") {
    private const val SNAP_DISTANCE = 6f
    private var selectedElement by mutableStateOf<HudModule?>(null)
    private var currentSnap by mutableStateOf(SnapInfo.none())

    // 只有实际 HUD 模块的预览使用原接口，编辑器控件和拖动区域由 Compose 管理。
    private val preview by lazy { UiScene(EpsilonUiTheme) }
    private var target: LuminRenderSystem.LuminRenderTarget? = null
    private var pending = false

    override fun init() = NotificationManager.clearAll()

    override fun beforeUi(graphics: GuiGraphicsExtractor) {
        val window = minecraft.window
        val buffer = target ?: LuminRenderSystem.LuminRenderTarget.create("hud-preview", window.width, window.height)
            .also { target = it }
        buffer.resize(window.width, window.height)
        buffer.clear()
        HudElementManager.getElements().forEach { it.updateLayout() }
        pending = true
        graphics.blit(buffer.getIdentifier(), 0, 0, window.guiScaledWidth, window.guiScaledHeight, 0f, 1f, 1f, 0f)
        val scale = (LuminRenderSystem.getGuiScale() / window.guiScale).toFloat()
        graphics.pose().pushMatrix()
        try {
            graphics.pose().scale(scale, scale)
            HudElementManager.getElements().filter { it.isEnabled }.forEach { it.renderOverlay(graphics, minecraft.deltaTracker) }
        } finally {
            graphics.pose().popMatrix()
        }
    }

    fun renderPendingHudElements() {
        if (!pending || minecraft.gui.screen() !== this) return
        pending = false
        val old = LuminRenderSystem.getActiveTarget()
        try {
            LuminRenderSystem.setActiveTarget(target)
            prepareLuminDataSources()
            preview.beginFrame()
            for (element in HudElementManager.getElements()) if (element.isEnabled) {
                element.renderWithBatch(minecraft.deltaTracker, preview.batch(UiLayer.CONTENT))
            }
            preview.endFrame()
        } finally {
            preview.abortFrame()
            LuminRenderSystem.setActiveTarget(old)
        }
    }

    @Composable
    internal override fun Content(bounds: Bounds) {
        val scene = LocalScene.current
        val elements = HudElementManager.getElements()
        val accent = Accent.current
        DisposableEffect(scene) {
            scene.shortcuts = ::handleEditorKey
            onDispose { scene.shortcuts = null }
        }
        val snap = currentSnap
        Element(bounds, Events(press = { _, _ -> selectedElement = null }), {
            val guide = Color(255, 255, 255, 68)
            addRect(it.width / 2, 0f, 1f, it.height, guide)
            addRect(0f, it.height / 2, it.width, 1f, guide)
            if (!snap.verticalLineX.isNaN()) addRect(snap.verticalLineX, 0f, 1f, it.height, accent)
            if (!snap.horizontalLineY.isNaN()) addRect(0f, snap.horizontalLineY, it.width, 1f, accent)
        })
        for (element in elements) key(element) {
            if (observe { element.isEnabled }) {
                val rect = observe { Bounds(element.x, element.y, element.width, element.height) }
                var grab by remember { mutableStateOf(Offset.Zero) }
                val selected = selectedElement === element
                Element(rect, Events(
                    press = { p, _ ->
                        selectedElement = element
                        grab = p - Offset(rect.x, rect.y)
                    },
                    drag = { p, _ -> moveElementTo(element, p.x - grab.x, p.y - grab.y, true) },
                    release = { currentSnap = SnapInfo.none() }
                ), { addRectOutline(it.x, it.y, it.width, it.height, 1f, if (selected) accent else Color(255, 255, 255, 95)) })
            }
        }
        var offset by remember { mutableStateOf(Offset.Zero) }
        var opened by remember { mutableStateOf(true) }
        val box = ComposeLayout.box(bounds.inset(6f), 180f, bounds.height * 0.75f, Alignment.TopStart)
        val area = box.copy(x = (box.x + offset.x).coerceIn(0f, bounds.width - box.width),
            y = (box.y + offset.y).coerceIn(0f, bounds.height - box.height))
        Window(area, selectedElement?.translatedName ?: "HUD", opened, { opened = !opened }, { offset += it }, {}) {
            Column(it) { modules(elements) }
        }
    }

    override fun removed() {
        pending = false
        preview.resetComposition()
        target?.close()
        target = null
        selectedElement = null
        currentSnap = SnapInfo.none()
        super.removed()
    }

    override fun onClose() = minecraft.gui.setScreen(ClientSetting.getGuiScreen())

    private fun handleEditorKey(event: KeyEvent): Boolean {
        val selected = selectedElement ?: return false

        val step = if (event.hasShiftDown()) 10.0f else 1.0f
        return when (event.key()) {
            InputConstants.KEY_LEFT -> {
                moveElementTo(selected, selected.x - step, selected.y, false)
                true
            }

            InputConstants.KEY_RIGHT -> {
                moveElementTo(selected, selected.x + step, selected.y, false)
                true
            }

            InputConstants.KEY_UP -> {
                moveElementTo(selected, selected.x, selected.y - step, false)
                true
            }

            InputConstants.KEY_DOWN -> {
                moveElementTo(selected, selected.x, selected.y + step, false)
                true
            }

            InputConstants.KEY_DELETE, InputConstants.KEY_BACKSPACE -> {
                selected.isEnabled = false
                selectedElement = null
                true
            }

            else -> false
        }
    }

    private fun moveElementTo(element: HudModule, targetX: Float, targetY: Float, snap: Boolean) {
        val snapInfo = if (snap) {
            computeSnap(element, targetX, targetY)
        } else {
            SnapInfo(targetX, targetY, Float.NaN, Float.NaN)
        }
        currentSnap = snapInfo
        element.moveTo(snapInfo.resolvedX(), snapInfo.resolvedY())
    }

    private fun computeSnap(element: HudModule, targetX: Float, targetY: Float): SnapInfo {
        val screenW = LuminRenderSystem.getScaledWidth()
        val screenH = LuminRenderSystem.getScaledHeight()
        var snappedX = targetX
        var snappedY = targetY
        var verticalGuide = Float.NaN
        var horizontalGuide = Float.NaN

        val leftDelta = abs(targetX)
        val centerDelta = abs(targetX + element.width / 2.0f - screenW / 2.0f)
        val rightDelta = abs(targetX + element.width - screenW)
        var bestX = leftDelta
        var bestXIndex = 0
        if (centerDelta < bestX) {
            bestX = centerDelta
            bestXIndex = 1
        }
        if (rightDelta < bestX) {
            bestX = rightDelta
            bestXIndex = 2
        }
        if (bestX <= SNAP_DISTANCE) {
            if (bestXIndex == 0) {
                snappedX = 0.0f
                verticalGuide = 0.0f
            } else if (bestXIndex == 1) {
                snappedX = screenW / 2.0f - element.width / 2.0f
                verticalGuide = screenW / 2.0f
            } else {
                snappedX = screenW - element.width
                verticalGuide = screenW
            }
        }

        val topDelta = abs(targetY)
        val middleDelta = abs(targetY + element.height / 2.0f - screenH / 2.0f)
        val bottomDelta = abs(targetY + element.height - screenH)
        var bestY = topDelta
        var bestYIndex = 0
        if (middleDelta < bestY) {
            bestY = middleDelta
            bestYIndex = 1
        }
        if (bottomDelta < bestY) {
            bestY = bottomDelta
            bestYIndex = 2
        }
        if (bestY <= SNAP_DISTANCE) {
            if (bestYIndex == 0) {
                snappedY = 0.0f
                horizontalGuide = 0.0f
            } else if (bestYIndex == 1) {
                snappedY = screenH / 2.0f - element.height / 2.0f
                horizontalGuide = screenH / 2.0f
            } else {
                snappedY = screenH - element.height
                horizontalGuide = screenH
            }
        }

        return SnapInfo(snappedX, snappedY, verticalGuide, horizontalGuide)
    }

    private data class SnapInfo(
        val x: Float, val y: Float, val verticalLineX: Float, val horizontalLineY: Float,
    ) {

        fun hasAny(): Boolean {
            return !verticalLineX.isNaN() || !horizontalLineY.isNaN()
        }

        fun resolvedX(): Float {
            return if (x.isNaN()) 0.0f else x
        }

        fun resolvedY(): Float {
            return if (y.isNaN()) 0.0f else y
        }

        companion object {

            fun none(): SnapInfo {
                return SnapInfo(Float.NaN, Float.NaN, Float.NaN, Float.NaN)
            }

        }
    }

}

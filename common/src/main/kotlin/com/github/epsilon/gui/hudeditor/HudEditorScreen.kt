package com.github.epsilon.gui.hudeditor

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.github.epsilon.elements.HudModule
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.gui.dropdown.*
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.lib.scene.UiLayer
import com.github.epsilon.gui.lib.scene.UiScene
import com.github.epsilon.gui.lib.state.prepareLuminDataSources
import com.github.epsilon.gui.theme.EpsilonUiTheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.HudElementManager
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.KeyEvent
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
            HudElementManager.getElements().filter { it.isEnabled }
                .forEach { it.renderOverlay(graphics, minecraft.deltaTracker) }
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
        SettingPopupHost(bounds) { WorkspaceContent(bounds) }
    }

    @Composable
    private fun WorkspaceContent(bounds: Bounds) {
        val scene = LocalScene.current
        val elements = HudElementManager.getElements()
        val accent = MD3Theme.PRIMARY
        val panel = remember { DropdownPanel("hud") }
        val reaction = remember { CompanionState() }
        val rows = Rows(spacing = 0f, itemHeight = DropdownTheme.MODULE_HEIGHT)
        val progress = expansion(panel.isOpened, DropdownTheme.ANIM_OPEN)
        val intro = motion(1f, 120L, easing = Easing.EASE_OUT_SINE)
        if (progress > 0f) rows.DropdownModules(panel, elements, reaction)
        val workspace = bounds.inset(minOf(DropdownTheme.PANEL_MARGIN_X, bounds.height * 0.045f))
        val limit = minOf(bounds.height * 0.72f, 350f)
        val slot = workspace.box(
            Modifier.size(DropdownTheme.PANEL_WIDTH.dp, rows.dropdownHeight(panel, limit, progress).dp)
        )
        val placed = panel.position?.let { slot.at(it, workspace) } ?: slot
        val area = placed.copy(y = placed.y - (1f - intro) * 10f, height = placed.height * intro)
        DisposableEffect(scene) {
            scene.shortcuts = ::handleEditorKey
            onDispose { scene.shortcuts = null }
        }
        val snap = currentSnap
        Control(
            modifier = Modifier.fillMaxSize(),
            events = Events(press = { _, _ -> selectedElement = null }),
            paint = {
                fill(it, DropdownTheme.scrim(), 0f)
                val guide = MD3Theme.withAlpha(MD3Theme.OUTLINE, 60)
                addRect(it.width / 2, 0f, 1f, it.height, guide)
                addRect(0f, it.height / 2, it.width, 1f, guide)
                if (!snap.verticalLineX.isNaN()) addRect(snap.verticalLineX, 0f, 1f, it.height, accent)
                if (!snap.horizontalLineY.isNaN()) addRect(0f, snap.horizontalLineY, it.width, 1f, accent)
            }
        )
        for (element in elements) key(element) {
            if (observe { element.isEnabled }) {
                val rect = observe { Bounds(element.x, element.y, element.width, element.height) }
                var grab by remember { mutableStateOf(Offset.Zero) }
                val selected = selectedElement === element
                val frame = rect.inset(-3f)
                val hover = scene.pointer in frame && scene.pointer !in area
                val color = if (selected) accent else MD3Theme.withAlpha(MD3Theme.OUTLINE, if (hover) 220 else 140)
                val anchor = observe {
                    Offset(
                        HudLayoutHelper.getAnchorPointX(element.horizontalAnchor, rect.x, rect.width),
                        HudLayoutHelper.getAnchorPointY(element.verticalAnchor, rect.y, rect.height)
                    )
                }
                Control(
                    modifier = Modifier
                        .offset(frame.x.dp, frame.y.dp)
                        .size(frame.width.dp, frame.height.dp),
                    events = Events(
                        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
                        press = { p, _ ->
                            selectedElement = element
                            grab = p - Offset(rect.x, rect.y)
                        },
                        drag = { p, _ -> moveElementTo(element, p.x - grab.x, p.y - grab.y, true) },
                        release = { currentSnap = SnapInfo.none() }
                    ),
                    paint = {
                        if (selected || hover) fill(it, MD3Theme.withAlpha(color, if (selected) 28 else 16), 3f)
                        addOutline(it.x, it.y, it.width, it.height, 3f, 1f, color)
                        if (selected || hover) {
                            val dot = 2f
                            fill(Bounds(anchor.x - dot, anchor.y - dot, 2 * dot, 2 * dot), color, dot)
                        }
                    }
                )
                if (selected || hover) {
                    val name = observe { element.translatedName }
                    val size = 6.5f
                    val tag = bounds.box(Modifier.size((textMetrics.getWidth(name, size) + 10f).dp, 14.dp))
                    val y = if (frame.y >= tag.height) frame.y - tag.height else frame.bottom()
                    val label = tag.at(Offset(frame.x, y), bounds)
                    Canvas(
                        modifier = Modifier
                            .offset(label.x.dp, label.y.dp)
                            .size(label.width.dp, label.height.dp),
                        paint = {
                            fill(it, MD3Theme.SURFACE_CONTAINER_HIGH, 4f)
                            caption(it, name, size, MD3Theme.TEXT_PRIMARY)
                        }
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .offset(area.x.dp, area.y.dp)
                .size(area.width.dp, area.height.dp)
        ) {
            DropdownCard(
                modifier = Modifier.fillMaxSize(),
                panel = panel,
                rows = rows,
                query = "",
                events = panel.headerEvents(area, workspace, reaction),
                openProgress = progress
            )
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

package com.github.epsilon.gui.panel.view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.graphics.text.IconChars
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.gui.lib.*
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.lib.render.UiContentBuffer
import com.github.epsilon.gui.lib.render.UiRenderBatch
import com.github.epsilon.gui.lib.state.LuminAnimatable as Animation
import com.github.epsilon.gui.lib.state.LuminView
import com.github.epsilon.gui.panel.PanelState
import com.github.epsilon.gui.panel.adapter.SettingListController
import com.github.epsilon.gui.panel.component.SettingRow
import com.github.epsilon.gui.panel.popup.PanelPopupHost
import com.github.epsilon.gui.panel.utils.ScrollBarDragState
import com.github.epsilon.gui.panel.utils.ScrollBarUtils
import com.github.epsilon.gui.theme.EpsilonUiTheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.Setting
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import java.util.*
import kotlin.math.abs
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent

class ModuleDetailPanel(
    protected val state: PanelState,
    popupHost: PanelPopupHost,
) : AutoCloseable {

    private val settingListController = SettingListController(popupHost)
    private val contentBuffer = UiContentBuffer(EpsilonUiTheme)
    private var bounds: UiRect? = null
    private var guiHeight = 0
    private var headerBounds: UiRect? = null
    private val hoverAnimations = HashMap<Setting<*>, Animation>()
    private val scrollBarDrag = ScrollBarDragState()
    private var scrollVelocity = 0.0f
    private val bindModeAnimation = Animation(Easing.EASE_OUT_CUBIC, 180L)
    private val bindModeHoverAnimation = Animation(Easing.EASE_OUT_CUBIC, 120L)
    private val keybindHoverAnimation = Animation(Easing.EASE_OUT_CUBIC, 120L)
    private val keybindFocusAnimation = Animation(Easing.EASE_OUT_CUBIC, 150L)
    private val hiddenAnimation = Animation(Easing.EASE_OUT_CUBIC, 180L)
    private val hiddenHoverAnimation = Animation(Easing.EASE_OUT_CUBIC, 120L)
    private val favoriteAnimation = Animation(Easing.EASE_OUT_CUBIC, 180L)
    private val favoriteHoverAnimation = Animation(Easing.EASE_OUT_CUBIC, 120L)

    init {
        this.bindModeAnimation.startValue = 0.0f
        this.bindModeHoverAnimation.startValue = 0.0f
        this.keybindHoverAnimation.startValue = 0.0f
        this.keybindFocusAnimation.startValue = 0.0f
        this.hiddenAnimation.startValue = 0.0f
        this.hiddenHoverAnimation.startValue = 0.0f
        this.favoriteAnimation.startValue = 0.0f
        this.favoriteHoverAnimation.startValue = 0.0f
    }

    private val luminView = LuminView()

    fun render(
        guiGraphics: GuiGraphicsExtractor, renderBatch: UiRenderBatch, bounds: UiRect,
        mouseX: Int, mouseY: Int, partialTick: Float,
    ) {
        luminView.render(mouseX, mouseY) {
            renderContent(
                guiGraphics,
                renderBatch,
                bounds,
                mouseX,
                mouseY,
                partialTick
            )
        }
    }

    private fun renderContent(
        guiGraphics: GuiGraphicsExtractor, renderBatch: UiRenderBatch, bounds: UiRect,
        mouseX: Int, mouseY: Int, partialTick: Float,
    ) {
        this.bounds = bounds
        this.guiHeight = guiGraphics.guiHeight()

        if (abs(scrollVelocity) > 0.01f) {
            state.scrollDetail((scrollVelocity * partialTick).toDouble())
            scrollVelocity *= 0.86f
            if (abs(scrollVelocity) < 0.3f) {
                scrollVelocity = 0.0f
            }

        }

        val popupConsumesHover = settingListController.isPopupHovered(mouseX, mouseY)
        val effectiveMouseX = if (popupConsumesHover) Int.MIN_VALUE else mouseX
        val effectiveMouseY = if (popupConsumesHover) Int.MIN_VALUE else mouseY

        val module = state.getSelectedModule()
        val detailTitle = module?.translatedName ?: EpsilonTranslations.Gui.NO_MODULE.getTranslatedName()
        renderBatch.ComposeScene(bounds, key = this to "pass-1") {
            InputRegion(
                key = this@ModuleDetailPanel to "input",
                onPress = ::mouseClicked,
                onDrag = ::mouseDragged,
                onRelease = ::mouseReleased,
                onScroll = ::mouseScrolled,
                onCancel = { scrollBarDrag.reset() })

            val titleFontSize = 8.3f
            val titleHeight = metrics.textHeight(titleFontSize)
            val titleY = 10.0f + (MD3Theme.CONTROL_HEIGHT - titleHeight) / 2.0f
            Text(detailTitle, MD3Theme.PANEL_TITLE_INSET, titleY, titleFontSize, MD3Theme.TEXT_PRIMARY)
        }

        if (module == null) {
            return
        }

        headerBounds = UiRect(
            bounds.x + MD3Theme.PANEL_VIEWPORT_INSET, bounds.y + 34.0f,
            bounds.width - MD3Theme.PANEL_VIEWPORT_INSET * 2.0f, 36.0f
        )
        val header = headerBounds!!
        renderBatch.ComposeScene(bounds, key = this to "pass-2") {
            val localHeader = header.relativeTo(bounds)
            Positioned(localHeader.x, localHeader.y, localHeader.width, localHeader.height) {
                RoundRect(
                    0.0f, 0.0f, header.width, header.height, MD3Theme.CARD_RADIUS.toFloat(),
                    MD3Theme.SURFACE_CONTAINER
                )
            }
            buildKeybindControl(module, mouseX, mouseY)
            buildBindModeControl(module, mouseX, mouseY)
            buildHiddenControl(module, mouseX, mouseY)
            buildFavoriteControl(module, effectiveMouseX, effectiveMouseY)
        }

        val viewport = getViewport()
        val settings = module.settings.filter { setting -> setting.isVisible }
        val settingOwnerKey = getSettingOwnerKey(module)
        val contentHeight = settingListController.getContentHeight(settingOwnerKey, settings)
        state.setMaxDetailScroll(contentHeight - viewport.height)
        val maxDetailScroll = maxOf(0.0f, contentHeight - viewport.height)
        val hasScrollBar = maxDetailScroll > 0
        val rowWidth = if (hasScrollBar) viewport.width - ScrollBarUtils.TOTAL_WIDTH else viewport.width

        contentBuffer.clear()

        renderBatch.ComposeScene(bounds, key = this to "pass-3") {
            val localViewport = viewport.relativeTo(bounds)
            Viewport(
                contentBuffer, localViewport, state.getDetailScroll(), maxDetailScroll, contentHeight,
                effectiveMouseX, effectiveMouseY
            ) {
                settingListController.layoutRows(
                    settingOwnerKey, settings, viewport, state.getDetailScroll(), rowWidth,
                    this, effectiveMouseX, effectiveMouseY
                ) { setting, row, rowBounds ->
                    key(setting) {
                        val hoverAnimation =
                            hoverAnimations.getOrPut(setting) { Animation(Easing.EASE_OUT_CUBIC, 120L) }
                        hoverAnimation.run(
                            if (rowBounds.contains(
                                    effectiveMouseX.toDouble(),
                                    effectiveMouseY.toDouble()
                                )
                            ) 1.0f else 0.0f
                        )

                        SettingRow(row, rowBounds, hoverAnimation.value, effectiveMouseX, effectiveMouseY)
                    }

                }

            }
        }

    }

    fun mouseClicked(event: MouseButtonEvent, isDoubleClick: Boolean): Boolean {
        val currentBounds = bounds ?: return false
        scrollVelocity = 0.0f
        val module = state.getSelectedModule()
        if (module == null || headerBounds == null) {
            return false
        }

        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        // Scrollbar drag
        val viewport = getViewport()
        val maxScroll = state.getMaxDetailScroll()
        if (scrollBarDrag.mouseClicked(event.x(), event.y(), viewport, state.getDetailScroll(), maxScroll)) {
            val newScroll = scrollBarDrag.mouseDragged(event.y(), viewport, maxScroll)
            if (newScroll >= 0) {
                state.setDetailScroll(newScroll)
            }

            return true
        }

        return false
    }

    fun mouseReleased(event: MouseButtonEvent): Boolean {
        return scrollBarDrag.mouseReleased()
    }

    fun mouseDragged(event: MouseButtonEvent, mouseX: Double, mouseY: Double): Boolean {
        if (scrollBarDrag.isDragging()) {
            val viewport = getViewport()
            val newScroll = scrollBarDrag.mouseDragged(event.y(), viewport, state.getMaxDetailScroll())
            if (newScroll >= 0) {
                state.setDetailScroll(newScroll)
            }

            return true
        }
        return false
    }

    fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val viewport = getViewport()
        if (bounds != null && viewport.contains(mouseX, mouseY)) {
            scrollVelocity -= scrollY.toFloat() * 24f

            return true
        }
        return false
    }

    fun keyPressed(event: KeyEvent): Boolean {
        val module = state.getSelectedModule()
        if (module != null && state.getListeningKeyBindModule() === module) {
            if (event.key() == InputConstants.KEY_ESCAPE) {
                state.setListeningKeyBindModule(null)

                return true
            }
            if (event.key() == InputConstants.KEY_BACKSPACE || event.key() == InputConstants.KEY_DELETE) {
                module.keyBind = -1
                state.setListeningKeyBindModule(null)

                return true
            }
            module.keyBind = event.key()
            state.setListeningKeyBindModule(null)

            return true
        }
        return false
    }

    fun charTyped(event: CharacterEvent): Boolean {
        return false
    }

    private fun getViewport(): UiRect {
        val currentBounds = bounds
        if (currentBounds == null) {
            return UiRect(0.0f, 0.0f, 0.0f, 0.0f)
        }
        val header = headerBounds ?: return UiRect(
            currentBounds.x, currentBounds.y, currentBounds.width, currentBounds.height
        )
        return UiRect(
            currentBounds.x + MD3Theme.PANEL_VIEWPORT_INSET, header.bottom() + 6.0f,
            currentBounds.width - MD3Theme.PANEL_VIEWPORT_INSET * 2.0f,
            currentBounds.bottom() - header.bottom() - 10.0f
        )
    }

    private fun getBindModeBounds(): UiRect {
        return UiRect(
            getHeaderControlGroupLeftX() + getKeybindControlSize() + getHeaderControlGap(),
            getHeaderControlsY(), getBindModeControlWidth(), getHeaderControlHeight()
        )
    }

    private fun getKeybindBounds(): UiRect {
        return UiRect(
            getHeaderControlGroupLeftX(), getHeaderControlsY(),
            getKeybindControlSize(), getKeybindControlSize()
        )
    }

    private fun getHeaderControlGroupLeftX(): Float {
        return headerBounds!!.x + getHeaderContentInset()
    }

    private fun getHeaderControlGroupRightX(): Float {
        return headerBounds!!.right() - getHeaderContentInset() - getHeaderControlGroupWidth()
    }

    private fun getHeaderControlGroupWidth(): Float {
        return getKeybindControlSize() + getHeaderControlGap() + getBindModeControlWidth() +
                getHeaderControlGap() + getHiddenControlWidth()
    }

    private fun getHeaderContentInset(): Float {
        return MD3Theme.PANEL_TITLE_INSET + 2.0f
    }

    private fun getHeaderContentInsetX(): Float {
        return headerBounds!!.x + getHeaderContentInset()
    }

    private fun getHeaderControlHeight(): Float {
        return MD3Theme.CONTROL_HEIGHT
    }

    private fun getKeybindControlSize(): Float {
        return getHeaderControlHeight()
    }

    private fun getBindModeControlWidth(): Float {
        return 72.0f
    }

    private fun getHiddenControlWidth(): Float {
        return 72.0f
    }

    private fun getHiddenBounds(): UiRect {
        return UiRect(
            getHeaderControlGroupRightX() + getKeybindControlSize() + getHeaderControlGap() +
                    getBindModeControlWidth() + getHeaderControlGap(),
            getHeaderControlsY(), getHiddenControlWidth(), getHeaderControlHeight()
        )
    }

    private fun getHeaderControlGap(): Float {
        return 6.0f
    }

    private fun getHeaderControlRadius(): Float {
        return MD3Theme.CONTROL_RADIUS
    }

    private fun getKeybindControlRadius(): Float {
        return 8.0f
    }

    private fun getFavoriteBounds(): UiRect {
        val currentBounds = bounds!!
        val size = getHeaderControlHeight()
        return UiRect(
            currentBounds.right() - MD3Theme.PANEL_TITLE_INSET - size,
            currentBounds.y + 10.0f,
            size,
            size
        )
    }

    private fun getHeaderControlsY(): Float {
        return headerBounds!!.y + (headerBounds!!.height - getHeaderControlHeight()) / 2.0f
    }

    @Composable
    private fun ComposeScope.buildBindModeControl(module: Module, mouseX: Int, mouseY: Int) {
        val bindModeBounds = getBindModeBounds()
        Interaction(module to "buildBindModeControl", bindModeBounds.relativeTo(origin)) {
            onClick {
                module.bindMode =
                    if (it.x < bindModeBounds.centerX()) Module.BindMode.Toggle else Module.BindMode.Hold; true
            }
        }
        val localBounds = bindModeBounds.relativeTo(origin)
        val bindProgress = animate(bindModeAnimation, module.bindMode == Module.BindMode.Hold)
        val hoverProgress =
            animate(bindModeHoverAnimation, bindModeBounds.contains(mouseX.toDouble(), mouseY.toDouble()))
        Positioned(localBounds.x, localBounds.y, localBounds.width, localBounds.height) {
            Segmented(
                UiRect(0.0f, 0.0f, localBounds.width, localBounds.height),
                EpsilonTranslations.Keybind.TOGGLE.getTranslatedName(),
                EpsilonTranslations.Keybind.HOLD.getTranslatedName(),
                bindProgress, hoverProgress
            )
        }
    }

    @Composable
    private fun ComposeScope.buildKeybindControl(module: Module, mouseX: Int, mouseY: Int) {
        val keybindBounds = getKeybindBounds()
        InputRegion(
            module to "bind", keybindBounds.relativeTo(origin),
            onPreviewPress = { event, _ ->
                if (state.getListeningKeyBindModule() === module) {
                    module.keyBind = KeybindUtils.encodeMouseButton(event.button()); state.setListeningKeyBindModule(
                        null
                    ); true
                } else false
            },
            onPress = { event, _ ->
                if (state.getListeningKeyBindModule() === module) {
                    module.keyBind = KeybindUtils.encodeMouseButton(event.button()); state.setListeningKeyBindModule(
                        null
                    ); true
                } else if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                    state.setListeningKeyBindModule(module); true
                } else false
            }, onKey = ::keyPressed, onBlur = { state.setListeningKeyBindModule(null) })
        val localBounds = keybindBounds.relativeTo(origin)
        val listening = state.getListeningKeyBindModule() === module
        val hoverProgress =
            animate(keybindHoverAnimation, keybindBounds.contains(mouseX.toDouble(), mouseY.toDouble()))
        val focusProgress = animate(keybindFocusAnimation, listening)
        val radius = getKeybindControlRadius()
        Positioned(localBounds.x, localBounds.y, localBounds.width, localBounds.height) {
            val haloInset = 1.5f * focusProgress
            if (haloInset > 0.01f) {
                RoundRect(
                    -haloInset,
                    -haloInset,
                    keybindBounds.width + haloInset * 2.0f,
                    keybindBounds.height + haloInset * 2.0f,
                    radius + haloInset,
                    MD3Theme.withAlpha(MD3Theme.PRIMARY, (28 * focusProgress).toInt())
                )
            }

            val background: Color =
                MD3Theme.lerp(MD3Theme.SECONDARY_CONTAINER, MD3Theme.PRIMARY_CONTAINER, focusProgress)
            val foreground: Color =
                MD3Theme.lerp(MD3Theme.ON_SECONDARY_CONTAINER, MD3Theme.ON_PRIMARY_CONTAINER, focusProgress)
            RoundRect(0.0f, 0.0f, keybindBounds.width, keybindBounds.height, radius, background)
            if (hoverProgress > 0.01f) {
                RoundRect(
                    0.0f, 0.0f, keybindBounds.width, keybindBounds.height, radius,
                    MD3Theme.stateLayer(foreground, hoverProgress, if (listening) 18 else 12)
                )
            }

            val label = if (listening) "..." else formatCompactKeybind(module.keyBind)
            val fontSize = if (label.length >= 3) 4.5f else 5.3f
            val textWidth = metrics.textWidth(label, fontSize)
            val textHeight = metrics.textHeight(fontSize)
            val textX = (keybindBounds.width - textWidth) / 2.0f
            val textY = (keybindBounds.height - textHeight) / 2.0f
            Text(label, textX, textY, fontSize, foreground)
        }
    }

    @Composable
    private fun ComposeScope.buildFavoriteControl(module: Module, mouseX: Int, mouseY: Int) {
        val favoriteBounds = getFavoriteBounds()
        Interaction(module to "favorite", favoriteBounds.relativeTo(origin)) {
            onClick {
                module.isFavorite = !module.isFavorite
                SoundManager.playInUi(if (module.isFavorite) SoundKey.SETTINGS_OPEN else SoundKey.SETTINGS_CLOSE)
                true
            }
        }
        val localBounds = favoriteBounds.relativeTo(origin)
        val favoriteProgress = animate(favoriteAnimation, module.isFavorite)
        val hoverProgress =
            animate(favoriteHoverAnimation, favoriteBounds.contains(mouseX.toDouble(), mouseY.toDouble()))
        val radius = getKeybindControlRadius()
        Positioned(localBounds.x, localBounds.y, localBounds.width, localBounds.height) {
            val background: Color = MD3Theme.lerp(
                MD3Theme.SURFACE_CONTAINER_HIGH,
                MD3Theme.TERTIARY_CONTAINER,
                favoriteProgress
            )
            val foreground: Color = MD3Theme.lerp(
                MD3Theme.TEXT_MUTED,
                MD3Theme.ON_TERTIARY_CONTAINER,
                favoriteProgress
            )
            RoundRect(0.0f, 0.0f, localBounds.width, localBounds.height, radius, background)
            if (hoverProgress > 0.01f) {
                RoundRect(
                    0.0f, 0.0f, localBounds.width, localBounds.height, radius,
                    MD3Theme.stateLayer(foreground, hoverProgress, if (module.isFavorite) 22 else 16)
                )
            }
            val icon = IconChars.STAR
            val iconScale = 9.0f + hoverProgress * 0.4f
            val iconW = metrics.textWidth(icon, iconScale, StaticFontLoader.ICONS)
            val iconH = metrics.textHeight(iconScale, StaticFontLoader.ICONS)
            Text(
                icon,
                (localBounds.width - iconW) * 0.5f,
                (localBounds.height - iconH) * 0.5f,
                iconScale,
                foreground,
                StaticFontLoader.ICONS
            )
        }
    }

    @Composable
    private fun ComposeScope.buildHiddenControl(module: Module, mouseX: Int, mouseY: Int) {
        val hiddenBounds = getHiddenBounds()
        Interaction(module to "buildHiddenControl", hiddenBounds.relativeTo(origin)) {
            onClick {
                module.isHidden = it.x >= hiddenBounds.centerX(); true
            }
        }
        val localBounds = hiddenBounds.relativeTo(origin)
        val hiddenProgress = animate(hiddenAnimation, module.isHidden)
        val hoverProgress =
            animate(hiddenHoverAnimation, hiddenBounds.contains(mouseX.toDouble(), mouseY.toDouble()))
        Positioned(localBounds.x, localBounds.y, localBounds.width, localBounds.height) {
            Segmented(
                UiRect(0.0f, 0.0f, localBounds.width, localBounds.height),
                EpsilonTranslations.Module.VISIBLE.getTranslatedName(),
                EpsilonTranslations.Module.HIDDEN.getTranslatedName(),
                hiddenProgress, hoverProgress
            )
        }
    }

    private fun formatCompactKeybind(keyCode: Int): String {
        if (keyCode == KeybindUtils.NONE) {
            return EpsilonTranslations.Keybind.NONE.getTranslatedName()
        }
        if (KeybindUtils.isMouseButton(keyCode)) {
            return "M" + (KeybindUtils.decodeMouseButton(keyCode) + 1)
        }
        val label = formatKeybind(keyCode).trim()
        if (label.isEmpty()) {
            return "?"
        }

        val parts = label.split("[^A-Za-z0-9]+".toRegex())
        val initials = StringBuilder()
        for (part in parts) {
            if (part.isNotEmpty() && Character.isLetterOrDigit(part[0])) {
                initials.append(Character.toUpperCase(part[0]))
            }
            if (initials.length == 3) {
                break
            }
        }
        if (initials.length >= 2) {
            return initials.toString()
        }

        val compact = label.replace("[^A-Za-z0-9]".toRegex(), "").uppercase(Locale.ROOT)
        if (compact.isNotEmpty()) {
            return if (compact.length > 3) compact.substring(0, 3) else compact
        }
        // Symbol-only keys (e.g. ";", "[", "/"): fall back to the raw label so we never show "?".
        return if (label.length > 3) label.substring(0, 3) else label
    }

    private fun formatKeybind(keyCode: Int): String {
        return KeybindUtils.format(keyCode)
    }

    fun flushContent() {
        contentBuffer.flush()
    }

    fun resetTransientState() {
        scrollBarDrag.reset()
        scrollVelocity = 0.0f
        settingListController.resetTransientState()
        if (state.getListeningKeyBindModule() != null) {
            state.setListeningKeyBindModule(null)
        }

    }

    private fun getSettingOwnerKey(module: Module): String {
        return "panel-module:" + module.name.lowercase(Locale.ROOT).replace("[^a-z0-9]+".toRegex(), "_")
    }

    override fun close() {
        luminView.close()

        settingListController.close()
        contentBuffer.close()

    }

}

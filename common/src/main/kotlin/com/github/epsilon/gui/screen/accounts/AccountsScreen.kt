package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.LuminRenderSystem.LuminRenderTarget
import com.github.epsilon.graphics.renderers.TextRenderer
import com.github.epsilon.gui.lib.LuminUITree
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.gui.lib.scene.UiLayer
import com.github.epsilon.gui.lib.scene.UiScene
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.gui.screen.MainMenuScreen
import com.github.epsilon.gui.theme.EpsilonUiTheme
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.managers.AccountManager
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.IMEPreeditOverlay
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.PreeditEvent
import net.minecraft.network.chat.Component

object AccountsScreen : Screen(Component.empty()) {
    private val scene = UiScene(EpsilonUiTheme)
    private val textRenderer = TextRenderer.create()
    private val controller = AccountController { preeditOverlay = null }
    private var preeditOverlay: IMEPreeditOverlay? = null
    private var preview = AccountPreview()
    private var renderTarget: LuminRenderTarget? = null
    private var dialogTarget: LuminRenderTarget? = null

    override fun getTitle(): Component = Component.literal(Gui.ACCOUNTS_TITLE.getTranslatedName())

    override fun isPauseScreen() = false

    override fun init() {
        super.init()
        AccountManager.getAccounts().forEach { it.cache.loadHead() }
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor) {
        val mouseX = graphics.mouseX()
        val mouseY = graphics.mouseY()
        MD3Theme.syncFromSettings()
        controller.refresh()
        val screen = UiRect(0f, 0f, LuminRenderSystem.getScaledWidth(), LuminRenderSystem.getScaledHeight())
        val layout = AccountLayout(screen.width, screen.height)
        val mx = LuminRenderSystem.toEpsilonMouseX(mouseX.toDouble())
        val my = LuminRenderSystem.toEpsilonMouseY(mouseY.toDouble())
        val dialog = controller.dialog
        val window = minecraft.window
        val target = renderTarget ?: LuminRenderTarget.create("accounts-screen", window.width, window.height)
            .also { renderTarget = it }
        val overlay = dialog?.let {
            dialogTarget ?: LuminRenderTarget.create("accounts-dialog", window.width, window.height)
                .also { dialogTarget = it }
        }

        val previous = LuminRenderSystem.getActiveTarget()
        try {
            scene.beginFrame()
            target.bindCleared()
            val panel = scene.LuminUITree(screen, "accounts", immediate = true) { scope ->
                AccountView(scope, layout, textRenderer, mx, my, dialog == null).drawPanel(controller, ::onClose)
            }
            scene.submit(UiLayer.CONTENT, panel)
            if (overlay != null) {
                scene.flushAndClear()
                overlay.bindCleared()
                val popup =
                    scene.LuminUITree(screen, "accounts-dialog", UiLayer.POPUP.baseLayer(), immediate = true) { scope ->
                        scope.rect(0f, 0f, screen.width, screen.height, MD3Theme.withAlpha(MD3Theme.SHADOW, 155))
                        AccountView(scope, layout, textRenderer, mx, my, true).drawDialog(dialog, controller)
                    }
                scene.submit(UiLayer.POPUP, popup)
            }
            scene.endFrame()
        } catch (failure: Throwable) {
            scene.abortFrame()
            throw failure
        } finally {
            LuminRenderSystem.setActiveTarget(previous)
        }

        graphics.blit(target.getIdentifier(), 0, 0, window.guiScaledWidth, window.guiScaledHeight, 0f, 1f, 1f, 0f)
        controller.list.selected?.let { preview.draw(graphics, it, layout.model) }
        if (overlay != null) {
            graphics.nextStratum()
            graphics.blit(overlay.getIdentifier(), 0, 0, window.guiScaledWidth, window.guiScaledHeight, 0f, 1f, 1f, 0f)
        }
        preeditOverlay?.let {
            it.updateInputPosition(IMEFocusHelper.activeCursorX.toInt(), IMEFocusHelper.activeCursorY.toInt())
            graphics.setPreeditOverlay(it)
        }
    }

    private fun LuminRenderTarget.bindCleared() {
        resize(minecraft.window.width, minecraft.window.height)
        clear()
        LuminRenderSystem.setActiveTarget(this)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        return scene.input.mouseClicked(LuminRenderSystem.toEpsilonMouseEvent(event), doubleClick)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        return scene.input.mouseScrolled(
            LuminRenderSystem.toEpsilonMouseX(mouseX),
            LuminRenderSystem.toEpsilonMouseY(mouseY),
            scrollX,
            scrollY
        )
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val dialog = controller.dialog
        val enter = event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER
        if (dialog != null) {
            when {
                event.isEscape -> controller.dismiss()
                enter -> controller.confirm()
                dialog is AccountDialog.Form -> scene.input.keyPressed(event)
            }
            return true
        }

        controller.refresh()
        val list = controller.list
        val account = list.selected
        when {
            event.isEscape -> {
                if (controller.search.isEmpty()) onClose() else controller.search.clear()
            }

            account != null && event.key() == InputConstants.KEY_UP -> list.move(-1)
            account != null && event.key() == InputConstants.KEY_DOWN -> list.move(1)
            account != null && enter -> controller.login(account)
            account != null && event.key() == InputConstants.KEY_DELETE && !controller.search.isFocused() ->
                controller.requestRemoval(account)

            else -> return scene.input.keyPressed(event) || super.keyPressed(event)
        }
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val dialog = controller.dialog
        if (dialog != null) return dialog is AccountDialog.Form && scene.input.charTyped(event)
        if (scene.input.requestFocus(controller.search)) controller.search.focus()
        return scene.input.charTyped(event)
    }

    override fun preeditUpdated(event: PreeditEvent?): Boolean {
        scene.input.preeditUpdated(event)

        this.preeditOverlay = if (event != null) IMEPreeditOverlay(event, this.font, 10) else null
        return true
    }

    override fun onClose() {
        minecraft.gui.setScreen(MainMenuScreen)
    }

    override fun removed() {
        scene.resetComposition()
        controller.dismiss()
        IMEFocusHelper.forceDeactivate()
        renderTarget?.close()
        renderTarget = null
        dialogTarget?.close()
        dialogTarget = null
        preview = AccountPreview()
        super.removed()
    }
}

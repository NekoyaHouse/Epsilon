package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.accounts.Account
import com.github.epsilon.assets.i18n.EpsilonTranslations.Gui
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.gui.lib.compose.*
import com.github.epsilon.gui.screen.MainMenuScreen
import com.github.epsilon.gui.theme.MD3Theme
import com.github.epsilon.managers.AccountManager
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.User
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component

object AccountsScreen : ComposeScreen("") {
    private val controller = AccountController()
    private var preview = AccountPreview()
    private var layout = AccountLayout(Bounds(0f, 0f, 0f, 0f))
    private var window by mutableStateOf<Bounds?>(null)
    private var busy by mutableStateOf<Account<*>?>(null, referentialEqualityPolicy())
    private var user by mutableStateOf<User?>(null, referentialEqualityPolicy())

    override fun getTitle(): Component = Component.literal(Gui.ACCOUNTS_TITLE.getTranslatedName())

    override fun init() {
        super.init()
        AccountManager.getAccounts().forEach { it.cache.loadHead() }
    }

    override fun beforeUi(graphics: GuiGraphicsExtractor) {
        controller.refresh()
        busy = controller.busyAccount
        user = minecraft.user
    }

    @Composable
    internal override fun Content(bounds: Bounds) {
        val host = LocalScene.current
        val dialog = controller.dialog
        val cursor = controller.sortCursor
        val pixelScale = LuminRenderSystem.getGuiScale()
        val panel = FloatingWindow(
            window ?: AccountLayout.initial(bounds), bounds.inset(6f), AccountLayout.minimum, lockAspectRatio = true
        ) { window = it }
        val geometry = remember(panel.area, pixelScale) { AccountLayout(panel.area, pixelScale) }
        // Account metadata and the Minecraft user can change outside Compose.
        val view = remember(geometry, dialog, cursor != null, user, busy, controller.list.contentRevision) {
            AccountView(geometry, dialog == null && cursor == null)
        }
        DisposableEffect(host) {
            host.shortcuts = ::shortcut
            host.typeAhead = { text ->
                if (controller.dialog == null && controller.sortCursor == null) {
                    host.focus(host.root.findFocus(controller.search))
                    controller.search.insertText(text)
                }
            }
            onDispose {
                host.shortcuts = null
                host.typeAhead = null
            }
        }
        SideEffect { layout = geometry }
        if (geometry.scale <= 0f) return
        val blur = MD3Theme.PANEL_SHADOW_BLUR * geometry.scale
        panel.Content(blur, background = { frame ->
            val area = frame.alignToPixels(pixelScale)
            val radius = 24f * geometry.scale
            addShadow(area.x, area.y, area.width, area.height, radius, blur, MD3Theme.SHADOW)
            fill(area, MD3Theme.WINDOW_SURFACE, radius)
            innerOutline(area, radius, 1.3f * geometry.scale, MD3Theme.OUTLINE_SOFT)
        }) {
            geometry.Surface { view.Panel(controller, ::onClose) }
        }
        if (cursor != null) {
            val menu = remember(geometry) { AccountView(geometry, true) }
            Box(
                modifier = Modifier.fillMaxSize(),
                events = Events(press = { _, _ -> controller.closeSortMenu() }, scroll = {})
            ) {
                geometry.Surface { menu.SortMenu(controller, cursor) }
            }
        } else if (dialog != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MD3Theme.scrim(155), 0.dp),
                events = Events(press = { _, _ -> }, scroll = {})
            ) {
                val popup = remember(geometry, controller.list.contentRevision) { AccountView(geometry, true) }
                geometry.Surface { popup.Dialog(dialog, controller) }
            }
        }
        DisposableEffect(dialog) {
            host.focus(if (dialog is AccountDialog.Form) host.root.findFocus(controller.field) else null)
            onDispose { }
        }
    }

    internal override fun overlay(root: Node) = if (controller.dialog != null) root.children.last() else null

    internal override fun drawNativeContent(graphics: GuiGraphicsExtractor) {
        if (layout.scale > 0f) controller.list.selected?.let { preview.draw(graphics, it, layout.model) }
    }

    private fun shortcut(event: KeyEvent): Boolean {
        val dialog = controller.dialog
        val enter = event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER
        if (dialog != null) {
            when {
                event.isEscape -> controller.dismiss()
                enter -> controller.confirm()
            }
            return true
        }

        controller.sortCursor?.let { cursor ->
            when {
                event.isEscape -> controller.closeSortMenu()
                event.key() == InputConstants.KEY_UP -> controller.moveSortCursor(-1)
                event.key() == InputConstants.KEY_DOWN -> controller.moveSortCursor(1)
                enter -> controller.closeSortMenu(cursor)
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

            else -> return false
        }
        return true
    }

    override fun onClose() {
        minecraft.gui.setScreen(MainMenuScreen)
    }

    override fun removed() {
        controller.dismiss()
        preview = AccountPreview()
        super.removed()
    }
}

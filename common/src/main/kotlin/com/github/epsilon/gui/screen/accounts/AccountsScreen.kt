package com.github.epsilon.gui.screen.accounts

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.AccountType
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
import net.minecraft.core.UUIDUtil
import net.minecraft.network.chat.Component

object AccountsScreen : ComposeScreen("") {
    private val controller = AccountController()
    private var preview = AccountPreview()
    private var layout = AccountLayout(Bounds(0f, 0f, 0f, 0f))
    private var window by mutableStateOf<Bounds?>(null)
    private var busy by mutableStateOf<Account<*>?>(null, referentialEqualityPolicy())
    private var user by mutableStateOf<User?>(null, referentialEqualityPolicy())
    private var lastCapeOpen = false
    private var previewRevision = -1

    override fun getTitle(): Component = Component.literal(Gui.ACCOUNTS_TITLE.getTranslatedName())

    override fun init() {
        super.init()
        AccountManager.getAccounts().forEach { account ->
            if (account.type == AccountType.Cracked) {
                account.cache.loadDefaultHead(UUIDUtil.createOfflinePlayerUUID(account.username))
            } else {
                account.cache.loadHead()
            }
        }
    }

    override fun beforeUi(graphics: GuiGraphicsExtractor) {
        controller.refresh()
        controller.syncSelection()
        controller.syncCapeNotice()
        controller.refreshCapeFilter()
        busy = controller.busyAccount
        user = minecraft.user
        if (previewRevision != controller.skinRevision) {
            previewRevision = controller.skinRevision
            preview.invalidate()
        }
    }

    @Composable
    override fun Content(bounds: Bounds) {
        val host = LocalScene.current
        val dialog = controller.dialog
        val cursor = controller.sortCursor
        val uuidMenuOpen = controller.uuidFormatMenu
        val capeOpen = controller.capePanelOpen
        val pixelScale = LuminRenderSystem.getGuiScale()
        val requested = window?.let { current ->
            if (lastCapeOpen == capeOpen) current
            else Bounds(
                current.x, current.y,
                current.width / AccountLayout.width(lastCapeOpen) * AccountLayout.width(capeOpen),
                current.height
            )
        } ?: AccountLayout.initial(bounds, capeOpen)
        val panel = FloatingWindow(
            requested, bounds.inset(6f), AccountLayout.minimum(capeOpen), lockAspectRatio = true
        ) { window = it }
        val geometry = remember(panel.area, pixelScale, capeOpen) { AccountLayout(panel.area, pixelScale, capeOpen) }
        SideEffect {
            if (lastCapeOpen != capeOpen) {
                if (window != null) window = requested
                lastCapeOpen = capeOpen
            }
        }
        // Account metadata and the Minecraft user can change outside Compose.
        val view = remember(geometry, dialog, cursor != null, uuidMenuOpen, user, busy, controller.list.contentRevision) {
            AccountView(geometry, dialog == null && cursor == null && !uuidMenuOpen)
        }
        DisposableEffect(host) {
            host.shortcuts = ::shortcut
            host.typeAhead = { text ->
                if (controller.dialog == null && controller.sortCursor == null && !controller.uuidFormatMenu) {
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
            geometry.Surface { view.Panel(controller, ::onClose) { dx, dy -> preview.rotate(dx, dy) } }
        }
        if (cursor != null) {
            val menu = remember(geometry) { AccountView(geometry, true) }
            Box(
                modifier = Modifier.fillMaxSize(),
                events = Events(press = { _, _ -> controller.closeSortMenu() }, scroll = {})
            ) {
                geometry.Surface { menu.SortMenu(controller, cursor) }
            }
        } else if (uuidMenuOpen) {
            Box(
                modifier = Modifier.fillMaxSize(),
                events = Events(press = { _, _ -> controller.closeUuidFormatMenu() }, scroll = {})
            ) {
                val menu = remember(geometry, controller.list.contentRevision) { AccountView(geometry, true) }
                geometry.Surface { menu.UuidMenu(controller) }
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
        if (layout.scale > 0f) controller.list.selected?.let {
            preview.draw(graphics, it, layout.model, controller.elytraPreview)
        }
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

        if (controller.uuidFormatMenu) {
            if (event.isEscape) controller.closeUuidFormatMenu()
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
        controller.closeUuidFormatMenu()
        controller.closeCapePanel()
        window = window?.let {
            if (lastCapeOpen) it.copy(width = it.width / AccountLayout.width(true) * AccountLayout.width(false)) else it
        }
        lastCapeOpen = false
        preview = AccountPreview()
        super.removed()
    }
}

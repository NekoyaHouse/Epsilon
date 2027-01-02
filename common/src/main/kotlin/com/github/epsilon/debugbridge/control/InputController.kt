package com.github.epsilon.debugbridge.control

import com.github.epsilon.command.CommandHandler
import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.gui.hudeditor.HudEditorScreen
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.modules.impl.ClientSetting
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.KeyMapping
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.PauseScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.MouseButtonInfo
import org.lwjgl.sdl.SDLKeyboard
import java.util.concurrent.ConcurrentHashMap

/**
 * 面向 MCP Agent 的游戏与客户端输入控制器（适配 Minecraft 26.4.1 / SDL3）。
 *
 * 支持：
 * - GUI 界面与世界内的自由鼠标点击、移动、拖拽、滚轮（支持 `gui`、`pixel`、`normalized` 坐标系，即使窗口失焦也可操作界面）
 * - 键盘按键点击/长按/松开、Unicode 文本输入
 * - 视角旋转、快捷栏切换、屏幕打开/关闭、聊天与 Epsilon 客户端命令执行
 */
object InputController : AlwaysListening {

    private val heldInputs = ConcurrentHashMap<InputConstants.Key, Int>()
    private val pendingScreenReleases = ConcurrentHashMap<Int, Int>()

    private val KEY_ALIASES: Map<String, Int> = mapOf(
        "0" to InputConstants.KEY_0,
        "1" to InputConstants.KEY_1,
        "2" to InputConstants.KEY_2,
        "3" to InputConstants.KEY_3,
        "4" to InputConstants.KEY_4,
        "5" to InputConstants.KEY_5,
        "6" to InputConstants.KEY_6,
        "7" to InputConstants.KEY_7,
        "8" to InputConstants.KEY_8,
        "9" to InputConstants.KEY_9,
        "a" to InputConstants.KEY_A,
        "b" to InputConstants.KEY_B,
        "c" to InputConstants.KEY_C,
        "d" to InputConstants.KEY_D,
        "e" to InputConstants.KEY_E,
        "f" to InputConstants.KEY_F,
        "g" to InputConstants.KEY_G,
        "h" to InputConstants.KEY_H,
        "i" to InputConstants.KEY_I,
        "j" to InputConstants.KEY_J,
        "k" to InputConstants.KEY_K,
        "l" to InputConstants.KEY_L,
        "m" to InputConstants.KEY_M,
        "n" to InputConstants.KEY_N,
        "o" to InputConstants.KEY_O,
        "p" to InputConstants.KEY_P,
        "q" to InputConstants.KEY_Q,
        "r" to InputConstants.KEY_R,
        "s" to InputConstants.KEY_S,
        "t" to InputConstants.KEY_T,
        "u" to InputConstants.KEY_U,
        "v" to InputConstants.KEY_V,
        "w" to InputConstants.KEY_W,
        "x" to InputConstants.KEY_X,
        "y" to InputConstants.KEY_Y,
        "z" to InputConstants.KEY_Z,
        "space" to InputConstants.KEY_SPACE,
        "tab" to InputConstants.KEY_TAB,
        "enter" to InputConstants.KEY_RETURN,
        "return" to InputConstants.KEY_RETURN,
        "escape" to InputConstants.KEY_ESCAPE,
        "esc" to InputConstants.KEY_ESCAPE,
        "backspace" to InputConstants.KEY_BACKSPACE,
        "delete" to InputConstants.KEY_DELETE,
        "del" to InputConstants.KEY_DELETE,
        "insert" to InputConstants.KEY_INSERT,
        "home" to InputConstants.KEY_HOME,
        "end" to InputConstants.KEY_END,
        "pageup" to InputConstants.KEY_PAGEUP,
        "pagedown" to InputConstants.KEY_PAGEDOWN,
        "up" to InputConstants.KEY_UP,
        "down" to InputConstants.KEY_DOWN,
        "left" to InputConstants.KEY_LEFT,
        "right" to InputConstants.KEY_RIGHT,
        "shift" to InputConstants.KEY_LSHIFT,
        "lshift" to InputConstants.KEY_LSHIFT,
        "left_shift" to InputConstants.KEY_LSHIFT,
        "rshift" to InputConstants.KEY_RSHIFT,
        "right_shift" to InputConstants.KEY_RSHIFT,
        "ctrl" to InputConstants.KEY_LCONTROL,
        "control" to InputConstants.KEY_LCONTROL,
        "lctrl" to InputConstants.KEY_LCONTROL,
        "lcontrol" to InputConstants.KEY_LCONTROL,
        "left_control" to InputConstants.KEY_LCONTROL,
        "rctrl" to InputConstants.KEY_RCONTROL,
        "rcontrol" to InputConstants.KEY_RCONTROL,
        "right_control" to InputConstants.KEY_RCONTROL,
        "alt" to InputConstants.KEY_LALT,
        "lalt" to InputConstants.KEY_LALT,
        "ralt" to InputConstants.KEY_RALT,
        "capslock" to InputConstants.KEY_CAPSLOCK,
        "f1" to InputConstants.KEY_F1,
        "f2" to InputConstants.KEY_F2,
        "f3" to InputConstants.KEY_F3,
        "f4" to InputConstants.KEY_F4,
        "f5" to InputConstants.KEY_F5,
        "f6" to InputConstants.KEY_F6,
        "f7" to InputConstants.KEY_F7,
        "f8" to InputConstants.KEY_F8,
        "f9" to InputConstants.KEY_F9,
        "f10" to InputConstants.KEY_F10,
        "f11" to InputConstants.KEY_F11,
        "f12" to InputConstants.KEY_F12,
        "minus" to InputConstants.KEY_MINUS,
        "equals" to InputConstants.KEY_EQUALS,
        "comma" to InputConstants.KEY_COMMA,
        "period" to InputConstants.KEY_PERIOD,
        "slash" to InputConstants.KEY_SLASH,
        "backslash" to InputConstants.KEY_BACKSLASH,
        "semicolon" to InputConstants.KEY_SEMICOLON,
        "apostrophe" to InputConstants.KEY_APOSTROPHE,
        "grave" to InputConstants.KEY_GRAVE,
        "lbracket" to InputConstants.KEY_LBRACKET,
        "rbracket" to InputConstants.KEY_RBRACKET,
    )

    init {
        handler<ClientTickEvent.Pre>(alwaysListening = true) {
            tickVirtualHolds()
        }
        handler<GameLeftEvent>(alwaysListening = true) {
            releaseAllInputsOnMainThread()
        }
    }

    fun init() {
        // 触发单例初始化，确保事件监听器已注册
    }

    private fun tickVirtualHolds() {
        if (heldInputs.isNotEmpty()) {
            val iter = heldInputs.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                val remaining = entry.value
                if (remaining < 0) {
                    // 无限按住，直到显式 release
                    KeyMapping.set(entry.key, true)
                } else if (remaining <= 1) {
                    KeyMapping.set(entry.key, false)
                    iter.remove()
                } else {
                    KeyMapping.set(entry.key, true)
                    entry.setValue(remaining - 1)
                }
            }
        }

        if (pendingScreenReleases.isNotEmpty()) {
            val iter = pendingScreenReleases.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                val remaining = entry.value
                if (remaining <= 1) {
                    val button = entry.key
                    iter.remove()
                    val window = mc.window
                    mc.mouseHandler.onButton(
                        window.handle(),
                        MouseButtonInfo(button, 0),
                        InputConstants.RELEASE,
                    )
                } else {
                    entry.setValue(remaining - 1)
                }
            }
        }
    }

    fun mouseClick(
        buttonName: String = "left",
        action: String = "click",
        x: Double? = null,
        y: Double? = null,
        coordSpace: String = "gui",
        modifiers: Int = 0,
        holdTicks: Int = 1,
        doubleClick: Boolean = false,
    ): JsonObject = MainThreadBridge.call {
        val button = resolveMouseButton(buttonName)
        val window = mc.window
        val screen = mc.gui.screen()
        val normalizedAction = action.lowercase()

        var targetGuiX = mc.mouseHandler.getScaledXPos(window)
        var targetGuiY = mc.mouseHandler.getScaledYPos(window)

        if (x != null && y != null) {
            val coords = convertCoordinates(x, y, coordSpace)
            targetGuiX = coords.guiX
            targetGuiY = coords.guiY
            mc.mouseHandler.onMove(window.handle(), coords.screenX, coords.screenY, 0.0, 0.0)
            screen?.mouseMoved(coords.guiX, coords.guiY)
        }

        val info = MouseButtonInfo(button, modifiers)
        val mode: String

        if (screen != null) {
            mode = "screen:${screen.javaClass.simpleName}"
            when (normalizedAction) {
                "press", "down" -> {
                    mc.mouseHandler.onButton(window.handle(), info, InputConstants.PRESS)
                }

                "release", "up" -> {
                    pendingScreenReleases.remove(button)
                    mc.mouseHandler.onButton(window.handle(), info, InputConstants.RELEASE)
                }

                "double_click", "doubleclick" -> {
                    val event = MouseButtonEvent(targetGuiX, targetGuiY, info)
                    screen.afterMouseAction()
                    screen.mouseClicked(event, false)
                    screen.mouseReleased(event)
                    screen.mouseClicked(event, true)
                    screen.mouseReleased(event)
                }

                "click" -> {
                    if (doubleClick) {
                        val event = MouseButtonEvent(targetGuiX, targetGuiY, info)
                        screen.afterMouseAction()
                        screen.mouseClicked(event, true)
                        screen.mouseReleased(event)
                    } else if (holdTicks <= 1) {
                        mc.mouseHandler.onButton(window.handle(), info, InputConstants.PRESS)
                        mc.mouseHandler.onButton(window.handle(), info, InputConstants.RELEASE)
                    } else {
                        mc.mouseHandler.onButton(window.handle(), info, InputConstants.PRESS)
                        pendingScreenReleases[button] = holdTicks
                    }
                }

                else -> throw IllegalArgumentException("Unsupported mouse action: '$action'. Use click, press, release, or double_click.")
            }
        } else {
            mode = "world"
            val mouseKey = InputConstants.Type.MOUSE.getOrCreate(button)
            when (normalizedAction) {
                "press", "down" -> {
                    KeyMapping.set(mouseKey, true)
                    KeyMapping.click(mouseKey)
                    heldInputs[mouseKey] = if (holdTicks > 0) holdTicks else -1
                }

                "release", "up" -> {
                    heldInputs.remove(mouseKey)
                    KeyMapping.set(mouseKey, false)
                }

                "click", "double_click", "doubleclick" -> {
                    val clicks = if (doubleClick || normalizedAction != "click") 2 else 1
                    KeyMapping.set(mouseKey, true)
                    repeat(clicks) { KeyMapping.click(mouseKey) }
                    heldInputs[mouseKey] = maxOf(1, holdTicks)
                }

                else -> throw IllegalArgumentException("Unsupported mouse action: '$action'. Use click, press, release, or double_click.")
            }
        }

        JsonObject().apply {
            addProperty("ok", true)
            addProperty("mode", mode)
            addProperty("button", button)
            addProperty("action", normalizedAction)
            addProperty("guiX", targetGuiX)
            addProperty("guiY", targetGuiY)
            addProperty("holdTicks", holdTicks)
        }
    }

    fun mouseMove(
        x: Double,
        y: Double,
        coordSpace: String = "gui",
    ): JsonObject = MainThreadBridge.call {
        val window = mc.window
        val coords = convertCoordinates(x, y, coordSpace)
        mc.mouseHandler.onMove(window.handle(), coords.screenX, coords.screenY, 0.0, 0.0)
        mc.gui.screen()?.let { screen ->
            screen.mouseMoved(coords.guiX, coords.guiY)
            screen.afterMouseMove()
        }
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("guiX", coords.guiX)
            addProperty("guiY", coords.guiY)
            addProperty("screenX", coords.screenX)
            addProperty("screenY", coords.screenY)
        }
    }

    fun mouseDrag(
        fromX: Double,
        fromY: Double,
        toX: Double,
        toY: Double,
        buttonName: String = "left",
        coordSpace: String = "gui",
        steps: Int = 8,
        modifiers: Int = 0,
    ): JsonObject = MainThreadBridge.call {
        val screen = mc.gui.screen()
            ?: throw IllegalStateException("mouse_drag requires an open GUI screen.")
        val button = resolveMouseButton(buttonName)
        val info = MouseButtonInfo(button, modifiers)
        val window = mc.window
        val start = convertCoordinates(fromX, fromY, coordSpace)
        val end = convertCoordinates(toX, toY, coordSpace)
        val clampedSteps = steps.coerceIn(1, 64)

        mc.mouseHandler.onMove(window.handle(), start.screenX, start.screenY, 0.0, 0.0)
        screen.mouseMoved(start.guiX, start.guiY)
        screen.afterMouseAction()
        screen.mouseClicked(MouseButtonEvent(start.guiX, start.guiY, info), false)

        var prevGuiX = start.guiX
        var prevGuiY = start.guiY
        for (i in 1..clampedSteps) {
            val t = i.toDouble() / clampedSteps.toDouble()
            val curGuiX = start.guiX + (end.guiX - start.guiX) * t
            val curGuiY = start.guiY + (end.guiY - start.guiY) * t
            val curScreenX = start.screenX + (end.screenX - start.screenX) * t
            val curScreenY = start.screenY + (end.screenY - start.screenY) * t
            mc.mouseHandler.onMove(window.handle(), curScreenX, curScreenY, 0.0, 0.0)
            screen.mouseDragged(MouseButtonEvent(curGuiX, curGuiY, info), curGuiX - prevGuiX, curGuiY - prevGuiY)
            prevGuiX = curGuiX
            prevGuiY = curGuiY
        }

        screen.mouseReleased(MouseButtonEvent(end.guiX, end.guiY, info))

        JsonObject().apply {
            addProperty("ok", true)
            addProperty("screen", screen.javaClass.simpleName)
            addProperty("fromGuiX", start.guiX)
            addProperty("fromGuiY", start.guiY)
            addProperty("toGuiX", end.guiX)
            addProperty("toGuiY", end.guiY)
            addProperty("steps", clampedSteps)
        }
    }

    fun mouseScroll(
        deltaY: Double,
        deltaX: Double = 0.0,
        x: Double? = null,
        y: Double? = null,
        coordSpace: String = "gui",
    ): JsonObject = MainThreadBridge.call {
        val window = mc.window
        if (x != null && y != null) {
            val coords = convertCoordinates(x, y, coordSpace)
            mc.mouseHandler.onMove(window.handle(), coords.screenX, coords.screenY, 0.0, 0.0)
            mc.gui.screen()?.mouseMoved(coords.guiX, coords.guiY)
        }
        mc.mouseHandler.onScroll(window.handle(), deltaX, deltaY)
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("deltaX", deltaX)
            addProperty("deltaY", deltaY)
        }
    }

    fun pressKey(
        keyName: String,
        action: String = "tap",
        modifiers: Int = 0,
        holdTicks: Int = 1,
    ): JsonObject = MainThreadBridge.call {
        val scancode = resolveKeyScancode(keyName)
        val keycode = SDLKeyboard.SDL_GetKeyFromScancode(scancode, 0.toShort(), false)
        val inputKey = InputConstants.Type.KEYBOARD.getOrCreate(scancode)
        val window = mc.window
        val keyEvent = KeyEvent(scancode, keycode, modifiers, false)
        val normalizedAction = action.lowercase()

        when (normalizedAction) {
            "press", "down", "hold" -> {
                mc.keyboardHandler.keyPress(window.handle(), InputConstants.PRESS, keyEvent)
                if (mc.gui.screen() == null) {
                    heldInputs[inputKey] = if (normalizedAction == "hold" && holdTicks > 0) holdTicks else -1
                }
            }

            "release", "up" -> {
                heldInputs.remove(inputKey)
                mc.keyboardHandler.keyPress(window.handle(), InputConstants.RELEASE, keyEvent)
                KeyMapping.set(inputKey, false)
            }

            "tap", "click" -> {
                mc.keyboardHandler.keyPress(window.handle(), InputConstants.PRESS, keyEvent)
                if (mc.gui.screen() == null && holdTicks > 0) {
                    heldInputs[inputKey] = holdTicks
                } else {
                    mc.keyboardHandler.keyPress(window.handle(), InputConstants.RELEASE, keyEvent)
                }
            }

            else -> throw IllegalArgumentException("Unsupported key action: '$action'. Use tap, press, hold, or release.")
        }

        JsonObject().apply {
            addProperty("ok", true)
            addProperty("key", inputKey.name)
            addProperty("scancode", scancode)
            addProperty("keycode", keycode)
            addProperty("action", normalizedAction)
            addProperty("holdTicks", holdTicks)
        }
    }

    fun typeText(text: String, pressEnter: Boolean = false): JsonObject = MainThreadBridge.call {
        val window = mc.window
        mc.keyboardHandler.textInput(window.handle(), text)
        if (pressEnter) {
            val scancode = InputConstants.KEY_RETURN
            val keycode = SDLKeyboard.SDL_GetKeyFromScancode(scancode, 0.toShort(), false)
            val event = KeyEvent(scancode, keycode, 0, false)
            mc.keyboardHandler.keyPress(window.handle(), InputConstants.PRESS, event)
            mc.keyboardHandler.keyPress(window.handle(), InputConstants.RELEASE, event)
        }
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("length", text.length)
            addProperty("pressEnter", pressEnter)
        }
    }

    fun releaseAllInputs(): JsonObject = MainThreadBridge.call {
        val count = releaseAllInputsOnMainThread()
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("releasedCount", count)
        }
    }

    private fun releaseAllInputsOnMainThread(): Int {
        val count = heldInputs.size + pendingScreenReleases.size
        for (key in heldInputs.keys.toList()) {
            KeyMapping.set(key, false)
        }
        heldInputs.clear()
        val windowHandle = try {
            mc.window.handle()
        } catch (_: Throwable) {
            0L
        }
        for (button in pendingScreenReleases.keys.toList()) {
            if (windowHandle != 0L) {
                mc.mouseHandler.onButton(windowHandle, MouseButtonInfo(button, 0), InputConstants.RELEASE)
            }
        }
        pendingScreenReleases.clear()
        return count
    }

    fun setLook(yaw: Float?, pitch: Float?, relative: Boolean = false): JsonObject = MainThreadBridge.call {
        val player = mc.player ?: throw IllegalStateException("Player is not in a world.")
        val nextYaw = if (yaw != null) {
            if (relative) player.yRot + yaw else yaw
        } else {
            player.yRot
        }
        val nextPitch = if (pitch != null) {
            val raw = if (relative) player.xRot + pitch else pitch
            raw.coerceIn(-90f, 90f)
        } else {
            player.xRot
        }
        player.yRot = nextYaw
        player.xRot = nextPitch
        player.yHeadRot = nextYaw

        JsonObject().apply {
            addProperty("ok", true)
            addProperty("yaw", player.yRot)
            addProperty("pitch", player.xRot)
        }
    }

    fun selectHotbarSlot(slot: Int): JsonObject = MainThreadBridge.call {
        val player = mc.player ?: throw IllegalStateException("Player is not in a world.")
        if (slot !in 0..8) {
            throw IllegalArgumentException("Hotbar slot must be between 0 and 8, got $slot")
        }
        player.inventory.selectedSlot = slot
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("selectedSlot", player.inventory.selectedSlot)
            addProperty("item", player.inventory.selectedItem.hoverName.string)
        }
    }

    fun sendChatOrCommand(message: String, mode: String = "auto"): JsonObject = MainThreadBridge.call {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Message cannot be empty.")
        }
        val normalizedMode = mode.lowercase()
        val executedAs: String
        val ok: Boolean

        when {
            normalizedMode == "client" || (normalizedMode == "auto" && CommandHandler.isClientCommand(trimmed)) -> {
                val cmd = if (CommandHandler.isClientCommand(trimmed)) trimmed else "${CommandHandler.prefix}$trimmed"
                ok = CommandHandler.executeCommand(cmd, addToHistory = false)
                executedAs = "epsilon_command"
            }

            normalizedMode == "server_command" || (normalizedMode == "auto" && trimmed.startsWith("/")) -> {
                val conn = mc.connection ?: throw IllegalStateException("Not connected to a world.")
                val cmd = trimmed.removePrefix("/")
                conn.sendCommand(cmd)
                ok = true
                executedAs = "server_command"
            }

            normalizedMode == "chat" || normalizedMode == "auto" -> {
                val conn = mc.connection ?: throw IllegalStateException("Not connected to a world.")
                conn.sendChat(trimmed)
                ok = true
                executedAs = "chat"
            }

            else -> throw IllegalArgumentException("Unsupported mode '$mode'. Use auto, client, server_command, or chat.")
        }

        JsonObject().apply {
            addProperty("ok", ok)
            addProperty("executedAs", executedAs)
            addProperty("message", trimmed)
        }
    }

    fun openScreen(target: String): JsonObject = MainThreadBridge.call {
        val normalized = target.trim().lowercase()
        when (normalized) {
            "none", "close", "null" -> mc.gui.setScreen(null)
            "clickgui", "gui", "epsilon" -> mc.gui.setScreen(ClientSetting.getGuiScreen())
            "hud_editor", "hudeditor", "hud" -> mc.gui.setScreen(HudEditorScreen)
            "inventory", "inv" -> {
                val player = mc.player ?: throw IllegalStateException("Player is not in a world.")
                mc.gui.setScreen(InventoryScreen(player))
            }

            "pause", "menu" -> mc.gui.setScreen(PauseScreen(true))
            "chat" -> mc.gui.setScreen(ChatScreen("", false))
            else -> throw IllegalArgumentException(
                "Unknown screen target '$target'. Supported: clickgui, hud_editor, inventory, pause, chat, close."
            )
        }

        val current = mc.gui.screen()
        JsonObject().apply {
            addProperty("ok", true)
            addProperty("screenClass", current?.javaClass?.name ?: "none")
            addProperty("screenTitle", current?.title?.string ?: "")
        }
    }

    fun getScreenInfo(): JsonObject = MainThreadBridge.call {
        val window = mc.window
        val screen = mc.gui.screen()
        JsonObject().apply {
            addProperty("hasScreen", screen != null)
            addProperty("screenClass", screen?.javaClass?.name ?: "")
            addProperty("screenSimpleName", screen?.javaClass?.simpleName ?: "")
            addProperty("screenTitle", screen?.title?.string ?: "")
            addProperty("windowActive", mc.isWindowActive)
            addProperty("mouseGrabbed", mc.mouseHandler.isMouseGrabbed)
            addProperty("guiScaledWidth", window.guiScaledWidth)
            addProperty("guiScaledHeight", window.guiScaledHeight)
            addProperty("screenWidth", window.screenWidth)
            addProperty("screenHeight", window.screenHeight)
            addProperty("framebufferWidth", window.width)
            addProperty("framebufferHeight", window.height)
            addProperty("guiScale", window.guiScale)
            addProperty("mouseGuiX", mc.mouseHandler.getScaledXPos(window))
            addProperty("mouseGuiY", mc.mouseHandler.getScaledYPos(window))

            val widgets = JsonArray()
            if (screen != null) {
                for (child in screen.children()) {
                    if (child is AbstractWidget) {
                        widgets.add(JsonObject().apply {
                            addProperty("type", child.javaClass.simpleName)
                            addProperty("message", child.message.string)
                            addProperty("x", child.x)
                            addProperty("y", child.y)
                            addProperty("width", child.width)
                            addProperty("height", child.height)
                            addProperty("centerX", child.x + child.width / 2.0)
                            addProperty("centerY", child.y + child.height / 2.0)
                            addProperty("active", child.isActive)
                            addProperty("visible", child.isVisible)
                        })
                    }
                }
            }
            add("widgets", widgets)
        }
    }

    private data class ConvertedCoords(
        val guiX: Double,
        val guiY: Double,
        val screenX: Double,
        val screenY: Double,
    )

    private fun convertCoordinates(x: Double, y: Double, coordSpace: String): ConvertedCoords {
        val window = mc.window
        val guiW = maxOf(1, window.guiScaledWidth).toDouble()
        val guiH = maxOf(1, window.guiScaledHeight).toDouble()
        val screenW = maxOf(1, window.screenWidth).toDouble()
        val screenH = maxOf(1, window.screenHeight).toDouble()
        val fbW = maxOf(1, window.width).toDouble()
        val fbH = maxOf(1, window.height).toDouble()

        return when (coordSpace.lowercase()) {
            "gui" -> ConvertedCoords(
                guiX = x,
                guiY = y,
                screenX = x * screenW / guiW,
                screenY = y * screenH / guiH,
            )

            "pixel", "framebuffer", "screenshot" -> ConvertedCoords(
                guiX = x * guiW / fbW,
                guiY = y * guiH / fbH,
                screenX = x * screenW / fbW,
                screenY = y * screenH / fbH,
            )

            "screen", "window" -> ConvertedCoords(
                guiX = x * guiW / screenW,
                guiY = y * guiH / screenH,
                screenX = x,
                screenY = y,
            )

            "normalized", "norm" -> ConvertedCoords(
                guiX = x * guiW,
                guiY = y * guiH,
                screenX = x * screenW,
                screenY = y * screenH,
            )

            else -> throw IllegalArgumentException("Unsupported coordSpace '$coordSpace'. Use gui, pixel, screen, or normalized.")
        }
    }

    fun resolveMouseButton(raw: String): Int {
        val normalized = raw.trim().lowercase()
        return when (normalized) {
            "left", "lmb", "primary", "1" -> InputConstants.MOUSE_BUTTON_LEFT
            "middle", "mmb", "wheel", "2" -> InputConstants.MOUSE_BUTTON_MIDDLE
            "right", "rmb", "secondary", "3" -> InputConstants.MOUSE_BUTTON_RIGHT
            "mouse4", "x1", "back", "4" -> InputConstants.MOUSE_BUTTON_4
            "mouse5", "x2", "forward", "5" -> InputConstants.MOUSE_BUTTON_5
            "mouse6", "6" -> InputConstants.MOUSE_BUTTON_6
            "mouse7", "7" -> InputConstants.MOUSE_BUTTON_7
            "mouse8", "8" -> InputConstants.MOUSE_BUTTON_8
            else -> {
                val intVal = normalized.toIntOrNull()
                if (intVal != null && intVal in InputConstants.MOUSE_BUTTON_LEFT..InputConstants.MOUSE_BUTTON_8) {
                    intVal
                } else {
                    throw IllegalArgumentException(
                        "Invalid mouse button '$raw'. Use left/right/middle/mouse4..mouse8 or SDL button 1..8."
                    )
                }
            }
        }
    }

    fun resolveKeyScancode(raw: String): Int {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        KEY_ALIASES[lower]?.let { return it }

        trimmed.toIntOrNull()?.let { code ->
            if (code > 0) return code
        }

        val fullKeyName = if (lower.startsWith("key.")) lower else "key.keyboard.$lower"
        return try {
            val key = InputConstants.getKey(fullKeyName)
            if (key == InputConstants.UNKNOWN) {
                throw IllegalArgumentException("Unknown key '$raw'")
            }
            key.value
        } catch (e: Exception) {
            throw IllegalArgumentException("Unknown key '$raw': ${e.message}", e)
        }
    }

}

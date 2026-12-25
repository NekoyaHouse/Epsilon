package com.github.epsilon.gui.lib.compose

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import com.github.epsilon.gui.panel.utils.IMEFocusHelper
import com.github.epsilon.settings.impl.ColorSetting
import com.mojang.blaze3d.platform.InputConstants
import java.awt.Color
import kotlin.math.roundToInt

internal enum class Channel(val shift: Int) {
    R(16), G(8), B(0), A(24);

    fun read(color: Color) = (color.rgb ushr shift) and 255

    fun replace(color: Color, value: Int): Color {
        val mask = (255 shl shift).inv()
        return Color((color.rgb and mask) or (value.coerceIn(0, 255) shl shift), true)
    }
}

/** 拖动和数值输入共用预览。延迟应用的设置只在释放或确认时写回。 */
internal class ColorEditor(private val setting: ColorSetting) {
    val channels = if (setting.isAllowAlpha()) Channel.entries else Channel.entries.take(3)
    private var pending by mutableStateOf<Color?>(null)
    val color get() = pending ?: setting.baseColor

    // 灰色没有色相，黑色也没有饱和度。保留用户选择，下一次拖动仍从原位置开始。
    private var hue by mutableFloatStateOf(0f)
    private var saturation by mutableFloatStateOf(0f)

    fun hsb(current: Color = color): FloatArray {
        val values = Color.RGBtoHSB(current.red, current.green, current.blue, null)
        if (values[1] == 0f || (values[0] == 0f && hue == 1f)) values[0] = hue
        if (values[2] == 0f) values[1] = saturation
        return values
    }

    fun pick(h: Float, s: Float, b: Float) {
        hue = h
        saturation = s
        preview(Channel.A.replace(Color.getHSBColor(h, s, b), color.alpha))
    }

    fun preview(next: Color) {
        if (setting.isApplyWhenRelease) pending = next else setting.value = next
    }

    fun commit() {
        val next = pending ?: return
        pending = null
        setting.value = next
    }

    fun cancel() {
        pending = null
    }

    fun dragEvents(onDrag: (Boolean) -> Unit = {}, update: (Offset) -> Unit) = Events(
        acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
        press = { point, _ -> onDrag(true); update(point) },
        drag = { point, _ -> update(point) },
        release = { onDrag(false); commit() },
    )

    fun trackEvents(channel: Channel, track: LayoutCoordinates, onDrag: (Boolean) -> Unit = {}) =
        dragEvents(onDrag) { point ->
            preview(channel.replace(color, (track.bounds.fractionX(point) * 255).roundToInt()))
        }
}

internal fun Bounds.fractionX(at: Offset) = ((at.x - x) / width.coerceAtLeast(0.01f)).coerceIn(0f, 1f)

@Composable
internal fun ChannelInput(
    modifier: Modifier = Modifier,
    editor: ColorEditor,
    channel: Channel,
    live: Boolean,
    content: @Composable (text: String, focused: Boolean) -> Unit,
) {
    val host = LocalScene.current
    var buffer by remember { mutableStateOf<String?>(null) }
    var cursor by remember { mutableIntStateOf(0) }
    fun edit(next: String, index: Int) {
        buffer = next
        cursor = index
        if (live) next.toIntOrNull()?.let { editor.preview(channel.replace(editor.color, it)) }
    }

    fun finish(save: Boolean) {
        val text = buffer ?: return
        buffer = null
        if (save) {
            if (!live) text.toIntOrNull()?.let { editor.preview(channel.replace(editor.color, it)) }
            editor.commit()
        } else editor.cancel()
    }

    val actual = observe { channel.read(editor.color) }.toString()
    val display = buffer?.let { it.take(cursor) + "|" + it.drop(cursor) } ?: actual
    Box(
        modifier = modifier.fillMaxSize(),
        events = Events(
            acceptsPress = { it == InputConstants.MOUSE_BUTTON_LEFT },
            focus = { focused ->
                if (focused) {
                    buffer = channel.read(editor.color).toString()
                    cursor = buffer!!.length
                    IMEFocusHelper.activate()
                } else {
                    finish(live)
                    IMEFocusHelper.deactivate()
                }
            },
            press = { _, _ -> cursor = buffer?.length ?: 0 },
            key = { event ->
                val text = buffer.orEmpty()
                when (event.key()) {
                    InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER, InputConstants.KEY_ESCAPE -> {
                        finish(event.key() != InputConstants.KEY_ESCAPE)
                        host.focus(null)
                    }

                    InputConstants.KEY_LEFT -> cursor = (cursor - 1).coerceAtLeast(0)
                    InputConstants.KEY_RIGHT -> cursor = (cursor + 1).coerceAtMost(text.length)
                    InputConstants.KEY_HOME -> cursor = 0
                    InputConstants.KEY_END -> cursor = text.length
                    InputConstants.KEY_BACKSPACE -> if (cursor > 0) edit(
                        text.removeRange(cursor - 1, cursor),
                        cursor - 1
                    )

                    InputConstants.KEY_DELETE -> if (cursor < text.length) edit(
                        text.removeRange(cursor, cursor + 1),
                        cursor
                    )
                }
                true
            },
            text = { input ->
                val text = buffer.orEmpty()
                val digits = input.filter { it in '0'..'9' }.take(3 - text.length)
                if (digits.isNotEmpty()) edit(text.take(cursor) + digits + text.drop(cursor), cursor + digits.length)
            },
        ),
    ) { content(display, buffer != null) }
}

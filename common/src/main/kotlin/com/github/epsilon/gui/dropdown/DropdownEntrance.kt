package com.github.epsilon.gui.dropdown

import androidx.compose.runtime.Composable
import com.github.epsilon.gui.lib.compose.Bounds
import com.github.epsilon.gui.lib.compose.Entrance
import com.github.epsilon.gui.lib.compose.motion
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.impl.ClientSetting
import com.github.epsilon.modules.impl.ClientSetting.DropdownEntranceAnimation as Mode

/** 按打开界面时的顺序错峰入场，拖动改变层级时保持原来的进度。 */
internal class DropdownEntrance(panels: List<DropdownPanel>) {
    private val mode = ClientSetting.dropdownEntranceAnimation
    private val duration = ClientSetting.dropdownEntranceDuration.toLong()
    private val stagger = if (mode == Mode.Focus) ClientSetting.dropdownEntranceStagger.toLong() else 0L
    private val distance = ClientSetting.dropdownEntranceDistance
    private val scale = ClientSetting.dropdownEntranceScale / 100f
    private val bounce = ClientSetting.dropdownEntranceBounce / 100f
    private val slots = panels.filter { it.isVisible }.withIndex().associate { it.value to it.index }
    private val total = maxOf(200L, duration + slots.size * stagger)

    @Composable
    fun time() = if (mode == Mode.None) total.toFloat()
    else motion(total.toFloat(), total, easing = Easing.LINEAR)

    fun gridProgress(time: Float) = if (mode == Mode.None || time >= 200f) 1f
    else Easing.EASE_OUT_SINE.function.apply(time / 200f)

    fun progress(time: Float, panel: DropdownPanel? = null): Float {
        val index = if (panel == null) slots.size else slots[panel] ?: return 1f
        return ((time - index * stagger) / duration).coerceIn(0f, 1f)
    }

    data class Window(val area: Bounds, val transform: Entrance)

    fun window(slot: Bounds, time: Float, panel: DropdownPanel): Window {
        val t = progress(time, panel)
        val reveal = reveal(t)
        val area = slot.copy(y = slot.y - (1f - reveal) * 10f, height = slot.height * reveal)
        return Window(area, transform(slot, t))
    }

    private fun reveal(t: Float) = if (mode == Mode.Classic && t < 1f) Easing.EASE_OUT_SINE.function.apply(t) else 1f

    fun transform(area: Bounds, t: Float): Entrance {
        if (t >= 1f) return Entrance.None
        return when (mode) {
            Mode.Focus -> {
                val peak = 1f + bounce
                val amount = if (t < 0.62f) peak * Easing.EASE_OUT_CUBIC.function.apply(t / 0.62f)
                else peak - bounce * Easing.SMOOTH_STEP.function.apply((t - 0.62f) / 0.38f)
                val alpha = Easing.EASE_OUT_CUBIC.function.apply((t / 0.45f).coerceAtMost(1f))
                Entrance.centered(area, 1f - (1f - amount) * (1f - scale), (1f - amount) * distance, alpha)
            }

            Mode.Slide -> {
                val amount = Easing.EASE_OUT_CUBIC.function.apply(t)
                Entrance(y = (1f - amount) * 28f, alpha = amount)
            }

            else -> Entrance.None
        }
    }
}

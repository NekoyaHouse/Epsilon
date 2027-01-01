package com.github.epsilon.settings.impl

import com.github.epsilon.kernel.state.getValue
import com.github.epsilon.kernel.state.mutableStateOf
import com.github.epsilon.kernel.state.setValue
import com.github.epsilon.settings.Setting
import java.awt.Color

class ColorSetting(
    name: String,
    defaultValue: Color,
    private val allowAlpha: Boolean,
    visible: Visibility?,
) : Setting<Color>(name, defaultValue, visible, null) {

    // Keep the manual color separate so saving and editing never capture an animation frame.
    val baseColor: Color get() = super.value
    var rainbow by mutableStateOf(false)

    private data class Cycle(val speed: Float, val start: Long, val phase: Double) {
        fun hue(now: Long) = (phase + (now - start) * speed.toDouble() / 6_000_000_000.0) % 1.0
    }

    private var cycle by mutableStateOf(Cycle(1f, System.nanoTime(), 0.0))

    /** Multiplier relative to one full hue rotation every six seconds. */
    var rainbowSpeed: Float
        get() = cycle.speed
        set(value) {
            val speed = if (value.isFinite()) value.coerceIn(MIN_SPEED, MAX_SPEED) else 1f
            if (speed == cycle.speed) return
            val now = System.nanoTime()
            cycle = Cycle(speed, now, cycle.hue(now))
        }

    override var value: Color
        get() {
            val base = baseColor
            if (!rainbow) return base
            val rgb = Color.HSBtoRGB(cycle.hue(System.nanoTime()).toFloat(), 1f, 1f)
            return Color((rgb and 0xffffff) or (base.alpha shl 24), true)
        }
        set(value) {
            super.value = value
        }

    override fun reset(silent: Boolean) {
        rainbow = false
        rainbowSpeed = 1f
        super.reset(silent)
    }

    companion object {
        const val MIN_SPEED = 0.1f
        const val MAX_SPEED = 5f
    }

    fun isAllowAlpha(): Boolean = allowAlpha

}

package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.MouseScrollEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.util.Mth

object Zoom : Module("Zoom", Category.RENDER) {

    private val zoom by doubleSetting("Zoom", 6.0, 1.0..50.0, 0.5, onChanged = { if (active) value = it })
    private val scrollSensitivity by doubleSetting("Scroll Sensitivity", 1.0, 0.0..5.0, 0.1)
    private val smooth by boolSetting("Smooth", true)
    private val cinematic by boolSetting("Cinematic", false)
    private val hideHud by boolSetting("Hide HUD", false)
    private val showHands by boolSetting("Show Hands", false, { !hideHud })

    private var active = false
    private var preCinematic = false
    private var preMouseSensitivity = 0.5
    private var value = 6.0
    private var time = 0.0
    private var lastFrameNanos = 0L

    init {
        onEnable {
            if (mc.level != null) {
                start()
            }
        }

        onDisable {
            if (active && !smooth) {
                time = 0.0
                stop()
            }
        }

        handler<ClientTickEvent.Post>(alwaysListening = true) {
            if (isEnabled && !active && mc.level != null) {
                start()
            }
            if (!active) return@handler

            mc.options.smoothCamera = cinematic
            if (!cinematic) {
                mc.options.sensitivity().set(preMouseSensitivity / maxOf(getScaling() * 0.5, 1.0))
            }

            if (!isEnabled && time <= 0.0) {
                stop()
            }
        }

        handler<MouseScrollEvent> { event ->
            if (mc.gui.screen() != null) return@handler
            if (scrollSensitivity > 0.0 && active) {
                value += event.value * 0.25 * (scrollSensitivity * value)
                value = maxOf(value, 1.0)
                event.cancel()
            }
        }

        handler<Render3DEvent>(alwaysListening = true) {
            if (!active) return@handler
            val now = System.nanoTime()
            val dt = if (lastFrameNanos == 0L) 0.0 else ((now - lastFrameNanos) * 1e-9).coerceIn(0.0, 0.1)
            lastFrameNanos = now

            if (!smooth) {
                time = if (isEnabled) 1.0 else 0.0
                return@handler
            }

            time = if (isEnabled) time + dt * 5.0 else time - dt * 5.0
            time = time.coerceIn(0.0, 1.0)
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            if (active) {
                time = 0.0
                stop()
            }
        }
    }

    private fun start() {
        if (active) return
        preCinematic = mc.options.smoothCamera
        preMouseSensitivity = mc.options.sensitivity().get()
        value = zoom
        time = if (smooth) 0.001 else 1.0
        lastFrameNanos = System.nanoTime()
        active = true
    }

    private fun stop() {
        active = false
        lastFrameNanos = 0L
        mc.options.smoothCamera = preCinematic
        mc.options.sensitivity().set(preMouseSensitivity)
    }

    fun getScaling(): Double {
        return Mth.lerp(Easing.EASE_IN_OUT_CUBIC.function.apply(time.toFloat()).toDouble(), 1.0, value)
    }

    fun modifyFov(fov: Float): Float {
        if (!active) return fov
        return fov / getScaling().toFloat()
    }

    fun renderHands(): Boolean = !isEnabled || showHands

    fun shouldHideHud(): Boolean = isEnabled && hideHud

}

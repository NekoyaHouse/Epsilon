package com.github.epsilon.modules.impl.combat.killaura

import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.effect.CaptureMarkESP
import com.github.epsilon.kernel.render.effect.CircleESP
import com.github.epsilon.kernel.render.effect.DeobfESP
import com.github.epsilon.kernel.render.effect.FireflyESP
import com.github.epsilon.modules.impl.render.AntiAlias
import com.github.epsilon.settings.Setting.Visibility
import com.github.epsilon.settings.SettingHost
import com.github.epsilon.settings.group
import net.minecraft.world.entity.LivingEntity
import java.awt.Color

internal class KillAuraOverlay(host: SettingHost) {
    private enum class ESPMode {
        CaptureMark,
        Circle,
        Firefly,
        Deobf,
    }

    private val render = host.settingGroup("Render")
    private val enabled by host.boolSetting("ESP", true).group(render)
    private val mode by host.enumSetting("ESP Mode", ESPMode.Circle, { enabled }).group(render)
    private val activeMode: ESPMode?
        get() = if (enabled) mode else null

    private val showDeobf = Visibility { activeMode == ESPMode.Deobf }
    val deobfMode by host.enumSetting("Deobf Mode", DeobfESP.TextureMode.Mengcha, showDeobf).group(render)
    private val deobfSize by host.doubleSetting("Deobf Size", 0.75, 0.25..2.0, 0.05, showDeobf).group(render)
    private val deobfSpins by host.doubleSetting("Deobf Spins", 3.0, 0.5..8.0, 0.25, showDeobf).group(render)
    private val deobfWobble by host.doubleSetting("Deobf Wobble", 1.0, 0.0..2.0, 0.1, showDeobf).group(render)
    private val flyHeight by host.doubleSetting("Deobf Fly Height", 5.0, 1.0..12.0, 0.5, showDeobf).group(render)

    private val showMark = Visibility { activeMode == ESPMode.CaptureMark }
    private val mainColor by host.colorSetting("ESP Main", Color(255, 183, 197), visible = showMark).group(render)
    private val secondColor by host.colorSetting("ESP Second", Color(255, 133, 161), visible = showMark).group(render)
    private val position by host.enumSetting("ESP Position", CaptureMarkESP.Position.Body, showMark).group(render)
    private val markSize by host.doubleSetting("ESP Size", 1.2, 0.5..3.0, 0.1, showMark).group(render)
    private val rotationSpeed by host.doubleSetting("Rot Speed", 2.0, 0.5..10.0, 0.1, showMark).group(render)
    private val waveSpeed by host.doubleSetting("Wave Speed", 3.0, 0.5..10.0, 0.1, showMark).group(render)

    private val showCircle = Visibility { activeMode == ESPMode.Circle }
    private val sideColor by host.colorSetting("Side Color", Color.WHITE, false, showCircle).group(render)
    private val lineColor by host.colorSetting(
        "Line Color", Color(255, 255, 255, 233), visible = showCircle,
    ).group(render)
    private val circleAlpha by host.doubleSetting("Circle Alpha Factor", 1.0, 0.0..2.0, 0.05, showCircle).group(render)

    private val showFirefly = Visibility { activeMode == ESPMode.Firefly }
    private val colorMode by host.enumSetting("Firefly Color Mode", FireflyESP.ColorMode.Blend, showFirefly)
        .group(render)
    private val showBlend = Visibility { showFirefly.check() && colorMode == FireflyESP.ColorMode.Blend }
    private val showRainbow = Visibility { showFirefly.check() && colorMode == FireflyESP.ColorMode.Rainbow }
    private val fireflyColor by host.colorSetting(
        "Firefly Color", Color(149, 149, 149, 255), visible = showFirefly,
    ).group(render)
    private val blendColor by host.colorSetting(
        "Firefly Color 2", Color(255, 133, 161, 255), visible = showBlend,
    ).group(render)
    private val colorMix by host.doubleSetting("Firefly Color Mix", 0.65, 0.0..1.0, 0.05, showBlend).group(render)
    private val colorSpeed by host.doubleSetting("Firefly Color Speed", 1.2, 0.1..6.0, 0.1, showBlend).group(render)
    private val rainbowSpeed by host.doubleSetting(
        "Firefly Rainbow Speed", 1.0, 0.1..6.0, 0.1, showRainbow,
    ).group(render)
    private val saturation by host.doubleSetting(
        "Firefly Rainbow Saturation", 0.85, 0.0..1.0, 0.05, showRainbow,
    ).group(render)
    private val brightness by host.doubleSetting(
        "Firefly Rainbow Brightness", 1.0, 0.0..1.0, 0.05, showRainbow,
    ).group(render)
    private val length by host.intSetting("Firefly Length", 14, 8..128, 1, showFirefly).group(render)
    private val factor by host.intSetting("Firefly Factor", 8, 1..10, 1, showFirefly).group(render)
    private val shaking by host.doubleSetting("Firefly Shaking", 1.8, 0.25..10.0, 0.25, showFirefly).group(render)
    private val amplitude by host.doubleSetting("Firefly Amplitude", 3.0, 0.0..10.0, 0.25, showFirefly).group(render)

    fun markHit(target: LivingEntity) {
        if (activeMode == ESPMode.Deobf) DeobfESP.markHit(target)
    }

    fun clearInactiveEffects() {
        if (activeMode != ESPMode.Deobf) DeobfESP.clear()
    }

    context(nn: NonNullContext)
    fun onDisable() {
        DeobfESP.retainRisingEffects()
    }

    context(nn: NonNullContext)
    fun renderHitEffects(event: Render3DEvent) {
        DeobfESP.render(
            event.poseStack,
            size = deobfSize.toFloat(),
            spins = deobfSpins.toFloat(),
            wobble = deobfWobble.toFloat(),
            flyHeight = flyHeight.toFloat(),
        )
    }

    context(nn: NonNullContext)
    fun renderTarget(event: Render3DEvent, target: LivingEntity?) {
        if (target == null) return
        when (activeMode) {
            ESPMode.Circle -> CircleESP.render(event, target, sideColor, lineColor, circleAlpha.toFloat())
            ESPMode.CaptureMark -> AntiAlias.render {
                CaptureMarkESP.render(
                    event.poseStack, target,
                    espSize = markSize,
                    rotSpeed = rotationSpeed,
                    waveSpeed = waveSpeed,
                    color1 = mainColor,
                    color2 = secondColor,
                    position = position,
                )
            }

            ESPMode.Firefly -> AntiAlias.render {
                FireflyESP.render(
                    event.poseStack, target,
                    espLength = length,
                    factor = factor,
                    shaking = shaking,
                    amplitude = amplitude,
                    color = fireflyColor,
                    colorMode = colorMode,
                    secondColor = blendColor,
                    colorMix = colorMix,
                    colorSpeed = colorSpeed,
                    rainbowSpeed = rainbowSpeed,
                    rainbowSaturation = saturation,
                    rainbowBrightness = brightness,
                )
            }

            ESPMode.Deobf, null -> Unit
        }
    }
}

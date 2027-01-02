package com.github.epsilon.modules.impl.render

import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import java.awt.Color

object CustomSky : Module("Custom Sky", Category.RENDER) {

    val shader by enumSetting("Shader", ShaderMode.Cine)
    val speed by doubleSetting("Speed", 4.0, 0.0..20.0, 0.1)
    val color by colorSetting("Color", Color(255, 255, 255, 200))
    val backgroundColor by colorSetting(
        "Background Color (Local)",
        Color(0, 0, 0, 255), visible = { shader == ShaderMode.Local })

    // 世界空间模式按相机朝向绘制，其余模式使用全屏三角在屏幕空间绘制。
    enum class ShaderMode(val isWorldSpace: Boolean = false) {
        Cine,
        Euabe,
        Local,
        Aurora(true),
        Pillars(true)
    }

    // Local 背景半透明时保留原版天空并通过硬件混合叠加，其余模式直接替换原版天空。
    fun shouldOverlayVanillaSky(): Boolean =
        shader == ShaderMode.Local && backgroundColor.alpha < 255

}

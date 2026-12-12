package com.github.epsilon.modules.impl.render.deltaforce

data class FirstPersonRenderConfig(
    val renderHands: Boolean,
    val smoothMovement: Boolean,
    val sprintAnimation: Boolean,
    val sheathed: Boolean,
    val playSounds: Boolean,
    val soundVolume: Float,
    val materialEffects: Boolean,
    val weaponScale: Float,
    val handScale: Float,
    val outlineColor: Int,
)

data class ThirdPersonRenderConfig(
    val scale: Float,
    val materialEffects: Boolean,
    val outlineColor: Int,
)

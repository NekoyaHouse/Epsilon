package com.github.epsilon.modules.impl.combat.elytra_combat.path

/** 后台寻路只接收玩家尺寸，不依赖客户端飞控或可变 Entity。 */
data class FlightCollisionProfile(val width: Double, val height: Double)

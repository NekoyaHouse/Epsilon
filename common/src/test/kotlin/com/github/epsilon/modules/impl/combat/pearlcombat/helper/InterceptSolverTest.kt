package com.github.epsilon.modules.impl.combat.pearlcombat.helper

import com.github.epsilon.kernel.gameplay.rotation.Rotation
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InterceptSolverTest {
    @Test
    fun fallingPlayerCanCatchSecondPearlNearItsApex() {
        // 单人世界连续向上投珠。第二次投珠时每刻下落 0.6517 格，下一刻投风弹。
        // 坐标相对投风弹时的眼睛，珍珠比风弹早飞一刻。
        val motion = Vec3(0.0, -0.7171, 0.0)
        val from = Vec3(-0.13835, 7.83946, -0.23846)
        val to = Vec3(-0.14914, 8.21343, -0.25706)
        val shot = assertNotNull(InterceptSolver.solve(Vec3.ZERO, motion, 11, from, to, 12, chase = true))

        assertTrue(shot.clearance > 0.0 && shot.clearance < shot.spread / 2)
        assertTrue(shot.canHit(shot.rotation))
        assertFalse(shot.canHit(Rotation(0f, 0f)))
        assertNull(InterceptSolver.intercept(Vec3.ZERO, motion, 11, from, to, 12))
    }

    @Test
    fun smallHorizontalAimErrorStillEntersTheWindCharge() {
        // 实测风弹方向经鼠标灵敏度量化，横向偏移超过竖直余量，但仍从下方穿入。
        val motion = Vec3(0.0, -0.9657, 0.0)
        val from = Vec3(0.07536, 5.28621, 0.04724)
        val to = Vec3(0.08124, 5.44159, 0.05093)
        val shot = assertNotNull(InterceptSolver.solve(Vec3.ZERO, motion, 11, from, to, 12, chase = true))
        assertTrue(shot.canHit(Rotation(-57.75f, -89.7f)))
        assertFalse(shot.canHit(Rotation(-57.75f, -87.0f)))
    }

    @Test
    fun quantizationMustNotMoveTheSegmentStartInsideTheBox() {
        // 直投时风弹碰撞箱下沿约为 14.55。俯仰角稍变就会使线段起点落在箱内。
        val from = Vec3(0.0, 14.54998, 0.0)
        val to = Vec3(0.0, 14.65, 0.0)
        val shot = assertNotNull(InterceptSolver.solve(Vec3.ZERO, Vec3.ZERO, 10, from, to, 11, chase = true))
        assertTrue(shot.canHit(Rotation(0f, -90f)))
        assertFalse(shot.canHit(Rotation(0f, -89.85f)))
    }

    @Test
    fun chaseRequiresEntryFromOutsideWindCharge() {
        // 风弹位于 y=15。珍珠已经在碰撞箱里或整段都够不到时都不能出手。
        fun shot(start: Double, end: Double) = InterceptSolver.solve(
            Vec3.ZERO, Vec3.ZERO, 10, Vec3(0.0, start, 0.0), Vec3(0.0, end, 0.0), 11, chase = true
        )

        assertNull(shot(15.0, 15.8))
        assertNull(shot(13.8, 14.5))
        assertNotNull(shot(14.0, 15.0))
    }
}

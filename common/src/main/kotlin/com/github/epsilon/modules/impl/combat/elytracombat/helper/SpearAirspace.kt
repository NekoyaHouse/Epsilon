package com.github.epsilon.modules.impl.combat.elytracombat.helper

import com.github.epsilon.kernel.gameplay.entity.movement.FlightPhysics
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.SectionPos.blockToSectionCoord
import net.minecraft.world.entity.Pose
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil

internal class SpearAirspace(private val player: LocalPlayer, fakeFly: Boolean = false) : FlightSpace {
    private val level = player.level()
    private val dimensions = player.getDimensions(Pose.FALL_FLYING)
    private val body = dimensions.makeBoundingBox(Vec3.ZERO).deflate(1e-6)
    private val clearance = body.inflate(0.8, 0.0, 0.8)
    // 甲飞时服务端姿态为 STANDING，长矛射线从服务端眼高出发，需对齐避免 1.22 格竖直偏差。
    val eyeHeight = player.getDimensions(if (fakeFly) Pose.STANDING else Pose.FALL_FLYING).eyeHeight().toDouble()

    fun pilot(boosted: Boolean, fireworkControl: Boolean = false): SpearPilot {
        val motion = player.deltaMovement
        return SpearPilot(
            this, player.position(), motion, FlightPhysics.gravity(player, motion.y), boosted, fireworkControl
        )
    }

    private fun empty(box: AABB): Boolean {
        if (!level.worldBorder.isWithinBounds(box) || box.minY < level.minY) return false
        for (x in blockToSectionCoord(box.minX)..blockToSectionCoord(box.maxX)) {
            for (z in blockToSectionCoord(box.minZ)..blockToSectionCoord(box.maxZ)) {
                if (!level.chunkSource.hasChunk(x, z)) return false
            }
        }
        return level.noBlockCollision(player, box, true)
    }

    // 原版在一次移动中分轴碰撞。不能把同一刻的斜向位移拆成多段，否则会擦到树干边角。
    override fun sweep(from: Vec3, to: Vec3): Boolean = empty(body.move(from).expandTowards(to.subtract(from)))

    override fun nearWall(pos: Vec3) = !empty(clearance.move(pos))

    // 寻路的长对角线分段检测，避免扫描整片区块。
    override fun clear(from: Vec3, to: Vec3): Boolean {
        val delta = to.subtract(from)
        val count = ceil(delta.length() / 1.5).toInt().coerceAtLeast(1)
        val step = delta.scale(1.0 / count)
        var sweep = body.move(from).expandTowards(step)
        repeat(count) {
            if (!empty(sweep)) return false
            sweep = sweep.move(step)
        }
        return true
    }

    fun visible(from: Vec3, to: Vec3): Boolean {
        val ray = ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)
        return level.clipIncludingBorder(ray).type == HitResult.Type.MISS
    }
}

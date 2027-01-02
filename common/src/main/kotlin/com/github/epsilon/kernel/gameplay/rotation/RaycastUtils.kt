package com.github.epsilon.kernel.gameplay.rotation

import com.github.epsilon.kernel.jvm.NonNullContext
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.*

object RaycastUtils {

    /** 按配置的距离截取射线，包含终点，不扩张实体包围盒。 */
    internal fun clipBox(eye: Vec3, direction: Vec3, box: AABB, range: Double): Vec3? {
        if (range <= 0.0 || box.distanceToSqr(eye) > range * range) return null
        if (box.contains(eye)) return eye
        val end = eye.add(direction.normalize().scale(range))
        // AABB.clip 只接受 0 < t < 1。两侧边界都要包含，不能用半开区间的 contains。
        return box.clip(eye, end).orElse(null) ?: end.takeIf { box.distanceToSqr(it) == 0.0 }
    }

    internal fun nearestPoint(eye: Vec3, box: AABB) = Vec3(
        eye.x.coerceIn(box.minX, box.maxX),
        eye.y.coerceIn(box.minY, box.maxY),
        eye.z.coerceIn(box.minZ, box.maxZ),
    )

    /**
     * 判断两点之间是否没有方块遮挡。
     *
     * @param eyes 射线起点
     * @param vec3 射线终点
     * @return 判断结果
     */
    context(nn: NonNullContext)
    fun canSeePointFrom(eyes: Vec3, vec3: Vec3): Boolean {
        return nn.level.clip(
            ClipContext(eyes, vec3, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, nn.player)
        ).type == HitResult.Type.MISS
    }

    /**
     * 按指定旋转执行方块和实体射线追踪。
     *
     * @param rotation 旋转角
     * @param range    射线追踪或自适应选点距离
     * @return 操作结果
     */
    context(nn: NonNullContext)
    fun raycast(rotation: Rotation, range: Double): HitResult? {
        return raycast(rotation, range, 0.0f)
    }

    /**
     * 按指定旋转执行方块和实体射线追踪。
     *
     * @param rotation 旋转角
     * @param range    射线追踪或自适应选点距离
     * @param expand   实体包围盒扩大量
     * @return 操作结果
     */
    context(nn: NonNullContext)
    fun raycast(rotation: Rotation, range: Double, expand: Float): HitResult? {
        return raycast(rotation, range, expand, nn.player)
    }

    /**
     * 按指定旋转执行方块和实体射线追踪，并按条件过滤参与命中的实体。
     *
     * @param rotation     旋转角
     * @param range        射线追踪或自适应选点距离
     * @param entityFilter 允许参与命中的实体过滤条件
     * @return 操作结果
     */
    context(nn: NonNullContext)
    fun raycast(rotation: Rotation, range: Double, entityFilter: (Entity) -> Boolean): HitResult? {
        return raycast(rotation, range, 0.0f, nn.player, entityFilter)
    }

    /**
     * 按指定旋转执行方块和实体射线追踪。
     *
     * @param rotation 旋转角
     * @param range    射线追踪或自适应选点距离
     * @param expand   实体包围盒扩大量
     * @param entity   实体
     * @return 操作结果
     */
    context(nn: NonNullContext)
    fun raycast(rotation: Rotation, range: Double, expand: Float, entity: Entity?): HitResult? {
        return raycast(rotation, range, expand, entity) { true }
    }

    /**
     * 按指定旋转执行方块和实体射线追踪，并按条件过滤参与命中的实体。
     *
     * @param rotation     旋转角
     * @param range        射线追踪或自适应选点距离
     * @param expand       实体包围盒扩大量
     * @param entity       射线起点对应的实体
     * @param entityFilter 允许参与命中的实体过滤条件
     * @return 操作结果
     */
    context(nn: NonNullContext)
    fun raycast(
        rotation: Rotation,
        range: Double,
        expand: Float,
        entity: Entity?,
        entityFilter: (Entity) -> Boolean,
    ): HitResult? {
        if (entity == null) return null
        val world = nn.level

        val partialTicks = nn.mc.deltaTracker.getGameTimeDeltaPartialTick(true)

        val eyePos = entity.getEyePosition(partialTicks)
        val lookVec = Vec3.directionFromRotation(rotation.pitch, rotation.yaw)
        val endVec = eyePos.add(lookVec.scale(range))

        val objectMouseOver = world.clip(
            ClipContext(
                eyePos,
                endVec,
                ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE,
                entity
            )
        )

        var distToBlock = range
        if (objectMouseOver.type != HitResult.Type.MISS) {
            distToBlock = objectMouseOver.location.distanceTo(eyePos)
        }

        val entitySearchEndVec = eyePos.add(lookVec.scale(range))

        var pointedEntity: Entity? = null
        var hitVec: Vec3? = null
        var currentDist = distToBlock

        val searchBox = entity.boundingBox.expandTowards(lookVec.scale(range)).inflate(1.0)

        val list = world.getEntities(entity, searchBox) { candidate ->
            !candidate.isSpectator && candidate.isPickable && entityFilter(candidate)
        }

        for (candidate in list) {
            val collisionSize = candidate.pickRadius + expand
            val entityBox = candidate.boundingBox.inflate(collisionSize.toDouble())

            val intercept = entityBox.clip(eyePos, entitySearchEndVec)

            if (entityBox.contains(eyePos)) {
                if (currentDist >= 0.0) {
                    pointedEntity = candidate
                    hitVec = intercept.orElse(eyePos)
                    currentDist = 0.0
                }
            } else if (intercept.isPresent) {
                val interceptVec = intercept.get()
                val d3 = eyePos.distanceTo(interceptVec)

                if (d3 < currentDist || currentDist == 0.0) {
                    if (candidate.rootVehicle === entity.rootVehicle) {
                        if (currentDist == 0.0) {
                            pointedEntity = candidate
                            hitVec = interceptVec
                        }
                    } else {
                        pointedEntity = candidate
                        hitVec = interceptVec
                        currentDist = d3
                    }
                }
            }
        }

        if (pointedEntity != null && (currentDist < distToBlock || objectMouseOver.type == HitResult.Type.MISS)) {
            return EntityHitResult(pointedEntity, hitVec!!)
        }

        return objectMouseOver
    }

    /**
     * 判断指定旋转是否命中目标方块或指定方块面。
     *
     * @param rotation 旋转角
     * @param dir      预期命中的方块面
     * @param pos      目标位置
     * @param strict   是否要求命中指定方块面
     * @return 判断结果
     */
    context(nn: NonNullContext)
    fun overBlock(rotation: Rotation, dir: Direction, pos: BlockPos, strict: Boolean): Boolean {
        val lookVec = Vec3.directionFromRotation(rotation.pitch, rotation.yaw)

        val eyePos = nn.player.getEyePosition(1.0f)
        val reach = 4.5
        val endVec = eyePos.add(lookVec.scale(reach))

        val result: BlockHitResult = nn.level.clip(
            ClipContext(
                eyePos,
                endVec,
                ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE,
                nn.player
            )
        )

        return result.type != HitResult.Type.MISS && result.blockPos == pos && (!strict || result.direction == dir)
    }

    /**
     * 判断指定旋转是否命中目标方块或指定方块面。
     *
     * @param rotation 旋转角
     * @param pos      目标位置
     * @param strict   是否要求命中指定方块面
     * @return 判断结果
     */
    context(nn: NonNullContext)
    fun overBlock(rotation: Rotation, pos: BlockPos, strict: Boolean): Boolean {
        return overBlock(rotation, Direction.UP, pos, strict)
    }

    /**
     * 判断指定旋转是否命中目标方块或指定方块面。
     *
     * @param rotation 旋转角
     * @param pos      目标位置
     * @return 判断结果
     */
    context(nn: NonNullContext)
    fun overBlock(rotation: Rotation, pos: BlockPos): Boolean {
        return overBlock(rotation, Direction.UP, pos, false)
    }

    /**
     * 判断指定旋转是否命中目标方块或指定方块面。
     *
     * @param rotation   旋转角
     * @param pos        目标位置
     * @param enumFacing 预期命中的方块面
     * @return 判断结果
     */
    context(nn: NonNullContext)
    fun overBlock(rotation: Rotation, pos: BlockPos, enumFacing: Direction): Boolean {
        return overBlock(rotation, enumFacing, pos, true)
    }

}

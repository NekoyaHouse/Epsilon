package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.math.MathUtils
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.awt.Color
import kotlin.math.*

object SafeAnchor : Module("Safe Anchor", Category.COMBAT) {

    private enum class BlockMode {
        Obsidian,
        GlowStone,
    }

    private enum class Step {
        AIM_PLACE_ANCHOR_GROUND,
        AIM_CHARGE_ANCHOR,
        AIM_PLACE_GLOW_SHIELD_GROUND,
        AIM_FINAL_ANCHOR,
    }

    private val activateKey by keybindSetting("Activate Key", KeybindUtils.NONE)
    private val holdRepeat by boolSetting("Hold Repeat", true)
    private val repeatDelay by intSetting("Repeat Delay", 100, 0..1000, 10, { holdRepeat })
    private val minSwitchDelay by intSetting("Min Switch Delay", 60, 0..1000, 5)
    private val maxSwitchDelay by intSetting("Max Switch Delay", 80, 0..1000, 5)
    private val blockMode by enumSetting("Block Mode", BlockMode.GlowStone)
    private val strictRaytrace by boolSetting("Strict Raytrace", true)
    private val swingHand by boolSetting("Swing Hand", true)
    private val render by boolSetting("Render", true)
    private val fade by boolSetting("Fade", true, { render })
    private val fadeTime by intSetting("Fade Time", 500, 0..3000, 50, { render })
    private val shrink by boolSetting("Shrink", false, { render })
    private val sideColor by colorSetting("Side Color", Color(255, 183, 197, 100), visible = { render })
    private val lineColor by colorSetting("Line Color", Color(255, 105, 180), visible = { render })
    private val lineWidth by doubleSetting("Line Width", 2.0, 1.0..3.0, 0.5)

    private var skip = false

    private var holding = false
    private var running = false
    private var step = Step.AIM_PLACE_ANCHOR_GROUND
    private val stepTimer = TickTimer()
    private val repeatTimer = TickTimer()
    private var currentDelayMs = 0

    private var aimHit: BlockHitResult? = null
    private var anchorPos: BlockPos? = null
    private var glowShieldPos: BlockPos? = null

    private val renderBoxes: MutableList<RenderInfo> = ArrayList()

    init {
        onDisable {
            stop()
        }

        handler<GameLeftEvent> {
            stop()
        }

        handler<LevelUpdateEvent> {
            stop()
        }

        handler<RespawnEvent> {
            stop()
        }

        handler<KeyPressEvent> { event ->
            handleTrigger(event.getKey(), event.action)
        }

        handler<MousePressEvent> { event ->
            handleTrigger(KeybindUtils.encodeMouseButton(event.button), event.action)
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.HIGH) {
            if (!running) return@safeEventHandler
            val hit = aimHit ?: return@safeEventHandler
            RotationManager.setRotations(RotationUtils.calculate(hit.location), 360.0, RotationPriority.High)
        }

        safeEventHandler<ClientTickEvent.Pre> {
            if (mc.gui.screen() != null) {
                stop()
                return@safeEventHandler
            }

            if (!running) {
                if (!holdRepeat || !holding) return@safeEventHandler
                if (activateKey == KeybindUtils.NONE || !KeybindUtils.isPressed(activateKey)) {
                    holding = false
                    return@safeEventHandler
                }
                if (repeatTimer.tick(repeatDelay)) {
                    start()
                }
                if (!running) return@safeEventHandler
            }

            var executed = 0
            while (running && stepTimer.tick(currentDelayMs) && executed < 8) {
                doOneStep()

                executed++

                currentDelayMs = MathUtils.getRandom(
                    minOf(minSwitchDelay, maxSwitchDelay),
                    maxOf(minSwitchDelay, maxSwitchDelay)
                )

                stepTimer.reset()

                if (currentDelayMs > 0) break
            }
        }

        handler<Render3DEvent>(alwaysListening = true) { event ->
            if (!render || renderBoxes.isEmpty()) return@handler

            val time = System.currentTimeMillis()
            val fadeMillis = fadeTime.toLong()

            renderBoxes.removeAll { box -> time - box.startTime > fadeMillis }

            for (box in renderBoxes) {
                val progress = ((time - box.startTime).toFloat() / fadeMillis).coerceIn(0.0f, 1.0f)

                val remainingProgress = (1.0f - Easing.EASE_IN_OUT_EXPO.function.apply(progress)).coerceIn(0.0f, 1.0f)
                val scale = if (box.shrink) remainingProgress.toDouble() else 1.0
                val alphaFactor = if (box.fade) remainingProgress else 1.0f

                val boxSideColor = box.sideColor
                val boxLineColor = box.lineColor

                val side = Color(
                    boxSideColor.red, boxSideColor.green, boxSideColor.blue,
                    (boxSideColor.alpha * alphaFactor).toInt()
                )
                val line = Color(
                    boxLineColor.red, boxLineColor.green, boxLineColor.blue,
                    (boxLineColor.alpha * alphaFactor).toInt()
                )

                var renderBox = box.aabb
                if (box.shrink) {
                    renderBox = AABB.ofSize(
                        renderBox.center,
                        renderBox.xsize * scale,
                        renderBox.ysize * scale,
                        renderBox.zsize * scale
                    )
                }

                event.renderer.box(renderBox, side, line, box.lineWidth)
            }
        }
    }

    private fun handleTrigger(key: Int, action: Int) {
        if (activateKey == KeybindUtils.NONE || key != activateKey) return
        if (action == InputConstants.RELEASE) {
            holding = false
            return
        }
        if (action != InputConstants.PRESS) return
        if (mc.gui.screen() != null) return
        holding = true
        if (!running) {
            runSafe { start() }
        }
    }

    private fun NonNullContext.start() {
        if (!ensureSlots()) return

        running = true
        step = Step.AIM_PLACE_ANCHOR_GROUND
        aimHit = null
        anchorPos = null
        glowShieldPos = null
        skip = true
        currentDelayMs = 0
        stepTimer.reset()
    }

    private fun finishCycle(waitRepeat: Boolean = true) {
        running = false
        skip = false
        aimHit = null
        anchorPos = null
        glowShieldPos = null
        if (waitRepeat) {
            repeatTimer.reset()
        }
    }

    private fun stop() {
        holding = false
        finishCycle(waitRepeat = false)
    }

    private fun NonNullContext.ensureSlots(): Boolean =
        InvUtils.findInHotbarNoOffhand(Items.RESPAWN_ANCHOR).found() &&
                InvUtils.findInHotbarNoOffhand(Items.GLOWSTONE).found()

    private fun NonNullContext.swapToItem(item: Item): Boolean {
        val result = InvUtils.findInHotbarNoOffhand(item)
        if (!result.found()) return false
        InvUtils.swap(result.slot, false)
        return true
    }

    private fun NonNullContext.setAim(hit: BlockHitResult) {
        aimHit = hit
        RotationManager.setRotations(RotationUtils.calculate(hit.location), 360.0, RotationPriority.High)
    }

    private fun NonNullContext.raycastFromEye(reach: Double): BlockHitResult {
        val eye = player.eyePosition
        val look = player.getViewVector(1.0f)
        val end = eye.add(look.scale(reach))
        return level.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
    }

    private fun NonNullContext.findVisibleFaceHit(pos: BlockPos, face: Direction): BlockHitResult? {
        val eye = player.eyePosition
        val reach = player.blockInteractionRange()
        return if (strictRaytrace) {
            findVisibleFaceHitStrict(eye, pos, face, reach)
        } else {
            findVisibleFaceHitLegacy(eye, pos, face, reach)
        }
    }

    private fun NonNullContext.findAnyVisibleHitOnBlock(pos: BlockPos, preferred: Direction): BlockHitResult? {
        val order = arrayOf(
            preferred,
            preferred.opposite,
            Direction.UP, Direction.DOWN,
            Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST,
        )

        for (dir in order) {
            val hit = findVisibleFaceHit(pos, dir)
            if (hit != null) return hit
        }
        return null
    }

    private fun NonNullContext.buildPlacementHit(targetPos: BlockPos): BlockHitResult? {
        val state = level.getBlockState(targetPos)
        if (!canReplace(state)) return null

        val down = targetPos.below()
        if (!level.getBlockState(down).canBeReplaced()) {
            return directFaceHit(down, Direction.UP)
        }

        val preferred = faceTowardPlayer(targetPos)
        val order = arrayOf(
            preferred, preferred.opposite,
            Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST,
            Direction.UP, Direction.DOWN,
        )

        for (dir in order) {
            val neighbor = targetPos.relative(dir)
            if (level.getBlockState(neighbor).canBeReplaced()) continue
            return directFaceHit(neighbor, dir.opposite)
        }

        return null
    }

    private fun NonNullContext.faceTowardPlayer(pos: BlockPos): Direction {
        val eye = player.eyePosition
        val center = Vec3.atCenterOf(pos)
        val dx = eye.x - center.x
        val dz = eye.z - center.z
        return if (abs(dx) > abs(dz)) {
            if (dx > 0.0) Direction.EAST else Direction.WEST
        } else {
            if (dz > 0.0) Direction.SOUTH else Direction.NORTH
        }
    }

    private fun directFaceHit(pos: BlockPos, face: Direction): BlockHitResult {
        val eps = 1e-4
        var x = pos.x + 0.5
        var y = pos.y + 0.5
        var z = pos.z + 0.5

        when (face) {
            Direction.UP -> y = pos.y + 1.0 - eps
            Direction.DOWN -> y = pos.y + eps
            Direction.SOUTH -> z = pos.z + 1.0 - eps
            Direction.NORTH -> z = pos.z + eps
            Direction.EAST -> x = pos.x + 1.0 - eps
            Direction.WEST -> x = pos.x + eps
        }

        return BlockHitResult(Vec3(x, y, z), face, pos, false)
    }

    private fun NonNullContext.interact(hit: BlockHitResult, renderPos: BlockPos? = null) {
        val result = gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit)
        if (result.consumesAction()) {
            SwingMode.of(swingHand).interactSwing(InteractionHand.MAIN_HAND)
            if (render && renderPos != null && result.consumesAction()) {
                renderBoxes.add(
                    RenderInfo(
                        AABB(renderPos),
                        lineColor,
                        sideColor,
                        lineWidth.toFloat(),
                        System.currentTimeMillis(),
                        fade,
                        shrink,
                    )
                )
            }
        }
    }

    private fun canReplace(state: BlockState): Boolean =
        state.isAir || state.canBeReplaced() || state.`is`(Blocks.FIRE) || state.`is`(Blocks.SOUL_FIRE)

    private fun NonNullContext.bestGroundShieldPos(self: Player, anchor: BlockPos): BlockPos? {
        val explosionPos = Vec3.atCenterOf(anchor)
        val selfPos = self.position()
        val selfBox = self.boundingBox
        val shieldState = when (blockMode) {
            BlockMode.Obsidian -> Blocks.OBSIDIAN.defaultBlockState()
            BlockMode.GlowStone -> Blocks.GLOWSTONE.defaultBlockState()
        }

        val currentDamage = DamageUtils.explosionDamage(
            self,
            selfPos,
            selfBox,
            explosionPos,
            10.0f,
            DamageUtils.getOverridingHitFactory(anchor, Blocks.AIR.defaultBlockState()),
        )
        if (currentDamage <= 0.0f) return null

        var best: BlockPos? = null
        var bestDamage = currentDamage
        var bestDistance = Double.POSITIVE_INFINITY

        for (dx in -2..2) {
            for (dz in -2..2) {
                val distSq = dx * dx + dz * dz
                if (distSq == 0 || distSq > 4) continue

                val candidate = anchor.offset(dx, 0, dz)
                if (!canReplace(level.getBlockState(candidate))) continue
                if (selfBox.intersects(
                        candidate.x.toDouble(), candidate.y.toDouble(), candidate.z.toDouble(),
                        candidate.x + 1.0, candidate.y + 1.0, candidate.z + 1.0,
                    )
                ) continue
                if (buildPlacementHit(candidate) == null) continue

                val damage = DamageUtils.explosionDamage(
                    self,
                    selfPos,
                    selfBox,
                    explosionPos,
                    10.0f,
                    DamageUtils.dualOverrideFactory(anchor, candidate, shieldState),
                )
                if (damage >= currentDamage - 0.01f) continue

                val playerDistance = self.distanceToSqr(Vec3.atCenterOf(candidate))
                if (damage < bestDamage - 0.01f ||
                    (abs(damage - bestDamage) <= 0.01f && playerDistance < bestDistance)
                ) {
                    bestDamage = damage
                    bestDistance = playerDistance
                    best = candidate
                }
            }
        }

        return best
    }

    private fun NonNullContext.pickAnchorInteractHit(anchor: BlockPos): BlockHitResult? {
        if (!strictRaytrace) {
            return findAnyVisibleHitOnBlock(anchor, faceTowardPlayer(anchor))
        }

        findVisibleFaceHit(anchor, Direction.UP)?.let { return it }

        val preferred = faceTowardPlayer(anchor)
        findVisibleFaceHit(anchor, preferred)?.let { return it }

        return findAnyVisibleHitOnBlock(anchor, preferred)
    }

    private fun NonNullContext.doOneStep() {
        if (!ensureSlots()) {
            finishCycle(waitRepeat = false)
            return
        }

        when (step) {
            Step.AIM_PLACE_ANCHOR_GROUND -> {
                val bhr = raycastFromEye(player.blockInteractionRange())
                if (bhr.type != HitResult.Type.BLOCK) {
                    finishCycle(waitRepeat = false)
                    return
                }

                val hitPos = bhr.blockPos
                val hitState = level.getBlockState(hitPos)
                val placePos = if (canReplace(hitState)) hitPos else hitPos.relative(bhr.direction)
                if (!canReplace(level.getBlockState(placePos))) {
                    finishCycle(waitRepeat = false)
                    return
                }

                anchorPos = placePos.immutable()
                val groundHit = buildPlacementHit(anchorPos!!)
                if (groundHit == null) {
                    finishCycle(waitRepeat = false)
                    return
                }

                setAim(groundHit)
                if (!swapToItem(Items.RESPAWN_ANCHOR)) {
                    finishCycle(waitRepeat = false)
                    return
                }
                interact(groundHit, anchorPos)
                step = Step.AIM_CHARGE_ANCHOR
            }

            Step.AIM_CHARGE_ANCHOR -> {
                val anchor = anchorPos ?: run {
                    finishCycle(waitRepeat = false)
                    return
                }

                val hit = pickAnchorInteractHit(anchor) ?: run {
                    finishCycle(waitRepeat = false)
                    return
                }

                setAim(hit)
                glowShieldPos = bestGroundShieldPos(player, anchor)

                if (!swapToItem(Items.GLOWSTONE)) {
                    finishCycle(waitRepeat = false)
                    return
                }
                interact(hit)
                step = Step.AIM_PLACE_GLOW_SHIELD_GROUND
            }

            Step.AIM_PLACE_GLOW_SHIELD_GROUND -> {
                if (anchorPos == null) {
                    finishCycle(waitRepeat = false)
                    return
                }

                val shield = glowShieldPos
                if (shield == null || !level.getBlockState(shield).canBeReplaced()) {
                    step = Step.AIM_FINAL_ANCHOR
                    return
                }

                val groundHit = buildPlacementHit(shield)
                if (groundHit == null) {
                    step = Step.AIM_FINAL_ANCHOR
                    return
                }

                val shieldItem = when (blockMode) {
                    BlockMode.Obsidian -> Items.OBSIDIAN
                    BlockMode.GlowStone -> Items.GLOWSTONE
                }

                if (!swapToItem(shieldItem)) {
                    step = Step.AIM_FINAL_ANCHOR
                    return
                }

                setAim(groundHit)
                interact(groundHit, shield)
                step = Step.AIM_FINAL_ANCHOR
            }

            Step.AIM_FINAL_ANCHOR -> {
                val anchor = anchorPos ?: run {
                    finishCycle(waitRepeat = false)
                    return
                }

                val hit = pickAnchorInteractHit(anchor) ?: run {
                    finishCycle(waitRepeat = false)
                    return
                }

                setAim(hit)
                if (swapToItem(Items.RESPAWN_ANCHOR)) {
                    interact(hit)
                }
                finishCycle(waitRepeat = true)
            }
        }
    }

    private fun NonNullContext.findVisibleFaceHitLegacy(
        eye: Vec3,
        pos: BlockPos,
        face: Direction,
        maxDist: Double,
    ): BlockHitResult? {
        val shape = level.getBlockState(pos).getShape(level, pos)
        val boxes = shape.toAabbs().ifEmpty { listOf(AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)) }
        val maxDistSq = maxDist * maxDist

        for (localBox in boxes) {
            for (localPoint in samplePointsOnFaceExpandLegacy(localBox, face)) {
                val target = localPoint.add(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
                if (eye.distanceToSqr(target) > maxDistSq) continue

                val hr = level.clip(ClipContext(eye, target, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
                if (hr.type != HitResult.Type.BLOCK) continue
                if (hr.blockPos != pos || hr.direction != face) continue

                return hr
            }
        }

        return null
    }

    private fun NonNullContext.findVisibleFaceHitStrict(
        eye: Vec3,
        pos: BlockPos,
        face: Direction,
        maxDist: Double,
    ): BlockHitResult? {
        val shape = level.getBlockState(pos).getShape(level, pos)
        val boxes = shape.toAabbs().ifEmpty { listOf(AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)) }
        val maxDistSq = maxDist * maxDist
        val epsIn = 1e-4

        for (localBox in boxes) {
            for (localPoint in samplePointsOnFaceInside(localBox, face, epsIn)) {
                val target = localPoint.add(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
                if (eye.distanceToSqr(target) > maxDistSq) continue

                val hr = level.clip(ClipContext(eye, target, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
                if (hr.type != HitResult.Type.BLOCK) continue
                if (hr.blockPos != pos) continue

                val fixed = sanitizeHitVec(pos, face, target)
                return BlockHitResult(fixed, face, pos, false)
            }
        }

        return null
    }

    private fun samplePointsOnFaceInside(b: AABB, face: Direction, epsIn: Double): List<Vec3> {
        var x1 = b.minX + 0.1
        var x2 = b.maxX - 0.1
        var y1 = b.minY + 0.1
        var y2 = b.maxY - 0.1
        var z1 = b.minZ + 0.1
        var z2 = b.maxZ - 0.1

        if (x2 <= x1) {
            x1 = b.minX + 1e-4
            x2 = b.maxX - 1e-4
        }
        if (y2 <= y1) {
            y1 = b.minY + 1e-4
            y2 = b.maxY - 1e-4
        }
        if (z2 <= z1) {
            z1 = b.minZ + 1e-4
            z2 = b.maxZ - 1e-4
        }

        val xc = (x1 + x2) * 0.5
        val yc = (y1 + y2) * 0.5
        val zc = (z1 + z2) * 0.5
        val pts = ArrayList<Vec3>(128)

        when (face) {
            Direction.UP, Direction.DOWN -> {
                val yFace = if (face == Direction.UP) b.maxY - epsIn else b.minY + epsIn
                addExpand2D(pts, xc, zc, (x2 - x1) * 0.5, (z2 - z1) * 0.5) { u, v -> Vec3(u, yFace, v) }
            }

            Direction.NORTH, Direction.SOUTH -> {
                val zFace = if (face == Direction.SOUTH) b.maxZ - epsIn else b.minZ + epsIn
                addExpand2D(pts, xc, yc, (x2 - x1) * 0.5, (y2 - y1) * 0.5) { u, v -> Vec3(u, v, zFace) }
            }

            Direction.WEST, Direction.EAST -> {
                val xFace = if (face == Direction.EAST) b.maxX - epsIn else b.minX + epsIn
                addExpand2D(pts, zc, yc, (z2 - z1) * 0.5, (y2 - y1) * 0.5) { u, v -> Vec3(xFace, v, u) }
            }
        }

        return pts
    }

    private fun samplePointsOnFaceExpandLegacy(b: AABB, face: Direction): List<Vec3> {
        var x1 = b.minX + 0.1
        var x2 = b.maxX - 0.1
        var y1 = b.minY + 0.1
        var y2 = b.maxY - 0.1
        var z1 = b.minZ + 0.1
        var z2 = b.maxZ - 0.1

        if (x2 <= x1) {
            x1 = b.minX + 1e-4
            x2 = b.maxX - 1e-4
        }
        if (y2 <= y1) {
            y1 = b.minY + 1e-4
            y2 = b.maxY - 1e-4
        }
        if (z2 <= z1) {
            z1 = b.minZ + 1e-4
            z2 = b.maxZ - 1e-4
        }

        val xc = (x1 + x2) * 0.5
        val yc = (y1 + y2) * 0.5
        val zc = (z1 + z2) * 0.5
        val pts = ArrayList<Vec3>(128)

        when (face) {
            Direction.UP, Direction.DOWN -> {
                val y = if (face == Direction.UP) y2 else y1
                addExpand2D(pts, xc, zc, (x2 - x1) * 0.5, (z2 - z1) * 0.5) { u, v -> Vec3(u, y, v) }
            }

            Direction.NORTH, Direction.SOUTH -> {
                val z = if (face == Direction.SOUTH) z2 else z1
                addExpand2D(pts, xc, yc, (x2 - x1) * 0.5, (y2 - y1) * 0.5) { u, v -> Vec3(u, v, z) }
            }

            Direction.WEST, Direction.EAST -> {
                val x = if (face == Direction.EAST) x2 else x1
                addExpand2D(pts, zc, yc, (z2 - z1) * 0.5, (y2 - y1) * 0.5) { u, v -> Vec3(x, v, u) }
            }
        }

        return pts
    }

    private fun sanitizeHitVec(pos: BlockPos, face: Direction, raw: Vec3): Vec3 {
        val eps = 1e-4
        val minX = pos.x + eps
        val maxX = pos.x + 1.0 - eps
        val minY = pos.y + eps
        val maxY = pos.y + 1.0 - eps
        val minZ = pos.z + eps
        val maxZ = pos.z + 1.0 - eps

        var x = raw.x.coerceIn(minX, maxX)
        var y = raw.y.coerceIn(minY, maxY)
        var z = raw.z.coerceIn(minZ, maxZ)

        when (face) {
            Direction.UP -> y = pos.y + 1.0 - eps
            Direction.DOWN -> y = pos.y + eps
            Direction.SOUTH -> z = pos.z + 1.0 - eps
            Direction.NORTH -> z = pos.z + eps
            Direction.EAST -> x = pos.x + 1.0 - eps
            Direction.WEST -> x = pos.x + eps
        }

        return Vec3(x, y, z)
    }

    private inline fun addExpand2D(
        out: MutableList<Vec3>,
        uc: Double,
        vc: Double,
        ru: Double,
        rv: Double,
        mapper: (Double, Double) -> Vec3,
    ) {
        out.add(mapper(uc, vc))
        val rMax = minOf(ru, rv)
        var r = 0.05
        while (r <= rMax + 1e-9) {
            val n = maxOf(8, ceil((2.0 * PI * r) / 0.05).toInt())
            for (i in 0 until n) {
                val angle = (2.0 * PI) * (i.toDouble() / n.toDouble())
                val u = uc + cos(angle) * minOf(r, ru)
                val v = vc + sin(angle) * minOf(r, rv)
                out.add(mapper(u, v))
            }
            r += 0.05
        }
    }

    private data class RenderInfo(
        val aabb: AABB,
        val lineColor: Color,
        val sideColor: Color,
        val lineWidth: Float,
        val startTime: Long,
        val fade: Boolean,
        val shrink: Boolean,
    )

}

package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.graphics.schedulers.render3d.Render3DScheduler
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafeOrFalse
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.kernel.render.WireframeEntityRenderer
import com.github.epsilon.kernel.render.animation.PlacementAnimation
import com.github.epsilon.managers.CombatManager
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.managers.InteractionManager.C03Type
import com.github.epsilon.managers.InteractionManager.Interactions
import com.github.epsilon.managers.InteractionManager.SwitchMode
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.movement.Blink
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.attribute.EnvironmentAttributes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.player.Input
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.RespawnAnchorBlock
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.awt.Color
import java.util.Locale
import kotlin.math.abs

/**
 * Adapted from OpenHachimi's AutoAnchor:
 * https://github.com/lovelisy/OpenHachimi/blob/main/src/main/java/pw/hachimi/client/module/combat/AutoAnchor.java
 * World reads, damage calculation and interaction batches stay on the client thread. No worker
 * retains live entities or block states across ticks, world changes or module activations.
 */
@CombatManager.CombatModule
object AutoAnchor : Module("Auto Anchor", Category.COMBAT, modulePriority = 90) {
    private enum class Swap { Screen, Hotbar, Pick }
    private enum class RenderMode { Off, Single, Multi }
    private enum class RotationMode { Off, Silent, C03 }

    private val general = settingGroup("General")
    private val targeting = settingGroup("Targeting")
    private val calculation = settingGroup("Calculation")
    private val rendering = settingGroup("Render")

    private val rotationMode by enumSetting("Rotation Mode", RotationMode.Silent).group(general)
    private val c03Mode by enumSetting("C03 Mode", C03Type.PosRot, { rotationMode == RotationMode.C03 }).group(general)
    private val yawSpeed by doubleSetting("Yaw Speed", 180.0, 5.0..180.0, 5.0, { rotationMode == RotationMode.Silent }).group(general)
    private val airPlace by boolSetting("Air Place", false).group(general)
    private val placeSwitch by enumSetting("Place Switch", Swap.Hotbar).group(general)
    private val explodeSwitch by enumSetting("Explode Switch", Swap.Hotbar).group(general)
    private val placeRange by doubleSetting("Place Range", 4.5, 0.0..6.0, 0.1).group(general)
    private val breakCrystal by boolSetting("Break Crystal", true).group(general)
    private val breakRange by doubleSetting("Break Range", 3.0, 0.0..6.0, 0.1, { breakCrystal }).group(general)
    private val placeEnabled by boolSetting("Place", true).group(general)
    private val spamPlace by boolSetting("Spam Place", true, { placeEnabled }).group(general)
    private val detectMining by boolSetting("Detect Mining", true, { placeEnabled && spamPlace }).group(general)
    private val placeDelay by doubleSetting("Place Delay", 18.0, 0.1..1000.0, 0.1).group(general)
    private val pauseOnUse by boolSetting("Pause On Use", true).group(general)
    private val pauseOnMine by boolSetting("Pause On Mine", true).group(general)

    private val enemyRange by doubleSetting("Enemy Range", 10.0, 1.0..13.0, 0.5).group(targeting)
    private val players by boolSetting("Players", true).group(targeting)
    private val monsters by boolSetting("Monsters", false).group(targeting)
    private val neutrals by boolSetting("Neutrals", false).group(targeting)
    private val animals by boolSetting("Animals", false).group(targeting)
    private val ignoreNakeds by boolSetting("Ignore Nakeds", false).group(targeting)

    private val assumeBestArmor by boolSetting("Assume Best Armor", false).group(calculation)
    private val minDamage by doubleSetting("Min Damage", 4.0, 1.0..10.0, 0.1).group(calculation)
    private val maxLocalDamage by doubleSetting("Max Local Damage", 12.0, 4.0..20.0, 0.1).group(calculation)
    private val damageRatio by doubleSetting("Damage Ratio", 1.2, 0.1..2.0, 0.1).group(calculation)
    private val safety by boolSetting("Safety", true).group(calculation)
    private val blockDestruction by boolSetting("Block Destruction", false).group(calculation)
    private val selfExtrapolate by boolSetting("Self Extrapolate", false).group(calculation)
    private val extrapolationTicks by intSetting("Extrapolation Ticks", 0, 0..10, 1).group(calculation)

    private val render by boolSetting("Render", true).group(rendering)
    private val anchorRenderColor by colorSetting(
        "Anchor Render Color", Color(255, 140, 180), allowAlpha = false, visible = { render }
    ).group(rendering)
    private val filledAlpha by intSetting("Filled Alpha", 63, 0..255, 1, { render }).group(rendering)
    private val outlineAlpha by intSetting("Outline Alpha", 200, 0..255, 1, { render }).group(rendering)
    private val targetDamage by boolSetting("Target Damage", true, { render }).group(rendering)
    private val selfDamage by boolSetting("Self Damage", true, { render }).group(rendering)
    private val targetChams by enumSetting("Target Chams", RenderMode.Single, { render }).group(rendering)
    private val chamsAlpha by intSetting("Chams Alpha", 64, 0..255, 1, { render && targetChams != RenderMode.Off }).group(rendering)
    private val renderPredict by enumSetting("Render Predict", RenderMode.Single, { render }).group(rendering)
    private val movingLength by intSetting("Moving Length", 400, 0..1000, 50, { render }).group(rendering)
    private val fadeLength by intSetting("Fade Length", 200, 0..1000, 50, { render }).group(rendering)

    private data class Choice(val pos: BlockPos, val target: LivingEntity, val damage: Double, val self: Double)
    private data class Target(val entity: LivingEntity, val bounds: AABB)
    private data class Mining(val pos: BlockPos, val updated: Long)

    private var choice: Choice? = null
    private var lastAction = 0L
    private val miners = HashMap<Int, Mining>()
    private val placementRenderer = PlacementAnimation<Choice>()
    private var renderTargets = emptyList<Target>()

    init {
        onEnable(::resetState)
        onDisable(::resetState)
        handler<GameLeftEvent> { resetState() }
        handler<LevelUpdateEvent> { resetState() }
        handler<RespawnEvent> { resetState() }

        safeEventHandler<PacketEvent.ReceiveMain> { event ->
            val packet = event.packet as? ClientboundBlockDestructionPacket ?: return@safeEventHandler
            if (packet.progress in 0..9) miners[packet.id] = Mining(packet.pos, now())
            else miners.remove(packet.id)
        }

        safeEventHandler<PlayerTickEvent.Pre> { event ->
            if (event.isCancelled || !canAct()) {
                choice = null
                return@safeEventHandler
            }
            // Evaluate at dispatch so higher-priority modules' inventory/world changes are visible.
            InteractionManager.recordInteractions {
                if (!canAct()) {
                    choice = null
                    return@recordInteractions
                }
                if (now() - lastAction < placeDelay) return@recordInteractions
                miners.entries.removeIf { now() - it.value.updated > 5000L }
                choice = findChoice()
                val selected = choice ?: return@recordInteractions
                if (!CombatManager.isOnTopPriority(this@AutoAnchor)) return@recordInteractions
                if (execute(selected)) lastAction = now()
            }
        }

        safeEventHandler<Render3DEvent> { event ->
            val placement = choice.takeIf { render && canAct() && CombatManager.isOnTopPriority(this@AutoAnchor) }
            val targets = if (placement != null) renderTargets else emptyList()
            val chosen = targets.firstOrNull { it.entity === placement?.target }
            val color = anchorRenderColor
            for (target in renderTargets(renderPredict, targets, chosen)) {
                if (extrapolationTicks == 0 || !target.entity.isAlive) continue
                val start = target.entity.getPosition(mc.deltaTracker.getGameTimeDeltaPartialTick(true))
                val end = start.add(target.bounds.center.subtract(target.entity.boundingBox.center))
                Render3DScheduler.addLine(start, end, Color.GREEN, 2f)
                Render3DScheduler.addLine(end, end.add(0.0, target.entity.eyeHeight.toDouble(), 0.0), Color.GREEN, 2f)
            }
            val highlighted = renderTargets(targetChams, targets, chosen).filter { it.entity.isAlive }
            if (chamsAlpha > 0 && highlighted.isNotEmpty()) {
                val tint = withAlpha(color, chamsAlpha)
                WireframeEntityRenderer.beginBatch(event.poseStack, throughWalls = true)
                try {
                    for (target in highlighted) {
                        WireframeEntityRenderer.render(event.poseStack, target.entity, 1.0, tint, withAlpha(tint, 0), 1f)
                    }
                } finally {
                    WireframeEntityRenderer.endBatch()
                }
            }
            placementRenderer.update(placement, placement?.pos, movingLength, fadeLength)
            val position = placementRenderer.position ?: return@safeEventHandler
            val scale = placementRenderer.scale
            if (!render || scale <= 0f) return@safeEventHandler
            val box = AABB.ofSize(position, scale.toDouble(), scale.toDouble(), scale.toDouble())
            if (filledAlpha > 0) Render3DScheduler.addFilledBox(box, withAlpha(color, (filledAlpha * scale).toInt()))
            if (outlineAlpha > 0) Render3DScheduler.addOutlineBox(box, withAlpha(color, (outlineAlpha * scale).toInt()))
        }

        handler<Render2DEvent.Level> { event ->
            val selected = placementRenderer.choice ?: return@handler
            val position = placementRenderer.position ?: return@handler
            val scale = placementRenderer.scale
            if (!render || scale <= 0f || !targetDamage && !selfDamage) return@handler
            val text = when {
                targetDamage && selfDamage -> String.format(Locale.ROOT, "%.1f / %.1f", selected.damage, selected.self)
                targetDamage -> String.format(Locale.ROOT, "%.1f", selected.damage)
                else -> String.format(Locale.ROOT, "%.1f", selected.self)
            }
            val point = WorldToScreen.calcWorld2Screen(position) ?: return@handler
            val width = event.textMetrics.getWidth(text, 1f)
            event.canvas.addText(text, point.x - width / 2, point.y, 1f, withAlpha(Color.WHITE, (255 * scale).toInt()))
        }
    }

    override fun getInfo(): String? = choice?.target?.name?.string

    override fun isActive(): Boolean = isEnabled && choice != null && runSafeOrFalse { canAct() }

    private fun NonNullContext.canAct(): Boolean =
        player.isAlive && !player.isSpectator && !player.isShiftKeyDown && !Blink.isEnabled &&
            mc.gui.screen() == null && player.containerMenu === player.inventoryMenu &&
            player.inventoryMenu.carried.isEmpty && (!pauseOnUse || !player.isUsingItem) &&
            (!pauseOnMine || !gameMode.isDestroying)

    private fun NonNullContext.findChoice(): Choice? {
        val targets = level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(enemyRange)) { entity ->
            entity !== player && entity !== cameraEntity && entity.isAlive && !entity.isDeadOrDying &&
                player.distanceToSqr(entity) <= enemyRange * enemyRange && when (entity) {
                is Player -> players && !entity.isCreative && !entity.isSpectator && !FriendManager.isFriend(entity) &&
                    (!ignoreNakeds || DamageUtils.armorSlots.any { !entity.getItemBySlot(it).isEmpty })
                is NeutralMob -> neutrals
                is Mob -> if (entity.type.category.isFriendly) animals else monsters
                else -> false
            }
        }.map { Target(it, CombatManager.predictBounds(level, it, extrapolationTicks)) }
        renderTargets = targets
        if (targets.isEmpty()) return null
        if (slot(placeSwitch) { !it.isEmpty && it.`is`(Items.GLOWSTONE) } == null) return null
        if (slot(explodeSwitch) { !it.`is`(Items.GLOWSTONE) } == null) return null
        val anchor = slot(placeSwitch) { !it.isEmpty && it.`is`(Items.RESPAWN_ANCHOR) }
        val ownBounds = CombatManager.predictBounds(level, player, if (selfExtrapolate) extrapolationTicks else 0)
        val eye = player.eyePosition
        var best: Choice? = null
        for (mutable in BlockPos.betweenClosed(
            BlockPos.containing(eye.subtract(placeRange + 1, placeRange + 1, placeRange + 1)),
            BlockPos.containing(eye.add(placeRange + 1, placeRange + 1, placeRange + 1))
        )) {
            val pos = mutable.immutable()
            if (!level.isInWorldBounds(pos) || !level.worldBorder.isWithinBounds(pos) ||
                level.chunkSource.getChunk(pos.x shr 4, pos.z shr 4, ChunkStatus.FULL, false) == null || anchorHit(pos) == null ||
                level.environmentAttributes().getValue(EnvironmentAttributes.RESPAWN_ANCHOR_WORKS, pos)) continue
            val state = level.getBlockState(pos)
            if (!state.`is`(Blocks.RESPAWN_ANCHOR) &&
                (!placeEnabled || anchor == null || !canPlace(pos, player.inventory.getItem(anchor)))) continue
            val nearby = targets.filter { it.bounds.center.distanceToSqr(Vec3.atCenterOf(pos)) <= 121.0 }
            if (nearby.isEmpty()) continue
            val ownDamage = anchorDamage(pos, player, ownBounds)
            if (unsafe(ownDamage)) continue
            for (target in nearby) {
                val damage = anchorDamage(pos, target.entity, target.bounds, assumeBestArmor)
                if (damage < minDamage || damage < ownDamage * damageRatio) continue
                val previous = best
                if (previous == null || damage > previous.damage || damage == previous.damage && ownDamage < previous.self) {
                    best = Choice(pos, target.entity, damage, ownDamage)
                }
            }
        }
        return best
    }

    private fun NonNullContext.anchorDamage(pos: BlockPos, entity: LivingEntity, bounds: AABB, bestArmor: Boolean = false): Double =
        DamageUtils.damage(
            level, Vec3.atCenterOf(pos), entity, bounds, ignored = setOf(pos), bestArmor = bestArmor,
            diameter = 10.0, ignoreWeakBlocks = blockDestruction,
            damageSource = level.damageSources().badRespawnPointExplosion(Vec3.atCenterOf(pos))
        )

    private fun NonNullContext.unsafe(damage: Double): Boolean = !player.isCreative &&
        (damage > maxLocalDamage || safety && damage >= player.health + player.absorptionAmount)

    private fun NonNullContext.slot(mode: Swap, predicate: (ItemStack) -> Boolean): Int? =
        (listOf(player.inventory.selectedSlot) + if (mode == Swap.Hotbar) (0..8) else (0..35))
            .firstOrNull { predicate(player.inventory.getItem(it)) }

    private fun switchMode(mode: Swap): SwitchMode = when (mode) {
        Swap.Screen -> SwitchMode.Swap
        Swap.Hotbar -> SwitchMode.Restore
        Swap.Pick -> SwitchMode.Pick
    }

    private fun NonNullContext.anchorHit(pos: BlockPos): BlockHitResult? = Direction.entries.map { face ->
        BlockHitResult(Vec3.atCenterOf(pos).relative(face, 0.5), face, pos, false)
    }.filter { player.eyePosition.distanceToSqr(it.location) <= placeRange * placeRange }
        .minByOrNull { player.eyePosition.distanceToSqr(it.location) }

    private fun NonNullContext.placeHit(pos: BlockPos): BlockHitResult? {
        val normal = Direction.entries.mapNotNull { side ->
            val neighbor = pos.relative(side)
            val state = level.getBlockState(neighbor)
            if (state.canBeReplaced() || !state.fluidState.isEmpty) return@mapNotNull null
            val face = side.opposite
            if (!RotationUtils.isGrimDirection(neighbor, face)) return@mapNotNull null
            val shape = state.getShape(level, neighbor)
            val point = Vec3.atCenterOf(neighbor).relative(face, 0.5)
            val hit = shape.clip(player.eyePosition, point.subtract(face.unitVec3.scale(0.0001)), neighbor)
            hit?.takeIf { it.direction == face && player.eyePosition.distanceToSqr(it.location) <= placeRange * placeRange }
        }.minByOrNull { player.eyePosition.distanceToSqr(it.location) }
        return normal ?: if (airPlace) anchorHit(pos) else null
    }

    private fun NonNullContext.canPlace(pos: BlockPos, stack: ItemStack): Boolean {
        if (!level.getBlockState(pos).canBeReplaced()) return false
        val hit = placeHit(pos) ?: return false
        val context = BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hit)
        if (context.clickedPos != pos || !context.canPlace()) return false
        return level.getEntities(null, AABB(pos)).none { entity ->
            !entity.isRemoved && entity.blocksBuilding && (entity !is EndCrystal || !breakCrystal ||
                player.eyePosition.distanceToSqr(entity.boundingBox.center) > breakRange * breakRange ||
                unsafe(DamageUtils.damage(level, entity.position(), player, ignoreWeakBlocks = blockDestruction)))
        }
    }

    private fun Interactions.execute(selected: Choice): Boolean {
        val pos = selected.pos
        val hit = anchorHit(pos) ?: return false
        val state = level.getBlockState(pos)
        if (!state.`is`(Blocks.RESPAWN_ANCHOR) && !placeAnchor(pos)) return false
        val charges = if (state.`is`(Blocks.RESPAWN_ANCHOR)) state.getValue(RespawnAnchorBlock.CHARGE) else 0
        if (charges == 0 && !useAnchor(hit, placeSwitch) { !it.isEmpty && it.`is`(Items.GLOWSTONE) }) return false
        if (!explode(hit)) return false
        // Spam replacement only applies next to the target's occupied blocks, as in OpenHachimi.
        if (placeEnabled && spamPlace && adjacent(pos, selected.target.boundingBox) && !isMined(pos)) {
            placeAnchor(pos, afterExplosion = true)
        }
        return true
    }

    private fun Interactions.useAnchor(hit: BlockHitResult, mode: Swap, predicate: (ItemStack) -> Boolean): Boolean {
        val selectedSlot = slot(mode, predicate) ?: return false
        return switch(selectedSlot, switchMode(mode)) {
            withRotation(hit.location) { placePacket(hit); swing() }
        } ?: false
    }

    private fun Interactions.explode(hit: BlockHitResult): Boolean {
        val selectedSlot = slot(explodeSwitch) { !it.`is`(Items.GLOWSTONE) } ?: return false
        return switch(selectedSlot, switchMode(explodeSwitch)) {
            // A glowstone offhand makes main-hand interaction PASS on anchors with <4 charges.
            // Exchange hands via the inventory menu, use the non-fuel offhand, then restore both.
            val fuelOffhand = player.offhandItem.`is`(Items.GLOWSTONE)
            val menu = player.inventoryMenu
            val source = menu.slots.indexOfFirst {
                it.container === player.inventory && it.containerSlot == player.inventory.selectedSlot
            }
            if (fuelOffhand && source < 0) return@switch false
            if (fuelOffhand) clickSlot(menu.containerId, source, 40, ContainerInput.SWAP)
            val interacted = try {
                withRotation(hit.location) {
                    val hand = if (fuelOffhand) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
                    placePacket(hit, hand)
                    swing(hand)
                }
            } finally {
                if (fuelOffhand) clickSlot(menu.containerId, source, 40, ContainerInput.SWAP)
            }
            interacted
        } ?: false
    }

    private fun Interactions.placeAnchor(pos: BlockPos, afterExplosion: Boolean = false): Boolean {
        if (!placeEnabled) return false
        val selectedSlot = slot(placeSwitch) { !it.isEmpty && it.`is`(Items.RESPAWN_ANCHOR) } ?: return false
        if (!afterExplosion && !canPlace(pos, player.inventory.getItem(selectedSlot))) return false
        val hit = placeHit(pos) ?: return false
        if (!afterExplosion) {
            for (crystal in level.getEntities(null, AABB(pos)).filterIsInstance<EndCrystal>()) {
                if (!breakCrystal || player.eyePosition.distanceToSqr(crystal.boundingBox.center) > breakRange * breakRange ||
                    unsafe(DamageUtils.damage(level, crystal.position(), player, ignoreWeakBlocks = blockDestruction))) return false
                if (!withRotation(crystal.boundingBox.center) { attack(crystal); swing(attack = true) }) return false
            }
        }
        return switch(selectedSlot, switchMode(placeSwitch)) {
            val input = player.input.keyPresses
            // Placement against containers/anchors needs secondary use; charge/explode must not sneak.
            sendPacket(ServerboundPlayerInputPacket(Input(
                input.forward(), input.backward(), input.left(), input.right(), input.jump(), true, input.sprint()
            )))
            val placed = try {
                withRotation(hit.location) { placePacket(hit); swing() }
            } finally {
                sendPacket(ServerboundPlayerInputPacket(input))
            }
            placed
        } ?: false
    }

    private fun Interactions.withRotation(point: Vec3, action: Interactions.() -> Unit): Boolean {
        val wanted = RotationUtils.calculate(player.eyePosition, point)
        when (rotationMode) {
            RotationMode.Off -> action()
            RotationMode.Silent -> {
                if (!silentRotate(wanted, yawSpeed, RotationPriority.High)) return false
                // As in Zealot, wait for the managed angle to reach the server before interacting.
                val previous = RotationManager.getLastRotation()
                if (abs(Mth.wrapDegrees(previous.yaw - wanted.yaw)) > 2f || abs(previous.pitch - wanted.pitch) > 2f) return false
                action()
            }
            RotationMode.C03 -> c03Rotate(c03Mode, wanted, action)
        }
        return true
    }

    private fun adjacent(pos: BlockPos, bounds: AABB): Boolean = !bounds.intersects(AABB(pos)) &&
        Direction.entries.any { bounds.intersects(AABB(pos.relative(it))) }

    private fun NonNullContext.isMined(pos: BlockPos): Boolean {
        if (!detectMining) return false
        val mining = SpeedMine.packetMiningTargets(level)
        return miners.values.any { it.pos == pos } || mining?.primary == pos || mining?.secondary == pos
    }

    private fun withAlpha(color: Color, alpha: Int): Color = Color(color.red, color.green, color.blue, alpha)

    private fun renderTargets(mode: RenderMode, targets: List<Target>, chosen: Target?): List<Target> = when (mode) {
        RenderMode.Off -> emptyList()
        RenderMode.Single -> listOfNotNull(chosen)
        RenderMode.Multi -> targets
    }

    private fun resetState() {
        choice = null
        lastAction = 0L
        miners.clear()
        placementRenderer.reset()
        renderTargets = emptyList()
    }

    private fun now(): Long = System.nanoTime() / 1_000_000L
}

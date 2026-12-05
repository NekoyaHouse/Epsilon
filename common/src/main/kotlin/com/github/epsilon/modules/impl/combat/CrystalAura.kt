package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.managers.target.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.EquipmentSlotGroup
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

object CrystalAura : Module("Crystal Aura", Category.COMBAT) {

    private enum class AutoSwitchMode {
        Normal,
        Silent,
        None,
    }

    private enum class SupportMode {
        Disabled,
        Accurate,
        Fast,
    }

    private enum class PauseMode {
        Both,
        Place,
        Break,
        None;

        fun matches(process: PauseMode): Boolean = this == process || this == Both
    }

    private val sgGeneral = settingGroup("General")
    private val sgSwitch = settingGroup("Switch")
    private val sgPlace = settingGroup("Place")
    private val sgFacePlace = settingGroup("Face Place")
    private val sgBreak = settingGroup("Break")
    private val sgPause = settingGroup("Pause")

    private val targetRange by doubleSetting("Target Range", 10.0, 0.0..16.0, 0.1).group(sgGeneral)
    private val predictMovement by boolSetting("Predict Movement", false).group(sgGeneral)
    private val minDamage by doubleSetting("Min Damage", 6.0, 0.0..36.0, 0.1).group(sgGeneral)
    private val maxDamage by doubleSetting("Max Damage", 6.0, 0.0..36.0, 0.1).group(sgGeneral)
    private val antiSuicide by boolSetting("Anti Suicide", true).group(sgGeneral)
    private val ignoreNakeds by boolSetting("Ignore Nakeds", false).group(sgGeneral)
    private val entities by entityTypeListSetting(
        "Entities",
        listOf(EntityTypes.PLAYER, EntityTypes.WARDEN, EntityTypes.WITHER),
    ).group(sgGeneral)
    private val swingMode by enumSetting("Swing Mode", SwingMode.Both).group(sgGeneral)

    private val autoSwitch by enumSetting("Auto Switch", AutoSwitchMode.Normal).group(sgSwitch)
    private val switchDelay by intSetting(
        "Switch Delay",
        0,
        0..20,
        1,
    ).group(sgSwitch)
    private val noGapSwitch by boolSetting(
        "No Gap Switch",
        true,
        { autoSwitch == AutoSwitchMode.Normal },
    ).group(sgSwitch)
    private val noBowSwitch by boolSetting("No Bow Switch", true).group(sgSwitch)
    private val antiWeakness by boolSetting("Anti Weakness", true).group(sgSwitch)

    private val doPlace by boolSetting("Place", true).group(sgPlace)
    private val placeDelay by intSetting("Place Delay", 0, 0..20, 1).group(sgPlace)
    private val placeRange by doubleSetting("Place Range", 4.5, 0.0..6.0, 0.1).group(sgPlace)
    private val placeWallsRange by doubleSetting("Walls Range", 4.5, 0.0..6.0, 0.1).group(sgPlace)
    private val placement112 by boolSetting("1.12 Placement", false).group(sgPlace)
    private val support by enumSetting("Support", SupportMode.Disabled).group(sgPlace)
    private val supportDelay by intSetting(
        "Support Delay",
        1,
        0..20,
        1,
        { support != SupportMode.Disabled },
    ).group(sgPlace)

    private val facePlace by boolSetting("Face Place", true).group(sgFacePlace)
    private val facePlaceHealth by doubleSetting(
        "Face Place Health",
        8.0,
        1.0..36.0,
        0.5,
        { facePlace },
    ).group(sgFacePlace)
    private val facePlaceDurability by doubleSetting(
        "Face Place Durability",
        2.0,
        1.0..100.0,
        1.0,
        { facePlace },
    ).group(sgFacePlace)
    private val facePlaceArmor by boolSetting(
        "Face Place Missing Armor",
        false,
        { facePlace },
    ).group(sgFacePlace)
    private val forceFacePlace by keybindSetting("Force Face Place", KeybindUtils.NONE).group(sgFacePlace)

    private val doBreak by boolSetting("Break", true).group(sgBreak)
    private val breakDelay by intSetting("Break Delay", 0, 0..20, 1).group(sgBreak)
    private val smartDelay by boolSetting("Smart Delay", false).group(sgBreak)
    private val breakRange by doubleSetting("Break Range", 4.5, 0.0..6.0, 0.1).group(sgBreak)
    private val breakWallsRange by doubleSetting("Walls Range", 4.5, 0.0..6.0, 0.1).group(sgBreak)
    private val onlyBreakOwn by boolSetting("Only Own", false).group(sgBreak)
    private val breakAttempts by intSetting("Break Attempts", 2, 1..5, 1).group(sgBreak)
    private val ticksExisted by intSetting("Ticks Existed", 0, 0..100, 1).group(sgBreak)
    private val attackFrequency by intSetting("Attack Frequency", 25, 1..30, 1).group(sgBreak)
    private val fastBreak by boolSetting("Fast Break", true).group(sgBreak)

    private val pauseOnUse by enumSetting("Pause On Use", PauseMode.Place).group(sgPause)
    private val pauseOnMine by enumSetting("Pause On Mine", PauseMode.None).group(sgPause)
    private val pauseModules by stringListSetting("Pause Modules", emptyList()).group(sgPause)
    private val pauseHealth by doubleSetting("Pause Health", 5.0, 0.0..36.0, 0.5).group(sgPause)

    private var mainItem: Item = Items.AIR
    private var offItem: Item = Items.AIR

    private var breakTimer = 0
    private var placeTimer = 0
    private var switchTimer = 0
    private var ticksPassed = 0
    private val targets = ArrayList<LivingEntity>()

    private val scanPos = BlockPos.MutableBlockPos()
    private val placedCrystals = IntOpenHashSet()
    private var placing = false
    private var placingTimer = 0
    private val placingCrystalBlockPos = BlockPos.MutableBlockPos()

    private val removed = IntOpenHashSet()
    private val attemptedBreaks = Int2IntOpenHashMap()
    private val waitingToExplode = Int2IntOpenHashMap()
    private var attacks = 0

    private var bestTarget: LivingEntity? = null
    private var bestTargetDamage = 0.0
    private var bestTargetTimer = 0

    override fun getInfo(): String? {
        return if (bestTarget != null && bestTargetTimer > 0) {
            bestTarget?.displayName?.string
        } else {
            null
        }
    }

    init {
        onEnable {
            breakTimer = 0
            placeTimer = 0
            switchTimer = 0
            ticksPassed = 0
            attacks = 0
            placing = false
            placingTimer = 0
            mainItem = Items.AIR
            offItem = Items.AIR
            bestTarget = null
            bestTargetDamage = 0.0
            bestTargetTimer = 0
        }

        onDisable {
            targets.clear()
            placedCrystals.clear()
            attemptedBreaks.clear()
            waitingToExplode.clear()
            removed.clear()
            bestTarget = null
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.HIGH) {
            if (placing) {
                if (placingTimer > 0) {
                    placingTimer--
                } else {
                    placing = false
                }
            }

            if (ticksPassed < 20) {
                ticksPassed++
            } else {
                ticksPassed = 0
                attacks = 0
            }

            if (bestTargetTimer > 0) {
                bestTargetTimer--
            }
            bestTargetDamage = 0.0

            if (breakTimer > 0) breakTimer--
            if (placeTimer > 0) placeTimer--
            if (switchTimer > 0) switchTimer--

            mainItem = player.mainHandItem.item
            offItem = player.offhandItem.item

            val iterator = waitingToExplode.keys.iterator()
            while (iterator.hasNext()) {
                val id = iterator.nextInt()
                val ticks = waitingToExplode.get(id)

                if (ticks > 3) {
                    iterator.remove()
                    removed.remove(id)
                } else {
                    waitingToExplode.put(id, ticks + 1)
                }
            }

            findTargets()

            if (targets.isNotEmpty()) {
                doBreakCrystal()
                doPlaceCrystal()
            }
        }

        safeEventHandler<ClientEntityEvent.Added> { event ->
            val crystal = event.entity as? EndCrystal ?: return@safeEventHandler

            if (placing && crystal.blockPosition() == placingCrystalBlockPos) {
                placing = false
                placingTimer = 0
                placedCrystals.add(crystal.id)
            }

            if (fastBreak && attacks < attackFrequency) {
                val damage = getBreakDamage(crystal, true)
                if (damage > minDamage) {
                    doBreakCrystal(crystal)
                }
            }
        }

        safeEventHandler<ClientEntityEvent.Removed> { event ->
            val crystal = event.entity as? EndCrystal ?: return@safeEventHandler

            placedCrystals.remove(crystal.id)
            removed.remove(crystal.id)
            waitingToExplode.remove(crystal.id)
        }

        safeEventHandler<PacketEvent.Send> { event ->
            if (event.packet is ServerboundSetCarriedItemPacket) {
                switchTimer = switchDelay
            }
        }
    }

    private fun NonNullContext.doBreakCrystal() {
        if (!doBreak || breakTimer > 0 || switchTimer > 0 || attacks >= attackFrequency) {
            return
        }
        if (shouldPause(PauseMode.Break)) return

        var bestDamage = 0f
        var crystal: Entity? = null

        for (entity in level.entitiesForRendering()) {
            val damage = getBreakDamage(entity, true)
            if (damage > bestDamage) {
                bestDamage = damage
                crystal = entity
            }
        }

        if (crystal != null) {
            doBreakCrystal(crystal)
        }
    }

    private fun NonNullContext.getBreakDamage(entity: Entity, checkCrystalAge: Boolean): Float {
        if (entity !is EndCrystal) return 0f
        if (onlyBreakOwn && !placedCrystals.contains(entity.id)) return 0f
        if (removed.contains(entity.id)) return 0f
        if (attemptedBreaks.get(entity.id) > breakAttempts) return 0f
        if (checkCrystalAge && entity.tickCount < ticksExisted) return 0f
        if (isOutOfRange(entity.position(), entity.blockPosition(), false)) return 0f

        scanPos.set(entity.blockPosition()).move(0, -1, 0)
        val selfDamage = DamageUtils.crystalDamage(
            player,
            entity.position(),
            predictMovement,
            scanPos,
        )
        if (selfDamage > maxDamage || (antiSuicide && selfDamage >= totalHealth(player))) {
            return 0f
        }

        val damage = getDamageToTargets(entity.position(), scanPos, true, false)
        val minimumDamage = if (shouldFacePlace()) min(minDamage, 1.5) else minDamage
        if (damage < minimumDamage) return 0f

        return damage
    }

    private fun NonNullContext.doBreakCrystal(crystal: Entity) {
        if (antiWeakness) {
            val weakness = player.getEffect(MobEffects.WEAKNESS)
            val strength = player.getEffect(MobEffects.STRENGTH)

            if (weakness != null && (strength == null || strength.amplifier <= weakness.amplifier)) {
                if (!isValidWeaknessItem(player.mainHandItem, crystal)) {
                    val item = InvUtils.findInHotbar { stack -> isValidWeaknessItem(stack, crystal) }
                    if (!item.found()) return

                    InvUtils.swap(item.slot, false)
                    switchTimer = 1
                    return
                }
            }
        }

        attackCrystal(crystal)
        breakTimer = breakDelay

        removed.add(crystal.id)
        attemptedBreaks.put(crystal.id, attemptedBreaks.get(crystal.id) + 1)
        waitingToExplode.put(crystal.id, 0)
    }

    private fun NonNullContext.isValidWeaknessItem(itemStack: ItemStack, crystal: Entity): Boolean {
        return DamageUtils.getAttackDamage(player, crystal, itemStack) > 0f
    }

    private fun NonNullContext.attackCrystal(entity: Entity) {
        gameMode.attack(player, entity)
        swingMode.attackSwing(InteractionHand.MAIN_HAND)
        attacks++
    }

    private fun NonNullContext.doPlaceCrystal() {
        if (!doPlace || placeTimer > 0) return
        if (shouldPause(PauseMode.Place)) return
        if (!InvUtils.findInHotbar(Items.END_CRYSTAL).found()) return

        if (autoSwitch != AutoSwitchMode.None) {
            if (noGapSwitch && autoSwitch == AutoSwitchMode.Normal && offItem != Items.END_CRYSTAL) {
                if (
                    mainItem == Items.ENCHANTED_GOLDEN_APPLE ||
                    offItem == Items.ENCHANTED_GOLDEN_APPLE ||
                    mainItem == Items.GOLDEN_APPLE ||
                    offItem == Items.GOLDEN_APPLE
                ) {
                    return
                }
            }
            if (noBowSwitch && (mainItem == Items.BOW || offItem == Items.BOW)) return
        } else if (mainItem != Items.END_CRYSTAL && offItem != Items.END_CRYSTAL) {
            return
        }

        for (entity in level.entitiesForRendering()) {
            if (getBreakDamage(entity, false) > 0f) return
        }

        var bestDamage = 0f
        var bestBlockPos: BlockPos? = null
        var isSupport = support != SupportMode.Disabled

        val radius = ceil(placeRange).toInt()
        val origin = player.blockPosition()

        for (x in origin.x - radius..origin.x + radius) {
            for (y in origin.y - radius..origin.y + radius) {
                for (z in origin.z - radius..origin.z + radius) {
                    val candidate = BlockPos(x, y, z)
                    val blockState = level.getBlockState(candidate)
                    val hasBlock = blockState.`is`(Blocks.BEDROCK) || blockState.`is`(Blocks.OBSIDIAN)
                    if (!hasBlock && (!isSupport || !blockState.canBeReplaced())) continue

                    scanPos.set(candidate).move(0, 1, 0)
                    if (!level.getBlockState(scanPos).isAir) continue

                    if (placement112) {
                        scanPos.move(0, 1, 0)
                        if (!level.getBlockState(scanPos).isAir) continue
                    }

                    val crystalPos = Vec3(x + 0.5, y + 1.0, z + 0.5)
                    scanPos.set(candidate).move(0, 1, 0)
                    if (isOutOfRange(crystalPos, scanPos, true)) continue

                    val selfDamage = DamageUtils.crystalDamage(player, crystalPos, predictMovement, candidate)
                    if (selfDamage > maxDamage || (antiSuicide && selfDamage >= totalHealth(player))) {
                        continue
                    }

                    val damage = getDamageToTargets(
                        crystalPos,
                        candidate,
                        false,
                        !hasBlock && support == SupportMode.Fast,
                    )
                    val minimumDamage = if (shouldFacePlace()) min(minDamage, 1.5) else minDamage
                    if (damage < minimumDamage) continue

                    val placementHeight = if (placement112) 1 else 2
                    val box = AABB(
                        x.toDouble(),
                        y + 1.0,
                        z.toDouble(),
                        x + 1.0,
                        y + placementHeight.toDouble(),
                        z + 1.0,
                    )

                    if (level.getEntities(null as Entity?, box) { entity -> !entity.isSpectator && !removed.contains(entity.id) }.isNotEmpty()) continue

                    if (damage > bestDamage || (isSupport && hasBlock)) {
                        bestDamage = damage
                        bestBlockPos = candidate
                    }

                    if (hasBlock) {
                        isSupport = false
                    }
                }
            }
        }

        val supportBlock = bestBlockPos
        if (bestDamage == 0f || supportBlock == null) return

        val result = getPlaceInfo(supportBlock)
        placeCrystal(result, if (isSupport) supportBlock else null)
        placeTimer += placeDelay
    }

    private fun NonNullContext.getPlaceInfo(blockPos: BlockPos): BlockHitResult {
        val eyePosition = player.eyePosition

        for (side in Direction.entries) {
            val unit = side.unitVec3i
            val rayTraceEnd = Vec3(
                blockPos.x + 0.5 + unit.x * 0.5,
                blockPos.y + 0.5 + unit.y * 0.5,
                blockPos.z + 0.5 + unit.z * 0.5,
            )
            val result = level.clip(
                ClipContext(
                    eyePosition,
                    rayTraceEnd,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    player,
                ),
            )

            if (result.type == HitResult.Type.BLOCK && result.blockPos == blockPos) {
                return result
            }
        }

        val side = if (blockPos.y > eyePosition.y) Direction.DOWN else Direction.UP
        return BlockHitResult(eyePosition, side, blockPos, false)
    }

    private fun NonNullContext.placeCrystal(result: BlockHitResult, supportBlock: BlockPos?) {
        val targetItem = if (supportBlock == null) Items.END_CRYSTAL else Items.OBSIDIAN
        val item = InvUtils.findInHotbar(targetItem)
        if (!item.found()) return

        if (autoSwitch != AutoSwitchMode.None && !item.isOffhand()) {
            InvUtils.swap(item.slot, autoSwitch == AutoSwitchMode.Silent)
        }

        val hand = item.getHand()
        if (supportBlock == null) {
            gameMode.useItemOn(player, hand, result)
            swingMode.interactSwing(hand)

            placing = true
            placingTimer = 4
            placingCrystalBlockPos.set(result.blockPos).move(0, 1, 0)
        } else {
            val supportHit = getPlaceInfo(supportBlock)
            gameMode.useItemOn(player, hand, supportHit)
            swingMode.interactSwing(hand)
            placeTimer += supportDelay

            if (supportDelay == 0) {
                placeCrystal(result, null)
            }
        }

        if (autoSwitch == AutoSwitchMode.Silent) {
            InvUtils.swapBack()
        }
    }

    private fun shouldFacePlace(): Boolean {
        if (!facePlace) return false
        if (KeybindUtils.isPressed(forceFacePlace)) return true

        for (target in targets) {
            if (totalHealth(target) <= facePlaceHealth) return true

            for (slot in EquipmentSlotGroup.ARMOR) {
                val itemStack = target.getItemBySlot(slot)
                if (itemStack.isEmpty) {
                    if (facePlaceArmor) return true
                    continue
                }

                val maxDamage = itemStack.maxDamage
                if (maxDamage <= 0) continue
                val durability = (maxDamage - itemStack.damageValue).toDouble() / maxDamage * 100.0
                if (durability <= facePlaceDurability) return true
            }
        }

        return false
    }

    private fun NonNullContext.shouldPause(process: PauseMode): Boolean {
        if (player.isUsingItem || mc.options.keyUse.isDown) {
            if (pauseOnUse.matches(process)) return true
        }

        if (ModuleManager.getModules().any { it.isEnabled && pauseModules.contains(it.name) }) {
            return true
        }

        if (pauseOnMine.matches(process) && gameMode.isDestroying) return true
        return totalHealth(player) <= pauseHealth
    }

    private fun NonNullContext.isOutOfRange(crystalPos: Vec3, blockPos: BlockPos, place: Boolean): Boolean {
        val result = level.clip(
            ClipContext(
                player.eyePosition,
                crystalPos,
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,
                player,
            ),
        )
        val range = if (result.type != HitResult.Type.BLOCK || result.blockPos != blockPos) {
            if (place) placeWallsRange else breakWallsRange
        } else {
            if (place) placeRange else breakRange
        }

        return player.eyePosition.distanceToSqr(crystalPos) > range * range
    }

    private fun NonNullContext.getNearestTarget(): LivingEntity? {
        var nearestTarget: LivingEntity? = null
        var nearestDistance = Double.MAX_VALUE

        for (target in targets) {
            val distance = target.distanceToSqr(player)
            if (distance < nearestDistance) {
                nearestTarget = target
                nearestDistance = distance
            }
        }

        return nearestTarget
    }

    private fun NonNullContext.getDamageToTargets(
        crystalPos: Vec3,
        obsidianPos: BlockPos,
        breaking: Boolean,
        fast: Boolean,
    ): Float {
        var damage = 0f

        if (fast) {
            val target = getNearestTarget()
            if (target != null && !(smartDelay && breaking && target.hurtTime > 0)) {
                damage = DamageUtils.crystalDamage(target, crystalPos, predictMovement, obsidianPos)
            }
        } else {
            for (target in targets) {
                if (smartDelay && breaking && target.hurtTime > 0) continue

                val targetDamage = DamageUtils.crystalDamage(
                    target,
                    crystalPos,
                    predictMovement,
                    obsidianPos,
                )
                if (targetDamage > bestTargetDamage) {
                    bestTarget = target
                    bestTargetDamage = targetDamage.toDouble()
                    bestTargetTimer = 10
                }
                damage += targetDamage
            }
        }

        return damage
    }

    private fun NonNullContext.findTargets() {
        targets.clear()

        for (entity in level.entitiesForRendering()) {
            if (entity !is LivingEntity) continue

            if (entity is Player) {
                if (entity.abilities.instabuild || entity === player) continue
                if (!entity.isAlive || FriendManager.isFriend(entity) || TargetManager.isSameTeam(entity)) continue

                if (
                    ignoreNakeds &&
                    entity.offhandItem.isEmpty &&
                    entity.mainHandItem.isEmpty &&
                    entity.getItemBySlot(EquipmentSlot.FEET).isEmpty &&
                    entity.getItemBySlot(EquipmentSlot.LEGS).isEmpty &&
                    entity.getItemBySlot(EquipmentSlot.CHEST).isEmpty &&
                    entity.getItemBySlot(EquipmentSlot.HEAD).isEmpty
                ) {
                    continue
                }
            }

            if (entity.type !in entities) continue
            if (entity.distanceToSqr(player) > targetRange * targetRange) continue
            targets.add(entity)
        }
    }

    private fun totalHealth(entity: LivingEntity): Float {
        return entity.health + max(0f, entity.absorptionAmount)
    }

}

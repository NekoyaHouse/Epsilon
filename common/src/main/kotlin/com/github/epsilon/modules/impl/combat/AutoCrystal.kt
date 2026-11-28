package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.graphics.schedulers.render3d.Render3DScheduler
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.jvm.runSafe
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.modules.impl.combat.autocrystal.CrystalActionTracker
import com.github.epsilon.modules.impl.combat.autocrystal.CrystalDamagePolicy
import com.github.epsilon.modules.impl.combat.autocrystal.CrystalGeometry
import com.github.epsilon.modules.impl.combat.autocrystal.CrystalRotationGate
import com.github.epsilon.modules.impl.movement.Blink
import com.github.epsilon.modules.impl.player.SpeedMine
import com.github.epsilon.settings.group
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.monster.warden.Warden
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.player.Input
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemAttributeModifiers
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.awt.Color
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Adapted from the supplied Mio AutoCrystal. World scans, spawn follow-ups and inventory transactions
 * run on the client thread. Existing entity events provide confirmation without loader-specific hooks.
 */
object AutoCrystal : Module("Auto Crystal", Category.COMBAT) {
    private enum class Sequential { None, Strict, Strong }
    private enum class Instant { Always, Strict, None }
    private enum class Swap { None, Normal, Silent }
    private enum class Silent { Normal, Alternative }
    private enum class Weakness { None, Normal, Silent }
    private enum class RotationMode { BBTT, Grim }

    private val placementGroup = settingGroup("Placement")
    private val breakingGroup = settingGroup("Breaking")
    private val baseGroup = settingGroup("Base Placement")
    private val rotationGroup = settingGroup("Rotation")
    private val faceGroup = settingGroup("Face Placing")
    private val predictionGroup = settingGroup("Prediction")
    private val renderGroup = settingGroup("Rendering")
    private val pauseGroup = settingGroup("Pause")
    private val targetGroup = settingGroup("Targeting")
    private val inventoryGroup = settingGroup("Inventory")

    private val place by boolSetting("Place", true).group(placementGroup)
    private val placeDelay by intSetting("Place Delay", 0, 0..1000, 5, { place }).group(placementGroup)
    private val placeRange by doubleSetting("Place Range", 6.0, 0.0..6.0, 0.1, { place }).group(placementGroup)
    private val placeWallRange by doubleSetting("Place Wall Range", 6.0, 0.0..6.0, 0.1, { place }).group(placementGroup)
    private val minPlaceDamage by doubleSetting("Min Place Damage", 6.0, 0.1..20.1, 0.1, { place }).group(placementGroup)
    private val maxPlaceSelf by doubleSetting("Max Place Self Damage", 12.0, 0.0..20.0, 0.1, { place }).group(placementGroup)
    private val damageRatio by doubleSetting("Damage Ratio", 1.0, 0.5..2.0, 0.1, { place }).group(placementGroup)
    private val sequential by enumSetting("Sequential", Sequential.Strict, { place }).group(placementGroup)
    private val upperAir by boolSetting("1.12", false, { place }).group(placementGroup)
    private val strictDirection by boolSetting("Strict Direction", false, { place }).group(placementGroup)
    private val lowerHitbox by boolSetting("Lower Hitbox", false, { place }).group(placementGroup)
    private val mineIgnore by boolSetting("Mine Ignore", true, { place }).group(placementGroup)
    private val alwaysIgnoreMining by boolSetting("Always Ignore Mining", false, { place && mineIgnore }).group(placementGroup)
    private val miningThreshold by intSetting("Mining Threshold", 1, 1..5, 1, { place && mineIgnore }).group(placementGroup)

    private val breakCrystals by boolSetting("Break", true).group(breakingGroup)
    private val breakDelay by intSetting("Break Delay", 0, 0..1000, 5, { breakCrystals }).group(breakingGroup)
    private val breakRange by doubleSetting("Break Range", 6.0, 0.0..6.0, 0.1, { breakCrystals }).group(breakingGroup)
    private val breakWallRange by doubleSetting("Break Wall Range", 6.0, 0.0..6.0, 0.1, { breakCrystals }).group(breakingGroup)
    private val minBreakDamage by doubleSetting("Min Break Damage", 3.0, 0.1..20.0, 0.1, { breakCrystals }).group(breakingGroup)
    private val maxBreakSelf by doubleSetting("Max Break Self Damage", 8.0, 0.0..20.0, 0.1, { breakCrystals }).group(breakingGroup)
    private val antiSuicide by boolSetting("Anti Suicide", true).group(breakingGroup)
    private val instant by enumSetting("Instant", Instant.Always, { breakCrystals }).group(breakingGroup)
    private val await by boolSetting("Await", true, { breakCrystals && instant != Instant.None }).group(breakingGroup)
    private val ticksExisted by intSetting("Ticks Existed", 2, 0..40, 1, { breakCrystals && instant != Instant.Always }).group(breakingGroup)
    private val weakness by enumSetting("Weakness", Weakness.None, { breakCrystals }).group(breakingGroup)

    private val basePlace by boolSetting("Base Place", false, { place }).group(baseGroup)
    private val baseDelay by intSetting("Base Delay", 500, 0..1000, 5, { place && basePlace }).group(baseGroup)
    private val baseAir by boolSetting("Base Air", false, { place && basePlace }).group(baseGroup)
    private val rotate by boolSetting("Rotate", false).group(rotationGroup)
    private val rotatePlace by boolSetting("Place Rotate", true, { rotate }).group(rotationGroup)
    private val rotateBreak by boolSetting("Break Rotate", true, { rotate }).group(rotationGroup)
    private val rotationMode by enumSetting("Rotation Mode", RotationMode.BBTT, { rotate }).group(rotationGroup)

    private val facePlace by boolSetting("Face Place", false).group(faceGroup)
    private val faceHealth by doubleSetting("Face Place Health", 4.0, 0.0..36.0, 0.5, { facePlace }).group(faceGroup)
    private val faceArmor by intSetting("Face Place Armor", 10, 0..100, 1, { facePlace }).group(faceGroup)
    private val shieldBreaker by boolSetting("Shield Breaker", false, { facePlace }).group(faceGroup)
    private val damageSync by boolSetting("Damage Sync", false, { facePlace }).group(faceGroup)
    private val prediction by boolSetting("Extrapolation", true).group(predictionGroup)
    private val predictionTicks by intSetting("Prediction Ticks", 4, 1..8, 1, { prediction }).group(predictionGroup)
    private val drawPrediction by boolSetting("Draw Prediction", false, { prediction }).group(predictionGroup)

    private val render by boolSetting("Render", true).group(renderGroup)
    private val fill by colorSetting("Fill", Color(67, 190, 255, 67), visible = { render }).group(renderGroup)
    private val outline by colorSetting("Outline", Color(201, 189, 255, 255), visible = { render }).group(renderGroup)
    private val lineWidth by doubleSetting("Line Width", 1.0, 0.1..3.0, 0.1, { render }).group(renderGroup)
    private val renderDamage by boolSetting("Damage", false, { render }).group(renderGroup)
    private val fade by boolSetting("Fade", true, { render }).group(renderGroup)
    private val multiFade by boolSetting("Multi Fade", false, { render && fade }).group(renderGroup)
    private val fadeTime by doubleSetting("Fade Time", 1.0, 0.1..1.5, 0.1, { render && fade }).group(renderGroup)

    private val pauseMining by boolSetting("Pause Mining", false).group(pauseGroup)
    private val pauseEating by boolSetting("Pause Eating", false).group(pauseGroup)
    private val pauseMending by boolSetting("Pause Mending", false).group(pauseGroup)
    private val targetRange by doubleSetting("Target Range", 12.0, 1.0..16.0, 0.5).group(targetGroup)
    private val crystalRange by doubleSetting("Crystal Range", 8.0, 0.1..12.0, 0.1).group(targetGroup)
    private val antiFriendKill by boolSetting("Anti Friend Kill", false).group(targetGroup)
    private val ignoreNakeds by boolSetting("Ignore Nakeds", false).group(targetGroup)
    private val assumeBestArmor by boolSetting("Assume Best Armor", false).group(targetGroup)
    private val bosses by boolSetting("Bosses", false).group(targetGroup)

    private val autoSwap by enumSetting("Auto Swap", Swap.None).group(inventoryGroup)
    private val silent by enumSetting("Silent", Silent.Normal, { autoSwap == Swap.Silent }).group(inventoryGroup)
    private val swapBack by boolSetting("Swap Back", true, { autoSwap == Swap.Normal }).group(inventoryGroup)
    private val strictTiming by boolSetting("Strict Timing", false, { autoSwap == Swap.Silent && silent == Silent.Alternative }).group(inventoryGroup)
    private val swapDelay by intSetting("Swap Delay", 0, 0..500, 5, { autoSwap == Swap.Normal }).group(inventoryGroup)
    private val swapPenalty by intSetting("Swap Penalty", 0, 0..500, 5).group(inventoryGroup)
    private val multipoint by boolSetting("Multipoint", false).group(inventoryGroup)
    private val swing by enumSetting("Swing", SwingMode.Client).group(inventoryGroup)

    private data class Damage(val target: LivingEntity, val amount: Double, val self: Double)
    private data class Placement(val base: BlockPos, val damage: Damage, val support: Boolean)
    private data class Mark(val damage: Double, val time: Long)
    private data class Spawn(val id: Int, val own: Boolean)

    private val confirmations = CrystalActionTracker()
    private val rotationGate = CrystalRotationGate()
    private val queuedSpawns = ArrayDeque<Spawn>()
    private val positions = HashMap<Int, Vec3>()
    private val predicted = HashMap<Int, AABB>()
    private val marks = linkedMapOf<BlockPos, Mark>()
    private var targets = emptyList<LivingEntity>()
    private var friends = emptyList<Player>()
    private var ignored = emptySet<BlockPos>()
    private var trackedLevel: ClientLevel? = null
    private var selected: Placement? = null
    private var target: LivingEntity? = null
    private var selectedDamage = 0.0
    private var lastPlace = -1L
    private var lastBreak = -1L
    private var lastBase = -1L
    private var lastManualSwap = -1L
    private var lastAlternativeTick = Int.MIN_VALUE
    private var restoreSlot = -1
    private var ownedSlot = -1
    private var internalSwap = false
    private var cycling = false
    private var actions = 0
    private var followedUp = false
    private var actionWindow = false
    private var rotationBlocked = false
    private var rotationRequested = false
    private var scanOrigin: BlockPos? = null
    private var scanRadius = -1
    private var scanPositions = emptyList<BlockPos>()
    private var scanCursor = 0

    init {
        onEnable { clear() }
        onDisable {
            runSafe { restoreNormalSlot() }
            clear()
        }
        handler<GameLeftEvent> { clear() }
        handler<RespawnEvent> { clear() }

        safeEventHandler<ClientEntityEvent.TickPre> {
            if (trackedLevel !== level) {
                clear()
                trackedLevel = level
            }
            actions = 0
            followedUp = false
            rotationBlocked = false
            rotationRequested = false
            confirmations.expire(now(), confirmationTimeout())
            refreshTargets()
            validateSlotOwnership()
            if (paused()) {
                selected = null
                target = null
                queuedSpawns.clear()
                rotationGate.clear()
                restoreNormalSlot()
                return@safeEventHandler
            }
            actionWindow = true
            try {
                while (queuedSpawns.isNotEmpty()) {
                    val spawn = queuedSpawns.removeFirst()
                    val crystal = level.getEntity(spawn.id) as? EndCrystal ?: continue
                    instantAttack(crystal, spawn.own)
                }
                cycle()
                maintainRotation()
            } finally { actionWindow = false }
        }

        safeEventHandler<ClientEntityEvent.Added> { event ->
            val crystal = event.entity as? EndCrystal ?: return@safeEventHandler
            if (event.level !== trackedLevel || paused()) return@safeEventHandler
            confirmations.expire(now(), confirmationTimeout())
            val own = confirmations.spawned(crystal.blockPosition().below().asLong())
            // The entity is already registered, so the attack cannot race ahead of its spawn packet.
            if (rotate && rotationMode == RotationMode.Grim && !actionWindow) {
                if (queuedSpawns.size < 128) queuedSpawns.addLast(Spawn(crystal.id, own))
                return@safeEventHandler
            }
            refreshTargets(updateMotion = false)
            instantAttack(crystal, own)
        }

        safeEventHandler<ClientEntityEvent.Removed> { event ->
            if (event.level !== trackedLevel) return@safeEventHandler
            val attacked = confirmations.wasAttacked(event.entityId)
            confirmations.removed(event.entityId)
            positions.remove(event.entityId)
            predicted.remove(event.entityId)
            if (attacked && sequential != Sequential.None && !paused()) followUp()
        }

        handler<PacketEvent.Send>(EventPriority.LOWEST) { event ->
            if (!mc.isSameThread || event.isCancelled) return@handler
            val packet = event.packet
            if (packet is ServerboundMovePlayerPacket && packet.hasRotation()) {
                rotationGate.sent(packet.getYRot(0f), packet.getXRot(0f))
                return@handler
            }
            if (internalSwap || packet !is ServerboundSetCarriedItemPacket) return@handler
            lastManualSwap = now()
            // A user/module slot change supersedes our normal-swap restoration lease.
            restoreSlot = -1
            ownedSlot = -1
        }

        safeEventHandler<Render3DEvent> { drawBoxes() }
        safeEventHandler<Render2DEvent.Level> { event ->
            if (!render || !renderDamage) return@safeEventHandler
            expireMarks()
            val canvas = event.canvas
            for ((base, mark) in marks) {
                val point = Vec3.atCenterOf(base).add(0.0, 0.65, 0.0)
                val screen = WorldToScreen.calcWorld2Screen(point) ?: continue
                val scale = (WorldToScreen.calcScale(point) * 0.7f).coerceIn(0.4f, 1.5f)
                if (!scale.isFinite() || !screen.x.isFinite() || !screen.y.isFinite()) continue
                val text = String.format(Locale.ROOT, "%.1f", mark.damage)
                canvas.addText(text, screen.x - event.textMetrics.getWidth(text, scale) * 0.5f, screen.y,
                    scale, faded(outline, mark), StaticFontLoader.defaultFont())
            }
        }
    }

    override fun getInfo(): String? = target?.let { String.format(Locale.ROOT, "%s %.1f", it.name.string, selectedDamage) }

    private fun clear() {
        confirmations.clear()
        rotationGate.clear()
        queuedSpawns.clear()
        positions.clear()
        predicted.clear()
        marks.clear()
        targets = emptyList()
        friends = emptyList()
        ignored = emptySet()
        trackedLevel = null
        selected = null
        target = null
        selectedDamage = 0.0
        lastPlace = -1L
        lastBreak = -1L
        lastBase = -1L
        lastManualSwap = -1L
        lastAlternativeTick = Int.MIN_VALUE
        restoreSlot = -1
        ownedSlot = -1
        cycling = false
        actions = 0
        followedUp = false
        actionWindow = false
        rotationBlocked = false
        rotationRequested = false
        scanOrigin = null
        scanRadius = -1
        scanPositions = emptyList()
        scanCursor = 0
    }

    private fun NonNullContext.paused(): Boolean = !player.isAlive || player.isSpectator || Blink.isEnabled ||
        pauseEating && player.isUsingItem || pauseMining && (gameMode.isDestroying || SpeedMine.isPacketMining()) ||
        pauseMending && AutoMend.isEnabled || !elapsed(lastManualSwap, swapPenalty)

    private fun NonNullContext.confirmationTimeout(): Long =
        maxOf(250L, (connection.getPlayerInfo(player.uuid)?.latency ?: 0).toLong() * 2L + 100L)

    private fun NonNullContext.refreshTargets(updateMotion: Boolean = true) {
        val living = level.entitiesForRendering().filterIsInstance<LivingEntity>().filter { it.isAlive && !it.isDeadOrDying }
        friends = living.filterIsInstance<Player>().filter { it !== player && FriendManager.isFriend(it) }
        targets = living.filter { entity ->
            entity !== player && !entity.isSpectator && !entity.isInvulnerable &&
                entity.distanceToSqr(player) <= targetRange * targetRange && when (entity) {
                is Player -> !entity.isCreative && !FriendManager.isFriend(entity) &&
                    (!ignoreNakeds || DamageUtils.armorSlots.any { !entity.getItemBySlot(it).isEmpty })
                else -> bosses && (entity is WitherBoss || entity is EnderDragon || entity is Warden)
            }
        }
        ignored = if (mineIgnore) SpeedMine.crystalMiningBlocks(2.0 + 0.5 * miningThreshold, alwaysIgnoreMining) else emptySet()
        if (updateMotion) {
            val ids = (targets + friends + player).mapTo(hashSetOf()) { it.id }
            positions.keys.retainAll(ids)
            predicted.keys.retainAll(ids)
            for (entity in targets + friends + player) {
                val previous = positions.put(entity.id, entity.position())
                val motion = previous?.let { entity.position().subtract(it) } ?: entity.deltaMovement
                predicted[entity.id] = CrystalGeometry.predict(level, entity, if (prediction) predictionTicks else 0, motion)
            }
        }
    }

    private fun NonNullContext.cycle() {
        if (cycling || actions >= 8) return
        cycling = true
        try {
            if (targets.isEmpty()) {
                selected = null
                target = null
                restoreNormalSlot()
                return
            }
            val wait = await && instant != Instant.None && confirmations.awaitingSpawn()
            if (breakCrystals && !wait && elapsed(lastBreak, breakDelay)) {
                val best = level.entitiesForRendering().filterIsInstance<EndCrystal>()
                    .mapNotNull { crystal -> crystalDamage(crystal)?.let { crystal to it } }
                    .maxByOrNull { it.second.amount }
                if (best != null) attack(best.first, best.second)
            }
            selected = if (place) findPlacement() else null
            val plan = selected
            if (plan != null) {
                target = plan.damage.target
                selectedDamage = plan.damage.amount
                if (elapsed(lastPlace, placeDelay)) place(plan)
            } else {
                if (!breakCrystals) target = null
                restoreNormalSlot()
            }
            if (target !in targets) target = null
        } finally {
            cycling = false
        }
    }

    private fun NonNullContext.followUp() {
        if (rotate && rotationMode == RotationMode.Grim && !actionWindow) return
        if (sequential == Sequential.None || sequential == Sequential.Strict && followedUp || actions >= 8) return
        followedUp = true
        // The tracker blocks duplicate bases/IDs even with zero delays and repeated packet callbacks.
        cycle()
    }

    private fun NonNullContext.instantAttack(crystal: EndCrystal, own: Boolean) {
        if (!breakCrystals || instant == Instant.None || instant == Instant.Strict && !own) return
        val damage = crystalDamage(crystal, spawning = true) ?: return
        if (attack(crystal, damage)) followUp()
    }

    private fun NonNullContext.crystalDamage(crystal: EndCrystal, spawning: Boolean = false): Damage? {
        if (!crystal.isAlive || crystal.isRemoved || crystal.isInvulnerable || !elapsed(lastBreak, breakDelay)) return null
        if (actions >= 8 || !confirmations.canAttack(crystal.id, now(), confirmationTimeout())) return null
        if (!spawning && instant != Instant.Always && crystal.tickCount < ticksExisted) return null
        val point = crystal.position()
        val seen = CrystalGeometry.visible(level, player, point.add(0.0, 0.5, 0.0), emptySet())
        val range = if (seen) breakRange else minOf(breakRange, breakWallRange)
        if (player.eyePosition.distanceToSqr(point) > range * range) return null
        return damage(point, null, placing = false)
    }

    private fun NonNullContext.findPlacement(): Placement? {
        val deadline = System.nanoTime() + 4_000_000L
        var best: Placement? = null
        fun consider(base: BlockPos) {
            val support = !isBase(base)
            if (support && (!basePlace || !level.getBlockState(base).canBeReplaced() || supportHit(base) == null)) return
            if (!canPlace(base, planning = true) || crystalHit(base) == null) return
            val damage = damage(Vec3.upFromBottomCenterOf(base, 1.0), base, placing = true) ?: return
            val candidate = Placement(base.immutable(), damage, support)
            val old = best
            // Keep stable bases at equal rounded damage; usable bases take precedence over new obsidian.
            if (old == null || old.support && !support || old.support == support &&
                floor(candidate.damage.amount * 10.0) > floor(old.damage.amount * 10.0)) best = candidate
        }
        selected?.base?.let(::consider)
        val radius = ceil(placeRange).toInt()
        val center = BlockPos.containing(player.eyePosition)
        if (scanOrigin != center || scanRadius != radius) {
            scanOrigin = center
            scanRadius = radius
            scanCursor = 0
            scanPositions = BlockPos.betweenClosed(center.offset(-radius, -radius, -radius), center.offset(radius, radius, radius))
                .map { it.immutable() }.sortedBy { player.eyePosition.distanceToSqr(Vec3.atCenterOf(it)) }
        }
        // Resume a bounded scan across ticks instead of reading live world state from Mio's worker.
        // Revalidate the current best first, so a partial scan does not drop an actionable position.
        var visited = 0
        while (visited < scanPositions.size) {
            val base = scanPositions[scanCursor]
            scanCursor = (scanCursor + 1) % scanPositions.size
            visited++
            if (base != selected?.base && player.eyePosition.distanceToSqr(Vec3.atCenterOf(base)) <= (placeRange + 0.9) * (placeRange + 0.9)) consider(base)
            if (System.nanoTime() >= deadline) break
        }
        return best
    }

    private fun NonNullContext.damage(center: Vec3, solid: BlockPos?, placing: Boolean): Damage? {
        val possible = targets.filter { it.position().distanceToSqr(center) <= crystalRange * crystalRange }
        if (possible.isEmpty()) return null
        val self = maxOf(
            DamageUtils.damage(level, center, player, ignored = ignored, solid = solid),
            DamageUtils.damage(level, center, player, predicted[player.id] ?: player.boundingBox, ignored, solid)
        )
        if (antiFriendKill && friends.any { friend ->
                DamageUtils.damage(level, center, friend, ignored = ignored, solid = solid) >= health(friend) ||
                    DamageUtils.damage(level, center, friend, predicted[friend.id] ?: friend.boundingBox, ignored, solid) >= health(friend)
            }) return null
        var best: Damage? = null
        for (entity in possible) {
            val minimum = minimumDamage(entity, placing)
            var amount = DamageUtils.damage(level, center, entity, predicted[entity.id] ?: entity.boundingBox, ignored, solid, assumeBestArmor)
            if (prediction && amount > 2.0 && amount < minimum) amount = maxOf(amount,
                DamageUtils.damage(level, center, entity, ignored = ignored, solid = solid, bestArmor = assumeBestArmor))
            val policy = CrystalDamagePolicy(minimum, if (placing) maxPlaceSelf else maxBreakSelf,
                if (placing) damageRatio else 0.0, antiSuicide)
            if (!placing && amount <= self && amount < health(entity)) continue
            if (!policy.accepts(amount, self, health(entity), health(player), totem(entity), usableSelfTotem(placing))) continue
            if (best == null || amount > best.amount) best = Damage(entity, amount, self)
        }
        return best
    }

    private fun NonNullContext.minimumDamage(entity: LivingEntity, placing: Boolean): Double {
        if (facePlace) {
            val damagedArmor = DamageUtils.armorSlots.any {
                val stack = entity.getItemBySlot(it)
                !stack.isEmpty && stack.isDamageableItem && 100.0 * (stack.maxDamage - stack.damageValue) / stack.maxDamage <= faceArmor
            }
            if (health(entity) <= faceHealth || damagedArmor || shieldBreaker && entity.isUsingItem && entity.useItem.`is`(Items.SHIELD)) return 0.6
        }
        if (level.getBlockState(entity.blockPosition()).`is`(Blocks.NETHER_PORTAL)) return 0.6
        val normal = if (placing && minPlaceDamage >= 20.1) health(entity) else if (placing) minPlaceDamage else minBreakDamage
        return if (ignored.isNotEmpty()) minOf(normal, if (alwaysIgnoreMining) 0.6 else if (placing) 5.0 else 3.0) else normal
    }

    private fun NonNullContext.canPlace(base: BlockPos, planning: Boolean): Boolean {
        if (!level.isInWorldBounds(base) || !level.worldBorder.isWithinBounds(base)) return false
        if (confirmations.awaiting(base.asLong())) return false
        val above = base.above()
        val state = level.getBlockState(above)
        if (!state.isAir && above !in ignored && !(planning && state.`is`(Blocks.FIRE))) return false
        if (upperAir && !level.getBlockState(above.above()).isAir && above.above() !in ignored) return false
        if (!isBase(base) && level.getEntities(null as Entity?, AABB(base)).isNotEmpty()) return false
        for (entity in level.getEntities(null as Entity?, CrystalGeometry.placementBox(base, lowerHitbox))) {
            if (entity is EndCrystal && sequential != Sequential.None && confirmations.wasAttacked(entity.id)) continue
            return false
        }
        return true
    }

    private fun NonNullContext.isBase(base: BlockPos): Boolean = level.getBlockState(base).let { it.`is`(Blocks.OBSIDIAN) || it.`is`(Blocks.BEDROCK) }

    private fun NonNullContext.crystalHit(base: BlockPos): BlockHitResult? =
        CrystalGeometry.hit(level, player, base, placeRange, minOf(placeWallRange, placeRange), strictDirection, multipoint, ignored)

    private fun NonNullContext.supportHit(base: BlockPos): BlockHitResult? {
        var best: BlockHitResult? = null
        for (direction in Direction.entries) {
            val neighbor = base.relative(direction)
            val state = level.getBlockState(neighbor)
            if (state.canBeReplaced() || state.getCollisionShape(level, neighbor).isEmpty) continue
            val hit = CrystalGeometry.hit(level, player, neighbor, placeRange, minOf(placeWallRange, placeRange),
                strictDirection, multipoint, emptySet(), direction.opposite) ?: continue
            if (best == null || player.eyePosition.distanceToSqr(hit.location) < player.eyePosition.distanceToSqr(best.location)) best = hit
        }
        return best ?: if (baseAir && player.eyePosition.distanceToSqr(Vec3.atCenterOf(base)) <= placeRange * placeRange)
            BlockHitResult(Vec3.atCenterOf(base), Direction.UP, base, false) else null
    }

    private fun NonNullContext.place(plan: Placement) {
        if (rotationBlocked || actions >= 8 || !canPlace(plan.base, planning = true) || target !in targets) return
        if (damageSync && plan.damage.amount < minPlaceDamage && !elapsed(lastPlace, 50)) return
        if (plan.support && !isBase(plan.base)) {
            if (!elapsed(lastBase, baseDelay)) return
            val hit = supportHit(plan.base) ?: return
            withItem(Items.OBSIDIAN, support = true) { hand ->
                withRotation(hit.location, rotatePlace) {
                    val input = player.input.keyPresses
                    // In 26.3 secondary use is carried by the input packet. Suppress container
                    // interactions on the anchor, then restore input even if the send fails.
                    if (!input.shift()) connection.send(ServerboundPlayerInputPacket(Input(
                        input.forward(), input.backward(), input.left(), input.right(), input.jump(), true, input.sprint())))
                    try {
                        sendUseOn(hand, hit)
                        swing.interactSwing(hand)
                        lastBase = now()
                        actions++
                    } finally {
                        if (!input.shift()) connection.send(ServerboundPlayerInputPacket(input))
                    }
                }
            }
            // Wait for the server's obsidian update before attempting a crystal on this base.
            return
        }
        val above = plan.base.above()
        if (level.getBlockState(above).`is`(Blocks.FIRE)) {
            withRotation(Vec3.atCenterOf(above), rotatePlace) {
                gameMode.startDestroyBlock(above, Direction.DOWN)
                gameMode.stopDestroyBlock()
            }
            return
        }
        if (!canPlace(plan.base, planning = false)) return
        val hit = crystalHit(plan.base) ?: return
        val checked = damage(Vec3.upFromBottomCenterOf(plan.base, 1.0), plan.base, placing = true) ?: return
        withItem(Items.END_CRYSTAL) { hand ->
            if (player.getCooldowns().isOnCooldown(player.getItemInHand(hand))) return@withItem
            withRotation(hit.location, rotatePlace) {
                // Send with the current prediction sequence. A just-attacked crystal may still exist
                // locally until its removal arrives, which would make vanilla useItemOn return FAIL.
                sendUseOn(hand, hit)
                swing.interactSwing(hand)
                lastPlace = now()
                confirmations.placed(plan.base.asLong(), lastPlace)
                actions++
                if (!multiFade) marks.clear()
                marks[plan.base] = Mark(checked.amount, lastPlace)
                if (marks.size > 64) marks.remove(marks.keys.first())
            }
        }
    }

    private fun NonNullContext.sendUseOn(hand: InteractionHand, hit: BlockHitResult) {
        gameMode.ensureHasSentCarriedItem()
        level.blockStatePredictionHandler.startPredicting().use { prediction ->
            connection.send(ServerboundUseItemOnPacket(hand, hit, prediction.currentSequence()))
        }
    }

    private fun NonNullContext.attack(crystal: EndCrystal, damage: Damage): Boolean {
        if (rotationBlocked) return false
        var sent = false
        val perform: () -> Unit = {
            withRotation(crystal.position().add(0.0, 0.5, 0.0), rotateBreak) {
                gameMode.ensureHasSentCarriedItem()
                connection.send(ServerboundAttackPacket(crystal.id))
                player.resetAttackStrengthTicker()
                swing.attackSwing(InteractionHand.MAIN_HAND)
                lastBreak = now()
                confirmations.attacked(crystal.id, lastBreak)
                target = damage.target
                selectedDamage = damage.amount
                actions++
                sent = true
            }
        }
        if (player.hasEffect(MobEffects.WEAKNESS) && attackDamage(player.mainHandItem) <= 0.0) {
            if (weakness == Weakness.None) return false
            val slot = (0..8).maxByOrNull { attackDamage(player.inventory.getItem(it)) } ?: return false
            if (attackDamage(player.inventory.getItem(slot)) <= 0.0) return false
            val old = player.inventory.selectedSlot
            selectSlot(slot)
            try { perform() } finally { if (weakness == Weakness.Silent) selectSlot(old) }
        } else perform()
        return sent
    }

    private fun NonNullContext.attackDamage(stack: ItemStack): Double {
        val base = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY)
            .compute(Attributes.ATTACK_DAMAGE, player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE), EquipmentSlot.MAINHAND)
        return base + 3.0 * ((player.getEffect(MobEffects.STRENGTH)?.amplifier ?: -1) + 1) -
            4.0 * ((player.getEffect(MobEffects.WEAKNESS)?.amplifier ?: -1) + 1)
    }

    private fun NonNullContext.usableSelfTotem(placing: Boolean): Boolean {
        if (player.offhandItem.`is`(Items.TOTEM_OF_UNDYING)) return true
        if (!player.mainHandItem.`is`(Items.TOTEM_OF_UNDYING)) return false
        // A main-hand totem cannot protect an attack/placement that first swaps it out.
        return if (placing) player.offhandItem.`is`(Items.END_CRYSTAL)
        else !player.hasEffect(MobEffects.WEAKNESS) || attackDamage(player.mainHandItem) > 0.0
    }

    private inline fun NonNullContext.withItem(item: Item, support: Boolean = false, action: (InteractionHand) -> Unit) {
        if (player.offhandItem.`is`(item)) { action(InteractionHand.OFF_HAND); return }
        if (player.mainHandItem.`is`(item)) { action(InteractionHand.MAIN_HAND); return }
        if (!support && autoSwap == Swap.None || !elapsed(lastManualSwap, swapDelay)) return
        if (autoSwap == Swap.Silent && silent == Silent.Alternative) {
            if (player.containerMenu !== player.inventoryMenu || !player.containerMenu.carried.isEmpty) return
            if (strictTiming && lastAlternativeTick != Int.MIN_VALUE && player.tickCount - lastAlternativeTick < 2) return
            val slot = (0..35).firstOrNull { player.inventory.getItem(it).`is`(item) } ?: return
            val menuSlot = if (slot < 9) slot + 36 else slot
            val hotbar = player.inventory.selectedSlot
            gameMode.handleContainerInput(player.inventoryMenu.containerId, menuSlot, hotbar, ContainerInput.SWAP, player)
            try { action(InteractionHand.MAIN_HAND) } finally {
                gameMode.handleContainerInput(player.inventoryMenu.containerId, menuSlot, hotbar, ContainerInput.SWAP, player)
                lastAlternativeTick = player.tickCount
            }
        } else {
            val slot = (0..8).firstOrNull { player.inventory.getItem(it).`is`(item) } ?: return
            val old = player.inventory.selectedSlot
            val silentAction = support || autoSwap == Swap.Silent
            if (!silentAction && swapBack && restoreSlot == -1) restoreSlot = old
            selectSlot(slot)
            if (!silentAction) ownedSlot = slot
            try { action(InteractionHand.MAIN_HAND) } finally { if (silentAction) selectSlot(old) }
        }
    }

    private fun NonNullContext.selectSlot(slot: Int) {
        internalSwap = true
        try {
            player.inventory.selectedSlot = slot
            gameMode.ensureHasSentCarriedItem()
        } finally { internalSwap = false }
    }

    private fun NonNullContext.validateSlotOwnership() {
        if (ownedSlot != -1 && player.inventory.selectedSlot != ownedSlot) {
            restoreSlot = -1
            ownedSlot = -1
            lastManualSwap = now()
        }
    }

    private fun NonNullContext.restoreNormalSlot() {
        if (restoreSlot != -1 && player.inventory.selectedSlot == ownedSlot) selectSlot(restoreSlot)
        restoreSlot = -1
        ownedSlot = -1
    }

    private inline fun NonNullContext.withRotation(point: Vec3, enabled: Boolean, action: () -> Unit) {
        if (!rotate || !enabled) { action(); return }
        val rotation = RotationUtils.calculate(player.eyePosition, point)
        if (rotationMode == RotationMode.Grim) {
            rotationRequested = true
            RotationManager.setRotations(rotation, 180.0, RotationPriority.High)
            if (!rotationGate.request(rotation.yaw, rotation.pitch, now())) {
                rotationBlocked = true
                return
            }
            action()
            return
        }
        sendRotation(rotation.yaw, rotation.pitch)
        try { action() } finally { sendRotation(player.yRot, player.xRot) }
    }

    private fun NonNullContext.maintainRotation() {
        if (!rotate || rotationMode != RotationMode.Grim || rotationRequested) return
        val pending = rotationGate.pending(now()) ?: return
        // Re-submit idle aim before LocalPlayer movement, using the same sensitivity-adjusted
        // RotationManager rotation as input/strafe/jump and the vanilla movement packet.
        // Overriding SendPositionEvent with raw aim after travel desynchronizes simulation,
        // and forcing rotation on unchanged angles emits duplicate Look packets through Via.
        RotationManager.setRotations(Rotation(pending.yaw, pending.pitch), 180.0, RotationPriority.High)
    }

    private fun NonNullContext.sendRotation(yaw: Float, pitch: Float) {
        connection.send(ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround(), player.horizontalCollision))
    }

    private fun NonNullContext.drawBoxes() {
        expireMarks()
        if (render) for ((base, mark) in marks) {
            val box = AABB(base)
            Render3DScheduler.addFilledBox(box, faded(fill, mark))
            Render3DScheduler.addOutlineBox(box, faded(outline, mark), lineWidth.toFloat())
        }
        if (prediction && drawPrediction) target?.let { entity ->
            val box = predicted[entity.id] ?: return@let
            Render3DScheduler.addOutlineBox(box, outline, lineWidth.toFloat())
            Render3DScheduler.addLine(entity.position(), Vec3(box.center.x, box.minY, box.center.z), outline, lineWidth.toFloat())
        }
    }

    private fun expireMarks() {
        val lifetime = if (fade) (fadeTime * 1000).toLong() else 250L
        marks.entries.removeIf { now() - it.value.time >= lifetime }
    }

    private fun faded(color: Color, mark: Mark): Color {
        val alpha = if (fade) (1.0 - (now() - mark.time) / (fadeTime * 1000.0)).coerceIn(0.0, 1.0) else 1.0
        return Color(color.red, color.green, color.blue, (color.alpha * alpha).toInt())
    }

    private fun health(entity: LivingEntity): Double = (entity.health + entity.absorptionAmount).toDouble()
    private fun totem(entity: LivingEntity): Boolean = entity.mainHandItem.`is`(Items.TOTEM_OF_UNDYING) || entity.offhandItem.`is`(Items.TOTEM_OF_UNDYING)
    private fun now(): Long = System.nanoTime() / 1_000_000L
    private fun elapsed(since: Long, delay: Int): Boolean = since < 0L || now() - since >= delay
}

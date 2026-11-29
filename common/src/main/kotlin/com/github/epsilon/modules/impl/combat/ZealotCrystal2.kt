package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.graphics.schedulers.render3d.Render3DScheduler
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.ContainerClicks.click
import com.github.epsilon.kernel.gameplay.inventory.ContainerClicks.swap
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.gameplay.player.PlayerState.isEating
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.gameplay.world.BlockInteraction.isSolidBlock
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.WireframeEntityRenderer
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.*
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.*
import net.minecraft.world.entity.ai.attributes.AttributeInstance
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.player.Input
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape
import java.awt.Color
import java.util.Locale
import kotlin.collections.ArrayDeque
import kotlin.collections.ArrayList
import kotlin.collections.HashMap
import kotlin.collections.LinkedHashMap
import kotlin.collections.List
import kotlin.collections.MutableList
import kotlin.collections.Set
import kotlin.collections.all
import kotlin.collections.any
import kotlin.collections.asSequence
import kotlin.collections.average
import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.collections.contains
import kotlin.collections.emptyList
import kotlin.collections.emptySet
import kotlin.collections.filter
import kotlin.collections.first
import kotlin.collections.firstOrNull
import kotlin.collections.fold
import kotlin.collections.forEach
import kotlin.collections.getOrPut
import kotlin.collections.indexOfFirst
import kotlin.collections.isNotEmpty
import kotlin.collections.listOf
import kotlin.collections.listOfNotNull
import kotlin.collections.map
import kotlin.collections.mapNotNull
import kotlin.collections.maxByOrNull
import kotlin.collections.maxOfOrNull
import kotlin.collections.maxWithOrNull
import kotlin.collections.minByOrNull
import kotlin.collections.minWithOrNull
import kotlin.collections.none
import kotlin.collections.orEmpty
import kotlin.collections.plus
import kotlin.collections.removeAll
import kotlin.collections.set
import kotlin.collections.sortedBy
import kotlin.collections.sortedByDescending
import kotlin.collections.take
import kotlin.math.abs

object ZealotCrystal2 : Module("Zealot Crystal++", Category.COMBAT) {
    private val general = settingGroup("General")
    private val calculation = settingGroup("Calculation")
    private val forcePlace = settingGroup("Force Place")
    private val place = settingGroup("Place")
    private val basePlace = settingGroup("Base Place")
    private val breaking = settingGroup("Break")
    private val render = settingGroup("Render")

    private val players by boolSetting("Players", true).group(general)
    private val mobs by boolSetting("Mobs", false).group(general)
    private val animals by boolSetting("Animals", false).group(general)
    private val maxTargets by intSetting("Max Targets", 4, 1..10, 1).group(general)
    private val targetRange by doubleSetting("Target Range", 16.0, 0.0..32.0, 0.5).group(general)
    private val eatingPause by boolSetting("Eating Pause", true).group(general)
    private val rotationMode by enumSetting("Rotation Mode", RotationMode.Silent).group(general)
    private val yawSpeed by doubleSetting("Yaw Speed", 180.0, 5.0..180.0, 5.0, { rotationMode.managed }).group(general)
    private val placeRotationRange by doubleSetting(
        "Place Rotation Range",
        0.0,
        0.0..180.0,
        5.0,
        { rotationMode.managed }
    ).group(general)
    private val breakRotationRange by doubleSetting(
        "Break Rotation Range",
        90.0,
        0.0..180.0,
        5.0,
        { rotationMode.managed }
    ).group(general)
    private val placeRotationBoxGrow by doubleSetting(
        "Place Rotation Bounding Box Grow",
        0.1,
        0.0..1.0,
        0.01,
        { rotationMode.managed }
    ).group(general)
    private val updateDelay by intSetting("Update Delay", 5, 0..250, 1).group(general)
    private val globalDelay by intSetting("Global Delay", 1_000_000, 1_000..10_000_000, 1_000).group(general)

    private val assumeInstantMine by boolSetting("Assume Instant Mine", true).group(calculation)
    private val noSuicide by doubleSetting("No Suicide", 2.0, 0.0..20.0, 0.25).group(calculation)
    private val wallRange by doubleSetting("Wall Range", 3.0, 0.0..8.0, 0.1).group(calculation)
    private val motionPredict by boolSetting("Motion Predict", true).group(calculation)
    private val predictTicks by intSetting("Predict Ticks", 8, 0..20, 1, { motionPredict }).group(calculation)
    private val damagePriority by enumSetting("Damage Priority", DamagePriority.Efficient).group(calculation)
    private val lethalOverride by boolSetting("Lethal Override", true).group(calculation)
    private val lethalThreshold by doubleSetting(
        "Lethal Threshold Addition",
        0.5,
        -5.0..5.0,
        0.1,
        { lethalOverride }
    ).group(calculation)
    private val lethalMaxSelfDamage by doubleSetting(
        "Lethal Max Self Damage",
        16.0,
        0.0..20.0,
        0.25,
        { lethalOverride }
    ).group(calculation)
    private val safeTargetLoss by doubleSetting(
        "Safe Max Target Damage Reduction",
        1.0,
        0.0..10.0,
        0.1
    ).group(calculation)
    private val safeSelfGain by doubleSetting(
        "Safe Min Self Damage Reduction",
        2.0,
        0.0..10.0,
        0.1
    ).group(calculation)
    private val collidingCrystalThreshold by doubleSetting(
        "Colliding Crystal Extra Self Damage Threshold",
        4.0,
        0.0..10.0,
        0.1
    ).group(calculation)

    private val forcePlaceHealth by doubleSetting("Force Place Health", 8.0, 0.0..20.0, 0.5).group(forcePlace)
    private val forcePlaceArmor by intSetting("Force Place Armor Rate", 3, 0..25, 1).group(forcePlace)
    private val forcePlaceMotion by doubleSetting("Force Place Motion", 4.0, 0.0..10.0, 0.25).group(forcePlace)
    private val forcePlaceMinDamage by doubleSetting("Force Place Min Damage", 1.5, 0.0..10.0, 0.25).group(forcePlace)
    private val forcePlaceBalance by doubleSetting("Force Place Balance", -1.0, -10.0..10.0, 0.25).group(forcePlace)
    private val forcePlaceWhileSwording by boolSetting("Force Place While Swording", false).group(forcePlace)

    private val placeMode by enumSetting("Place Mode", PlaceMode.Single).group(place)
    private val legacyPlace by boolSetting("1.12 Place", false).group(place)
    private val packetPlace by enumSetting("Packet Place", PacketPlace.Weak).group(place)
    private val spamPlace by boolSetting("Spam Place", false).group(place)
    private val placeSwitch by enumSetting("Place Switch Mode", SwitchMode.Legit).group(place)
    private val placeSwitchMethod by enumSetting(
        "Place Switch Bypass",
        SwitchMethod.Pick,
        { placeSwitch == SwitchMode.Ghost }
    ).group(place)
    private val placeSwing by boolSetting("Place Swing", false).group(place)
    private val placeSide by enumSetting("Place Side Bypass", PlaceSide.Up).group(place)
    private val placeMinDamage by doubleSetting("Place Min Damage", 5.0, 0.0..20.0, 0.25).group(place)
    private val placeMaxSelfDamage by doubleSetting("Place Max Self Damage", 6.0, 0.0..20.0, 0.25).group(place)
    private val placeBalance by doubleSetting("Place Balance", -3.0, -10.0..10.0, 0.25).group(place)
    private val placeDelay by intSetting("Place Delay", 50, 0..500, 1).group(place)
    private val placeRange by doubleSetting("Place Range", 3.5, 0.0..8.0, 0.1).group(place)
    private val placeRangeMode by enumSetting("Place Range Mode", RangeMode.Feet).group(place)

    private val basePlaceEnabled by boolSetting("Base Place Enabled", false).group(basePlace)
    private val basePlaceKey by keybindSetting(
        "Base Place Manual Key",
        KeybindUtils.NONE,
        { basePlaceEnabled }
    ).group(basePlace)
    private val basePlaceMinDamage by doubleSetting(
        "Base Place Min Damage",
        8.0,
        0.0..20.0,
        0.5,
        { basePlaceEnabled }
    ).group(basePlace)
    private val basePlaceMaxSelfDamage by doubleSetting(
        "Base Place Max Self Damage",
        8.0,
        0.0..20.0,
        0.5,
        { basePlaceEnabled }
    ).group(basePlace)
    private val basePlaceManualGain by doubleSetting(
        "Base Place Manual Min Damage Gain",
        2.0,
        0.0..20.0,
        0.25,
        { basePlaceEnabled }
    ).group(basePlace)
    private val basePlaceInactiveGain by doubleSetting(
        "Base Place Inactive Min Damage Gain",
        4.0,
        0.0..20.0,
        0.25,
        { basePlaceEnabled }
    ).group(basePlace)
    private val basePlaceActiveGain by doubleSetting(
        "Base Place Active Min Damage Gain",
        8.0,
        0.0..20.0,
        0.25,
        { basePlaceEnabled }
    ).group(basePlace)
    private val basePlaceRange by doubleSetting(
        "Base Place Range",
        4.0,
        0.0..8.0,
        0.5,
        { basePlaceEnabled }
    ).group(basePlace)
    private val basePlaceDelay by intSetting("Base Place Delay", 20, 0..50, 1, { basePlaceEnabled }).group(basePlace)

    private val breakMode by enumSetting("Break Mode", BreakMode.Smart).group(breaking)
    private val bbtt by boolSetting("2B2T", false).group(breaking)
    private val bbttFactor by intSetting("2B2T Factor", 200, 0..1000, 25, { bbtt }).group(breaking)
    private val packetBreak by enumSetting("Packet Break", BreakMode.Target, { !bbtt }).group(breaking)
    private val idPredict by boolSetting("ID Predict", false).group(breaking)
    private val ownTimeout by intSetting("Own Timeout", 100, 0..2000, 25).group(breaking)
    private val antiWeakness by enumSetting("Anti Weakness", SwitchMode.Off).group(breaking)
    private val weaknessSwitchMethod by enumSetting(
        "Anti Weakness Bypass",
        SwitchMethod.Default,
        { antiWeakness == SwitchMode.Ghost }
    ).group(breaking)
    private val swapDelay by intSetting("Swap Delay", 0, 0..20, 1).group(breaking)
    private val breakMinDamage by doubleSetting("Break Min Damage", 4.0, 0.0..20.0, 0.25).group(breaking)
    private val breakMaxSelfDamage by doubleSetting("Break Max Self Damage", 8.0, 0.0..20.0, 0.25).group(breaking)
    private val breakBalance by doubleSetting("Break Balance", -4.0, -10.0..10.0, 0.25).group(breaking)
    private val breakDelay by intSetting("Break Delay", 100, 0..500, 1).group(breaking)
    private val breakRange by doubleSetting("Break Range", 5.0, 0.0..8.0, 0.1).group(breaking)
    private val breakRangeMode by enumSetting("Break Range Mode", RangeMode.Feet).group(breaking)

    private val swingMode by enumSetting("Swing Mode", SwingMode.Both).group(render)
    private val swingHand by enumSetting("Swing Hand", SwingHand.MainHand).group(render)
    private val crystalRenderColor by colorSetting(
        "Crystal Render Color",
        Color(255, 140, 180),
        allowAlpha = false
    ).group(render)
    private val filledAlpha by intSetting("Filled Alpha", 63, 0..255, 1).group(render)
    private val outlineAlpha by intSetting("Outline Alpha", 200, 0..255, 1).group(render)
    private val targetDamage by boolSetting("Target Damage", true).group(render)
    private val selfDamage by boolSetting("Self Damage", true).group(render)
    private val targetChams by enumSetting("Target Chams", RenderMode.Single).group(render)
    private val chamsAlpha by intSetting(
        "Chams Alpha",
        64,
        0..255,
        1,
        { targetChams != RenderMode.Off }
    ).group(render)
    private val renderPredict by enumSetting("Render Predict", RenderMode.Single).group(render)
    private val hudInfo by enumSetting("HUD Info", HudInfo.Speed).group(render)
    private val movingLength by intSetting("Moving Length", 400, 0..1000, 50).group(render)
    private val fadeLength by intSetting("Fade Length", 200, 0..1000, 50).group(render)

    private enum class RotationMode(val managed: Boolean = false) {
        Off,
        Silent(true),
        PersistentSilent(true),
        C03Snap
    }

    private enum class DamagePriority {
        Efficient,
        Aggressive
    }

    private enum class PlaceMode {
        Off,
        Single,
        Multi
    }

    private enum class PacketPlace(val onRemove: Boolean, val onBreak: Boolean) {
        Off(false, false),
        Weak(true, false),
        Strong(true, true)
    }

    private enum class BreakMode {
        Off,
        Target,
        Own,
        Smart,
        All
    }

    private enum class SwitchMode {
        Off,
        Legit,
        Ghost
    }

    private enum class SwitchMethod {
        Default,
        None,
        Move,
        Swap,
        Pick
    }

    private enum class PlaceSide {
        Up,
        Down,
        Closest
    }

    private enum class SwingHand {
        Auto,
        OffHand,
        MainHand
    }

    private enum class RangeMode {
        Feet,
        Eyes
    }

    private enum class RenderMode {
        Off,
        Single,
        Multi
    }

    private enum class HudInfo {
        Off,
        Speed,
        Target,
        Damage,
        CalculationTime
    }

    private const val PERSISTENT_ROTATION_TICKS = 2
    private const val PACKET_BREAK_RETRY_MS = 250L
    private const val ATTACK_RETRY_MS = 1_000L
    private const val BASE_PLACE_ACTIVE_MS = 500L

    private val pendingPlacements = HashMap<BlockPos, Long>()
    private val ownedCrystals = HashMap<Int, EndCrystal>()
    private val spawnedAt = HashMap<Int, Long>()
    private val packetCrystals = LinkedHashMap<EndCrystal, Long>()
    private val attackedCrystals = HashMap<Int, CrystalAttack>()
    private val explosions = ArrayDeque<Long>()
    private val calculationTimes = ArrayDeque<Long>()

    private val placementRenderer = PlacementRenderer()

    private var lastPlace = now() - 1_000L
    private var lastBreak = lastPlace
    private var lastSwap = lastPlace
    private var lastCrystalAction = lastPlace
    private var lastBasePlaceTick: Int? = null
    private var selectedSlot = -1
    private var highestObservedEntityId = 0
    private var seededEntityIds = false
    private var expectedPlacementHit: BlockHitResult? = null
    private var placementPacketEvent: PacketEvent.Send? = null

    private var lastLoop = System.nanoTime() - 10_000_000L
    private var lastCalculation = lastPlace
    private var calculatedTick = Int.MIN_VALUE
    private var needsCalculation = true
    private var replaceUntil = lastPlace

    private var plan: Plan? = null
    private var pendingAttack: PendingAttack? = null
    private var predictedAttack: PredictedAttack? = null
    private var pendingBase: PendingBase? = null
    private var persistentRotation: PersistentRotation? = null

    init {
        onDisable(::resetState)
        handler<GameLeftEvent> { resetState() }
        handler<LevelUpdateEvent> { resetState() }
        handler<RespawnEvent> { resetState() }

        safeEventHandler<ClientEntityEvent.Added> { event ->
            if (event.level !== level) return@safeEventHandler
            needsCalculation = true

            val prediction = predictedAttack
            if (prediction?.id == event.entity.id) predictedAttack = null
            val crystal = event.entity as? EndCrystal ?: return@safeEventHandler
            val time = now()
            val base = crystal.blockPosition().below()
            attackedCrystals.remove(crystal.id)
            spawnedAt[crystal.id] = time

            val sentAt = pendingPlacements.remove(base)
            if (sentAt != null && time - sentAt <= ownTimeout) ownedCrystals[crystal.id] = crystal
            if (prediction?.base == base) {
                predictedAttack = null
                if (prediction.id == crystal.id && time < prediction.expires) {
                    // Suppress the spawn-triggered attack briefly while waiting for the server to break this crystal.
                    attackedCrystals[crystal.id] =
                        CrystalAttack(crystal.position(), time + PACKET_BREAK_RETRY_MS, predicted = true)
                }
            }
            if (!bbtt && packetBreak != BreakMode.Off) packetCrystals[crystal] = time
        }

        safeEventHandler<ClientEntityEvent.Removed> { event ->
            if (event.level !== level) return@safeEventHandler
            needsCalculation = true
            packetCrystals.keys.removeIf { it.id == event.entityId }
            if (spawnedAt.remove(event.entityId) != null || event.entityId in attackedCrystals) {
                val crystal = ownedCrystals.remove(event.entityId)
                if (crystal != null || event.entityId in attackedCrystals) requestReplacement()
            }
        }

        safeEventHandler<PacketEvent.ReceiveMain> { event ->
            when (val packet = event.packet) {
                is ClientboundAddEntityPacket -> highestObservedEntityId = maxOf(highestObservedEntityId, packet.id)
                is ClientboundBlockChangedAckPacket -> {
                    val pending = pendingBase
                    if (pending != null && packet.sequence >= pending.sequence) {
                        pendingBase = null
                        needsCalculation = true
                    }
                }

                is ClientboundExplodePacket -> observeExplosion(packet.center())
                is ClientboundBlockUpdatePacket -> rememberBlockUpdate(packet.pos)
                is ClientboundSectionBlocksUpdatePacket -> packet.runUpdates { pos, _ -> rememberBlockUpdate(pos) }
            }
        }

        handler<PacketEvent.Send>(EventPriority.LOWEST) { event ->
            if (!mc.isSameThread) return@handler
            when (val packet = event.packet) {
                is ServerboundUseItemOnPacket -> if (packet.hitResult === expectedPlacementHit) placementPacketEvent =
                    event

                is ServerboundSetCarriedItemPacket -> if (!event.isCancelled && selectedSlot != packet.slot) {
                    selectedSlot = packet.slot
                    lastSwap = now()
                }
            }
        }

        safeEventHandler<ClientLoopEvent> {
            // Refresh the plan between ticks so packet updates are reflected in the next player tick.
            val nanos = System.nanoTime()
            if (nanos - lastLoop < globalDelay) return@safeEventHandler
            lastLoop = nanos
            if (canAct()) refreshPlan(now())
        }

        safeEventHandler<PlayerTickEvent.Pre>(EventPriority.LOWEST) { event ->
            if (event.isCancelled) {
                persistentRotation = null
                return@safeEventHandler
            }

            val time = now()
            if (pendingPlacements.values.removeIf { time - it > maxOf(ownTimeout, 100) }) needsCalculation = true
            if (attackedCrystals.entries.removeIf { (id, attack) ->
                    if (time < attack.expires) return@removeIf false
                    if (attack.predicted && !attack.confirmed && !bbtt && packetBreak != BreakMode.Off) {
                        (level.getEntity(id) as? EndCrystal)?.let { packetCrystals[it] = time }
                    }
                    true
                }) needsCalculation = true
            if (predictedAttack?.let { time >= it.expires } == true) predictedAttack = null
            explosions.removeAll { time - it >= 2_000 }

            val pending = pendingAttack
            if (pending != null
                && (time >= pending.expires
                        || !pending.crystal.isAlive
                        || level.getEntity(pending.crystal.id) !== pending.crystal
                        || pending.slot != player.inventory.selectedSlot
                        || !pending.choice.target.entity.isAlive
                        || antiWeakness == SwitchMode.Off
                        || breakMode == BreakMode.Off && (bbtt || packetBreak == BreakMode.Off))
            ) {
                releasePendingAttack()
            }

            if (!canAct()) {
                releasePendingAttack()
                packetCrystals.clear()
                persistentRotation = null
                plan = null
                needsCalculation = true
                return@safeEventHandler
            }

            refreshPlan(time)
            val choice = nextAction(time)
            if (choice == null || rotationMode != RotationMode.PersistentSilent) persistentRotation = null
            if (choice == null || !prepareRotation(choice)) return@safeEventHandler
            val performed = perform(choice)
            if (performed) {
                val action = choice.action
                if (action is Action.Break) packetCrystals.remove(action.crystal)
            }
            if (performed || pendingAttack == null) persistentRotation = null
        }

        safeEventHandler<Render3DEvent> { event ->
            val color = crystalRenderColor
            val current = plan
            val targets = current?.targets.orEmpty()
            val placement = current?.basePlacement ?: current?.placement
            val chosen = placement?.target ?: current?.attack?.target ?: targets.firstOrNull()

            val predicted = renderTargets(renderPredict, targets, chosen)
            for (target in predicted) {
                if (!motionPredict || !target.entity.isAlive) continue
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
                        WireframeEntityRenderer.render(
                            event.poseStack,
                            target.entity,
                            1.0,
                            tint,
                            withAlpha(tint, 0),
                            1f
                        )
                    }
                } finally {
                    WireframeEntityRenderer.endBatch()
                }
            }

            placementRenderer.update(placement)
            val position = placementRenderer.position ?: return@safeEventHandler
            val scale = placementRenderer.scale
            if (scale <= 0f) return@safeEventHandler
            val box = AABB.ofSize(position, scale.toDouble(), scale.toDouble(), scale.toDouble())
            if (filledAlpha > 0) Render3DScheduler.addFilledBox(box, withAlpha(color, (filledAlpha * scale).toInt()))
            if (outlineAlpha > 0) Render3DScheduler.addOutlineBox(box, withAlpha(color, (outlineAlpha * scale).toInt()))
        }

        handler<Render2DEvent.Level> { event ->
            val choice = placementRenderer.choice ?: return@handler
            val position = placementRenderer.position ?: return@handler
            val scale = placementRenderer.scale
            if (scale <= 0f || !targetDamage && !selfDamage) return@handler
            val text = damageText(choice, targetDamage, selfDamage)
            val point = WorldToScreen.calcWorld2Screen(position) ?: return@handler

            val width = event.textMetrics.getWidth(text, 1f)
            event.canvas.addText(text, point.x - width / 2, point.y, 1f, withAlpha(Color.WHITE, (255 * scale).toInt()))
        }
    }

    override fun getInfo(): String? = when (hudInfo) {
        HudInfo.Off -> null
        HudInfo.Speed -> String.format(Locale.ROOT, "%.1f", explosions.size / 2.0)
        HudInfo.Target -> (plan?.basePlacement ?: plan?.placement ?: plan?.attack)?.target?.entity?.name?.string
        HudInfo.Damage -> (plan?.basePlacement ?: plan?.placement)?.let {
            damageText(it, target = true, self = true)
        } ?: "0.0 / 0.0"

        HudInfo.CalculationTime -> String.format(
            Locale.ROOT,
            "%.2f ms",
            if (calculationTimes.isEmpty()) 0.0 else calculationTimes.average() / 1_000_000.0
        )
    }

    private fun resetState() {
        releasePendingAttack()
        pendingPlacements.clear()
        ownedCrystals.clear()
        spawnedAt.clear()
        packetCrystals.clear()
        attackedCrystals.clear()
        explosions.clear()
        calculationTimes.clear()
        placementRenderer.reset()
        lastPlace = now() - 1_000L
        lastBreak = lastPlace
        lastSwap = lastPlace
        lastCrystalAction = lastPlace
        lastBasePlaceTick = null
        highestObservedEntityId = 0
        seededEntityIds = false
        expectedPlacementHit = null
        placementPacketEvent = null
        predictedAttack = null
        pendingBase = null
        lastCalculation = lastPlace
        lastLoop = System.nanoTime() - 10_000_000L
        selectedSlot = -1
        calculatedTick = Int.MIN_VALUE
        needsCalculation = true
        replaceUntil = lastPlace
        plan = null
        persistentRotation = null
    }

    private fun NonNullContext.canAct(): Boolean =
        player.isAlive
                && !player.isSpectator
                && !player.isPassenger
                && !mc.isPaused
                && mc.gui.screen() == null
                && (!eatingPause || !isEating())

    private fun NonNullContext.rememberBlockUpdate(pos: BlockPos) {
        val range = (if (basePlaceEnabled) maxOf(placeRange, basePlaceRange) else placeRange) + 2
        if (pos.distToCenterSqr(player.position()) <= range * range) needsCalculation = true
    }

    private fun observeExplosion(center: Vec3) {
        val matches = attackedCrystals.values.filter { !it.confirmed && it.position.distanceToSqr(center) <= 1.0 }
        if (matches.isNotEmpty()) {
            matches.forEach { it.confirmed = true }
            explosions.addLast(now())
        }
        val placement = plan?.placement ?: return
        if (placement.action.center.distanceToSqr(center) <= 144.0) {
            needsCalculation = true
            requestReplacement()
        }
    }

    private fun requestReplacement() {
        if (packetPlace.onRemove && placeMode != PlaceMode.Off) replaceUntil = now() + 250
    }

    private fun NonNullContext.refreshPlan(time: Long) {
        if (!needsCalculation && calculatedTick == player.tickCount || time - lastCalculation < updateDelay) return
        calculatedTick = player.tickCount
        needsCalculation = false
        lastCalculation = time

        val started = System.nanoTime()
        val targets = findTargets()
        plan = if (targets.isEmpty()) null else {
            val damage = DamageContext(
                predictBounds(player),
                if (assumeInstantMine) SpeedMine.predictedAirPositions() else emptySet()
            )
            val placements = findPlacements(targets, damage)
            val placement = best(placements)
            val basePlacement = if (canPlaceBase()) {
                val currentDamage = placements.maxOfOrNull { it.targetDamage } ?: 0.0
                findBasePlacement(targets, damage, currentDamage + baseDamageGain(time))
            } else null
            val attack = findBreak(targets, placement, damage)
            Plan(targets, damage, placement, basePlacement, attack)
        }
        if (calculationTimes.size >= 100) calculationTimes.removeFirst()
        calculationTimes.addLast(System.nanoTime() - started)
    }

    private fun NonNullContext.nextAction(time: Long): Choice? {
        if (bbtt || packetBreak == BreakMode.Off) packetCrystals.clear()
        packetCrystals.values.removeIf { time - it > PACKET_BREAK_RETRY_MS }
        pendingAttack?.let { return it.choice }
        val current = plan ?: return null
        val packetAttack = findPacketAttack(current, time)
        val attack = current.attack?.takeIf {
            breakMode != BreakMode.Off
                    && time - lastBreak >= breakDelay
                    && (it.action as Action.Break).crystal.id !in attackedCrystals
        }
        val place = current.placement?.takeIf {
            placeMode != PlaceMode.Off
                    && (time - lastPlace >= placeDelay || time < replaceUntil && packetPlace.onRemove)
        }
        val base = current.basePlacement?.takeIf { canPlaceBase() }
        val continuing = persistentRotation?.action
        if (rotationMode == RotationMode.PersistentSilent && continuing != null) {
            if (base?.action == continuing) return base
            if (place?.action == continuing) return place
            if (attack?.action == continuing) return attack
        }
        return base ?: packetAttack ?: attack ?: place
    }

    private fun NonNullContext.findPacketAttack(current: Plan, time: Long): Choice? {
        for (entry in packetCrystals.entries) {
            val crystal = entry.key
            val choice = findCrystalAttack(
                crystal,
                packetBreak,
                current.placement,
                current.targets,
                current.damage
            ) ?: continue
            // Keep an eligible spawn-triggered attack queued while its rotation or slot is being prepared.
            entry.setValue(time)
            return choice
        }
        return null
    }

    private fun NonNullContext.prepareRotation(choice: Choice): Boolean {
        if (!rotationMode.managed) return true
        RotationManager.setRotations(
            RotationUtils.calculate(player.eyePosition, choice.aimPoint),
            yawSpeed,
            RotationPriority.High
        )
        // The regular movement packet for this tick is sent after PlayerTickEvent.Pre.
        if (rotationMode == RotationMode.PersistentSilent) {
            val tick = player.tickCount
            val previous = persistentRotation
            val firstTick = if (previous != null && previous.action == choice.action && previous.lastTick == tick - 1) {
                previous.firstTick
            } else {
                tick
            }
            persistentRotation = PersistentRotation(choice.action, firstTick, tick)
            if (tick - firstTick < PERSISTENT_ROTATION_TICKS) return false
        }
        return rotationReady(choice)
    }

    private fun NonNullContext.findTargets(): List<Target> {
        val rangeSquared = targetRange * targetRange
        return level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(targetRange)) { entity ->
            entity !== player
                    && entity !== cameraEntity
                    && entity.isAlive
                    && player.distanceToSqr(entity) <= rangeSquared
                    && when (entity) {
                is Player -> players
                        && !entity.isCreative
                        && !entity.isSpectator
                        && !FriendManager.isFriend(entity)

                is Mob -> if (entity.type.category.isFriendly) animals else mobs
                else -> false
            }
        }.sortedBy { player.distanceToSqr(it) }.take(maxTargets).map { entity ->
            val health = totalHealth(entity)
            val speed = entity.position().distanceTo(Vec3(entity.xo, entity.yo, entity.zo)) * 20
            val lowArmor = DamageUtils.armorSlots.any { slot ->
                val stack = entity.getItemBySlot(slot)
                stack.isDamageableItem
                        && (stack.maxDamage - stack.damageValue) * 100.0 / stack.maxDamage <= forcePlaceArmor
            }
            val force = (forcePlaceWhileSwording || !player.mainHandItem.`is`(ItemTags.SWORDS))
                    && (health <= forcePlaceHealth || speed >= forcePlaceMotion || lowArmor)
            Target(entity, predictBounds(entity), health, force)
        }
    }

    private fun NonNullContext.predictBounds(entity: LivingEntity): AABB {
        var box = entity.boundingBox
        if (!motionPredict) return box
        val x = (entity.x - entity.xo).coerceIn(-0.6, 0.6)
        val y = (entity.y - entity.yo).coerceIn(-0.5, 0.5)
        val z = (entity.z - entity.zo).coerceIn(-0.6, 0.6)
        if (x == 0.0 && y == 0.0 && z == 0.0) return box
        repeat(predictTicks) {
            box = sequenceOf(box.move(x, y, z), box.move(x, 0.0, z), box.move(0.0, y, 0.0))
                .firstOrNull { level.noBlockCollision(entity, it) } ?: return box
        }
        return box
    }

    private fun NonNullContext.findPlacements(targets: List<Target>, damage: DamageContext): List<Choice> {
        if (placeMode == PlaceMode.Off
            && breakMode == BreakMode.Off
            && (bbtt || packetBreak == BreakMode.Off)
        ) {
            return emptyList()
        }
        val radius = minOf(placeRange, player.blockInteractionRange() + 2)
        val origin = if (placeRangeMode == RangeMode.Eyes) player.eyePosition else player.position()
        val blocks = BlockPos.betweenClosed(
            BlockPos.containing(origin.subtract(radius, radius + 1, radius)),
            BlockPos.containing(origin.add(radius, radius, radius))
        )
        val choices = ArrayList<Choice>()
        val weapon = attackSlot()?.let(player.inventory::getItem)
        for (pos in blocks) {
            val center = Vec3.atBottomCenterOf(pos.above())
            if (!withinRange(center, placeRange, placeRangeMode) || !isPlaceableBase(pos)) continue
            val box = placingBox(pos, center)
            val candidates = targets.filter { !box.intersects(it.bounds) && it.bounds.distanceToSqr(center) < 144 }
            if (candidates.isEmpty()) continue
            val blockers = level.getEntities(null as Entity?, box)
            if (blockers.any {
                    it !is EndCrystal
                            || !spamPlace && (placeMode == PlaceMode.Multi || weapon == null
                            || !canBreak(it, weapon) || breakAim(it) == null)
                }) continue
            val hit = placementHit(pos) ?: continue
            val collidingDamage = blockers.maxOfOrNull { selfDamage(it.position(), damage) } ?: 0.0
            score(
                Action.Place(pos.immutable(), center),
                hit.location,
                candidates,
                damage,
                choices,
                collidingDamage = collidingDamage
            )
        }
        return choices
    }

    private fun NonNullContext.canPlaceBase(): Boolean =
        basePlaceEnabled
                && placeMode != PlaceMode.Off
                && pendingBase == null
                && !player.isUsingItem
                && (lastBasePlaceTick?.let { player.tickCount - it >= basePlaceDelay } ?: true)
                && (crystalHand() != null || crystalSlot() != null)
                && (obsidianHand() != null || obsidianSlot() != null)

    private fun baseDamageGain(time: Long): Double = when {
        KeybindUtils.isPressed(basePlaceKey) -> basePlaceManualGain
        time - lastCrystalAction < BASE_PLACE_ACTIVE_MS -> basePlaceActiveGain
        else -> basePlaceInactiveGain
    }

    private fun NonNullContext.findBasePlacement(
        targets: List<Target>,
        damage: DamageContext,
        damageToBeat: Double
    ): Choice? {
        val eye = player.eyePosition
        val radius = minOf(basePlaceRange, player.blockInteractionRange() + 1)
        val blocks = BlockPos.betweenClosed(
            BlockPos.containing(eye.subtract(radius, radius, radius)),
            BlockPos.containing(eye.add(radius, radius, radius))
        )
        val choices = ArrayList<Choice>()
        val minimumDamage = maxOf(basePlaceMinDamage, damageToBeat)
        for (pos in blocks) {
            val center = Vec3.atBottomCenterOf(pos.above())
            if (!canBuildBaseAt(pos, center)) continue
            val crystalBox = placingBox(pos, center)
            val blockBox = AABB(pos)
            if (crystalBox.intersects(damage.predictedSelf) || blockBox.intersects(damage.predictedSelf)) continue
            val candidates = targets.filter {
                it.bounds.distanceToSqr(center) < 144
                        && !crystalBox.intersects(it.bounds)
                        && !blockBox.intersects(it.bounds)
            }
            if (candidates.isEmpty()) continue
            val hit = baseHit(pos) ?: continue
            if (placementHit(pos, plannedBase = true) == null) continue
            val action = Action.PlaceBase(pos.immutable(), hit.blockPos, hit.direction, center)
            score(action, hit.location, candidates, damage, choices, minimumBaseDamage = minimumDamage)
        }
        return best(choices)
    }

    private fun NonNullContext.canBuildBaseAt(pos: BlockPos, center: Vec3): Boolean =
        withinRange(Vec3.atCenterOf(pos), basePlaceRange, RangeMode.Eyes)
                && withinRange(center, placeRange, placeRangeMode)
                && hasCrystalSpace(pos)
                && level.getBlockState(pos).canBeReplaced()
                && level.isUnobstructed(
            Blocks.OBSIDIAN.defaultBlockState(),
            pos,
            CollisionContext.placementContext(player)
        )
                && level.getEntities(null as Entity?, placingBox(pos, center)).isEmpty()

    private fun NonNullContext.baseHit(pos: BlockPos): BlockHitResult? {
        val eye = player.eyePosition
        val range = minOf(basePlaceRange, player.blockInteractionRange())
        val collision = CollisionContext.of(player)
        return Direction.entries.mapNotNull { side ->
            val support = pos.relative(side)
            if (!level.isInWorldBounds(support)
                || !level.worldBorder.isWithinBounds(support)
                || !level.isLoaded(support)
                || !isSolidBlock(support)
            ) {
                return@mapNotNull null
            }
            val face = side.opposite
            val shape = level.getBlockState(support).getShape(level, support, collision)
            if (shape.isEmpty) return@mapNotNull null
            shape.toAabbs().mapNotNull { bounds ->
                val offset = face.unitVec3.multiply(bounds.xsize, bounds.ysize, bounds.zsize).scale(0.499)
                val hit = clip(bounds.move(support).center.add(offset))
                hit.takeIf {
                    it.type == HitResult.Type.BLOCK && it.blockPos == support && it.direction == face
                            && eye.distanceToSqr(it.location) <= range * range
                }
            }.minByOrNull { eye.distanceToSqr(it.location) }
        }.minByOrNull { eye.distanceToSqr(it.location) }
    }

    private fun NonNullContext.findBreak(targets: List<Target>, placement: Choice?, damage: DamageContext): Choice? {
        if (breakMode == BreakMode.Off) return null
        val weapon = attackSlot()?.let(player.inventory::getItem) ?: return null
        val choices = ArrayList<Choice>()
        val blocking = ArrayList<Choice>()
        val box = player.boundingBox.inflate(breakRange + 2)
        for (crystal in level.getEntitiesOfClass(EndCrystal::class.java, box)) {
            val choice = findCrystalAttack(crystal, breakMode, placement, targets, damage, weapon) ?: continue
            if (blocksPlacement(crystal, placement)) blocking.add(choice)
            choices.add(choice)
        }
        if (breakMode == BreakMode.All) {
            return choices.minByOrNull { it.target.entity.distanceToSqr(it.action.center) }
        }
        return best(blocking) ?: best(choices)
    }

    private fun NonNullContext.findCrystalAttack(
        crystal: EndCrystal,
        mode: BreakMode,
        placement: Choice?,
        targets: List<Target>,
        damage: DamageContext,
        weapon: ItemStack? = attackSlot()?.let(player.inventory::getItem)
    ): Choice? {
        if (weapon == null || crystal.id in attackedCrystals || !canBreak(crystal, weapon)) return null
        val blocking = blocksPlacement(crystal, placement)
        if (mode == BreakMode.Own && !blocking && ownedCrystals[crystal.id] !== crystal) return null
        if (mode == BreakMode.Target && !blocking) return null
        val aim = breakAim(crystal) ?: return null
        val choices = ArrayList<Choice>()
        val candidates =
            if (blocking || mode == BreakMode.All) listOf(placement?.target ?: targets.first()) else targets
        score(Action.Break(crystal), aim, candidates, damage, choices, bypassDamage = blocking || mode == BreakMode.All)
        return best(choices)
    }

    private fun blocksPlacement(crystal: EndCrystal, placement: Choice?): Boolean {
        val action = placement?.action as? Action.Place ?: return false
        return placingBox(action.pos, action.center).intersects(crystal.boundingBox)
    }

    private fun NonNullContext.selfDamage(center: Vec3, context: DamageContext, solid: BlockPos? = null): Double {
        if (solid == null) return context.selfDamage.getOrPut(center) { calculateSelfDamage(center, context, null) }
        return calculateSelfDamage(center, context, solid)
    }

    private fun NonNullContext.calculateSelfDamage(center: Vec3, context: DamageContext, solid: BlockPos?): Double {
        val current = player.boundingBox
        val standing = DamageUtils.damage(level, center, player, current, ignored = context.ignored, solid = solid)
        if (context.predictedSelf == current) return standing
        return maxOf(
            standing,
            DamageUtils.damage(level, center, player, context.predictedSelf, ignored = context.ignored, solid = solid)
        )
    }

    private fun NonNullContext.score(
        action: Action,
        aim: Vec3,
        targets: List<Target>,
        context: DamageContext,
        choices: MutableList<Choice>,
        collidingDamage: Double = 0.0,
        bypassDamage: Boolean = false,
        minimumBaseDamage: Double = 0.0
    ) {
        val center = action.center
        if (targets.none { it.bounds.distanceToSqr(center) < 144 }) return
        val solid = (action as? Action.PlaceBase)?.pos
        val self = maxOf(selfDamage(center, context, solid), collidingDamage - collidingCrystalThreshold)
        if (totalHealth(player) - maxOf(self, collidingDamage) <= noSuicide) return
        if (solid != null && self > basePlaceMaxSelfDamage) return
        val placing = action !is Action.Break
        val maxSelf = if (placing) placeMaxSelfDamage else breakMaxSelfDamage
        if (self > maxSelf && (!lethalOverride || self > lethalMaxSelfDamage)) return

        for (target in targets) {
            if (!target.entity.isAlive) continue
            val damage = DamageUtils.damage(
                level,
                center,
                target.entity,
                target.bounds,
                ignored = context.ignored,
                solid = solid
            )
            if (damage < minimumBaseDamage) continue
            val lethal = lethalOverride
                    && target.entity.hurtTime == 0
                    && damage > target.health + lethalThreshold
                    && self <= lethalMaxSelfDamage
            val minimum = when {
                target.force -> forcePlaceMinDamage
                placing -> placeMinDamage
                else -> breakMinDamage
            }
            val balance = when {
                target.force -> forcePlaceBalance
                placing -> placeBalance
                else -> breakBalance
            }
            if (lethal || self <= maxSelf && (bypassDamage || damage >= minimum && damage - self >= balance)) {
                choices.add(Choice(action, aim, target, damage, self, lethal))
            }
        }
    }

    private fun best(choices: List<Choice>): Choice? {
        val order = compareBy<Choice> {
            if (damagePriority == DamagePriority.Efficient) it.targetDamage - it.selfDamage else it.targetDamage
        }.thenBy { it.targetDamage }.thenBy { -it.selfDamage }
        val lethal = choices.filter { it.lethal }
            .minWithOrNull(compareBy<Choice> { it.selfDamage }.thenByDescending { it.targetDamage })
        if (lethal != null) return lethal
        val best = choices.maxWithOrNull(order) ?: return null
        return choices.asSequence().filter {
            best.targetDamage - it.targetDamage <= safeTargetLoss
                    && best.selfDamage - it.selfDamage >= safeSelfGain
                    && it.selfDamage < best.selfDamage
        }.minWithOrNull(compareBy<Choice> { it.selfDamage }.thenByDescending { it.targetDamage }) ?: best
    }

    private fun NonNullContext.isPlaceableBase(pos: BlockPos): Boolean {
        if (pendingBase?.pos == pos || !hasCrystalSpace(pos)) return false
        val base = level.getBlockState(pos)
        return base.`is`(Blocks.OBSIDIAN) || base.`is`(Blocks.BEDROCK)
    }

    private fun NonNullContext.hasCrystalSpace(pos: BlockPos): Boolean {
        if (!level.isInWorldBounds(pos)
            || !level.isInWorldBounds(pos.above())
            || !level.isLoaded(pos)
            || !level.worldBorder.isWithinBounds(pos)
            || !player.isWithinBlockInteractionRange(pos, 0.0)
            || !level.isEmptyBlock(pos.above())
        ) {
            return false
        }
        if (!legacyPlace) return true
        val upper = level.getBlockState(pos.above(2))
        return upper.canBeReplaced() && upper.fluidState.isEmpty
    }

    private fun placingBox(pos: BlockPos, center: Vec3): AABB {
        // Vanilla checks a 1 × 2 × 1 column. Legacy mode checks the full crystal hitbox against nearby entities.
        return if (legacyPlace) EntityTypes.END_CRYSTAL.dimensions.makeBoundingBox(center)
        else AABB(pos.x.toDouble(), center.y, pos.z.toDouble(), pos.x + 1.0, center.y + 2.0, pos.z + 1.0)
    }

    private fun NonNullContext.placementHit(pos: BlockPos, plannedBase: Boolean = false): BlockHitResult? {
        val eye = player.eyePosition
        val center = Vec3.atCenterOf(pos)
        val offset = eye.subtract(center)
        val visibleFace = Direction.entries.sortedByDescending { offset.dot(it.unitVec3) }
            .firstOrNull { side ->
                if (offset.dot(side.unitVec3) <= 0.5) return@firstOrNull false
                val trace = clip(center.add(side.unitVec3.scale(0.499)), if (plannedBase) pos else null)
                trace.type == HitResult.Type.BLOCK && trace.blockPos == pos
            }
        if (visibleFace == null && (wallRange <= 0 || eye.distanceToSqr(center) > wallRange * wallRange)) return null
        val side = when (placeSide) {
            PlaceSide.Up -> Direction.UP
            PlaceSide.Down -> Direction.DOWN
            PlaceSide.Closest -> visibleFace ?: Direction.getApproximateNearest(offset)
        }
        return BlockHitResult(center.add(side.unitVec3.scale(0.5)), side, pos, false)
    }

    private fun NonNullContext.canBreak(crystal: EndCrystal, weapon: ItemStack): Boolean =
        crystal.isAlive
                && (!crystal.isInvulnerable || player.isCreative)
                && (!bbtt || crystalAge(crystal) >= bbttFactor)
                && level.getEntity(crystal.id) === crystal
                && level.worldBorder.isWithinBounds(crystal.blockPosition())
                && withinRange(crystal.position(), breakRange, breakRangeMode)
                && player.isWithinAttackRange(weapon, crystal.boundingBox, 0.0)
                && !player.cannotAttackWithItem(weapon, 0)

    private fun crystalAge(crystal: EndCrystal): Long {
        val time = now()
        return time - spawnedAt.getOrPut(crystal.id) { time - crystal.tickCount * 50L }
    }

    private fun NonNullContext.breakAim(crystal: EndCrystal): Vec3? = breakAim(crystal.boundingBox)

    private fun NonNullContext.breakAim(box: AABB): Vec3? {
        val eye = player.eyePosition
        val nearest = Vec3(
            eye.x.coerceIn(box.minX + 0.01, box.maxX - 0.01),
            eye.y.coerceIn(box.minY + 0.01, box.maxY - 0.01),
            eye.z.coerceIn(box.minZ + 0.01, box.maxZ - 0.01)
        )
        if (wallRange > 0 && box.distanceToSqr(eye) <= wallRange * wallRange
            || clip(nearest).type == HitResult.Type.MISS
        ) {
            return nearest
        }
        val center = box.center
        return center.takeIf { clip(it).type == HitResult.Type.MISS }
    }

    private fun NonNullContext.clip(point: Vec3, solid: BlockPos? = null): BlockHitResult {
        val context = if (solid == null) {
            ClipContext(player.eyePosition, point, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player)
        } else {
            object : ClipContext(player.eyePosition, point, Block.OUTLINE, Fluid.NONE, player) {
                override fun getBlockShape(state: BlockState, getter: BlockGetter, pos: BlockPos): VoxelShape =
                    if (pos == solid) Shapes.block() else super.getBlockShape(state, getter, pos)
            }
        }
        return level.clip(context)
    }

    private fun NonNullContext.withinRange(center: Vec3, range: Double, mode: RangeMode): Boolean {
        val from = if (mode == RangeMode.Eyes) player.eyePosition else player.position()
        return from.distanceToSqr(center) <= range * range
    }

    private fun NonNullContext.rotationReady(choice: Choice): Boolean {
        val tolerance = if (choice.action is Action.Break) breakRotationRange else placeRotationRange
        val box = when (val action = choice.action) {
            is Action.Place -> AABB(action.pos).inflate(placeRotationBoxGrow)
            is Action.PlaceBase -> AABB(action.support).inflate(placeRotationBoxGrow)
            is Action.Break -> action.crystal.boundingBox
        }
        return rotationReady(choice.aimPoint, box, tolerance)
    }

    private fun NonNullContext.rotationReady(aimPoint: Vec3, box: AABB, tolerance: Double): Boolean {
        val rotation = RotationManager.getLastRotation()
        val wanted = RotationUtils.calculate(player.eyePosition, aimPoint)
        if (tolerance > 0
            && abs(Mth.wrapDegrees(rotation.yaw - wanted.yaw)) <= tolerance
            && abs(rotation.pitch - wanted.pitch) <= tolerance
        ) {
            return true
        }
        val eye = player.eyePosition
        val ray = eye.add(
            Entity.calculateViewVector(rotation.pitch, rotation.yaw).scale(eye.distanceTo(aimPoint) + 1)
        )
        return box.contains(eye) || box.clip(eye, ray).isPresent
    }

    private fun NonNullContext.perform(choice: Choice): Boolean {
        if (!choice.target.entity.isAlive || totalHealth(player) - choice.selfDamage <= noSuicide) return false
        return when (val action = choice.action) {
            is Action.Place -> placeCrystal(choice, action)
            is Action.PlaceBase -> placeBase(action)
            is Action.Break -> attackCrystal(choice, action.crystal)
        }
    }

    private inline fun <T> NonNullContext.withSnapRotation(aimPoint: Vec3, action: () -> T): T {
        if (rotationMode != RotationMode.C03Snap) return action()

        val rotation = RotationUtils.calculate(player.eyePosition, aimPoint)
        val onGround = player.onGround()
        val horizontalCollision = player.horizontalCollision
        // Vanilla 26.3 disconnects clients that send two position-bearing packets in one tick.
        val restore = ServerboundMovePlayerPacket.Rot(player.yRot, player.xRot, onGround, horizontalCollision)
        connection.send(ServerboundMovePlayerPacket.Rot(rotation.yaw, rotation.pitch, onGround, horizontalCollision))
        return try {
            action()
        } finally {
            connection.send(restore)
        }
    }

    private fun NonNullContext.placeCrystal(choice: Choice, action: Action.Place): Boolean {
        val pos = action.pos
        if ((!spamPlace && pos in pendingPlacements)
            || !withinRange(action.center, placeRange, placeRangeMode)
            || !isPlaceableBase(pos)
        ) {
            return false
        }
        val blockers = level.getEntities(null as Entity?, placingBox(pos, action.center))
        if (blockers.any { it !is EndCrystal || !spamPlace && it.id !in attackedCrystals }) return false
        val hit = placementHit(pos) ?: return false
        val held = crystalHand()
        val hand = held ?: InteractionHand.MAIN_HAND
        if (idPredict) expectedPlacementHit = hit
        val event: PacketEvent.Send?
        val placed = try {
            if (held != null) useCrystal(hand, hit, blockers.isNotEmpty())
            else {
                val slot = crystalSlot() ?: return false
                withSlot(slot, placeSwitch, placeSwitchMethod) { useCrystal(hand, hit, blockers.isNotEmpty()) }
            }
        } finally {
            event = placementPacketEvent
            placementPacketEvent = null
            expectedPlacementHit = null
        }
        // The event can be cancelled or replaced by another module during the placement call.
        val packet = event?.packet as? ServerboundUseItemOnPacket
        if (placed && event != null && !event.isCancelled && packet?.hand == hand && packet.hitResult === hit
            && blockers.all { it.id in attackedCrystals }
        ) {
            predictBreak(choice, action)
        }
        return placed
    }

    private fun NonNullContext.predictBreak(choice: Choice, action: Action.Place) {
        if (!idPredict || predictedAttack != null || pendingAttack != null
            || (breakMode == BreakMode.Off && (bbtt || packetBreak == BreakMode.Off))
            || (bbtt && bbttFactor > 0)
            || (choice.selfDamage > breakMaxSelfDamage && (!choice.lethal || choice.selfDamage > lethalMaxSelfDamage))
        ) return

        val time = now()
        val delay = if (placeSwitch == SwitchMode.Ghost || antiWeakness == SwitchMode.Ghost) 0 else swapDelay * 50L
        if (time - lastBreak < breakDelay || time - lastSwap < delay) return
        val weapon = player.mainHandItem
        val box = EntityTypes.END_CRYSTAL.dimensions.makeBoundingBox(action.center)
        val crystalPos = action.pos.above()
        if (!withinRange(action.center, breakRange, breakRangeMode)
            || !level.worldBorder.isWithinBounds(crystalPos)
            || !player.isWithinBlockInteractionRange(action.pos, 1.0)
            || !player.isWithinAttackRange(weapon, box, 0.0)
            || player.cannotAttackWithItem(weapon, 0)
            || attackSlot() != player.inventory.selectedSlot
        ) return
        val aimPoint = breakAim(box) ?: return
        if (rotationMode.managed && !rotationReady(aimPoint, box, breakRotationRange)) return

        if (!seededEntityIds) {
            // Spawns are observed on the main thread. Seed from existing entities when enabled mid-session.
            highestObservedEntityId =
                level.entitiesForRendering().fold(maxOf(highestObservedEntityId, player.id)) { id, entity ->
                    maxOf(id, entity.id)
                }
            seededEntityIds = true
        }
        // The server allocates increasing IDs globally, so an unseen spawn can invalidate this guess.
        if (highestObservedEntityId !in 1 until Int.MAX_VALUE) return
        val id = highestObservedEntityId + 1
        if (level.getEntity(id) != null) return

        gameMode.ensureHasSentCarriedItem()
        withSnapRotation(aimPoint) { connection.send(ServerboundAttackPacket(id)) }
        swingMode.attackSwing(swingHand(crystalHand() ?: InteractionHand.MAIN_HAND))
        predictedAttack = PredictedAttack(id, action.pos, time + ATTACK_RETRY_MS)
        lastBreak = time
        lastCrystalAction = time
    }

    private fun NonNullContext.placeBase(action: Action.PlaceBase): Boolean {
        if (!canPlaceBase() || !canBuildBaseAt(action.pos, action.center)) return false
        val hit = baseHit(action.pos) ?: return false
        if (hit.blockPos != action.support
            || hit.direction != action.face
            || placementHit(action.pos, plannedBase = true) == null
        ) {
            return false
        }
        val hand = obsidianHand()
        if (hand != null) return useObsidian(hand, hit, action.pos)
        val slot = obsidianSlot() ?: return false
        return withSlot(slot, SwitchMode.Ghost, SwitchMethod.Default) {
            useObsidian(InteractionHand.MAIN_HAND, hit, action.pos)
        }
    }

    private fun NonNullContext.useObsidian(hand: InteractionHand, hit: BlockHitResult, pos: BlockPos): Boolean {
        val stack = player.getItemInHand(hand)
        if (!stack.`is`(Items.OBSIDIAN) || player.getCooldowns().isOnCooldown(stack)) return false
        val context = BlockPlaceContext(player, hand, stack, hit)
        if (context.clickedPos != pos || !context.canPlace()) return false

        // Secondary use lets the obsidian reach the item interaction even when its support has a GUI.
        val input = player.input.keyPresses
        val sentInput = player.lastSentInput
        val sneaking = Input(
            input.forward(),
            input.backward(),
            input.left(),
            input.right(),
            input.jump(),
            true,
            input.sprint()
        )
        val result = try {
            player.input.keyPresses = sneaking
            if (!sentInput.shift()) connection.send(ServerboundPlayerInputPacket(sneaking))
            withSnapRotation(hit.location) { gameMode.useItemOn(player, hand, hit) }
        } finally {
            player.input.keyPresses = input
            if (!sentInput.shift()) connection.send(ServerboundPlayerInputPacket(sentInput))
        }
        lastBasePlaceTick = player.tickCount
        // Client prediction already shows the obsidian, but the crystal must wait for reconciliation.
        pendingBase = PendingBase(pos, level.blockStatePredictionHandler.currentSequence())
        needsCalculation = true
        if (!result.consumesAction()) return false
        if (placeSwing) swingMode.interactSwing(swingHand(hand))
        return true
    }

    private fun NonNullContext.useCrystal(
        hand: InteractionHand,
        hit: BlockHitResult,
        waitingForCrystalRemoval: Boolean
    ): Boolean {
        val stack = player.getItemInHand(hand)
        if (!stack.`is`(Items.END_CRYSTAL) || player.getCooldowns().isOnCooldown(stack)) return false
        val result = withSnapRotation(hit.location) { gameMode.useItemOn(player, hand, hit) }
        val time = now()
        lastPlace = time
        // useItemOn still sends a sequenced interaction when an attacked crystal blocks client prediction.
        if (!result.consumesAction() && !waitingForCrystalRemoval) return false
        lastCrystalAction = time
        replaceUntil = time
        pendingPlacements[hit.blockPos] = time
        if (placeSwing) swingMode.interactSwing(swingHand(hand))
        needsCalculation = true
        return true
    }

    private fun NonNullContext.attackCrystal(choice: Choice, crystal: EndCrystal): Boolean {
        if (crystal.id in attackedCrystals) return false
        val pending = pendingAttack
        if (pending != null) {
            if (crystal !== pending.crystal || now() < pending.readyAt) return false
            try {
                val stack = player.mainHandItem
                if (player.inventory.selectedSlot != pending.slot
                    || !canBreak(crystal, stack)
                    || attackSlot() != pending.slot
                ) {
                    return false
                }
                val aimPoint = breakAim(crystal) ?: return false
                val ignored = if (assumeInstantMine) SpeedMine.predictedAirPositions() else emptySet()
                val damage = selfDamage(crystal.position(), DamageContext(predictBounds(player), ignored))
                if (totalHealth(player) - damage <= noSuicide) return false
                sendAttack(crystal, aimPoint)
            } finally {
                releasePendingAttack()
            }
            placeAfterAttack(crystal)
            return true
        }

        val slot = attackSlot() ?: return false
        if (!canBreak(crystal, player.inventory.getItem(slot))) return false
        val aimPoint = breakAim(crystal) ?: return false
        val delay = if (placeSwitch == SwitchMode.Ghost || antiWeakness == SwitchMode.Ghost) 0 else swapDelay * 50L
        if (now() - lastSwap < delay) return false
        if (slot != player.inventory.selectedSlot) {
            val restore = selectSlot(slot, antiWeakness, weaknessSwitchMethod) ?: return false
            gameMode.ensureHasSentCarriedItem()
            // The server applies main-hand attack modifiers during its equipment tick.
            val equipmentDelay = (level.tickRateManager().millisecondsPerTick() * 2).toLong()
            val time = now()
            val readyAt = time + maxOf(equipmentDelay, delay)
            pendingAttack = PendingAttack(
                choice,
                crystal,
                player.inventory.selectedSlot,
                readyAt,
                readyAt + 350,
                restore
            )
            return false
        }
        sendAttack(crystal, aimPoint)
        placeAfterAttack(crystal)
        return true
    }

    private fun NonNullContext.sendAttack(crystal: EndCrystal, aimPoint: Vec3) {
        withSnapRotation(aimPoint) { gameMode.attack(player, crystal) }
        swingMode.attackSwing(swingHand(crystalHand() ?: InteractionHand.MAIN_HAND))
        val time = now()
        attackedCrystals[crystal.id] = CrystalAttack(crystal.position(), time + ATTACK_RETRY_MS)
        lastBreak = time
        lastCrystalAction = time
        needsCalculation = true
    }

    private fun NonNullContext.placeAfterAttack(crystal: EndCrystal) {
        if (placeMode == PlaceMode.Off || !packetPlace.onBreak) return
        val placement = plan?.placement ?: return
        if (!blocksPlacement(crystal, placement)) return
        when (rotationMode) {
            RotationMode.PersistentSilent -> requestReplacement()
            RotationMode.Silent -> if (rotationReady(placement)) perform(placement)
            else -> perform(placement)
        }
    }

    private fun releasePendingAttack() {
        val pending = pendingAttack ?: return
        pendingAttack = null
        pending.restore()
        needsCalculation = true
    }

    private fun swingHand(preferred: InteractionHand): InteractionHand = when (swingHand) {
        SwingHand.Auto -> preferred
        SwingHand.OffHand -> InteractionHand.OFF_HAND
        SwingHand.MainHand -> InteractionHand.MAIN_HAND
    }

    private fun NonNullContext.crystalHand(): InteractionHand? = when {
        player.offhandItem.`is`(Items.END_CRYSTAL) -> InteractionHand.OFF_HAND
        player.mainHandItem.`is`(Items.END_CRYSTAL) -> InteractionHand.MAIN_HAND
        else -> null
    }

    private fun NonNullContext.crystalSlot(): Int? {
        if (placeSwitch == SwitchMode.Off || player.isUsingItem) return null
        val slots = (0..8).filter { player.inventory.getItem(it).`is`(Items.END_CRYSTAL) }
        return if (placeSwitch == SwitchMode.Legit) slots.firstOrNull()
        else slots.maxByOrNull { player.inventory.getItem(it).count }
    }

    private fun NonNullContext.obsidianHand(): InteractionHand? = when {
        player.offhandItem.`is`(Items.OBSIDIAN) -> InteractionHand.OFF_HAND
        player.mainHandItem.`is`(Items.OBSIDIAN) -> InteractionHand.MAIN_HAND
        else -> null
    }

    private fun NonNullContext.obsidianSlot(): Int? =
        (0..8).firstOrNull { player.inventory.getItem(it).`is`(Items.OBSIDIAN) }

    private inline fun NonNullContext.withSlot(
        slot: Int,
        mode: SwitchMode,
        method: SwitchMethod,
        action: () -> Boolean
    ): Boolean {
        val restore = selectSlot(slot, mode, method) ?: return false
        try {
            return action()
        } finally {
            restore()
        }
    }

    private fun NonNullContext.selectSlot(slot: Int, mode: SwitchMode, method: SwitchMethod): (() -> Unit)? {
        val inventory = player.inventory
        val original = inventory.selectedSlot
        if (slot == original) return {}
        if (mode == SwitchMode.Off) return null
        if (mode == SwitchMode.Legit) {
            inventory.selectedSlot = slot
            return {}
        }
        if (method == SwitchMethod.Default || method == SwitchMethod.None) {
            inventory.selectedSlot = slot
            return { restoreSelectedSlot(original, slot) }
        }

        if (player.containerMenu !== player.inventoryMenu || !player.inventoryMenu.carried.isEmpty) return null
        val destination = if (method == SwitchMethod.Pick) inventory.suitableHotbarSlot else original
        val move = method == SwitchMethod.Move
                && !ItemStack.isSameItemSameComponents(inventory.getItem(slot), inventory.getItem(destination))
        if (destination != slot) swapHotbarItems(slot, destination, move)
        inventory.selectedSlot = destination
        return {
            if (destination != slot && mc.player === player && mc.level === level) {
                swapHotbarItems(slot, destination, move)
            }
            restoreSelectedSlot(original, destination)
        }
    }

    private fun NonNullContext.restoreSelectedSlot(original: Int, temporary: Int) {
        if (player.inventory.selectedSlot != temporary || mc.player !== player || mc.level !== level) return
        player.inventory.selectedSlot = original
        gameMode.ensureHasSentCarriedItem()
    }

    private fun NonNullContext.swapHotbarItems(source: Int, destination: Int, move: Boolean) {
        val menu = player.containerMenu
        if (menu !== player.inventoryMenu) {
            val slot = menu.slots.indexOfFirst { it.container === player.inventory && it.containerSlot == source }
            if (slot >= 0) swap(menu.containerId, slot, destination)
        } else if (move && menu.carried.isEmpty) {
            click(source + 36)
            click(destination + 36)
            click(source + 36)
        } else {
            swap(source + 36, destination)
        }
    }

    private fun NonNullContext.attackSlot(): Int? {
        val inventory = player.inventory
        val attribute = player.getAttribute(Attributes.ATTACK_DAMAGE) ?: return null
        if (!player.hasEffect(MobEffects.WEAKNESS)
            && attribute.value > 0
            && !player.mainHandItem.has(DataComponents.PIERCING_WEAPON)
        ) {
            return inventory.selectedSlot
        }

        // Attack damage isn't synced to the client. Apply the active effects and held item to a copy.
        val unarmed = AttributeInstance(Attributes.ATTACK_DAMAGE) {}.apply { replaceFrom(attribute) }
        player.mainHandItem.forEachModifier(EquipmentSlot.MAINHAND) { type, modifier ->
            if (type == Attributes.ATTACK_DAMAGE) unarmed.removeModifier(modifier)
        }
        for (effect in player.activeEffects) {
            effect.effect.value().createModifiers(effect.amplifier) { type, modifier ->
                if (type == Attributes.ATTACK_DAMAGE) unarmed.addOrReplacePermanentModifier(modifier)
            }
        }
        var bestSlot: Int? = null
        var bestDamage = 0.0
        val candidate = AttributeInstance(Attributes.ATTACK_DAMAGE) {}
        for (slot in listOf(inventory.selectedSlot) + (0..8).filter { it != inventory.selectedSlot }) {
            val stack = inventory.getItem(slot)
            if (stack.has(DataComponents.PIERCING_WEAPON)) continue
            if (slot != inventory.selectedSlot && (antiWeakness == SwitchMode.Off || player.isUsingItem)) break
            candidate.replaceFrom(unarmed)
            stack.forEachModifier(EquipmentSlot.MAINHAND) { type, modifier ->
                if (type == Attributes.ATTACK_DAMAGE) candidate.addOrReplacePermanentModifier(modifier)
            }
            if (slot == inventory.selectedSlot && candidate.value > 0) return slot
            if (candidate.value > bestDamage) {
                bestDamage = candidate.value
                bestSlot = slot
            }
        }
        return bestSlot
    }

    private fun damageText(choice: Choice, target: Boolean, self: Boolean): String = when {
        target && self -> String.format(Locale.ROOT, "%.1f / %.1f", choice.targetDamage, choice.selfDamage)
        target -> String.format(Locale.ROOT, "%.1f", choice.targetDamage)
        else -> String.format(Locale.ROOT, "%.1f", choice.selfDamage)
    }

    private fun renderTargets(mode: RenderMode, targets: List<Target>, chosen: Target?): List<Target> = when (mode) {
        RenderMode.Off -> emptyList()
        RenderMode.Single -> listOfNotNull(chosen)
        RenderMode.Multi -> targets
    }

    private fun withAlpha(color: Color, alpha: Int): Color = Color(color.red, color.green, color.blue, alpha)

    private fun now(): Long = System.nanoTime() / 1_000_000

    private fun totalHealth(entity: LivingEntity): Double = (entity.health + entity.absorptionAmount).toDouble()

    private data class Plan(
        val targets: List<Target>,
        val damage: DamageContext,
        val placement: Choice?,
        val basePlacement: Choice?,
        val attack: Choice?
    )

    private class DamageContext(val predictedSelf: AABB, val ignored: Set<BlockPos>) {
        val selfDamage = HashMap<Vec3, Double>()
    }

    private class CrystalAttack(val position: Vec3, val expires: Long, val predicted: Boolean = false) {
        var confirmed = false
    }

    private data class PredictedAttack(val id: Int, val base: BlockPos, val expires: Long)

    private data class PersistentRotation(val action: Action, val firstTick: Int, val lastTick: Int)

    private data class PendingBase(val pos: BlockPos, val sequence: Int)

    private data class PendingAttack(
        val choice: Choice,
        val crystal: EndCrystal,
        val slot: Int,
        val readyAt: Long,
        val expires: Long,
        val restore: () -> Unit
    )

    private data class Target(
        val entity: LivingEntity,
        val bounds: AABB,
        val health: Double,
        val force: Boolean
    )

    private data class Choice(
        val action: Action,
        val aimPoint: Vec3,
        val target: Target,
        val targetDamage: Double,
        val selfDamage: Double,
        val lethal: Boolean
    )

    private sealed interface Action {
        val center: Vec3

        data class Place(val pos: BlockPos, override val center: Vec3) : Action
        data class PlaceBase(
            val pos: BlockPos,
            val support: BlockPos,
            val face: Direction,
            override val center: Vec3
        ) : Action

        data class Break(val crystal: EndCrystal) : Action {
            override val center: Vec3 get() = crystal.position()
        }
    }

    private class PlacementRenderer {
        var choice: Choice? = null
            private set

        var position: Vec3? = null
            private set

        var scale = 0f
            private set

        private var block: BlockPos? = null
        private var from: Vec3? = null
        private var to: Vec3? = null
        private var movedAt = 0L
        private var fadedAt = 0L
        private var previousScale = 0f

        fun update(placement: Choice?) {
            val time = now()
            val nextBlock = when (val action = placement?.action) {
                is Action.Place -> action.pos
                is Action.PlaceBase -> action.pos
                else -> null
            }
            if (block != nextBlock) {
                if (nextBlock != null) {
                    to = Vec3.atCenterOf(nextBlock)
                    from = position ?: to
                    movedAt = time
                }
                if (block == null || nextBlock == null) {
                    previousScale = scale
                    fadedAt = time
                }
                block = nextBlock
            }
            if (placement != null) choice = placement

            val destination = to ?: return
            val progress = Easing.EASE_OUT_QUART.function.apply(progress(time - movedAt, movingLength))
            position = (from ?: destination).lerp(destination, progress.toDouble())
            val fade = progress(time - fadedAt, fadeLength)
            scale = if (nextBlock != null) {
                Mth.lerp(Easing.EASE_OUT_CUBIC.function.apply(fade), previousScale, 1f)
            } else {
                Mth.lerp(Easing.EASE_IN_CUBIC.function.apply(fade), previousScale, 0f)
            }
            if (scale <= 0f && nextBlock == null) reset()
        }

        fun reset() {
            choice = null
            block = null
            position = null
            from = null
            to = null
            movedAt = 0L
            fadedAt = 0L
            previousScale = 0f
            scale = 0f
        }

        private fun progress(elapsed: Long, duration: Int): Float =
            if (duration == 0) 1f else (elapsed.toFloat() / duration).coerceIn(0f, 1f)
    }
}

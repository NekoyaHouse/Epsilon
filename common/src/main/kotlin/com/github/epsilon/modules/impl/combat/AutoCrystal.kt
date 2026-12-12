package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.events.impl.Render3DEvent
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.PlayerUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.math.MathUtils
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.client.KeyMapping
import net.minecraft.core.BlockPos
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.item.Items
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

object AutoCrystal : Module("Auto Crystal", Category.COMBAT) {

    private enum class AntiWeaknessMode {
        Legit,
        Silent,
        Fast,
    }

    private val sgGeneral = settingGroup("General")
    private val sgAttack = settingGroup("Attack")

    private val swingFix by boolSetting("Swing Fix", true).group(sgGeneral)
    private val onCrystal by boolSetting("On Crystal", true).group(sgGeneral)
    private val onTotem by boolSetting("On Totem", true).group(sgGeneral)
    private val onSword by boolSetting("On Sword", true).group(sgGeneral)
    private val antiWeakness by boolSetting("Anti Weakness", true).group(sgGeneral)
    private val antiWeaknessMode by enumSetting(
        "Anti Weakness Mode",
        AntiWeaknessMode.Legit,
        { antiWeakness },
    ).group(sgGeneral)
    private val swapBackMs by intSetting(
        "Swap Back MS",
        500,
        0..2000,
        10,
        { antiWeakness && antiWeaknessMode == AntiWeaknessMode.Fast },
    ).group(sgGeneral)
    private val onRightClick by boolSetting("On Right Click", true).group(sgGeneral)
    private val attackRange by doubleSetting("Range", 3.0, 0.0..7.0, 0.1).group(sgGeneral)
    private val lightSpeedCrystal by boolSetting("Light Speed Crystal", false).group(sgGeneral)
    private val minAttackDelay by intSetting(
        "Min Attack Delay",
        10,
        0..100,
        1,
        { !lightSpeedCrystal },
    ).group(sgGeneral)
    private val maxAttackDelay by intSetting(
        "Max Attack Delay",
        10,
        0..100,
        1,
        { !lightSpeedCrystal },
    ).group(sgGeneral)
    private val minPlaceDelay by intSetting(
        "Min Place Delay",
        10,
        0..100,
        1,
        { !lightSpeedCrystal },
    ).group(sgGeneral)
    private val maxPlaceDelay by intSetting(
        "Max Place Delay",
        10,
        0..100,
        1,
        { !lightSpeedCrystal },
    ).group(sgGeneral)
    private val breakDelay by intSetting(
        "Break Delay",
        10,
        0..5000,
        5,
        { lightSpeedCrystal },
    ).group(sgGeneral)
    private val placeDelay by intSetting(
        "Place Delay",
        10,
        0..5000,
        5,
        { lightSpeedCrystal },
    ).group(sgGeneral)

    private val ignoreWalls by boolSetting("Ignore Walls", false).group(sgAttack)
    private val pauseOnEat by boolSetting("Pause On Eat", false).group(sgAttack)
    private val pauseOnDeath by boolSetting("Pause On Death", false).group(sgAttack)

    private var attackDelayTicks = 0
    private var placeDelayTicks = 0
    private var antiWeaknessSwapBack = false
    private var deathPaused = false
    private var target: Player? = null

    private val antiWeaknessTimer = TickTimer()
    private val placeTimer = TickTimer()
    private val breakTimer = TickTimer()
    private val deathPauseTimer = TickTimer()

    init {
        onEnable {
            resetState()
        }

        onDisable {
            resetState()
        }

        safeEventHandler<AttackEntityEvent> { event ->
            val entity = event.entity
            if (entity is Player) {
                target = entity
            }

            if (!antiWeakness || entity !is EndCrystal) return@safeEventHandler
            if (canBreakCrystal() || player.mainHandItem.`is`(ItemTags.SWORDS)) return@safeEventHandler

            val sword = InvUtils.find({ it.`is`(ItemTags.SWORDS) }, 0, 8)
            if (!sword.found()) return@safeEventHandler

            when (antiWeaknessMode) {
                AntiWeaknessMode.Legit -> InvUtils.swap(sword.slot, false)
                AntiWeaknessMode.Silent -> {
                    InvUtils.swap(sword.slot, true)
                    antiWeaknessSwapBack = true
                }

                AntiWeaknessMode.Fast -> {
                    InvUtils.swap(sword.slot, true)
                    antiWeaknessTimer.reset()
                    antiWeaknessSwapBack = true
                }
            }
        }

        safeEventHandler<Render3DEvent> {
            if (!lightSpeedCrystal) return@safeEventHandler
            if (mc.gui.screen() != null || !mc.isWindowActive) return@safeEventHandler
            if (isDeathPaused()) return@safeEventHandler
            if (pauseOnEat && PlayerUtils.isEating()) return@safeEventHandler
            if (onRightClick && !mc.options.keyUse.isDown) return@safeEventHandler

            if (breakTimer.tick(breakDelay) && isAllowedAttackItem()) {
                val entity = getRtxTarget(player.yRot, player.xRot, attackRange.toFloat(), ignoreWalls)
                if (entity is EndCrystal) {
                    attackCrystal(entity)
                    breakTimer.reset()
                }
            }

            if (placeTimer.tick(placeDelay) && player.mainHandItem.`is`(Items.END_CRYSTAL)) {
                val hit = mc.hitResult
                if (hit is BlockHitResult && isAbleToCrystal(hit.blockPos)) {
                    KeyMapping.click(mc.options.keyUse.key)
                    placeTimer.reset()
                }
            }
        }

        safeEventHandler<ClientTickEvent.Pre> {
            if (lightSpeedCrystal) return@safeEventHandler
            if (mc.gui.screen() != null || !mc.isWindowActive) return@safeEventHandler
            if (isDeathPaused()) return@safeEventHandler
            if (pauseOnEat && PlayerUtils.isEating()) return@safeEventHandler

            if (placeDelayTicks > 0) {
                placeDelayTicks--
                return@safeEventHandler
            }

            if (onRightClick && !mc.options.keyUse.isDown) return@safeEventHandler
            if (!player.mainHandItem.`is`(Items.END_CRYSTAL)) return@safeEventHandler

            val hit = mc.hitResult
            if (hit is BlockHitResult && isAbleToCrystal(hit.blockPos)) {
                KeyMapping.click(mc.options.keyUse.key)
                placeDelayTicks = MathUtils.getRandom(
                    minOf(minPlaceDelay, maxPlaceDelay),
                    maxOf(minPlaceDelay, maxPlaceDelay),
                )
            }
        }

        safeEventHandler<ClientTickEvent.Post> {
            if (antiWeaknessSwapBack) {
                val shouldSwapBack = when (antiWeaknessMode) {
                    AntiWeaknessMode.Silent -> true
                    AntiWeaknessMode.Fast -> antiWeaknessTimer.tick(swapBackMs)
                    AntiWeaknessMode.Legit -> false
                }
                if (shouldSwapBack) {
                    InvUtils.swapBack()
                    antiWeaknessSwapBack = false
                }
            }

            if (pauseOnDeath) {
                val tracked = target
                if (tracked != null && (tracked.isDeadOrDying || tracked.deathTime > 0 || level.getEntity(tracked.id) == null)) {
                    target = null
                    deathPaused = true
                    deathPauseTimer.reset()
                }
                if (isDeathPaused()) return@safeEventHandler
            } else {
                deathPaused = false
            }

            if (lightSpeedCrystal) return@safeEventHandler
            if (mc.gui.screen() != null || !mc.isWindowActive) return@safeEventHandler
            if (pauseOnEat && PlayerUtils.isEating()) return@safeEventHandler

            if (attackDelayTicks > 0) {
                attackDelayTicks--
                return@safeEventHandler
            }

            if (onRightClick && !mc.options.keyUse.isDown) return@safeEventHandler
            if (!isAllowedAttackItem()) return@safeEventHandler

            val entity = getRtxTarget(player.yRot, player.xRot, attackRange.toFloat(), ignoreWalls)
            if (entity is EndCrystal) {
                attackCrystal(entity)
                attackDelayTicks = MathUtils.getRandom(
                    minOf(minAttackDelay, maxAttackDelay),
                    maxOf(minAttackDelay, maxAttackDelay),
                )
            }
        }
    }

    private fun resetState() {
        attackDelayTicks = 0
        placeDelayTicks = 0
        antiWeaknessSwapBack = false
        deathPaused = false
        target = null
        antiWeaknessTimer.reset()
        placeTimer.reset()
        breakTimer.reset()
        deathPauseTimer.reset()
    }

    private fun isDeathPaused(): Boolean {
        if (!pauseOnDeath || !deathPaused) return false
        if (deathPauseTimer.tick(500)) {
            deathPaused = false
            return false
        }
        return true
    }

    private fun NonNullContext.isAllowedAttackItem(): Boolean {
        if (!onCrystal && !onTotem && !onSword) return true
        val stack = player.mainHandItem
        return (onCrystal && stack.`is`(Items.END_CRYSTAL)) ||
                (onTotem && stack.`is`(Items.TOTEM_OF_UNDYING)) ||
                (onSword && stack.`is`(ItemTags.SWORDS))
    }

    private fun NonNullContext.canBreakCrystal(): Boolean {
        val weakness = player.getEffect(MobEffects.WEAKNESS) ?: return true
        val strength = player.getEffect(MobEffects.STRENGTH)
        return strength != null && strength.amplifier > weakness.amplifier
    }

    private fun NonNullContext.attackCrystal(entity: Entity) {
        if (swingFix) {
            KeyMapping.click(mc.options.keyAttack.key)
        } else {
            gameMode.attack(player, entity)
            SwingMode.Both.attackSwing(InteractionHand.MAIN_HAND)
        }
    }

    private fun NonNullContext.isAbleToCrystal(pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return state.`is`(Blocks.OBSIDIAN) || state.`is`(Blocks.BEDROCK)
    }

    private fun NonNullContext.getRtxTarget(yaw: Float, pitch: Float, distance: Float, ignoreWalls: Boolean): Entity? {
        val blockHit = if (ignoreWalls) null else rayTrace(distance.toDouble(), yaw, pitch)
        val eyePos = player.eyePosition
        var maxDistSq = distance.toDouble() * distance.toDouble()
        if (blockHit != null && blockHit.type != HitResult.Type.MISS) {
            maxDistSq = blockHit.location.distanceToSqr(eyePos)
        }

        val look = Vec3.directionFromRotation(pitch, yaw)
        val end = eyePos.add(look.scale(distance.toDouble()))
        val box = player.boundingBox.expandTowards(look.scale(distance.toDouble())).inflate(1.0, 1.0, 1.0)
        val hit = ProjectileUtil.getEntityHitResult(
            player,
            eyePos,
            end,
            box,
            { !it.isSpectator && it.isPickable },
            maxDistSq,
        ) ?: return null

        val hitDistSq = eyePos.distanceToSqr(hit.location)
        return if (hitDistSq < maxDistSq || blockHit == null) hit.entity else null
    }

    private fun NonNullContext.rayTrace(distance: Double, yaw: Float, pitch: Float): HitResult {
        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val eyePos = player.getEyePosition(partialTick)
        val look = Vec3.directionFromRotation(pitch, yaw)
        val end = eyePos.add(look.scale(distance))
        return level.clip(ClipContext(eyePos, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
    }

}

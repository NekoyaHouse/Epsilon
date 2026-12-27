package com.github.epsilon.modules.impl.combat.elytraspear

import com.github.epsilon.Constants
import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.settings.impl.BoolSetting
import com.github.epsilon.settings.impl.DoubleSetting
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.monster.zombie.Husk
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.Fireworks
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.io.File
import java.io.PrintWriter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min

/**
 * 临时实机多场景自动化测试驱动：仅在环境变量 EPSILON_ELYTRASPEAR_SELFTEST=1 时激活。
 * 在单人集成服务端上构造 6 个真实场景并校验真实服务端 KineticWeapon 伤害、命中次数、拉起防撞与绕障表现。
 */
internal object ElytraSpearSelfTest : AlwaysListening {

    private data class Scenario(
        val name: String,
        val maxTicks: Int,
        val requiredHits: Int,
        val fasterEnabled: Boolean = false,
        val movingTarget: Boolean = false,
        val setupArena: (ServerLevel, ServerPlayer) -> Husk,
    )

    private data class ScenarioResult(
        val name: String,
        val passed: Boolean,
        val hitsConfirmed: Int,
        val serverDamageDealt: Double,
        val minPlayerHealth: Float,
        val ticksElapsed: Int,
        val statesSeen: Set<ElytraSpear.State>,
        val detail: String,
    )

    private const val ARENA_X = 0
    private const val ARENA_Y = 140
    private const val ARENA_Z = 0

    private val scenarios = listOf(
        Scenario(
            name = "1_OpenField_Stationary",
            maxTicks = 320,
            requiredHits = 2,
            setupArena = { level, player ->
                clearAndBuildFloor(level)
                placePlayer(player, ARENA_X + 0.5, ARENA_Y + 0.1, ARENA_Z - 16.0, equipElytraInHotbar = true)
                spawnDummyHusk(level, ARENA_X + 0.5, ARENA_Y.toDouble(), ARENA_Z + 14.0, noAi = true)
            },
        ),
        Scenario(
            name = "2_MovingTarget_Prediction",
            maxTicks = 340,
            requiredHits = 2,
            movingTarget = true,
            setupArena = { level, player ->
                clearAndBuildFloor(level)
                placePlayer(player, ARENA_X + 0.5, ARENA_Y + 0.1, ARENA_Z - 16.0, equipElytraInHotbar = false)
                spawnDummyHusk(level, ARENA_X - 10.0, ARENA_Y.toDouble(), ARENA_Z + 12.0, noAi = true)
            },
        ),
        Scenario(
            name = "3_ObstacleWall_Pathfinding",
            maxTicks = 360,
            requiredHits = 1,
            setupArena = { level, player ->
                clearAndBuildFloor(level)
                // 在玩家与目标之间建造 15 宽 x 14 高实体石墙
                fillBlocks(level, ARENA_X - 7, ARENA_Y, ARENA_Z - 1, ARENA_X + 7, ARENA_Y + 13, ARENA_Z + 1, Blocks.STONE)
                placePlayer(player, ARENA_X + 0.5, ARENA_Y + 0.1, ARENA_Z - 16.0, equipElytraInHotbar = false)
                spawnDummyHusk(level, ARENA_X + 0.5, ARENA_Y.toDouble(), ARENA_Z + 14.0, noAi = true)
            },
        ),
        Scenario(
            name = "4_CoveredRoof_SideApproach",
            maxTicks = 360,
            requiredHits = 1,
            setupArena = { level, player ->
                clearAndBuildFloor(level)
                // 目标头顶 3 格高处建造 9x9 石质屋顶（四周敞开）
                fillBlocks(level, ARENA_X - 4, ARENA_Y + 3, ARENA_Z + 10, ARENA_X + 4, ARENA_Y + 3, ARENA_Z + 18, Blocks.STONE)
                placePlayer(player, ARENA_X + 0.5, ARENA_Y + 0.1, ARENA_Z - 16.0, equipElytraInHotbar = false)
                spawnDummyHusk(level, ARENA_X + 0.5, ARENA_Y.toDouble(), ARENA_Z + 14.0, noAi = true)
            },
        ),
        Scenario(
            name = "5_RaisedEnclosure_PitEntry",
            maxTicks = 360,
            requiredHits = 1,
            setupArena = { level, player ->
                clearAndBuildFloor(level)
                // 目标周围 3 格高围墙（顶部敞开）
                fillBlocks(level, ARENA_X - 3, ARENA_Y, ARENA_Z + 11, ARENA_X + 3, ARENA_Y + 2, ARENA_Z + 17, Blocks.STONE)
                fillBlocks(level, ARENA_X - 2, ARENA_Y, ARENA_Z + 12, ARENA_X + 2, ARENA_Y + 2, ARENA_Z + 16, Blocks.AIR)
                placePlayer(player, ARENA_X + 0.5, ARENA_Y + 0.1, ARENA_Z - 16.0, equipElytraInHotbar = false)
                spawnDummyHusk(level, ARENA_X + 0.5, ARENA_Y.toDouble(), ARENA_Z + 14.0, noAi = true)
            },
        ),
        Scenario(
            name = "6_AirborneTarget_FasterBoost",
            maxTicks = 320,
            requiredHits = 2,
            fasterEnabled = true,
            setupArena = { level, player ->
                clearAndBuildFloor(level)
                // 空中 25 格高玻璃落脚点上的高空目标
                level.setBlockAndUpdate(BlockPos(ARENA_X, ARENA_Y + 24, ARENA_Z + 14), Blocks.GLASS.defaultBlockState())
                placePlayer(player, ARENA_X + 0.5, ARENA_Y + 0.1, ARENA_Z - 16.0, equipElytraInHotbar = false)
                spawnDummyHusk(level, ARENA_X + 0.5, (ARENA_Y + 25).toDouble(), ARENA_Z + 14.0, noAi = true)
            },
        ),
    )

    private var active = false
    private var bootWaitTicks = 0
    private var scenarioIdx = -1
    private var scenarioTicks = 0
    private var setupPending = false
    private var activeTargetUuid: UUID? = null
    private var initialTargetHp = 100.0
    private var initialHits = 0
    private var minPlayerHp = 20.0f
    private var lastLoggedState: ElytraSpear.State? = null
    private val statesSeen = LinkedHashSet<ElytraSpear.State>()
    private val results = ArrayList<ScenarioResult>()
    private var logWriter: PrintWriter? = null

    fun installIfRequested() {
        if (System.getenv("EPSILON_ELYTRASPEAR_SELFTEST") != "1") return
        if (active) return
        active = true
        val logFile = File("elytraspear-selftest.log")
        logWriter = PrintWriter(logFile.bufferedWriter(), true)
        log("SelfTest installed; waiting for singleplayer world...")

        safeEventHandler<ClientTickEvent.Post>(alwaysListening = true) {
            if (!active) return@safeEventHandler
            val server = mc.singleplayerServer ?: return@safeEventHandler
            if (!player.connection.hasClientLoaded()) return@safeEventHandler

            if (scenarioIdx < 0) {
                if (!player.isAlive || player.isDeadOrDying) {
                    player.respawn()
                    bootWaitTicks = 0
                    return@safeEventHandler
                }
                if (mc.gui.screen() != null) {
                    mc.gui.setScreen(null)
                    return@safeEventHandler
                }
                if (++bootWaitTicks < 40) return@safeEventHandler
                startNextScenario()
                return@safeEventHandler
            }

            if (setupPending) return@safeEventHandler
            if (scenarioIdx >= scenarios.size) return@safeEventHandler

            val sc = scenarios[scenarioIdx]
            scenarioTicks++
            statesSeen.add(ElytraSpear.currentState)
            minPlayerHp = min(minPlayerHp, player.health)

            if (lastLoggedState != ElytraSpear.currentState) {
                lastLoggedState = ElytraSpear.currentState
                log("[%s t=%d] state=%s pos=(%.1f,%.1f,%.1f) vel=(%.2f,%.2f,%.2f) speed=%.2f hp=%.1f using=%s",
                    sc.name, scenarioTicks, ElytraSpear.currentState,
                    player.x, player.y, player.z,
                    player.deltaMovement.x, player.deltaMovement.y, player.deltaMovement.z,
                    player.deltaMovement.length(), player.health, player.isUsingItem)
            }

            // 场景 2：在服务端驱动目标左右匀速移动；同时清理刷出的野生敌对生物避免干扰
            val uuid = activeTargetUuid
            if (uuid != null && (sc.movingTarget || scenarioTicks % 20 == 0)) {
                server.execute {
                    val srvLevel = server.overworld()
                    if (scenarioTicks % 20 == 0) {
                        clearWildHostiles(srvLevel, uuid)
                    }
                    if (sc.movingTarget) {
                        val mob = srvLevel.getEntity(uuid) as? Husk ?: return@execute
                        if (mob.isAlive) {
                            val period = 100.0
                            val phase = (scenarioTicks % period.toInt()) / period
                            val targetX = ARENA_X + if (phase < 0.5) -14.0 + phase * 56.0 else 14.0 - (phase - 0.5) * 56.0
                            val dx = (targetX - mob.x).coerceIn(-0.28, 0.28)
                            mob.setPos(mob.x + dx, mob.y, mob.z)
                            mob.deltaMovement = Vec3(dx, 0.0, 0.0)
                        }
                    }
                }
            }

            val hitsDelta = ElytraSpear.totalHitsConfirmed - initialHits
            if (scenarioTicks % 40 == 0) {
                log("[%s t=%d] heartbeat state=%s hits=%d pos=(%.1f,%.1f,%.1f) speed=%.2f hp=%.1f",
                    sc.name, scenarioTicks, ElytraSpear.currentState, hitsDelta,
                    player.x, player.y, player.z, player.deltaMovement.length(), player.health)
            }

            val enoughHits = hitsDelta >= sc.requiredHits && ElytraSpear.currentState == ElytraSpear.State.PullOut
            val done = enoughHits || scenarioTicks >= sc.maxTicks || !player.isAlive
            if (done) {
                finishCurrentScenario(sc, hitsDelta)
            }
        }
    }

    private fun startNextScenario() {
        scenarioIdx++
        if (scenarioIdx >= scenarios.size) {
            finalizeAndExit()
            return
        }
        val sc = scenarios[scenarioIdx]
        val server = mc.singleplayerServer ?: return
        ElytraSpear.isEnabled = false
        setupPending = true
        scenarioTicks = 0
        statesSeen.clear()
        lastLoggedState = null
        minPlayerHp = 20.0f

        configureModuleForScenario(sc)

        server.execute {
            val srvLevel = server.overworld()
            val srvPlayer = server.playerList.players.firstOrNull() ?: return@execute
            // 清理所有可能干扰目标锁定的野生生物
            clearWildHostiles(srvLevel, null)

            val mob = sc.setupArena(srvLevel, srvPlayer)
            activeTargetUuid = mob.uuid
            initialTargetHp = mob.health.toDouble()

            mc.execute {
                ElytraSpear.isEnabled = true
                initialHits = ElytraSpear.totalHitsConfirmed
                setupPending = false
                log("=== START %s (requiredHits=%d maxTicks=%d faster=%s) ===",
                    sc.name, sc.requiredHits, sc.maxTicks, sc.fasterEnabled)
            }
        }
    }

    private fun finishCurrentScenario(sc: Scenario, hitsDelta: Int) {
        val server = mc.singleplayerServer ?: return
        ElytraSpear.isEnabled = false
        setupPending = true
        val uuid = activeTargetUuid
        val seenCopy = LinkedHashSet(statesSeen)
        val elapsed = scenarioTicks
        val minHp = minPlayerHp

        server.execute {
            val srvLevel = server.overworld()
            val mob = uuid?.let { srvLevel.getEntity(it) as? Husk }
            val remainingHp = if (mob != null && mob.isAlive) mob.health.toDouble() else 0.0
            val damageDealt = (initialTargetHp - remainingHp).coerceAtLeast(0.0)
            mob?.discard()

            val srvPlayer = server.playerList.players.firstOrNull()
            val finalPlayerHp = srvPlayer?.health ?: minHp
            val safePlayerHp = min(minHp, finalPlayerHp)
            val passed = hitsDelta >= sc.requiredHits && damageDealt >= 15.0 * sc.requiredHits && safePlayerHp >= 12.0f

            val res = ScenarioResult(
                name = sc.name,
                passed = passed,
                hitsConfirmed = hitsDelta,
                serverDamageDealt = damageDealt,
                minPlayerHealth = safePlayerHp,
                ticksElapsed = elapsed,
                statesSeen = seenCopy,
                detail = String.format(
                    Locale.ROOT,
                    "hits=%d/%d dmg=%.1f minPlayerHp=%.1f ticks=%d states=%s",
                    hitsDelta, sc.requiredHits, damageDealt, safePlayerHp, elapsed, seenCopy,
                ),
            )
            results.add(res)
            log("=== RESULT %s: %s (%s) ===", res.name, if (res.passed) "PASS" else "FAIL", res.detail)

            mc.execute {
                startNextScenario()
            }
        }
    }

    private fun finalizeAndExit() {
        val passed = results.count { it.passed }
        log("==========================================")
        log("SUMMARY: %d/%d scenarios PASSED", passed, results.size)
        for (r in results) {
            log("  [%s] %s -> %s", if (r.passed) "PASS" else "FAIL", r.name, r.detail)
        }
        log("==========================================")
        logWriter?.flush()
        logWriter?.close()
        active = false
        mc.stop()
    }

    private fun configureModuleForScenario(sc: Scenario) {
        for (setting in ElytraSpear.settings) {
            when (setting.name) {
                "Hostiles" -> (setting as? BoolSetting)?.value = true
                "Players" -> (setting as? BoolSetting)?.value = false
                "Debug" -> (setting as? BoolSetting)?.value = true
                "Faster" -> (setting as? BoolSetting)?.value = sc.fasterEnabled
                "Climb Height" -> (setting as? DoubleSetting)?.value = 16.0
                "Staging Distance" -> (setting as? DoubleSetting)?.value = 14.0
            }
        }
    }

    private fun clearAndBuildFloor(level: ServerLevel) {
        fillBlocks(level, ARENA_X - 28, ARENA_Y, ARENA_Z - 28, ARENA_X + 28, ARENA_Y + 35, ARENA_Z + 28, Blocks.AIR)
        fillBlocks(level, ARENA_X - 28, ARENA_Y - 1, ARENA_Z - 28, ARENA_X + 28, ARENA_Y - 1, ARENA_Z + 28, Blocks.STONE)
    }

    private fun fillBlocks(
        level: ServerLevel,
        x0: Int, y0: Int, z0: Int,
        x1: Int, y1: Int, z1: Int,
        block: net.minecraft.world.level.block.Block,
    ) {
        val state = block.defaultBlockState()
        val pos = BlockPos.MutableBlockPos()
        for (x in x0..x1) {
            for (y in y0..y1) {
                for (z in z0..z1) {
                    pos.set(x, y, z)
                    level.setBlock(pos, state, 2)
                }
            }
        }
    }

    private fun placePlayer(player: ServerPlayer, x: Double, y: Double, z: Double, equipElytraInHotbar: Boolean) {
        player.setGameMode(GameType.SURVIVAL)
        player.inventory.clearContent()
        player.health = player.maxHealth
        player.foodData.foodLevel = 20
        player.foodData.setSaturation(20.0f)
        player.fallDistance = 0.0
        player.stopFallFlying()
        player.deltaMovement = Vec3.ZERO

        val elytra = ItemStack(Items.ELYTRA)
        if (equipElytraInHotbar) {
            player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY)
            player.inventory.setItem(2, elytra)
        } else {
            player.setItemSlot(EquipmentSlot.CHEST, elytra)
        }
        player.inventory.setItem(0, ItemStack(Items.NETHERITE_SPEAR))
        val rockets = ItemStack(Items.FIREWORK_ROCKET, 64)
        rockets.set(DataComponents.FIREWORKS, Fireworks(1, emptyList()))
        player.inventory.setItem(1, rockets)
        player.inventory.selectedSlot = 0
        player.inventoryMenu.broadcastFullState()

        player.teleportTo(x, y, z)
        player.setYRot(0.0f)
        player.setXRot(0.0f)
    }

    private fun clearWildHostiles(level: ServerLevel, keepUuid: UUID?) {
        val area = net.minecraft.world.phys.AABB(
            ARENA_X - 96.0, ARENA_Y - 100.0, ARENA_Z - 96.0,
            ARENA_X + 96.0, ARENA_Y + 96.0, ARENA_Z + 96.0,
        )
        for (entity in level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity::class.java, area)) {
            if (entity is ServerPlayer) continue
            if (keepUuid != null && entity.uuid == keepUuid) continue
            entity.discard()
        }
    }

    private fun spawnDummyHusk(level: ServerLevel, x: Double, y: Double, z: Double, noAi: Boolean): Husk {
        val husk = EntityTypes.HUSK.create(level, EntitySpawnReason.COMMAND)!!
        husk.setPos(x, y, z)
        husk.isNoAi = noAi
        husk.setPersistenceRequired()
        husk.getAttribute(Attributes.MAX_HEALTH)?.baseValue = 100.0
        husk.health = 100.0f
        husk.setItemSlot(EquipmentSlot.HEAD, ItemStack(Items.IRON_HELMET)) // 防止白天太阳燃烧干扰伤害统计
        level.addFreshEntity(husk)
        return husk
    }

    private fun log(fmt: String, vararg args: Any?) {
        val line = if (args.isEmpty()) fmt else String.format(Locale.ROOT, fmt, *args)
        Constants.LOGGER.info("[ElytraSpearSelfTest] {}", line)
        logWriter?.println(line)
        logWriter?.flush()
    }
}

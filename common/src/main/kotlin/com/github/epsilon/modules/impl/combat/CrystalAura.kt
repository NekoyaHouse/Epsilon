package com.github.epsilon.modules.impl.combat

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.*
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.render3d.Renderer3D
import com.github.epsilon.kernel.client.KeybindUtils
import com.github.epsilon.kernel.gameplay.inventory.InvUtils
import com.github.epsilon.kernel.gameplay.player.DamageUtils
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.gameplay.rotation.RotationUtils
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.ModuleManager
import com.github.epsilon.managers.RotationManager
import com.github.epsilon.managers.target.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.util.Mth
import net.minecraft.world.InteractionHand
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.*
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
import java.awt.Color
import java.util.*
import kotlin.math.*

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

    private enum class RenderMode {
        Normal,
        Smooth,
        Fading,
        Gradient,
        None,
    }

    private enum class ShapeMode {
        Lines,
        Sides,
        Both;

        fun lines(): Boolean = this == Lines || this == Both
        fun sides(): Boolean = this == Sides || this == Both
    }

    private val sgGeneral = settingGroup("General")
    private val sgSwitch = settingGroup("Switch")
    private val sgPlace = settingGroup("Place")
    private val sgFacePlace = settingGroup("Face Place")
    private val sgBreak = settingGroup("Break")
    private val sgPause = settingGroup("Pause")
    private val sgRender = settingGroup("Render")

    private val targetRange by doubleSetting("Target Range", 10.0, 0.0..16.0, 0.1).group(sgGeneral)
    private val predictMovement by boolSetting("Predict Movement", false).group(sgGeneral)
    private val minDamage by doubleSetting("Min Damage", 6.0, 0.0..36.0, 0.1).group(sgGeneral)
    private val maxDamage by doubleSetting("Max Damage", 6.0, 0.0..36.0, 0.1).group(sgGeneral)
    private val antiSuicide by boolSetting("Anti Suicide", true).group(sgGeneral)
    private val ignoreNakeds by boolSetting("Ignore Nakeds", false).group(sgGeneral)
    private val rotate by boolSetting("Rotate", true).group(sgGeneral)
    private val rotationSpeed by intSetting("Rotation Speed", 180, 10..180, 10, { rotate }).group(sgGeneral)
    private val rotationPriority by enumSetting("Rotation Priority", RotationPriority.Low, { rotate }).group(sgGeneral)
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

    private val renderMode by enumSetting("Render Mode", RenderMode.Normal).group(sgRender)
    private val renderPlace by boolSetting(
        "Render Place",
        true,
        { renderMode == RenderMode.Normal },
    ).group(sgRender)
    private val placeRenderTime by intSetting(
        "Place Time",
        10,
        0..20,
        1,
        { renderMode == RenderMode.Normal && renderPlace },
    ).group(sgRender)
    private val renderBreak by boolSetting(
        "Render Break",
        false,
        { renderMode == RenderMode.Normal },
    ).group(sgRender)
    private val breakRenderTime by intSetting(
        "Break Time",
        13,
        0..20,
        1,
        { renderMode == RenderMode.Normal && renderBreak },
    ).group(sgRender)
    private val smoothness by intSetting(
        "Smoothness",
        10,
        0..20,
        1,
        { renderMode == RenderMode.Smooth },
    ).group(sgRender)
    private val height by doubleSetting(
        "Height",
        0.7,
        0.0..1.0,
        0.05,
        { renderMode == RenderMode.Gradient },
    ).group(sgRender)
    private val renderTime by intSetting(
        "Render Time",
        10,
        0..20,
        1,
        { renderMode == RenderMode.Smooth || renderMode == RenderMode.Fading || renderMode == RenderMode.Gradient },
    ).group(sgRender)
    private val shapeMode by enumSetting(
        "Shape Mode",
        ShapeMode.Both,
        { renderMode != RenderMode.None },
    ).group(sgRender)
    private val sideColor by colorSetting(
        "Side Color",
        Color(255, 255, 255, 45),
        true,
        { shapeMode.sides() && renderMode != RenderMode.None },
    ).group(sgRender)
    private val lineColor by colorSetting(
        "Line Color",
        Color(255, 255, 255),
        true,
        { shapeMode.lines() && renderMode != RenderMode.None },
    ).group(sgRender)
    private val lineWidth by doubleSetting(
        "Line Width",
        2.0,
        1.0..3.0,
        0.5,
        { shapeMode.lines() && renderMode != RenderMode.None },
    ).group(sgRender)
    private val renderDamageText by boolSetting(
        "Damage",
        true,
        { renderMode != RenderMode.None },
    ).group(sgRender)
    private val damageColor by colorSetting(
        "Damage Color",
        Color(255, 255, 255),
        true,
        { renderMode != RenderMode.None && renderDamageText },
    ).group(sgRender)
    private val damageTextScale by doubleSetting(
        "Damage Scale",
        1.25,
        1.0..4.0,
        0.05,
        { renderMode != RenderMode.None && renderDamageText },
    ).group(sgRender)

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

    private var placeRenderTimer = 0
    private var breakRenderTimer = 0
    private var hasPlaceRenderPos = false
    private val placeRenderPos = BlockPos.MutableBlockPos()
    private val breakRenderPos = BlockPos.MutableBlockPos()
    private var renderBoxOne: AABB? = null
    private var renderBoxTwo: AABB? = null
    private var renderDamage = 0.0
    private val fadingBlocks = ArrayList<FadingBlock>()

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
            placeRenderTimer = 0
            breakRenderTimer = 0
            hasPlaceRenderPos = false
            renderBoxOne = null
            renderBoxTwo = null
            renderDamage = 0.0
        }

        onDisable {
            targets.clear()
            placedCrystals.clear()
            attemptedBreaks.clear()
            waitingToExplode.clear()
            removed.clear()
            bestTarget = null
            placeRenderTimer = 0
            breakRenderTimer = 0
            hasPlaceRenderPos = false
            renderBoxOne = null
            renderBoxTwo = null
            renderDamage = 0.0
        }

        handler<GameLeftEvent>(alwaysListening = true) {
            fadingBlocks.clear()
        }

        handler<RespawnEvent>(alwaysListening = true) {
            fadingBlocks.clear()
        }

        handler<ClientTickEvent.Pre>(alwaysListening = true) {
            if (fadingBlocks.isEmpty()) return@handler
            val iterator = fadingBlocks.iterator()
            while (iterator.hasNext()) {
                val block = iterator.next()
                block.ticks--
                if (block.ticks <= 0) {
                    iterator.remove()
                }
            }
        }

        safeEventHandler<ClientTickEvent.Pre>(EventPriority.HIGH) {
            // 递减正在放置水晶的等待计时
            if (placing) {
                if (placingTimer > 0) {
                    placingTimer--
                } else {
                    placing = false
                }
            }

            // 每秒重置一次攻击次数统计
            if (ticksPassed < 20) {
                ticksPassed++
            } else {
                ticksPassed = 0
                attacks = 0
            }

            // 递减最佳目标提示计时，并重新计算本 tick 的最佳目标
            if (bestTargetTimer > 0) {
                bestTargetTimer--
            }
            bestTargetDamage = 0.0

            // 递减破坏、放置和切换计时
            if (breakTimer > 0) breakTimer--
            if (placeTimer > 0) placeTimer--
            if (switchTimer > 0) switchTimer--

            // 递减渲染计时
            if (placeRenderTimer > 0) placeRenderTimer--
            if (breakRenderTimer > 0) breakRenderTimer--

            mainItem = player.mainHandItem.item
            offItem = player.offhandItem.item

            // 更新等待爆炸的水晶；达到存活阈值后从待删除集合中移除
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

            // 查找目标
            findTargets()

            if (targets.isNotEmpty()) {
                // 依次尝试破坏和放置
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

        safeEventHandler<Render3DEvent>(alwaysListening = true) { event ->
            renderFadingBlocks(event.renderer)

            if (!isEnabled || renderMode == RenderMode.None) return@safeEventHandler

            when (renderMode) {
                RenderMode.Normal -> {
                    val width = lineWidth.toFloat()
                    if (renderPlace && placeRenderTimer > 0) {
                        renderBox(event.renderer, AABB(placeRenderPos), sideColor, lineColor, width, shapeMode)
                    }
                    if (renderBreak && breakRenderTimer > 0) {
                        renderBox(event.renderer, AABB(breakRenderPos), sideColor, lineColor, width, shapeMode)
                    }
                }

                RenderMode.Smooth -> {
                    if (placeRenderTimer <= 0) return@safeEventHandler

                    val targetBox = AABB(placeRenderPos)
                    val currentBox = renderBoxOne ?: targetBox
                    renderBoxTwo = targetBox

                    val smoothFactor = max(1, smoothness).toDouble()
                    val offsetX = (targetBox.minX - currentBox.minX) / smoothFactor
                    val offsetY = (targetBox.minY - currentBox.minY) / smoothFactor
                    val offsetZ = (targetBox.minZ - currentBox.minZ) / smoothFactor

                    val nextBox = AABB(
                        currentBox.minX + offsetX,
                        currentBox.minY + offsetY,
                        currentBox.minZ + offsetZ,
                        currentBox.maxX + offsetX,
                        currentBox.maxY + offsetY,
                        currentBox.maxZ + offsetZ,
                    )
                    renderBoxOne = nextBox
                    renderBox(event.renderer, nextBox, sideColor, lineColor, lineWidth.toFloat(), shapeMode)
                }

                RenderMode.Gradient -> {
                    if (placeRenderTimer <= 0) return@safeEventHandler

                    val x = placeRenderPos.x.toDouble()
                    val y = (placeRenderPos.y + 1).toDouble()
                    val z = placeRenderPos.z.toDouble()
                    val bottomSide = Color(sideColor.red, sideColor.green, sideColor.blue, 0)
                    val bottomLine = Color(lineColor.red, lineColor.green, lineColor.blue, 0)

                    if (shapeMode.sides()) {
                        event.renderer.quadHorizontal(x, y, z, x + 1.0, z + 1.0, sideColor)
                        event.renderer.gradientQuadVertical(x, y, z, x + 1.0, y - height, z, bottomSide, sideColor)
                        event.renderer.gradientQuadVertical(x, y, z, x, y - height, z + 1.0, bottomSide, sideColor)
                        event.renderer.gradientQuadVertical(
                            x + 1.0,
                            y,
                            z,
                            x + 1.0,
                            y - height,
                            z + 1.0,
                            bottomSide,
                            sideColor
                        )
                        event.renderer.gradientQuadVertical(
                            x,
                            y,
                            z + 1.0,
                            x + 1.0,
                            y - height,
                            z + 1.0,
                            bottomSide,
                            sideColor
                        )
                    }

                    if (shapeMode.lines()) {
                        val width = lineWidth.toFloat()
                        event.renderer.line(x, y, z, x + 1.0, y, z, lineColor, width)
                        event.renderer.line(x, y, z, x, y, z + 1.0, lineColor, width)
                        event.renderer.line(x + 1.0, y, z, x + 1.0, y, z + 1.0, lineColor, width)
                        event.renderer.line(x, y, z + 1.0, x + 1.0, y, z + 1.0, lineColor, width)

                        event.renderer.line(x, y, z, x, y - height, z, lineColor, bottomLine, width)
                        event.renderer.line(x + 1.0, y, z, x + 1.0, y - height, z, lineColor, bottomLine, width)
                        event.renderer.line(x, y, z + 1.0, x, y - height, z + 1.0, lineColor, bottomLine, width)
                        event.renderer.line(
                            x + 1.0,
                            y,
                            z + 1.0,
                            x + 1.0,
                            y - height,
                            z + 1.0,
                            lineColor,
                            bottomLine,
                            width
                        )
                    }
                }

                RenderMode.Fading, RenderMode.None -> Unit
            }
        }

        safeEventHandler<Render2DEvent.Level> { event ->
            if (renderMode == RenderMode.None || !renderDamageText) return@safeEventHandler
            if (placeRenderTimer <= 0 && breakRenderTimer <= 0) return@safeEventHandler
            if (!hasPlaceRenderPos) return@safeEventHandler

            val anchor = if (renderMode == RenderMode.Smooth) {
                val box = renderBoxOne ?: return@safeEventHandler
                Vec3(box.minX + 0.5, box.minY + 0.5, box.minZ + 0.5)
            } else {
                Vec3(placeRenderPos.x + 0.5, placeRenderPos.y + 0.5, placeRenderPos.z + 0.5)
            }

            val projected = WorldToScreen.calcWorld2Screen(anchor) ?: return@safeEventHandler
            if (!projected.x.isFinite() || !projected.y.isFinite()) return@safeEventHandler

            val perspectiveScale = WorldToScreen.calcScale(anchor)
            if (!perspectiveScale.isFinite() || perspectiveScale <= 0.0f) return@safeEventHandler

            val fontSize = perspectiveScale * damageTextScale.toFloat() * 3.2f
            val text = String.format(Locale.ROOT, "%.1f", renderDamage)
            val textWidth = event.textMetrics.getWidth(text, fontSize)
            val textHeight = event.textMetrics.getHeight(fontSize)
            val x = projected.x - textWidth * 0.5f
            val y = projected.y - textHeight * 0.5f

            val screenWidth = LuminRenderSystem.getScaledWidth()
            val screenHeight = LuminRenderSystem.getScaledHeight()
            if (x + textWidth < 0.0f || y + textHeight < 0.0f || x > screenWidth || y > screenHeight) {
                return@safeEventHandler
            }

            val canvas = event.canvas
            val shadowOffset = maxOf(0.5f, fontSize * 0.06f)
            val shadowColor = Color(0, 0, 0, (damageColor.alpha * 0.6f).roundToInt().coerceIn(0, 255))
            canvas.addText(text, x + shadowOffset, y + shadowOffset, fontSize, shadowColor)
            canvas.addText(text, x, y, fontSize, damageColor)
        }
    }

    private fun NonNullContext.doBreakCrystal() {
        if (!doBreak || breakTimer > 0 || switchTimer > 0 || attacks >= attackFrequency) {
            return
        }
        if (shouldPause(PauseMode.Break)) return

        var bestDamage = 0f
        var crystal: Entity? = null

        // 查找当前最适合破坏的水晶
        for (entity in level.entitiesForRendering()) {
            val damage = getBreakDamage(entity, true)
            if (damage > bestDamage) {
                bestDamage = damage
                crystal = entity
            }
        }

        // 破坏找到的水晶
        if (crystal != null) {
            doBreakCrystal(crystal)
        }
    }

    private fun NonNullContext.getBreakDamage(entity: Entity, checkCrystalAge: Boolean): Float {
        // 检查是否为水晶
        if (entity !is EndCrystal) return 0f

        // 仅破坏由本模块放置的水晶
        if (onlyBreakOwn && !placedCrystals.contains(entity.id)) return 0f

        // 检查该水晶是否已被标记为移除
        if (removed.contains(entity.id)) return 0f

        // 检查已经尝试破坏的次数
        if (attemptedBreaks.get(entity.id) > breakAttempts) return 0f

        // 检查水晶已存在的刻数
        if (checkCrystalAge && entity.tickCount < ticksExisted) return 0f

        // 检查距离
        if (isOutOfRange(entity.position(), entity.blockPosition(), false)) return 0f

        // 检查对自己造成的伤害以及防自杀限制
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

        // 检查对目标的伤害以及炸脸阈值
        val damage = getDamageToTargets(entity.position(), scanPos, true, false)
        val minimumDamage = if (shouldFacePlace()) min(minDamage, 1.5) else minDamage
        if (damage < minimumDamage) return 0f

        return damage
    }

    private fun NonNullContext.doBreakCrystal(crystal: Entity) {
        if (antiWeakness) {
            val weakness = player.getEffect(MobEffects.WEAKNESS)
            val strength = player.getEffect(MobEffects.STRENGTH)

            // 检查力量效果是否足以抵消虚弱
            if (weakness != null && (strength == null || strength.amplifier <= weakness.amplifier)) {
                // 检查当前手持物品是否已经能够正常造成伤害
                if (!isValidWeaknessItem(player.mainHandItem, crystal)) {
                    // 查找可用于破坏水晶的合适物品
                    val item = InvUtils.findInHotbar { stack -> isValidWeaknessItem(stack, crystal) }
                    if (!item.found()) return

                    InvUtils.swap(item.slot, false)
                    switchTimer = 1
                    return
                }
            }
        }

        // 攻击水晶

        var attacked = true

        if (rotate) {
            val rotation = RotationUtils.calculate(crystal.boundingBox.center)
            RotationManager.setRotations(rotation, rotationSpeed.toDouble(), rotationPriority)

            if (isRotated(rotation)) {
                attackCrystal(crystal)
                breakTimer = breakDelay
            } else {
                attacked = false
            }
        } else {
            attackCrystal(crystal)
            breakTimer = breakDelay
        }

        // 更新破坏状态，避免在短时间内重复选择同一个水晶
        if (attacked) {
            removed.add(crystal.id)
            attemptedBreaks.put(crystal.id, attemptedBreaks.get(crystal.id) + 1)
            waitingToExplode.put(crystal.id, 0)

            breakRenderPos.set(crystal.blockPosition()).move(0, -1, 0)
            breakRenderTimer = breakRenderTime
        }
    }

    private fun NonNullContext.isValidWeaknessItem(itemStack: ItemStack, crystal: Entity): Boolean {
        return DamageUtils.getAttackDamage(player, crystal, itemStack) > 0f
    }

    private fun NonNullContext.attackCrystal(entity: Entity) {
        connection.send(ServerboundAttackPacket(entity.id))
        swingMode.attackSwing(InteractionHand.MAIN_HAND)
        attacks++
    }

    private fun NonNullContext.doPlaceCrystal() {
        if (!doPlace || placeTimer > 0) return

        if (shouldPause(PauseMode.Place)) return

        // 快捷栏或副手没有末影水晶时直接返回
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
            // 自动切换关闭时，只有任一手已经持有水晶才继续
        } else if (mainItem != Items.END_CRYSTAL && offItem != Items.END_CRYSTAL) {
            return
        }

        // 检查多水晶场景，避免重复放置
        for (entity in level.entitiesForRendering()) {
            if (getBreakDamage(entity, false) > 0f) return
        }

        var bestDamage = 0f
        var bestBlockPos: BlockPos? = null
        var isSupport = support != SupportMode.Disabled

        // 初始化放置候选搜索
        val radius = ceil(placeRange).toInt()
        val origin = player.blockPosition()

        for (x in origin.x - radius..origin.x + radius) {
            for (y in origin.y - radius..origin.y + radius) {
                for (z in origin.z - radius..origin.z + radius) {
                    val candidate = BlockPos(x, y, z)
                    val blockState = level.getBlockState(candidate)

                    // 检查候选方块是否为基岩或黑曜石；支撑模式关闭时直接跳过其他方块
                    val hasBlock = blockState.`is`(Blocks.BEDROCK) || blockState.`is`(Blocks.OBSIDIAN)
                    if (!hasBlock && (!isSupport || !blockState.canBeReplaced())) continue

                    // 检查候选位置上方是否有空气
                    scanPos.set(candidate).move(0, 1, 0)
                    if (!level.getBlockState(scanPos).isAir) continue

                    if (placement112) {
                        scanPos.move(0, 1, 0)
                        if (!level.getBlockState(scanPos).isAir) continue
                    }

                    // 检查放置范围
                    val crystalPos = Vec3(x + 0.5, y + 1.0, z + 0.5)
                    scanPos.set(candidate).move(0, 1, 0)
                    if (isOutOfRange(crystalPos, scanPos, true)) continue

                    // 检查对自己造成的伤害以及防自杀限制
                    val selfDamage = DamageUtils.crystalDamage(player, crystalPos, predictMovement, candidate)
                    if (selfDamage > maxDamage || (antiSuicide && selfDamage >= totalHealth(player))) {
                        continue
                    }

                    // 检查对目标的伤害以及炸脸阈值
                    val damage = getDamageToTargets(
                        crystalPos,
                        candidate,
                        false,
                        !hasBlock && support == SupportMode.Fast,
                    )
                    val minimumDamage = if (shouldFacePlace()) min(minDamage, 1.5) else minDamage
                    if (damage < minimumDamage) continue

                    // 检查水晶放置区域是否与实体相交
                    val placementHeight = if (placement112) 1 else 2
                    val box = AABB(
                        x.toDouble(),
                        y + 1.0,
                        z.toDouble(),
                        x + 1.0,
                        y + placementHeight.toDouble(),
                        z + 1.0,
                    )

                    if (level.getEntities(null as Entity?, box) { entity ->
                            !entity.isSpectator && !removed.contains(
                                entity.id
                            )
                        }.isNotEmpty()) continue

                    // 比较目标伤害，优先选择伤害更高的位置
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

        // 在最佳位置放置水晶
        val result = getPlaceInfo(supportBlock)

        if (rotate) {
            val rotation = RotationUtils.calculate(result.location)
            RotationManager.setRotations(rotation, rotationSpeed.toDouble(), rotationPriority)
            if (isRotated(rotation)) {
                placeCrystal(result, bestDamage.toDouble(), if (isSupport) supportBlock else null)
                placeTimer += placeDelay
            }
        } else {
            placeCrystal(result, bestDamage.toDouble(), if (isSupport) supportBlock else null)
            placeTimer += placeDelay
        }
    }

    private fun NonNullContext.isRotated(target: Rotation): Boolean {
        val current = RotationManager.getRotation()
        return abs(Mth.wrapDegrees(target.yaw - current.yaw)) <= rotationSpeed.toFloat()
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
        val unit = side.unitVec3i
        val location = Vec3(
            blockPos.x + 0.5 + unit.x * 0.5,
            blockPos.y + 0.5 + unit.y * 0.5,
            blockPos.z + 0.5 + unit.z * 0.5,
        )
        return BlockHitResult(location, side, blockPos, false)
    }

    private fun NonNullContext.placeCrystal(result: BlockHitResult, damage: Double, supportBlock: BlockPos?) {
        // 切换
        val targetItem = if (supportBlock == null) Items.END_CRYSTAL else Items.OBSIDIAN
        val item = InvUtils.findInHotbar(targetItem)
        if (!item.found()) return

        if (autoSwitch != AutoSwitchMode.None && !item.isOffhand()) {
            InvUtils.swap(item.slot, autoSwitch == AutoSwitchMode.Silent)
        }

        val hand = item.getHand()
        // 放置
        if (supportBlock == null) {
            // 放置水晶
            connection.send(
                ServerboundUseItemOnPacket(
                    hand,
                    result,
                    level.blockStatePredictionHandler.startPredicting().currentSequence()
                )
            )

            swingMode.interactSwing(hand)

            placing = true
            placingTimer = 4
            placingCrystalBlockPos.set(result.blockPos).move(0, 1, 0)

            placeRenderPos.set(result.blockPos)
            hasPlaceRenderPos = true
            renderDamage = damage

            if (renderMode == RenderMode.Normal) {
                placeRenderTimer = placeRenderTime
            } else {
                placeRenderTimer = renderTime
                if (renderMode == RenderMode.Fading && renderTime > 0) {
                    fadingBlocks.removeAll { it.pos == placeRenderPos }
                    fadingBlocks.add(
                        FadingBlock(
                            placeRenderPos.immutable(),
                            sideColor,
                            lineColor,
                            lineWidth.toFloat(),
                            shapeMode,
                            renderTime,
                        ),
                    )
                }
            }
        } else {
            // 放置支撑方块
            val supportHit = getPlaceInfo(supportBlock)

            connection.send(
                ServerboundUseItemOnPacket(
                    hand,
                    supportHit,
                    level.blockStatePredictionHandler.startPredicting().currentSequence()
                )
            )

            swingMode.interactSwing(hand)
            placeTimer += supportDelay

            if (supportDelay == 0) {
                placeCrystal(result, damage, null)
            }
        }

        // Silent 切换模式下恢复原快捷栏槽位
        if (autoSwitch == AutoSwitchMode.Silent) {
            InvUtils.swapBack()
        }
    }

    private fun renderFadingBlocks(renderer: Renderer3D) {
        if (fadingBlocks.isEmpty()) return

        val tickDelta = mc.deltaTracker.getGameTimeDeltaPartialTick(true).toDouble()
        for (block in fadingBlocks) {
            val factor = ((block.ticks - tickDelta) / block.duration).coerceIn(0.0, 1.0)
            val side = Color(
                block.sideColor.red,
                block.sideColor.green,
                block.sideColor.blue,
                (block.sideColor.alpha * factor).roundToInt().coerceIn(0, 255),
            )
            val line = Color(
                block.lineColor.red,
                block.lineColor.green,
                block.lineColor.blue,
                (block.lineColor.alpha * factor).roundToInt().coerceIn(0, 255),
            )
            renderBox(renderer, AABB(block.pos), side, line, block.lineWidth, block.shapeMode)
        }
    }

    private fun renderBox(
        renderer: Renderer3D,
        box: AABB,
        side: Color,
        line: Color,
        lineWidth: Float,
        mode: ShapeMode,
    ) {
        when (mode) {
            ShapeMode.Both -> renderer.box(box, side, line, lineWidth)
            ShapeMode.Sides -> renderer.boxSides(box, side)
            ShapeMode.Lines -> renderer.boxLines(box, line, lineWidth)
        }
    }

    private fun shouldFacePlace(): Boolean {
        if (!facePlace) return false
        if (KeybindUtils.isPressed(forceFacePlace)) return true

        // 检查当前水晶位置是否应对任意目标启用炸脸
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
            // 目标在墙后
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

            // 玩家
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

            // 动物、水生动物、怪物、蝙蝠及其他实体
            if (entity.type !in entities) continue

            // 距离足够近，能够造成伤害
            if (entity.distanceToSqr(player) > targetRange * targetRange) continue

            targets.add(entity)
        }
    }

    private fun totalHealth(entity: LivingEntity): Float {
        return entity.health + max(0f, entity.absorptionAmount)
    }

    private class FadingBlock(
        val pos: BlockPos,
        val sideColor: Color,
        val lineColor: Color,
        val lineWidth: Float,
        val shapeMode: ShapeMode,
        val duration: Int,
    ) {
        var ticks: Int = duration
    }

}

package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.events.impl.Render2DEvent
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.kernel.render.WorldToScreen
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.util.Mth
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import java.awt.Color
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.roundToInt

object DamageParticles : Module("Damage Particles", Category.RENDER) {

    private const val ATTRIBUTION_WINDOW_MS = 1_000L
    private const val ATTACK_FALLBACK_WINDOW_MS = 500L

    private val healColor by colorSetting("Heal Color", Color.GREEN)
    private val damageColor by colorSetting("Damage Color", Color.RED)
    private val fontSize by doubleSetting("Font Size", 5.5, 1.0..32.0, 0.5)
    private val ticks by intSetting("Ticks", 35, 5..60, 1)
    private val onlyOwnDamage by boolSetting("Only Own Damage", false)

    private val healthMap = HashMap<Int, Float>()
    private val selfDamagedAt = ConcurrentHashMap<Int, Long>()
    private val recentAttacks = ConcurrentHashMap<Int, Long>()
    private val particles = ArrayList<DamageParticle>()
    private val formatter = DecimalFormat("#.#", DecimalFormatSymbols.getInstance(Locale.ROOT))

    init {
        onEnable {
            clear()
        }

        onDisable {
            clear()
        }

        handler<GameLeftEvent> {
            clear()
        }

        handler<LevelUpdateEvent> {
            clear()
        }

        handler<ClientEntityEvent.Removed> { event ->
            val entityId = event.entity.id
            healthMap.remove(entityId)
            selfDamagedAt.remove(entityId)
            recentAttacks.remove(entityId)
        }

        safeEventHandler<PacketEvent.Send>(EventPriority.LOWEST) { event ->
            if (event.isCancelled) return@safeEventHandler
            val packet = event.packet as? ServerboundAttackPacket ?: return@safeEventHandler
            val entityId = packet.entityId()
            if (entityId == player.id) return@safeEventHandler
            recentAttacks[entityId] = System.currentTimeMillis()
        }

        safeEventHandler<PacketEvent.Receive>(EventPriority.LOWEST) { event ->
            if (event.isCancelled) return@safeEventHandler
            val packet = event.packet as? ClientboundDamageEventPacket ?: return@safeEventHandler
            val entityId = packet.entityId()
            if (entityId == player.id) return@safeEventHandler

            val now = System.currentTimeMillis()
            val causedBySelf = packet.sourceCauseId() == player.id || packet.sourceDirectId() == player.id
            if (causedBySelf) {
                selfDamagedAt[entityId] = now
                recentAttacks.remove(entityId)
                return@safeEventHandler
            }

            val hasExplicitSource = packet.sourceCauseId() != -1 || packet.sourceDirectId() != -1
            if (!hasExplicitSource && packet.sourceType().`is`(DamageTypes.GENERIC)) {
                val attackedAt = recentAttacks.remove(entityId)
                if (attackedAt != null && now - attackedAt <= ATTACK_FALLBACK_WINDOW_MS) {
                    selfDamagedAt[entityId] = now
                    return@safeEventHandler
                }
            }

            selfDamagedAt.remove(entityId)
            recentAttacks.remove(entityId)
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            val now = System.currentTimeMillis()
            pruneExpired(selfDamagedAt, now, ATTRIBUTION_WINDOW_MS)
            pruneExpired(recentAttacks, now, ATTACK_FALLBACK_WINDOW_MS)

            val random = ThreadLocalRandom.current()
            for (entity in level.entitiesForRendering()) {
                if (entity !is LivingEntity) continue
                if (!onlyOwnDamage && player.distanceTo(entity) > 10.0f) continue

                val prevHealth = healthMap.getOrDefault(entity.id, entity.maxHealth)
                val currentHealth = entity.health + entity.absorptionAmount
                healthMap[entity.id] = currentHealth

                if (prevHealth == currentHealth) continue

                val delta = currentHealth - prevHealth
                val isOwnDamage = delta < 0.0f && consumeOwnDamage(entity.id, player.id, now)
                if (onlyOwnDamage && !isOwnDamage) continue

                val x = entity.x + random.nextDouble(-0.5, 0.5)
                val y = entity.y + entity.boundingBox.ysize / 2.0
                val z = entity.z + random.nextDouble(-0.5, 0.5)
                particles.add(DamageParticle(delta, x, y, z, isOwnDamage))
            }

            particles.removeIf { particle ->
                particle.ticks++ >= ticks
            }
        }

        safeEventHandler<Render2DEvent.Level> { event ->
            if (particles.isEmpty()) return@safeEventHandler

            val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            val screenWidth = LuminRenderSystem.getScaledWidth()
            val screenHeight = LuminRenderSystem.getScaledHeight()
            val metrics = event.textMetrics
            val font = StaticFontLoader.DEFAULT_BOLD
            val halfTicks = ticks / 2.0f
            val entries = ArrayList<RenderEntry>(particles.size)

            for (particle in particles) {
                if (onlyOwnDamage && !particle.isOwnDamage) continue

                val displayTicks = Mth.lerp(
                    partialTick,
                    (particle.ticks - 1).coerceAtLeast(0).toFloat(),
                    particle.ticks.toFloat(),
                )
                val alpha = if (displayTicks < halfTicks) {
                    (displayTicks / 4.0f).coerceIn(0.0f, 1.0f)
                } else {
                    (1.0f - (displayTicks - halfTicks) / halfTicks).coerceIn(0.0f, 1.0f)
                }
                if (alpha <= 0.004f) continue

                val worldPos = Vec3(particle.x, particle.y, particle.z)
                val projected = WorldToScreen.calcWorld2Screen(worldPos) ?: continue
                if (!projected.x.isFinite() || !projected.y.isFinite()) continue

                val perspectiveScale = WorldToScreen.calcScale(worldPos)
                if (!perspectiveScale.isFinite() || perspectiveScale <= 0.0f) continue

                val renderFontSize = perspectiveScale * fontSize.toFloat()
                if (renderFontSize <= 0.5f) continue

                val text = formatter.format(particle.delta)
                val textWidth = metrics.getWidth(text, renderFontSize, font)
                val textHeight = metrics.getHeight(renderFontSize, font)
                val x = projected.x - textWidth * 0.5f
                val y = projected.y - textHeight * 0.5f

                if (x + textWidth < 0.0f || y + textHeight < 0.0f || x > screenWidth || y > screenHeight) {
                    continue
                }

                val baseColor = if (particle.delta > 0.0f) healColor else damageColor
                val textColor = applyOpacity(baseColor, alpha)
                val shadowColor = applyOpacity(Color.BLACK, alpha * (baseColor.alpha / 255.0f))

                entries.add(
                    RenderEntry(
                        text = text,
                        x = x,
                        y = y,
                        depth = projected.z,
                        fontSize = renderFontSize,
                        shadowOffset = maxOf(0.5f, renderFontSize / 10.6f),
                        textColor = textColor,
                        shadowColor = shadowColor,
                    )
                )
            }

            if (entries.isEmpty()) return@safeEventHandler

            entries.sortWith(compareByDescending { it.depth })
            val canvas = event.canvas
            for (entry in entries) {
                canvas.addText(
                    entry.text,
                    entry.x + entry.shadowOffset,
                    entry.y + entry.shadowOffset,
                    entry.fontSize,
                    entry.shadowColor,
                    font,
                )
                canvas.addText(
                    entry.text,
                    entry.x,
                    entry.y,
                    entry.fontSize,
                    entry.textColor,
                    font,
                )
            }
        }
    }

    private fun consumeOwnDamage(entityId: Int, playerId: Int, now: Long): Boolean {
        if (entityId == playerId) return false
        val damagedAt = selfDamagedAt.remove(entityId)
        if (damagedAt != null && now - damagedAt <= ATTRIBUTION_WINDOW_MS) {
            return true
        }
        val attackedAt = recentAttacks.remove(entityId)
        return attackedAt != null && now - attackedAt <= ATTACK_FALLBACK_WINDOW_MS
    }

    private fun pruneExpired(map: ConcurrentHashMap<Int, Long>, now: Long, windowMs: Long) {
        if (map.isEmpty()) return
        map.entries.removeIf { (_, timestamp) -> now - timestamp > windowMs }
    }

    private fun clear() {
        particles.clear()
        healthMap.clear()
        selfDamagedAt.clear()
        recentAttacks.clear()
    }

    private fun applyOpacity(color: Color, opacity: Float): Color {
        val alpha = (color.alpha * opacity.coerceIn(0.0f, 1.0f)).roundToInt().coerceIn(0, 255)
        return Color(color.red, color.green, color.blue, alpha)
    }

    private class DamageParticle(
        val delta: Float,
        val x: Double,
        val y: Double,
        val z: Double,
        val isOwnDamage: Boolean,
        var ticks: Int = 0,
    )

    private class RenderEntry(
        val text: String,
        val x: Float,
        val y: Float,
        val depth: Float,
        val fontSize: Float,
        val shadowOffset: Float,
        val textColor: Color,
        val shadowColor: Color,
    )

}

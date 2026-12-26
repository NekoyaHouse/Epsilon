package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.ClientEntityEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.events.impl.PlayerTickEvent
import com.github.epsilon.interfaces.EntityRenderStateAccessor
import com.github.epsilon.kernel.render.animation.Easing
import com.github.epsilon.managers.FriendManager
import com.github.epsilon.managers.TargetManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.SettingGroup
import com.github.epsilon.settings.group
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.util.ARGB
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.entity.player.Player
import java.awt.Color
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

object HitColor : Module("Hit Color", Category.RENDER) {

    private val sgTargets: SettingGroup = settingGroup("Targets")

    private val color by colorSetting("Color", Color(255, 0, 0, 180))
    private val fadeOut by boolSetting("Fade Out", true)
    private val fadeDuration by doubleSetting("Fade Duration", 0.5, 0.05..3.0, 0.05, visible = { fadeOut })
    private val fadeEasing by enumSetting("Fade Easing", Easing.EASE_OUT_QUAD, visible = { fadeOut })
    private val onlyOwnDamage by boolSetting("Only Own Damage", false)
    private val armor by boolSetting("Armor", true)
    private val heldItems by boolSetting("Held Items", true)

    private val players by boolSetting("Players", true).group(sgTargets)
    private val self by boolSetting("Self", true, { players }).group(sgTargets)
    private val friends by boolSetting("Friends", true).group(sgTargets)
    private val creatures by boolSetting("Creatures", true).group(sgTargets)
    private val monsters by boolSetting("Monsters", true).group(sgTargets)
    private val ambients by boolSetting("Ambients", true).group(sgTargets)
    private val others by boolSetting("Others", true).group(sgTargets)

    private val hitRecords = ConcurrentHashMap<Int, HitRecord>()
    private val recentAttacks = ConcurrentHashMap<Int, Long>()
    private val lastDamagePacketAt = ConcurrentHashMap<Int, Long>()
    private val lastHurtTimes = HashMap<Int, Int>()

    private val activeSubmission: ThreadLocal<SubmissionState> = ThreadLocal.withInitial { SubmissionState.NONE }

    private var customTexture: GpuTexture? = null
    private var customTextureView: GpuTextureView? = null
    private var lastUploadedRgb: Int = Int.MIN_VALUE

    private const val OVERLAY_TEXTURE_SIZE = 16
    private const val VANILLA_RED_OVERLAY = -1291911168
    internal const val CUSTOM_OPACITY_STEPS = 112
    private const val ATTACK_FALLBACK_WINDOW_MS = 500L
    private const val DAMAGE_PACKET_DEDUPE_MS = 100L
    private const val NON_FADE_FALLBACK_WINDOW_MS = 600L

    init {
        onEnable {
            clearState()
        }

        onDisable {
            clearState()
        }

        handler<GameLeftEvent> {
            clearState()
        }

        handler<LevelUpdateEvent> {
            clearState()
        }

        handler<ClientEntityEvent.Removed> { event ->
            val entityId = event.entity.id
            hitRecords.remove(entityId)
            recentAttacks.remove(entityId)
            lastDamagePacketAt.remove(entityId)
            lastHurtTimes.remove(entityId)
        }

        safeEventHandler<AttackEntityEvent>(EventPriority.LOWEST) { event ->
            if (event.isCancelled) return@safeEventHandler
            val entityId = event.entity.id
            if (entityId == player.id) return@safeEventHandler
            recentAttacks[entityId] = System.currentTimeMillis()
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
            val now = System.currentTimeMillis()

            when (val packet = event.packet) {
                is ClientboundDamageEventPacket -> {
                    val entityId = packet.entityId()
                    lastDamagePacketAt[entityId] = now

                    val isOwnDamage = resolveOwnDamage(
                        entityId = entityId,
                        localPlayerId = player.id,
                        sourceCauseId = packet.sourceCauseId(),
                        sourceDirectId = packet.sourceDirectId(),
                        allowAttackFallback = packet.sourceType().`is`(DamageTypes.GENERIC) ||
                            packet.sourceType().`is`(DamageTypes.PLAYER_ATTACK),
                        now = now,
                    )
                    recordHit(entityId, isOwnDamage, now)
                }

                is ClientboundHurtAnimationPacket -> {
                    val entityId = packet.id()
                    val lastDamage = lastDamagePacketAt[entityId]
                    if (lastDamage != null && now - lastDamage <= DAMAGE_PACKET_DEDUPE_MS) {
                        return@safeEventHandler
                    }
                    val isOwnDamage = consumeRecentAttack(entityId, player.id, now)
                    recordHit(entityId, isOwnDamage, now)
                }
            }
        }

        safeEventHandler<PlayerTickEvent.Pre> {
            val now = System.currentTimeMillis()
            val maxRecordAge = recordRetentionWindowMs()
            pruneExpired(recentAttacks, now, ATTACK_FALLBACK_WINDOW_MS)
            pruneExpired(lastDamagePacketAt, now, DAMAGE_PACKET_DEDUPE_MS * 2L)
            hitRecords.entries.removeIf { (_, record) -> now - record.timestamp > maxRecordAge }

            val seenIds = HashSet<Int>()
            for (entity in level.entitiesForRendering()) {
                if (entity !is LivingEntity) continue
                val entityId = entity.id
                seenIds.add(entityId)

                val hurtTime = entity.hurtTime
                val prevHurtTime = lastHurtTimes.put(entityId, hurtTime) ?: 0
                if (hurtTime > prevHurtTime && hurtTime > 0) {
                    val lastPacket = lastDamagePacketAt[entityId]
                    if (lastPacket == null || now - lastPacket > DAMAGE_PACKET_DEDUPE_MS) {
                        val isOwnDamage = consumeRecentAttack(entityId, player.id, now)
                        recordHit(entityId, isOwnDamage, now)
                    }
                }
            }

            lastHurtTimes.keys.removeIf { id -> id !in seenIds }
        }
    }

    fun syncOverlayTexture() {
        if (!isEnabled) return

        val currentColor = color
        val rgb = currentColor.rgb and 0x00FFFFFF
        val existingTexture = customTexture
        val existingView = customTextureView

        val texture = if (existingTexture == null || existingTexture.isClosed || existingView == null) {
            closeOverlayTexture()
            val device = RenderSystem.getDevice()
            val created = device.createTexture(
                { "Epsilon Hit Color Overlay" },
                GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM,
                OVERLAY_TEXTURE_SIZE,
                OVERLAY_TEXTURE_SIZE,
                1,
                1,
            )
            customTexture = created
            customTextureView = device.createTextureView(created)
            lastUploadedRgb = Int.MIN_VALUE
            created
        } else {
            existingTexture
        }

        if (lastUploadedRgb == rgb) return

        val red = (rgb ushr 16) and 0xFF
        val green = (rgb ushr 8) and 0xFF
        val blue = rgb and 0xFF

        NativeImage(OVERLAY_TEXTURE_SIZE, OVERLAY_TEXTURE_SIZE, false).use { pixels ->
            // Rows 8..15 preserve vanilla white flash (e.g. creeper swelling) and NO_OVERLAY at (0, 10).
            for (y in 8 until OVERLAY_TEXTURE_SIZE) {
                for (x in 0 until OVERLAY_TEXTURE_SIZE) {
                    val alpha = ((1.0f - x / 15.0f * 0.75f) * 255.0f).toInt()
                    pixels.setPixel(x, y, ARGB.white(alpha))
                }
            }

            // Row 3 preserves vanilla RED_OVERLAY_V so non-targeted entities keep standard red tint.
            for (x in 0 until OVERLAY_TEXTURE_SIZE) {
                pixels.setPixel(x, OverlayTexture.RED_OVERLAY_V, VANILLA_RED_OVERLAY)
            }

            // Remaining 7 rows (0, 1, 2, 4, 5, 6, 7) store 112 smooth opacity levels for the custom hit color.
            for (step in 0 until CUSTOM_OPACITY_STEPS) {
                val u = step % OVERLAY_TEXTURE_SIZE
                val v = stepToRow(step)
                val opacity = (step + 1).toFloat() / CUSTOM_OPACITY_STEPS.toFloat()
                val overlayAlpha = ((1.0f - opacity) * 255.0f).roundToInt().coerceIn(0, 255)
                pixels.setPixel(u, v, ARGB.color(overlayAlpha, red, green, blue))
            }

            pixels.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), texture)
        }

        lastUploadedRgb = rgb
    }

    fun getCustomOverlayTextureView(): GpuTextureView? {
        if (!isEnabled) return null
        val texture = customTexture ?: return null
        if (texture.isClosed) return null
        return customTextureView
    }

    fun closeOverlayTexture() {
        customTextureView?.close()
        customTextureView = null
        customTexture?.close()
        customTexture = null
        lastUploadedRgb = Int.MIN_VALUE
    }

    fun beginEntitySubmit(state: EntityRenderState): SubmissionState {
        val previous = activeSubmission.get()
        if (!isEnabled || getCustomOverlayTextureView() == null || state !is EntityRenderStateAccessor) {
            activeSubmission.set(SubmissionState.NONE)
            return previous
        }

        val entity = state.`epsilon$getEntity`() as? LivingEntity
        if (entity == null || !isValidEntity(entity)) {
            activeSubmission.set(SubmissionState.NONE)
            return previous
        }

        val now = System.currentTimeMillis()
        val effectiveOpacity = computeEffectiveOpacity(entity, now)
        val overlayCoords = if (effectiveOpacity > 0.0f) {
            packCustomOverlay(effectiveOpacity)
        } else {
            OverlayTexture.NO_OVERLAY
        }

        activeSubmission.set(
            SubmissionState(
                active = true,
                hasCustomOverlay = overlayCoords != OverlayTexture.NO_OVERLAY,
                overlayCoords = overlayCoords,
                applyToLayers = armor,
                applyToItems = heldItems,
                submittingLayer = false,
            )
        )
        return previous
    }

    fun endEntitySubmit(previous: SubmissionState) {
        activeSubmission.set(previous)
    }

    fun setSubmittingLayer(submittingLayer: Boolean): Boolean {
        val current = activeSubmission.get()
        val previous = current.submittingLayer
        if (current.active && previous != submittingLayer) {
            activeSubmission.set(current.copy(submittingLayer = submittingLayer))
        }
        return previous
    }

    fun modifyModelOverlay(originalOverlay: Int): Int {
        val state = activeSubmission.get()
        if (!state.active) return originalOverlay

        if (state.hasCustomOverlay) {
            if (!state.submittingLayer || state.applyToLayers || isVanillaRedOverlay(originalOverlay)) {
                return state.overlayCoords
            }
            return originalOverlay
        }

        return if (isVanillaRedOverlay(originalOverlay)) OverlayTexture.NO_OVERLAY else originalOverlay
    }

    fun modifyItemOverlay(originalOverlay: Int): Int {
        val state = activeSubmission.get()
        if (!state.active) return originalOverlay
        if (state.hasCustomOverlay && state.applyToItems) {
            return state.overlayCoords
        }
        return originalOverlay
    }

    fun isValidEntity(entity: Entity): Boolean {
        if (entity !is LivingEntity) return false

        if (entity is Player) {
            if (entity === mc.player) {
                return players && self
            }
            if (FriendManager.isFriend(entity) || TargetManager.isSameTeam(entity)) {
                return friends
            }
            return players
        }

        return when (entity.type.category) {
            MobCategory.CREATURE, MobCategory.WATER_CREATURE -> creatures
            MobCategory.MONSTER -> monsters
            MobCategory.AMBIENT, MobCategory.WATER_AMBIENT -> ambients
            else -> others
        }
    }

    private fun computeEffectiveOpacity(entity: LivingEntity, now: Long): Float {
        val maxOpacity = color.alpha / 255.0f
        if (maxOpacity <= 0.0f) return 0.0f

        val record = hitRecords[entity.id]
        val fadeFactor = computeFadeFactor(
            record = record,
            hurtTime = entity.hurtTime,
            deathTime = entity.deathTime,
            fadeOut = fadeOut,
            fadeDurationMs = (fadeDuration * 1000.0).roundToInt().toLong().coerceAtLeast(1L),
            fadeEasing = fadeEasing,
            onlyOwnDamage = onlyOwnDamage,
            now = now,
        )

        if (fadeFactor <= 0.0f && record != null && fadeOut) {
            hitRecords.remove(entity.id, record)
        }

        return (maxOpacity * fadeFactor).coerceIn(0.0f, 1.0f)
    }

    private fun resolveOwnDamage(
        entityId: Int,
        localPlayerId: Int,
        sourceCauseId: Int,
        sourceDirectId: Int,
        allowAttackFallback: Boolean,
        now: Long,
    ): Boolean {
        if (entityId == localPlayerId) return false
        if (sourceCauseId == localPlayerId || sourceDirectId == localPlayerId) {
            recentAttacks.remove(entityId)
            return true
        }

        val hasExplicitSource = sourceCauseId != -1 || sourceDirectId != -1
        if (!hasExplicitSource && allowAttackFallback) {
            return consumeRecentAttack(entityId, localPlayerId, now)
        }

        recentAttacks.remove(entityId)
        return false
    }

    private fun consumeRecentAttack(entityId: Int, localPlayerId: Int, now: Long): Boolean {
        if (entityId == localPlayerId) return false
        val attackedAt = recentAttacks.remove(entityId) ?: return false
        return now - attackedAt <= ATTACK_FALLBACK_WINDOW_MS
    }

    private fun recordHit(entityId: Int, isOwnDamage: Boolean, now: Long) {
        if (onlyOwnDamage && !isOwnDamage) return
        hitRecords[entityId] = HitRecord(now, isOwnDamage)
    }

    private fun recordRetentionWindowMs(): Long {
        val configuredFadeMs = (fadeDuration * 1000.0).roundToInt().toLong().coerceAtLeast(1L)
        return maxOf(configuredFadeMs, NON_FADE_FALLBACK_WINDOW_MS) + 250L
    }

    private fun pruneExpired(map: ConcurrentHashMap<Int, Long>, now: Long, windowMs: Long) {
        if (map.isEmpty()) return
        map.entries.removeIf { (_, timestamp) -> now - timestamp > windowMs }
    }

    private fun clearState() {
        hitRecords.clear()
        recentAttacks.clear()
        lastDamagePacketAt.clear()
        lastHurtTimes.clear()
    }

    internal fun computeFadeFactor(
        record: HitRecord?,
        hurtTime: Int,
        deathTime: Int,
        fadeOut: Boolean,
        fadeDurationMs: Long,
        fadeEasing: Easing,
        onlyOwnDamage: Boolean,
        now: Long,
    ): Float {
        val validRecord = record?.takeIf { !onlyOwnDamage || it.isOwnDamage }

        if (fadeOut) {
            if (validRecord == null) return 0.0f
            val elapsed = now - validRecord.timestamp
            if (elapsed < 0L) return 1.0f
            if (elapsed >= fadeDurationMs) return 0.0f
            val progress = (elapsed.toFloat() / fadeDurationMs.toFloat()).coerceIn(0.0f, 1.0f)
            return (1.0f - fadeEasing.function.apply(progress)).coerceIn(0.0f, 1.0f)
        }

        if (onlyOwnDamage) {
            if (validRecord == null) return 0.0f
            val withinWindow = now - validRecord.timestamp <= NON_FADE_FALLBACK_WINDOW_MS
            return if (withinWindow && (hurtTime > 0 || deathTime > 0 || now - validRecord.timestamp <= DAMAGE_PACKET_DEDUPE_MS)) {
                1.0f
            } else {
                0.0f
            }
        }

        if (hurtTime > 0 || deathTime > 0) return 1.0f
        if (validRecord != null && now - validRecord.timestamp <= DAMAGE_PACKET_DEDUPE_MS) return 1.0f
        return 0.0f
    }

    internal fun stepToRow(step: Int): Int {
        val row = step / OVERLAY_TEXTURE_SIZE
        return if (row < OverlayTexture.RED_OVERLAY_V) row else row + 1
    }

    internal fun packCustomOverlay(opacity: Float): Int {
        if (opacity <= 0.004f) return OverlayTexture.NO_OVERLAY
        val clamped = opacity.coerceIn(0.0f, 1.0f)
        val step = (clamped * CUSTOM_OPACITY_STEPS.toFloat()).roundToInt().coerceIn(1, CUSTOM_OPACITY_STEPS) - 1
        val u = step % OVERLAY_TEXTURE_SIZE
        val v = stepToRow(step)
        return OverlayTexture.pack(u, v)
    }

    internal fun isVanillaRedOverlay(overlayCoords: Int): Boolean =
        ((overlayCoords ushr 16) and 0xFFFF) == OverlayTexture.RED_OVERLAY_V

    internal data class HitRecord(
        val timestamp: Long,
        val isOwnDamage: Boolean,
    )

    data class SubmissionState(
        val active: Boolean,
        val hasCustomOverlay: Boolean,
        val overlayCoords: Int,
        val applyToLayers: Boolean,
        val applyToItems: Boolean,
        val submittingLayer: Boolean,
    ) {
        companion object {
            @JvmField
            val NONE = SubmissionState(
                active = false,
                hasCustomOverlay = false,
                overlayCoords = OverlayTexture.NO_OVERLAY,
                applyToLayers = false,
                applyToItems = false,
                submittingLayer = false,
            )
        }
    }

}

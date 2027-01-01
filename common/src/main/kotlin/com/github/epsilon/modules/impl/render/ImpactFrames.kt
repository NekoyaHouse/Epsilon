package com.github.epsilon.modules.impl.render

import com.github.epsilon.events.api.EventPriority
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AfterRender3DEvent
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.graphics.shaders.ImpactFrameShader
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.group
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket
import net.minecraft.util.Util
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.EntityEvent
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.MaceItem
import net.minecraft.world.phys.Vec3
import java.awt.Color

object ImpactFrames : Module("Impact Frames", Category.RENDER) {

    private val triggers = settingGroup("Triggers")
    private val maceSmash by boolSetting("Mace Smash", true).group(triggers)
    private val maceHit by boolSetting("Mace Hit", false).group(triggers)
    private val criticalHit by boolSetting("Critical Hit", false).group(triggers)
    private val meleeHit by boolSetting("Melee Hit", false).group(triggers)
    private val spearHit by boolSetting("Spear Hit", false).group(triggers)
    private val rangedHit by boolSetting("Ranged Hit", false).group(triggers)
    private val kill by boolSetting("Kill", false).group(triggers)
    private val totemPop by boolSetting("Totem Pop", false).group(triggers)
    private val damageTaken by boolSetting("Damage Taken", false).group(triggers)

    private val style by enumSetting("Style", ImpactFrameShader.Style.Ink)
    private val accent by colorSetting("Accent Color", Color.WHITE, allowAlpha = false)
    private val speedLines by boolSetting("Speed Lines", true)
    private val strength by doubleSetting("Strength", 0.9, 0.1..1.0, 0.05)
    private val duration by intSetting("Duration", 140, 50..400, 10)
    private val cooldown by intSetting("Cooldown", 400, 200..2000, 50)

    private var maceTarget: Int? = null
    private var maceAttackAt = 0L
    private var impact: Impact? = null
    private var nextImpactAt = Long.MIN_VALUE
    private var needsWarmup = true

    private const val MACE_HIT_WINDOW_MS = 750L
    private const val DAMAGE_SOURCE_WINDOW_TICKS = 2

    init {
        buttonSetting("Preview", { trigger(null) }, visible = { isEnabled && mc.level != null })

        onDisable {
            resetImpact()
        }

        handler<RespawnEvent> {
            resetImpact()
        }

        handler<LevelUpdateEvent> {
            resetImpact()
        }

        handler<GameLeftEvent> {
            resetImpact()
        }

        safeEventHandler<AttackEntityEvent>(EventPriority.LOWEST) { event ->
            if (!maceHit || event.isCancelled || event.player !== player) return@safeEventHandler
            maceTarget = if (player.weaponItem.item is MaceItem) event.entity.id else null
            maceAttackAt = Util.getMillis()
        }

        handler<AfterRender3DEvent>(EventPriority.LOWEST) {
            if (needsWarmup) {
                needsWarmup = false
                ImpactFrameShader.prepare()
            }
            val current = impact ?: return@handler
            val start = current.startedAt
            val elapsed = if (start == null) 0L else Util.getMillis() - start
            val target = mc.gameRenderer.mainRenderTarget()
            if (elapsed >= duration || (start == null && !ImpactFrameShader.capture(target, current.position))) {
                impact = null
                return@handler
            }

            if (start == null) current.startedAt = Util.getMillis()
            ImpactFrameShader.render(target, elapsed.toFloat() / duration, strength.toFloat(), style, accent, speedLines)
        }
    }

    fun onDamage(packet: ClientboundDamageEventPacket) {
        if (!isEnabled) return
        val player = mc.player ?: return
        val id = packet.entityId()
        if (id == player.id) {
            if (damageTaken) trigger(null)
            return
        }
        if (packet.sourceCauseId() != player.id) return

        val type = packet.sourceType()
        val hit = when {
            type.`is`(DamageTypes.MACE_SMASH) -> maceSmash
            type.`is`(DamageTypes.PLAYER_ATTACK) -> meleeHit ||
                (maceHit && id == maceTarget && Util.getMillis() - maceAttackAt <= MACE_HIT_WINDOW_MS)
            type.`is`(DamageTypes.SPEAR) -> spearHit
            type.`is`(DamageTypes.ARROW) || type.`is`(DamageTypes.TRIDENT) -> rangedHit
            else -> false
        }
        if (id == maceTarget && packet.sourceDirectId() == player.id) maceTarget = null
        if (hit) triggerOnTarget(id)
    }

    fun onCriticalHit(id: Int) {
        if (isEnabled && criticalHit) triggerOnTarget(id, requireOwnDamage = true)
    }

    fun onEntityEvent(packet: ClientboundEntityEventPacket) {
        if (!isEnabled) return
        val enabled = when (packet.eventId) {
            EntityEvent.DEATH -> kill
            EntityEvent.PROTECTED_FROM_DEATH -> totemPop
            else -> false
        }
        if (enabled) triggerOnTarget(packet.entityId, requireOwnDamage = true)
    }

    private fun triggerOnTarget(id: Int, requireOwnDamage: Boolean = false) {
        val player = mc.player ?: return
        val target = mc.level?.getEntity(id) as? LivingEntity ?: return
        if (target === player) return
        if (requireOwnDamage && target.getLastDamageSource(DAMAGE_SOURCE_WINDOW_TICKS)?.entity !== player) return
        trigger(target.boundingBox.center)
    }

    private fun trigger(position: Vec3?) {
        val now = Util.getMillis()
        if (impact != null || now < nextImpactAt) return
        nextImpactAt = now + cooldown
        impact = Impact(position)
    }

    private fun resetImpact() {
        impact = null
        maceTarget = null
        nextImpactAt = Long.MIN_VALUE
        needsWarmup = true
        mc.execute { ImpactFrameShader.close() }
    }

    private class Impact(val position: Vec3?, var startedAt: Long? = null)

}

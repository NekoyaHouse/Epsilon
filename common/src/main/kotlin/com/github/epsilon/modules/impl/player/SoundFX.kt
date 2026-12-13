package com.github.epsilon.modules.impl.player

import com.github.epsilon.events.api.safeEventHandler
import com.github.epsilon.events.impl.AttackEntityEvent
import com.github.epsilon.events.impl.PacketEvent
import com.github.epsilon.kernel.math.MathUtils
import com.github.epsilon.kernel.time.TickTimer
import com.github.epsilon.kernel.time.TimeUnit
import com.github.epsilon.managers.sound.SoundKey
import com.github.epsilon.managers.sound.SoundManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket

object SoundFX : Module("Sound FX", Category.PLAYER) {

    private enum class HitSound {
        UwU,
        Nya,
        Moan,
        OFF,
    }

    private enum class DeathSound {
        NormalMode,
        OFF,
    }

    private val volume by doubleSetting("Volume", 0.35, 0.0..1.0, 0.05)
    private val delay by intSetting("Delay", 0, 0..20, 1)
    private val hitSound by enumSetting("Hit Sound", HitSound.OFF)
    private val deathSound by enumSetting("Death Sound", DeathSound.NormalMode)

    private val timer = TickTimer(TimeUnit.Ticks)

    init {
        setDefaultEnabled(true)

        safeEventHandler<AttackEntityEvent> {
            if (timer.tickAndReset(delay)) {
                playHitSound(hitSound)
            }
        }

        safeEventHandler<PacketEvent.Receive> { event ->
            val packet = event.packet
            if (packet is ClientboundPlayerCombatKillPacket && packet.playerId() == player.id) {
                mc.execute {
                    if (isEnabled) {
                        playDeathSound(deathSound)
                    }
                }
            }
        }
    }

    private fun playHitSound(value: HitSound) {
        when (value) {
            HitSound.UwU -> playSound(SoundKey.UWU)

            HitSound.Nya -> playSound(SoundKey.NYA)

            HitSound.Moan -> {
                val sound = when (MathUtils.getRandom(0, 3)) {
                    0 -> SoundKey.MOAN1
                    1 -> SoundKey.MOAN2
                    2 -> SoundKey.MOAN3
                    else -> SoundKey.MOAN4
                }
                playSound(sound)
            }

            HitSound.OFF -> {}
        }
    }

    private fun playDeathSound(value: DeathSound) {
        when (value) {
            DeathSound.NormalMode -> playSound(SoundKey.DEATH_NORMAL_MODE)

            DeathSound.OFF -> {}
        }
    }

    private fun playSound(key: SoundKey) {
        SoundManager.playSound(key, volume.toFloat())
    }

}

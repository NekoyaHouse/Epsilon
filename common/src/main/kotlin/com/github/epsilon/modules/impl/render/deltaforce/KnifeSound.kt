package com.github.epsilon.modules.impl.render.deltaforce

import com.github.epsilon.Constants
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.client.resources.sounds.Sound
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.client.sounds.*
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

internal class KnifeSound(
    knifeId: String,
    sample: String,
    private val file: Path,
    gain: Float,
) : AbstractTickableSoundInstance(
    SoundEvent.createVariableRangeEvent(
        Identifier.fromNamespaceAndPath(Constants.MOD_ID, "knife/$knifeId/$sample"),
    ),
    SoundSource.UI,
    SoundInstance.createUnseededRandom(),
), LocalAudioStreamProvider {

    init {
        volume = gain
        pitch = 1f
        relative = true
        attenuation = SoundInstance.Attenuation.NONE
    }

    override fun getOrResolve(manager: SoundManager): WeighedSoundEvents {
        if (soundEvent == null) {
            val resolvedSound = Sound(identifier, { 1f }, { 1f }, 1, Sound.Type.FILE, true, false, 16)
            sound = resolvedSound
            soundEvent = WeighedSoundEvents(identifier, null).apply {
                addSound(resolvedSound)
            }
        }
        return soundEvent!!
    }

    override fun openAudioStream(loop: Boolean): CompletableFuture<AudioStream> =
        CompletableFuture.supplyAsync {
            try {
                val input = Files.newInputStream(file)
                try {
                    if (loop) {
                        LoopingAudioStream(::JOrbisAudioStream, input)
                    } else {
                        JOrbisAudioStream(input)
                    }
                } catch (error: Exception) {
                    input.close()
                    throw error
                }
            } catch (error: Exception) {
                throw CompletionException(error)
            }
        }

    fun cancel() {
        volume = 0f
        stop()
    }

    override fun canPlaySound(): Boolean = !isStopped

    override fun tick() = Unit
}

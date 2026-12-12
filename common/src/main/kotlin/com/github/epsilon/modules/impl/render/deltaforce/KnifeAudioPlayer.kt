package com.github.epsilon.modules.impl.render.deltaforce

import com.github.epsilon.kernel.MinecraftWrapper.mc
import java.nio.file.Files
import java.util.concurrent.ThreadLocalRandom

internal class KnifeAudioPlayer(
    private val data: KnifeData,
) {
    private val markerSounds = HashMap<Int, KnifeSound>()
    private val activeSounds = ArrayList<KnifeSound>()
    private var lastSoundTime = -1.0

    fun resetClip() {
        stopAll()
        lastSoundTime = -1.0
    }

    fun update(clip: String, clipTime: Double, gain: Float) {
        val markers = data.playback.soundMarkers(clip)
        if (markers.isEmpty()) {
            lastSoundTime = clipTime
            return
        }

        for (index in markers.indices) {
            val marker = markers[index]
            if (lastSoundTime < marker.start && clipTime >= marker.start && marker.event != null) {
                triggerSample(index, marker.event, gain)
            }
            val end = marker.end
            if (end != null && clipTime >= end) {
                val instance = markerSounds.remove(index)
                if (instance != null && marker.stopOnSequenceExit) {
                    instance.cancel()
                }
            }
        }

        activeSounds.removeIf(KnifeSound::isStopped)
        lastSoundTime = clipTime
    }

    fun stopAll() {
        for (sound in activeSounds) {
            sound.cancel()
        }
        activeSounds.clear()
        markerSounds.clear()
    }

    private fun triggerSample(markerIndex: Int, eventName: String, gain: Float) {
        val samples = data.soundManifest.samplesFor(eventName)
        if (samples.isEmpty()) return
        val sample = samples[ThreadLocalRandom.current().nextInt(samples.size)]
        val file = data.soundsDir.resolve("$sample.ogg")
        if (!Files.isRegularFile(file)) return

        val instance = KnifeSound(data.id, sample, file, gain)
        markerSounds[markerIndex] = instance
        activeSounds.add(instance)
        mc.soundManager.play(instance)
    }
}

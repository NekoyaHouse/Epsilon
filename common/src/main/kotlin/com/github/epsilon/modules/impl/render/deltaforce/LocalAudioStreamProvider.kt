package com.github.epsilon.modules.impl.render.deltaforce

import net.minecraft.client.sounds.AudioStream
import java.util.concurrent.CompletableFuture

interface LocalAudioStreamProvider {
    fun openAudioStream(loop: Boolean): CompletableFuture<AudioStream>
}

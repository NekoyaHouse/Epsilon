package com.github.epsilon.modules.impl.render.deltaforce;

import net.minecraft.client.sounds.AudioStream;

import java.util.concurrent.CompletableFuture;

public interface LocalAudioStreamProvider {

    CompletableFuture<AudioStream> openAudioStream(boolean loop);

}

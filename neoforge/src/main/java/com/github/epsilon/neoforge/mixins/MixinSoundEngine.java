package com.github.epsilon.neoforge.mixins;

import com.github.epsilon.modules.impl.render.deltaforce.LocalAudioStreamProvider;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.CompletableFuture;

/**
 * NeoForge 端 SoundEngine.play 的流式音频分支改为调用 SoundInstance#getStream（NeoForge 扩展接口），
 * 且原版 play 方法体被 NeoForge 移入 playWithoutEvent，因此需要独立的平台混入。
 */
@Mixin(SoundEngine.class)
public class MixinSoundEngine {

    @WrapOperation(
            method = "playWithoutEvent",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/resources/sounds/SoundInstance;getStream(Lnet/minecraft/client/sounds/SoundBufferLibrary;Lnet/minecraft/client/resources/sounds/Sound;Z)Ljava/util/concurrent/CompletableFuture;"
            )
    )
    private CompletableFuture<AudioStream> epsilon$openDeltaForceAudioStream(
            SoundInstance instance,
            SoundBufferLibrary library,
            Sound sound,
            boolean looping,
            Operation<CompletableFuture<AudioStream>> original
    ) {
        if (instance instanceof LocalAudioStreamProvider provider) {
            return provider.openAudioStream(looping);
        }
        return original.call(instance, library, sound, looping);
    }

}

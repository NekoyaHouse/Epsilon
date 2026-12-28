package com.github.epsilon.fabric.mixins;

import com.github.epsilon.modules.impl.render.deltaforce.LocalAudioStreamProvider;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.CompletableFuture;

/**
 * Fabric 端沿用原版 SoundEngine.play 中的 SoundBufferLibrary#getStream 调用点。
 * NeoForge 端该调用点已被改为 SoundInstance#getStream，见 neoforge 子项目同名混入。
 */
@Mixin(SoundEngine.class)
public class MixinSoundEngine {

    @WrapOperation(
            method = "play",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/sounds/SoundBufferLibrary;getStream(Lnet/minecraft/resources/Identifier;Z)Ljava/util/concurrent/CompletableFuture;"
            )
    )
    private CompletableFuture<AudioStream> epsilon$openDeltaForceAudioStream(
            SoundBufferLibrary library,
            Identifier location,
            boolean looping,
            Operation<CompletableFuture<AudioStream>> original,
            @Local(argsOnly = true) SoundInstance instance
    ) {
        if (instance instanceof LocalAudioStreamProvider provider) {
            return provider.openAudioStream(looping);
        }
        return original.call(library, location, looping);
    }

}

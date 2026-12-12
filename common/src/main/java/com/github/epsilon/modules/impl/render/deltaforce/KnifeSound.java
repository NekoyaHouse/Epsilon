package com.github.epsilon.modules.impl.render.deltaforce;

import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.client.sounds.LoopingAudioStream;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.sounds.SoundEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Streams verified local OGG files through Minecraft's audio engine without reloading resource packs. */
final class KnifeSound extends AbstractTickableSoundInstance implements LocalAudioStreamProvider {
    private final Path file;

    KnifeSound(String knife, String sample, Path file, float gain) {
        super(SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("epsilon", "knife/" + knife + "/" + sample)),
            SoundSource.UI, SoundInstance.createUnseededRandom());
        this.file = file;
        volume = gain;
        pitch = 1;
        relative = true;
        attenuation = Attenuation.NONE;
    }

    @Override
    public WeighedSoundEvents getOrResolve(SoundManager manager) {
        if (soundEvent == null) {
            sound = new Sound(identifier, random -> 1, random -> 1, 1, Sound.Type.FILE, true, false, 16);
            soundEvent = new WeighedSoundEvents(identifier, null);
            soundEvent.addSound(sound);
        }
        return soundEvent;
    }

    @Override
    public CompletableFuture<AudioStream> openAudioStream(boolean loop) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                var input = Files.newInputStream(file);
                try {
                    return loop ? new LoopingAudioStream(JOrbisAudioStream::new, input) : new JOrbisAudioStream(input);
                } catch (Exception e) {
                    input.close();
                    throw e;
                }
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        });
    }

    void cancel() { volume = 0; stop(); }
    @Override public boolean canPlaySound() { return !isStopped(); }
    @Override public void tick() {}
}

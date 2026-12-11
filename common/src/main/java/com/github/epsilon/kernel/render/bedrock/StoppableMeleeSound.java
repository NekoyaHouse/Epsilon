package com.github.epsilon.kernel.render.bedrock;

import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/**
 * UI-relative melee weapon sound instance that can be reliably interrupted at any time,
 * including while the underlying OGG buffer is still decoding asynchronously on the sound thread.
 */
public final class StoppableMeleeSound extends AbstractTickableSoundInstance {
    private final boolean attackSound;

    public StoppableMeleeSound(Identifier id, float volume) {
        this(id, volume, false);
    }

    public StoppableMeleeSound(Identifier id, float volume, boolean attackSound) {
        super(SoundEvent.createVariableRangeEvent(id), SoundSource.UI, SoundInstance.createUnseededRandom());
        this.attackSound = attackSound;
        this.volume = volume;
        this.pitch = 1.0f;
        this.looping = false;
        this.delay = 0;
        this.attenuation = Attenuation.NONE;
        this.relative = true;
    }

    public boolean isAttackSound() {
        return attackSound;
    }

    public void cancel() {
        this.volume = 0f;
        this.stop();
    }

    @Override
    public boolean canPlaySound() {
        return !isStopped();
    }

    @Override
    public void tick() {
        // SoundEngine stops the channel immediately whenever isStopped() or !canPlaySound() is true.
    }
}

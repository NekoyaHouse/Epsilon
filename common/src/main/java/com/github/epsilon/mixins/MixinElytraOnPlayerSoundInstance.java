package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.movement.elytrafly.ElytraFly;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.resources.sounds.ElytraOnPlayerSoundInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ElytraOnPlayerSoundInstance.class)
public class MixinElytraOnPlayerSoundInstance {

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;lengthSqr()D"))
    private double epsilon$muteElytra(double speedSquared) {
        return ElytraFly.INSTANCE.mutesElytra() ? 0.0 : speedSquared;
    }

}

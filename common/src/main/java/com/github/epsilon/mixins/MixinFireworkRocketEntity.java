package com.github.epsilon.mixins;

import com.github.epsilon.events.impl.FireworkRotationEvent;
import com.github.epsilon.modules.impl.movement.elytrafly.ElytraFly;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import static com.github.epsilon.kernel.MinecraftWrapper.mc;

@Mixin(FireworkRocketEntity.class)
public class MixinFireworkRocketEntity {

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getLookAngle()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 redirectMovement(LivingEntity instance, Operation<Vec3> original) {
        if (instance == mc.player) {
            FireworkRotationEvent event = new FireworkRotationEvent(instance.getYRot(), instance.getXRot());
            event.post();
            Vec3 look = Entity.calculateViewVector(event.getPitch(), event.getYaw());
            double scale = ElytraFly.INSTANCE.rocketScale();
            return scale == 1.0 ? look : look.scale(scale);
        }
        return original.call(instance);
    }

    @WrapWithCondition(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;addDeltaMovement(DDD)V"))
    private boolean epsilon$applyRocketBoost(LivingEntity rider, double x, double y, double z) {
        return rider != mc.player || !ElytraFly.INSTANCE.usesGrimBoost();
    }

}

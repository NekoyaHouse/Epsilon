package com.github.epsilon.mixins;

import com.github.epsilon.events.impl.FireworkRotationEvent;
import com.github.epsilon.modules.impl.movement.elytrafly.FireworkAttachment;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Unique;
import net.minecraft.network.syncher.EntityDataAccessor;
import java.util.OptionalInt;
import org.spongepowered.asm.mixin.injection.At;

import static com.github.epsilon.kernel.MinecraftWrapper.mc;

@Mixin(FireworkRocketEntity.class)
public class MixinFireworkRocketEntity implements FireworkAttachment {

    @Shadow @Final
    private static EntityDataAccessor<OptionalInt> DATA_ATTACHED_TO_TARGET;

    @Override @Unique
    public int epsilonAttachedEntityId() {
        return ((FireworkRocketEntity) (Object) this).getEntityData().get(DATA_ATTACHED_TO_TARGET).orElse(-1);
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getLookAngle()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 redirectMovement(LivingEntity instance, Operation<Vec3> original) {
        if (instance == mc.player) {
            FireworkRotationEvent event = new FireworkRotationEvent(instance.getYRot(), instance.getXRot());
            event.post();
            return Entity.calculateViewVector(event.getPitch(), event.getYaw());
        }
        return original.call(instance);
    }

}

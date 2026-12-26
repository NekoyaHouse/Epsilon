package com.github.epsilon.mixins;

import com.github.epsilon.events.impl.ClientEntityEvent;
import com.github.epsilon.events.impl.RaytraceEvent;
import com.github.epsilon.events.impl.StrafeEvent;
import com.github.epsilon.modules.impl.movement.Velocity;
import com.github.epsilon.modules.impl.render.FreeCamera;
import com.github.epsilon.modules.impl.render.NoRender;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionPath;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

import static com.github.epsilon.kernel.MinecraftWrapper.mc;

@Mixin(Entity.class)
public class MixinEntity {

    @Inject(method = "moveOrInterpolateTo(Lnet/minecraft/world/entity/PositionPath;FFZ)V", at = @At("HEAD"))
    private void onPlayerMovement(PositionPath position, float yRot, float xRot, boolean hasRotation, CallbackInfo ci) {
        if ((Object) this instanceof RemotePlayer player && position instanceof PositionPath.Stepped path) {
            new ClientEntityEvent.PlayerMovement(player, path).post();
        }
    }

    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void updateTurn(double xo, double yo, CallbackInfo ci) {
        if ((Object) this == mc.player) {
            FreeCamera freeCamera = FreeCamera.INSTANCE;
            if (freeCamera.isEnabled()) {
                freeCamera.changeLookDirection(xo * 0.15, yo * 0.15);
                ci.cancel();
            }
        }
    }

    @WrapOperation(method = "getViewVector", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;calculateViewVector(FF)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 redirectGetViewYRot(float xRot, float yRot, Operation<Vec3> original) {
        if ((Object) this == mc.player) {
            RaytraceEvent event = new RaytraceEvent(yRot, xRot);
            event.post();
            return original.call(event.getPitch(), event.getYaw());
        }
        return original.call(xRot, yRot);
    }

    @WrapOperation(method = "moveRelative", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getYRot()F"))
    private float redirectGetYRotInMoveRelative(Entity instance, Operation<Float> original) {
        if (instance == mc.player) {
            StrafeEvent event = new StrafeEvent(instance.getYRot());
            event.post();
            return event.getYaw();
        }
        return original.call(instance);
    }

    @ModifyArgs(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;push(DDD)V"))
    private void pushAwayFromHook(Args args) {
        if ((Object) this == mc.player) {
            if (Velocity.INSTANCE.isEnabled() && Velocity.INSTANCE.getMode() == Velocity.Mode.Cancel && Velocity.INSTANCE.getEntityPush()) {
                args.set(0, 0.0);
                args.set(1, 0.0);
                args.set(2, 0.0);
            }
        }
    }

    @Inject(method = "isInvisibleTo", at = @At("HEAD"), cancellable = true)
    private void epsilon$showInvisibleEntity(CallbackInfoReturnable<Boolean> cir) {
        if (((Entity) (Object) this).level().isClientSide() && NoRender.INSTANCE.noInvisibility())
            cir.setReturnValue(false);
    }

    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void epsilon$hideGlowing(CallbackInfoReturnable<Boolean> cir) {
        if (((Entity) (Object) this).level().isClientSide() && NoRender.INSTANCE.noGlowing()) cir.setReturnValue(false);
    }

}

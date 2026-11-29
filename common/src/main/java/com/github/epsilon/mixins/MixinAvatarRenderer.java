package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.movement.elytrafly.ElytraFly;
import com.github.epsilon.modules.impl.movement.elytraflylite.ElytraFlyLite;
import com.github.epsilon.modules.impl.render.HandView;
import com.github.epsilon.modules.impl.render.Shaders;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.HumanoidArm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static com.github.epsilon.kernel.MinecraftWrapper.mc;

@Mixin(AvatarRenderer.class)
public class MixinAvatarRenderer {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("RETURN"))
    private void applyThirdPersonBlockingPose(Avatar entity, AvatarRenderState state, float partialTicks, CallbackInfo ci) {
        HandView handView = HandView.INSTANCE;
        if (handView.shouldApplyThirdPersonBlockingAnim(entity, HumanoidArm.RIGHT)) {
            state.rightArmPose = HumanoidModel.ArmPose.BLOCK;
        }
        if (handView.shouldApplyThirdPersonBlockingAnim(entity, HumanoidArm.LEFT)) {
            state.leftArmPose = HumanoidModel.ArmPose.BLOCK;
        }
    }

    @ModifyExpressionValue(method = "extractFlightData", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Avatar;getFallFlyingTicks()I"))
    private int spoofFallFlyingTicks(int original, Avatar entity, AvatarRenderState reusedState, float partialTick) {
        if ((ElytraFly.INSTANCE.isArmorMode() || ElytraFlyLite.INSTANCE.isArmorMode()) && entity == mc.player) {
            return 0;
        }
        return original;
    }

    @WrapOperation(method = "renderHand", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModelPart(Lnet/minecraft/client/model/geom/ModelPart;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IILnet/minecraft/client/renderer/texture/UvMapping;)V"))
    private void applyShadersHandArmOutline(SubmitNodeCollector submitNodeCollector, ModelPart modelPart, PoseStack poseStack, RenderType renderType, int lightCoords, int overlayCoords, UvMapping uvMapping, Operation<Void> original) {
        Shaders shaders = Shaders.INSTANCE;
        if (shaders.isEnabled() && shaders.getHands()) {
            submitNodeCollector.submitModelPart(modelPart, poseStack, renderType, lightCoords, overlayCoords, uvMapping, -1, shaders.getOutlineColor(shaders.getHandsShader()));
        } else {
            original.call(submitNodeCollector, modelPart, poseStack, renderType, lightCoords, overlayCoords, uvMapping);
        }
    }

}

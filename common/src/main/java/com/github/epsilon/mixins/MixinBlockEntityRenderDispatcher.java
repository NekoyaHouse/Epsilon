package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.NoRender;
import com.github.epsilon.modules.impl.render.Xray;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockEntityRenderDispatcher.class)
public abstract class MixinBlockEntityRenderDispatcher {

    @Inject(method = "tryExtractRenderState", at = @At("HEAD"), cancellable = true)
    private void epsilon$xrayBlockEntity(CallbackInfoReturnable<BlockEntityRenderState> cir, @Local(argsOnly = true) BlockEntity blockEntity) {
        var rules = Xray.INSTANCE.getRules();
        if (rules != null && blockEntity.getLevel() != null && rules.blockAlpha(blockEntity.getLevel(), blockEntity.getBlockPos(), blockEntity.getBlockState()) == 0) {
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "submit", at = @At("HEAD"), cancellable = true)
    private void epsilon$hideBlockEntity(BlockEntityRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera, CallbackInfo ci) {
        if (NoRender.INSTANCE.noBlockEntity(state.blockState.getBlock())) ci.cancel();
    }

}

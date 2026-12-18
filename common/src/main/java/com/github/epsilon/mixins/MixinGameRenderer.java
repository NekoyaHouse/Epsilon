package com.github.epsilon.mixins;

import com.github.epsilon.graphics.render3d.Render3DContext;
import com.github.epsilon.graphics.shaders.HandOpacityShader;
import com.github.epsilon.managers.ShaderManager;
import com.github.epsilon.modules.impl.render.*;
import com.github.epsilon.modules.impl.render.deltaforce.DeltaForceMelee;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.GlobalSettingsUniform;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class MixinGameRenderer {

    @Final
    @Shadow
    private Minecraft minecraft;

    @Final
    @Shadow
    private GlobalSettingsUniform globalSettingsUniform;

    @Final
    @Shadow
    public FirstPersonHandsAndItemsRenderer firstPersonHandsAndItemsRenderer;

    @Final
    @Shadow
    private SubmitNodeStorage handAndScreenSubmitNodeStorage;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void initializeGlobalSettingsUniform(Minecraft minecraft, FirstPersonHandsAndItemsRenderer firstPersonHandsAndItemsRenderer, ModelManager modelManager, ItemModelResolver itemModelResolver, CallbackInfo ci) {
        this.globalSettingsUniform.update(
                minecraft.getWindow().getWidth(),
                minecraft.getWindow().getHeight(),
                0.0,
                0L,
                0.0F,
                0,
                Vec3.ZERO,
                false
        );
    }

    @Inject(method = "renderItemInHand", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;", shift = At.Shift.BEFORE))
    private void epsilon$submitIrisFallbackHand(
            CameraRenderState cameraState,
            PlayerRenderState playerState,
            GpuTextureView depthTextureView,
            CallbackInfo ci,
            @Local PoseStack poseStack
    ) {
        if (!HandOpacityShader.INSTANCE.consumeDeferredToVanillaHand()) return;
        if (playerState.firstPersonHandsAndItems == null) return;

        // Iris 的 MixinGameRenderer 已通过 @Redirect 跳过原版 submitHandsWithItems；
        // 当 HandOpacityShader 将光影下的手部延后到此阶段时，在此补回提交以便对 mainRenderTarget 执行透明混合。
        HandOpacityShader.INSTANCE.beginFallbackHandSubmit();
        try {
            this.firstPersonHandsAndItemsRenderer.submitHandsWithItems(
                    cameraState.cameraEntityPartialTicks,
                    poseStack,
                    this.handAndScreenSubmitNodeStorage,
                    playerState,
                    playerState.firstPersonHandsAndItems
            );
        } finally {
            HandOpacityShader.INSTANCE.endFallbackHandSubmit();
        }
    }

    @Inject(method = "renderItemInHand", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;getColorTextureView()Lcom/mojang/renderpearl/api/textures/GpuTextureView;"))
    private void captureHandBackground(CameraRenderState cameraState, PlayerRenderState playerState, GpuTextureView depthTextureView, CallbackInfo ci) {
        HandOpacityShader.INSTANCE.captureBackground(minecraft.gameRenderer.mainRenderTarget());
    }

    @WrapOperation(method = "renderItemInHand", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;close()V", ordinal = 0))
    private void renderHandOutlineBeforeFrameClose(FeatureRenderDispatcher.PreparedFrame frame, Operation<Void> original) {
        HandOpacityShader.INSTANCE.render(minecraft.gameRenderer.mainRenderTarget());
        Shaders shaders = Shaders.INSTANCE;
        if (shaders.isEnabled() && shaders.getHands()) {
            try {
                ShaderManager.INSTANCE.renderHandOutline(frame);
            } finally {
                ShaderManager.INSTANCE.endHandOutlineCapture();
            }
        }
        original.call(frame);
    }

    @Inject(method = "render3dHud", at = @At("RETURN"))
    private void processShadersOutline(CameraRenderState cameraState, PlayerRenderState playerState, OptionsRenderState optionsState, boolean consistentDepthRequired, CallbackInfo ci) {
        HandOpacityShader.INSTANCE.clearDeferredToVanillaHand();
        Shaders shaders = Shaders.INSTANCE;
        if (shaders.isEnabled()) {
            ShaderManager.INSTANCE.processHandOutlineTarget(minecraft.gameRenderer.mainRenderTarget());
        }
    }

    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void renderItemInHand(CameraRenderState cameraState, PlayerRenderState playerState, GpuTextureView depthTextureView, CallbackInfo ci) {
        if (!FreeCamera.INSTANCE.renderHands() || !Zoom.INSTANCE.renderHands()) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "bobView", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V"))
    private void hookBobView(PoseStack instance, float xo, float yo, float zo, Operation<Void> original) {
        CameraClip cameraClip = CameraClip.INSTANCE;
        if (!cameraClip.isEnabled() || !cameraClip.getBetterBobView()) original.call(instance, xo, yo, zo);
    }

    @WrapOperation(method = "renderItemInHand", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;bobView(Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;)V"))
    private void epsilon$cancelDeltaForceHandBobbing(
            GameRenderer instance,
            CameraRenderState cameraState,
            PoseStack poseStack,
            Operation<Void> original
    ) {
        if (!DeltaForceMelee.INSTANCE.shouldCancelHandBobbing()) original.call(instance, cameraState, poseStack);
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"))
    private GpuBufferSlice epsilon$captureLevelProjection(ProjectionMatrixBuffer instance, Matrix4f projectionMatrix, Operation<GpuBufferSlice> original) {
        Render3DContext.INSTANCE.setProjection(projectionMatrix);
        return original.call(instance, projectionMatrix);
    }

    @ModifyExpressionValue(method = "renderLevel", at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(FF)F", ordinal = 0))
    private float epsilon$hideNausea(float original) {
        return NoRender.INSTANCE.noNausea() ? 0.0F : original;
    }

}

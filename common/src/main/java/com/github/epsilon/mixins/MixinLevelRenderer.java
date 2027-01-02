package com.github.epsilon.mixins;

import com.github.epsilon.events.impl.AfterRender3DEvent;
import com.github.epsilon.graphics.render3d.Render3DContext;
import com.github.epsilon.graphics.text.minecraft.EpsilonFontMetrics;
import com.github.epsilon.managers.ShaderManager;
import com.github.epsilon.modules.impl.render.Chams;
import com.github.epsilon.modules.impl.render.MotionBlur;
import com.github.epsilon.modules.impl.render.Shaders;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public class MixinLevelRenderer {

    @Shadow
    private boolean currentFrameRendersEntityOutline;

    @WrapMethod(method = "render")
    private void epsilon$scopeWorldRenderFont(GraphicsResourceAllocator resourceAllocator, boolean renderOutline, CameraRenderState cameraState, GpuBufferSlice fogBuffer, boolean consistentDepthRequired, Operation<Void> original) {
        EpsilonFontMetrics.FontPass previous = EpsilonFontMetrics.enterPass(EpsilonFontMetrics.FontPass.WORLD_RENDER);
        try {
            original.call(resourceAllocator, renderOutline, cameraState, fogBuffer, consistentDepthRequired);
        } finally {
            EpsilonFontMetrics.exitPass(previous);
        }
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void onPostRenderLevel(GraphicsResourceAllocator resourceAllocator, boolean renderOutline, CameraRenderState cameraState, GpuBufferSlice fogBuffer, boolean consistentDepthRequired, CallbackInfo ci) {
        Matrix4fc modelViewMatrix = cameraState.viewRotationMatrix;
        MotionBlur.INSTANCE.captureFrame(cameraState, modelViewMatrix);

        Render3DContext.INSTANCE.renderWorld(cameraState);
        new AfterRender3DEvent().post();

        if (this.currentFrameRendersEntityOutline) {
            ShaderManager.INSTANCE.processEntityOutlineTarget(((LevelRenderer) (Object) this).entityOutlineTarget);
        }

        if (Shaders.INSTANCE.isEnabled()) {
            ShaderManager.INSTANCE.processChestOutlineTarget(modelViewMatrix);
        } else {
            ShaderManager.INSTANCE.resetChestOutlines();
        }
    }

    @WrapOperation(method = "submitFeatures", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;submitBlockEntities(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/state/level/LevelRenderState;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
    private void scopeMainBlockEntitySubmit(LevelRenderer instance, PoseStack poseStack, LevelRenderState levelRenderState, SubmitNodeCollector submitNodeCollector, Operation<Void> original) {
        ShaderManager.INSTANCE.beginChestOutlineCollection();
        try {
            original.call(instance, poseStack, levelRenderState, submitNodeCollector);
        } finally {
            ShaderManager.INSTANCE.endChestOutlineCollection();
        }
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void onRenderLevelStart(GraphicsResourceAllocator resourceAllocator, boolean renderOutline, CameraRenderState cameraState, GpuBufferSlice fogBuffer, boolean consistentDepthRequired, CallbackInfo ci) {
        Chams.INSTANCE.resetAlwaysOnTopSubmits();
    }

    @ModifyReturnValue(method = "frameHasAlwaysOnTopGizmos", at = @At("RETURN"))
    private boolean forceAlwaysOnTopPassForChams(boolean original) {
        return original || Chams.INSTANCE.hasAlwaysOnTopSubmits();
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/PostChain;addToFrame(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;IILnet/minecraft/client/renderer/PostChain$TargetBundle;)V", ordinal = 0))
    private void replaceEntityOutlineShader(PostChain instance, FrameGraphBuilder frame, int screenWidth, int screenHeight, PostChain.TargetBundle providedTargets, Operation<Void> original) {
        if (!Shaders.INSTANCE.isEnabled()) original.call(instance, frame, screenWidth, screenHeight, providedTargets);
    }

}

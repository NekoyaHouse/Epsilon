package com.github.epsilon.mixins;

import com.github.epsilon.events.impl.AfterRender3DEvent;
import com.github.epsilon.graphics.render3d.Render3DContext;
import com.github.epsilon.graphics.shaders.CustomSkyShader;
import com.github.epsilon.managers.ShaderManager;
import com.github.epsilon.modules.impl.render.Chams;
import com.github.epsilon.modules.impl.render.CustomSky;
import com.github.epsilon.modules.impl.render.MotionBlur;
import com.github.epsilon.modules.impl.render.Shaders;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.framegraph.FramePass;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.resource.ResourceHandle;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public class MixinLevelRenderer {

    @Shadow
    @Final
    private LevelTargetBundle targets;

    @Shadow
    private boolean currentFrameRendersEntityOutline;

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

    @WrapOperation(
            method = "submitFeatures",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;submitBlockEntities(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/state/level/LevelRenderState;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"
            )
    )
    private void scopeMainBlockEntitySubmit(
            LevelRenderer instance,
            PoseStack poseStack,
            LevelRenderState levelRenderState,
            SubmitNodeCollector submitNodeCollector,
            Operation<Void> original
    ) {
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

    @Inject(method = "addSkyPass(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;)V", at = @At("RETURN"))
    private void addCustomSkyPass(FrameGraphBuilder frame, GpuBufferSlice skyFog, CallbackInfo ci) {
        // 世界空间模式已由 SkyRenderer 绘制，避免再次覆盖天空纹理。
        if (CustomSky.INSTANCE.isEnabled() && !CustomSky.INSTANCE.getShader().isWorldSpace()) {
            FramePass pass = frame.addPass("epsilon_custom_sky");
            ResourceHandle<RenderTarget> target = pass.readsAndWrites(this.targets.sky);
            this.targets.sky = target;
            pass.executes(() -> CustomSkyShader.INSTANCE.render(target.get(), CustomSky.INSTANCE));
        }
    }

    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/PostChain;addToFrame(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;IILnet/minecraft/client/renderer/PostChain$TargetBundle;)V", ordinal = 0))
    private void replaceEntityOutlineShader(PostChain instance, FrameGraphBuilder frame, int screenWidth, int screenHeight, PostChain.TargetBundle providedTargets, Operation<Void> original) {
        if (!Shaders.INSTANCE.isEnabled()) original.call(instance, frame, screenWidth, screenHeight, providedTargets);
    }

}

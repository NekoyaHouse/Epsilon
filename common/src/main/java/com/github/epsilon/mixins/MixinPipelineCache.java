package com.github.epsilon.mixins;

import com.github.epsilon.interfaces.LineSmoothPipelineAccessor;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.frontend.FrontendRenderPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PipelineCache.class)
public abstract class MixinPipelineCache {

    @Inject(method = "insert", at = @At("HEAD"))
    private void propagateLineSmoothOnInsert(PipelineCache.Key key, CompiledRenderPipeline compiled, CallbackInfo ci) {
        epsilon$copyLineSmooth(key.pipeline(), compiled);
    }

    @Inject(method = "get(Lcom/mojang/blaze3d/pipeline/PipelineCache$Key;)Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;", at = @At("RETURN"))
    private void propagateLineSmoothOnGet(PipelineCache.Key key, CallbackInfoReturnable<CompiledRenderPipeline> cir) {
        epsilon$copyLineSmooth(key.pipeline(), cir.getReturnValue());
    }

    @Unique
    private static void epsilon$copyLineSmooth(RenderPipeline pipeline, CompiledRenderPipeline compiled) {
        if (compiled instanceof FrontendRenderPipeline frontend && frontend.backendRenderPipeline() instanceof LineSmoothPipelineAccessor backend && pipeline instanceof LineSmoothPipelineAccessor source) {
            backend.setLineSmooth(source.isLineSmooth());
        }
    }

}

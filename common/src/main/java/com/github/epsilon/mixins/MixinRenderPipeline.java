package com.github.epsilon.mixins;

import com.github.epsilon.interfaces.LineSmoothPipelineAccessor;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(RenderPipeline.class)
public abstract class MixinRenderPipeline implements LineSmoothPipelineAccessor {

    @Unique
    private boolean epsilon$lineSmooth;

    @Override
    public boolean isLineSmooth() {
        return this.epsilon$lineSmooth;
    }

    @Override
    public void setLineSmooth(boolean lineSmooth) {
        this.epsilon$lineSmooth = lineSmooth;
    }
}

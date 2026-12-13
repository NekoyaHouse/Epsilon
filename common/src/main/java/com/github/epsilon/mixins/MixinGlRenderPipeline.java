package com.github.epsilon.mixins;

import com.github.epsilon.interfaces.LineSmoothPipelineAccessor;
import com.mojang.renderpearl.backend.opengl.GlRenderPipeline;
import org.lwjgl.opengl.GL11C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GlRenderPipeline.class)
public abstract class MixinGlRenderPipeline implements LineSmoothPipelineAccessor {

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

    @Inject(method = "bind", at = @At("RETURN"))
    private void epsilon$applyLineSmooth(CallbackInfo ci) {
        if (this.epsilon$lineSmooth) {
            GL11C.glEnable(GL11C.GL_LINE_SMOOTH);
            GL11C.glLineWidth(1.0F);
        } else {
            GL11C.glDisable(GL11C.GL_LINE_SMOOTH);
        }
    }

}

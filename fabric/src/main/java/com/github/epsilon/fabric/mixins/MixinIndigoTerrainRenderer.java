package com.github.epsilon.fabric.mixins;

import com.mojang.blaze3d.vertex.QuadInstance;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.fabricmc.fabric.impl.client.indigo.renderer.render.TerrainAltModelBlockRendererImpl;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.util.ARGB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("UnstableApiUsage")
@Mixin(TerrainAltModelBlockRendererImpl.class)
public abstract class MixinIndigoTerrainRenderer extends MixinIndigoBlockRenderer {

    @Shadow
    @Final
    private QuadInstance quadInstance;

    @Inject(method = "transform", at = @At("RETURN"))
    private void epsilon$xrayTint(MutableQuadView quad, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() || epsilon$alpha < 0) return;
        if (epsilon$alpha < 255) quad.chunkLayer(ChunkSectionLayer.TRANSLUCENT);
        quadInstance.setColor(ARGB.color(epsilon$alpha, quadInstance.getColor()));
    }

}

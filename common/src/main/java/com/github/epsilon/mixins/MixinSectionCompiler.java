package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.Xray;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.QuadInstance;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.util.ARGB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(SectionCompiler.class)
public abstract class MixinSectionCompiler {

    @ModifyArg(method = {"lambda$compile$0", "lambda$compile$1"}, index = 2, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/SectionCompiler;getOrBeginLayer(Ljava/util/Map;Lnet/minecraft/client/renderer/SectionBufferBuilderPack;Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;)Lcom/mojang/blaze3d/vertex/SectionBufferBuilder;"))
    private ChunkSectionLayer epsilon$xrayLayer(ChunkSectionLayer layer, @Local(argsOnly = true) QuadInstance instance) {
        var rules = Xray.INSTANCE.getRules();
        return rules != null && rules.getTranslucent() && ARGB.alpha(instance.getColor()) < 255 ? ChunkSectionLayer.TRANSLUCENT : layer;
    }

}

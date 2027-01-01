package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.Xray;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = {
        "net.caffeinemc.mods.sodium.fabric.render.FluidRendererImpl",
        "net.caffeinemc.mods.sodium.neoforge.render.FluidRendererImpl"
}, remap = false)
public abstract class MixinSodiumFluidRenderer {

    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/FluidModel;layer()Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;"))
    private ChunkSectionLayer epsilon$xrayLayer(ChunkSectionLayer layer, @Local(argsOnly = true) LevelSlice level, @Local(argsOnly = true) FluidState fluid, @Local(argsOnly = true, ordinal = 0) BlockPos pos) {
        var rules = Xray.INSTANCE.getRules();
        return rules != null && rules.getTranslucent() && rules.fluidAlpha(level, pos, fluid) > 0 ? ChunkSectionLayer.TRANSLUCENT : layer;
    }

}

package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.Xray;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FluidRenderer.class)
public abstract class MixinFluidRenderer {

    @Unique
    private int epsilon$alpha;

    @Inject(method = "tesselate", at = @At("HEAD"), cancellable = true)
    private void epsilon$xrayFluid(BlockAndTintGetter level, BlockPos pos, FluidRenderer.Output output, BlockState blockState, FluidState fluidState, CallbackInfo ci) {
        var rules = Xray.INSTANCE.getRules();
        epsilon$alpha = rules == null ? -1 : rules.fluidAlpha(level, pos, fluidState);
        if (epsilon$alpha == 0) ci.cancel();
    }

    @ModifyExpressionValue(method = "tesselate", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/FluidModel;layer()Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;"))
    private ChunkSectionLayer epsilon$xrayLayer(ChunkSectionLayer layer) {
        return epsilon$alpha > 0 && epsilon$alpha < 255 ? ChunkSectionLayer.TRANSLUCENT : layer;
    }

    @ModifyVariable(method = "addFace", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int epsilon$xrayTint(int color) {
        return epsilon$alpha < 0 ? color : ARGB.color(epsilon$alpha, color);
    }

    @ModifyReturnValue(method = "isFaceOccludedByNeighbor", at = @At("RETURN"))
    private static boolean epsilon$xraySide(boolean occluded, Direction direction, float height, BlockState neighborState) {
        var rules = Xray.INSTANCE.getRules();
        return occluded && (rules == null || !rules.revealFluidSide(direction, neighborState));
    }

}

package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.Xray;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.DefaultFluidRenderer", remap = false)
public abstract class MixinSodiumDefaultFluidRenderer {

    @Unique
    private int epsilon$alpha;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void epsilon$xrayFluid(CallbackInfo ci, @Local(argsOnly = true) LevelSlice level, @Local(argsOnly = true) FluidState fluid, @Local(argsOnly = true, ordinal = 0) BlockPos pos) {
        var rules = Xray.INSTANCE.getRules();
        epsilon$alpha = rules == null ? -1 : rules.fluidAlpha(level, pos, fluid);
        if (epsilon$alpha == 0) ci.cancel();
    }

    @ModifyExpressionValue(method = "updateQuad", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/api/util/ColorARGB;toABGR(I)I"))
    private int epsilon$xrayTint(int color) {
        return epsilon$alpha < 0 ? color : ARGB.color(epsilon$alpha, color);
    }

    @ModifyReturnValue(method = "isFullBlockFluidSideVisible", at = @At("RETURN"))
    private boolean epsilon$xraySide(boolean visible, BlockGetter view, BlockPos selfPos, Direction facing, FluidState fluid, @Local(name = "otherState") BlockState otherState) {
        var rules = Xray.INSTANCE.getRules();
        return visible || rules != null && rules.revealFluidSide(facing, otherState) && !otherState.getFluidState().is(fluid.getType());
    }

    @ModifyReturnValue(method = "isFluidSideExposed", at = @At("RETURN"))
    private boolean epsilon$xrayExposed(boolean exposed, BlockAndTintGetter world, BlockState ownBlockState, BlockPos neighborPos, Direction facing, float height, @Local(name = "neighborBlockState") BlockState neighborBlockState) {
        var rules = Xray.INSTANCE.getRules();
        return exposed || rules != null && height > 0 && rules.revealFluidSide(facing, neighborBlockState)
                && !neighborBlockState.getFluidState().is(ownBlockState.getFluidState().getType());
    }

    @Inject(method = "getUpFaceExposureByNeighbors", at = @At("HEAD"), cancellable = true)
    private void epsilon$xraySurface(CallbackInfoReturnable<Integer> cir) {
        if (Xray.INSTANCE.getRules() != null) cir.setReturnValue(3); // Sodium BOTH_EXPOSED
    }

}

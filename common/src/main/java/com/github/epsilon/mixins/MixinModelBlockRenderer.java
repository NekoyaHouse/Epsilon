package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.Xray;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelBlockRenderer.class)
public abstract class MixinModelBlockRenderer {

    @Unique
    private int epsilon$alpha;
    @Unique
    private BlockPos epsilon$targetPos;

    @Inject(method = "tesselateBlock", at = @At("HEAD"), cancellable = true)
    private void epsilon$xrayBlock(BlockQuadOutput output, float x, float y, float z, BlockAndTintGetter level, BlockPos pos, BlockState blockState, BlockStateModel model, long seed, CallbackInfo ci) {
        var rules = Xray.INSTANCE.getRules();
        boolean terrain = rules != null && level instanceof RenderSectionRegion;
        epsilon$alpha = terrain ? rules.blockAlpha(level, pos, blockState) : -1;
        epsilon$targetPos = terrain && epsilon$alpha == -1 ? pos : null;
        if (epsilon$alpha == 0) ci.cancel();
    }

    @ModifyReturnValue(method = "shouldRenderFace", at = @At("RETURN"))
    private boolean epsilon$xrayFace(boolean visible, @Local(argsOnly = true) BlockAndTintGetter level, @Local(argsOnly = true) BlockState state, @Local(argsOnly = true) Direction direction) {
        if (visible || epsilon$targetPos == null) return visible;
        var rules = Xray.INSTANCE.getRules();
        return rules != null && rules.revealFace(level, epsilon$targetPos, state, direction);
    }

    @ModifyArg(method = "putQuadWithTint", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/QuadInstance;setColor(I)V"))
    private int epsilon$xrayTint(int color) {
        return epsilon$alpha < 0 ? color : ARGB.color(epsilon$alpha, color);
    }

}

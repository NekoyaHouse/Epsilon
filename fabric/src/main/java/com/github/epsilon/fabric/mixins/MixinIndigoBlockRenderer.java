package com.github.epsilon.fabric.mixins;

import com.github.epsilon.modules.impl.render.Xray;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.impl.client.indigo.renderer.render.AltModelBlockRendererImpl;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@SuppressWarnings("UnstableApiUsage")
@Mixin(AltModelBlockRendererImpl.class)
public abstract class MixinIndigoBlockRenderer {

    @Shadow
    BlockAndTintGetter level;
    @Shadow
    BlockPos pos;
    @Shadow
    BlockState blockState;
    @Unique
    protected int epsilon$alpha;

    @Inject(method = "tesselateBlock", at = @At("HEAD"), cancellable = true)
    private void epsilon$xrayBlock(QuadEmitter output, float x, float y, float z, BlockAndTintGetter level, BlockPos pos, BlockState blockState, BlockStateModel model, long seed, CallbackInfo ci) {
        var rules = Xray.INSTANCE.getRules();
        epsilon$alpha = rules != null && level instanceof RenderSectionRegion ? rules.blockAlpha(level, pos, blockState) : -1;
        if (epsilon$alpha == 0) ci.cancel();
    }

    @ModifyReturnValue(method = "shouldCullFace", at = @At("RETURN"))
    private boolean epsilon$xrayFace(boolean culled, Direction direction) {
        if (!culled || epsilon$alpha != -1 || !(level instanceof RenderSectionRegion)) return culled;
        var rules = Xray.INSTANCE.getRules();
        return rules == null || !rules.revealFace(level, pos, blockState, direction);
    }

}

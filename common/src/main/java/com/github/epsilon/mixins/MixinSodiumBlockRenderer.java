package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.Xray;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false)
public abstract class MixinSodiumBlockRenderer extends MixinSodiumBlockRenderContext {

    @Inject(method = "renderModel", at = @At("HEAD"), cancellable = true)
    private void epsilon$xrayModel(BlockStateModel model, BlockState state, BlockPos pos, BlockPos origin, CallbackInfo ci) {
        var rules = Xray.INSTANCE.getRules();
        epsilon$alpha = rules == null ? -1 : rules.blockAlpha(level, pos, state);
        if (epsilon$alpha == 0) ci.cancel();
    }

    @ModifyArg(method = "processQuad", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/terrain/material/DefaultMaterials;forChunkLayer(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;)Lnet/caffeinemc/mods/sodium/client/render/chunk/terrain/material/Material;"))
    private ChunkSectionLayer epsilon$xrayLayer(ChunkSectionLayer layer) {
        return epsilon$alpha > 0 && epsilon$alpha < 255 ? ChunkSectionLayer.TRANSLUCENT : layer;
    }

    @ModifyExpressionValue(method = "bufferQuad", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/model/MutableQuadViewImpl;baseColor(I)I"))
    private int epsilon$xrayTint(int color) {
        return epsilon$alpha < 0 ? color : ARGB.color(epsilon$alpha, color);
    }

    @ModifyExpressionValue(method = "bufferQuad", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/model/MutableQuadViewImpl;sodium$getLight(I)I"))
    private int epsilon$xrayLight(int light) {
        return epsilon$alpha == -1 && Xray.INSTANCE.getRules() != null ? LightCoordsUtil.FULL_BRIGHT : light;
    }

}

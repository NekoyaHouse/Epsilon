package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.Xray;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.model.AbstractBlockRenderContext", remap = false)
public abstract class MixinSodiumBlockRenderContext {

    @Shadow
    protected BlockAndTintGetter level;
    @Shadow
    protected BlockState state;
    @Shadow
    protected BlockPos pos;
    @Unique
    protected int epsilon$alpha;

    @ModifyReturnValue(method = "shouldDrawSide", at = @At("RETURN"))
    private boolean epsilon$xrayFace(boolean visible, Direction direction) {
        if (visible || epsilon$alpha != -1) return visible;
        var rules = Xray.INSTANCE.getRules();
        return rules != null && rules.revealFace(level, pos, state, direction);
    }

}

package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.combat.CrystalOptimizer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.EndCrystalItem;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EndCrystalItem.class)
public abstract class MixinEndCrystalItem {

    @Inject(method = "useOn", at = @At("HEAD"))
    private void epsilon$modifyDecrementAmount(UseOnContext context, CallbackInfoReturnable<InteractionResult> cir) {
        CrystalOptimizer.INSTANCE.onEndCrystalUseOn(context);
    }

}

package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.combat.CrystalOptimizer;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemStack.class)
public abstract class MixinItemStack {

    @ModifyReturnValue(method = "getPopTime", at = @At("RETURN"))
    private int epsilon$stopCrystalBobbing(int original) {
        if (CrystalOptimizer.INSTANCE.shouldStopBobbing()) {
            return 0;
        }
        return original;
    }

}

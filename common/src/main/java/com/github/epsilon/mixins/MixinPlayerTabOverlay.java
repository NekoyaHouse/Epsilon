package com.github.epsilon.mixins;

import com.github.epsilon.elements.impl.island.Island;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerTabOverlay.class)
public class MixinPlayerTabOverlay {

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void epsilon$hideTabList(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (Island.INSTANCE.isEnabled()) {
            ci.cancel();
        }
    }

}

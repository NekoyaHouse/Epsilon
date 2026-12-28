package com.github.epsilon.mixins;

import com.github.epsilon.elements.impl.island.Island;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 PlayerTabOverlay 自身入口取消渲染，兼容原版 Hud 直接调用与 NeoForge 的 HUD 层方法引用调用。
 */
@Mixin(PlayerTabOverlay.class)
public class MixinPlayerTabOverlay {

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void epsilon$hideTabList(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (Island.INSTANCE.isEnabled()) {
            ci.cancel();
        }
    }

}

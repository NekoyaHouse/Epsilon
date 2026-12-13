package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.GameAnimation;
import com.github.epsilon.modules.impl.render.NoRender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Screen.class)
public class MixinScreen {

    @Unique
    private boolean epsilon$inventoryTransform;
    @Unique
    private float epsilon$inventoryScale = 1.0f;

    @Inject(method = "added", at = @At("HEAD"))
    private void beginInventoryAnimation(CallbackInfo ci) {
        if ((Screen) (Object) this instanceof AbstractContainerScreen<?>) {
            GameAnimation.INSTANCE.beginInventoryAnimation();
        }
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("HEAD"))
    private void pushInventoryAnimation(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (!((Screen) (Object) this instanceof AbstractContainerScreen<?>)) return;

        epsilon$inventoryScale = GameAnimation.INSTANCE.getInventoryScale();
        if (epsilon$inventoryScale >= 1.0f) return;

        epsilon$inventoryTransform = true;
        epsilon$scaleAroundCenter(graphics, epsilon$inventoryScale);
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("RETURN"))
    private void popInventoryAnimation(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (!epsilon$inventoryTransform) return;

        graphics.pose().popMatrix();
        epsilon$inventoryTransform = false;
    }

    @Inject(method = "extractTransparentBackground", at = @At("HEAD"), cancellable = true)
    private void neutralizeBackgroundScale(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (Minecraft.getInstance().level != null && NoRender.INSTANCE.noGuiBackground()) {
            ci.cancel();
            return;
        }
        if (!epsilon$inventoryTransform) return;

        epsilon$scaleAroundCenter(graphics, 1.0f / epsilon$inventoryScale);
    }

    @Inject(method = "extractTransparentBackground", at = @At("RETURN"))
    private void restoreBackgroundScale(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (epsilon$inventoryTransform) graphics.pose().popMatrix();
    }

    @Unique
    private void epsilon$scaleAroundCenter(GuiGraphicsExtractor graphics, float scale) {
        graphics.pose().pushMatrix();
        graphics.pose().translate(graphics.guiWidth() / 2.0f, graphics.guiHeight() / 2.0f);
        graphics.pose().scale(scale, scale);
        graphics.pose().translate(-graphics.guiWidth() / 2.0f, -graphics.guiHeight() / 2.0f);
    }

}

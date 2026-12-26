package com.github.epsilon.mixins;

import com.github.epsilon.modules.impl.render.HitColor;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(OverlayTexture.class)
public abstract class MixinOverlayTexture {

    @ModifyReturnValue(method = "getTextureView", at = @At("RETURN"))
    private GpuTextureView epsilon$overrideOverlayTextureView(GpuTextureView original) {
        GpuTextureView custom = HitColor.INSTANCE.getCustomOverlayTextureView();
        return custom != null ? custom : original;
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void epsilon$closeCustomOverlayTexture(CallbackInfo ci) {
        HitColor.INSTANCE.closeOverlayTexture();
    }

}

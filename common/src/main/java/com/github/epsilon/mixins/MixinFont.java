package com.github.epsilon.mixins;

import com.github.epsilon.graphics.text.minecraft.EpsilonFontGlyph;
import com.github.epsilon.graphics.text.minecraft.EpsilonFontMetrics;
import com.github.epsilon.modules.impl.ClientSetting;
import com.github.epsilon.modules.impl.render.NoRender;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Font.class)
public class MixinFont {

    @Inject(method = "getGlyph", at = @At("HEAD"), cancellable = true)
    private void onGetGlyph(int codepoint, Style style, CallbackInfoReturnable<BakedGlyph> cir) {
        if (ClientSetting.INSTANCE.getReplaceMinecraftFont() && !EpsilonFontMetrics.isUsingVanillaFont()) {
            EpsilonFontGlyph glyph = EpsilonFontGlyph.Companion.create(codepoint);
            if (glyph != null) {
                cir.setReturnValue(glyph);
            }
        }
    }

    @Inject(method = "width(Ljava/lang/String;)I", at = @At("HEAD"), cancellable = true)
    private void onWidthString(String text, CallbackInfoReturnable<Integer> cir) {
        if (ClientSetting.INSTANCE.getReplaceMinecraftFont() && !EpsilonFontMetrics.isUsingVanillaFont()) {
            Float width = EpsilonFontMetrics.INSTANCE.width(text);
            if (width != null) {
                cir.setReturnValue(Mth.ceil(width));
            }
        }
    }

    @Inject(method = "width(Lnet/minecraft/util/FormattedCharSequence;)I", at = @At("HEAD"), cancellable = true)
    private void onWidthFormattedCharSequence(FormattedCharSequence text, CallbackInfoReturnable<Integer> cir) {
        if (ClientSetting.INSTANCE.getReplaceMinecraftFont() && !EpsilonFontMetrics.isUsingVanillaFont()) {
            Float width = EpsilonFontMetrics.INSTANCE.width(text);
            if (width != null) {
                cir.setReturnValue(Mth.ceil(width));
            }
        }
    }

    @Inject(method = "width(Lnet/minecraft/network/chat/FormattedText;)I", at = @At("HEAD"), cancellable = true)
    private void onWidthFormattedText(FormattedText text, CallbackInfoReturnable<Integer> cir) {
        if (ClientSetting.INSTANCE.getReplaceMinecraftFont() && !EpsilonFontMetrics.isUsingVanillaFont()) {
            Float width = EpsilonFontMetrics.INSTANCE.width(text);
            if (width != null) {
                cir.setReturnValue(Mth.ceil(width));
            }
        }
    }

    @ModifyExpressionValue(method = "getGlyph", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/chat/Style;isObfuscated()Z"))
    private boolean epsilon$hideObfuscation(boolean original) {
        return original && !NoRender.INSTANCE.noObfuscation();
    }

}

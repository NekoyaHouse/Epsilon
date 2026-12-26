package com.github.epsilon.mixins;

import com.github.epsilon.command.CommandHandler;
import com.github.epsilon.events.impl.KeyPressEvent;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public class MixinKeyboardHandler {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void keyPress(long handle, int action, KeyEvent keyEvent, CallbackInfo ci) {
        KeyPressEvent event = new KeyPressEvent(keyEvent, action);
        event.post();
        if (event.isCancelled()) {
            ci.cancel();
        }
    }

    @WrapOperation(
            method = "keyPress",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;click(Lcom/mojang/blaze3d/platform/InputConstants$Key;)V")
    )
    private void epsilon$onGameKeyClick(
            InputConstants.Key key,
            Operation<Void> original,
            @Local(argsOnly = true) int action,
            @Local(argsOnly = true) KeyEvent keyEvent
    ) {
        if (this.minecraft.player != null
                && this.minecraft.level != null
                && this.minecraft.gui.overlay() == null
                && !this.minecraft.options.keyDebugModifier.isDown()
                && CommandHandler.INSTANCE.onGameKeyPress(action, keyEvent)) {
            KeyMapping.set(key, false);
            return;
        }
        original.call(key);
    }

}

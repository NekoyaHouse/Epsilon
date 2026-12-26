package com.github.epsilon.mixins;

import com.github.epsilon.command.CommandHandler;
import com.github.epsilon.interfaces.ChatScreenAccessor;
import com.github.epsilon.modules.impl.render.BetterChat;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChatScreen.class)
public abstract class MixinChatScreen implements ChatScreenAccessor {

    @Shadow
    protected EditBox input;

    @Shadow
    public abstract String normalizeChatMessage(String message);

    @Override
    public String getChatInputText() {
        return this.input != null ? this.input.getValue() : "";
    }

    @Inject(method = "handleChatInput", at = @At("HEAD"), cancellable = true)
    private void onHandleChatInput(String msg, boolean addToRecent, CallbackInfo ci) {
        String normalized = this.normalizeChatMessage(msg);
        if (!CommandHandler.INSTANCE.isClientCommand(normalized)) {
            return;
        }
        CommandHandler.INSTANCE.executeCommand(normalized, addToRecent);
        ci.cancel();
    }

    @WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;fill(IIIII)V"))
    private void onExtractRenderState(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int col, Operation<Void> original) {
        if (!BetterChat.INSTANCE.isEnabled()) {
            original.call(graphics, x0, y0, x1, y1, col);
            if (CommandHandler.INSTANCE.isClientCommand(this.getChatInputText())) {
                graphics.outline(x0, y0, x1 - x0, y1 - y0, CommandHandler.INSTANCE.getInputOutlineArgb());
            }
        }
    }

}

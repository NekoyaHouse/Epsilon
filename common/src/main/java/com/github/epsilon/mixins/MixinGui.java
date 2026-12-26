package com.github.epsilon.mixins;

import com.github.epsilon.command.CommandHandler;
import com.github.epsilon.events.impl.OpenScreenEvent;
import com.github.epsilon.gui.overlay.DownloadJobOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Overlay;
import net.minecraft.client.gui.screens.Screen;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public abstract class MixinGui {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private @Nullable Screen screen;

    @Shadow
    private @Nullable Overlay overlay;

    @Shadow
    public abstract void setScreen(@Nullable Screen screen);

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void onSetScreen(Screen screen, CallbackInfo ci) {
        OpenScreenEvent event = new OpenScreenEvent(screen);
        event.post();
        if (event.isCancelled()) {
            ci.cancel();
        } else {
            if (screen != null) {
                CommandHandler.INSTANCE.clearPendingPrefixChat();
            }
            DownloadJobOverlay.INSTANCE.close();
        }
    }

    @Inject(method = "handleKeybinds", at = @At("TAIL"))
    private void epsilon$onHandleKeybinds(CallbackInfo ci) {
        String prefix = CommandHandler.INSTANCE.consumePendingPrefixChat();
        if (prefix != null && this.screen == null && this.overlay == null && this.minecraft.player != null) {
            this.setScreen(new ChatScreen(prefix, false));
        }
    }

}

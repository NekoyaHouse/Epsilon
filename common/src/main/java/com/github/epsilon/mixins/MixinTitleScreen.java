package com.github.epsilon.mixins;

import com.github.epsilon.gui.screen.MainMenuScreen;
import com.github.epsilon.modules.impl.ClientSetting;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static com.github.epsilon.kernel.MinecraftWrapper.mc;

@Mixin(TitleScreen.class)
public class MixinTitleScreen {

    @Inject(method = "init", at = @At("HEAD"), cancellable = true)
    private void onInit(CallbackInfo ci) {
        if (ClientSetting.INSTANCE.getUseMainMenu() && !mc.isDemo()) {
            ci.cancel();
            mc.gui.setScreen(MainMenuScreen.INSTANCE);
        }
    }

}

package com.github.epsilon.mixins;

import com.github.epsilon.EpsilonCommon;
import com.github.epsilon.modules.impl.ClientSetting;
import com.mojang.blaze3d.platform.IconSet;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.server.packs.PackMetadataResources;
import net.minecraft.server.packs.resources.IoSupplier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

@Mixin(Window.class)
public class MixinWindow {

    @Redirect(method = "setIcon", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/IconSet;getStandardIcons(Lnet/minecraft/server/packs/PackMetadataResources;)Ljava/util/List;"))
    private List<IoSupplier<InputStream>> onSetIcon(IconSet instance, PackMetadataResources resources) throws IOException {
        ClientSetting.IconMode mode = ClientSetting.INSTANCE.getCustomIcon();
        List<String> paths = switch (mode) {
            case Epsilon -> List.of(
                    "/assets/epsilon/textures/icons/icon_256x256.png",
                    "/assets/epsilon/textures/icons/icon_32x32.png",
                    "/assets/epsilon/textures/icons/icon_16x16.png"
            );
            case Minecraft_1_8_9 -> List.of(
                    "/assets/epsilon/textures/icons/table_32x32.png",
                    "/assets/epsilon/textures/icons/table_16x16.png"
            );
            case Endfield -> List.of(
                    "/assets/epsilon/textures/icons/endfield_32x32.png",
                    "/assets/epsilon/textures/icons/endfield_16x16.png"
            );
            default -> List.of();
        };

        // 与 IconSet.getStandardIcons 保持从大到小排列，使 SDL_SetWindowIcon 以最大尺寸作为主表面
        if (!paths.isEmpty() && paths.stream().allMatch(path -> EpsilonCommon.class.getResource(path) != null)) {
            return paths.stream()
                    .<IoSupplier<InputStream>>map(path -> () -> EpsilonCommon.class.getResourceAsStream(path))
                    .toList();
        }

        return instance.getStandardIcons(resources);
    }

}

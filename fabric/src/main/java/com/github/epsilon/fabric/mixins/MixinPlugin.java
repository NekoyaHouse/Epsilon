package com.github.epsilon.fabric.mixins;

import com.github.epsilon.BuildConfig;
import com.github.epsilon.updater.EpsilonUpdater;
import com.github.epsilon.updater.UpdaterEnvironment;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public class MixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            boolean isClient = loader.getEnvironmentType() == EnvType.CLIENT;
            boolean isDev = loader.isDevelopmentEnvironment();
            Path modsDir = loader.getGameDir().resolve("mods");
            Path currentJar = resolveCurrentModJar(loader);

            UpdaterEnvironment env = new UpdaterEnvironment(
                    "fabric",
                    BuildConfig.MINECRAFT_VERSION,
                    BuildConfig.VERSION,
                    currentJar,
                    modsDir,
                    isDev,
                    isClient
            );
            EpsilonUpdater.checkOnStartup(env);
        } catch (Throwable ignored) {
        }
    }

    private static Path resolveCurrentModJar(FabricLoader loader) {
        Optional<ModContainer> containerOpt = loader.getModContainer(BuildConfig.MOD_ID);
        if (containerOpt.isEmpty()) {
            return null;
        }
        ModOrigin origin = containerOpt.get().getOrigin();
        if (origin.getKind() != ModOrigin.Kind.PATH) {
            return null;
        }
        for (Path path : origin.getPaths()) {
            if (path != null
                    && Files.isRegularFile(path)
                    && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                return path;
            }
        }
        return null;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}

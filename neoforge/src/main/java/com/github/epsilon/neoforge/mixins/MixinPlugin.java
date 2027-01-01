package com.github.epsilon.neoforge.mixins;

import com.github.epsilon.BuildConfig;
import com.github.epsilon.updater.EpsilonUpdater;
import com.github.epsilon.updater.UpdaterEnvironment;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.moddiscovery.ModFileInfo;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        try {
            FMLLoader fmlLoader = FMLLoader.getCurrentOrNull();
            if (fmlLoader == null) {
                return;
            }
            boolean isClient = fmlLoader.getDist().isClient();
            boolean isDev = !fmlLoader.isProduction();
            Path modsDir = resolveModsDir(fmlLoader);
            Path currentJar = resolveCurrentModJar(fmlLoader);

            UpdaterEnvironment env = new UpdaterEnvironment(
                    "neoforge",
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

    private static Path resolveModsDir(FMLLoader fmlLoader) {
        try {
            Path modsDir = FMLPaths.MODSDIR.get();
            if (modsDir != null) {
                return modsDir;
            }
        } catch (Throwable ignored) {
        }
        Path gameDir = fmlLoader.getGameDir();
        return gameDir == null ? null : gameDir.resolve("mods");
    }

    private static Path resolveCurrentModJar(FMLLoader fmlLoader) {
        LoadingModList modList = fmlLoader.getLoadingModList();
        if (modList == null) {
            return null;
        }
        ModFileInfo modFileInfo = modList.getModFileById(BuildConfig.MOD_ID);
        if (modFileInfo == null || modFileInfo.getFile() == null) {
            return null;
        }
        Path path = modFileInfo.getFile().getFilePath();
        if (path != null
                && Files.isRegularFile(path)
                && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return path;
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

package com.github.epsilon.updater;

import java.nio.file.Path;

/**
 * 平台无关的更新运行环境描述，由 Fabric / NeoForge 各自的 MixinPlugin 构造并传入共享更新器。
 *
 * @param loader                 加载器标识，例如 {@code "fabric"} 或 {@code "neoforge"}
 * @param minecraftVersion       当前构建对应的 Minecraft 版本，例如 {@code "26.4.1"}
 * @param currentVersion         当前模组版本，例如 {@code "2027.1.0"} 或 {@code "2027.1.0-f5b15a53"}
 * @param currentModJar          当前正在运行的模组 JAR 路径；开发环境或无法定位时可为 {@code null}
 * @param modsDir                游戏的 {@code mods} 目录路径；无法定位时可为 {@code null}
 * @param developmentEnvironment 是否处于开发环境（IDE / Gradle runClient）
 * @param clientSide             是否为客户端环境（服务端不弹出 Swing 窗口）
 */
public record UpdaterEnvironment(
        String loader,
        String minecraftVersion,
        String currentVersion,
        Path currentModJar,
        Path modsDir,
        boolean developmentEnvironment,
        boolean clientSide
) {
    public String loaderDisplayName() {
        if ("fabric".equalsIgnoreCase(loader)) {
            return "Fabric";
        }
        if ("neoforge".equalsIgnoreCase(loader)) {
            return "NeoForge";
        }
        return loader == null ? "Unknown" : loader;
    }
}

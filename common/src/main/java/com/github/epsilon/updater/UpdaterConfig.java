package com.github.epsilon.updater;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 更新器持久化状态，保存在 {@code ~/.epsilon/updater.json}。
 *
 * <p>用于记录用户跳过的版本、自动检查开关，以及 Windows 下因文件占用未能立即删除的旧 JAR 路径，
 * 以便下次启动时自动补删。
 */
public class UpdaterConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path DEFAULT_PATH = Paths.get(System.getProperty("user.home"), ".epsilon", "updater.json");

    private final Path configFile;
    private State state;

    public UpdaterConfig() {
        this(DEFAULT_PATH);
    }

    public UpdaterConfig(Path configFile) {
        this.configFile = configFile;
        this.state = load(configFile);
    }

    public boolean isAutoCheckEnabled() {
        return state.autoCheck;
    }

    public void setAutoCheckEnabled(boolean enabled) {
        if (state.autoCheck == enabled) {
            return;
        }
        state.autoCheck = enabled;
        save();
    }

    public String getSkippedVersion() {
        return state.skippedVersion;
    }

    public void setSkippedVersion(String version) {
        state.skippedVersion = version;
        save();
    }

    public boolean isVersionSkipped(String version) {
        if (version == null || state.skippedVersion == null || state.skippedVersion.isBlank()) {
            return false;
        }
        return VersionComparator.normalize(state.skippedVersion)
                .equalsIgnoreCase(VersionComparator.normalize(version));
    }

    public void addPendingDelete(Path path) {
        if (path == null) {
            return;
        }
        String normalized = path.toAbsolutePath().normalize().toString();
        if (state.pendingDeletePaths == null) {
            state.pendingDeletePaths = new ArrayList<>();
        }
        if (!state.pendingDeletePaths.contains(normalized)) {
            state.pendingDeletePaths.add(normalized);
            save();
        }
    }

    /**
     * 清理上次更新遗留的旧版本 JAR。
     */
    public void cleanupPendingDeletes(Path currentRunningJar) {
        if (state.pendingDeletePaths == null || state.pendingDeletePaths.isEmpty()) {
            return;
        }
        Path currentNormalized = currentRunningJar == null ? null : currentRunningJar.toAbsolutePath().normalize();
        boolean changed = false;
        Iterator<String> iterator = state.pendingDeletePaths.iterator();
        while (iterator.hasNext()) {
            String rawPath = iterator.next();
            if (rawPath == null || rawPath.isBlank()) {
                iterator.remove();
                changed = true;
                continue;
            }
            Path target = Paths.get(rawPath).toAbsolutePath().normalize();
            if (currentNormalized != null && target.equals(currentNormalized)) {
                continue;
            }
            try {
                if (!Files.exists(target) || Files.deleteIfExists(target)) {
                    iterator.remove();
                    changed = true;
                }
            } catch (IOException ignored) {
                // 仍被占用则留待下次启动再清理。
            }
        }
        if (changed) {
            save();
        }
    }

    public void save() {
        try {
            Path parent = configFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(
                    configFile,
                    GSON.toJson(state),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE
            );
        } catch (IOException ignored) {
            // 配置写入失败不应阻断游戏启动。
        }
    }

    private static State load(Path path) {
        if (!Files.isRegularFile(path)) {
            return new State();
        }
        try {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            State loaded = GSON.fromJson(content, State.class);
            if (loaded != null) {
                if (loaded.pendingDeletePaths == null) {
                    loaded.pendingDeletePaths = new ArrayList<>();
                }
                return loaded;
            }
        } catch (Exception ignored) {
            // 损坏时回退默认值。
        }
        return new State();
    }

    private static class State {
        boolean autoCheck = true;
        String skippedVersion = null;
        List<String> pendingDeletePaths = new ArrayList<>();
    }

}

package com.github.epsilon.updater;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.swing.*;
import java.awt.*;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class EpsilonUpdater {

    private static final Logger LOGGER = LogManager.getLogger("EpsilonUpdater");
    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);

    private EpsilonUpdater() {
    }

    public static void checkOnStartup(UpdaterEnvironment env) {
        if (env == null || !EXECUTED.compareAndSet(false, true)) {
            return;
        }

        UpdaterConfig config = new UpdaterConfig();
        config.cleanupPendingDeletes(env.currentModJar());

        if (!shouldRun(env, config)) {
            return;
        }

        boolean force = Boolean.getBoolean("epsilon.updater.force");
        Optional<UpdateInfo> updateOpt;
        try {
            GitHubReleaseClient client = new GitHubReleaseClient();
            updateOpt = client.checkForUpdate(env, force);
        } catch (Exception e) {
            LOGGER.warn("Failed to check for Epsilon updates: {}", e.getMessage());
            return;
        }

        if (updateOpt.isEmpty()) {
            LOGGER.info("Epsilon {} is up to date.", env.currentVersion());
            return;
        }

        UpdateInfo updateInfo = updateOpt.get();
        if (!force && config.isVersionSkipped(updateInfo.displayVersion())) {
            LOGGER.info("Skipping Epsilon update {} per user preference.", updateInfo.displayVersion());
            return;
        }

        LOGGER.info("New Epsilon version available: {} -> {} ({})",
                env.currentVersion(), updateInfo.displayVersion(), updateInfo.assetName());

        if (!ensureSwingAvailable()) {
            LOGGER.warn("Desktop Swing environment is unavailable; skipping interactive update prompt.");
            return;
        }

        showDialogAndHandleOutcome(updateInfo, env, config);
    }

    private static boolean shouldRun(UpdaterEnvironment env, UpdaterConfig config) {
        if (!env.clientSide()) {
            return false;
        }
        if (Boolean.getBoolean("epsilon.updater.disabled")) {
            LOGGER.info("Epsilon update check disabled via system property.");
            return false;
        }
        boolean force = Boolean.getBoolean("epsilon.updater.force");
        boolean allowDev = Boolean.getBoolean("epsilon.updater.allowDev");
        if (env.developmentEnvironment() && !force && !allowDev) {
            LOGGER.debug("Skipping Epsilon update check in development environment.");
            return false;
        }
        if (!force && !config.isAutoCheckEnabled()) {
            LOGGER.info("Epsilon automatic update check disabled in updater.json.");
            return false;
        }
        // macOS 上 GLFW 需要独占主线程 (-XstartOnFirstThread)，在 Mixin 阶段初始化 AWT 可能与 Cocoa 事件循环冲突
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if ((osName.contains("mac") || osName.contains("darwin")) && !force) {
            LOGGER.info("Skipping Swing update dialog on macOS to avoid Cocoa/GLFW first-thread conflict.");
            return false;
        }
        return true;
    }

    private static boolean ensureSwingAvailable() {
        String prevHeadless = System.getProperty("java.awt.headless");
        if ("true".equalsIgnoreCase(prevHeadless)) {
            System.setProperty("java.awt.headless", "false");
        }
        try {
            return !GraphicsEnvironment.isHeadless();
        } catch (Throwable t) {
            LOGGER.warn("AWT/Swing initialization failed: {}", t.getMessage());
            return false;
        }
    }

    private static void showDialogAndHandleOutcome(
            UpdateInfo updateInfo,
            UpdaterEnvironment env,
            UpdaterConfig config
    ) {
        UpdaterStrings strings = new UpdaterStrings();
        UpdateInstaller installer = new UpdateInstaller();
        AtomicReference<UpdateDialog.Outcome> outcomeRef = new AtomicReference<>(UpdateDialog.Outcome.CONTINUE_LAUNCH);
        AtomicReference<UpdateInstaller.InstallResult> installResultRef = new AtomicReference<>();

        try {
            SwingUtilities.invokeAndWait(() -> {
                UpdateDialog dialog = new UpdateDialog(updateInfo, env, config, installer, strings);
                dialog.setVisible(true);
                outcomeRef.set(dialog.getOutcome());
                installResultRef.set(dialog.getInstallResult());
            });
        } catch (Exception e) {
            LOGGER.warn("Failed to display Epsilon update dialog: {}", e.getMessage());
            return;
        }

        UpdateInstaller.InstallResult result = installResultRef.get();
        if (result != null && result.hasDeferredFileOps()) {
            if (outcomeRef.get() == UpdateDialog.Outcome.EXIT_FOR_RESTART) {
                UpdateInstaller.schedulePostExitFileOps(result);
            } else {
                Runtime.getRuntime().addShutdownHook(new Thread(
                        () -> UpdateInstaller.schedulePostExitFileOps(result),
                        "Epsilon-Updater-Cleanup"
                ));
            }
        }

        if (outcomeRef.get() == UpdateDialog.Outcome.EXIT_FOR_RESTART) {
            LOGGER.info("Epsilon update installed. Exiting JVM so the user can restart Minecraft.");
            System.exit(0);
        }
    }
}

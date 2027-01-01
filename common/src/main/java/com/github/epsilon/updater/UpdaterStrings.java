package com.github.epsilon.updater;

import java.util.Locale;

/**
 * 更新弹窗的中英文文案。
 *
 * <p>MixinPlugin 运行于 Minecraft 语言系统初始化之前，因此直接按系统 Locale 选择语言。
 */
class UpdaterStrings {

    private final boolean zh;

    UpdaterStrings() {
        this(Locale.getDefault());
    }

    UpdaterStrings(Locale locale) {
        this.zh = locale != null && "zh".equalsIgnoreCase(locale.getLanguage());
    }

    String windowTitle() {
        return zh ? "Epsilon 更新" : "Epsilon Updater";
    }

    String availableTitle() {
        return zh ? "发现新版本" : "Update Available";
    }

    String availableSubtitle(String loaderName, String mcVersion) {
        return zh
                ? "检测到适用于 " + loaderName + " · Minecraft " + mcVersion + " 的新版本"
                : "A new build for " + loaderName + " · Minecraft " + mcVersion + " is ready";
    }

    String releaseNotesHeader() {
        return zh ? "更新日志" : "Release Notes";
    }

    String emptyReleaseNotes() {
        return zh ? "本次发布未附带详细更新日志，可点击下方链接前往发布页查看。" : "No release notes provided for this build.";
    }

    String skipThisVersion() {
        return zh ? "跳过此版本" : "Skip this version";
    }

    String viewReleasePage() {
        return zh ? "查看发布页 ↗" : "Release Page ↗";
    }

    String laterButton() {
        return zh ? "稍后再说" : "Later";
    }

    String updateNowButton() {
        return zh ? "立即更新" : "Update Now";
    }

    String updatingTitle() {
        return zh ? "正在更新 Epsilon" : "Updating Epsilon";
    }

    String stageDownloading(String fileName) {
        return zh ? "正在下载 " + fileName : "Downloading " + fileName;
    }

    String stageVerifying() {
        return zh ? "正在校验安装包完整性..." : "Verifying package integrity...";
    }

    String stageInstalling() {
        return zh ? "正在安装到 mods 目录..." : "Installing into mods folder...";
    }

    String cancelButton() {
        return zh ? "取消" : "Cancel";
    }

    String completedTitle() {
        return zh ? "更新已完成，请重启游戏" : "Update Installed — Please Restart";
    }

    String completedSubtitle(String newVersion) {
        return zh
                ? "Epsilon " + newVersion + " 已安装到 mods 目录，请关闭并重新启动游戏以加载新版本。"
                : "Epsilon " + newVersion + " has been installed. Please restart Minecraft to load the new version.";
    }

    String installedFileLabel(String fileName) {
        return zh ? "已安装文件：mods/" + fileName : "Installed file: mods/" + fileName;
    }

    String oldJarDeferredNote() {
        return zh
                ? "旧版本 JAR 将在游戏退出后自动清理。"
                : "The previous JAR will be cleaned up automatically after exit.";
    }

    String exitToRestartButton() {
        return zh ? "关闭游戏以重启" : "Exit Game to Restart";
    }

    String continueAnywayButton() {
        return zh ? "稍后重启" : "Continue Anyway";
    }

    String errorTitle() {
        return zh ? "更新未能完成" : "Update Failed";
    }

    String errorSubtitle() {
        return zh ? "下载或安装过程中出现错误，你可以重试或继续使用当前版本启动。" : "An error occurred during download or installation.";
    }

    String retryButton() {
        return zh ? "重试" : "Retry";
    }

    String openInBrowserButton() {
        return zh ? "手动下载" : "Manual Download";
    }

    String continueLaunchButton() {
        return zh ? "继续启动游戏" : "Continue Launch";
    }

    String cancelledMessage() {
        return zh ? "更新已取消。" : "Update was cancelled.";
    }

    String unknownSize() {
        return zh ? "大小未知" : "Unknown size";
    }

    static String formatBytes(long bytes) {
        if (bytes < 0) {
            return "";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        return String.format(Locale.ROOT, "%.2f MB", mb);
    }

    static String formatSpeed(double bytesPerSec) {
        if (bytesPerSec <= 1.0) {
            return "";
        }
        if (bytesPerSec < 1024.0) {
            return String.format(Locale.ROOT, "%.0f B/s", bytesPerSec);
        }
        double kb = bytesPerSec / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f KB/s", kb);
        }
        return String.format(Locale.ROOT, "%.2f MB/s", kb / 1024.0);
    }
}

package com.github.epsilon.updater;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.JarFile;

/**
 * 负责流式下载新版本模组 JAR、校验完整性（ZIP 结构与可选 SHA-256），并将其安装到 {@code mods} 目录。
 *
 * <p>在 Windows 上当前运行的旧 JAR 会被 JVM 锁定，无法立即删除；本类会将旧 JAR 登记到
 * {@link UpdaterConfig} 并在进程退出时启动轻量级后台清理命令完成替换或删除。
 */
public class UpdateInstaller {

    public enum Stage {
        DOWNLOADING,
        VERIFYING,
        INSTALLING
    }

    @FunctionalInterface
    public interface ProgressCallback {
        void onProgress(Stage stage, long downloadedBytes, long totalBytes, double bytesPerSecond);
    }

    public record InstallResult(
            Path installedJar,
            Path deferredDeleteJar,
            Path deferredReplaceSource,
            Path deferredReplaceTarget
    ) {
        public boolean hasDeferredFileOps() {
            return deferredDeleteJar != null || (deferredReplaceSource != null && deferredReplaceTarget != null);
        }
    }

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofMinutes(15);

    private final HttpClient httpClient;

    public UpdateInstaller() {
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(CONNECT_TIMEOUT)
                .proxy(ProxySelector.getDefault())
                .build();
    }

    public InstallResult downloadAndInstall(
            UpdateInfo info,
            UpdaterEnvironment env,
            UpdaterConfig config,
            ProgressCallback callback,
            AtomicBoolean cancelled
    ) throws IOException {
        Path modsDir = resolveModsDir(env);
        Files.createDirectories(modsDir);

        String safeFileName = sanitizeFileName(info.assetName());
        Path partFile = modsDir.resolve(".epsilon-update-" + safeFileName + ".part");
        Path targetJar = modsDir.resolve(safeFileName);

        try {
            String computedSha256 = downloadToFile(info, partFile, callback, cancelled);
            if (cancelled.get()) {
                throw new IOException("Download cancelled");
            }

            if (callback != null) {
                callback.onProgress(Stage.VERIFYING, info.assetSize(), info.assetSize(), 0.0);
            }
            verifyJar(partFile, info.sha256(), computedSha256);

            if (callback != null) {
                callback.onProgress(Stage.INSTALLING, info.assetSize(), info.assetSize(), 0.0);
            }
            return installVerifiedJar(partFile, targetJar, env.currentModJar(), config);
        } catch (IOException | RuntimeException e) {
            deleteQuietly(partFile);
            throw e;
        }
    }

    private String downloadToFile(
            UpdateInfo info,
            Path destination,
            ProgressCallback callback,
            AtomicBoolean cancelled
    ) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(info.downloadUrl()))
                .timeout(DOWNLOAD_TIMEOUT)
                .header("User-Agent", "Epsilon-Updater")
                .GET()
                .build();

        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode() + " while downloading " + info.assetName());
            }

            long contentLength = response.headers().firstValueAsLong("Content-Length").orElse(info.assetSize());
            MessageDigest digest = createSha256Digest();

            try (InputStream in = response.body();
                 OutputStream out = Files.newOutputStream(
                         destination,
                         StandardOpenOption.CREATE,
                         StandardOpenOption.TRUNCATE_EXISTING,
                         StandardOpenOption.WRITE
                 )) {
                byte[] buffer = new byte[64 * 1024];
                long downloaded = 0L;
                long windowStartNanos = System.nanoTime();
                long windowBytes = 0L;
                double speed = 0.0;
                long lastNotifyNanos = 0L;

                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (cancelled.get()) {
                        throw new IOException("Download cancelled");
                    }
                    out.write(buffer, 0, read);
                    if (digest != null) {
                        digest.update(buffer, 0, read);
                    }
                    downloaded += read;
                    windowBytes += read;

                    long now = System.nanoTime();
                    long windowElapsed = now - windowStartNanos;
                    if (windowElapsed >= 400_000_000L) {
                        speed = (windowBytes * 1_000_000_000.0) / windowElapsed;
                        windowStartNanos = now;
                        windowBytes = 0L;
                    }
                    if (callback != null && (now - lastNotifyNanos >= 50_000_000L || downloaded == contentLength)) {
                        lastNotifyNanos = now;
                        callback.onProgress(Stage.DOWNLOADING, downloaded, contentLength, speed);
                    }
                }
                if (callback != null) {
                    callback.onProgress(Stage.DOWNLOADING, downloaded, contentLength > 0 ? contentLength : downloaded, speed);
                }
            }

            return digest == null ? null : HexFormat.of().formatHex(digest.digest());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Download interrupted", e);
        }
    }

    private static void verifyJar(Path jarPath, String expectedSha256, String actualSha256) throws IOException {
        if (!Files.isRegularFile(jarPath) || Files.size(jarPath) <= 0L) {
            throw new IOException("Downloaded file is empty");
        }
        if (expectedSha256 != null && actualSha256 != null && !expectedSha256.equalsIgnoreCase(actualSha256)) {
            throw new IOException("SHA-256 checksum mismatch");
        }
        try (JarFile jarFile = new JarFile(jarPath.toFile())) {
            if (!jarFile.entries().hasMoreElements()) {
                throw new IOException("Downloaded JAR archive is empty");
            }
        } catch (IOException e) {
            throw new IOException("Downloaded file is not a valid JAR archive", e);
        }
    }

    private static InstallResult installVerifiedJar(
            Path partFile,
            Path targetJar,
            Path currentModJar,
            UpdaterConfig config
    ) throws IOException {
        boolean sameFile = currentModJar != null && isSameNormalizedPath(currentModJar, targetJar);
        if (sameFile) {
            try {
                moveReplacing(partFile, targetJar);
                return new InstallResult(targetJar, null, null, null);
            } catch (IOException locked) {
                Path staged = targetJar.resolveSibling(targetJar.getFileName().toString() + ".pending");
                moveReplacing(partFile, staged);
                return new InstallResult(targetJar, null, staged, targetJar);
            }
        }

        moveReplacing(partFile, targetJar);

        Path deferredDelete = null;
        if (currentModJar != null && Files.isRegularFile(currentModJar)) {
            try {
                Files.deleteIfExists(currentModJar);
            } catch (IOException locked) {
                deferredDelete = currentModJar.toAbsolutePath().normalize();
                if (config != null) {
                    config.addPendingDelete(deferredDelete);
                }
            }
        }

        return new InstallResult(targetJar, deferredDelete, null, null);
    }

    /**
     * 在当前 JVM 即将退出时启动独立的系统命令，等待文件锁释放后删除旧 JAR 或完成同名覆盖。
     * 路径通过环境变量传递给子进程，避免特殊字符与空格引起命令解析问题。
     */
    public static void schedulePostExitFileOps(InstallResult result) {
        if (result == null || !result.hasDeferredFileOps()) {
            return;
        }
        boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        try {
            if (isWindows) {
                ProcessBuilder pb;
                if (result.deferredReplaceSource() != null && result.deferredReplaceTarget() != null) {
                    pb = new ProcessBuilder(
                            "cmd.exe", "/c",
                            "for /L %i in (1,1,15) do (move /Y \"%EPSILON_NEW_JAR%\" \"%EPSILON_OLD_JAR%\" >nul 2>&1 && exit /b 0 || ping -n 2 127.0.0.1 >nul)"
                    );
                    pb.environment().put("EPSILON_NEW_JAR", result.deferredReplaceSource().toAbsolutePath().toString());
                    pb.environment().put("EPSILON_OLD_JAR", result.deferredReplaceTarget().toAbsolutePath().toString());
                } else {
                    pb = new ProcessBuilder(
                            "cmd.exe", "/c",
                            "for /L %i in (1,1,15) do (del /F /Q \"%EPSILON_OLD_JAR%\" >nul 2>&1 && exit /b 0 || ping -n 2 127.0.0.1 >nul)"
                    );
                    pb.environment().put("EPSILON_OLD_JAR", result.deferredDeleteJar().toAbsolutePath().toString());
                }
                pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
                pb.redirectError(ProcessBuilder.Redirect.DISCARD);
                pb.start();
            } else if (result.deferredReplaceSource() != null && result.deferredReplaceTarget() != null) {
                ProcessBuilder pb = new ProcessBuilder(
                        "/bin/sh", "-c",
                        "sleep 1 && mv -f \"$EPSILON_NEW_JAR\" \"$EPSILON_OLD_JAR\""
                );
                pb.environment().put("EPSILON_NEW_JAR", result.deferredReplaceSource().toAbsolutePath().toString());
                pb.environment().put("EPSILON_OLD_JAR", result.deferredReplaceTarget().toAbsolutePath().toString());
                pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
                pb.redirectError(ProcessBuilder.Redirect.DISCARD);
                pb.start();
            }
        } catch (IOException ignored) {
            // 失败时仍由 UpdaterConfig.cleanupPendingDeletes 在下次启动兜底清理。
        }
    }

    private static Path resolveModsDir(UpdaterEnvironment env) throws IOException {
        if (env.modsDir() != null) {
            return env.modsDir();
        }
        if (env.currentModJar() != null && env.currentModJar().getParent() != null) {
            return env.currentModJar().getParent();
        }
        throw new IOException("Unable to locate Minecraft mods directory");
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean isSameNormalizedPath(Path a, Path b) {
        return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
    }

    private static String sanitizeFileName(String name) {
        String base = Path.of(name).getFileName().toString();
        return base.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static MessageDigest createSha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    private static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
            }
        }
    }

}

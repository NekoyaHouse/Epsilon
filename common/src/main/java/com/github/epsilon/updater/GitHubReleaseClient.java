package com.github.epsilon.updater;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * 通过 GitHub Releases API 查询 Epsilon 最新版本并筛选匹配当前运行环境的 JAR 资产。
 */
public class GitHubReleaseClient {

    public static final String DEFAULT_LATEST_RELEASE_URL =
            "https://api.github.com/repos/NekoyaHouse/Epsilon/releases/latest";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(4);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(6);

    private final String apiUrl;
    private final HttpClient httpClient;

    public GitHubReleaseClient() {
        this(resolveApiUrl());
    }

    public GitHubReleaseClient(String apiUrl) {
        this.apiUrl = apiUrl;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(CONNECT_TIMEOUT)
                .proxy(ProxySelector.getDefault())
                .build();
    }

    private static String resolveApiUrl() {
        String override = System.getProperty("epsilon.updater.apiUrl");
        if (override != null && !override.isBlank()) {
            return override.trim();
        }
        return DEFAULT_LATEST_RELEASE_URL;
    }

    /**
     * 检查远端是否存在适用于当前运行环境的更新。
     *
     * @param env   当前运行环境
     * @param force 为 {@code true} 时忽略版本号比较（用于本地调试弹窗）
     */
    public Optional<UpdateInfo> checkForUpdate(UpdaterEnvironment env, boolean force)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "Epsilon-Updater/" + env.currentVersion())
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("GitHub Releases API returned HTTP " + response.statusCode());
        }

        return parseRelease(response.body(), env, force);
    }

    static Optional<UpdateInfo> parseRelease(String json, UpdaterEnvironment env, boolean force) {
        JsonElement rootElement = JsonParser.parseString(json);
        if (!rootElement.isJsonObject()) {
            return Optional.empty();
        }

        JsonObject root = rootElement.getAsJsonObject();
        if (getBoolean(root, "draft")) {
            return Optional.empty();
        }

        String tagName = getString(root, "tag_name");
        if (tagName == null || tagName.isBlank()) {
            return Optional.empty();
        }

        String displayVersion = VersionComparator.normalize(tagName);
        if (!force && !VersionComparator.isNewer(env.currentVersion(), displayVersion)) {
            return Optional.empty();
        }

        JsonArray assets = root.has("assets") && root.get("assets").isJsonArray()
                ? root.getAsJsonArray("assets")
                : new JsonArray();

        SelectedAsset asset = selectBestAsset(assets, env.loader(), env.minecraftVersion());
        if (asset == null) {
            return Optional.empty();
        }

        String title = getString(root, "name");
        if (title == null || title.isBlank()) {
            title = "Epsilon " + displayVersion;
        }
        String body = getString(root, "body");
        if (body == null) {
            body = "";
        }
        String publishedAt = getString(root, "published_at");
        String htmlUrl = getString(root, "html_url");

        return Optional.of(new UpdateInfo(
                tagName,
                displayVersion,
                title,
                body,
                publishedAt == null ? "" : publishedAt,
                htmlUrl == null ? "https://github.com/NekoyaHouse/Epsilon/releases" : htmlUrl,
                asset.name,
                asset.downloadUrl,
                asset.size,
                asset.sha256
        ));
    }

    private static SelectedAsset selectBestAsset(JsonArray assets, String loader, String minecraftVersion) {
        if (loader == null || loader.isBlank()) {
            return null;
        }
        String loaderToken = "-" + loader.toLowerCase(Locale.ROOT) + "-";
        SelectedAsset best = null;
        int bestScore = 0;

        for (JsonElement element : assets) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject obj = element.getAsJsonObject();
            String name = getString(obj, "name");
            String url = getString(obj, "browser_download_url");
            if (name == null || url == null || url.isBlank()) {
                continue;
            }

            String lower = name.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".jar")
                    || lower.endsWith("-sources.jar")
                    || lower.endsWith("-dev.jar")
                    || lower.endsWith("-javadoc.jar")
                    || lower.contains("-common-")) {
                continue;
            }
            if (!lower.contains(loaderToken)) {
                continue;
            }

            int mcScore = VersionComparator.minecraftCompatibilityScore(name, minecraftVersion);
            if (mcScore <= 0) {
                continue;
            }

            if (mcScore > bestScore) {
                bestScore = mcScore;
                long size = obj.has("size") && obj.get("size").isJsonPrimitive() ? obj.get("size").getAsLong() : -1L;
                String sha256 = parseSha256(getString(obj, "digest"));
                best = new SelectedAsset(name, url, size, sha256);
            }
        }
        return best;
    }

    private static String parseSha256(String digest) {
        if (digest == null) {
            return null;
        }
        String trimmed = digest.trim().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("sha256:") && trimmed.length() == "sha256:".length() + 64) {
            return trimmed.substring("sha256:".length());
        }
        return null;
    }

    private static String getString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            return obj.get(key).getAsString();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean getBoolean(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return false;
        }
        try {
            return obj.get(key).getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    private record SelectedAsset(String name, String downloadUrl, long size, String sha256) {
    }

}

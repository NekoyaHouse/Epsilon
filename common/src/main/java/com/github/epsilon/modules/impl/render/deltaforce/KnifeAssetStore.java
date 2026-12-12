package com.github.epsilon.modules.impl.render.deltaforce;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class KnifeAssetStore implements AutoCloseable {
    public static final String DEFAULT_BASE_URL = System.getProperty(
            "epsilon.knife.url", "http://64.90.17.247:18080"
    );
    private static final long MAX_ARCHIVE = 256L << 20;
    private static final long MAX_EXPANDED = 384L << 20;
    private static final int MAX_CATALOG = 512 << 10;
    private static final int MAX_ENTRIES = 1024;
    private final Path root;
    private final URI base;
    private final PublicKey publicKey;
    private final ExecutorService worker = Executors.newFixedThreadPool(2, r -> {
        Thread thread = new Thread(r, "Epsilon-Knife-Assets");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, CompletableFuture<Path>> jobs = new ConcurrentHashMap<>();
    private final Map<String, Path> transfers = new ConcurrentHashMap<>();
    private final Map<String, Long> sizes = new ConcurrentHashMap<>();
    private volatile JsonObject catalog;
    private boolean refreshed;

    public KnifeAssetStore(Path root, URI base) throws IOException {
        this(root, base, bundled("public-key.der"), null);
    }

    public KnifeAssetStore(Path root, URI base, byte[] encodedKey, byte[] embeddedCatalog) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        this.base = URI.create(base.toString().replaceAll("/+$", "") + "/");
        Files.createDirectories(this.root);
        try {
            publicKey = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(encodedKey));
            catalog = embeddedCatalog == null ? null : verifyCatalog(embeddedCatalog);
        } catch (Exception e) {
            throw new IOException("Invalid knife trust data", e);
        }
        Path saved = this.root.resolve("catalog.json");
        if (Files.isRegularFile(saved)) {
            try {
                catalog = verifyCatalog(readBounded(saved, MAX_CATALOG));
            } catch (Exception ignored) {
                // A damaged cache is ignored; the remote catalog must be fetched and verified again.
            }
        }
    }

    private static byte[] bundled(String name) throws IOException {
        try (InputStream in = KnifeAssetStore.class.getResourceAsStream("/assets/epsilon/knife-assets/" + name)) {
            if (in == null) throw new IOException("Missing knife catalog: " + name);
            return in.readAllBytes();
        }
    }

    public CompletableFuture<Path> request(KnifeType type) {
        return jobs.computeIfAbsent(type.id, id -> CompletableFuture.supplyAsync(() -> {
            try {
                refreshCatalog();
                return ensure(id);
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            } finally {
                transfers.remove(id);
            }
        }, worker));
    }

    public void retry(KnifeType type) {
        CompletableFuture<Path> job = jobs.get(type.id);
        if (job != null && job.isCompletedExceptionally()) jobs.remove(type.id, job);
    }

    public Path cached(KnifeType type) {
        try {
            Entry entry = resolveEntry(type.id);
            if (Files.isRegularFile(entry.destination.resolve(".ready"))
                    && validateCache(entry.destination, entry.files, type.id)) {
                return entry.destination;
            }
        } catch (Exception ignored) {
            // Treat an unusable local catalog or inventory as a cache miss.
        }
        return null;
    }

    public int progress(KnifeType type) {
        CompletableFuture<Path> job = jobs.get(type.id);
        if (job != null && job.isDone() && !job.isCompletedExceptionally()) return 100;
        Path transfer = transfers.get(type.id);
        long size = sizes.getOrDefault(type.id, 0L);
        try {
            return transfer == null || size == 0 ? 0 : (int) Math.min(99, Files.size(transfer) * 100 / size);
        } catch (IOException ignored) {
            return 0;
        }
    }

    private synchronized void refreshCatalog() {
        if (refreshed) return;
        try {
            HttpURLConnection connection = connect(base.resolve("catalog.json"), 0);
            try (InputStream in = connection.getInputStream()) {
                if (connection.getResponseCode() != 200) return;
                byte[] bytes = in.readNBytes(MAX_CATALOG + 1);
                JsonObject next = verifyCatalog(bytes);
                Path temp = Files.createTempFile(root, "catalog-", ".tmp");
                Files.write(temp, bytes);
                move(temp, root.resolve("catalog.json"));
                catalog = next;
                refreshed = true;
            } finally {
                connection.disconnect();
            }
        } catch (Exception ignored) {
            // Offline users can keep using the verified catalog already written locally.
        }
        if (catalog != null) refreshed = true;
    }

    private JsonObject verifyCatalog(byte[] bytes) throws Exception {
        if (bytes.length > MAX_CATALOG) throw new IOException("Knife catalog too large");
        JsonObject envelope = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        byte[] payload = Base64.getDecoder().decode(envelope.get("payload").getAsString());
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(publicKey);
        verifier.update(payload);
        if (!verifier.verify(Base64.getDecoder().decode(envelope.get("signature").getAsString()))) {
            throw new IOException("Knife catalog signature mismatch");
        }
        JsonObject value = JsonParser.parseString(new String(payload, StandardCharsets.UTF_8)).getAsJsonObject();
        if (value.get("schema").getAsInt() != 1 || !value.has("weapons"))
            throw new IOException("Unsupported knife catalog");
        return value;
    }

    private Path ensure(String id) throws Exception {
        Entry entry = resolveEntry(id);
        String digest = entry.digest;
        long size = entry.size;
        JsonObject files = entry.files;
        Path destination = entry.destination;
        if (Files.isRegularFile(destination.resolve(".ready")) && validateCache(destination, files, id))
            return destination;
        Path archive = Files.createTempFile(root, id + "-", ".zip.part");
        Path staging = Files.createTempDirectory(root, id + "-unpack-");
        try {
            transfers.put(id, archive);
            sizes.put(id, size);
            String relativeUrl = entry.item.get("url").getAsString();
            if (!relativeUrl.matches("packs/[a-z0-9_-]+\\.zip")) throw new IOException("Invalid archive URL");
            download(base.resolve(relativeUrl), archive, size);
            if (Files.size(archive) != size || !sha256(archive).equals(digest))
                throw new IOException("Knife archive checksum mismatch");
            unpack(archive, staging, files, id);
            Files.writeString(staging.resolve(".ready"), digest, StandardCharsets.US_ASCII);
            if (Files.exists(destination)) deleteTree(destination);
            move(staging, destination);
            return destination;
        } finally {
            Files.deleteIfExists(archive);
            deleteTree(staging);
        }
    }

    private Entry resolveEntry(String id) throws IOException {
        JsonObject currentCatalog = catalog;
        if (currentCatalog == null) throw new IOException("Knife catalog unavailable");
        JsonObject weapons = currentCatalog.getAsJsonObject("weapons");
        if (!weapons.has(id)) throw new IOException("Knife is not published: " + id);
        JsonObject item = weapons.getAsJsonObject(id);
        String digest = item.get("sha256").getAsString();
        if (!digest.matches("[a-f0-9]{64}")) throw new IOException("Invalid archive digest");
        long size = item.get("bytes").getAsLong();
        if (size < 1 || size > MAX_ARCHIVE) throw new IOException("Invalid archive size");
        JsonObject entries = item.getAsJsonObject("files");
        if (entries == null || entries.size() > MAX_ENTRIES) throw new IOException("Invalid archive inventory");
        Path destination = root.resolve(id + "-" + digest.substring(0, 16));
        return new Entry(item, entries, digest, size, destination);
    }

    private record Entry(
            JsonObject item,
            JsonObject files,
            String digest,
            long size,
            Path destination
    ) {
    }

    private static HttpURLConnection connect(URI uri, long offset) throws IOException {
        if (!uri.getScheme().equals("http") && !uri.getScheme().equals("https"))
            throw new IOException("Unsupported resource URL");
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Accept-Encoding", "identity");
        connection.setRequestProperty("User-Agent", "Epsilon-Knife-Assets/1");
        if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-");
        return connection;
    }

    private static void download(URI uri, Path destination, long expected) throws IOException {
        IOException failure = null;
        long deadline = System.nanoTime() + java.time.Duration.ofMinutes(10).toNanos();
        for (int attempt = 0; attempt < 3; attempt++) {
            long offset = Files.size(destination);
            if (offset == expected) return;
            HttpURLConnection connection = connect(uri, offset);
            try {
                int status = connection.getResponseCode();
                boolean append = status == 206 && offset > 0;
                if (status != 200 && !append) throw new IOException("Knife download HTTP " + status);
                String contentRange = connection.getHeaderField("Content-Range");
                if (append && (contentRange == null || !contentRange.startsWith("bytes " + offset + "-")))
                    throw new IOException("Invalid partial response");
                long received = append ? offset : 0;
                try (InputStream in = connection.getInputStream(); var out = Files.newOutputStream(destination,
                        java.nio.file.StandardOpenOption.WRITE, append ? java.nio.file.StandardOpenOption.APPEND : java.nio.file.StandardOpenOption.TRUNCATE_EXISTING)) {
                    byte[] buffer = new byte[64 << 10];
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        if (Thread.currentThread().isInterrupted() || System.nanoTime() > deadline)
                            throw new IOException("Knife download interrupted or timed out");
                        received += count;
                        if (received > expected) throw new IOException("Knife download exceeds declared size");
                        out.write(buffer, 0, count);
                    }
                }
                if (received != expected) throw new IOException("Incomplete knife download");
                return;
            } catch (IOException e) {
                failure = e;
                if (Thread.currentThread().isInterrupted() || System.nanoTime() > deadline) break;
            } finally {
                connection.disconnect();
            }
        }
        throw failure;
    }

    private static boolean validateCache(Path directory, JsonObject inventory, String id) {
        try {
            for (Map.Entry<String, JsonElement> entry : inventory.entrySet()) {
                Path file = resolveAsset(directory, entry.getKey(), id);
                JsonObject info = entry.getValue().getAsJsonObject();
                if (!Files.isRegularFile(file) || Files.size(file) != info.get("bytes").getAsLong()
                        || !sha256(file).equals(info.get("sha256").getAsString())) return false;
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void unpack(Path archive, Path directory, JsonObject inventory, String id) throws Exception {
        Set<String> seen = new HashSet<>();
        long expanded = 0;
        byte[] buffer = new byte[64 << 10];
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                Path target = resolveAsset(directory, name, id);
                if (!seen.add(name) || !inventory.has(name) || seen.size() > MAX_ENTRIES)
                    throw new IOException("Unexpected archive entry");
                JsonObject info = inventory.getAsJsonObject(name);
                long expected = info.get("bytes").getAsLong();
                if (expected < 0 || expected > (64L << 20)) throw new IOException("Asset too large");
                Files.createDirectories(target.getParent());
                MessageDigest hash = MessageDigest.getInstance("SHA-256");
                long written = 0;
                try (var out = Files.newOutputStream(target)) {
                    int count;
                    while ((count = zip.read(buffer)) != -1) {
                        written += count;
                        expanded += count;
                        if (written > expected || expanded > MAX_EXPANDED)
                            throw new IOException("Archive size limit exceeded");
                        hash.update(buffer, 0, count);
                        out.write(buffer, 0, count);
                    }
                }
                if (written != expected || !HexFormat.of().formatHex(hash.digest()).equals(info.get("sha256").getAsString())) {
                    throw new IOException("Asset checksum mismatch: " + name);
                }
            }
        }
        if (seen.size() != inventory.size()) throw new IOException("Archive inventory incomplete");
    }

    private static Path resolveAsset(Path directory, String name, String id) throws IOException {
        String prefix = "assets/blockdelta/";
        boolean allowed = name.startsWith(prefix + "weapon/" + id + "/")
                || name.startsWith(prefix + "textures/weapon/" + id + "/")
                || name.startsWith(prefix + "sounds/weapon/" + id + "/")
                || name.equals(prefix + "textures/item/" + id + ".png");
        if (!allowed || name.contains("\\") || name.contains("..") || !name.matches("[a-zA-Z0-9_./-]+")
                || !name.matches(".*\\.(bin|lod|json|png|ogg)$")) throw new IOException("Invalid asset path: " + name);
        Path result = directory.resolve(name).normalize();
        if (!result.startsWith(directory)) throw new IOException("Asset escapes cache");
        return result;
    }

    public static String sha256(Path path) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(path)) {
            byte[] buffer = new byte[64 << 10];
            int count;
            while ((count = in.read(buffer)) != -1) hash.update(buffer, 0, count);
        }
        return HexFormat.of().formatHex(hash.digest());
    }

    private static byte[] readBounded(Path path, int limit) throws IOException {
        if (Files.size(path) > limit) throw new IOException("File too large");
        return Files.readAllBytes(path);
    }

    private static void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteTree(Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (var files = Files.walk(path)) {
            for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }

    @Override
    public void close() {
        jobs.values().forEach(job -> job.cancel(true));
        worker.shutdownNow();
    }
}

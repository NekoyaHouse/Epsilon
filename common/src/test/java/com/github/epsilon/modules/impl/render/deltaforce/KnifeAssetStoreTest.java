package com.github.epsilon.modules.impl.render.deltaforce;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class KnifeAssetStoreTest {
    private static final String ASSET = "assets/blockdelta/weapon/w13/manifest.json";
    private static final byte[] DATA =
        "{\"name\":\"test knife\",\"padding\":\"abcdefghijklmnopqrstuvwxyz\"}"
            .getBytes(StandardCharsets.UTF_8);

    private final List<HttpServer> servers = new ArrayList<>();

    @Test(timeout = 60_000)
    public void resumesRejectsTamperingAndReusesOfflineCache() throws Exception {
        Path root = Files.createTempDirectory("epsilon-knife-tests-");
        try {
            validResumeAndOffline(root.resolve("valid"));
            reject(root.resolve("checksum"), ASSET, true, false);
            reject(root.resolve("entry-checksum"), ASSET, false, true);
            reject(root.resolve("traversal"), "assets/blockdelta/weapon/w13/../../escape.json", false, false);
            signatureFailure(root.resolve("signature"));
        } finally {
            servers.forEach(server -> server.stop(0));
            deleteTree(root);
        }
    }

    private void validResumeAndOffline(Path root) throws Exception {
        byte[] archive = archive(ASSET);
        KeyPair keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] catalog = catalog(keys, archive, ASSET, false, false);
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger ranges = new AtomicInteger();
        HttpServer server = server(archive, catalog, requests, ranges, true);
        URI address = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        Path ready;
        try (KnifeAssetStore store =
                 new KnifeAssetStore(root, address, keys.getPublic().getEncoded(), catalog)) {
            var first = store.request(KnifeType.SilenceFD);
            assertSame("Concurrent requests share one download", first, store.request(KnifeType.SilenceFD));
            ready = first.get(20, TimeUnit.SECONDS);
            assertEquals(
                "Extracted bytes match source",
                new String(DATA, StandardCharsets.UTF_8),
                Files.readString(ready.resolve(ASSET))
            );
            assertTrue("Interrupted transfer resumes with Range", ranges.get() >= 1 && requests.get() >= 2);
            assertEquals("Ready status is 100 percent", 100, store.progress(KnifeType.SilenceFD));
            try (var paths = Files.list(root)) {
                assertFalse(
                    "Temporary files are cleaned",
                    paths.anyMatch(path -> path.getFileName().toString().contains(".part")
                        || path.getFileName().toString().contains("unpack-"))
                );
            }
        }

        server.stop(0);
        try (KnifeAssetStore offline =
                 new KnifeAssetStore(root, address, keys.getPublic().getEncoded(), catalog)) {
            assertEquals(
                "Verified cache works offline",
                ready,
                offline.request(KnifeType.SilenceFD).get(10, TimeUnit.SECONDS)
            );
        }

        Files.writeString(ready.resolve(ASSET), "corrupt");
        AtomicInteger repairs = new AtomicInteger();
        HttpServer repairServer = server(archive, catalog, repairs, new AtomicInteger(), false);
        URI repairAddress = URI.create("http://127.0.0.1:" + repairServer.getAddress().getPort() + "/");
        try (KnifeAssetStore repair =
                 new KnifeAssetStore(root, repairAddress, keys.getPublic().getEncoded(), catalog)) {
            Path repaired = repair.request(KnifeType.SilenceFD).get(10, TimeUnit.SECONDS);
            assertTrue("Damaged cache is downloaded and replaced", repairs.get() == 1 && Files.size(
                repaired.resolve(ASSET)) == DATA.length);
        } finally {
            repairServer.stop(0);
        }
    }

    private void reject(Path root, String entry, boolean badArchive, boolean badEntry) throws Exception {
        byte[] archive = archive(entry);
        KeyPair keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] catalog = catalog(keys, archive, entry, badArchive, badEntry);
        HttpServer server = server(archive, catalog, new AtomicInteger(), new AtomicInteger(), false);
        try (KnifeAssetStore store =
                 new KnifeAssetStore(root, URI.create(
                     "http://127.0.0.1:" + server.getAddress().getPort() + "/"),
                     keys.getPublic().getEncoded(), catalog)) {
            try {
                store.request(KnifeType.SilenceFD).get(10, TimeUnit.SECONDS);
                fail("Invalid archive was accepted: " + entry);
            } catch (java.util.concurrent.ExecutionException expected) {
                // The verification failure is expected.
            }
            try (var paths = Files.walk(root)) {
                assertFalse(
                    "Rejected data is never activated",
                    paths.anyMatch(path -> path.getFileName().toString().equals(".ready"))
                );
            }
            assertFalse("Archive cannot escape its staging directory", Files.exists(root.resolve("escape.json")));
        } finally {
            server.stop(0);
        }
    }

    private void signatureFailure(Path root) throws Exception {
        KeyPair keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair wrong = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        try (KnifeAssetStore ignored = new KnifeAssetStore(
            root,
            URI.create("http://127.0.0.1:9/"),
            wrong.getPublic().getEncoded(),
            catalog(keys, archive(ASSET), ASSET, false, false)
        )) {
            fail("Wrong signing key was accepted");
        } catch (java.io.IOException expected) {
            // A catalog signed by any other key must be rejected.
        }
    }

    private HttpServer server(
        byte[] archive,
        byte[] catalog,
        AtomicInteger requests,
        AtomicInteger ranges,
        boolean interruptFirst
    ) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/catalog.json", exchange -> {
            exchange.sendResponseHeaders(200, catalog.length);
            exchange.getResponseBody().write(catalog);
            exchange.close();
        });
        server.createContext("/packs/w13-fixture.zip", exchange -> {
            int request = requests.incrementAndGet();
            String range = exchange.getRequestHeaders().getFirst("Range");
            int offset = range == null ? 0 : Integer.parseInt(range.replace("bytes=", "").replace("-", ""));
            if (offset > 0) {
                ranges.incrementAndGet();
                exchange.getResponseHeaders().set(
                    "Content-Range",
                    "bytes " + offset + "-" + (archive.length - 1) + "/" + archive.length
                );
            }
            exchange.sendResponseHeaders(offset > 0 ? 206 : 200, archive.length - offset);
            try {
                int length = interruptFirst && request == 1
                    ? Math.min(64, archive.length / 2)
                    : archive.length - offset;
                exchange.getResponseBody().write(archive, offset, length);
                exchange.getResponseBody().flush();
            } finally {
                exchange.close();
            }
        });
        server.start();
        servers.add(server);
        return server;
    }

    private static byte[] archive(String entry) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(DATA);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static byte[] catalog(
        KeyPair keys,
        byte[] archive,
        String entry,
        boolean wrongArchive,
        boolean wrongEntry
    ) throws Exception {
        JsonObject file = new JsonObject();
        file.addProperty("bytes", DATA.length);
        file.addProperty("sha256", wrongEntry ? "0".repeat(64) : sha(DATA));
        JsonObject files = new JsonObject();
        files.add(entry, file);
        JsonObject knife = new JsonObject();
        knife.addProperty("url", "packs/w13-fixture.zip");
        knife.addProperty("sha256", wrongArchive ? "0".repeat(64) : sha(archive));
        knife.addProperty("bytes", archive.length);
        knife.add("files", files);
        JsonObject weapons = new JsonObject();
        weapons.add("w13", knife);
        JsonObject payload = new JsonObject();
        payload.addProperty("schema", 1);
        payload.add("weapons", weapons);
        byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(keys.getPrivate());
        signer.update(bytes);
        JsonObject envelope = new JsonObject();
        envelope.addProperty("payload", Base64.getEncoder().encodeToString(bytes));
        envelope.addProperty("signature", Base64.getEncoder().encodeToString(signer.sign()));
        return envelope.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void deleteTree(Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (var paths = Files.walk(path)) {
            for (Path file : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }
}

package com.github.epsilon.modules.impl.render.deltaforce

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.*
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.time.Duration
import java.util.*
import java.util.concurrent.*
import java.util.zip.ZipInputStream

class KnifeAssetStore(
    root: Path,
    base: URI,
    encodedKey: ByteArray = loadBundled("public-key.der"),
    embeddedCatalog: ByteArray? = null,
) : AutoCloseable {

    private data class CatalogEntry(
        val url: String,
        val digest: String,
        val size: Long,
        val files: Map<String, FileDigest>,
        val destination: Path,
    )

    private data class FileDigest(
        val bytes: Long,
        val sha256: String,
    )

    private val root: Path = root.toAbsolutePath().normalize()
    private val base: URI = URI.create(base.toString().trimEnd('/') + "/")
    private val publicKey: PublicKey
    private val catalogLock = Any()

    private val worker: ExecutorService = Executors.newFixedThreadPool(2) { task ->
        Thread(task, "Epsilon-Knife-Assets").apply { isDaemon = true }
    }

    private val jobs = ConcurrentHashMap<String, CompletableFuture<Path>>()
    private val transfers = ConcurrentHashMap<String, Path>()
    private val transferSizes = ConcurrentHashMap<String, Long>()

    @Volatile
    private var catalog: JsonObject? = null

    @Volatile
    private var refreshed = false

    init {
        Files.createDirectories(this.root)
        try {
            publicKey = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(encodedKey))
            if (embeddedCatalog != null) {
                catalog = verifyCatalog(embeddedCatalog)
            }
        } catch (error: Exception) {
            throw IOException("Invalid knife trust data", error)
        }

        val savedCatalog = this.root.resolve("catalog.json")
        if (Files.isRegularFile(savedCatalog)) {
            try {
                catalog = verifyCatalog(readBounded(savedCatalog, MAX_CATALOG_BYTES))
            } catch (_: Exception) {
                // 损坏的本地目录缓存直接忽略，后续从远端重新拉取并验签。
            }
        }
    }

    fun request(type: KnifeType): CompletableFuture<Path> =
        jobs.computeIfAbsent(type.id) { id ->
            CompletableFuture.supplyAsync({
                try {
                    refreshCatalog()
                    ensureAssetPack(id)
                } catch (error: Exception) {
                    throw CompletionException(error)
                } finally {
                    transfers.remove(id)
                }
            }, worker)
        }

    fun retry(type: KnifeType) {
        val existing = jobs[type.id] ?: return
        if (existing.isCompletedExceptionally || existing.isCancelled) {
            jobs.remove(type.id, existing)
        }
    }

    fun cached(type: KnifeType): Path? = runCatching {
        val entry = resolveEntry(type.id)
        if (isCacheValid(entry, type.id)) entry.destination else null
    }.getOrNull()

    fun progress(type: KnifeType): Int {
        val job = jobs[type.id]
        if (job != null && job.isDone && !job.isCompletedExceptionally && !job.isCancelled) {
            return 100
        }
        val transfer = transfers[type.id] ?: return 0
        val expectedSize = transferSizes[type.id] ?: 0L
        if (expectedSize <= 0L) return 0
        return runCatching {
            minOf(99L, Files.size(transfer) * 100L / expectedSize).toInt()
        }.getOrDefault(0)
    }

    fun cancelActiveDownloads() {
        val iterator = jobs.entries.iterator()
        while (iterator.hasNext()) {
            val (id, job) = iterator.next()
            if (!job.isDone) {
                job.cancel(true)
            }
            iterator.remove()
            transfers.remove(id)
            transferSizes.remove(id)
        }
    }

    override fun close() {
        cancelActiveDownloads()
        worker.shutdownNow()
    }

    private fun refreshCatalog() {
        synchronized(catalogLock) {
            if (refreshed) return
            try {
                val connection = openConnection(base.resolve("catalog.json"), 0L)
                try {
                    if (connection.responseCode == 200) {
                        val bytes = connection.inputStream.use { it.readNBytes(MAX_CATALOG_BYTES + 1) }
                        val verified = verifyCatalog(bytes)
                        val temp = Files.createTempFile(root, "catalog-", ".tmp")
                        try {
                            Files.write(temp, bytes)
                            moveReplacing(temp, root.resolve("catalog.json"))
                        } finally {
                            Files.deleteIfExists(temp)
                        }
                        catalog = verified
                        refreshed = true
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (_: Exception) {
                // 离线环境下继续使用本地已通过验签的目录缓存。
            }
            if (catalog != null) {
                refreshed = true
            }
        }
    }

    private fun verifyCatalog(bytes: ByteArray): JsonObject {
        if (bytes.size > MAX_CATALOG_BYTES) {
            throw IOException("Knife catalog too large")
        }
        val envelope = JsonParser.parseString(String(bytes, StandardCharsets.UTF_8)).asJsonObject
        val payload = Base64.getDecoder().decode(envelope.get("payload").asString)
        val signature = Base64.getDecoder().decode(envelope.get("signature").asString)
        val verifier = Signature.getInstance("Ed25519")
        verifier.initVerify(publicKey)
        verifier.update(payload)
        if (!verifier.verify(signature)) {
            throw IOException("Knife catalog signature mismatch")
        }
        val verified = JsonParser.parseString(String(payload, StandardCharsets.UTF_8)).asJsonObject
        if (verified.get("schema").asInt != 1 || !verified.has("weapons")) {
            throw IOException("Unsupported knife catalog")
        }
        return verified
    }

    private fun ensureAssetPack(id: String): Path {
        val entry = resolveEntry(id)
        if (isCacheValid(entry, id)) {
            return entry.destination
        }

        val archive = Files.createTempFile(root, "$id-", ".zip.part")
        val staging = Files.createTempDirectory(root, "$id-unpack-")
        try {
            transfers[id] = archive
            transferSizes[id] = entry.size
            if (!ARCHIVE_URL_REGEX.matches(entry.url)) {
                throw IOException("Invalid archive URL")
            }
            downloadArchive(base.resolve(entry.url), archive, entry.size)
            if (Files.size(archive) != entry.size || sha256(archive) != entry.digest) {
                throw IOException("Knife archive checksum mismatch")
            }
            unpackArchive(archive, staging, entry.files, id)
            Files.writeString(staging.resolve(READY_MARKER), entry.digest, StandardCharsets.US_ASCII)
            if (Files.exists(entry.destination)) {
                deleteTree(entry.destination)
            }
            moveReplacing(staging, entry.destination)
            return entry.destination
        } finally {
            Files.deleteIfExists(archive)
            deleteTree(staging)
        }
    }

    private fun resolveEntry(id: String): CatalogEntry {
        val currentCatalog = catalog ?: throw IOException("Knife catalog unavailable")
        val weapons = currentCatalog.getAsJsonObject("weapons")
        if (!weapons.has(id)) {
            throw IOException("Knife is not published: $id")
        }
        val item = weapons.getAsJsonObject(id)
        val digest = item.get("sha256").asString
        if (!DIGEST_REGEX.matches(digest)) {
            throw IOException("Invalid archive digest")
        }
        val size = item.get("bytes").asLong
        if (size !in 1L..MAX_ARCHIVE_BYTES) {
            throw IOException("Invalid archive size")
        }
        val filesObj = item.getAsJsonObject("files")
        if (filesObj == null || filesObj.size() > MAX_ARCHIVE_ENTRIES) {
            throw IOException("Invalid archive inventory")
        }
        val files = LinkedHashMap<String, FileDigest>(filesObj.size())
        for ([name, element] in filesObj.entrySet()) {
            val info = element.asJsonObject
            files[name] = FileDigest(info.get("bytes").asLong, info.get("sha256").asString)
        }
        val destination = root.resolve("$id-${digest.substring(0, 16)}")
        return CatalogEntry(
            url = item.get("url").asString,
            digest = digest,
            size = size,
            files = files,
            destination = destination,
        )
    }

    private fun isCacheValid(entry: CatalogEntry, id: String): Boolean {
        if (!Files.isRegularFile(entry.destination.resolve(READY_MARKER))) {
            return false
        }
        return runCatching {
            entry.files.all { [name, expected] ->
                val file = resolveAssetPath(entry.destination, name, id)
                Files.isRegularFile(file) &&
                        Files.size(file) == expected.bytes &&
                        sha256(file) == expected.sha256
            }
        }.getOrDefault(false)
    }

    companion object {
        val DEFAULT_BASE_URL: String
            get() = System.getProperty("epsilon.knife.url", "http://64.90.17.247:18080")

        private const val READY_MARKER = ".ready"
        private const val ASSET_PREFIX = "assets/blockdelta/"
        private const val MAX_ARCHIVE_BYTES = 256L shl 20
        private const val MAX_EXPANDED_BYTES = 384L shl 20
        private const val MAX_SINGLE_ASSET_BYTES = 64L shl 20
        private const val MAX_CATALOG_BYTES = 512 shl 10
        private const val MAX_ARCHIVE_ENTRIES = 1024
        private const val IO_BUFFER_BYTES = 64 shl 10
        private const val DOWNLOAD_ATTEMPTS = 3
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 20_000
        private val DOWNLOAD_TIMEOUT_NANOS = Duration.ofMinutes(10).toNanos()

        private val ARCHIVE_URL_REGEX = Regex("packs/[a-z0-9_-]+\\.zip")
        private val DIGEST_REGEX = Regex("[a-f0-9]{64}")
        private val SAFE_PATH_REGEX = Regex("[a-zA-Z0-9_./-]+")
        private val ALLOWED_EXTENSION_REGEX = Regex(".*\\.(bin|lod|json|png|ogg)$")

        fun defaultEndpointUri(): URI =
            URI.create("${DEFAULT_BASE_URL.trimEnd('/')}/api/v1/knife-assets/")

        fun sha256(path: Path): String {
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path).use { input ->
                val buffer = ByteArray(IO_BUFFER_BYTES)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    digest.update(buffer, 0, count)
                }
            }
            return HexFormat.of().formatHex(digest.digest())
        }

        private fun loadBundled(name: String): ByteArray {
            val stream = KnifeAssetStore::class.java.getResourceAsStream("/assets/epsilon/knife-assets/$name")
                ?: throw IOException("Missing knife catalog: $name")
            return stream.use { it.readAllBytes() }
        }

        private fun openConnection(uri: URI, offset: Long): HttpURLConnection {
            val scheme = uri.scheme
            if (scheme != "http" && scheme != "https") {
                throw IOException("Unsupported resource URL")
            }
            return (uri.toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "Epsilon-Knife-Assets/1")
                if (offset > 0L) {
                    setRequestProperty("Range", "bytes=$offset-")
                }
            }
        }

        private fun downloadArchive(uri: URI, destination: Path, expectedBytes: Long) {
            var lastFailure: IOException? = null
            val deadline = System.nanoTime() + DOWNLOAD_TIMEOUT_NANOS

            for (attempt in 0 until DOWNLOAD_ATTEMPTS) {
                val offset = Files.size(destination)
                if (offset == expectedBytes) return
                val connection = openConnection(uri, offset)
                try {
                    val status = connection.responseCode
                    val append = status == 206 && offset > 0L
                    if (status != 200 && !append) {
                        throw IOException("Knife download HTTP $status")
                    }
                    val contentRange = connection.getHeaderField("Content-Range")
                    if (append && (contentRange == null || !contentRange.startsWith("bytes $offset-"))) {
                        throw IOException("Invalid partial response")
                    }

                    var received = if (append) offset else 0L
                    val writeMode = if (append) StandardOpenOption.APPEND else StandardOpenOption.TRUNCATE_EXISTING
                    connection.inputStream.use { input ->
                        Files.newOutputStream(destination, StandardOpenOption.WRITE, writeMode).use { output ->
                            val buffer = ByteArray(IO_BUFFER_BYTES)
                            while (true) {
                                val count = input.read(buffer)
                                if (count == -1) break
                                if (Thread.currentThread().isInterrupted || System.nanoTime() > deadline) {
                                    throw IOException("Knife download interrupted or timed out")
                                }
                                received += count
                                if (received > expectedBytes) {
                                    throw IOException("Knife download exceeds declared size")
                                }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    if (received != expectedBytes) {
                        throw IOException("Incomplete knife download")
                    }
                    return
                } catch (error: IOException) {
                    lastFailure = error
                    if (Thread.currentThread().isInterrupted || System.nanoTime() > deadline) {
                        break
                    }
                } finally {
                    connection.disconnect()
                }
            }
            throw lastFailure ?: IOException("Knife download failed")
        }

        private fun unpackArchive(
            archive: Path,
            directory: Path,
            inventory: Map<String, FileDigest>,
            id: String,
        ) {
            val seen = HashSet<String>(inventory.size)
            var expanded = 0L
            val buffer = ByteArray(IO_BUFFER_BYTES)

            ZipInputStream(Files.newInputStream(archive)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name
                    val target = resolveAssetPath(directory, name, id)
                    val expected = inventory[name]
                    if (!seen.add(name) || expected == null || seen.size > MAX_ARCHIVE_ENTRIES) {
                        throw IOException("Unexpected archive entry")
                    }
                    if (expected.bytes < 0L || expected.bytes > MAX_SINGLE_ASSET_BYTES) {
                        throw IOException("Asset too large")
                    }

                    Files.createDirectories(target.parent)
                    val digest = MessageDigest.getInstance("SHA-256")
                    var written = 0L
                    Files.newOutputStream(target).use { output ->
                        while (true) {
                            val count = zip.read(buffer)
                            if (count == -1) break
                            if (Thread.currentThread().isInterrupted) {
                                throw IOException("Knife unpack interrupted")
                            }
                            written += count
                            expanded += count
                            if (written > expected.bytes || expanded > MAX_EXPANDED_BYTES) {
                                throw IOException("Archive size limit exceeded")
                            }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                    if (written != expected.bytes || HexFormat.of().formatHex(digest.digest()) != expected.sha256) {
                        throw IOException("Asset checksum mismatch: $name")
                    }
                }
            }
            if (seen.size != inventory.size) {
                throw IOException("Archive inventory incomplete")
            }
        }

        private fun resolveAssetPath(directory: Path, name: String, id: String): Path {
            val allowed = name.startsWith("${ASSET_PREFIX}weapon/$id/") ||
                    name.startsWith("${ASSET_PREFIX}textures/weapon/$id/") ||
                    name.startsWith("${ASSET_PREFIX}sounds/weapon/$id/") ||
                    name == "${ASSET_PREFIX}textures/item/$id.png"
            if (!allowed ||
                '\\' in name ||
                ".." in name ||
                !SAFE_PATH_REGEX.matches(name) ||
                !ALLOWED_EXTENSION_REGEX.matches(name)
            ) {
                throw IOException("Invalid asset path: $name")
            }
            val resolved = directory.resolve(name).normalize()
            if (!resolved.startsWith(directory)) {
                throw IOException("Asset escapes cache")
            }
            return resolved
        }

        private fun readBounded(path: Path, limit: Int): ByteArray {
            if (Files.size(path) > limit) {
                throw IOException("File too large")
            }
            return Files.readAllBytes(path)
        }

        private fun moveReplacing(source: Path, target: Path) {
            try {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
            }
        }

        private fun deleteTree(path: Path) {
            if (!Files.exists(path)) return
            Files.walk(path).use { stream ->
                for (entry in stream.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(entry)
                }
            }
        }
    }
}

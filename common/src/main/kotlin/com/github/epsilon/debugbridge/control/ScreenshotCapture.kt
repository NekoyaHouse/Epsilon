package com.github.epsilon.debugbridge.control

import com.github.epsilon.debugbridge.DebugBridgeConfig
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Screenshot
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 基于 Minecraft 26.4.1 `Screenshot.takeScreenshot` 的异步安全截图采集器。
 */
object ScreenshotCapture {

    private val FILE_TIME_FMT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS").withZone(ZoneId.systemDefault())

    data class CaptureResult(
        val pngBytes: ByteArray,
        val width: Int,
        val height: Int,
        val originalWidth: Int,
        val originalHeight: Int,
        val savedPath: Path?,
        val timestampMs: Long,
    )

    /**
     * 捕获当前主帧缓冲的 PNG 截图，可选缩放或落盘保存。
     */
    fun capture(
        scale: Double = 1.0,
        maxWidth: Int = 0,
        maxHeight: Int = 0,
        saveToDisk: Boolean = false,
        savePath: String? = null,
        timeoutMs: Long = 10_000L,
    ): CaptureResult {
        val clampedScale = scale.coerceIn(0.1, 1.0)
        val future = CompletableFuture<NativeImage>()
        val timestampMs = System.currentTimeMillis()

        MainThreadBridge.runAsync {
            try {
                val target = mc.gameRenderer.mainRenderTarget()
                Screenshot.takeScreenshot(target, 1) { nativeImage ->
                    future.complete(nativeImage)
                }
            } catch (t: Throwable) {
                future.completeExceptionally(t)
            }
        }

        val nativeImage = try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw IllegalStateException("Timed out waiting for GPU screenshot readback (${timeoutMs}ms)", e)
        } catch (e: ExecutionException) {
            throw (e.cause ?: e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while waiting for screenshot", e)
        }

        nativeImage.use { image ->
            val origW = image.width
            val origH = image.height

            val (targetW, targetH) = computeTargetSize(origW, origH, clampedScale, maxWidth, maxHeight)
            val pngBytes = if (targetW == origW && targetH == origH) {
                encodeNativeImagePng(image)
            } else {
                encodeResizedPng(image, targetW, targetH)
            }

            val resolvedSavePath = if (saveToDisk || !savePath.isNullOrBlank()) {
                val destination = resolveSavePath(savePath, timestampMs)
                Files.createDirectories(destination.parent)
                Files.write(destination, pngBytes)
                destination
            } else {
                null
            }

            return CaptureResult(
                pngBytes = pngBytes,
                width = targetW,
                height = targetH,
                originalWidth = origW,
                originalHeight = origH,
                savedPath = resolvedSavePath,
                timestampMs = timestampMs,
            )
        }
    }

    private fun computeTargetSize(
        origW: Int,
        origH: Int,
        scale: Double,
        maxWidth: Int,
        maxHeight: Int,
    ): Pair<Int, Int> {
        var factor = scale
        if (maxWidth > 0 && origW * factor > maxWidth) {
            factor = min(factor, maxWidth.toDouble() / origW.toDouble())
        }
        if (maxHeight > 0 && origH * factor > maxHeight) {
            factor = min(factor, maxHeight.toDouble() / origH.toDouble())
        }
        val targetW = max(1, (origW * factor).roundToInt())
        val targetH = max(1, (origH * factor).roundToInt())
        return targetW to targetH
    }

    private fun encodeNativeImagePng(image: NativeImage): ByteArray {
        val tempFile = Files.createTempFile("epsilon-mcp-shot-", ".png")
        try {
            image.writeToFile(tempFile)
            return Files.readAllBytes(tempFile)
        } finally {
            try {
                Files.deleteIfExists(tempFile)
            } catch (_: Exception) {
            }
        }
    }

    private fun encodeResizedPng(image: NativeImage, targetW: Int, targetH: Int): ByteArray {
        val origW = image.width
        val origH = image.height
        val pixels = image.getPixels()

        val source = BufferedImage(origW, origH, BufferedImage.TYPE_INT_ARGB)
        source.setRGB(0, 0, origW, origH, pixels, 0, origW)

        val resized = BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB)
        val g2d = resized.createGraphics()
        try {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g2d.drawImage(source, 0, 0, targetW, targetH, null)
        } finally {
            g2d.dispose()
        }

        val baos = ByteArrayOutputStream(max(4096, targetW * targetH / 2))
        ImageIO.write(resized, "png", baos)
        return baos.toByteArray()
    }

    private fun resolveSavePath(rawPath: String?, timestampMs: Long): Path {
        val trimmed = rawPath?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            val fileName = "screenshot_${FILE_TIME_FMT.format(Instant.ofEpochMilli(timestampMs))}.png"
            return DebugBridgeConfig.defaultScreenshotsDir.resolve(fileName).toAbsolutePath().normalize()
        }
        var path = Paths.get(trimmed)
        if (!path.isAbsolute) {
            path = DebugBridgeConfig.defaultScreenshotsDir.resolve(path)
        }
        if (!path.fileName.toString().lowercase().endsWith(".png")) {
            path = path.resolveSibling("${path.fileName}.png")
        }
        return path.toAbsolutePath().normalize()
    }

}

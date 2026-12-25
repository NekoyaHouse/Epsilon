package com.github.epsilon.elements.impl.island.instance.impl

import com.github.epsilon.elements.impl.island.IslandPalette
import com.github.epsilon.elements.impl.island.instance.LandInstance
import com.github.epsilon.elements.impl.island.pattern.LCPattern
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.graphics.LuminTexture
import com.github.epsilon.graphics.render2d.TextMetrics
import com.github.epsilon.graphics.text.IconMapping
import com.github.epsilon.graphics.text.StaticFontLoader
import com.github.epsilon.graphics.text.ttf.TtfFontLoader
import com.github.epsilon.gui.lib.*
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.media.MediaArtwork
import com.github.epsilon.kernel.media.MediaSessionSnapshot
import com.github.epsilon.modules.impl.ClientSetting
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.textures.FilterMode
import com.mojang.renderpearl.api.textures.GpuTexture
import com.mojang.renderpearl.api.textures.GpuTextureView
import java.awt.Color
import java.util.function.Supplier
import kotlin.math.sin

class MusicInstance(
    private val snapshotSupplier: Supplier<MediaSessionSnapshot?>,
    private val textRendererSupplier: Supplier<TextMetrics>,
    pattern: LCPattern,
) : LandInstance(pattern, 1) {
    private var frame: MediaSessionSnapshot? = null
    private var uploadedArtwork: MediaArtwork? = null
    private var coverTexture: LuminTexture? = null
    private var marqueeTrack = ""
    private var marqueeStartedAtNs = System.nanoTime()

    private fun retire(texture: LuminTexture?) {
        if (texture == null) return
        mc.execute { RenderSystem.queueFencedTask { texture.close() } }
    }

    override fun onRemoved() {
        retire(coverTexture)
        coverTexture = null
        uploadedArtwork = null
        frame = null
    }

    private fun syncCover(artwork: MediaArtwork?) {
        if (uploadedArtwork === artwork) return
        RenderSystem.assertOnRenderThread()
        retire(coverTexture)
        coverTexture = null
        uploadedArtwork = artwork
        if (artwork == null) return
        NativeImage(MediaArtwork.SIZE, MediaArtwork.SIZE, false).use { image ->
            image.pixelBytes.put(artwork.pixels()).rewind()
            val device = RenderSystem.getDevice()
            val texture = device.createTexture(
                "epsilon/island_music_cover",
                GpuTexture.USAGE_COPY_DST or GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM,
                image.width,
                image.height,
                1,
                1
            )
            var view: GpuTextureView? = null
            try {
                image.writeToGpuTexture(device.createCommandEncoder(), texture)
                view = device.createTextureView(texture)
                coverTexture = LuminTexture(
                    texture, view,
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR), true, false,
                )
            } catch (_: Exception) {
                view?.close()
                texture.close()
            }
        }
    }

    override fun update() {
        frame = snapshotSupplier.get()?.takeIf { it.playing() }
        val data = frame ?: return
        val track = data.source() + "\u0000" + data.title() + "\u0000" + data.artist()
        if (track != marqueeTrack) {
            marqueeTrack = track
            marqueeStartedAtNs = System.nanoTime()
        }

        val renderer = textRendererSupplier.get()
        val boldFont = resolveBoldFont()
        val artist = data.artist().ifBlank { sourceName(data.source()) }
        val desiredContent = maxOf(
            renderer.getWidth(data.title(), TITLE_SCALE, boldFont) + WAVE_WIDTH + TITLE_STATUS_GAP,
            iconRowWidth(IconMapping.ARTIST, artist, ARTIST_SCALE, renderer),
            iconRowWidth(IconMapping.AUDIO_FILE, sourceName(data.source()), META_SCALE, renderer)
        )
        val screenMaxWidth = maxOf(MIN_WIDTH, LuminRenderSystem.getScaledWidthInt() - 50f)
        targetWidth = (PADDING + COVER_SIZE + COVER_GAP + desiredContent + PADDING_RIGHT)
            .coerceIn(MIN_WIDTH, minOf(MAX_WIDTH, screenMaxWidth))
        targetHeight = PADDING * 2f + COVER_SIZE
        targetRadius = CONTAINER_RADIUS
    }

    override fun draw(scope: UiScope, width: Float, height: Float) {
        val data = frame ?: return
        if (width < 100f || height < 28f) return
        syncCover(data.artwork())

        val coverY = (height - COVER_SIZE) * 0.5f
        drawCover(scope, coverY)

        val renderer = textRendererSupplier.get()
        val boldFont = resolveBoldFont()
        val textX = PADDING + COVER_SIZE + COVER_GAP
        val contentRight = width - PADDING_RIGHT
        val titleViewport = maxOf(1f, contentRight - WAVE_WIDTH - TITLE_STATUS_GAP - textX)
        val titleHeight = renderer.getHeight(TITLE_SCALE, boldFont)
        val artistHeight = renderer.getHeight(ARTIST_SCALE)
        val metaHeight = renderer.getHeight(META_SCALE)

        val titleY = coverY + 0.5f
        val metaY = coverY + COVER_SIZE - metaHeight - 0.5f
        val artistY = (titleY + titleHeight + metaY) * 0.5f - artistHeight * 0.5f

        drawMarqueeText(
            scope,
            renderer,
            data.title(),
            textX,
            titleY,
            titleViewport,
            TITLE_SCALE,
            IslandPalette.TEXT_PRIMARY,
            boldFont
        )
        drawPlaybackWave(scope, contentRight - WAVE_WIDTH, titleY + (titleHeight - WAVE_HEIGHT) * 0.5f)

        drawIconText(
            scope, renderer, IconMapping.ARTIST, data.artist().ifBlank { sourceName(data.source()) },
            textX, artistY, maxOf(1f, contentRight - textX), ARTIST_SCALE, IslandPalette.TEXT_SECONDARY, marquee = true
        )
        drawIconText(
            scope, renderer, IconMapping.AUDIO_FILE, sourceName(data.source()),
            textX, metaY, maxOf(1f, contentRight - textX), META_SCALE, IslandPalette.TEXT_MUTED
        )
    }

    private fun drawCover(scope: UiScope, coverY: Float) {
        val cover = coverTexture
        if (cover != null) {
            scope.RoundedTexture(
                cover,
                PADDING,
                coverY,
                COVER_SIZE,
                COVER_SIZE,
                COVER_RADIUS,
                0f,
                0f,
                1f,
                1f,
                fade(Color.WHITE)
            )
        } else {
            scope.RoundRectHorizontalGradient(
                PADDING,
                coverY,
                COVER_SIZE,
                COVER_SIZE,
                COVER_RADIUS,
                fade(Color(68, 58, 96)),
                fade(Color(48, 72, 108))
            )
            val renderer = textRendererSupplier.get()
            val iconFontSize = 16.0f
            val iconWidth = renderer.getWidth(IconMapping.ALBUM, iconFontSize, StaticFontLoader.ICONS)
            val iconHeight = renderer.getHeight(iconFontSize, StaticFontLoader.ICONS)
            scope.Text(
                IconMapping.ALBUM,
                PADDING + (COVER_SIZE - iconWidth) * 0.5f,
                coverY + (COVER_SIZE - iconHeight) * 0.5f,
                iconFontSize,
                fade(IslandPalette.TEXT_PRIMARY),
                StaticFontLoader.ICONS
            )
        }
        scope.Outline(PADDING, coverY, COVER_SIZE, COVER_SIZE, COVER_RADIUS, 0.75f, fade(IslandPalette.OUTLINE))
    }

    private fun drawMarqueeText(
        scope: UiScope,
        renderer: TextMetrics,
        text: String,
        x: Float,
        y: Float,
        viewportWidth: Float,
        scale: Float,
        color: Color,
        font: TtfFontLoader = StaticFontLoader.defaultFont(),
    ) {
        val textWidth = renderer.getWidth(text, scale, font)
        if (textWidth <= viewportWidth) {
            scope.Text(text, x, y, scale, fade(color), font)
            return
        }
        val seconds = (System.nanoTime() - marqueeStartedAtNs).coerceAtLeast(0L) / 1_000_000_000.0
        val cycle = textWidth + MARQUEE_GAP
        val offset = -((seconds - MARQUEE_START_HOLD_SECONDS).coerceAtLeast(0.0) * MARQUEE_SPEED % cycle).toFloat()
        scope.Clip(x, y - 1f, viewportWidth, renderer.getHeight(scale, font) + 2f) {
            Text(text, x + offset, y, scale, fade(color), font)
            Text(text, x + offset + cycle, y, scale, fade(color), font)
        }
    }

    private fun iconRowWidth(icon: String, text: String, scale: Float, renderer: TextMetrics): Float =
        renderer.getWidth(icon, ICON_SCALE, StaticFontLoader.ICONS) + ICON_GAP + renderer.getWidth(text, scale)

    private fun drawIconText(
        scope: UiScope,
        renderer: TextMetrics,
        icon: String,
        text: String,
        x: Float,
        y: Float,
        viewportWidth: Float,
        scale: Float,
        color: Color,
        marquee: Boolean = false
    ) {
        val iconWidth = renderer.getWidth(icon, ICON_SCALE, StaticFontLoader.ICONS)
        val iconY = y + (renderer.getHeight(scale) - renderer.getHeight(ICON_SCALE, StaticFontLoader.ICONS)) * 0.5f
        scope.Text(icon, x, iconY, ICON_SCALE, fade(IslandPalette.ACCENT), StaticFontLoader.ICONS)
        val textX = x + iconWidth + ICON_GAP
        val textViewport = maxOf(1f, viewportWidth - iconWidth - ICON_GAP)
        if (marquee) {
            drawMarqueeText(scope, renderer, text, textX, y, textViewport, scale, color)
        } else {
            scope.Clip(textX, y - 1f, textViewport, renderer.getHeight(scale) + 2f) {
                Text(text, textX, y, scale, fade(color))
            }
        }
    }

    private fun drawPlaybackWave(scope: UiScope, x: Float, y: Float) {
        val barWidth = 2f
        val gap = (WAVE_WIDTH - 4f * barWidth) / 3f
        val time = (System.nanoTime() % 60_000_000_000L) / 1_000_000_000.0
        repeat(4) { index ->
            val amplitude = 0.28f + 0.72f * ((sin(time * 4.8 + index * 1.7) + 1.0) * 0.5).toFloat()
            val barHeight = maxOf(2f, WAVE_HEIGHT * amplitude)
            scope.RoundRect(
                x + index * (barWidth + gap),
                y + (WAVE_HEIGHT - barHeight) * 0.5f,
                barWidth,
                barHeight,
                barWidth * 0.5f,
                fade(if (index < 2) IslandPalette.ACCENT else IslandPalette.ACCENT_ALT)
            )
        }
    }

    private fun resolveBoldFont(): TtfFontLoader {
        return if (ClientSetting.font == ClientSetting.FontMode.Default) {
            StaticFontLoader.DEFAULT_BOLD
        } else {
            StaticFontLoader.defaultFont()
        }
    }

    private fun sourceName(source: String): String =
        source.substringAfterLast('!').replace(Regex("\\.exe$", RegexOption.IGNORE_CASE), "")

    private companion object {
        const val PADDING = 8f
        const val PADDING_RIGHT = 11f
        const val COVER_SIZE = 40f
        const val COVER_RADIUS = 8f
        const val CONTAINER_RADIUS = PADDING + COVER_RADIUS
        const val COVER_GAP = 9f
        const val MIN_WIDTH = 216f
        const val MAX_WIDTH = 286f
        const val TITLE_SCALE = 10.0f
        const val ARTIST_SCALE = 8.4f
        const val META_SCALE = 7.6f
        const val ICON_SCALE = 9.0f
        const val ICON_GAP = 3.5f
        const val WAVE_WIDTH = 16f
        const val WAVE_HEIGHT = 9f
        const val TITLE_STATUS_GAP = 8f
        const val MARQUEE_SPEED = 22f
        const val MARQUEE_START_HOLD_SECONDS = 1.25
        const val MARQUEE_GAP = 28f
    }
}

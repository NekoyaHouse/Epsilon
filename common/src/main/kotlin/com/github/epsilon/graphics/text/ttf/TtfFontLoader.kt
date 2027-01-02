package com.github.epsilon.graphics.text.ttf

import com.github.epsilon.Constants
import com.github.epsilon.graphics.text.GlyphDescriptor
import com.github.epsilon.graphics.text.GlyphEntry
import net.minecraft.resources.Identifier
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

class TtfFontLoader internal constructor(ttfFile: Identifier, atlasEmSize: Float = ATLAS_EM_SIZE) {

    val fontFile: TtfFontFile = TtfFontFile(ttfFile, atlasEmSize, MsdfGlyphGenerator.MSDF_PADDING)

    // ASCII 是 GUI/HUD 文本的主路径，用数组避免装箱和 HashMap 查找。
    private val asciiGlyphMap = arrayOfNulls<GlyphEntry>(ASCII_LIMIT)
    private val asciiAdvanceMap = FloatArray(ASCII_LIMIT) { Float.NaN }
    private val pendingAscii = BooleanArray(ASCII_LIMIT)
    private val glyphMap = HashMap<Int, GlyphEntry>()
    private val advanceMap = HashMap<Int, Float>()
    private val pendingOther = HashSet<Int>()

    // 后台线程完成字形生成后直接入队；readyLock 仅保护队列与 destroyed 标记的竞态，消除每帧全量轮询。
    private val readyLock = Any()
    private val readyQueue = ArrayDeque<ReadyGlyph>()

    @Volatile
    private var hasReadyGlyphs = false

    @Volatile
    private var destroyed = false

    private val atlases = ArrayList<TtfGlyphAtlas>()
    private var currentAtlas: TtfGlyphAtlas? = null

    // 缺字占位字形在初始化时同步生成，像素保留到渲染线程上传；之后所有缺字共用同一个 atlas 单元。
    private var fallbackGlyph: TtfGlyph.Rasterized? = fontFile.generateFallbackGlyph()
    private var fallbackAtlas: TtfGlyphAtlas? = null
    private var fallbackUv: TtfGlyphAtlas.GlyphUV? = null
    private var fallbackWidth = 0
    private var fallbackHeight = 0
    private var fallbackYOffset = 0

    // glyphRevision 驱动未完成布局重建，atlasRevision 驱动已释放 atlas 的缓存失效。
    internal var glyphRevision: Long = 0L
        private set
    internal var atlasRevision: Long = 0L
        private set

    constructor(ttfFile: Identifier) : this(ttfFile, ATLAS_EM_SIZE)

    init {
        ALL_LOADERS.add(this)
    }

    fun getAdvance(codepoint: Int): Float {
        val entry = getGlyphEntry(codepoint)
        if (entry is GlyphDescriptor) return entry.advance

        if (isAscii(codepoint)) {
            val cached = asciiAdvanceMap[codepoint]
            if (!cached.isNaN()) return cached
            val advance = fontFile.getAdvance(codepoint)
            asciiAdvanceMap[codepoint] = advance
            return advance
        }

        return advanceMap.getOrPut(codepoint) { fontFile.getAdvance(codepoint) }
    }

    /** 仅登记单个缺失码位的异步生成请求，不分配临时字符串，也不在逐字路径上重复 drain。 */
    internal fun requestCodepoint(codepoint: Int) {
        if (destroyed || hasNoInk(codepoint) || hasGlyphEntry(codepoint) || isPending(codepoint)) return
        markPending(codepoint)
        GLYPH_WORKER.execute {
            if (destroyed) return@execute
            val glyph = try {
                fontFile.generateGlyph(codepoint)
            } catch (failure: Throwable) {
                if (!destroyed) {
                    Constants.LOGGER.error(
                        "Failed to generate MSDF glyph U+{}",
                        codepoint.toString(16),
                        failure
                    )
                }
                null
            }
            synchronized(readyLock) {
                if (destroyed) {
                    (glyph as? TtfGlyph.Rasterized)?.free()
                } else {
                    readyQueue.addLast(ReadyGlyph(codepoint, glyph))
                    hasReadyGlyphs = true
                }
            }
        }
    }

    /** addText 热路径先登记缺失字形，再按当帧预算上传已完成字形。 */
    internal fun prepareChars(chars: String) {
        if (destroyed) return
        var i = 0
        while (i < chars.length) {
            val codepoint = Character.codePointAt(chars, i)
            i += Character.charCount(codepoint)
            requestCodepoint(codepoint)
        }
        drainReadyGlyphs()
    }

    internal fun drainReadyGlyphs() {
        if (destroyed) return
        drainFallbackGlyphIfReady()
        if (!hasReadyGlyphs) return

        while (true) {
            val ready = synchronized(readyLock) {
                val head = readyQueue.firstOrNull()
                if (head == null) {
                    hasReadyGlyphs = false
                    return@synchronized null
                }
                if (head.glyph is TtfGlyph.Rasterized && !canUploadMoreGlyphsThisFrame()) {
                    return@synchronized null
                }
                readyQueue.removeFirst().also {
                    if (readyQueue.isEmpty()) hasReadyGlyphs = false
                }
            } ?: break

            clearPending(ready.codepoint)
            applyGeneratedGlyph(ready.codepoint, ready.glyph)
        }
    }

    private fun applyGeneratedGlyph(codepoint: Int, glyph: TtfGlyph?) {
        when (glyph) {
            null -> {
                putGlyphEntry(codepoint, GlyphEntry.Missing)
                glyphRevision++
            }

            is TtfGlyph.Missing -> {
                cacheAdvance(codepoint, glyph.advance)
                putGlyphEntry(codepoint, GlyphEntry.Missing)
                glyphRevision++
            }

            is TtfGlyph.Empty -> {
                cacheAdvance(codepoint, glyph.advance)
                putGlyphEntry(codepoint, GlyphEntry.Empty)
                glyphRevision++
            }

            is TtfGlyph.Rasterized -> {
                try {
                    val uv = appendToAtlas(glyph)
                    if (uv != null) {
                        val descriptor = GlyphDescriptor(
                            currentAtlas!!, uv,
                            glyph.width, glyph.height,
                            glyph.xOffset, glyph.yOffset,
                            glyph.advance
                        )
                        putGlyphEntry(codepoint, descriptor)
                        glyphUploadsThisFrame++
                    } else {
                        cacheAdvance(codepoint, glyph.advance)
                        putGlyphEntry(codepoint, GlyphEntry.Missing)
                    }
                    glyphRevision++
                } finally {
                    glyph.free()
                }
            }
        }
    }

    /**
     * 返回缺字占位字形：字形尚未上传或字体缺失该码位时使用。
     *
     * 占位框尺寸固定，advance 取目标字符自身的步进宽度，保证真实字形上传后布局不跳动。
     */
    internal fun getFallbackGlyph(codepoint: Int): GlyphDescriptor? {
        if (destroyed) return null
        if (fallbackAtlas == null) {
            drainFallbackGlyphIfReady()
            if (fallbackAtlas == null) return null
        }

        val advance = getAdvance(codepoint)
        return GlyphDescriptor(
            fallbackAtlas!!, fallbackUv!!, fallbackWidth, fallbackHeight,
            ((advance - fallbackWidth) * 0.5f).roundToInt(), fallbackYOffset, advance
        )
    }

    private fun drainFallbackGlyphIfReady() {
        if (fallbackAtlas != null || !canUploadMoreGlyphsThisFrame()) return
        val glyph = fallbackGlyph ?: return
        fallbackGlyph = null
        try {
            val uv = appendToAtlas(glyph) ?: return
            fallbackAtlas = currentAtlas
            fallbackUv = uv
            fallbackWidth = glyph.width
            fallbackHeight = glyph.height
            fallbackYOffset = glyph.yOffset
            glyphUploadsThisFrame++
            glyphRevision++
        } finally {
            glyph.free()
        }
    }

    private fun appendToAtlas(glyph: TtfGlyph.Rasterized): TtfGlyphAtlas.GlyphUV? {
        if (currentAtlas == null) createNewAtlas()
        var uv = currentAtlas!!.appendGlyph(glyph)
        if (uv == null) {
            createNewAtlas()
            uv = currentAtlas!!.appendGlyph(glyph)
        }
        return uv
    }

    private fun createNewAtlas() {
        val atlas = TtfGlyphAtlas()
        currentAtlas = atlas
        atlases.add(atlas)
    }

    internal fun getGlyphEntry(codepoint: Int): GlyphEntry? {
        return if (isAscii(codepoint)) asciiGlyphMap[codepoint] else glyphMap[codepoint]
    }

    private fun hasGlyphEntry(codepoint: Int): Boolean = getGlyphEntry(codepoint) != null

    private fun putGlyphEntry(codepoint: Int, entry: GlyphEntry) {
        if (isAscii(codepoint)) {
            asciiGlyphMap[codepoint] = entry
        } else {
            glyphMap[codepoint] = entry
        }
    }

    private fun cacheAdvance(codepoint: Int, advance: Float) {
        if (isAscii(codepoint)) {
            asciiAdvanceMap[codepoint] = advance
        } else {
            advanceMap[codepoint] = advance
        }
    }

    private fun isPending(codepoint: Int): Boolean {
        return if (isAscii(codepoint)) pendingAscii[codepoint] else pendingOther.contains(codepoint)
    }

    private fun markPending(codepoint: Int) {
        if (isAscii(codepoint)) {
            pendingAscii[codepoint] = true
        } else {
            pendingOther.add(codepoint)
        }
    }

    private fun clearPending(codepoint: Int) {
        if (isAscii(codepoint)) {
            pendingAscii[codepoint] = false
        } else {
            pendingOther.remove(codepoint)
        }
    }

    fun destroy() {
        val drained = synchronized(readyLock) {
            if (destroyed) return
            destroyed = true
            hasReadyGlyphs = false
            readyQueue.toList().also { readyQueue.clear() }
        }
        ALL_LOADERS.remove(this)
        for (ready in drained) {
            (ready.glyph as? TtfGlyph.Rasterized)?.free()
        }
        fallbackGlyph?.free()
        fallbackGlyph = null
        for (atlas in atlases) {
            atlas.destroy()
        }
        atlases.clear()
        currentAtlas = null
        glyphMap.clear()
        advanceMap.clear()
        asciiGlyphMap.fill(null)
        asciiAdvanceMap.fill(Float.NaN)
        pendingAscii.fill(false)
        pendingOther.clear()
        fallbackAtlas = null
        fallbackUv = null
        fallbackWidth = 0
        fallbackHeight = 0
        fallbackYOffset = 0
        fontFile.destroy()
        glyphRevision++
        // atlas 已被释放，所有缓存布局与原版字体缓存都必须失效。
        atlasRevision++
    }

    private class ReadyGlyph(val codepoint: Int, val glyph: TtfGlyph?)

    companion object {
        private const val ASCII_LIMIT = 128
        private const val ATLAS_EM_SIZE = 32.0f
        private const val DEFAULT_MAX_GLYPH_UPLOADS_PER_FRAME = 8

        private val WORKER_ID = AtomicInteger()
        private val GLYPH_WORKER: ExecutorService = Executors.newFixedThreadPool(2) { runnable ->
            Thread(runnable, "Epsilon TTF Glyph Worker " + WORKER_ID.incrementAndGet()).apply {
                isDaemon = true
            }
        }
        private val ALL_LOADERS = CopyOnWriteArraySet<TtfFontLoader>()

        private var maxGlyphUploadsPerFrame = DEFAULT_MAX_GLYPH_UPLOADS_PER_FRAME
        private var glyphUploadsThisFrame = 0

        fun setMaxGlyphUploadsPerFrame(maxGlyphUploadsPerFrame: Int) {
            this.maxGlyphUploadsPerFrame = maxOf(1, maxGlyphUploadsPerFrame)
        }

        /** 每帧开始时重置上传预算，并推进所有字体（含原版替换路径）的异步上传队列。 */
        fun onRenderFrame() {
            glyphUploadsThisFrame = 0
            for (loader in ALL_LOADERS) {
                loader.drainReadyGlyphs()
            }
        }

        private fun canUploadMoreGlyphsThisFrame(): Boolean = glyphUploadsThisFrame < maxGlyphUploadsPerFrame

        private fun isAscii(codepoint: Int): Boolean = codepoint in 0 until ASCII_LIMIT
    }
}

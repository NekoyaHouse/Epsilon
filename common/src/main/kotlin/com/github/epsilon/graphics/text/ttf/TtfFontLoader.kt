package com.github.epsilon.graphics.text.ttf

import com.github.epsilon.Constants
import com.github.epsilon.graphics.text.GlyphDescriptor
import com.github.epsilon.graphics.text.IFontLoader
import net.minecraft.resources.Identifier
import org.lwjgl.system.MemoryUtil
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

class TtfFontLoader : IFontLoader {

    val fontFile: TtfFontFile

    private var renderScale = 1.0f

    // ASCII 是 GUI/HUD 文本的主路径，用数组避免 Character 装箱和 HashMap 查找。
    private val asciiGlyphMap = arrayOfNulls<GlyphDescriptor>(ASCII_LIMIT)
    private val asciiAdvanceMap = FloatArray(ASCII_LIMIT) { Float.NaN }
    private val asciiPendingGlyphs = BooleanArray(ASCII_LIMIT)
    private val glyphMap = HashMap<Int, GlyphDescriptor>()
    private val advanceMap = HashMap<Int, Float>()
    private val glyphAliases = HashMap<Int, Int>()
    private val pendingGlyphs = HashMap<Int, CompletableFuture<TtfGlyph>>()
    private val deferredReadyGlyphs = LinkedHashSet<Int>()
    private val atlases = ArrayList<TtfGlyphAtlas>()
    private var fallbackGlyph: TtfGlyph? = null

    private var currentAtlas: TtfGlyphAtlas? = null
    private var atlasId = 0

    // 缺字占位字形在 loader 初始化时同步生成，像素保留到渲染线程上传；之后所有缺字共用一个 atlas 单元。
    private var fallbackAtlas: TtfGlyphAtlas? = null
    private var fallbackUv: TtfGlyphAtlas.GlyphUV? = null
    private var fallbackWidth = 0
    private var fallbackHeight = 0
    private var fallbackYOffset = 0

    // glyphRevision 驱动未完成布局重建，atlasRevision 驱动已释放 atlas 的布局失效。
    private var glyphRevision = 0L
    private var atlasRevision = 0L

    constructor(ttfFile: Identifier) {
        this.fontFile = TtfFontFile(ttfFile, ATLAS_EM_SIZE, MSDF_PADDING)
        this.fallbackGlyph = fontFile.generateFallbackGlyph()
        ALL_LOADERS.add(this)
    }

    constructor(ttfFile: Path) {
        this.fontFile = TtfFontFile(ttfFile, ATLAS_EM_SIZE, MSDF_PADDING)
        this.fallbackGlyph = fontFile.generateFallbackGlyph()
        ALL_LOADERS.add(this)
    }

    fun getRenderScale(): Float {
        return renderScale
    }

    fun setRenderScale(renderScale: Float) {
        if (renderScale.isFinite() && renderScale > 0.0f) {
            this.renderScale = renderScale
        } else {
            this.renderScale = 1.0f
        }
    }

    fun registerGlyphAlias(codepoint: Int, glyphIndex: Int) {
        require(codepoint >= ASCII_LIMIT) { "Glyph alias codepoint must not be ASCII: $codepoint" }
        require(glyphIndex > 0) { "Glyph alias index must be positive: $glyphIndex" }
        glyphAliases[codepoint] = glyphIndex
        glyphMap.remove(codepoint)
        advanceMap.remove(codepoint)
        deferredReadyGlyphs.remove(codepoint)
        pendingGlyphs.remove(codepoint)?.cancel(false)
        glyphRevision++
    }

    override fun checkAndLoadChar(ch: Char) {
        loadCharImmediately(ch)
    }

    fun loadCharImmediately(ch: Char) {
        loadCodepointImmediately(ch.code)
    }

    fun loadCodepointImmediately(codepoint: Int) {
        if (hasGlyph(codepoint)) return

        val pending = removePendingGlyph(codepoint)
        deferredReadyGlyphs.remove(codepoint)
        val glyph = if (pending != null) {
            try {
                pending.join()
            } catch (failure: CompletionException) {
                Constants.LOGGER.error(
                    "Failed to generate MSDF glyph U+{} asynchronously; retrying",
                    codepoint.toString(16),
                    failure
                )
                generateGlyphFor(codepoint)
            }
        } else generateGlyphFor(codepoint)
        appendGlyph(codepoint, glyph)
    }

    fun getAdvance(ch: Char): Float {
        return getAdvance(ch.code)
    }

    fun getAdvance(codepoint: Int): Float {
        glyphAliases[codepoint]?.let { return fontFile.getAdvanceByIndex(it) }
        val glyph = getGlyph(codepoint)
        if (glyph != null) {
            return glyph.advance
        }

        if (isAscii(codepoint)) {
            var advance = asciiAdvanceMap[codepoint]
            if (!advance.isNaN()) {
                return advance
            }

            advance = fontFile.getAdvance(codepoint)
            asciiAdvanceMap[codepoint] = advance
            return advance
        }

        val cached = advanceMap[codepoint]
        if (cached != null) {
            return cached
        }
        val advance = fontFile.getAdvance(codepoint)
        advanceMap[codepoint] = advance
        return advance
    }

    fun requestChars(chars: String) {
        drainReadyGlyphs()
        requestMissingChars(chars)
    }

    // addText 热路径先请求缺失字形，再统一上传已完成字形，避免一次调用里重复 drain。
    fun prepareChars(chars: String) {
        requestMissingChars(chars)
        drainReadyGlyphs()
    }

    private fun requestMissingChars(chars: String) {
        var i = 0
        while (i < chars.length) {
            val codepoint = Character.codePointAt(chars, i)
            i += Character.charCount(codepoint)
            if (codepoint == ' '.code || codepoint == '\n'.code || hasGlyph(codepoint) || hasPendingGlyph(codepoint)) {
                continue
            }

            putPendingGlyph(
                codepoint,
                generateGlyphAsync(codepoint)
            )
        }
    }

    private fun generateGlyphFor(codepoint: Int): TtfGlyph {
        val glyphIndex = glyphAliases[codepoint]
        return if (glyphIndex != null) {
            fontFile.generateGlyphByIndex(glyphIndex)
        } else {
            fontFile.generateGlyph(codepoint)
        }
    }

    private fun generateGlyphAsync(codepoint: Int): CompletableFuture<TtfGlyph> {
        val future = CompletableFuture<TtfGlyph>()
        GLYPH_WORKER.execute {
            if (!future.isCancelled) {
                try {
                    val glyph = generateGlyphFor(codepoint)
                    // cancel(false) 不会打断已运行的原生调用，完成时仍须接管并释放生成结果。
                    if (!future.complete(glyph)) freeGlyph(glyph)
                } catch (failure: Throwable) {
                    future.completeExceptionally(failure)
                }
            }
        }
        return future
    }

    fun drainReadyGlyphs() {
        beginUploadFrameIfNeeded()
        drainFallbackGlyphIfReady()
        if (pendingGlyphs.isEmpty() && deferredReadyGlyphs.isEmpty()) {
            return
        }

        var newlyReadyChars: MutableList<Int>? = null
        for (entry in pendingGlyphs.entries) {
            if (entry.value.isDone) {
                if (newlyReadyChars == null) {
                    newlyReadyChars = ArrayList()
                }
                newlyReadyChars.add(entry.key)
            }
        }

        if (newlyReadyChars != null) {
            deferredReadyGlyphs.addAll(newlyReadyChars)
        }

        if (deferredReadyGlyphs.isEmpty()) {
            return
        }

        val iterator = deferredReadyGlyphs.iterator()
        while (iterator.hasNext() && canUploadMoreGlyphsThisFrame()) {
            val codepoint = iterator.next()
            iterator.remove()
            val future = removePendingGlyph(codepoint)
            if (future != null && !future.isCancelled) {
                val glyph = try {
                    future.join()
                } catch (failure: CompletionException) {
                    Constants.LOGGER.error("Failed to generate MSDF glyph U+{}", codepoint.toString(16), failure)
                    continue
                }
                appendGlyph(codepoint, glyph)
                glyphUploadsThisFrame++
            }
        }
    }

    fun getGlyphRevision(): Long {
        return glyphRevision
    }

    fun getAtlasRevision(): Long {
        return atlasRevision
    }

    private fun beginUploadFrameIfNeeded() {
        val frameId = GLOBAL_RENDER_FRAME_ID
        if (frameId == uploadFrameId) {
            return
        }
        uploadFrameId = frameId
        glyphUploadsThisFrame = 0
    }

    private fun canUploadMoreGlyphsThisFrame(): Boolean {
        return glyphUploadsThisFrame < maxGlyphUploadsPerFrame
    }

    private fun appendGlyph(codepoint: Int, glyph: TtfGlyph?) {
        if (glyph == null) return
        if (glyph.glyphData == null || glyph.alphaData == null) {
            freeGlyph(glyph)
            return
        }

        try {
            val uv = appendToAtlas(glyph)
            if (uv != null) {
                val descriptor = GlyphDescriptor(
                    currentAtlas!!, uv,
                    glyph.width, glyph.height,
                    glyph.xOffset, glyph.yOffset,
                    glyph.advance
                )
                putGlyph(codepoint, descriptor)
                glyphRevision++
            }
        } finally {
            freeGlyph(glyph)
        }
    }

    /**
     * 返回缺字占位字形：字形尚未上传或字体根本没有该字形时使用。
     *
     * 占位框尺寸固定，advance 取目标字符自身的步进宽度，与 [getAdvance]、文本测量保持一致，
     * 因此真实字形上传后布局不会跳动。首次调用会按字体 metrics 生成位图并写入 atlas，必须在渲染线程调用；
     * 空白字符没有墨迹，调用方应自行跳过。
     */
    fun getFallbackGlyph(codepoint: Int): GlyphDescriptor? {
        if (!ensureFallbackGlyph()) {
            return null
        }

        val advance = getAdvance(codepoint)
        return GlyphDescriptor(
            fallbackAtlas!!, fallbackUv!!, fallbackWidth, fallbackHeight,
            ((advance - fallbackWidth) * 0.5f).roundToInt(), fallbackYOffset, advance
        )
    }

    private fun ensureFallbackGlyph(): Boolean {
        if (fallbackAtlas != null) {
            return true
        }

        beginUploadFrameIfNeeded()
        drainFallbackGlyphIfReady()
        return fallbackAtlas != null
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
            freeGlyph(glyph)
        }
    }

    /**
     * 写入当前 atlas，写不下时新开一张重试；返回 null 表示两张都写不下。
     */
    private fun appendToAtlas(glyph: TtfGlyph): TtfGlyphAtlas.GlyphUV? {
        if (currentAtlas == null) {
            createNewAtlas()
        }

        var uv = currentAtlas!!.appendGlyph(glyph)
        if (uv == null) {
            createNewAtlas()
            uv = currentAtlas!!.appendGlyph(glyph)
        }
        return uv
    }

    private fun createNewAtlas() {
        val atlas = TtfGlyphAtlas(atlasId)
        currentAtlas = atlas
        atlases.add(atlas)
        atlasId++
    }

    override fun checkAndLoadChars(chars: String) {
        var i = 0
        while (i < chars.length) {
            val codepoint = Character.codePointAt(chars, i)
            i += Character.charCount(codepoint)
            loadCodepointImmediately(codepoint)
        }
    }

    override fun destroy() {
        ALL_LOADERS.remove(this)
        for (atlas in atlases) {
            atlas.destroy()
        }
        atlases.clear()
        currentAtlas = null
        glyphMap.clear()
        advanceMap.clear()
        glyphAliases.clear()
        asciiGlyphMap.fill(null)
        asciiAdvanceMap.fill(Float.NaN)
        asciiPendingGlyphs.fill(false)
        freeGlyph(fallbackGlyph)
        fallbackGlyph = null
        fallbackAtlas = null
        fallbackUv = null
        fallbackWidth = 0
        fallbackHeight = 0
        fallbackYOffset = 0
        for (future in pendingGlyphs.values) {
            // 原子取消也覆盖“检查时未完成，取消前刚完成”的竞争，避免丢失原生缓冲区。
            if (!future.cancel(false) && !future.isCompletedExceptionally && !future.isCancelled) {
                freeGlyph(future.join())
            }
        }
        pendingGlyphs.clear()
        // 先取消排队任务，再与正在生成的字形互斥释放 STB 字体数据。
        fontFile.destroy()
        deferredReadyGlyphs.clear()
        glyphRevision++
        // atlas 已被释放，任何缓存布局里保存的 atlas 引用都必须失效。
        atlasRevision++
    }

    private fun freeGlyph(glyph: TtfGlyph?) {
        if (glyph?.glyphData != null) {
            MemoryUtil.memFree(glyph.glyphData)
        }
        if (glyph?.alphaData != null) {
            MemoryUtil.memFree(glyph.alphaData)
        }
    }

    override fun getGlyph(ch: Char): GlyphDescriptor? {
        return getGlyph(ch.code)
    }

    fun getGlyph(codepoint: Int): GlyphDescriptor? {
        if (isAscii(codepoint)) {
            return asciiGlyphMap[codepoint]
        }
        return glyphMap[codepoint]
    }

    private fun putGlyph(codepoint: Int, glyph: GlyphDescriptor) {
        if (isAscii(codepoint)) {
            asciiGlyphMap[codepoint] = glyph
        } else {
            glyphMap[codepoint] = glyph
        }
    }

    private fun hasGlyph(codepoint: Int): Boolean {
        return getGlyph(codepoint) != null
    }

    private fun putPendingGlyph(codepoint: Int, future: CompletableFuture<TtfGlyph>) {
        pendingGlyphs[codepoint] = future
        if (isAscii(codepoint)) {
            asciiPendingGlyphs[codepoint] = true
        }
    }

    private fun removePendingGlyph(codepoint: Int): CompletableFuture<TtfGlyph>? {
        val future = pendingGlyphs.remove(codepoint)
        if (isAscii(codepoint)) {
            asciiPendingGlyphs[codepoint] = false
        }
        return future
    }

    private fun hasPendingGlyph(codepoint: Int): Boolean {
        if (isAscii(codepoint)) {
            return asciiPendingGlyphs[codepoint]
        }
        return pendingGlyphs.containsKey(codepoint)
    }

    companion object {

        private const val ASCII_LIMIT = 128
        private const val ATLAS_EM_SIZE = 32.0f
        private const val MSDF_PADDING = 16
        private const val DEFAULT_MAX_GLYPH_UPLOADS_PER_FRAME = 8
        private val WORKER_ID = AtomicInteger()
        private val GLYPH_WORKER: ExecutorService = Executors.newFixedThreadPool(2) { runnable ->
            val thread = Thread(runnable, "Epsilon TTF Glyph Worker " + WORKER_ID.incrementAndGet())
            thread.isDaemon = true
            thread
        }
        private val ALL_LOADERS = java.util.concurrent.CopyOnWriteArraySet<TtfFontLoader>()

        private var maxGlyphUploadsPerFrame = DEFAULT_MAX_GLYPH_UPLOADS_PER_FRAME
        private var GLOBAL_RENDER_FRAME_ID = 0L
        private var uploadFrameId = Long.MIN_VALUE
        private var glyphUploadsThisFrame = 0

        fun getMaxGlyphUploadsPerFrame(): Int {
            return maxGlyphUploadsPerFrame
        }

        fun setMaxGlyphUploadsPerFrame(maxGlyphUploadsPerFrame: Int) {
            TtfFontLoader.maxGlyphUploadsPerFrame = maxOf(1, maxGlyphUploadsPerFrame)
        }

        fun beginRenderFrame() {
            GLOBAL_RENDER_FRAME_ID++
        }

        /** Upload generated glyphs between frames so the Minecraft font path also advances asynchronously. */
        fun drainAllReadyGlyphs() {
            for (loader in ALL_LOADERS) {
                loader.drainReadyGlyphs()
            }
        }

        private fun isAscii(codepoint: Int): Boolean {
            return codepoint >= 0 && codepoint < ASCII_LIMIT
        }
    }
}

package com.github.epsilon.graphics.render2d

import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTextureView
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

internal const val STRIDE = 128
internal const val PAGE_BYTES = 2048 * STRIDE
internal const val SLOTS = 8

/** Slots are local to one draw. A repeated view with a different sampler needs its own slot. */
internal class TextureTable {
    private val views = arrayOfNulls<GpuTextureView>(SLOTS)
    private val samplers = arrayOfNulls<GpuSampler>(SLOTS)
    var size = 0
        private set

    fun view(i: Int) = checkNotNull(views[if (i < size) i else 0])
    fun sampler(i: Int) = checkNotNull(samplers[if (i < size) i else 0])

    fun slot(view: GpuTextureView, sampler: GpuSampler): Int {
        for (i in 0 until size) if (views[i] === view && samplers[i] === sampler) return i
        if (size == SLOTS) return -1
        views[size] = view
        samplers[size] = sampler
        return size++
    }

    fun matches(other: TextureTable): Boolean {
        if (size != other.size) return false
        for (i in 0 until size) {
            if (views[i] !== other.views[i] || samplers[i] !== other.samplers[i]) return false
        }
        return true
    }

    fun clear() {
        views.fill(null, 0, size)
        samplers.fill(null, 0, size)
        size = 0
    }
}

internal class DrawBatch {
    var effect: BatchEffect? = null
    var compiled: CompiledRenderPipeline? = null
    var uniforms: GpuBufferSlice? = null
    val textures = TextureTable()
    var page = 0
    var first = 0
    var count = 0

    fun matches(other: DrawBatch) = page == other.page && first == other.first &&
            effect == other.effect && count == other.count && textures.matches(other.textures)
}

internal class DrawPlan {
    private val batches = ArrayList<DrawBatch>()
    var size = 0
        private set

    operator fun get(i: Int) = batches[i]

    fun start(page: Int, first: Int): DrawBatch {
        if (size == batches.size) batches.add(DrawBatch())
        val batch = batches[size++]
        batch.page = page
        batch.first = first
        batch.count = 0
        return batch
    }

    fun matches(other: DrawPlan): Boolean {
        if (size != other.size) return false
        for (i in 0 until size) if (!get(i).matches(other[i])) return false
        return true
    }

    fun clear() {
        for (i in 0 until size) {
            batches[i].textures.clear()
            batches[i].effect = null
            batches[i].uniforms = null
            batches[i].compiled = null
        }
        size = 0
    }
}

/** The two frame writers alternate ownership of the CPU snapshots. No per-primitive commands. */
internal class DrawWriter : AutoCloseable {
    private val pages = ArrayList<ByteBuffer>()
    var pageCount = 0
        private set
    var instances = 0
        private set
    val plan = DrawPlan()
    private var current: DrawBatch? = null

    operator fun get(i: Int) = pages[i]

    // The material tail contains the primitive kind, texture slot, style parameter and padding.
    // Reserve first, then append the instance fields in Canvas2D. Use absolute writes for the tail.
    fun reserve(
        kind: Float,
        style: Float,
        view: GpuTextureView?,
        sampler: GpuSampler?,
        effect: BatchEffect? = null
    ): ByteBuffer {
        if (pageCount == 0 || !pages[pageCount - 1].hasRemaining()) {
            if (pageCount == pages.size) pages.add(MemoryUtil.memAlloc(PAGE_BYTES))
            pages[pageCount++].clear()
            current = plan.start(pageCount - 1, 0)
        }
        val page = pages[pageCount - 1]
        var batch = checkNotNull(current)
        if (batch.count > 0 && batch.effect != effect) {
            batch = plan.start(pageCount - 1, page.position() / STRIDE)
            current = batch
        }
        var slot = 0
        if (view != null) {
            checkNotNull(sampler)
            slot = batch.textures.slot(view, sampler)
            if (slot < 0) {
                batch = plan.start(pageCount - 1, page.position() / STRIDE)
                current = batch
                slot = batch.textures.slot(view, sampler)
            }
        }
        batch.effect = effect
        batch.count++
        instances++
        val start = page.position()
        page.putFloat(start + 80, kind).putFloat(start + 84, slot.toFloat())
            .putFloat(start + 88, style).putFloat(start + 92, 0f)
        return page
    }

    fun finish() {
        for (i in 0 until pageCount) pages[i].flip()
    }

    fun reset() {
        plan.clear()
        current = null
        pageCount = 0
        instances = 0
    }

    override fun close() {
        reset()
        pages.forEach { MemoryUtil.memFree(it) }
        pages.clear()
    }
}

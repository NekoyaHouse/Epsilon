package com.github.epsilon.graphics.render2d

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.commands.GpuFence
import com.mojang.renderpearl.api.device.GpuDevice

/** Last successful frame. Upload counters only include instance data, not uniforms or glyph atlases. */
internal class Renderer2DStats {
    var instances = 0
    var batches = 0
    var draws = 0
    var uploads = 0
    var uploadedBytes = 0L
    var reusedPages = 0
    val pageReuseRate get() = if (uploads + reusedPages == 0) 0.0 else reusedPages.toDouble() / (uploads + reusedPages)
    var residentBytes = 0L
    var reusedPlan = false
    var recordNanos = 0L
    var prepareNanos = 0L
    var uploadNanos = 0L
    var submitNanos = 0L
}

/**
 * A live snapshot is immutable, including while it is reused by later draws. Only fence pages
 * when they leave the snapshot, after their last possible reader. Never wait for this submit.
 */
internal class DrawBufferManager(
    private val budget: Long = 64L * 1024 * 1024,
    private val device: () -> GpuDevice = RenderSystem::getDevice,
) : AutoCloseable {
    private class Pending(val fence: GpuFence, val pages: List<GpuBuffer>)

    private val pending = ArrayDeque<Pending>()
    private val free = ArrayDeque<GpuBuffer>()
    private var live = ArrayList<GpuBuffer>()
    private var next = ArrayList<GpuBuffer>()
    private var previous = DrawWriter()
    private var staging = DrawWriter()
    private var generation = Long.MIN_VALUE
    private var resident = 0L
    private var closed = false

    fun begin(): DrawWriter {
        check(!closed)
        collect()
        staging.reset()
        return staging
    }

    private fun collect() {
        while (pending.isNotEmpty() && pending.first().fence.awaitCompletion(0L)) {
            val item = pending.removeFirst()
            item.fence.close()
            free.addAll(item.pages)
        }
    }

    private fun acquire(): GpuBuffer {
        if (free.isEmpty() && resident + PAGE_BYTES > budget) collect()
        if (free.isNotEmpty()) return free.removeLast()
        check(resident + PAGE_BYTES <= budget) { "Lumin 2D instance buffer budget exceeded ($budget bytes)" }
        val buffer = device().createBuffer(
            { "Lumin 2D instances" },
            GpuBuffer.USAGE_VERTEX or GpuBuffer.USAGE_COPY_DST, PAGE_BYTES.toLong()
        )
        resident += PAGE_BYTES
        return buffer
    }

    private fun retire(old: List<GpuBuffer>, kept: List<GpuBuffer>) {
        var retired: ArrayList<GpuBuffer>? = null
        for (i in old.indices) {
            if (old[i] === kept.getOrNull(i)) continue
            if (retired == null) retired = ArrayList()
            retired.add(old[i])
        }
        if (retired == null) return
        try {
            pending.addLast(Pending(device().createCommandEncoder().createFence(), retired))
        } catch (error: Throwable) {
            // Backend destruction is deferred. Never put these pages back on the writable list.
            for (page in retired) {
                page.close()
                resident -= PAGE_BYTES
            }
            throw error
        }
    }

    fun submit(revision: Long, stats: Renderer2DStats, draw: (DrawPlan, List<GpuBuffer>) -> Unit) {
        val start = System.nanoTime()
        staging.finish()
        val compatible = generation == revision
        stats.instances = staging.instances
        stats.reusedPlan = compatible && previous.plan.matches(staging.plan)
        val plan = if (stats.reusedPlan) previous.plan else staging.plan
        stats.batches = plan.size
        next.clear()
        try {
            for (i in 0 until staging.pageCount) {
                val data = staging[i]
                if (compatible && i < live.size && data == previous[i]) {
                    next.add(live[i])
                    stats.reusedPages++
                } else {
                    val page = acquire()
                    next.add(page)
                    val bytes = data.remaining()
                    val upload = System.nanoTime()
                    device().createCommandEncoder().writeToBuffer(page.slice(0, bytes.toLong()), data.duplicate())
                    stats.uploadNanos += System.nanoTime() - upload
                    stats.uploads++
                    stats.uploadedBytes += bytes
                }
            }
            stats.residentBytes = resident
            val submit = System.nanoTime()
            stats.prepareNanos = submit - start - stats.uploadNanos
            if (plan.size != 0) draw(plan, next)
            stats.submitNanos = System.nanoTime() - submit
        } catch (error: Throwable) {
            // Includes partially encoded uploads and draws. Preserve the last good snapshot.
            retire(next, live)
            throw error
        }
        val old = live
        live = next
        next = old
        val recorded = staging
        staging = previous
        previous = recorded
        generation = revision
        retire(old, live)
    }

    override fun close() {
        if (closed) return
        closed = true
        previous.close()
        staging.close()
        live.forEach { it.close() }
        free.forEach { it.close() }
        pending.forEach { item ->
            item.fence.close()
            item.pages.forEach { it.close() }
        }
        pending.clear()
        live.clear()
        next.clear()
        free.clear()
    }
}

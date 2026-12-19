package com.github.epsilon.graphics.render2d

import com.github.epsilon.graphics.text.ttf.TextLayoutCache
import com.mojang.renderpearl.api.buffers.GpuBuffer
import com.mojang.renderpearl.api.buffers.GpuBufferSlice
import com.mojang.renderpearl.api.commands.CommandEncoder
import com.mojang.renderpearl.api.commands.GpuFence
import com.mojang.renderpearl.api.device.GpuDevice
import com.mojang.renderpearl.api.textures.GpuSampler
import com.mojang.renderpearl.api.textures.GpuTextureView
import java.awt.Color
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import kotlin.test.*

class Renderer2DTest {
    private val canvas = Canvas2D(TextLayoutCache())

    @Test
    fun nodeStateDoesNotSplitBatches() {
        DrawWriter().use { writer ->
            canvas.begin(writer, 1200, 100, 1.0)
            for (i in 0 until 1000) {
                canvas.setState(i, 0, 200, 100, 1f, i.toFloat(), 0f, 0.5f)
                canvas.addRoundRect(0f, 0f, 10f, 20f, 4f, Color(i))
            }
            canvas.addRect(-100f, 0f, 10f, 10f, Color.WHITE)
            writer.finish()
            assertEquals(1, writer.plan.size)
            assertEquals(1000, writer.plan[0].count)
            val page = writer[0]
            assertEquals(96000, page.remaining())
            assertEquals(4f, page.getFloat(16))
            assertEquals(1f, page.getFloat(STRIDE + 32))
            assertEquals(1f, page.getFloat(STRIDE + 68))
            assertEquals(0.5f, page.getFloat(76))
            assertEquals(-1f, page.getFloat(88))
            assertEquals(1, page.get(STRIDE + 50).toInt())
        }
    }

    @Test
    fun orderedMixedMaterialsAndSamplers() {
        DrawWriter().use { writer ->
            canvas.begin(writer, 50, 50, 1.0)
            val textures = Array(8) { stub<GpuTextureView>() }
            val sampler = stub<GpuSampler>()
            fun textured(i: Int, s: GpuSampler = sampler) {
                val page = writer.reserve(if (i % 2 == 0) 4f else 5f, 0f, textures[i], s)
                page.position(page.position() + STRIDE)
            }
            for (i in textures.indices) {
                canvas.addRect(0f, 0f, 10f, 10f, Color.BLUE)
                textured(i)
            }
            textured(0)
            assertEquals(1, writer.plan.size)
            textured(0, stub())
            writer.finish()
            assertEquals(2, writer.plan.size)
            assertEquals(17, writer.plan[1].first)
            assertEquals(8, writer.plan[0].textures.size)
            for (i in textures.indices) {
                assertEquals(i.toFloat(), writer[0].getFloat((i * 2 + 1) * STRIDE + 84))
            }
            assertEquals(0f, writer[0].getFloat(16 * STRIDE + 84))
            assertEquals(0f, writer[0].getFloat(17 * STRIDE + 84))
        }
    }

    @Test
    fun reuseAndInvalidatePagesIndependently() {
        val gpu = FakeGpu()
        DrawBufferManager { gpu.device }.use { buffers ->
            fun frame(n: Int, color: Color, revision: Long = 1): Renderer2DStats {
                canvas.begin(buffers.begin(), 100, 100, 1.0)
                repeat(n) { canvas.addRect(0f, 0f, 1f, 1f, if (it == 2048) color else Color.WHITE) }
                val stats = Renderer2DStats()
                buffers.submit(revision, stats) { plan, pages ->
                    assertEquals(plan.size, pages.size)
                    if (n == 2049) assertEquals(1, plan[1].count)
                    if (n == 0) fail("Empty frame opened a pass")
                }
                return stats
            }
            assertEquals(1, frame(1000, Color.WHITE).uploads)
            assertEquals(2, frame(2049, Color.WHITE).uploads)
            val unchanged = frame(2049, Color.WHITE)
            assertTrue(unchanged.reusedPlan)
            assertEquals(0L, unchanged.uploadedBytes)
            assertEquals(1.0, unchanged.pageReuseRate)
            val changed = frame(2049, Color.BLACK)
            assertEquals(1, changed.reusedPages)
            assertEquals(96L, changed.uploadedBytes)
            val invalid = frame(2049, Color.BLACK, 2)
            assertEquals(2, invalid.uploads)
            assertFalse(invalid.reusedPlan)
            assertEquals(0, frame(0, Color.WHITE).uploads)
            assertEquals(listOf(96000, PAGE_BYTES, 96, 96, PAGE_BYTES, 96), gpu.writes)
        }
        assertEquals(gpu.created, gpu.closed)
    }

    @Test
    fun failedDrawPreservesPreviousSnapshotAndFencesNewPages() {
        val gpu = FakeGpu()
        DrawBufferManager(2L * PAGE_BYTES) { gpu.device }.use { buffers ->
            fun frame(color: Color, failDraw: Boolean = false): Renderer2DStats {
                canvas.begin(buffers.begin(), 100, 100, 1.0)
                canvas.addRect(0f, 0f, 1f, 1f, color)
                val stats = Renderer2DStats()
                buffers.submit(1, stats) { _, _ -> if (failDraw) error("draw") }
                return stats
            }
            frame(Color.RED)
            assertFailsWith<IllegalStateException> { frame(Color.BLUE, true) }
            assertEquals(1, frame(Color.RED).reusedPages)
            assertFailsWith<IllegalStateException> { frame(Color.GREEN) }
            gpu.complete = true
            assertEquals(1, frame(Color.GREEN).uploads)
            assertEquals(2, gpu.created)
        }
        assertEquals(2, gpu.closed)
    }

    private class FakeGpu {
        var complete = false
        var created = 0
        var closed = 0
        val writes = mutableListOf<Int>()
        private val encoder = stub<CommandEncoder> { name, args ->
            when (name) {
                "writeToBuffer" -> {
                    val size = (args[1] as ByteBuffer).remaining()
                    assertEquals(size.toLong(), (args[0] as GpuBufferSlice).length())
                    writes.add(size)
                }
                "createFence" -> stub<GpuFence> { method, params ->
                    when (method) {
                        "awaitCompletion" -> {
                            assertEquals(0L, params[0])
                            complete
                        }
                        "close" -> Unit
                        else -> error(method)
                    }
                }
                else -> error(name)
            }
        }
        val device = stub<GpuDevice> { name, _ ->
            when (name) {
                "createCommandEncoder" -> encoder
                "createBuffer" -> {
                    created++
                    var released = false
                    lateinit var page: GpuBuffer
                    page = stub { method, args ->
                        check(!released)
                        when (method) {
                            "slice" -> GpuBufferSlice(page, args[0] as Long, args[1] as Long)
                            "close" -> {
                                released = true
                                closed++
                            }
                            else -> error(method)
                        }
                    }
                    page
                }
                else -> error(name)
            }
        }
    }

    private companion object {
        inline fun <reified T> stub(crossinline call: (String, Array<out Any?>) -> Any = { name, _ -> error(name) }): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
                call(method.name, args ?: emptyArray())
            } as T
    }
}

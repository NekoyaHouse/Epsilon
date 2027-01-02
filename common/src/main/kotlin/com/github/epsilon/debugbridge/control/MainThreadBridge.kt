package com.github.epsilon.debugbridge.control

import com.github.epsilon.kernel.MinecraftWrapper.mc
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 将 MCP HTTP 工作线程的请求安全调度到 Minecraft 渲染/主线程执行。
 */
object MainThreadBridge {

    const val DEFAULT_TIMEOUT_MS: Long = 10_000L

    fun <T> call(timeoutMs: Long = DEFAULT_TIMEOUT_MS, block: () -> T): T {
        if (mc.isSameThread) {
            return block()
        }
        val future = CompletableFuture<T>()
        mc.execute {
            try {
                future.complete(block())
            } catch (t: Throwable) {
                future.completeExceptionally(t)
            }
        }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw IllegalStateException("Timed out waiting for Minecraft main thread (${timeoutMs}ms)", e)
        } catch (e: ExecutionException) {
            throw (e.cause ?: e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while waiting for Minecraft main thread", e)
        }
    }

    fun runAsync(block: () -> Unit) {
        if (mc.isSameThread) {
            block()
        } else {
            mc.execute(block)
        }
    }

}

package com.github.epsilon.modules.impl.combat.pearlcombat.helper

/**
 * 玩家列表的延迟经过服务端平滑，进服后还可能长时间为零。用原版网络图的请求测量
 * 往返时间。收包线程只接受匹配本次请求的响应，防止把旧连接或其他请求的响应算进去。
 */
internal class PearlLatency {
    private val samples = LongArray(3)
    private var count = 0
    private var next = 0
    private var pending: Long? = null
    private var nextRequest = 0L
    private var lastReply = 0L

    @Synchronized
    fun request(now: Long): Boolean {
        if (now < nextRequest) return false
        pending = now
        nextRequest = now + 1_000L
        return true
    }

    @Synchronized
    fun receive(sent: Long, now: Long) {
        if (pending != sent) return
        pending = null
        val rtt = now - sent
        if (rtt !in 0L..1_000L) return
        if (now - lastReply > 3_000L) count = 0
        lastReply = now
        samples[next] = rtt
        next = (next + 1) % samples.size
        count = minOf(count + 1, samples.size)
    }

    @Synchronized
    fun millis(now: Long, fallback: Int): Long {
        if (count == 0 || now - lastReply > 3_000L) return fallback.coerceAtLeast(0).toLong()
        if (count < samples.size) return samples[(next + samples.lastIndex) % samples.size]
        // 取最近三次的中位数，避免单次排队延迟把交点推到相邻刻。
        val (a, b, c) = samples
        return a + b + c - minOf(a, b, c) - maxOf(a, b, c)
    }

    @Synchronized
    fun clear() {
        pending = null
        nextRequest = 0L
        count = 0
        next = 0
    }
}

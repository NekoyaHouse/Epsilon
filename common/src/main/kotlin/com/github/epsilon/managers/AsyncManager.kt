package com.github.epsilon.managers

import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger

object AsyncManager {

    private val executor: ExecutorService
    private val scheduler: ScheduledExecutorService

    init {
        val threadNumber = AtomicInteger(1)
        executor = Executors.newCachedThreadPool { task ->
            Thread(task, "Epsilon-Executor-${threadNumber.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
        scheduler = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "Epsilon-Scheduler").apply {
                isDaemon = true
            }
        }
    }

    fun execute(task: Runnable) {
        executor.execute(task)
    }

    fun schedule(delayMs: Long, task: Runnable): ScheduledFuture<*> {
        return scheduler.schedule(task, delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
    }

}

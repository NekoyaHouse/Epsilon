package com.github.epsilon.kernel.state

import java.util.*
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KProperty

interface State<out T> {
    val value: T
}

interface MutableState<T> : State<T> {
    override var value: T
}

object StateNotifications {
    private val pending = ConcurrentLinkedQueue<() -> Unit>()

    internal fun enqueue(action: () -> Unit) {
        pending.add(action)
    }

    fun drain() {
        while (true) (pending.poll() ?: return).invoke()
    }
}

internal class StateSource(
    private val onObserved: () -> Unit = {},
    private val onUnobserved: () -> Unit = {},
) {
    @Volatile
    var version = 0L
        private set
    private val listeners = LinkedHashSet<() -> Unit>()
    private var queued = false

    fun read() {
        StateTracking.record(this)
    }

    fun version(): Long = version

    @Synchronized
    fun isObserved(): Boolean = listeners.isNotEmpty()

    @Synchronized
    fun subscribe(listener: () -> Unit) {
        val first = listeners.isEmpty()
        if (listeners.add(listener) && first) onObserved()
    }

    @Synchronized
    fun unsubscribe(listener: () -> Unit) {
        if (listeners.remove(listener) && listeners.isEmpty()) onUnobserved()
    }

    @Synchronized
    fun changed() {
        version++
        if (queued) return
        queued = true
        StateNotifications.enqueue {
            val callbacks = synchronized(this) {
                queued = false
                listeners.toList()
            }
            callbacks.forEach { it() }
        }
    }
}

class StateObservation(private val onChanged: () -> Unit) : AutoCloseable {
    private var dependencies = emptyMap<StateSource, Long>()
    private var subscriptions = emptySet<StateSource>()
    private val listener: () -> Unit = {
        if (dependencies.any { (source, version) -> source.version() != version }) onChanged()
    }

    internal fun isCurrent(): Boolean = dependencies.all { (source, version) -> source.version() == version }

    fun <T> observeReads(block: () -> T): T = observeReads(true, block)

    internal fun <T> observeReads(subscribe: Boolean, block: () -> T): T {
        val reads = IdentityHashMap<StateSource, Long>()
        val result = StateTracking.collect(reads, block)
        val nextSubscriptions = if (subscribe) reads.keys else emptySet()
        for (source in subscriptions) if (source !in nextSubscriptions) source.unsubscribe(listener)
        for (source in nextSubscriptions) if (source !in subscriptions) source.subscribe(listener)
        subscriptions = nextSubscriptions
        dependencies = reads
        if (reads.any { (source, version) -> source.version() != version }) onChanged()
        return result
    }

    internal fun activate() {
        for (source in dependencies.keys) if (source !in subscriptions) source.subscribe(listener)
        subscriptions = dependencies.keys
        if (!isCurrent()) onChanged()
    }

    internal fun suspendSubscriptions() {
        subscriptions.forEach { it.unsubscribe(listener) }
        subscriptions = emptySet()
    }

    override fun close() {
        suspendSubscriptions()
        dependencies = emptyMap()
    }
}

object StateTracking {
    private val activeCollectors = AtomicInteger(0)
    private val reads = ThreadLocal<MutableMap<StateSource, Long>?>()
    private val building = ThreadLocal.withInitial { false }

    internal val isTracking: Boolean
        get() = activeCollectors.get() != 0

    internal fun record(source: StateSource) {
        if (activeCollectors.get() == 0) return
        reads.get()?.putIfAbsent(source, source.version)
    }

    internal fun <T> collect(target: MutableMap<StateSource, Long>, block: () -> T): T {
        val previous = reads.get()
        if (previous == null) activeCollectors.incrementAndGet()
        reads.set(target)
        return try {
            block()
        } finally {
            reads.set(previous)
            if (previous == null) activeCollectors.decrementAndGet()
        }
    }

    fun <T> untracked(block: () -> T): T {
        val previous = reads.get()
        reads.set(null)
        return try {
            block()
        } finally {
            reads.set(previous)
        }
    }

    fun <T> buildingUi(block: () -> T): T {
        val previous = building.get()
        building.set(true)
        return try {
            block()
        } finally {
            building.set(previous)
        }
    }

    val isBuildingUi: Boolean get() = building.get()

    internal fun checkWrite() {
        check(!building.get()) { "UI 构建期间不能写入业务状态，请在输入回调或提交阶段修改" }
    }
}

private class StateCell<T>(initial: T) : MutableState<T> {
    private val source = StateSource()

    @Volatile
    private var current = initial

    override var value: T
        get() {
            if (StateTracking.isTracking) source.read()
            return current
        }
        @Synchronized set(value) {
            if (current == value) return
            StateTracking.checkWrite()
            current = value
            source.changed()
        }
}

private class DerivedState<T>(private val calculation: () -> T) : State<T>, AutoCloseable {
    private val source = StateSource(
        onObserved = { observation.activate() },
        onUnobserved = { observation.suspendSubscriptions() },
    )
    private var initialized = false
    private var current: Any? = null
    private val observation = StateObservation { update() }

    private fun update() {
        val next = observation.observeReads(source.isObserved(), calculation)
        if (!initialized || current != next) {
            current = next
            initialized = true
            source.changed()
        }
    }

    override val value: T
        get() {
            if (!initialized || !observation.isCurrent()) update()
            source.read()
            @Suppress("UNCHECKED_CAST")
            return current as T
        }

    override fun close() = observation.close()
}

fun <T> mutableStateOf(initial: T): MutableState<T> = StateCell(initial)

fun <T> derivedStateOf(calculation: () -> T): State<T> = DerivedState(calculation)

fun <T> State<T>.readUntracked(): T = StateTracking.untracked { value }

operator fun <T> State<T>.getValue(thisRef: Any?, property: KProperty<*>): T = value

operator fun <T> MutableState<T>.setValue(thisRef: Any?, property: KProperty<*>, value: T) {
    this.value = value
}

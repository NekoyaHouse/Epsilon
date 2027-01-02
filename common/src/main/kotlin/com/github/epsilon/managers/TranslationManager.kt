package com.github.epsilon.managers

import androidx.compose.runtime.mutableLongStateOf
import com.github.epsilon.assets.i18n.TranslateComponent
import com.github.epsilon.kernel.state.mutableStateOf
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

object TranslationManager {

    private val components = CopyOnWriteArrayList<TranslateComponent>()
    private val revision = AtomicLong()
    private val resourceState = mutableStateOf(0L)
    private val composeState = mutableLongStateOf(0L)

    fun refresh() {
        for (component in components) {
            component.refresh()
        }
        val next = revision.incrementAndGet()
        resourceState.value = next
        composeState.longValue = next
    }

    fun registerTranslateComponent(component: TranslateComponent) {
        components.add(component)
    }

    fun getRevision(): Long {
        composeState.longValue
        return resourceState.value
    }

}

package com.github.epsilon.managers

object RendererManager {

    private val renderers = ArrayList<AutoCloseable>()

    @Synchronized
    fun <T : AutoCloseable> register(renderer: T): T {
        renderers.add(renderer)
        return renderer
    }

    @Synchronized
    fun unregister(renderer: AutoCloseable) {
        renderers.remove(renderer)
    }

    @Synchronized
    fun destroyAll() {
        for (renderer in renderers.toList()) {
            renderer.close()
        }
        renderers.clear()
    }

}

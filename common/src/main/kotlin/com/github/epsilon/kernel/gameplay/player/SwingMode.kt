package com.github.epsilon.kernel.gameplay.player

import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.managers.InteractionManager
import com.github.epsilon.managers.InteractionManager.Interactions
import net.minecraft.world.InteractionHand

enum class SwingMode {

    /**
     * 播放本地动画，并发送服务端挥手包。
     */
    Both,

    /**
     * 只发送服务端挥手包。
     */
    Packet,

    /**
     * 只播放本地动画。
     */
    Client,

    /**
     * 不播放动画，也不发送挥手包。
     */
    None;

    internal val client: Boolean get() = this == Client || this == Both

    internal val server: Boolean get() = this == Packet || this == Both

    context(nn: NonNullContext)
    fun attackSwing(hand: InteractionHand) {
        nn.playSwing(hand, attack = true)
    }

    context(nn: NonNullContext)
    fun interactSwing(hand: InteractionHand) {
        nn.playSwing(hand, attack = false)
    }

    private fun NonNullContext.playSwing(hand: InteractionHand, attack: Boolean) {
        if (this is Interactions) {
            swing(hand, this@SwingMode, attack)
        } else {
            InteractionManager.executeInteractions { swing(hand, this@SwingMode, attack) }
        }
    }

    companion object {

        @JvmStatic
        fun of(client: Boolean): SwingMode = if (client) Client else Packet

    }

}

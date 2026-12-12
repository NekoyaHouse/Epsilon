package com.github.epsilon.events.impl

import com.github.epsilon.events.api.Cancellable
import com.github.epsilon.events.api.EventBus
import com.github.epsilon.events.api.IEvent
import com.github.epsilon.events.api.IPosting
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.phys.BlockHitResult

class UseItemOnEvent(
    val player: LocalPlayer,
    val hand: InteractionHand,
    val hitResult: BlockHitResult,
) : Cancellable(), IEvent, IPosting by Companion {
    companion object : EventBus()
}

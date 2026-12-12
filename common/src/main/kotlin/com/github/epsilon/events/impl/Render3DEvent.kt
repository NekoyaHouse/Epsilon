package com.github.epsilon.events.impl

import com.github.epsilon.events.api.EventBus
import com.github.epsilon.events.api.IEvent
import com.github.epsilon.events.api.IPosting
import com.github.epsilon.graphics.render3d.Renderer3D
import com.mojang.blaze3d.vertex.PoseStack

class Render3DEvent(val poseStack: PoseStack, val renderer: Renderer3D, val depthRenderer: Renderer3D) : IEvent,
    IPosting by Companion {
    companion object : EventBus()
}

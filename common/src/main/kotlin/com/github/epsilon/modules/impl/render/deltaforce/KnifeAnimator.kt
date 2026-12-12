package com.github.epsilon.modules.impl.render.deltaforce

internal class KnifeAnimator(
    private val data: KnifeData,
    private val onClipChanged: () -> Unit,
) {
    data class Frame(
        val clip: String,
        val clipTime: Double,
        val loop: Boolean,
        val isActionActive: Boolean,
        val bones: Array<KnifePose>,
        val hands: Array<KnifePose>,
    )

    private var previousBones: Array<KnifePose>? = null
    private var previousHands: Array<KnifePose>? = null
    private var blendBones: Array<KnifePose>? = null
    private var blendHands: Array<KnifePose>? = null

    private var clip: String? = null
    private var mainAction: String? = null
    private var clipTime = 0.0
    private var mainTime = 0.0
    private var lastFrameNanos = 0L
    private var blendStartNanos = 0L
    private var combo = 0

    fun equip(sheathed: Boolean, special: Boolean) {
        val action = if (special && data.hands.containsKey("equip_special")) "equip_special" else "equip"
        triggerAction(action, sheathed)
    }

    fun inspect(sheathed: Boolean, special: Boolean) {
        val action = if (special && data.hands.containsKey("inspect_special")) "inspect_special" else "inspect"
        triggerAction(action, sheathed)
    }

    fun attack(sheathed: Boolean) {
        val idleClip = data.resolveClip("idle", sheathed)
        var attackCount = 0
        while (attackCount < MAX_ATTACK_COMBO) {
            val resolved = data.resolveClip("attack${attackCount + 1}", sheathed)
            if (!data.hands.containsKey(resolved) || resolved == idleClip) break
            attackCount++
        }
        if (attackCount == 0) return
        val index = (combo++ % attackCount) + 1
        triggerAction("attack$index", sheathed)
    }

    fun advance(
        paused: Boolean,
        isMoving: Boolean,
        isSprinting: Boolean,
        smooth: Boolean,
        sprintAnimation: Boolean,
        sheathed: Boolean,
    ): Frame? {
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L || paused) {
            0.0
        } else {
            minOf(MAX_FRAME_DT_SECONDS, (now - lastFrameNanos) * 1e-9)
        }
        lastFrameNanos = now

        val activeAction = mainAction
        if (activeAction != null) {
            mainTime += dt
            val duration = data.hands[activeAction]?.duration ?: 0.0
            if (mainTime >= duration) {
                mainAction = null
                mainTime = 0.0
            }
        }

        val nextClip = mainAction ?: run {
            val movement = when {
                smooth && isMoving -> if (sprintAnimation && isSprinting) "sprint" else "walk"
                else -> "idle"
            }
            data.resolveClip(movement, sheathed)
        }
        if (nextClip != clip) {
            switchClip(nextClip)
        }

        val currentClip = clip ?: return null
        val handTrack = data.hands[currentClip] ?: return null
        val loop = mainAction == null
        clipTime = if (loop) clipTime + dt else mainTime

        val hands = Array(HAND_BONE_COUNT) { index -> handTrack.sample(clipTime, index, loop) }
        val bones = data.firstPerson.samplePoses(data.animations[currentClip], clipTime, loop)
        applyMechanism(currentClip, bones)

        val blend = minOf(1f, (now - blendStartNanos) / BLEND_DURATION_NANOS)
        if (smooth && blend < 1f) {
            val fromBones = blendBones
            if (fromBones != null && fromBones.size == bones.size) {
                for (i in bones.indices) {
                    bones[i] = fromBones[i].mix(bones[i], blend)
                }
            }
            val fromHands = blendHands
            if (fromHands != null && fromHands.size == hands.size) {
                for (i in hands.indices) {
                    hands[i] = fromHands[i].mix(hands[i], blend)
                }
            }
        }

        previousBones = bones
        previousHands = hands
        return Frame(
            clip = currentClip,
            clipTime = clipTime,
            loop = loop,
            isActionActive = mainAction != null,
            bones = bones,
            hands = hands,
        )
    }

    private fun triggerAction(action: String, sheathed: Boolean) {
        val resolved = data.resolveClip(action, sheathed)
        mainAction = resolved
        mainTime = 0.0
        switchClip(resolved)
        clipTime = 0.0
    }

    private fun switchClip(nextClip: String) {
        if (nextClip == clip && mainTime != 0.0) return
        onClipChanged()
        clip = nextClip
        clipTime = 0.0
        blendBones = previousBones
        blendHands = previousHands
        blendStartNanos = System.nanoTime()
    }

    private fun applyMechanism(currentClip: String, poses: Array<KnifePose>) {
        val mechanism = data.mechanism ?: return
        val loopTrack = data.animations[mechanism.loopTrackName] ?: return
        val phase = mechanism.clipPhases[currentClip]?.sample(clipTime) ?: clipTime
        for (boneIndex in mechanism.boneIndices) {
            if (boneIndex in poses.indices) {
                poses[boneIndex] = loopTrack.sample(phase, boneIndex, loop = true)
            }
        }
    }

    companion object {
        private const val HAND_BONE_COUNT = 5
        private const val MAX_ATTACK_COMBO = 8
        private const val MAX_FRAME_DT_SECONDS = 0.1
        private const val BLEND_DURATION_NANOS = 120_000_000f
    }
}

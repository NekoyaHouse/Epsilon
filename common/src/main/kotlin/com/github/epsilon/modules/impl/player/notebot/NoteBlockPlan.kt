package com.github.epsilon.modules.impl.player.notebot

import net.minecraft.core.BlockPos

internal class NoteBlockPlan(
    val scanned: Map<BlockPos, Note>,
    requirements: Set<Note>,
) {
    val blocks = linkedMapOf<Note, BlockPos>()
    val remaining = linkedMapOf<BlockPos, Int>()
    private val batch = ArrayDeque<BlockPos>()

    init {
        val available = scanned.toMutableMap()
        for ([pos, current] in scanned) {
            if (current in requirements && current !in blocks) {
                blocks[current] = pos
                available.remove(pos)
            }
        }
        for (note in requirements) {
            if (note in blocks) continue
            val candidate = available.entries.asSequence()
                .filter { it.value.instrument == note.instrument }
                .minByOrNull { hits(it.value.pitch, note.pitch) } ?: continue
            blocks[note] = candidate.key
            available.remove(candidate.key)
        }
        recheck(scanned::get)
    }

    /** 等待服务器回传后重算，方块失效时中止，避免对替换后的方块继续交互。 */
    fun recheck(read: (BlockPos) -> Note?): Boolean {
        batch.clear()
        remaining.clear()
        for ([target, pos] in blocks) {
            val actual = read(pos) ?: return false
            if (actual.instrument != target.instrument) return false
            val count = hits(actual.pitch, target.pitch)
            if (count != 0) remaining[pos] = count
        }
        return true
    }

    /** 每批轮流调不同的音符盒。等待转向时保持目标，原版交互成功后才扣减次数。 */
    fun nextTarget(limit: Int): BlockPos {
        if (batch.isEmpty()) batch.addAll(remaining.keys.take(limit))
        return batch.first()
    }

    fun recordClick(pos: BlockPos) {
        batch.remove(pos)
        val left = remaining.getValue(pos) - 1
        if (left == 0) remaining.remove(pos) else remaining[pos] = left
    }

    private fun hits(from: Int, to: Int) = (to - from + 25) % 25
}

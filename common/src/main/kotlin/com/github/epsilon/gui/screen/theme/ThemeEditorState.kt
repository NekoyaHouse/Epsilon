package com.github.epsilon.gui.screen.theme

import androidx.compose.runtime.*
import com.github.epsilon.gui.theme.*
import java.awt.Color

/** 在本地草稿中编辑。每次拖动只在释放时产生一条历史记录，取消和界面被替换都不会写回。 */
internal class ThemeEditorState(val initial: ThemeProfile, previous: ThemeProfile? = null) {
    private data class Step(val before: ThemeProfile, val after: ThemeProfile, val role: ThemeRole)

    private val undo = mutableStateListOf<Step>()
    private val redo = mutableStateListOf<Step>()
    private val palettes = mutableMapOf<ThemeKey, MD3ColorScheme>()

    var draft by mutableStateOf(initial)
        private set
    var role by mutableStateOf(ThemeRole.PRIMARY)
        private set
    private var pending by mutableStateOf<Color?>(null)

    init {
        if (previous != null && previous != initial) undo.add(Step(previous, initial, role))
    }

    val key get() = draft.key
    val canUndo get() = undo.isNotEmpty() || pending != null
    val canRedo get() = redo.isNotEmpty() && pending == null

    fun original(key: ThemeKey) = palettes.getOrPut(key) { MD3ColorScheme.create(key.preset, key.mode) }

    private val committed by derivedStateOf { original(key).withOverrides(draft.edits[key].orEmpty()) }

    // 数值框仍在编辑时，恢复按钮和改动计数也应与预览一致。
    val preview by derivedStateOf {
        val color = pending ?: return@derivedStateOf committed
        // 窗口背景默认跟随表面色，以移除当前覆盖后的实际颜色为准。
        val base = committed.withOverrides(committed.overrides - role)
        if (color == base[role]) base else committed.withOverrides(committed.overrides + (role to color))
    }

    val changes get() = preview.overrides
    val currentColor get() = preview[role]

    fun selectRole(next: ThemeRole) {
        finish()
        role = next
    }

    fun select(next: ThemeKey) {
        finish()
        record(draft.copy(key = next))
    }

    fun previewColor(color: Color?) {
        pending = color?.takeUnless { it == committed[role] }
    }

    fun finish() {
        if (pending != null) replace(changes)
    }

    fun resetColor() = replace(changes - role)
    fun resetPalette() = replace(emptyMap())

    private fun replace(colors: RoleColors) {
        pending = null
        val edits = if (colors.isEmpty()) draft.edits - key else draft.edits + (key to colors)
        record(draft.copy(edits = edits))
    }

    private fun record(next: ThemeProfile) {
        if (next == draft) return
        if (undo.size >= 100) undo.removeAt(0)
        undo.add(Step(draft, next, role))
        redo.clear()
        draft = next
    }

    fun undo() {
        finish()
        val step = undo.removeLastOrNull() ?: return
        redo.add(step)
        draft = step.before
        role = step.role
    }

    fun redo() {
        if (pending != null) return
        val step = redo.removeLastOrNull() ?: return
        undo.add(step)
        draft = step.after
        role = step.role
    }
}

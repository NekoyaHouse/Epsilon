package com.github.epsilon.modules.impl.render

import com.github.epsilon.assets.i18n.EpsilonTranslations
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.ChunkOcclusionEvent
import com.github.epsilon.events.impl.ClientTickEvent
import com.github.epsilon.kernel.gameplay.world.BlockRegistryUtils
import com.github.epsilon.managers.NotificationManager
import com.github.epsilon.modules.Category
import com.github.epsilon.modules.Module
import com.github.epsilon.settings.applyWhenRelease
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.phys.shapes.Shapes

object Xray : Module("Xray", Category.RENDER) {

    enum class FluidOpacity {
        None,
        Water,
        Lava,
        Both
    }

    private val whitelist by blockListSetting(
        "Whitelist",
        listOf(
            Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE,
            Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
            Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
            Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
            Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
            Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
            Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
            Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
            Blocks.NETHER_GOLD_ORE, Blocks.NETHER_QUARTZ_ORE, Blocks.ANCIENT_DEBRIS,
        ),
        filter = { it === Blocks.WATER || it === Blocks.LAVA || BlockRegistryUtils.isSelectable(it) },
    ).apply { onChanged = { refreshIfEnabled() } }
    private val opacity by intSetting("Opacity", 25, 0..255, 1, onChanged = { refreshIfEnabled() }).applyWhenRelease()
    private val fluidOpacity by enumSetting("Fluid Opacity", FluidOpacity.Both, onChanged = { refreshIfEnabled() })
    private val exposedOnly by boolSetting("Exposed Only", false, onChanged = { refreshIfEnabled() })

    /** 由加载器在检测到 Iris 后提供，只在客户端主线程查询。 */
    var shaderPackInUse: () -> Boolean = { false }

    /** 区块编译线程只读这一份快照，并通过渲染器传入的区域查询邻居。 */
    @Volatile
    var rules: Rules? = null
        private set

    init {
        onEnable {
            refresh()
        }

        onDisable {
            refresh()
        }

        handler<ChunkOcclusionEvent> { event ->
            event.cancel()
        }

        handler<ClientTickEvent.Pre> {
            if (mc.level != null && shaderPackInUse() != rules?.shaders) refresh()
        }
    }

    private fun refreshIfEnabled() {
        if (isEnabled) refresh()
    }

    private fun refresh() {
        mc.execute {
            val shaders = isEnabled && mc.level != null && shaderPackInUse()
            val warn = shaders && rules?.shaders != true && opacity > 0
            rules = if (isEnabled) Rules(whitelist.toSet(), opacity, fluidOpacity, exposedOnly, shaders) else null
            if (mc.level != null) mc.levelExtractor.allChanged()
            if (warn) NotificationManager.warning(translatedName, EpsilonTranslations.Xray.SHADERS.getTranslatedName())
        }
    }

    class Rules(
        private val whitelist: Set<Block>,
        opacity: Int,
        private val fluidOpacity: FluidOpacity,
        private val exposedOnly: Boolean,
        val shaders: Boolean,
    ) {
        private val alpha = if (shaders) 0 else opacity.coerceIn(0, 255)
        val translucent: Boolean get() = alpha in 1..254

        /** -1 保留原材质，0 跳过绘制，正值替换颜色的 alpha 通道。 */
        fun blockAlpha(level: BlockGetter, pos: BlockPos, state: BlockState): Int =
            if (state.block in whitelist && (!exposedOnly || isExposed(level, pos))) -1 else alpha

        fun fluidAlpha(level: BlockGetter, pos: BlockPos, state: FluidState): Int {
            val affected = when (fluidOpacity) {
                FluidOpacity.None -> false
                FluidOpacity.Water -> state.type === Fluids.WATER
                FluidOpacity.Lava -> state.type === Fluids.LAVA
                FluidOpacity.Both -> state.type === Fluids.WATER || state.type === Fluids.LAVA
            }
            return if (affected) blockAlpha(level, pos, state.createLegacyBlock()) else -1
        }

        private fun isExposed(level: BlockGetter, pos: BlockPos): Boolean {
            val neighbor = BlockPos.MutableBlockPos()
            return Direction.entries.any { !level.getBlockState(neighbor.setWithOffset(pos, it)).isSolidRender }
        }

        fun revealFace(level: BlockGetter, pos: BlockPos, state: BlockState, direction: Direction): Boolean {
            val neighborPos = pos.relative(direction)
            val neighbor = level.getBlockState(neighborPos)
            return neighbor.block !== state.block || !neighbor.isSolidRender || neighbor.getFaceOcclusionShape(direction.opposite) !== Shapes.block() || blockAlpha(
                level,
                neighborPos,
                neighbor
            ) != -1
        }

        fun revealFluidSide(direction: Direction, neighbor: BlockState): Boolean =
            direction.axis.isHorizontal && neighbor.block !in whitelist
    }

}

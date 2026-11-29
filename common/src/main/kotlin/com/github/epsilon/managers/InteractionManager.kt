package com.github.epsilon.managers

import com.github.epsilon.Constants
import com.github.epsilon.events.api.AlwaysListening
import com.github.epsilon.events.api.handler
import com.github.epsilon.events.impl.GameLeftEvent
import com.github.epsilon.events.impl.LevelUpdateEvent
import com.github.epsilon.events.impl.RespawnEvent
import com.github.epsilon.kernel.gameplay.player.SwingMode
import com.github.epsilon.kernel.gameplay.rotation.Rotation
import com.github.epsilon.kernel.gameplay.rotation.RotationPriority
import com.github.epsilon.kernel.jvm.NonNullContext
import com.github.epsilon.kernel.network.NetworkUtils
import com.github.epsilon.modules.Module
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import java.util.function.Function

/**
 * Runs client interactions in descending module priority at the end of PlayerTickEvent.Pre.
 * Each block runs in order as a unit, including any inventory or rotation restoration.
 * Cancelling Pre skips the vanilla player tick. Modules can check the event before recording.
 */
object InteractionManager : AlwaysListening {
    private class Batch(
        val owner: Module,
        val activation: Any,
        val session: Any,
        val priority: Int,
        val context: NonNullContext,
        val block: Interactions.() -> Unit
    )

    private val pending = ArrayList<Batch>()
    @Volatile
    private var session = Any()

    init {
        handler<GameLeftEvent> { clear() }
        handler<LevelUpdateEvent> { clear() }
        handler<RespawnEvent> { clear() }
    }

    /** Records the block itself. Reads and writes inside it happen when the batch runs. */
    context(owner: Module)
    fun recordInteractions(priority: Int = owner.modulePriority, block: Interactions.() -> Unit) {
        val context = currentContext() ?: return
        synchronized(pending) {
            if (owner.isEnabled) pending.add(Batch(owner, owner.interactionActivation, session, priority, context, block))
        }
    }

    /** Runs synchronously on the client thread and returns the result when a world is active. */
    fun <T> executeInteractions(block: Interactions.() -> T): T? {
        val context = currentContext() ?: return null
        return Interactions(context).block()
    }

    internal fun discard(owner: Module) {
        synchronized(pending) { pending.removeAll { it.owner === owner } }
    }

    private fun clear() {
        synchronized(pending) {
            session = Any()
            pending.clear()
        }
    }

    internal fun dispatch() {
        val batches = synchronized(pending) {
            if (pending.isEmpty()) return
            // The sort is stable. Batches recorded during dispatch belong to the next tick.
            pending.sortedByDescending { it.priority }.also { pending.clear() }
        }
        for (batch in batches) {
            val context = currentContext() ?: return
            val origin = batch.context
            if (batch.session !== session || batch.activation !== batch.owner.interactionActivation ||
                !batch.owner.isEnabled || context.player !== origin.player ||
                context.level !== origin.level || context.connection !== origin.connection ||
                context.gameMode !== origin.gameMode
            ) continue
            try {
                Interactions(context).run(batch.block)
            } catch (e: Exception) {
                Constants.LOGGER.error("Interaction batch failed for {}", batch.owner.name, e)
            }
        }
    }

    private fun currentContext(): NonNullContext? {
        val context = NonNullContext.instance ?: return null
        return context.takeIf {
            it.mc.isSameThread && it.mc.player === it.player && it.mc.level === it.level &&
                it.mc.gameMode === it.gameMode && it.mc.connection === it.connection
        }
    }

    enum class SwitchMode {
        /** Leaves the selected hotbar slot in place. */
        Keep,
        /** Restores the previous selection after the block. */
        Restore,
        /** Swaps an inventory item into the selected hotbar slot. */
        Swap,
        /** Uses cursor clicks to exchange items. */
        Move,
        /** Chooses a hotbar destination using vanilla's selection rules. */
        Pick
    }

    /** Packet used to enter a temporary rotation. PosRot uses the tick's position packet. */
    enum class C03Type { PosRot, Rot }

    class Interactions internal constructor(context: NonNullContext) : NonNullContext(
        context.level, context.player, context.connection, context.gameMode, context.hitResult, context.cameraEntity
    ) {
        private var temporaryRotation: Rotation? = null

        fun sendPacket(packet: Packet<*>, bypassEvent: Boolean = false) {
            if (bypassEvent) NetworkUtils.sendPacketNoEvent(packet) else connection.send(packet)
        }

        fun sendSequenced(packet: (Int) -> Packet<*>) {
            level.blockStatePredictionHandler.startPredicting().use { prediction ->
                sendPacket(packet(prediction.currentSequence()))
            }
        }

        fun place(hit: BlockHitResult, hand: InteractionHand = InteractionHand.MAIN_HAND): InteractionResult =
            gameMode.useItemOn(player, hand, hit)

        fun placePacket(hit: BlockHitResult, hand: InteractionHand = InteractionHand.MAIN_HAND) {
            syncSlot()
            sendSequenced { ServerboundUseItemOnPacket(hand, hit, it) }
        }

        fun attack(entity: Entity) = gameMode.attack(player, entity)

        fun attack(entityId: Int) = sendPacket(ServerboundAttackPacket(entityId))

        fun use(hand: InteractionHand = InteractionHand.MAIN_HAND): InteractionResult = gameMode.useItem(player, hand)

        fun swing(
            hand: InteractionHand = InteractionHand.MAIN_HAND,
            mode: SwingMode = SwingMode.Both,
            attack: Boolean = false
        ) {
            if (mode.client) {
                val stack = player.getItemInHand(hand)
                player.swing(hand, if (attack) stack.attackAnimation else stack.interactAnimation, false)
            }
            if (attack && mode.server) sendPacket(ServerboundPunchPacket.INSTANCE)
        }

        fun interact(hit: EntityHitResult, hand: InteractionHand = InteractionHand.MAIN_HAND): InteractionResult =
            gameMode.interact(player, hit.entity, hit, hand)

        fun releaseUse() = gameMode.releaseUsingItem(player)

        fun startDestroy(pos: BlockPos, face: Direction): Boolean = gameMode.startDestroyBlock(pos, face)

        fun continueDestroy(pos: BlockPos, face: Direction): Boolean = gameMode.continueDestroyBlock(pos, face)

        fun stopDestroy() = gameMode.stopDestroyBlock()

        fun destroy(pos: BlockPos): Boolean = gameMode.destroyBlock(pos)

        fun closeContainer() = player.closeContainer()

        fun clickSlot(containerId: Int, slot: Int, button: Int, input: ContainerInput) =
            gameMode.handleContainerInput(containerId, slot, button, input, player)

        fun syncSlot() = gameMode.ensureHasSentCarriedItem()

        fun select(slot: Int, sync: Boolean = true) {
            if (slot == Inventory.SLOT_OFFHAND) return
            player.inventory.selectedSlot = slot
            if (sync) syncSlot()
        }

        /**
         * Switches for the lifetime of [block]. Inventory modes use vanilla container clicks
         * so subsequent use and attack see the switched item locally as well.
         */
        fun <T> switch(slot: Int, mode: SwitchMode = SwitchMode.Restore, block: Interactions.() -> T): T? {
            val restore = beginSwitch(slot, mode) ?: return null
            return try {
                block()
            } finally {
                restore()
            }
        }

        /** Provides a restoration callback for interactions that span ticks. */
        internal fun beginSwitch(slot: Int, mode: SwitchMode): (() -> Unit)? {
            val inventory = player.inventory
            val original = inventory.selectedSlot
            if (slot == Inventory.SLOT_OFFHAND || slot == original) return {}
            if (slot !in 0 until Inventory.INVENTORY_SIZE) return null
            val origin = session
            if (mode == SwitchMode.Keep || mode == SwitchMode.Restore) {
                if (!Inventory.isHotbarSlot(slot)) return null
                select(slot)
                return {
                    if (mode == SwitchMode.Restore && isCurrent(origin) && inventory.selectedSlot == slot) select(original)
                }
            }

            val menu = player.inventoryMenu
            if (player.containerMenu !== menu || !menu.carried.isEmpty) return null
            val source = menu.slots.indexOfFirst { it.container === inventory && it.containerSlot == slot }
            if (source < 0) return null
            val destination = if (mode == SwitchMode.Pick) inventory.suitableHotbarSlot else original
            val destinationSlot = menu.slots.indexOfFirst {
                it.container === inventory && it.containerSlot == destination
            }
            if (destinationSlot < 0) return null
            val move = mode == SwitchMode.Move &&
                !ItemStack.isSameItemSameComponents(inventory.getItem(slot), inventory.getItem(destination))
            fun swap() {
                if (move && menu.carried.isEmpty) {
                    clickSlot(menu.containerId, source, 0, ContainerInput.PICKUP)
                    clickSlot(menu.containerId, destinationSlot, 0, ContainerInput.PICKUP)
                    clickSlot(menu.containerId, source, 0, ContainerInput.PICKUP)
                } else {
                    clickSlot(menu.containerId, source, destination, ContainerInput.SWAP)
                }
            }
            if (slot != destination) swap()
            select(destination)
            return {
                if (isCurrent(origin)) {
                    if (slot != destination && player.containerMenu === menu) swap()
                    if (inventory.selectedSlot == destination) select(original)
                }
            }
        }

        private fun isCurrent(origin: Any): Boolean =
            session === origin && mc.isSameThread && mc.player === player && mc.level === level &&
                mc.gameMode === gameMode && mc.connection === connection

        /** Requests managed rotation and updates the local raycast if the request is accepted. */
        fun silentRotate(
            rotation: Rotation?,
            rotationSpeed: Double,
            priority: RotationPriority = RotationPriority.Medium,
            raytrace: Function<Rotation, Boolean>? = null
        ): Boolean = RotationManager.setInteractionRotation(rotation, rotationSpeed, raytrace, priority)

        /**
         * Sends [rotation] (the managed angle by default), runs [block], and restores the previous angle
         * even when the block throws. Nested scopes restore the enclosing angle.
         * The restore packet only changes rotation because 26.3 accepts one position packet per client tick.
         */
        fun <T> c03Rotate(
            type: C03Type,
            rotation: Rotation = RotationManager.getRotation(),
            block: Interactions.() -> T
        ): T {
            val enclosing = temporaryRotation
            val restore = enclosing ?: Rotation(player.yRot, player.xRot)
            val origin = session
            val target = Rotation(rotation.yaw, rotation.pitch)
            val packet = when (type) {
                C03Type.PosRot -> ServerboundMovePlayerPacket.PosRot(
                    player.position(), target.yaw, target.pitch, player.onGround(), player.horizontalCollision
                )
                C03Type.Rot -> ServerboundMovePlayerPacket.Rot(
                    target.yaw, target.pitch, player.onGround(), player.horizontalCollision
                )
            }
            sendPacket(packet)
            temporaryRotation = target
            return try {
                block()
            } finally {
                temporaryRotation = enclosing
                if (isCurrent(origin)) {
                    sendPacket(
                        ServerboundMovePlayerPacket.Rot(
                            restore.yaw, restore.pitch, player.onGround(), player.horizontalCollision
                        )
                    )
                }
            }
        }
    }
}

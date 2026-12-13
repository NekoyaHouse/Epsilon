package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.accounts.Account
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.util.UndashedUuid
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.model.Model
import net.minecraft.client.model.geom.EntityModelSet
import net.minecraft.client.model.geom.ModelLayers
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.core.UUIDUtil
import net.minecraft.world.entity.player.PlayerModelType
import net.minecraft.world.entity.player.PlayerSkin
import net.minecraft.world.item.component.ResolvableProfile
import java.util.concurrent.CompletableFuture
import kotlin.math.roundToInt
import kotlin.math.sin

internal class AccountPreview {
    private class WalkingModel(root: ModelPart) : Model.Simple(root, RenderTypes::entityTranslucent) {
        private val leftArm = root.getChild("left_arm")
        private val rightArm = root.getChild("right_arm")
        private val leftLeg = root.getChild("left_leg")
        private val rightLeg = root.getChild("right_leg")

        override fun setupAnim(state: net.minecraft.util.Unit) {
            val stride = sin(System.nanoTime() * 5.4e-9).toFloat()
            leftLeg.xRot = stride * 0.47f
            rightLeg.xRot = -leftLeg.xRot
            rightArm.xRot = stride * 0.34f
            leftArm.xRot = -rightArm.xRot
        }
    }

    private var models: EntityModelSet? = null
    private var wide: WalkingModel? = null
    private var slim: WalkingModel? = null
    private var profileId: String? = null
    private var lookup: CompletableFuture<PlayerSkin>? = null

    private fun skinFor(account: Account<*>): PlayerSkin {
        val id = account.cache.uuid
        if (profileId != id) {
            profileId = id
            val uuid = if (id.isBlank()) null else runCatching { UndashedUuid.fromStringLenient(id) }.getOrNull()
            lookup = uuid?.let {
                val fallback = DefaultPlayerSkin.get(it)
                mc.playerSkinRenderCache().lookup(ResolvableProfile.createUnresolved(it))
                    .handle { result, _ -> result?.orElse(null)?.playerSkin() ?: fallback }
            }
        }
        return lookup?.getNow(DefaultPlayerSkin.getDefaultSkin())
            ?: DefaultPlayerSkin.get(UUIDUtil.createOfflinePlayerUUID(account.username))
    }

    fun draw(graphics: GuiGraphicsExtractor, account: Account<*>, area: UiRect) {
        val set = mc.entityModels
        if (models !== set) {
            models = set
            wide = null
            slim = null
        }
        val skin = skinFor(account)
        val model = if (skin.model() == PlayerModelType.SLIM) {
            slim ?: WalkingModel(set.bakeLayer(ModelLayers.PLAYER_SLIM)).also { slim = it }
        } else {
            wide ?: WalkingModel(set.bakeLayer(ModelLayers.PLAYER)).also { wide = it }
        }

        val x0 = LuminRenderSystem.toMinecraftGuiX(area.x.toDouble()).roundToInt()
        val y0 = LuminRenderSystem.toMinecraftGuiY(area.y.toDouble()).roundToInt()
        val x1 = LuminRenderSystem.toMinecraftGuiX(area.right().toDouble()).roundToInt()
        val y1 = LuminRenderSystem.toMinecraftGuiY(area.bottom().toDouble()).roundToInt()
        if (x1 <= x0 || y1 <= y0) return
        graphics.skin(model, skin.body().texturePath(), 0.97f * (y1 - y0) / 2.125f, -6f, 24f, -1.0625f, x0, y0, x1, y1)
    }
}

package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.Constants
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.types.MicrosoftAccount
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.github.epsilon.kernel.network.Http
import com.github.epsilon.managers.AsyncManager
import com.google.common.cache.Cache
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.util.UndashedUuid
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.texture.ExternalTextureProvider
import net.minecraft.client.renderer.texture.TextureResources
import net.minecraft.core.ClientAsset
import net.minecraft.resources.Identifier
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.core.Holder
import net.minecraft.core.UUIDUtil
import net.minecraft.core.component.DataComponentMap
import net.minecraft.core.component.DataComponents
import net.minecraft.core.component.PatchedDataComponentMap
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.PlayerModelType
import net.minecraft.world.entity.player.PlayerSkin
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.item.equipment.Equippable
import net.minecraft.world.item.equipment.EquipmentAssets
import net.minecraft.world.entity.EntityTypes
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.concurrent.CompletableFuture
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal class AccountPreview {
    private var profileId: String? = null
    private var lookup: CompletableFuture<PlayerSkin>? = null
    private var lastSkin: PlayerSkin = DefaultPlayerSkin.getDefaultSkin()
    private var rotationX = -6f
    private var rotationY = 24f
    private var elytraStack: ItemStack? = null
    private var uploadedSkin: PlayerSkin? = null
    private var uploadedOwner: String? = null
    private var uploadedRevision = -1
    private var uploadCount = 0
    private val capeTextures = HashMap<String, ClientAsset.Texture>()
    private val capePending = HashSet<String>()
    private val capeFailed = HashSet<String>()
    private var capeSerial = 0
    private var localCapeOwner: String? = null
    private var localCapeUrl: String? = null

    private fun elytra(): ItemStack? {
        elytraStack?.let { return it }
        val stack = runCatching {
            val equippable = Equippable.builder(EquipmentSlot.CHEST)
                .setAsset(EquipmentAssets.ELYTRA)
                .setDamageOnHurt(false)
                .build()
            val components = PatchedDataComponentMap(
                DataComponentMap.builder()
                    .set(DataComponents.EQUIPPABLE, equippable)
                    .build()
            )
            val type = ItemStack::class.java
            val ctor = type.declaredConstructors.firstOrNull {
                it.parameterCount == 3 &&
                    it.parameterTypes[0] == Holder::class.java &&
                    it.parameterTypes[1] == Int::class.javaPrimitiveType &&
                    it.parameterTypes[2] == PatchedDataComponentMap::class.java
            } ?: error("ItemStack constructor not found")
            ctor.isAccessible = true
            ctor.newInstance(Items.ELYTRA.builtInRegistryHolder(), 1, components) as ItemStack
        }.onFailure {
            Constants.LOGGER.warn("Failed to create elytra preview stack", it)
        }.getOrNull()
        if (stack != null) elytraStack = stack
        return stack
    }

    fun rotate(dx: Float, dy: Float) {
        rotationX = (rotationX + dy * ROTATION_SENSITIVITY).coerceIn(-ROTATION_LIMIT, ROTATION_LIMIT)
        rotationY += dx * ROTATION_SENSITIVITY
    }

    fun invalidate() {
        profileId = null
        lookup = null
        lastSkin = DefaultPlayerSkin.getDefaultSkin()
        uploadedSkin = null
        uploadedOwner = null
        uploadedRevision = -1
        clearCacheFields(mc.playerSkinRenderCache(), "renderInfoCache", "defaultSkinCache")
        clearCacheFields(mc.services().profileResolver(), "profileCacheByName", "profileCacheById")
        clearCacheFields(mc.getSkinManager(), "skinCache")
    }

    private fun clearCacheFields(target: Any, vararg names: String) {
        runCatching {
            val type = target.javaClass
            for (name in names) {
                val field = runCatching { type.getDeclaredField(name) }.getOrNull() ?: continue
                field.isAccessible = true
                val value = field.get(target) as? Cache<*, *> ?: continue
                value.invalidateAll()
            }
        }
    }

    private fun skinFor(account: Account<*>): PlayerSkin = applyCape(account, baseSkinFor(account))

    private fun applyCape(account: Account<*>, base: PlayerSkin): PlayerSkin {
        val microsoft = account as? MicrosoftAccount ?: return base
        if (!microsoft.hasCapesCache) return base
        val owner = account.cache.uuid.ifBlank { "offline:" + account.username }
        if (localCapeOwner != owner) {
            localCapeOwner = owner
            localCapeUrl = null
        }
        val url = microsoft.capes.firstOrNull { it.active }?.url
        val shown = if (url == null) {
            localCapeUrl = null
            null
        } else {
            val texture = capeTexture(url)
            if (texture != null) {
                localCapeUrl = url
                texture
            } else {
                localCapeUrl?.let { capeTextures[it] }
            }
        }
        return PlayerSkin.insecure(base.body(), shown, null, base.model())
    }

    private fun capeTexture(url: String): ClientAsset.Texture? {
        capeTextures[url]?.let { return it }
        if (capeFailed.contains(url)) return null
        if (capePending.add(url)) {
            AsyncManager.execute {
                val target = if (url.startsWith("http://")) "https://" + url.substring(7) else url
                val bytes = runCatching { Http.get(target).sendInputStream()?.use { it.readBytes() } }.getOrNull()
                mc.execute {
                    capePending.remove(url)
                    val texture = bytes?.let { registerCapeTexture(url, it) }
                    if (texture != null) capeTextures[url] = texture else capeFailed.add(url)
                }
            }
        }
        return null
    }

    private fun registerCapeTexture(url: String, png: ByteArray): ClientAsset.Texture? = runCatching {
        val image = NativeImage.read(png)
        try {
            if (image.width <= 0 || image.height <= 0) return@runCatching null
            val id = Identifier.fromNamespaceAndPath(
                "epsilon",
                "cape/" + (++capeSerial) + "_" + Integer.toHexString(url.hashCode())
            )
            val resources = TextureResources.from2dImage({ "epsilon-cape" }, image)
            mc.textureManager.registerProvider(id, ExternalTextureProvider(resources))
            ClientAsset.DownloadedTexture(id, "epsilon-cape")
        } finally {
            image.close()
        }
    }.onFailure {
        Constants.LOGGER.warn("Failed to build cape preview texture", it)
    }.getOrNull()

    private fun baseSkinFor(account: Account<*>): PlayerSkin {
        val rawUuid = account.cache.uuid
        val id = rawUuid.ifBlank { "offline:" + account.username }
        if (profileId != id) {
            profileId = id
            val uuid = if (rawUuid.isBlank()) null else runCatching { UndashedUuid.fromStringLenient(rawUuid) }.getOrNull()
            lastSkin = if (uuid != null) DefaultPlayerSkin.get(uuid)
            else DefaultPlayerSkin.get(UUIDUtil.createOfflinePlayerUUID(account.username))
            lookup = uuid?.let {
                val fallback = DefaultPlayerSkin.get(it)
                mc.playerSkinRenderCache().lookup(ResolvableProfile.createUnresolved(it))
                    .handle { result, _ -> result?.orElse(null)?.playerSkin() ?: fallback }
            }
        }
        val ready = lookup?.getNow(null)
        if (ready != null) lastSkin = ready
        val png = account.cache.uploadedSkinPng
        if (png != null) {
            val revision = account.cache.uploadedSkinRevision
            val stale = uploadedOwner != id || uploadedRevision != revision || uploadedSkin == null ||
                (uploadedSkin?.cape() == null && lastSkin.cape() != null)
            if (stale) {
                val built = buildUploadedSkin(id, png)
                if (built != null) {
                    uploadedSkin = built
                    uploadedOwner = id
                    uploadedRevision = revision
                }
            }
            uploadedSkin?.let { return it }
        }
        return lastSkin
    }

    private fun buildUploadedSkin(id: String, png: ByteArray): PlayerSkin? = runCatching {
        var image = NativeImage.read(png)
        try {
            if (image.width == 64 && image.height == 32) {
                val expanded = NativeImage(64, 64, true)
                expanded.copyFrom(image)
                image.close()
                image = expanded
                image.fillRect(0, 32, 64, 32, 0)
                image.copyRect(4, 16, 16, 32, 4, 4, true, false)
                image.copyRect(8, 16, 16, 32, 4, 4, true, false)
                image.copyRect(0, 20, 24, 32, 4, 12, true, false)
                image.copyRect(4, 20, 16, 32, 4, 12, true, false)
                image.copyRect(8, 20, 8, 32, 4, 12, true, false)
                image.copyRect(12, 20, 16, 32, 4, 12, true, false)
                image.copyRect(44, 16, -8, 32, 4, 4, true, false)
                image.copyRect(48, 16, -8, 32, 4, 4, true, false)
                image.copyRect(40, 20, 0, 32, 4, 12, true, false)
                image.copyRect(44, 20, -8, 32, 4, 12, true, false)
                image.copyRect(48, 20, -16, 32, 4, 12, true, false)
                image.copyRect(52, 20, -8, 32, 4, 12, true, false)
            }
            if (image.width < 64 || image.height < 64) return@runCatching null
            val textureId = Identifier.fromNamespaceAndPath("epsilon", "uploaded_skin/" + (++uploadCount) + "_" + id.take(8))
            val resources = TextureResources.from2dImage({ "epsilon-uploaded-skin" }, image)
            mc.textureManager.registerProvider(textureId, ExternalTextureProvider(resources))
            val body = ClientAsset.DownloadedTexture(textureId, "epsilon-upload")
            PlayerSkin.insecure(body, lastSkin.cape(), lastSkin.elytra(), PlayerModelType.WIDE)
        } finally {
            image.close()
        }
    }.onFailure {
        Constants.LOGGER.warn("Failed to build uploaded skin preview", it)
    }.getOrNull()

    fun draw(graphics: GuiGraphicsExtractor, account: Account<*>, area: UiRect, elytra: Boolean = false) {
        val skin = skinFor(account)
        val x0 = LuminRenderSystem.toMinecraftGuiX(area.x.toDouble()).roundToInt()
        val y0 = LuminRenderSystem.toMinecraftGuiY(area.y.toDouble()).roundToInt()
        val x1 = LuminRenderSystem.toMinecraftGuiX(area.right().toDouble()).roundToInt()
        val y1 = LuminRenderSystem.toMinecraftGuiY(area.bottom().toDouble()).roundToInt()
        if (x1 <= x0 || y1 <= y0) return

        val state = AvatarRenderState()
        val dimensions = EntityTypes.PLAYER.getDimensions()
        state.boundingBoxWidth = dimensions.width()
        state.boundingBoxHeight = dimensions.height()
        state.eyeHeight = dimensions.eyeHeight()
        state.skin = skin
        state.showCape = true
        state.bodyRot = 180f + rotationY
        val phase = (System.nanoTime() * 8.1e-9).toFloat()
        state.ageInTicks = 0f
        state.walkAnimationPos = phase
        state.walkAnimationSpeed = 0.34f
        state.capeLean = 10f
        state.capeFlap = sin(phase * 2.6f) * 4f
        state.capeLean2 = 0f
        state.elytraRotX = (PI / 12).toFloat()
        state.elytraRotY = 0f
        state.elytraRotZ = (-PI / 12).toFloat()
        if (elytra && skin.cape() != null) {
            elytra()?.let { state.chestEquipment = it }
        }

        val size = 0.45f * (y1 - y0)
        val pivotY = state.boundingBoxHeight * 0.5f
        val pitch = Math.toRadians(rotationX.toDouble()).toFloat()
        val translation = Vector3f(
            0f,
            state.boundingBoxHeight / 2f + 0.0625f - pivotY * (1f - cos(pitch)),
            -pivotY * sin(pitch)
        )
        val rotation = Quaternionf().rotateZ(PI.toFloat()).mul(Quaternionf().rotateX(pitch))
        graphics.entity(state, size, translation, rotation, null, x0, y0, x1, y1)
    }

    private companion object {
        private const val ROTATION_SENSITIVITY = 2.5f
        private const val ROTATION_LIMIT = 50f
    }
}

package com.github.epsilon.gui.screen.accounts

import com.github.epsilon.Constants
import com.github.epsilon.accounts.Account
import com.github.epsilon.accounts.LocalProfileTextures
import com.github.epsilon.accounts.types.MicrosoftAccount
import com.github.epsilon.graphics.LuminRenderSystem
import com.github.epsilon.gui.lib.UiRect
import com.github.epsilon.kernel.MinecraftWrapper.mc
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.util.UndashedUuid
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.texture.ExternalTextureProvider
import net.minecraft.client.renderer.texture.TextureResources
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.core.ClientAsset
import net.minecraft.core.Holder
import net.minecraft.core.UUIDUtil
import net.minecraft.core.component.DataComponentMap
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.PlayerModelType
import net.minecraft.world.entity.player.PlayerSkin
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.item.equipment.EquipmentAssets
import net.minecraft.world.item.equipment.Equippable
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal class AccountPreview(private val startNanos: Long = System.nanoTime()) {
    private data class RegisteredTexture(
        val id: Identifier,
        val resources: TextureResources,
        val asset: ClientAsset.Texture,
    ) {
        fun release() {
            try {
                mc.textureManager.release(id)
            } catch (_: Throwable) {
            }
            try {
                resources.close()
            } catch (_: Throwable) {
            }
        }
    }

    private var profileId: String? = null
    private var lookup: CompletableFuture<PlayerSkin?>? = null
    private var lookupStartedAt = 0L
    private var lookupRetryAt = 0L
    private var lookupAttempts = 0
    private var lastSkin: PlayerSkin = DefaultPlayerSkin.getDefaultSkin()
    private var rotationX = -6f
    private var rotationY = 24f

    private val elytraStack: ItemStack by lazy {
        val equippable = Equippable.builder(EquipmentSlot.CHEST)
            .setAsset(EquipmentAssets.ELYTRA)
            .setDamageOnHurt(false)
            .build()
        val components = DataComponentMap.builder()
            .set(DataComponents.EQUIPPABLE, equippable)
            .build()
        ItemStack(Holder.direct(Items.ELYTRA, components), 1)
    }

    private var uploadedSkin: PlayerSkin? = null
    private var uploadedTexture: RegisteredTexture? = null
    private var uploadedOwner: String? = null
    private var uploadedRevision = -1
    private var uploadCount = 0

    private val capeTextures = HashMap<String, RegisteredTexture>()
    private val capePending = HashSet<String>()
    private val capeFailed = HashSet<String>()
    private var capeSerial = 0
    private var localCapeOwner: String? = null
    private var localCapeUrl: String? = null
    private var closed = false

    fun rotate(dx: Float, dy: Float) {
        rotationX = (rotationX + dy * ROTATION_SENSITIVITY).coerceIn(-ROTATION_LIMIT, ROTATION_LIMIT)
        rotationY += dx * ROTATION_SENSITIVITY
    }

    fun invalidate() {
        profileId = null
        lookup = null
        lookupStartedAt = 0L
        lookupRetryAt = 0L
        lookupAttempts = 0
        lastSkin = DefaultPlayerSkin.getDefaultSkin()
        clearUploadedSkin()
        clearLookupCaches()
    }

    private fun clearLookupCaches() {
        LocalProfileTextures.invalidateCaches(mc.playerSkinRenderCache(), "renderInfoCache", "defaultSkinCache")
        LocalProfileTextures.invalidateCaches(mc.services().profileResolver(), "profileCacheByName", "profileCacheById")
        LocalProfileTextures.invalidateCaches(mc.getSkinManager(), "skinCache")
    }

    fun close() {
        closed = true
        clearUploadedSkin()
        capeTextures.values.forEach { it.release() }
        capeTextures.clear()
        capePending.clear()
        capeFailed.clear()
        localCapeOwner = null
        localCapeUrl = null
    }

    private fun clearUploadedSkin() {
        uploadedTexture?.release()
        uploadedTexture = null
        uploadedSkin = null
        uploadedOwner = null
        uploadedRevision = -1
    }

    private fun skinFor(account: Account): PlayerSkin = applyCape(account, baseSkinFor(account))

    private fun applyCape(account: Account, base: PlayerSkin): PlayerSkin {
        val microsoft = account as? MicrosoftAccount ?: return base
        if (!microsoft.hasCapesCache) return base
        val owner = account.cache.uuid.ifBlank { "offline:${account.username}" }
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
                localCapeUrl?.let { capeTextures[it]?.asset }
            }
        }
        return PlayerSkin.insecure(base.body(), shown, null, base.model())
    }

    private fun capeTexture(url: String): ClientAsset.Texture? {
        capeTextures[url]?.let { return it.asset }
        if (capeFailed.contains(url)) return null
        if (capePending.add(url)) {
            CapeTextures.requestBytes(url) { bytes ->
                if (closed) return@requestBytes
                capePending.remove(url)
                val registered = bytes?.let { registerCapeTexture(url, it) }
                if (registered != null) capeTextures[url] = registered else capeFailed.add(url)
            }
        }
        return null
    }

    private fun registerCapeTexture(url: String, png: ByteArray): RegisteredTexture? = runCatching {
        val image = NativeImage.read(png)
        try {
            if (image.width <= 0 || image.height <= 0) return@runCatching null
            val id = Identifier.fromNamespaceAndPath(
                "epsilon",
                "cape/${++capeSerial}_${Integer.toHexString(url.hashCode())}",
            )
            val resources = TextureResources.from2dImage({ "epsilon-cape" }, image)
            mc.textureManager.registerProvider(id, ExternalTextureProvider(resources))
            RegisteredTexture(id, resources, ClientAsset.DownloadedTexture(id, "epsilon-cape"))
        } finally {
            image.close()
        }
    }.onFailure {
        Constants.LOGGER.warn("Failed to build cape preview texture", it)
    }.getOrNull()

    private fun refreshSkinLookup(uuid: UUID) {
        val now = System.currentTimeMillis()
        val current = lookup
        if (current == null) {
            startLookup(uuid, now)
            return
        }
        val ready = runCatching { current.getNow(null) }.getOrNull()
        if (ready != null) {
            lastSkin = ready
            lookupAttempts = 0
            return
        }
        if (!current.isDone && now - lookupStartedAt < LOOKUP_TIMEOUT_MS) return
        if (now < lookupRetryAt) return
        clearLookupCaches()
        lookupAttempts++
        startLookup(uuid, now)
    }

    private fun startLookup(uuid: UUID, now: Long) {
        lookupStartedAt = now
        lookupRetryAt = now + (LOOKUP_RETRY_DELAY_MS shl lookupAttempts.coerceAtMost(3))
        lookup = mc.playerSkinRenderCache().lookup(ResolvableProfile.createUnresolved(uuid))
            .handle { result, _ -> result?.orElse(null)?.playerSkin() }
    }

    private fun baseSkinFor(account: Account): PlayerSkin {
        val rawUuid = account.cache.uuid
        val id = rawUuid.ifBlank { "offline:${account.username}" }
        val uuid =
            if (rawUuid.isBlank()) null else runCatching { UndashedUuid.fromStringLenient(rawUuid) }.getOrNull()
        if (profileId != id) {
            profileId = id
            lastSkin = if (uuid != null) DefaultPlayerSkin.get(uuid)
            else DefaultPlayerSkin.get(UUIDUtil.createOfflinePlayerUUID(account.username))
            lookup = null
            lookupStartedAt = 0L
            lookupRetryAt = 0L
            lookupAttempts = 0
        }
        if (uuid != null) refreshSkinLookup(uuid)
        val png = account.cache.uploadedSkinPng
        if (png != null) {
            val revision = account.cache.uploadedSkinRevision
            val stale = uploadedOwner != id || uploadedRevision != revision || uploadedSkin == null ||
                    (uploadedSkin?.cape() == null && lastSkin.cape() != null)
            if (stale) {
                val built = buildUploadedSkin(id, png)
                if (built != null) {
                    uploadedTexture?.release()
                    uploadedTexture = built.first
                    uploadedSkin = built.second
                    uploadedOwner = id
                    uploadedRevision = revision
                }
            }
            uploadedSkin?.let { return it }
        }
        return lastSkin
    }

    private fun buildUploadedSkin(id: String, png: ByteArray): Pair<RegisteredTexture, PlayerSkin>? = runCatching {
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
            val textureId = Identifier.fromNamespaceAndPath("epsilon", "uploaded_skin/${++uploadCount}_${id.take(8)}")
            val resources = TextureResources.from2dImage({ "epsilon-uploaded-skin" }, image)
            mc.textureManager.registerProvider(textureId, ExternalTextureProvider(resources))
            val body = ClientAsset.DownloadedTexture(textureId, "epsilon-upload")
            val registered = RegisteredTexture(textureId, resources, body)
            val skin = PlayerSkin.insecure(body, lastSkin.cape(), lastSkin.elytra(), PlayerModelType.WIDE)
            registered to skin
        } finally {
            image.close()
        }
    }.onFailure {
        Constants.LOGGER.warn("Failed to build uploaded skin preview", it)
    }.getOrNull()

    fun draw(graphics: GuiGraphicsExtractor, account: Account, area: UiRect, elytra: Boolean = false) {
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
        val animation = sampleAnimation(System.nanoTime())
        state.ageInTicks = 0f
        state.walkAnimationPos = animation.walkAnimationPos
        state.walkAnimationSpeed = 0.34f
        state.capeLean = 10f
        state.capeFlap = animation.capeFlap
        state.capeLean2 = 0f
        state.elytraRotX = (PI / 12).toFloat()
        state.elytraRotY = 0f
        state.elytraRotZ = (-PI / 12).toFloat()
        if (elytra && skin.cape() != null) {
            state.chestEquipment = elytraStack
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

    internal data class AnimationSample(
        val walkAnimationPos: Float,
        val capeFlap: Float,
    )

    internal fun sampleAnimation(nowNanos: Long): AnimationSample {
        val elapsedSeconds = (nowNanos - startNanos).coerceAtLeast(0L) * 1e-9
        val phase = elapsedSeconds * WALK_PHASE_SPEED
        val walkPos = (phase % WALK_CYCLE_PERIOD).toFloat()
        val capeFlap = (sin((phase * CAPE_FLAP_FREQUENCY) % TAU) * CAPE_FLAP_AMPLITUDE).toFloat()
        return AnimationSample(
            walkAnimationPos = walkPos,
            capeFlap = capeFlap,
        )
    }

    private companion object {
        private const val ROTATION_SENSITIVITY = 2.5f
        private const val ROTATION_LIMIT = 50f
        private const val TAU = 2.0 * PI
        private const val WALK_PHASE_SPEED = 8.1

        // Matches HumanoidModel.setupAnim's 0.6662F factor so walkAnimationPos wraps seamlessly.
        private const val WALK_CYCLE_PERIOD = TAU / 0.6662f
        private const val CAPE_FLAP_FREQUENCY = 2.6
        private const val CAPE_FLAP_AMPLITUDE = 4.0
        private const val LOOKUP_RETRY_DELAY_MS = 2000L
        private const val LOOKUP_TIMEOUT_MS = 10000L
    }
}

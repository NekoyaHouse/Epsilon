package com.github.epsilon.modules.impl.render.deltaforce

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

class KnifeData private constructor(
    val type: KnifeType,
    val assetRoot: Path,
    val weaponRoot: Path,
    val texturesDir: Path,
    val soundsDir: Path,
    val firstPerson: KnifeModel,
    val world: KnifeModel,
    val animations: Map<String, KnifeAnimationTrack>,
    val worldAnimations: Map<String, KnifeAnimationTrack>,
    val hands: Map<String, KnifeAnimationTrack>,
    val playback: PlaybackConfig,
    val soundManifest: SoundManifest,
    val mechanism: MechanismConfig?,
    val grip: GripConfig,
    val gripAdjustments: GripAdjustments,
    val materialEffects: Map<String, MaterialEffectConfig>,
    val props: List<KnifeProp>,
) {
    val id: String
        get() = type.id

    fun resolveClip(action: String, sheathed: Boolean): String {
        if (type.supportsSheathed && sheathed) {
            val sheathedKey = "sheathed_$action"
            if (hands.containsKey(sheathedKey)) return sheathedKey
            if (action.startsWith("attack") && hands.containsKey("sheathed_idle")) return "sheathed_idle"
        }
        if (hands.containsKey(action)) return action
        return if (hands.containsKey("idle")) "idle" else hands.keys.first()
    }

    fun materialEffect(material: String): MaterialEffectConfig =
        materialEffects[material] ?: MaterialEffectConfig.DEFAULT

    fun resolveTexture(material: String): Path? {
        val builtin = texturesDir.resolve("shaderpack/.builtin/$material.png")
        if (Files.isRegularFile(builtin)) return builtin

        val bound = materialEffects[material]?.baseTextureName
        val candidates = buildList {
            if (!bound.isNullOrBlank()) add("$bound.png")
            add("$material.png")
            add("${material}_blade.png")
            add("blade.png")
        }
        for (fileName in candidates) {
            val candidate = texturesDir.resolve(fileName)
            if (Files.isRegularFile(candidate)) return candidate
        }
        return null
    }

    fun resolveEmissionTexture(material: String): Path? {
        val candidate = texturesDir.resolve("shaderpack/.builtin/${material}_fx.png")
        return candidate.takeIf { Files.isRegularFile(it) }
    }

    fun allModels(): List<KnifeModel> = buildList(props.size + 2) {
        add(firstPerson)
        add(world)
        for (prop in props) {
            add(prop.model)
        }
    }

    companion object {
        private const val ASSET_NAMESPACE_DIR = "assets/blockdelta"

        fun load(cacheDirectory: Path, type: KnifeType, angelVariant: Boolean): KnifeData {
            val assetRoot = cacheDirectory.resolve(ASSET_NAMESPACE_DIR)
            val weaponRoot = assetRoot.resolve("weapon/${type.id}")
            val texturesDir = assetRoot.resolve("textures/weapon/${type.id}")
            val soundsDir = assetRoot.resolve("sounds/weapon/${type.id}")

            val variantSuffix = if (type.hasAngelVariant && !angelVariant) "_normal" else ""
            val firstPerson = KnifeBinaryReader.readModel(weaponRoot.resolve("first_person$variantSuffix.bin"))
            val world = KnifeBinaryReader.readModel(weaponRoot.resolve("world$variantSuffix.bin"))
            val animations = KnifeBinaryReader.readBoneTracks(
                weaponRoot.resolve("animations.bin"),
                firstPerson.bones.size,
            )
            val worldAnimationsPath = weaponRoot.resolve("third_person_animations.bin")
            val worldAnimations = if (Files.exists(worldAnimationsPath)) {
                KnifeBinaryReader.readBoneTracks(worldAnimationsPath, world.bones.size)
            } else {
                emptyMap()
            }
            val hands = KnifeBinaryReader.readHandTracks(weaponRoot.resolve("hands.bin"))
            if (hands.isEmpty()) {
                throw IOException("Knife hand animations are empty: ${type.id}")
            }

            val playback = KnifeConfigParser.parsePlayback(
                KnifeConfigParser.readJsonObject(weaponRoot.resolve("playback.json")),
            )
            val soundManifest = KnifeConfigParser.parseSoundManifest(
                KnifeConfigParser.readJsonObject(weaponRoot.resolve("sounds-manifest.json")),
            )
            val mechanism = KnifeConfigParser.parseMechanism(
                KnifeConfigParser.readJsonObject(weaponRoot.resolve("mechanism.json")),
                firstPerson.bones,
            )
            val grip = KnifeConfigParser.parseGrip(
                KnifeConfigParser.readJsonObject(weaponRoot.resolve("grip.json")),
            )
            val gripAdjustments = KnifeConfigParser.parseGripAdjustments(
                KnifeConfigParser.readJsonObject(weaponRoot.resolve("first_person_grip.json")),
            )
            val materialEffects = KnifeConfigParser.parseMaterialEffects(
                KnifeConfigParser.readJsonObject(weaponRoot.resolve("effects.json")),
            )
            val props = loadProps(weaponRoot)

            return KnifeData(
                type = type,
                assetRoot = assetRoot,
                weaponRoot = weaponRoot,
                texturesDir = texturesDir,
                soundsDir = soundsDir,
                firstPerson = firstPerson,
                world = world,
                animations = animations,
                worldAnimations = worldAnimations,
                hands = hands,
                playback = playback,
                soundManifest = soundManifest,
                mechanism = mechanism,
                grip = grip,
                gripAdjustments = gripAdjustments,
                materialEffects = materialEffects,
                props = props,
            )
        }

        private fun loadProps(weaponRoot: Path): List<KnifeProp> {
            val definitions = KnifeConfigParser.readJsonObject(weaponRoot.resolve("props.json"))
            val propsObj = definitions.getAsJsonObject("props") ?: return emptyList()
            val props = ArrayList<KnifeProp>(propsObj.size())
            for (element in propsObj.asMap().values) {
                val info = element.asJsonObject
                val directory = weaponRoot.resolve(info.get("resourceRoot").asString).normalize()
                if (!directory.startsWith(weaponRoot)) {
                    throw IOException("Invalid prop path")
                }
                val model = KnifeBinaryReader.readModel(directory.resolve("model.bin"))
                val animations = KnifeBinaryReader.readBoneTracks(
                    directory.resolve("animations.bin"),
                    model.bones.size,
                )
                val clipWindows = KnifeConfigParser.parsePropClipWindows(info.getAsJsonObject("clips"))
                props.add(KnifeProp(model, animations, clipWindows))
            }
            return props
        }
    }
}

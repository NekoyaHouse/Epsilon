package com.github.epsilon.modules.impl.render.deltaforce

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.joml.Vector3f
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

data class TimeWindow(
    val start: Double,
    val end: Double,
) {
    fun contains(time: Double): Boolean = time in start..end
}

data class SoundMarker(
    val start: Double,
    val end: Double?,
    val event: String?,
    val stopOnSequenceExit: Boolean,
)

data class PlaybackConfig(
    val weaponFov: Float,
    val soundMarkersByClip: Map<String, List<SoundMarker>>,
) {
    fun soundMarkers(clip: String): List<SoundMarker> = soundMarkersByClip[clip].orEmpty()
}

data class SoundManifest(
    val samplesByEvent: Map<String, List<String>>,
) {
    fun samplesFor(event: String): List<String> = samplesByEvent[event].orEmpty()
}

class PhaseCurve(
    private val sampleRate: Double,
    private val phases: DoubleArray,
) {
    fun sample(time: Double): Double {
        if (phases.isEmpty()) return time
        val at = (time * sampleRate).coerceIn(0.0, (phases.size - 1).toDouble())
        val from = at.toInt()
        val to = minOf(phases.size - 1, from + 1)
        val fraction = at - from
        return phases[from] * (1.0 - fraction) + phases[to] * fraction
    }
}

class MechanismConfig(
    val loopTrackName: String,
    val boneIndices: IntArray,
    val clipPhases: Map<String, PhaseCurve>,
)

data class GripConfig(
    val rightPalmOffset: Vector3f,
    val leftPalmOffset: Vector3f,
    val rightPalmLength: Float,
    val leftPalmLength: Float,
) {
    fun palmOffset(right: Boolean): Vector3f = if (right) rightPalmOffset else leftPalmOffset

    fun palmLength(right: Boolean): Float = if (right) rightPalmLength else leftPalmLength
}

data class NearGripAdjustment(
    val reference: Vector3f,
    val fullDistance: Float,
    val releaseDistance: Float,
    val offset: Vector3f,
)

sealed interface GripSegment {
    val start: Double
    val end: Double
    val fade: Double

    fun sampleOffset(time: Double): Vector3f

    data class Constant(
        override val start: Double,
        override val end: Double,
        override val fade: Double,
        val offset: Vector3f,
    ) : GripSegment {
        override fun sampleOffset(time: Double): Vector3f = Vector3f(offset)
    }

    class Sampled(
        override val start: Double,
        override val end: Double,
        override val fade: Double,
        private val times: DoubleArray,
        private val offsets: Array<Vector3f>,
    ) : GripSegment {
        override fun sampleOffset(time: Double): Vector3f {
            if (offsets.isEmpty()) return Vector3f()
            if (offsets.size == 1) return Vector3f(offsets[0])
            var first = 0
            var last = offsets.size - 1
            while (last - first > 1) {
                val middle = (first + last) ushr 1
                if (time < times[middle]) last = middle else first = middle
            }
            val t0 = times[first]
            val t1 = times[last]
            val blend = if (t1 > t0) ((time - t0) / (t1 - t0)).coerceIn(0.0, 1.0).toFloat() else 0f
            return Vector3f(offsets[first]).lerp(offsets[last], blend)
        }
    }
}

data class GripAdjustments(
    val leftHandScale: Float,
    val rightNearGrip: NearGripAdjustment?,
    val leftNearGrip: NearGripAdjustment?,
    val rightClipSegments: Map<String, List<GripSegment>>,
    val leftClipSegments: Map<String, List<GripSegment>>,
) {
    fun nearGrip(right: Boolean): NearGripAdjustment? = if (right) rightNearGrip else leftNearGrip

    fun clipSegments(clip: String, right: Boolean): List<GripSegment> {
        val map = if (right) rightClipSegments else leftClipSegments
        return map[clip] ?: map[clip.removePrefix("sheathed_")].orEmpty()
    }
}

data class MaterialEffectConfig(
    val translucent: Boolean = false,
    val baseAlphaIsOpacity: Boolean = true,
    val baseTextureName: String? = null,
) {
    companion object {
        val DEFAULT = MaterialEffectConfig()
    }
}

internal object KnifeConfigParser {

    private const val MAX_JSON_BYTES = 8L shl 20
    private const val DEFAULT_WEAPON_FOV = 85f
    private const val DEFAULT_PALM_LENGTH = 0.1037836f

    private val DEFAULT_RIGHT_PALM_OFFSET = Vector3f(-0.07459683f, -0.01210031f, 0.01639169f)
    private val DEFAULT_LEFT_PALM_OFFSET = Vector3f(0.07459683f, 0.01210031f, -0.01639187f)
    private val VALID_SAMPLE_ID_REGEX = Regex("[a-zA-Z0-9_-]+")

    fun readJsonObject(path: Path): JsonObject {
        if (!Files.isRegularFile(path)) return JsonObject()
        if (Files.size(path) > MAX_JSON_BYTES) {
            throw IOException("JSON asset too large: ${path.fileName}")
        }
        Files.newBufferedReader(path).use { reader ->
            return JsonParser.parseReader(reader).asJsonObject
        }
    }

    fun parsePlayback(json: JsonObject): PlaybackConfig {
        val weaponFov = json.get("weaponFov")?.asFloat ?: DEFAULT_WEAPON_FOV
        val clips = json.getAsJsonObject("clips")
        val markersByClip = LinkedHashMap<String, List<SoundMarker>>()
        if (clips != null) {
            for ((clipName, element) in clips.entrySet()) {
                val clipObj = element.asJsonObject
                val markerArray = clipObj.getAsJsonArray("soundMarkers") ?: continue
                val markers = ArrayList<SoundMarker>(markerArray.size())
                for (item in markerArray) {
                    val obj = item.asJsonObject
                    markers.add(
                        SoundMarker(
                            start = obj.get("start").asDouble,
                            end = obj.get("end")?.asDouble,
                            event = obj.get("event")?.asString,
                            stopOnSequenceExit = obj.get("stopOnSequenceExit")?.asBoolean ?: true,
                        ),
                    )
                }
                markersByClip[clipName] = markers
            }
        }
        return PlaybackConfig(weaponFov, markersByClip)
    }

    fun parseSoundManifest(json: JsonObject): SoundManifest {
        val events = json.getAsJsonObject("events") ?: return SoundManifest(emptyMap())
        val map = LinkedHashMap<String, List<String>>()
        for ((eventName, element) in events.entrySet()) {
            val eventObj = element.asJsonObject
            val sampleArray = eventObj.getAsJsonArray("sampleIds") ?: continue
            val validSamples = sampleArray
                .map { it.asString }
                .filter { VALID_SAMPLE_ID_REGEX.matches(it) }
            if (validSamples.isNotEmpty()) {
                map[eventName] = validSamples
            }
        }
        return SoundManifest(map)
    }

    fun parseMechanism(json: JsonObject, bones: Array<KnifeBone>): MechanismConfig? {
        val boneArray = json.getAsJsonArray("bones") ?: return null
        val loopTrackName = json.get("loop")?.asString ?: return null
        val boneNames = boneArray.mapTo(HashSet()) { it.asString }
        val indices = bones.indices.filter { bones[it].name in boneNames }.toIntArray()
        if (indices.isEmpty()) return null

        val clipPhases = LinkedHashMap<String, PhaseCurve>()
        val clips = json.getAsJsonObject("clips")
        if (clips != null) {
            for ((clipName, element) in clips.entrySet()) {
                val timing = element.asJsonObject
                val phaseArray = timing.getAsJsonArray("phase") ?: continue
                if (phaseArray.isEmpty) continue
                val sampleRate = timing.get("sampleRate").asDouble
                val phases = DoubleArray(phaseArray.size()) { index -> phaseArray.get(index).asDouble }
                clipPhases[clipName] = PhaseCurve(sampleRate, phases)
            }
        }
        return MechanismConfig(loopTrackName, indices, clipPhases)
    }

    fun parseGrip(json: JsonObject): GripConfig {
        val rightPalm = json.getAsJsonObject("right")
            ?.getAsJsonArray("palmOffset")
            ?.toVector3f()
            ?: Vector3f(DEFAULT_RIGHT_PALM_OFFSET)
        val leftPalm = json.getAsJsonObject("left")
            ?.getAsJsonArray("palmOffset")
            ?.toVector3f()
            ?: Vector3f(DEFAULT_LEFT_PALM_OFFSET)
        val rightLength = json.get("rightPalmLengthMeters")?.asFloat ?: DEFAULT_PALM_LENGTH
        val leftLength = json.get("leftPalmLengthMeters")?.asFloat ?: DEFAULT_PALM_LENGTH
        return GripConfig(rightPalm, leftPalm, rightLength, leftLength)
    }

    fun parseGripAdjustments(json: JsonObject): GripAdjustments = GripAdjustments(
        leftHandScale = json.get("leftHandScale")?.asFloat ?: 1f,
        rightNearGrip = json.getAsJsonObject("nearGrip")?.let(::parseNearGrip),
        leftNearGrip = json.getAsJsonObject("leftNearGrip")?.let(::parseNearGrip),
        rightClipSegments = parseClipSegments(json.getAsJsonObject("clips")),
        leftClipSegments = parseClipSegments(json.getAsJsonObject("leftClips")),
    )

    fun parsePropClipWindows(clips: JsonObject?): Map<String, TimeWindow> {
        if (clips == null) return emptyMap()
        val windows = LinkedHashMap<String, TimeWindow>(clips.size())
        for ((clipName, element) in clips.entrySet()) {
            val timing = element.asJsonObject
            windows[clipName] = TimeWindow(timing.get("start").asDouble, timing.get("end").asDouble)
        }
        return windows
    }

    fun parseMaterialEffects(json: JsonObject): Map<String, MaterialEffectConfig> {
        val materials = json.getAsJsonObject("materials") ?: return emptyMap()
        val result = LinkedHashMap<String, MaterialEffectConfig>(materials.size())
        for ((materialName, element) in materials.entrySet()) {
            if (!element.isJsonObject) continue
            val obj = element.asJsonObject
            val bindings = obj.getAsJsonObject("bindings")
            val baseTexture = bindings?.get("blade")?.takeIf { it.isJsonPrimitive }?.asString
            result[materialName] = MaterialEffectConfig(
                translucent = obj.get("translucent")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false,
                baseAlphaIsOpacity = obj.get("baseAlphaIsOpacity")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true,
                baseTextureName = baseTexture,
            )
        }
        return result
    }

    private fun parseNearGrip(obj: JsonObject): NearGripAdjustment = NearGripAdjustment(
        reference = obj.getAsJsonArray("reference").toVector3f(),
        fullDistance = obj.get("fullDistance").asFloat,
        releaseDistance = obj.get("releaseDistance").asFloat,
        offset = obj.getAsJsonArray("offset").toVector3f(),
    )

    private fun parseClipSegments(tracks: JsonObject?): Map<String, List<GripSegment>> {
        if (tracks == null) return emptyMap()
        val result = LinkedHashMap<String, List<GripSegment>>(tracks.size())
        for ((clipName, element) in tracks.entrySet()) {
            val array = element.asJsonArray
            val segments = ArrayList<GripSegment>(array.size())
            for (item in array) {
                val obj = item.asJsonObject
                val start = obj.get("start").asDouble
                val end = obj.get("end").asDouble
                val fade = obj.get("fade").asDouble
                val offsetArray = obj.getAsJsonArray("offset")
                if (offsetArray != null) {
                    segments.add(GripSegment.Constant(start, end, fade, offsetArray.toVector3f()))
                } else {
                    val sampleArray = obj.getAsJsonArray("samples") ?: continue
                    if (sampleArray.isEmpty) continue
                    val times = DoubleArray(sampleArray.size())
                    val offsets = Array(sampleArray.size()) { index ->
                        val sampleObj = sampleArray.get(index).asJsonObject
                        times[index] = sampleObj.get("time").asDouble
                        sampleObj.getAsJsonArray("offset").toVector3f()
                    }
                    segments.add(GripSegment.Sampled(start, end, fade, times, offsets))
                }
            }
            result[clipName] = segments
        }
        return result
    }

    private fun JsonArray.toVector3f(): Vector3f =
        Vector3f(get(0).asFloat, get(1).asFloat, get(2).asFloat)
}

package com.github.epsilon.kernel.render.bedrock;

import com.github.epsilon.Constants;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.resources.Identifier;
import org.joml.Quaternionf;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Embedded DeltaForce Melee Pack (delta_wt) asset registry and lazy model/animation/display-transform cache.
 * Bundles TACZ's default movement animations ({@code idle}, {@code walk_*}, {@code run_hold}) as fallback
 * and per-knife {@code display/melee/*.json} third-person hand transforms — zero external mod dependencies.
 */
public final class DeltaForceMeleePack {
    public static final String NAMESPACE = "delta_wt";
    private static final String DEFAULT_MOVEMENT_ANIM_PATH = "/assets/" + NAMESPACE + "/animations/melee/tacz_default.animation.json";
    private static final float DEG_TO_RAD = (float) (Math.PI / 180.0);

    public enum KnifeType {
        Mercy("mercy", true, false),
        Shadowkiller("shadowkiller", true, false),
        Polaris("polaris", true, false),
        SilenceFD("silencefd", false, false),
        ThieveSea("thieve_sea", true, false),
        CobraVanguard("cobra_vanguard", true, true),
        TreasureKN("treasure_kn", true, false),
        Quenching("quenching", true, false),
        Annihil("annihil", true, true),
        Executor("executor", true, true),
        NullAnnihil("null_annihil", true, true),
        Heishang("heishang", true, true);

        public final String id;
        public final boolean hasDraw1;
        public final boolean hasInspect1;

        KnifeType(String id, boolean hasDraw1, boolean hasInspect1) {
            this.id = id;
            this.hasDraw1 = hasDraw1;
            this.hasInspect1 = hasInspect1;
        }

        public Identifier textureId() {
            return Identifier.fromNamespaceAndPath(NAMESPACE, "textures/melee/" + id + "_uv.png");
        }

        public String geoResourcePath() {
            return "/assets/" + NAMESPACE + "/geo_models/melee/" + id + "_geo.json";
        }

        public String animationResourcePath() {
            return "/assets/" + NAMESPACE + "/animations/melee/" + id + ".animation.json";
        }

        public String displayResourcePath() {
            return "/assets/" + NAMESPACE + "/display/melee/" + id + ".json";
        }
    }

    /**
     * Exact vanilla Minecraft {@code ItemTransform} representation parsed from {@code display/melee/<id>.json}.
     * Translation is stored in block units (JSON 1/16-block units already divided by 16).
     */
    public record DisplayTransform(
            float rx, float ry, float rz,
            float tx, float ty, float tz,
            float sx, float sy, float sz
    ) {
        public static final DisplayTransform IDENTITY = new DisplayTransform(0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f);

        /**
         * Applies this transform to {@code poseStack} matching MC 26.3 {@code ItemTransform.apply(boolean, Pose)}.
         */
        public void apply(boolean leftHand, PoseStack poseStack, float extraScale) {
            float dir = leftHand ? -1f : 1f;
            poseStack.translate(dir * tx, ty, tz);
            if (rx != 0f || ry != 0f || rz != 0f) {
                poseStack.rotate(new Quaternionf().rotationXYZ(
                        rx * DEG_TO_RAD,
                        (dir * ry) * DEG_TO_RAD,
                        (dir * rz) * DEG_TO_RAD
                ));
            }
            float fsx = sx * extraScale;
            float fsy = sy * extraScale;
            float fsz = sz * extraScale;
            if (fsx != 1f || fsy != 1f || fsz != 1f) {
                poseStack.scale(fsx, fsy, fsz);
            }
            poseStack.translate(-0.5f, -0.5f, -0.5f);
        }
    }

    public record LoadedKnife(
            KnifeType type,
            BedrockModel model,
            Map<String, BedrockAnimation> animations,
            Identifier texture,
            DisplayTransform thirdPersonRight,
            DisplayTransform thirdPersonLeft
    ) {
    }

    private static final Map<KnifeType, LoadedKnife> CACHE = new EnumMap<>(KnifeType.class);
    private static Map<String, BedrockAnimation> defaultMovementAnims = null;

    private DeltaForceMeleePack() {
    }

    public static synchronized LoadedKnife get(KnifeType type) {
        if (type == null || type == KnifeType.Heishang) return null;
        LoadedKnife cached = CACHE.get(type);
        if (cached != null) return cached;

        try {
            BedrockModel model = loadModel(type.geoResourcePath());
            Map<String, BedrockAnimation> mergedAnims = new LinkedHashMap<>(getDefaultMovementAnimations());
            mergedAnims.putAll(loadAnimations(type.animationResourcePath()));
            DisplayTransform[] tp = loadThirdPersonTransforms(type.displayResourcePath());

            LoadedKnife loaded = new LoadedKnife(
                    type,
                    model,
                    Collections.unmodifiableMap(mergedAnims),
                    type.textureId(),
                    tp[0],
                    tp[1]
            );
            CACHE.put(type, loaded);
            return loaded;
        } catch (Throwable t) {
            Constants.LOGGER.error("[DeltaForceMelee] Failed to load knife '{}'", type.id, t);
            return null;
        }
    }

    public static synchronized void clearCache() {
        CACHE.clear();
        defaultMovementAnims = null;
    }

    private static Map<String, BedrockAnimation> getDefaultMovementAnimations() {
        if (defaultMovementAnims != null) return defaultMovementAnims;
        try {
            defaultMovementAnims = loadAnimations(DEFAULT_MOVEMENT_ANIM_PATH);
        } catch (Throwable t) {
            Constants.LOGGER.warn("[DeltaForceMelee] Could not load default movement animations: {}", t.getMessage());
            defaultMovementAnims = Map.of();
        }
        return defaultMovementAnims;
    }

    private static BedrockModel loadModel(String resourcePath) throws Exception {
        try (InputStream in = DeltaForceMeleePack.class.getResourceAsStream(resourcePath)) {
            if (in == null) throw new IllegalStateException("Missing embedded geo resource: " + resourcePath);
            try (InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return BedrockModel.parse(r);
            }
        }
    }

    private static Map<String, BedrockAnimation> loadAnimations(String resourcePath) throws Exception {
        try (InputStream in = DeltaForceMeleePack.class.getResourceAsStream(resourcePath)) {
            if (in == null) throw new IllegalStateException("Missing embedded animation resource: " + resourcePath);
            try (InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return BedrockAnimation.parseAll(r);
            }
        }
    }

    private static DisplayTransform[] loadThirdPersonTransforms(String resourcePath) {
        DisplayTransform right = DisplayTransform.IDENTITY;
        DisplayTransform left = DisplayTransform.IDENTITY;
        try (InputStream in = DeltaForceMeleePack.class.getResourceAsStream(resourcePath)) {
            if (in == null) return new DisplayTransform[]{right, left};
            try (InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
                if (root.has("transforms") && root.get("transforms").isJsonObject()) {
                    JsonObject tr = root.getAsJsonObject("transforms");
                    if (tr.has("thirdperson_righthand") && tr.get("thirdperson_righthand").isJsonObject()) {
                        right = parseDisplayTransform(tr.getAsJsonObject("thirdperson_righthand"));
                    }
                    if (tr.has("thirdperson_lefthand") && tr.get("thirdperson_lefthand").isJsonObject()) {
                        left = parseDisplayTransform(tr.getAsJsonObject("thirdperson_lefthand"));
                    } else {
                        left = right;
                    }
                }
            }
        } catch (Throwable t) {
            Constants.LOGGER.warn("[DeltaForceMelee] Failed parsing display transforms '{}': {}", resourcePath, t.getMessage());
        }
        return new DisplayTransform[]{right, left};
    }

    private static DisplayTransform parseDisplayTransform(JsonObject obj) {
        float[] rot = readVec3(obj, "rotation", 0f, 0f, 0f);
        float[] trans = readVec3(obj, "translation", 0f, 0f, 0f);
        float[] scl = readVec3(obj, "scale", 1f, 1f, 1f);
        // Clamp translation to MC's [-5, 5] block range (same as ItemTransform deserializer)
        float tx = Math.max(-5f, Math.min(5f, trans[0] / 16f));
        float ty = Math.max(-5f, Math.min(5f, trans[1] / 16f));
        float tz = Math.max(-5f, Math.min(5f, trans[2] / 16f));
        return new DisplayTransform(rot[0], rot[1], rot[2], tx, ty, tz, scl[0], scl[1], scl[2]);
    }

    private static float[] readVec3(JsonObject obj, String key, float dx, float dy, float dz) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) return new float[]{dx, dy, dz};
        JsonArray arr = obj.getAsJsonArray(key);
        if (arr.size() < 3) return new float[]{dx, dy, dz};
        return new float[]{arr.get(0).getAsFloat(), arr.get(1).getAsFloat(), arr.get(2).getAsFloat()};
    }
}

package com.github.epsilon.kernel.render.bedrock;

import com.github.epsilon.Constants;
import com.github.epsilon.kernel.render.bedrock.DeltaForceMeleePack.DisplayTransform;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelType;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Self-contained high-precision skinned-mesh renderer, 60Hz binary animation player,
 * 0.1.5 native hand grip calibrator, red self-lit blade trail, and audio cue engine
 * for 「三角洲 · 黑伤」 ({@code delta_heishang:heishang}) on MC 26.3 — zero external mod dependencies.
 */
public final class HeishangRenderer {
    public static final String NAMESPACE = "delta_heishang";
    private static final int MESH_MAGIC = 1213418801;
    private static final int MOTION_MAGIC = 1213415729;
    private static final int TRAIL_SEGMENTS = 18;
    private static final int FULL_BRIGHT = 0x00F000F0;
    private static final float PI = (float) Math.PI;

    private static final Identifier TRAIL_TEXTURE_RAW = Identifier.fromNamespaceAndPath(NAMESPACE, "textures/effect/blade_trail.png");

    // ---- Linear GPU texture wrapper (eliminates NEAREST aliasing on 2048x2048 textures) ----

    private static final class LinearDynamicTexture extends DynamicTexture {
        LinearDynamicTexture(String label, NativeImage pixels) {
            super(() -> label, pixels);
            this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        }
    }

    // ---- Binary Asset Data Structures ----

    public record SkinnedMesh(int material, float[] vertices, int[] joints, int[] indices) {
    }

    public record AudioCue(float time, String event, boolean stop) {
    }

    public static final class BoneTransform {
        public final Vector3f p = new Vector3f();
        public final Quaternionf q = new Quaternionf();
        public final Vector3f s = new Vector3f(1f, 1f, 1f);
        private final Quaternionf otherQ = new Quaternionf();
        private final Vector3f targetV = new Vector3f();

        BoneTransform copyFrom(BoneTransform src) {
            p.set(src.p);
            q.set(src.q);
            s.set(src.s);
            return this;
        }

        void read(float[] data, int i0, int i1, float alpha) {
            p.set(data[i0], data[i0 + 1], data[i0 + 2])
                    .lerp(targetV.set(data[i1], data[i1 + 1], data[i1 + 2]), alpha);
            q.set(data[i0 + 3], data[i0 + 4], data[i0 + 5], data[i0 + 6]);
            otherQ.set(data[i1 + 3], data[i1 + 4], data[i1 + 5], data[i1 + 6]);
            q.slerp(otherQ, alpha).normalize();
            s.set(data[i0 + 7], data[i0 + 8], data[i0 + 9])
                    .lerp(targetV.set(data[i1 + 7], data[i1 + 8], data[i1 + 9]), alpha);
        }

        void mixFrom(BoneTransform from, float progress) {
            float inv = 1f - progress;
            p.lerp(from.p, inv);
            s.lerp(from.s, inv);
            q.slerp(from.q, inv).normalize();
        }

        Matrix4f toMatrix(Matrix4f out) {
            return out.translationRotateScale(p, q, s);
        }
    }

    public static final class MotionClip {
        public final int count;
        public final int bones;
        public final float duration;
        public final float rate;
        final float[] data;

        MotionClip(DataInputStream in) throws IOException {
            if (in.readInt() != MOTION_MAGIC) throw new IOException("Invalid Heishang motion header");
            this.count = in.readInt();
            this.bones = in.readInt();
            this.duration = in.readFloat();
            this.rate = in.readFloat();
            if (count < 1 || count > 10000 || bones < 1 || bones > 256) {
                throw new IOException("Invalid Heishang motion size: count=" + count + " bones=" + bones);
            }
            this.data = readFloats(in, count * bones * 10);
        }

        public void sample(float timeSec, BoneTransform[] out) {
            float f = Math.max(0f, Math.min(count - 1f, timeSec * rate));
            int f0 = (int) f;
            int f1 = Math.min(f0 + 1, count - 1);
            float alpha = f - f0;
            int stride = bones * 10;
            int base0 = f0 * stride;
            int base1 = f1 * stride;
            for (int b = 0; b < bones; b++) {
                int off = b * 10;
                out[b].read(data, base0 + off, base1 + off, alpha);
            }
        }

        public void sampleBone(float timeSec, int boneIndex, BoneTransform out) {
            float f = Math.max(0f, Math.min(count - 1f, timeSec * rate));
            int f0 = (int) f;
            int f1 = Math.min(f0 + 1, count - 1);
            float alpha = f - f0;
            int i0 = (f0 * bones + boneIndex) * 10;
            int i1 = (f1 * bones + boneIndex) * 10;
            out.read(data, i0, i1, alpha);
        }
    }

    public static final class Assets {
        public final int joints;
        public final List<SkinnedMesh> meshes = new ArrayList<>();
        public final List<Identifier> rawMaterials = new ArrayList<>();
        public final Map<String, MotionClip> clips = new LinkedHashMap<>();
        public final Map<String, List<AudioCue>> audio = new HashMap<>();
        public final DisplayTransform thirdPersonRight;
        public final DisplayTransform thirdPersonLeft;

        Assets() throws IOException {
            try (DataInputStream in = open("mesh/heishang.bin")) {
                if (in.readInt() != MESH_MAGIC) throw new IOException("Invalid Heishang mesh header");
                this.joints = in.readInt();
                int meshCount = in.readInt();
                if (joints < 1 || joints > 256 || meshCount < 1 || meshCount > 64) {
                    throw new IOException("Invalid Heishang mesh size");
                }
                for (int m = 0; m < meshCount; m++) {
                    int mat = in.readInt();
                    int vCount = in.readInt();
                    int iCount = in.readInt();
                    if (vCount < 1 || vCount > 1_000_000 || iCount < 1 || iCount > 3_000_000) {
                        throw new IOException("Invalid Heishang mesh bounds");
                    }
                    float[] verts = readFloats(in, vCount * 12);
                    int[] jIdx = new int[vCount * 4];
                    for (int i = 0; i < jIdx.length; i++) {
                        int j = in.readInt();
                        if (j < 0 || j >= joints) throw new IOException("Invalid Heishang joint index: " + j);
                        jIdx[i] = j;
                    }
                    int[] idx = new int[iCount];
                    for (int i = 0; i < iCount; i++) {
                        int vi = in.readInt();
                        if (vi < 0 || vi >= vCount) throw new IOException("Invalid Heishang vertex index: " + vi);
                        idx[i] = vi;
                    }
                    meshes.add(new SkinnedMesh(mat, verts, jIdx, idx));
                }
            }

            JsonArray mats = readJson("mesh/materials.json").getAsJsonArray();
            for (JsonElement el : mats) {
                Identifier id = Identifier.tryParse(el.getAsString());
                if (id != null) rawMaterials.add(id);
            }

            JsonObject catalog = readJson("motion/catalog.json").getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : catalog.entrySet()) {
                try (DataInputStream in = open("motion/" + entry.getKey() + ".bin")) {
                    MotionClip clip = new MotionClip(in);
                    if (clip.bones != joints + 2) {
                        throw new IOException("Heishang rig size mismatch for clip " + entry.getKey());
                    }
                    clips.put(entry.getKey(), clip);
                }
            }

            JsonObject audioObj = readJson("motion/audio.json").getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : audioObj.entrySet()) {
                List<AudioCue> list = new ArrayList<>();
                for (JsonElement ce : entry.getValue().getAsJsonArray()) {
                    JsonObject co = ce.getAsJsonObject();
                    list.add(new AudioCue(
                            co.get("time").getAsFloat(),
                            co.get("event").getAsString(),
                            co.get("stop").getAsBoolean()
                    ));
                }
                audio.put(entry.getKey(), list);
            }

            DisplayTransform[] tp = loadDisplayTransforms();
            this.thirdPersonRight = tp[0];
            this.thirdPersonLeft = tp[1];
        }

        BoneTransform[] createRig() {
            BoneTransform[] rig = new BoneTransform[joints + 2];
            for (int i = 0; i < rig.length; i++) rig[i] = new BoneTransform();
            return rig;
        }

        private static DisplayTransform[] loadDisplayTransforms() {
            DisplayTransform right = new DisplayTransform(0f, 0f, 0f, 0f, 3f / 16f, 0f, 1f, 1f, 1f);
            DisplayTransform left = right;
            try {
                JsonObject root = readJson("display/melee/heishang.json").getAsJsonObject();
                if (root.has("transforms") && root.get("transforms").isJsonObject()) {
                    JsonObject tr = root.getAsJsonObject("transforms");
                    if (tr.has("thirdperson_righthand") && tr.get("thirdperson_righthand").isJsonObject()) {
                        right = parseTransform(tr.getAsJsonObject("thirdperson_righthand"));
                    }
                    if (tr.has("thirdperson_lefthand") && tr.get("thirdperson_lefthand").isJsonObject()) {
                        left = parseTransform(tr.getAsJsonObject("thirdperson_lefthand"));
                    } else {
                        left = right;
                    }
                }
            } catch (Throwable ignored) {
            }
            return new DisplayTransform[]{right, left};
        }

        private static DisplayTransform parseTransform(JsonObject obj) {
            float[] rot = readVec3(obj, "rotation", 0f, 0f, 0f);
            float[] trans = readVec3(obj, "translation", 0f, 0f, 0f);
            float[] scl = readVec3(obj, "scale", 1f, 1f, 1f);
            return new DisplayTransform(rot[0], rot[1], rot[2], trans[0] / 16f, trans[1] / 16f, trans[2] / 16f, scl[0], scl[1], scl[2]);
        }

        private static float[] readVec3(JsonObject obj, String key, float dx, float dy, float dz) {
            if (!obj.has(key) || !obj.get(key).isJsonArray()) return new float[]{dx, dy, dz};
            JsonArray arr = obj.getAsJsonArray(key);
            if (arr.size() < 3) return new float[]{dx, dy, dz};
            return new float[]{arr.get(0).getAsFloat(), arr.get(1).getAsFloat(), arr.get(2).getAsFloat()};
        }
    }

    private static DataInputStream open(String relPath) throws IOException {
        String full = "/assets/" + NAMESPACE + "/" + relPath;
        InputStream in = HeishangRenderer.class.getResourceAsStream(full);
        if (in == null) throw new IOException("Missing embedded Heishang resource: " + full);
        return new DataInputStream(new BufferedInputStream(in, 32768));
    }

    private static JsonElement readJson(String relPath) throws IOException {
        try (DataInputStream in = open(relPath);
             InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(r);
        }
    }

    private static float[] readFloats(DataInputStream in, int count) throws IOException {
        float[] out = new float[count];
        for (int i = 0; i < count; i++) {
            float f = in.readFloat();
            if (!Float.isFinite(f)) throw new IOException("Non-finite float in Heishang asset");
            out[i] = f;
        }
        return out;
    }

    // ---- Preclassified Render Mesh Buffer (Zero Per-Frame Allocations) ----

    private static final class RenderMesh {
        final SkinnedMesh mesh;
        final float[] transformed; // stride 8: px, py, pz, nx, ny, nz, u, v
        final int[] rigidBones;    // >= 0 if single-bone weight==1, else -1

        RenderMesh(SkinnedMesh mesh) {
            this.mesh = mesh;
            float[] verts = mesh.vertices();
            int[] joints = mesh.joints();
            int vCount = verts.length / 12;
            this.transformed = new float[vCount * 8];
            this.rigidBones = new int[vCount];
            Arrays.fill(this.rigidBones, -1);

            for (int v = 0; v < vCount; v++) {
                int vBase = v * 12;
                int singleBone = -1;
                boolean rigid = true;
                for (int k = 0; k < 4; k++) {
                    float w = verts[vBase + 8 + k];
                    if (w < 1e-6f) continue;
                    if (singleBone >= 0 || w != 1f) {
                        rigid = false;
                        break;
                    }
                    singleBone = joints[v * 4 + k];
                }
                if (rigid) rigidBones[v] = singleBone;
                // Pre-copy static UV coordinates once
                transformed[v * 8 + 6] = verts[vBase + 6];
                transformed[v * 8 + 7] = verts[vBase + 7];
            }
        }
    }

    // ---- Exact 0.1.5 Native Hand Grip Fit & Arm Calibration ----

    private static final class GripFit {
        private final Matrix4f handMatrix = new Matrix4f();
        private final Matrix4f knifeMatrix = new Matrix4f();
        private final Matrix4f localKnife = new Matrix4f();
        private final Vector3f direction = new Vector3f();
        private final Vector3f target = new Vector3f();
        private final Vector3f palm = new Vector3f();
        private final Vector3f palmAxis = new Vector3f(0f, 1f, 0f);
        private final Quaternionf correction = new Quaternionf();

        void correctGrip(BoneTransform hand, BoneTransform blade, BoneTransform out) {
            out.copyFrom(hand);
            hand.toMatrix(handMatrix);
            blade.toMatrix(knifeMatrix);

            knifeMatrix.invert(localKnife).transformPosition(hand.p, palm);
            float clampedY = Math.max(-0.11f, Math.min(0.12f, palm.y));
            float dist = palm.distance(target.set(0f, clampedY, 0f));
            float w = Math.max(0f, Math.min(1f, (0.1f - dist) / 0.035f));
            w = w * w * (3f - 2f * w);
            if (w == 0f) return;

            handMatrix.invert(localKnife).mul(knifeMatrix);
            localKnife.transformDirection(direction.set(0f, 1f, 0f)).normalize();
            correction.rotationTo(palmAxis, direction);
            correction.set(correction.x, -correction.y, -correction.z, correction.w);

            out.q.mul(correction).normalize().slerp(hand.q, 1f - w);
            knifeMatrix.transformPosition(target.set(0f, -0.105f, 0f));
            out.p.lerp(target, w);
        }
    }

    // Precomputed [slim:0..1][handIdx:0=right,1=left] inner calibration matrices (camera-space arm -> PlayerModel arm)
    private static final Matrix4f[][] HAND_CALIBRATION = new Matrix4f[2][2];

    static {
        for (int slim = 0; slim < 2; slim++) {
            for (int handIdx = 0; handIdx < 2; handIdx++) {
                float dir = handIdx == 0 ? -1f : 1f;
                float xOff = dir * (slim == 1 ? 0.5f : 1.0f) / 16f;
                // Equivalent to rotateZ(PI) * NativeHands.calibration(handIdx, slim==1) * rotateZ(PI)
                HAND_CALIBRATION[slim][handIdx] = new Matrix4f()
                        .rotateX(PI)
                        .scale(slim == 1 ? 0.52f : 0.44f, 0.4f, 0.44f)
                        .translate(-xOff, -0.625f, 0f)
                        .rotateZ(dir * 0.1f)
                        .translate(-dir * 5f / 16f, -0.125f, 0f);
            }
        }
    }

    // ---- Singleton Assets & Linear Texture Cache ----

    private static Assets cachedAssets = null;
    private static boolean loadAttempted = false;
    private static Identifier[] linearMaterialIds = null;
    private static Identifier linearTrailId = null;

    public static synchronized Assets getAssets() {
        if (cachedAssets != null) return cachedAssets;
        if (loadAttempted) return null;
        loadAttempted = true;
        try {
            cachedAssets = new Assets();
            Constants.LOGGER.info("[DeltaForceMelee] Loaded Heishang assets: joints={}, meshes={}, clips={}",
                    cachedAssets.joints, cachedAssets.meshes.size(), cachedAssets.clips.size());
        } catch (Throwable t) {
            Constants.LOGGER.error("[DeltaForceMelee] Failed loading Heishang assets", t);
        }
        return cachedAssets;
    }

    public static synchronized void clearCache() {
        cachedAssets = null;
        loadAttempted = false;
        linearMaterialIds = null;
        linearTrailId = null;
    }

    private static Identifier resolveMaterialTexture(Assets assets, int matIdx, boolean linear) {
        Identifier raw = assets.rawMaterials.get(matIdx);
        Minecraft mc = Minecraft.getInstance();
        if (!linear || mc == null) return raw;
        ensureLinearTextures(mc, assets);
        if (linearMaterialIds != null && matIdx < linearMaterialIds.length && linearMaterialIds[matIdx] != null) {
            return linearMaterialIds[matIdx];
        }
        return raw;
    }

    private static Identifier resolveTrailTexture(boolean linear) {
        Minecraft mc = Minecraft.getInstance();
        if (!linear || mc == null) return TRAIL_TEXTURE_RAW;
        if (linearTrailId != null) return linearTrailId;
        linearTrailId = registerLinearTexture(mc, "/assets/" + NAMESPACE + "/textures/effect/blade_trail.png", "delta_heishang_hd/blade_trail");
        return linearTrailId != null ? linearTrailId : TRAIL_TEXTURE_RAW;
    }

    private static void ensureLinearTextures(Minecraft mc, Assets assets) {
        if (linearMaterialIds != null) return;
        linearMaterialIds = new Identifier[assets.rawMaterials.size()];
        for (int i = 0; i < assets.rawMaterials.size(); i++) {
            Identifier raw = assets.rawMaterials.get(i);
            String resPath = "/assets/" + raw.getNamespace() + "/" + raw.getPath();
            linearMaterialIds[i] = registerLinearTexture(mc, resPath, "delta_heishang_hd/mat_" + i);
        }
    }

    private static Identifier registerLinearTexture(Minecraft mc, String resPath, String idPath) {
        try (InputStream in = HeishangRenderer.class.getResourceAsStream(resPath)) {
            if (in == null) return null;
            NativeImage img = NativeImage.read(in);
            Identifier id = Identifier.fromNamespaceAndPath(Constants.MOD_ID, idPath);
            mc.getTextureManager().register(id, new LinearDynamicTexture(idPath.replace('/', '_'), img));
            return id;
        } catch (Throwable t) {
            Constants.LOGGER.warn("[DeltaForceMelee] Failed creating linear texture '{}': {}", resPath, t.getMessage());
            return null;
        }
    }

    // ---- Per-Module Runtime State ----

    private final List<RenderMesh> renderMeshes = new ArrayList<>();
    private BoneTransform[] pose;
    private BoneTransform[] from;
    private Matrix4f[] matrices;
    private Matrix3f[] normals;
    private Matrix4f[] worldMatrices;
    private Matrix3f[] worldNormals;
    private boolean buffersInitialized = false;

    private final Matrix3f parentNormal = new Matrix3f();
    private final Matrix4f handWorldMat = new Matrix4f();
    private final Matrix3f handWorldNorm = new Matrix3f();
    private final BoneTransform rightGrip = new BoneTransform();
    private final GripFit gripFit = new GripFit();

    // Blade trail buffers
    private final BoneTransform trailBladePose = new BoneTransform();
    private final Matrix4f trailBladeMat = new Matrix4f();
    private final Matrix4f trailWorldMat = new Matrix4f();
    private final Vector3f[] trailNear = new Vector3f[TRAIL_SEGMENTS + 1];
    private final Vector3f[] trailTip = new Vector3f[TRAIL_SEGMENTS + 1];

    // Skinning scratch vectors
    private final Vector3f tmpP = new Vector3f();
    private final Vector3f tmpN = new Vector3f();
    private final Vector3f tmpV = new Vector3f();
    private final Vector3f tmpNV = new Vector3f();

    // State machine (matches heishang_state_machine.lua)
    private int holdPose = 0;        // 0 = normal pose, 1 = special pose (draw_1 / inspect_1)
    private int nextDraw = 0;
    private int nextInspect = 0;
    private int attackIndex = 0;
    private String mainClip = null;
    private float mainTime = 0f;
    private String moveClip = "idle";
    private float moveTime = 0f;
    private float walkDistAnchor = 0f;
    private boolean wasSprinting = false;

    private String visualClip = "";
    private long transitionStartNanos = 0L;
    private String activeClip = "static_idle";
    private float activeTime = 0f;
    private long lastStepNanos = 0L;

    // Audio tracking (supports reliably stopping long inspect sounds on rapid interrupt)
    private String audioClip = null;
    private float lastAudioTime = -1f;
    private final Map<String, StoppableMeleeSound> playingSounds = new HashMap<>();
    private final List<StoppableMeleeSound> allActiveSounds = new ArrayList<>();

    public HeishangRenderer() {
        for (int i = 0; i <= TRAIL_SEGMENTS; i++) {
            trailNear[i] = new Vector3f();
            trailTip[i] = new Vector3f();
        }
    }

    private boolean ensureBuffers(Assets assets) {
        if (assets == null) return false;
        if (buffersInitialized && pose != null && pose.length == assets.joints + 2) return true;

        this.pose = assets.createRig();
        this.from = assets.createRig();
        int rigLen = pose.length;
        this.matrices = new Matrix4f[rigLen];
        this.normals = new Matrix3f[rigLen];
        this.worldMatrices = new Matrix4f[rigLen];
        this.worldNormals = new Matrix3f[rigLen];
        for (int i = 0; i < rigLen; i++) {
            matrices[i] = new Matrix4f();
            normals[i] = new Matrix3f();
            worldMatrices[i] = new Matrix4f();
            worldNormals[i] = new Matrix3f();
        }
        renderMeshes.clear();
        for (SkinnedMesh m : assets.meshes) {
            renderMeshes.add(new RenderMesh(m));
        }
        MotionClip idle = assets.clips.get("static_idle");
        if (idle != null) idle.sample(0f, pose);
        this.buffersInitialized = true;
        return true;
    }

    public void reset() {
        stopAllSounds();
        mainClip = null;
        mainTime = 0f;
        moveClip = "idle";
        moveTime = 0f;
        visualClip = "";
        activeClip = "static_idle";
        activeTime = 0f;
        holdPose = 0;
        attackIndex = 0;
        wasSprinting = false;
        lastStepNanos = 0L;
    }

    public void triggerDraw() {
        stopAllSounds();
        String clip = (nextDraw == 0) ? "draw" : "draw_1";
        nextDraw = 1 - nextDraw;
        holdPose = "draw_1".equals(clip) ? 1 : 0;
        attackIndex = 0;
        startMainClip(clip);
    }

    public void triggerInspect() {
        stopAllSounds();
        String clip = (nextInspect == 0) ? "inspect" : "inspect_1";
        nextInspect = 1 - nextInspect;
        holdPose = "inspect_1".equals(clip) ? 1 : 0;
        startMainClip(clip);
    }

    public void triggerAttack(boolean heavy) {
        stopAllSounds();
        String clip;
        if (heavy) {
            clip = "melee_3";
            holdPose = 0;
            attackIndex = 0;
        } else if (holdPose == 1) {
            if (attackIndex == 0) {
                clip = "melee_1_1";
                attackIndex = 1;
            } else {
                clip = "melee_2_1";
                holdPose = 0;
                attackIndex = 0;
            }
        } else {
            int idx = attackIndex;
            attackIndex = (attackIndex + 1) % 3;
            clip = switch (idx) {
                case 0 -> "melee_1";
                case 1 -> "melee_2";
                default -> "melee_3";
            };
        }
        startMainClip(clip);
    }

    private void startMainClip(String clip) {
        this.mainClip = clip;
        this.mainTime = 0f;
        this.audioClip = null;
        this.lastAudioTime = -1f;
    }

    public void stopAllSounds() {
        Minecraft mc = Minecraft.getInstance();
        for (StoppableMeleeSound si : allActiveSounds) {
            si.cancel();
            if (mc != null) {
                try {
                    mc.getSoundManager().stop(si);
                } catch (Throwable ignored) {
                }
            }
        }
        allActiveSounds.clear();
        for (StoppableMeleeSound si : playingSounds.values()) {
            si.cancel();
            if (mc != null) {
                try {
                    mc.getSoundManager().stop(si);
                } catch (Throwable ignored) {
                }
            }
        }
        playingSounds.clear();
        audioClip = null;
        lastAudioTime = -1f;
    }

    private String poseSuffix() {
        return holdPose == 1 ? "_1" : "";
    }

    private void updateMovementClip(
            Assets assets,
            boolean smoothEnabled,
            boolean sprintEnabled,
            boolean moving,
            boolean sprinting,
            boolean onGround,
            boolean forward,
            boolean backward,
            boolean strafe,
            float walkDist,
            float dt
    ) {
        String suf = poseSuffix();
        if (!smoothEnabled) {
            moveClip = "static_idle" + suf;
            moveTime = 0f;
            wasSprinting = false;
            return;
        }

        boolean wantRun = sprintEnabled && sprinting && moving && mainClip == null;
        if (wantRun) {
            if (!onGround) {
                String target = "run_hold" + suf;
                if (!target.equals(moveClip)) {
                    moveClip = target;
                    moveTime = 0f;
                } else {
                    advanceLoop(assets, moveClip, dt);
                }
            } else {
                String runStart = "run_start" + suf;
                String runLoop = "run" + suf;
                if (!wasSprinting && !runStart.equals(moveClip) && !runLoop.equals(moveClip) && assets.clips.containsKey(runStart)) {
                    moveClip = runStart;
                    moveTime = 0f;
                    walkDistAnchor = walkDist;
                } else if (runStart.equals(moveClip)) {
                    MotionClip c = assets.clips.get(runStart);
                    moveTime += dt;
                    if (c == null || moveTime >= c.duration) {
                        moveClip = runLoop;
                        walkDistAnchor = walkDist;
                        moveTime = 0f;
                    }
                } else {
                    if (!runLoop.equals(moveClip)) {
                        moveClip = runLoop;
                        walkDistAnchor = walkDist;
                    }
                    setWalkDistPhase(assets, runLoop, walkDist);
                }
            }
            wasSprinting = true;
            return;
        }

        // Transition out of sprint -> run_end
        if (wasSprinting && mainClip == null) {
            String runEnd = "run_end" + suf;
            if (assets.clips.containsKey(runEnd)) {
                moveClip = runEnd;
                moveTime = 0f;
                wasSprinting = false;
                return;
            }
        }
        wasSprinting = false;

        if (moveClip != null && moveClip.startsWith("run_end") && mainClip == null) {
            MotionClip c = assets.clips.get(moveClip);
            moveTime += dt;
            if (c != null && moveTime < c.duration) return;
        }

        if (moving && onGround) {
            String base;
            if (forward && !backward) base = "walk_forward";
            else if (backward && !forward) base = "walk_backward";
            else if (strafe) base = "walk_sideway";
            else base = "walk_forward";
            String target = base + suf;
            if (!target.equals(moveClip)) {
                moveClip = target;
                walkDistAnchor = walkDist;
            }
            setWalkDistPhase(assets, target, walkDist);
        } else {
            String target = "idle" + suf;
            if (!target.equals(moveClip)) {
                moveClip = target;
                moveTime = 0f;
            } else {
                advanceLoop(assets, target, dt);
            }
        }
    }

    private void advanceLoop(Assets assets, String clipName, float dt) {
        MotionClip c = assets.clips.get(clipName);
        moveTime += dt;
        if (c != null && c.duration > 1e-4f && moveTime >= c.duration) {
            moveTime = moveTime % c.duration;
        }
    }

    private void setWalkDistPhase(Assets assets, String clipName, float walkDist) {
        MotionClip c = assets.clips.get(clipName);
        if (c == null || c.duration <= 1e-4f) return;
        float p = ((walkDist - walkDistAnchor) % 2.0f) / 2.0f;
        if (p < 0f) p += 1f;
        moveTime = p * c.duration;
    }

    private void updateAudio(Assets assets, boolean playSounds, float soundVolume) {
        Minecraft mc = Minecraft.getInstance();
        if (!playSounds || soundVolume <= 0.001f || mc == null) {
            if (!playingSounds.isEmpty()) stopAllSounds();
            return;
        }
        if (mainClip == null) {
            if (audioClip != null) stopAllSounds();
            return;
        }
        if (!mainClip.equals(audioClip) || mainTime < lastAudioTime - 0.1f) {
            stopAllSounds();
            audioClip = mainClip;
            lastAudioTime = -1f;
        }
        List<AudioCue> cues = assets.audio.getOrDefault(mainClip, List.of());
        for (AudioCue cue : cues) {
            if (cue.time() > lastAudioTime && cue.time() <= mainTime) {
                if (cue.stop()) {
                    String key = cue.event().replace("_stop", "");
                    StoppableMeleeSound prev = playingSounds.remove(key);
                    if (prev != null) {
                        prev.cancel();
                        allActiveSounds.remove(prev);
                        try {
                            mc.getSoundManager().stop(prev);
                        } catch (Throwable ignored) {
                        }
                    }
                } else {
                    try {
                        allActiveSounds.removeIf(si -> si.isStopped() || !mc.getSoundManager().isActive(si));
                        Identifier sid = Identifier.fromNamespaceAndPath(NAMESPACE, cue.event());
                        StoppableMeleeSound inst = new StoppableMeleeSound(sid, soundVolume);
                        StoppableMeleeSound old = playingSounds.put(cue.event(), inst);
                        if (old != null) {
                            old.cancel();
                            allActiveSounds.remove(old);
                            mc.getSoundManager().stop(old);
                        }
                        allActiveSounds.add(inst);
                        mc.getSoundManager().play(inst);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        lastAudioTime = mainTime;
    }

    /**
     * Renders Heishang in first person (camera space) with 60Hz skinned mesh, 0.1.5 native skin hands,
     * red self-lit blade trail, smooth cross-fading, and audio cues.
     */
    public float renderFirstPerson(
            AvatarRenderState avatarState,
            PoseStack poseStack,
            SubmitNodeCollector queue,
            int light,
            boolean renderHands,
            boolean linearTextures,
            boolean pbrShading,
            boolean smoothEnabled,
            boolean sprintEnabled,
            boolean moving,
            boolean sprinting,
            boolean onGround,
            boolean forward,
            boolean backward,
            boolean strafe,
            float walkDist,
            boolean playSounds,
            float soundVolume
    ) {
        Assets assets = getAssets();
        if (!ensureBuffers(assets)) return 0.016f;

        long now = System.nanoTime();
        float dt = lastStepNanos == 0L ? 0.016f : (float) ((now - lastStepNanos) * 1e-9);
        lastStepNanos = now;
        if (dt > 0.1f) dt = 0.1f;
        if (dt < 0f) dt = 0f;

        // Advance main action track
        if (mainClip != null) {
            MotionClip mcClip = assets.clips.get(mainClip);
            mainTime += dt;
            updateAudio(assets, playSounds, soundVolume);
            if (mcClip == null || mainTime >= mcClip.duration) {
                mainClip = null;
                mainTime = 0f;
            }
        } else {
            updateAudio(assets, playSounds, soundVolume);
        }

        // Advance movement track
        updateMovementClip(assets, smoothEnabled, sprintEnabled, moving, sprinting, onGround, forward, backward, strafe, walkDist, dt);

        // Select active clip (main overrides movement, matching HeishangClient.sample)
        String clipName = mainClip != null ? mainClip : moveClip;
        float clipTime = mainClip != null ? mainTime : moveTime;
        MotionClip clip = assets.clips.get(clipName);
        if (clip == null) {
            clipName = holdPose == 1 ? "static_idle_1" : "static_idle";
            clip = assets.clips.get(clipName);
            clipTime = 0f;
        }
        if (clip == null) return dt;

        // Smooth cross-fade when switching clips (60ms for attacks, 120ms for others)
        if (!clipName.equals(visualClip)) {
            for (int i = 0; i < pose.length; i++) from[i].copyFrom(pose[i]);
            transitionStartNanos = now;
            visualClip = clipName;
        }
        clip.sample(clipTime, pose);
        float blendDurNs = clipName.startsWith("melee_") ? 60_000_000f : 120_000_000f;
        float blend = Math.min(1f, (now - transitionStartNanos) / blendDurNs);
        for (int i = 0; i < pose.length; i++) {
            if (blend < 1f) pose[i].mixFrom(from[i], blend);
            pose[i].toMatrix(matrices[i]);
            if (Math.abs(matrices[i].determinant()) > 1e-14) {
                matrices[i].normal(normals[i]);
            } else {
                normals[i].identity();
            }
        }
        activeClip = clipName;
        activeTime = clipTime;

        Matrix4f parentMat = new Matrix4f(poseStack.last().pose());
        submitMeshes(assets, parentMat, true, linearTextures, pbrShading, queue, light);
        submitBladeTrail(assets, parentMat, linearTextures, queue);

        if (renderHands && avatarState != null && !avatarState.isInvisible) {
            submitNativeHands(assets, avatarState, parentMat, queue, light);
        }
        return dt;
    }

    /**
     * Renders Heishang in third person (clean bind pose, blade + handle only, using {@code display/melee/heishang.json}).
     */
    public void renderThirdPerson(
            HumanoidArm arm,
            PoseStack poseStack,
            SubmitNodeCollector queue,
            int light,
            float extraScale,
            boolean linearTextures,
            boolean pbrShading
    ) {
        Assets assets = getAssets();
        if (!ensureBuffers(assets)) return;

        boolean isLeft = arm == HumanoidArm.LEFT;
        DisplayTransform tf = isLeft ? assets.thirdPersonLeft : assets.thirdPersonRight;

        poseStack.pushPose();
        // 1. Vanilla MC ItemTransform.apply (includes translate(-0.5, -0.5, -0.5))
        tf.apply(isLeft, poseStack, extraScale);
        // 2. Align bind-pose handle (y=-0.105) dead-center in fist with blade tip (y=-1.038) pointing forward (+Y)
        poseStack.translate(0.5f, 0.25f, 0.5f);
        poseStack.rotateDegrees(com.mojang.math.Axis.ZP, 180f);

        for (Matrix4f m : matrices) m.identity();
        Matrix4f parentMat = new Matrix4f(poseStack.last().pose());
        submitMeshes(assets, parentMat, false, linearTextures, pbrShading, queue, light);
        poseStack.popPose();
    }

    private void submitMeshes(
            Assets assets,
            Matrix4f parentMat,
            boolean firstPerson,
            boolean linearTextures,
            boolean pbrShading,
            SubmitNodeCollector queue,
            int light
    ) {
        parentMat.normal(parentNormal);
        for (int i = 0; i < matrices.length; i++) {
            worldMatrices[i].set(parentMat).mul(matrices[i]);
            worldNormals[i].set(parentNormal);
            if (firstPerson) worldNormals[i].mul(normals[i]);
        }

        for (RenderMesh rm : renderMeshes) {
            SkinnedMesh mesh = rm.mesh;
            int matIdx = mesh.material();
            if (!firstPerson && (matIdx == 1 || matIdx > 2)) continue;
            if (firstPerson && matIdx > 2 && !activeClip.startsWith("inspect")) continue;
            if (firstPerson && matIdx == 1 && matrices.length > 5 && Math.abs(matrices[5].determinant()) < 1e-9)
                continue;

            float[] verts = mesh.vertices();
            int[] joints = mesh.joints();
            float[] out = rm.transformed;
            int[] rigid = rm.rigidBones;
            int vCount = verts.length / 12;

            for (int v = 0; v < vCount; v++) {
                int vb = v * 12;
                int rb = rigid[v];
                if (rb >= 0) {
                    worldMatrices[rb].transformPosition(tmpP.set(verts[vb], verts[vb + 1], verts[vb + 2]));
                    worldNormals[rb].transform(tmpN.set(verts[vb + 3], verts[vb + 4], verts[vb + 5])).normalize();
                } else {
                    tmpP.zero();
                    tmpN.zero();
                    for (int k = 0; k < 4; k++) {
                        float w = verts[vb + 8 + k];
                        if (w < 1e-6f) continue;
                        int ji = joints[v * 4 + k];
                        tmpV.set(verts[vb], verts[vb + 1], verts[vb + 2]);
                        matrices[ji].transformPosition(tmpV);
                        tmpP.fma(w, tmpV);

                        tmpNV.set(verts[vb + 3], verts[vb + 4], verts[vb + 5]);
                        if (firstPerson) normals[ji].transform(tmpNV);
                        tmpN.fma(w, tmpNV);
                    }
                    parentMat.transformPosition(tmpP);
                    parentNormal.transform(tmpN).normalize();
                }

                int ob = v * 8;
                out[ob] = tmpP.x;
                out[ob + 1] = tmpP.y;
                out[ob + 2] = tmpP.z;
                out[ob + 3] = tmpN.x;
                out[ob + 4] = tmpN.y;
                out[ob + 5] = tmpN.z;
            }

            // Snapshot transformed vertices for SubmitNodeCollector deferred submission
            float[] snapshot = Arrays.copyOf(out, out.length);
            int[] indices = mesh.indices();
            Identifier tex = resolveMaterialTexture(assets, matIdx, linearTextures);
            RenderType rt = RenderTypes.entityCutout(tex);
            PoseStack identity = new PoseStack();
            queue.submitCustomGeometry(identity, rt, (unusedPose, vc) -> {
                for (int i = 0; i < indices.length; i += 3) {
                    emitVertex(vc, snapshot, indices[i] * 8, light, pbrShading);
                    emitVertex(vc, snapshot, indices[i + 1] * 8, light, pbrShading);
                    emitVertex(vc, snapshot, indices[i + 2] * 8, light, pbrShading);
                    emitVertex(vc, snapshot, indices[i + 2] * 8, light, pbrShading);
                }
            });
        }
    }

    private static void emitVertex(VertexConsumer vc, float[] data, int off, int light, boolean pbrShading) {
        float nx = data[off + 3];
        float ny = data[off + 4];
        float nz = data[off + 5];
        int color = 0xFFFFFFFF;
        if (pbrShading) {
            float key = Math.max(0f, nx * 0.44f + ny * 0.72f + nz * 0.53f);
            float rim = Math.max(0f, nx * -0.60f + ny * 0.42f + nz * 0.68f);
            float shade = 0.88f + 0.10f * key + 0.05f * rim;
            int r = Math.min(255, Math.round(255f * shade));
            int g = Math.min(255, Math.round(255f * shade));
            int b = Math.min(255, Math.round(255f * Math.min(1.04f, shade + 0.015f * rim)));
            color = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        vc.addVertex(
                data[off], data[off + 1], data[off + 2],
                color,
                data[off + 6], data[off + 7],
                OverlayTexture.NO_OVERLAY,
                light,
                nx, ny, nz
        );
    }

    private void submitBladeTrail(Assets assets, Matrix4f parentMat, boolean linearTextures, SubmitNodeCollector queue) {
        if (!activeClip.startsWith("melee_")) return;
        boolean heavy = "melee_3".equals(activeClip);
        float start = heavy ? 0.16f : 0.13f;
        float end = heavy ? 0.50f : 0.43f;
        if (activeTime <= start || activeTime >= end) return;

        MotionClip clip = assets.clips.get(activeClip);
        if (clip == null) return;

        float t0 = Math.max(start, activeTime - 0.115f);
        float fade = Math.min(1f, (end - activeTime) / 0.09f);

        for (int i = 0; i <= TRAIL_SEGMENTS; i++) {
            float t = t0 + (activeTime - t0) * i / (float) TRAIL_SEGMENTS;
            clip.sampleBone(t, 4, trailBladePose);
            trailBladePose.toMatrix(trailBladeMat);
            trailWorldMat.set(parentMat).mul(trailBladeMat);
            trailWorldMat.transformPosition(trailNear[i].set(0f, -0.23f, 0f));
            trailWorldMat.transformPosition(trailTip[i].set(0f, -1.035f, 0f));
        }

        // Copy positions for deferred submission
        float[] nearCopy = new float[(TRAIL_SEGMENTS + 1) * 3];
        float[] tipCopy = new float[(TRAIL_SEGMENTS + 1) * 3];
        for (int i = 0; i <= TRAIL_SEGMENTS; i++) {
            nearCopy[i * 3] = trailNear[i].x;
            nearCopy[i * 3 + 1] = trailNear[i].y;
            nearCopy[i * 3 + 2] = trailNear[i].z;
            tipCopy[i * 3] = trailTip[i].x;
            tipCopy[i * 3 + 1] = trailTip[i].y;
            tipCopy[i * 3 + 2] = trailTip[i].z;
        }

        RenderType rt = RenderTypes.entityTranslucentEmissive(resolveTrailTexture(linearTextures));
        PoseStack identity = new PoseStack();
        queue.submitCustomGeometry(identity, rt, (unusedPose, vc) -> {
            for (int i = 0; i < TRAIL_SEGMENTS; i++) {
                float u0 = i / (float) TRAIL_SEGMENTS;
                float u1 = (i + 1) / (float) TRAIL_SEGMENTS;
                int a0 = Math.min(255, (int) (190f * fade * u0 * u0));
                int a1 = Math.min(255, (int) (190f * fade * u1 * u1));
                int c0 = (a0 << 24) | 0x00FFFFFF;
                int c1 = (a1 << 24) | 0x00FFFFFF;

                int b0 = i * 3;
                int b1 = (i + 1) * 3;
                vc.addVertex(nearCopy[b0], nearCopy[b0 + 1], nearCopy[b0 + 2], c0, u0, 0f, OverlayTexture.NO_OVERLAY, FULL_BRIGHT, 0f, 0f, 1f);
                vc.addVertex(tipCopy[b0], tipCopy[b0 + 1], tipCopy[b0 + 2], c0, u0, 1f, OverlayTexture.NO_OVERLAY, FULL_BRIGHT, 0f, 0f, 1f);
                vc.addVertex(tipCopy[b1], tipCopy[b1 + 1], tipCopy[b1 + 2], c1, u1, 1f, OverlayTexture.NO_OVERLAY, FULL_BRIGHT, 0f, 0f, 1f);
                vc.addVertex(nearCopy[b1], nearCopy[b1 + 1], nearCopy[b1 + 2], c1, u1, 0f, OverlayTexture.NO_OVERLAY, FULL_BRIGHT, 0f, 0f, 1f);
            }
        });
    }

    private void submitNativeHands(
            Assets assets,
            AvatarRenderState avatarState,
            Matrix4f parentMat,
            SubmitNodeCollector queue,
            int light
    ) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        AvatarRenderer<?> renderer = mc.getEntityRenderDispatcher().getRenderer(avatarState);
        if (renderer == null || avatarState.skin == null || avatarState.skin.body() == null) return;
        Identifier skinTex = avatarState.skin.body().texturePath();
        int slim = (avatarState.skin.model() == PlayerModelType.SLIM) ? 1 : 0;

        // Right hand (index 0): GripFit-corrected right palm pose[joints] locked onto blade pose[4]
        gripFit.correctGrip(pose[assets.joints], pose[4], rightGrip);
        submitOneHand(renderer, avatarState, skinTex, false, slim, rightGrip, parentMat, queue, light);

        // Left hand (index 1): left palm pose[joints + 1]
        submitOneHand(renderer, avatarState, skinTex, true, slim, pose[assets.joints + 1], parentMat, queue, light);
    }

    private void submitOneHand(
            AvatarRenderer<?> renderer,
            AvatarRenderState avatarState,
            Identifier skinTex,
            boolean isLeft,
            int slim,
            BoneTransform handPose,
            Matrix4f parentMat,
            SubmitNodeCollector queue,
            int light
    ) {
        int handIdx = isLeft ? 1 : 0;
        // Positive X scale avoids inside-out face culling from source X-mirroring (Heishang 0.1.5 fix)
        float sx = Math.abs(handPose.s.x);
        float sy = handPose.s.y;
        float sz = handPose.s.z;

        handWorldMat.set(parentMat)
                .translate(handPose.p)
                .rotate(handPose.q)
                .scale(sx, sy, sz)
                .mul(HAND_CALIBRATION[slim][handIdx]);
        handWorldMat.normal(handWorldNorm);

        PoseStack armStack = new PoseStack();
        armStack.last().pose().set(handWorldMat);
        armStack.last().normal().set(handWorldNorm);

        if (renderer.getModel() instanceof PlayerModel playerModel) {
            ModelPart armPart = isLeft ? playerModel.leftArm : playerModel.rightArm;
            ModelPart sleevePart = isLeft ? playerModel.leftSleeve : playerModel.rightSleeve;
            armPart.resetPose();
            armPart.visible = true;
            // HAND_CALIBRATION includes rotateZ(dir * 0.1f) compensating MC's ±0.1f renderHand zRot
            armPart.zRot = isLeft ? -0.1f : 0.1f;
            sleevePart.resetPose();
            sleevePart.visible = isLeft ? avatarState.showLeftSleeve : avatarState.showRightSleeve;
            queue.submitModelPart(armPart, armStack, RenderTypes.entityTranslucent(skinTex), light, OverlayTexture.NO_OVERLAY, null);
        } else if (isLeft) {
            renderer.renderLeftHand(armStack, queue, light, skinTex, avatarState.showLeftSleeve);
        } else {
            renderer.renderRightHand(armStack, queue, light, skinTex, avatarState.showRightSleeve);
        }
    }
}

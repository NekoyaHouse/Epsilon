package com.github.epsilon.modules.impl.render.deltaforce;

import com.github.epsilon.Constants;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.textures.FilterMode;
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
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import static com.github.epsilon.kernel.MinecraftWrapper.mc;

public final class KnifeRenderer implements AutoCloseable {
    private static final AtomicInteger GENERATION = new AtomicInteger();
    private static final int FULL_BRIGHT = 0x00f000f0;
    private final int generation = GENERATION.incrementAndGet();
    private final KnifeData data;
    private final Map<Path, NativeImage> pending = new LinkedHashMap<>();
    private final Map<Path, Identifier> textures = new HashMap<>();
    private final Map<String, Path> glow = new HashMap<>();
    private final Map<String, Path> baseTextures = new HashMap<>();
    private final Map<Integer, KnifeSound> sounds = new HashMap<>();
    private final List<KnifeSound> activeSounds = new ArrayList<>();
    private KnifeData.Pose[] previousBones, previousHands, blendBones, blendHands;
    private String clip, mainAction;
    private double clipTime, mainTime, lastSoundTime = -1;
    private long lastFrame, blendStart, lastUpload;
    private int combo;
    private boolean closed;

    public KnifeRenderer(KnifeData data) throws IOException {
        this.data = data;
        try {
            List<KnifeData.Model> models = new ArrayList<>(List.of(data.firstPerson, data.world));
            data.props.forEach(p -> models.add(p.model()));
            for (KnifeData.Model model : models)
                for (KnifeData.Mesh mesh : model.meshes()) {
                    Path base = data.texture(mesh.material());
                    if (base == null) throw new IOException("Missing knife material: " + mesh.material());
                    baseTextures.put(mesh.material(), base);
                    decode(base);
                    Path emission = data.textures.resolve("shaderpack/.builtin/" + mesh.material() + "_fx.png");
                    if (Files.isRegularFile(emission)) {
                        decode(emission);
                        glow.put(mesh.material(), emission);
                    }
                }
        } catch (Exception e) {
            pending.values().forEach(NativeImage::close);
            pending.clear();
            if (e instanceof IOException io) throw io;
            throw new IOException("Cannot prepare knife textures", e);
        }
    }

    private void decode(Path path) throws IOException {
        if (pending.containsKey(path)) return;
        try (var header = new java.io.DataInputStream(Files.newInputStream(path))) {
            if (header.readLong() != 0x89504e470d0a1a0aL) throw new IOException("Invalid PNG signature");
            header.skipNBytes(8);
            int width = header.readInt(), height = header.readInt();
            if (width < 1 || height < 1 || width > 4096 || height > 4096)
                throw new IOException("Knife texture dimensions outside limits");
        }
        try (var input = Files.newInputStream(path)) {
            pending.put(path, NativeImage.read(input));
        }
    }

    public boolean prepareFrame() {
        if (closed) return false;
        if (pending.isEmpty()) return true;
        long now = System.nanoTime();
        if (now - lastUpload < 12_000_000L) return false;
        lastUpload = now;
        var entry = pending.entrySet().iterator().next();
        Identifier id = Identifier.fromNamespaceAndPath(
                Constants.MOD_ID,
                "knife-cache/" + data.id + "/" + generation + "/" + textures.size()
        );
        DynamicTexture texture = new LinearTexture("Nanoka knife " + data.id, entry.getValue());
        mc.getTextureManager().register(id, texture);
        textures.put(entry.getKey(), id);
        pending.remove(entry.getKey());
        return pending.isEmpty();
    }

    public float preparationProgress() {
        if (closed) return 0.0F;
        int total = textures.size() + pending.size();
        return total == 0 ? 1.0F : textures.size() / (float) total;
    }

    private static final class LinearTexture extends DynamicTexture {
        LinearTexture(String name, NativeImage pixels) {
            super(() -> name, pixels);
            sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        }
    }

    public void equip(boolean sheathed, boolean special) {
        action(special && data.hands.containsKey("equip_special") ? "equip_special" : "equip", sheathed);
    }

    public void inspect(boolean sheathed, boolean special) {
        action(special && data.hands.containsKey("inspect_special") ? "inspect_special" : "inspect", sheathed);
    }

    public void attack(boolean sheathed) {
        int count = 0;
        while (data.hands.containsKey(data.resolveClip("attack" + (count + 1), sheathed))
                && !data.resolveClip("attack" + (count + 1), sheathed).equals(data.resolveClip("idle", sheathed)) && count < 8)
            count++;
        if (count == 0) return;
        action("attack" + (combo++ % count + 1), sheathed);
    }

    private void action(String action, boolean sheathed) {
        mainAction = data.resolveClip(action, sheathed);
        mainTime = 0;
        switchClip(mainAction);
        clipTime = 0;
    }

    private void switchClip(String name) {
        if (name.equals(clip) && mainTime != 0) return;
        stopSounds();
        clip = name;
        clipTime = 0;
        lastSoundTime = -1;
        blendBones = previousBones;
        blendHands = previousHands;
        blendStart = System.nanoTime();
    }

    public void stopSounds() {
        activeSounds.forEach(KnifeSound::cancel);
        activeSounds.clear();
        sounds.clear();
    }

    public void firstPerson(AvatarRenderState avatar, PoseStack stack, SubmitNodeCollector queue, int light,
                            boolean showHands, boolean smooth, boolean sprintAnimation, boolean sheathed,
                            boolean audio, float gain, boolean materialEffects, float weaponScale, float handScale) {
        if (!prepareFrame()) return;
        long now = System.nanoTime();
        double dt = lastFrame == 0 ? 0 : Math.min(.1, (now - lastFrame) * 1e-9);
        if (mc.isPaused()) dt = 0;
        lastFrame = now;
        if (mainAction != null) {
            mainTime += dt;
            KnifeData.Track hand = data.hands.get(mainAction);
            double duration = hand == null ? 0 : hand.duration();
            if (mainTime >= duration) {
                mainAction = null;
                mainTime = 0;
            }
        }
        String next;
        if (mainAction != null) next = mainAction;
        else {
            boolean moving = mc.player != null && mc.player.getDeltaMovement().horizontalDistanceSqr() > .001;
            String movement = smooth && moving ? sprintAnimation && mc.player.isSprinting() ? "sprint" : "walk" : "idle";
            next = data.resolveClip(movement, sheathed);
        }
        if (!next.equals(clip)) switchClip(next);
        boolean loop = mainAction == null;
        clipTime = loop ? clipTime + dt : mainTime;
        KnifeData.Track hand = data.hands.get(clip);
        KnifeData.Pose[] hands = new KnifeData.Pose[5];
        for (int i = 0; i < hands.length; i++) hands[i] = hand.sample(clipTime, i, loop);
        KnifeData.Pose[] bones = data.firstPerson.poses(data.animations.get(clip), clipTime, loop);
        mechanical(bones);
        float blend = Math.min(1, (now - blendStart) / 120_000_000f);
        if (smooth && blend < 1) {
            if (blendBones != null && blendBones.length == bones.length)
                for (int i = 0; i < bones.length; i++) bones[i] = blendBones[i].mix(bones[i], blend);
            if (blendHands != null)
                for (int i = 0; i < hands.length; i++) hands[i] = blendHands[i].mix(hands[i], blend);
        }
        previousBones = bones;
        previousHands = hands;
        if (audio && mainAction != null) updateAudio(gain);
        else if (!audio) stopSounds();
        float weaponFov = data.playback.has("weaponFov") ? data.playback.get("weaponFov").getAsFloat() : 85;
        float projectionScale = (float) (Math.tan(Math.toRadians(70) / 2) / Math.tan(Math.toRadians(weaponFov) / 2));
        Matrix4f parent = new Matrix4f(stack.last().pose()).scale(projectionScale, projectionScale, 1).scale(-1, 1, -1);
        if (mc.player.getMainArm() == HumanoidArm.LEFT) parent.scale(-1, 1, 1);
        KnifeHandRig.Frame rig = KnifeHandRig.sample(data, hands, clip, clipTime, weaponScale);
        Matrix4f weaponParent = new Matrix4f(parent).mul(rig.weapon());
        submit(data.firstPerson, data.firstPerson.skin(bones), weaponParent, queue, light, materialEffects);
        for (KnifeData.Prop prop : data.props) {
            if (prop.clips() == null || !prop.clips().has(clip)) continue;
            JsonObject timing = prop.clips().getAsJsonObject(clip);
            if (clipTime < timing.get("start").getAsDouble() || clipTime > timing.get("end").getAsDouble()) continue;
            submit(prop.model(), prop.model().skin(prop.animations().get(clip), clipTime, loop), parent, queue, light, materialEffects);
        }
        if (showHands && avatar != null && !avatar.isInvisible && avatar.skin != null) {
            renderHand(avatar, true, rig.rightWrist(), rig.rightForearm(), parent, queue, light, handScale);
            float leftScale = data.gripAdjustments.has("leftHandScale") ? data.gripAdjustments.get("leftHandScale").getAsFloat() : 1;
            if (mc.player.getOffhandItem().isEmpty())
                renderHand(avatar, false, rig.leftWrist(), rig.leftForearm(), parent, queue, light, handScale * leftScale);
        }
    }

    private void mechanical(KnifeData.Pose[] poses) {
        if (!data.mechanism.has("bones") || !data.mechanism.has("loop")) return;
        KnifeData.Track track = data.animations.get(data.mechanism.get("loop").getAsString());
        if (track == null) return;
        double phase = clipTime;
        if (data.mechanism.has("clips") && data.mechanism.getAsJsonObject("clips").has(clip)) {
            JsonObject timing = data.mechanism.getAsJsonObject("clips").getAsJsonObject(clip);
            JsonArray samples = timing.getAsJsonArray("phase");
            if (samples != null && !samples.isEmpty()) {
                double at = Math.max(0, Math.min(samples.size() - 1, clipTime * timing.get("sampleRate").getAsDouble()));
                int from = (int) at, to = Math.min(samples.size() - 1, from + 1);
                phase = samples.get(from).getAsDouble() * (1 - (at - from)) + samples.get(to).getAsDouble() * (at - from);
            }
        }
        for (JsonElement name : data.mechanism.getAsJsonArray("bones")) {
            for (int i = 0; i < poses.length; i++)
                if (data.firstPerson.bones()[i].name().equals(name.getAsString()))
                    poses[i] = track.sample(phase, i, true);
        }
    }

    private void updateAudio(float gain) {
        JsonArray markers = data.clipSettings(clip).getAsJsonArray("soundMarkers");
        if (markers == null) return;
        for (int i = 0; i < markers.size(); i++) {
            JsonObject marker = markers.get(i).getAsJsonObject();
            double start = marker.get("start").getAsDouble();
            if (lastSoundTime < start && clipTime >= start && marker.has("event")) {
                JsonObject event = data.events.getAsJsonObject(marker.get("event").getAsString());
                if (event == null || !event.has("sampleIds")) continue;
                JsonArray samples = event.getAsJsonArray("sampleIds");
                if (samples.isEmpty()) continue;
                String sample = samples.get(ThreadLocalRandom.current().nextInt(samples.size())).getAsString();
                if (!sample.matches("[a-zA-Z0-9_-]+")) continue;
                Path file = data.sounds.resolve(sample + ".ogg");
                if (!Files.isRegularFile(file)) continue;
                KnifeSound instance = new KnifeSound(data.id, sample, file, gain);
                sounds.put(i, instance);
                activeSounds.add(instance);
                mc.getSoundManager().play(instance);
            }
            if (marker.has("end") && clipTime >= marker.get("end").getAsDouble()) {
                KnifeSound instance = sounds.remove(i);
                if (instance != null && (!marker.has("stopOnSequenceExit") || marker.get("stopOnSequenceExit").getAsBoolean()))
                    instance.cancel();
            }
        }
        activeSounds.removeIf(KnifeSound::isStopped);
        lastSoundTime = clipTime;
    }

    public void thirdPerson(HumanoidArm arm, PoseStack stack, SubmitNodeCollector queue, int light, float scale, boolean effects) {
        if (!prepareFrame()) return;
        Matrix4f parent = new Matrix4f(stack.last().pose()).rotateX((float) Math.PI / 2)
                .scale(arm == HumanoidArm.LEFT ? -scale : scale, scale, scale).translate(0, -.06f, 0);
        submit(data.world, data.world.skin(data.worldAnimations.get("idle"), 0, false), parent, queue, light, effects);
    }

    private void submit(KnifeData.Model model, Matrix4f[] skin, Matrix4f parent, SubmitNodeCollector queue, int light, boolean effects) {
        Matrix3f parentNormal = parent.normal(new Matrix3f());
        Matrix3f[] normals = new Matrix3f[skin.length];
        for (int i = 0; i < skin.length; i++) {
            // Some source clips hide props by animating their scale to zero.
            normals[i] = Math.abs(skin[i].determinant3x3()) > 1e-12f ? skin[i].normal(new Matrix3f()) : new Matrix3f();
        }
        Vector3f p = new Vector3f(), n = new Vector3f(), tp = new Vector3f(), tn = new Vector3f();
        for (KnifeData.Mesh mesh : model.meshes()) {
            int vertices = mesh.positions().length / 3;
            float[] snapshot = new float[vertices * 8];
            for (int v = 0; v < vertices; v++) {
                p.zero();
                n.zero();
                for (int joint = 0; joint < 4; joint++) {
                    float weight = mesh.weights()[v * 4 + joint];
                    if (weight <= 0) continue;
                    int index = mesh.joints()[v * 4 + joint];
                    tp.set(mesh.positions()[v * 3], mesh.positions()[v * 3 + 1], mesh.positions()[v * 3 + 2]);
                    p.fma(weight, skin[index].transformPosition(tp));
                    tn.set(mesh.normals()[v * 3], mesh.normals()[v * 3 + 1], mesh.normals()[v * 3 + 2]);
                    n.fma(weight, normals[index].transform(tn));
                }
                parent.transformPosition(p);
                parentNormal.transform(n);
                if (n.lengthSquared() > 1e-12f) n.normalize();
                else n.set(0, 1, 0);
                int out = v * 8;
                snapshot[out] = p.x;
                snapshot[out + 1] = p.y;
                snapshot[out + 2] = p.z;
                snapshot[out + 3] = n.x;
                snapshot[out + 4] = n.y;
                snapshot[out + 5] = n.z;
                snapshot[out + 6] = mesh.uv()[v * 2];
                snapshot[out + 7] = mesh.uv()[v * 2 + 1];
            }
            Identifier texture = textures.get(baseTextures.get(mesh.material()));
            if (texture == null) continue;
            RenderType renderType = mesh.material().contains("screen") ? RenderTypes.entityTranslucentEmissive(texture) : RenderTypes.entityCutout(texture);
            geometry(queue, renderType, snapshot, mesh.indices(), mesh.material().contains("screen") ? FULL_BRIGHT : light);
            if (effects && glow.containsKey(mesh.material())) {
                Identifier emission = textures.get(glow.get(mesh.material()));
                if (emission != null)
                    geometry(queue, RenderTypes.entityTranslucentEmissive(emission), snapshot, mesh.indices(), FULL_BRIGHT);
            }
        }
    }

    private static void geometry(SubmitNodeCollector queue, RenderType type, float[] data, int[] indices, int light) {
        queue.submitCustomGeometry(new PoseStack(), type, (pose, consumer) -> {
            for (int i = 0; i < indices.length; i += 3) {
                vertex(consumer, data, indices[i] * 8, light);
                vertex(consumer, data, indices[i + 1] * 8, light);
                vertex(consumer, data, indices[i + 2] * 8, light);
                vertex(consumer, data, indices[i + 2] * 8, light);
            }
        });
    }

    private static void vertex(VertexConsumer consumer, float[] data, int i, int light) {
        consumer.addVertex(data[i], data[i + 1], data[i + 2], -1, data[i + 6], data[i + 7], OverlayTexture.NO_OVERLAY, light, data[i + 3], data[i + 4], data[i + 5]);
    }

    private void renderHand(AvatarRenderState state, boolean sourceRight, Matrix4f wrist, Matrix4f forearm,
                            Matrix4f parent, SubmitNodeCollector queue, int light, float width) {
        AvatarRenderer<?> renderer = mc.getEntityRenderDispatcher().getRenderer(state);
        if (renderer == null || !(renderer.getModel() instanceof PlayerModel model) || state.skin.body() == null)
            return;
        boolean right = sourceRight == (mc.player.getMainArm() == HumanoidArm.RIGHT);
        float palm = KnifeHandRig.palmLength(data, sourceRight);
        Matrix4f fit = armTransform(wrist, forearm, sourceRight, state.skin.model() == PlayerModelType.SLIM, palm, width);
        Matrix4f transform = new Matrix4f(parent).mul(fit);
        PoseStack stack = new PoseStack();
        stack.last().pose().set(transform);
        stack.last().normal().set(transform.normal(new Matrix3f()));
        ModelPart arm = right ? model.rightArm : model.leftArm;
        ModelPart sleeve = right ? model.rightSleeve : model.leftSleeve;
        arm.resetPose();
        arm.visible = true;
        arm.zRot = right ? .1f : -.1f;
        sleeve.resetPose();
        sleeve.visible = right ? state.showRightSleeve : state.showLeftSleeve;
        RenderType type = RenderTypes.entityTranslucent(state.skin.body().texturePath());
        queue.submitModelPart(arm, stack, type, light, OverlayTexture.NO_OVERLAY, null);
    }

    private static Matrix4f armTransform(Matrix4f wrist, Matrix4f forearm, boolean right, boolean slim, float palm, float width) {
        Vector3f hand = wrist.getTranslation(new Vector3f()), elbow = forearm.getTranslation(new Vector3f());
        float length = hand.distance(elbow);
        if (length < 1e-5f) return wrist;
        Vector3f up = new Vector3f(hand).sub(elbow).normalize();
        Vector3f forward = wrist.transformDirection(0, 0, 1, new Vector3f());
        forward.fma(-forward.dot(up), up);
        if (forward.lengthSquared() < 1e-10f) forward.set(wrist.transformDirection(1, 0, 0, new Vector3f())).cross(up);
        forward.normalize();
        Vector3f side = new Vector3f(up).cross(forward).normalize();
        forward.set(side).cross(up).normalize();
        Matrix4f orientation = new Matrix4f().m00(side.x).m01(side.y).m02(side.z)
                .m10(up.x).m11(up.y).m12(up.z).m20(forward.x).m21(forward.y).m22(forward.z);
        float scale = (length + palm) / .75f;
        float direction = right ? -1 : 1, angle = -direction * .1f;
        Vector3f pivot = new Vector3f(direction * (slim ? .5f : 1) / 16, -.125f + length / scale, 0)
                .rotateZ(angle).add(direction * 5 / 16, .125f, 0);
        return new Matrix4f().translation(hand).mul(orientation).scale(width, 1, width).rotateZ(-angle).scale(scale).translate(-pivot.x, -pivot.y, -pivot.z);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        stopSounds();
        pending.values().forEach(NativeImage::close);
        pending.clear();
        textures.values().forEach(id -> mc.getTextureManager().release(id));
        textures.clear();
    }
}

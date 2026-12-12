package com.github.epsilon.modules.impl.render.deltaforce;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class KnifeData {
    public record Bone(String name, int parent, Pose bind, Matrix4f inverseBind) {
    }

    public record Mesh(String material, float[] positions, float[] normals, float[] uv, int[] joints, float[] weights,
                       int[] indices) {
    }

    public record Model(Bone[] bones, int[] order, List<Mesh> meshes) {
        public Matrix4f[] skin(Track clip, double time, boolean loop) {
            return skin(poses(clip, time, loop));
        }

        public Pose[] poses(Track clip, double time, boolean loop) {
            Pose[] result = new Pose[bones.length];
            for (int i = 0; i < bones.length; i++)
                result[i] = clip != null && clip.bones == bones.length ? clip.sample(time, i, loop) : bones[i].bind;
            return result;
        }

        public Matrix4f[] skin(Pose[] poses) {
            Matrix4f[] global = new Matrix4f[bones.length];
            Matrix4f[] result = new Matrix4f[bones.length];
            for (int index : order) {
                Bone bone = bones[index];
                Matrix4f local = poses[index].matrix();
                global[index] = bone.parent < 0 ? local : new Matrix4f(global[bone.parent]).mul(local);
                result[index] = new Matrix4f(global[index]).mul(bone.inverseBind);
            }
            return result;
        }
    }

    public record Pose(Vector3f position, Quaternionf rotation, Vector3f scale) {
        public Matrix4f matrix() {
            return new Matrix4f().translationRotateScale(position, rotation, scale);
        }

        public Pose mix(Pose other, float weight) {
            return new Pose(new Vector3f(position).lerp(other.position, weight),
                    new Quaternionf(rotation).slerp(other.rotation, weight).normalize(), new Vector3f(scale).lerp(other.scale, weight));
        }

        static Pose read(DataInputStream in) throws IOException {
            Vector3f p = vector(in);
            Quaternionf q = new Quaternionf(number(in), number(in), number(in), number(in));
            if (q.lengthSquared() < 1e-12f) throw new IOException("Zero bone rotation");
            return new Pose(p, q.normalize(), vector(in));
        }

        static Pose from(Matrix4f matrix) throws IOException {
            Vector3f scale = matrix.getScale(new Vector3f());
            if (Math.min(Math.abs(scale.x), Math.min(Math.abs(scale.y), Math.abs(scale.z))) < 1e-9f)
                throw new IOException("Singular hand matrix");
            if (matrix.determinant3x3() < 0) scale.x = -scale.x;
            Quaternionf rotation = new Matrix4f(matrix).scale(1 / scale.x, 1 / scale.y, 1 / scale.z)
                    .getUnnormalizedRotation(new Quaternionf()).normalize();
            return new Pose(matrix.getTranslation(new Vector3f()), rotation, scale);
        }
    }

    public static final class Track {
        public final float rate;
        public final int frames, bones;
        private final float[] poses;

        Track(float rate, int frames, int bones, float[] poses) {
            this.rate = rate;
            this.frames = frames;
            this.bones = bones;
            this.poses = poses;
        }

        public double duration() {
            return (frames - 1) / (double) rate;
        }

        public Pose sample(double time, int bone, boolean loop) {
            double duration = duration();
            if (loop && duration > 0) time = Math.max(0, time) % duration;
            float frame = (float) Math.clamp(frames - 1, 0, time * rate);
            int from = (int) frame, to = Math.min(frames - 1, from + 1);
            return pose((from * bones + bone) * 10).mix(pose((to * bones + bone) * 10), frame - from);
        }

        private Pose pose(int offset) {
            return new Pose(new Vector3f(poses[offset], poses[offset + 1], poses[offset + 2]),
                    new Quaternionf(poses[offset + 3], poses[offset + 4], poses[offset + 5], poses[offset + 6]),
                    new Vector3f(poses[offset + 7], poses[offset + 8], poses[offset + 9]));
        }
    }

    public record Prop(Model model, Map<String, Track> animations, JsonObject clips) {
    }

    public final Path assetRoot, weaponRoot, textures, sounds;
    public final String id;
    public final Model firstPerson, world;
    public final Map<String, Track> animations, worldAnimations, hands, cameras;
    public final JsonObject playback, events, effects, mechanism, grip, gripAdjustments;
    public final List<Prop> props;

    public KnifeData(Path cache, String id, boolean angel) throws IOException {
        if (!id.matches("w[0-9]{2}")) throw new IOException("Invalid knife ID");
        this.id = id;
        assetRoot = cache.resolve("assets/blockdelta");
        weaponRoot = assetRoot.resolve("weapon/" + id);
        textures = assetRoot.resolve("textures/weapon/" + id);
        sounds = assetRoot.resolve("sounds/weapon/" + id);
        String suffix = id.equals("w05") && !angel ? "_normal" : "";
        firstPerson = model(weaponRoot.resolve("first_person" + suffix + ".bin"));
        world = model(weaponRoot.resolve("world" + suffix + ".bin"));
        animations = boneTracks(weaponRoot.resolve("animations.bin"), firstPerson.bones.length);
        Path worldFile = weaponRoot.resolve("third_person_animations.bin");
        worldAnimations = Files.exists(worldFile) ? boneTracks(worldFile, world.bones.length) : Map.of();
        hands = handTracks(weaponRoot.resolve("hands.bin"));
        cameras = cameraTracks(weaponRoot.resolve("camera.bin"));
        playback = json(weaponRoot.resolve("playback.json"));
        JsonObject soundManifest = json(weaponRoot.resolve("sounds-manifest.json"));
        events = soundManifest.has("events") ? soundManifest.getAsJsonObject("events") : new JsonObject();
        effects = json(weaponRoot.resolve("effects.json"));
        mechanism = json(weaponRoot.resolve("mechanism.json"));
        grip = json(weaponRoot.resolve("grip.json"));
        gripAdjustments = json(weaponRoot.resolve("first_person_grip.json"));
        props = new ArrayList<>();
        JsonObject definitions = json(weaponRoot.resolve("props.json"));
        if (definitions.has("props")) {
            for (JsonElement definition : definitions.getAsJsonObject("props").asMap().values()) {
                JsonObject info = definition.getAsJsonObject();
                Path directory = weaponRoot.resolve(info.get("resourceRoot").getAsString()).normalize();
                if (!directory.startsWith(weaponRoot)) throw new IOException("Invalid prop path");
                Model prop = model(directory.resolve("model.bin"));
                props.add(new Prop(prop, boneTracks(directory.resolve("animations.bin"), prop.bones.length), info.getAsJsonObject("clips")));
            }
        }
    }

    public String resolveClip(String action, boolean sheathed) {
        if (id.equals("w06") && sheathed && hands.containsKey("sheathed_" + action)) return "sheathed_" + action;
        if (id.equals("w06") && sheathed && action.startsWith("attack")) return "sheathed_idle";
        if (hands.containsKey(action)) return action;
        return hands.containsKey("idle") ? "idle" : hands.keySet().iterator().next();
    }

    public JsonObject clipSettings(String clip) {
        JsonObject clips = playback.has("clips") ? playback.getAsJsonObject("clips") : null;
        return clips != null && clips.has(clip) ? clips.getAsJsonObject(clip) : new JsonObject();
    }

    public Path texture(String material) {
        for (String name : List.of(material + ".png", material + "_blade.png", "blade.png")) {
            Path candidate = textures.resolve(name);
            if (Files.isRegularFile(candidate)) return candidate;
        }
        return null;
    }

    public static Model model(Path file) throws IOException {
        try (DataInputStream in = input(file)) {
            magic(in, 0x52424d31);
            int count = count(in, 1, 256);
            Bone[] bones = new Bone[count];
            for (int i = 0; i < count; i++) {
                String name = name(in);
                int parent = in.readInt();
                if (parent < -1 || parent >= count || parent == i) throw new IOException("Invalid bone parent");
                bones[i] = new Bone(name, parent, Pose.read(in), matrix(in));
            }
            int[] order = new int[count];
            int[] marks = new int[count];
            int[] next = {0};
            for (int i = 0; i < count; i++) visit(bones, i, marks, order, next);
            int groups = count(in, 1, 64);
            List<Mesh> meshes = new ArrayList<>(groups);
            for (int group = 0; group < groups; group++) {
                String material = name(in);
                int vertices = count(in, 1, 500000), indexCount = count(in, 3, 3000000);
                if (indexCount % 3 != 0) throw new IOException("Invalid triangle count");
                float[] p = new float[vertices * 3], n = new float[vertices * 3], uv = new float[vertices * 2], weights = new float[vertices * 4];
                int[] joints = new int[vertices * 4], indices = new int[indexCount];
                if ((long) vertices * 56 + (long) indexCount * 4 > in.available())
                    throw new IOException("Truncated mesh");
                for (int v = 0; v < vertices; v++) {
                    for (int k = 0; k < 3; k++) p[v * 3 + k] = number(in);
                    for (int k = 0; k < 3; k++) n[v * 3 + k] = number(in);
                    for (int k = 0; k < 2; k++) uv[v * 2 + k] = number(in);
                    for (int k = 0; k < 4; k++) {
                        joints[v * 4 + k] = in.readUnsignedShort();
                        if (joints[v * 4 + k] >= count) throw new IOException("Invalid skin joint");
                    }
                    float total = 0;
                    for (int k = 0; k < 4; k++) {
                        float weight = number(in);
                        if (weight < 0 || weight > 1.001f) throw new IOException("Invalid skin weight");
                        weights[v * 4 + k] = weight;
                        total += weight;
                    }
                    if (Math.abs(total - 1) > .01f) throw new IOException("Skin weights are not normalized");
                    for (int k = 0; k < 4; k++) weights[v * 4 + k] /= total;
                }
                for (int i = 0; i < indices.length; i++) {
                    indices[i] = in.readInt();
                    if (indices[i] < 0 || indices[i] >= vertices) throw new IOException("Invalid triangle vertex");
                }
                meshes.add(new Mesh(material, p, n, uv, joints, weights, indices));
            }
            end(in);
            return new Model(bones, order, List.copyOf(meshes));
        }
    }

    private static void visit(Bone[] bones, int index, int[] marks, int[] order, int[] next) throws IOException {
        if (marks[index] == 2) return;
        if (marks[index] == 1) throw new IOException("Cyclic bone hierarchy");
        marks[index] = 1;
        if (bones[index].parent >= 0) visit(bones, bones[index].parent, marks, order, next);
        marks[index] = 2;
        order[next[0]++] = index;
    }

    public static Map<String, Track> boneTracks(Path file, int bones) throws IOException {
        try (DataInputStream in = input(file)) {
            magic(in, 0x52424131);
            if (in.readInt() != bones) throw new IOException("Animation skeleton mismatch");
            int count = count(in, 1, 64);
            Map<String, Track> clips = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                String name = name(in);
                float rate = rate(in);
                int frames = count(in, 1, 36000);
                long length = (long) frames * bones * 10;
                if (length * 4 > in.available() || length > 16_000_000) throw new IOException("Truncated animation");
                float[] poses = new float[(int) length];
                for (int j = 0; j < poses.length; j++) poses[j] = number(in);
                if (clips.put(name, new Track(rate, frames, bones, poses)) != null)
                    throw new IOException("Duplicate animation");
            }
            end(in);
            return Map.copyOf(clips);
        }
    }

    private static Map<String, Track> handTracks(Path file) throws IOException {
        try (DataInputStream in = input(file)) {
            magic(in, 0x52424832);
            int count = count(in, 1, 64);
            Map<String, Track> clips = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                String name = name(in);
                float rate = rate(in);
                int frames = count(in, 1, 36000);
                if ((long) frames * 320 > in.available()) throw new IOException("Truncated hand animation");
                float[] poses = new float[frames * 5 * 10];
                for (int j = 0; j < frames * 5; j++) put(poses, j * 10, Pose.from(matrix(in)));
                if (clips.put(name, new Track(rate, frames, 5, poses)) != null)
                    throw new IOException("Duplicate hand animation");
            }
            end(in);
            return Map.copyOf(clips);
        }
    }

    private static Map<String, Track> cameraTracks(Path file) throws IOException {
        if (!Files.exists(file)) return Map.of();
        try (DataInputStream in = input(file)) {
            magic(in, 0x52424331);
            int count = count(in, 0, 64);
            Map<String, Track> clips = new HashMap<>();
            for (int i = 0; i < count; i++) {
                String name = name(in);
                float rate = rate(in);
                int frames = count(in, 1, 36000);
                if ((long) frames * 28 > in.available()) throw new IOException("Truncated camera animation");
                float[] poses = new float[frames * 10];
                for (int j = 0; j < frames; j++) {
                    Vector3f p = vector(in);
                    Quaternionf q = new Quaternionf(number(in), number(in), number(in), number(in));
                    if (q.lengthSquared() < 1e-12f) throw new IOException("Invalid camera rotation");
                    put(poses, j * 10, new Pose(p, q.normalize(), new Vector3f(1)));
                }
                clips.put(name, new Track(rate, frames, 1, poses));
            }
            end(in);
            return Map.copyOf(clips);
        }
    }

    private static void put(float[] target, int offset, Pose pose) {
        target[offset] = pose.position.x;
        target[offset + 1] = pose.position.y;
        target[offset + 2] = pose.position.z;
        target[offset + 3] = pose.rotation.x;
        target[offset + 4] = pose.rotation.y;
        target[offset + 5] = pose.rotation.z;
        target[offset + 6] = pose.rotation.w;
        target[offset + 7] = pose.scale.x;
        target[offset + 8] = pose.scale.y;
        target[offset + 9] = pose.scale.z;
    }

    public static JsonObject json(Path path) throws IOException {
        if (!Files.isRegularFile(path)) return new JsonObject();
        if (Files.size(path) > (8 << 20)) throw new IOException("JSON asset too large");
        try (var reader = Files.newBufferedReader(path)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static DataInputStream input(Path path) throws IOException {
        if (Files.size(path) > (64 << 20)) throw new IOException("Binary asset too large");
        return new DataInputStream(new java.io.ByteArrayInputStream(Files.readAllBytes(path)));
    }

    private static void magic(DataInputStream in, int magic) throws IOException {
        if (in.readInt() != magic) throw new IOException("Unsupported knife binary format");
    }

    private static void end(DataInputStream in) throws IOException {
        if (in.available() != 0) throw new IOException("Unexpected binary tail");
    }

    private static int count(DataInputStream in, int min, int max) throws IOException {
        int value = in.readInt();
        if (value < min || value > max) throw new IOException("Binary count outside limits");
        return value;
    }

    private static String name(DataInputStream in) throws IOException {
        String value = in.readUTF();
        if (value.isEmpty() || value.length() > 128 || !value.matches("[A-Za-z0-9_. -]+"))
            throw new IOException("Invalid binary name");
        return value;
    }

    private static float number(DataInputStream in) throws IOException {
        float value = in.readFloat();
        if (!Float.isFinite(value) || Math.abs(value) > 1_000_000) throw new IOException("Invalid binary number");
        return value;
    }

    private static float rate(DataInputStream in) throws IOException {
        float value = number(in);
        if (value <= 0 || value > 2000) throw new IOException("Invalid animation rate");
        return value;
    }

    private static Vector3f vector(DataInputStream in) throws IOException {
        return new Vector3f(number(in), number(in), number(in));
    }

    private static Matrix4f matrix(DataInputStream in) throws IOException {
        float[] values = new float[16];
        for (int i = 0; i < 16; i++) values[i] = number(in);
        Matrix4f result = new Matrix4f().set(values);
        if (Math.abs(values[3]) > 1e-4f || Math.abs(values[7]) > 1e-4f || Math.abs(values[11]) > 1e-4f || Math.abs(values[15] - 1) > 1e-4f)
            throw new IOException("Non-affine matrix");
        return result;
    }
}

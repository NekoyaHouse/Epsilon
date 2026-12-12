package com.github.epsilon.kernel.render.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Quaternionf;

import java.io.Reader;
import java.util.*;
import java.util.function.Consumer;

/**
 * Self-contained Bedrock Animation (1.8.0) parser and TACZ-faithful multi-track animator supporting:
 * <ul>
 *   <li>Linear, Catmull-Rom spline, and pre/post step keyframes with {@code sound_effects} callbacks.</li>
 *   <li>Base track ({@code static_idle}), main action track ({@code draw}/{@code inspect}/{@code melee_1..3}) with smooth fade-out back to idle.</li>
 *   <li>TACZ-style {@code walkDist}-synchronized additive movement state machine ({@code idle}, {@code walk_forward}, {@code walk_backward}, {@code walk_sideway}, {@code run_start}, {@code run}, {@code run_hold}, {@code run_end}).</li>
 * </ul>
 */
public final class BedrockAnimation {
    public final String name;
    public final float length;
    public final boolean loop;
    public final Map<String, BoneTrack> boneTracks;
    public final List<SoundKeyframe> soundKeyframes;

    private BedrockAnimation(
            String name,
            float length,
            boolean loop,
            Map<String, BoneTrack> boneTracks,
            List<SoundKeyframe> soundKeyframes
    ) {
        this.name = name;
        this.length = length;
        this.loop = loop;
        this.boneTracks = boneTracks;
        this.soundKeyframes = soundKeyframes;
    }

    public record SoundKeyframe(float time, String effect) {
    }

    public enum LerpMode {LINEAR, CATMULLROM}

    public record Keyframe(float time, float[] pre, float[] post, LerpMode lerpMode) {
    }

    public static final class Channel {
        public final List<Keyframe> frames;

        Channel(List<Keyframe> frames) {
            this.frames = frames;
        }

        public float[] sample(float t, float[] out) {
            return sample(t, false, 0f, out);
        }

        public float[] sample(float t, boolean loop, float animLength, float[] out) {
            int n = frames.size();
            if (n == 0) return null;
            if (n == 1) {
                float[] v = frames.get(0).post;
                out[0] = v[0];
                out[1] = v[1];
                out[2] = v[2];
                return out;
            }

            Keyframe first = frames.get(0);
            Keyframe last = frames.get(n - 1);

            if (loop && animLength > 1e-4f) {
                t = t - (float) Math.floor(t / animLength) * animLength;
                float wrapGap = Math.max(0f, animLength - last.time) + Math.max(0f, first.time);
                if (wrapGap > 1e-4f && (t < first.time || t > last.time)) {
                    float elapsed = t < first.time ? Math.max(0f, animLength - last.time) + t : (t - last.time);
                    float alpha = Math.min(1f, Math.max(0f, elapsed / wrapGap));
                    if (last.lerpMode == LerpMode.CATMULLROM || first.lerpMode == LerpMode.CATMULLROM) {
                        float[] p0 = frames.get(n - 2).post;
                        float[] p1 = last.post;
                        float[] p2 = first.pre;
                        float[] p3 = frames.get(1).pre;
                        catmullRom(p0, p1, p2, p3, alpha, out);
                    } else {
                        lerp3(last.post, first.pre, alpha, out);
                    }
                    return out;
                }
            }

            if (t <= first.time) {
                float[] v = first.post;
                out[0] = v[0];
                out[1] = v[1];
                out[2] = v[2];
                return out;
            }
            if (t >= last.time) {
                float[] v = last.post;
                out[0] = v[0];
                out[1] = v[1];
                out[2] = v[2];
                return out;
            }

            int lo = 0, hi = n - 1;
            while (lo + 1 < hi) {
                int mid = (lo + hi) >>> 1;
                if (frames.get(mid).time <= t) lo = mid;
                else hi = mid;
            }
            Keyframe k1 = frames.get(lo);
            Keyframe k2 = frames.get(lo + 1);
            float dt = k2.time - k1.time;
            float alpha = dt <= 1e-6f ? 0f : (t - k1.time) / dt;

            if (k1.lerpMode == LerpMode.CATMULLROM || k2.lerpMode == LerpMode.CATMULLROM) {
                boolean cyclic = loop && animLength > 1e-4f
                        && (Math.max(0f, animLength - last.time) + Math.max(0f, first.time) > 1e-4f);
                float[] p0 = lo > 0 ? frames.get(lo - 1).post : (cyclic ? last.post : k1.post);
                float[] p1 = k1.post;
                float[] p2 = k2.pre;
                float[] p3 = (lo + 2 < n) ? frames.get(lo + 2).pre : (cyclic ? first.pre : k2.pre);
                catmullRom(p0, p1, p2, p3, alpha, out);
            } else {
                lerp3(k1.post, k2.pre, alpha, out);
            }

            // Close hard loop seams where keyframes span [0, animLength] but start != end
            if (loop && animLength > 1e-4f
                    && Math.max(0f, animLength - last.time) + Math.max(0f, first.time) <= 1e-4f
                    && !approxEqual3(first.post, last.post)) {
                float prevT = frames.get(n - 2).time;
                float blendWin = Math.min(animLength * 0.14f, Math.max(0f, last.time - prevT));
                if (blendWin > 1e-4f && t > last.time - blendWin) {
                    float u = (t - (last.time - blendWin)) / blendWin;
                    float s = u * u * (3f - 2f * u);
                    out[0] += (first.post[0] - out[0]) * s;
                    out[1] += (first.post[1] - out[1]) * s;
                    out[2] += (first.post[2] - out[2]) * s;
                }
            }
            return out;
        }

        private static void lerp3(float[] p1, float[] p2, float alpha, float[] out) {
            out[0] = p1[0] + (p2[0] - p1[0]) * alpha;
            out[1] = p1[1] + (p2[1] - p1[1]) * alpha;
            out[2] = p1[2] + (p2[2] - p1[2]) * alpha;
        }

        private static void catmullRom(float[] p0, float[] p1, float[] p2, float[] p3, float alpha, float[] out) {
            float a2 = alpha * alpha;
            float a3 = a2 * alpha;
            for (int c = 0; c < 3; c++) {
                out[c] = 0.5f * (
                        (2f * p1[c])
                                + (-p0[c] + p2[c]) * alpha
                                + (2f * p0[c] - 5f * p1[c] + 4f * p2[c] - p3[c]) * a2
                                + (-p0[c] + 3f * p1[c] - 3f * p2[c] + p3[c]) * a3
                );
            }
        }

        private static boolean approxEqual3(float[] a, float[] b) {
            return Math.abs(a[0] - b[0]) <= 1e-3f
                    && Math.abs(a[1] - b[1]) <= 1e-3f
                    && Math.abs(a[2] - b[2]) <= 1e-3f;
        }
    }

    public static final class BoneTrack {
        public final Channel rotation; // radians
        public final Channel position; // blocks (bedrock units / 16)
        public final Channel scale;

        BoneTrack(Channel rotation, Channel position, Channel scale) {
            this.rotation = rotation;
            this.position = position;
            this.scale = scale;
        }
    }

    public static Map<String, BedrockAnimation> parseAll(Reader reader) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        JsonObject animsObj = root.getAsJsonObject("animations");
        Map<String, BedrockAnimation> map = new LinkedHashMap<>();
        if (animsObj == null) return map;

        for (Map.Entry<String, JsonElement> entry : animsObj.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            String animName = entry.getKey();
            JsonObject ao = entry.getValue().getAsJsonObject();

            float length = ao.has("animation_length") ? ao.get("animation_length").getAsFloat() : 0f;
            boolean loop = ao.has("loop") && ao.get("loop").isJsonPrimitive()
                    && ao.get("loop").getAsJsonPrimitive().isBoolean() && ao.get("loop").getAsBoolean();

            Map<String, BoneTrack> boneTracks = new LinkedHashMap<>();
            if (ao.has("bones") && ao.get("bones").isJsonObject()) {
                for (Map.Entry<String, JsonElement> be : ao.getAsJsonObject("bones").entrySet()) {
                    if (!be.getValue().isJsonObject()) continue;
                    JsonObject bo = be.getValue().getAsJsonObject();
                    Channel rot = parseChannel(bo.get("rotation"), true, false);
                    Channel pos = parseChannel(bo.get("position"), false, true);
                    Channel scl = parseChannel(bo.get("scale"), false, false);
                    if (rot != null || pos != null || scl != null) {
                        boneTracks.put(be.getKey(), new BoneTrack(rot, pos, scl));
                    }
                }
            }

            List<SoundKeyframe> sounds = new ArrayList<>();
            if (ao.has("sound_effects") && ao.get("sound_effects").isJsonObject()) {
                for (Map.Entry<String, JsonElement> se : ao.getAsJsonObject("sound_effects").entrySet()) {
                    float t;
                    try {
                        t = Float.parseFloat(se.getKey());
                    } catch (NumberFormatException ignored) {
                        continue;
                    }
                    if (se.getValue().isJsonObject()) {
                        JsonObject so = se.getValue().getAsJsonObject();
                        if (so.has("effect") && so.get("effect").isJsonPrimitive()) {
                            sounds.add(new SoundKeyframe(t, so.get("effect").getAsString()));
                        }
                    }
                }
                sounds.sort(Comparator.comparingDouble(SoundKeyframe::time));
            }

            if (length <= 0f) {
                float maxT = 0f;
                for (BoneTrack bt : boneTracks.values()) {
                    maxT = Math.max(maxT, channelMaxTime(bt.rotation));
                    maxT = Math.max(maxT, channelMaxTime(bt.position));
                    maxT = Math.max(maxT, channelMaxTime(bt.scale));
                }
                length = maxT;
            }

            map.put(animName, new BedrockAnimation(animName, length, loop, boneTracks, sounds));
        }
        return map;
    }

    private static float channelMaxTime(Channel ch) {
        if (ch == null || ch.frames.isEmpty()) return 0f;
        return ch.frames.get(ch.frames.size() - 1).time;
    }

    private static Channel parseChannel(JsonElement el, boolean toRadians, boolean divide16) {
        if (el == null || el.isJsonNull()) return null;
        List<Keyframe> list = new ArrayList<>();
        if (el.isJsonArray()) {
            float[] v = parseVec3(el, toRadians, divide16);
            if (v != null) list.add(new Keyframe(0f, v, v, LerpMode.LINEAR));
        } else if (el.isJsonObject()) {
            JsonObject obj = el.getAsJsonObject();
            if (obj.has("vector") && obj.get("vector").isJsonArray()) {
                float[] v = parseVec3(obj.get("vector"), toRadians, divide16);
                if (v != null) list.add(new Keyframe(0f, v, v, LerpMode.LINEAR));
            } else {
                for (Map.Entry<String, JsonElement> ke : obj.entrySet()) {
                    float t;
                    try {
                        t = Float.parseFloat(ke.getKey());
                    } catch (NumberFormatException ignored) {
                        continue;
                    }
                    Keyframe kf = parseKeyframe(t, ke.getValue(), toRadians, divide16);
                    if (kf != null) list.add(kf);
                }
                list.sort(Comparator.comparingDouble(Keyframe::time));
            }
        }
        return list.isEmpty() ? null : new Channel(list);
    }

    private static Keyframe parseKeyframe(float time, JsonElement el, boolean toRadians, boolean divide16) {
        if (el.isJsonArray()) {
            float[] v = parseVec3(el, toRadians, divide16);
            return v == null ? null : new Keyframe(time, v, v, LerpMode.LINEAR);
        }
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            LerpMode mode = (o.has("lerp_mode") && "catmullrom".equalsIgnoreCase(o.get("lerp_mode").getAsString()))
                    ? LerpMode.CATMULLROM : LerpMode.LINEAR;
            if (o.has("vector")) {
                float[] v = parseVec3(o.get("vector"), toRadians, divide16);
                return v == null ? null : new Keyframe(time, v, v, mode);
            }
            float[] pre = o.has("pre") ? parseVec3(o.get("pre"), toRadians, divide16) : null;
            float[] post = o.has("post") ? parseVec3(o.get("post"), toRadians, divide16) : null;
            if (pre == null && post == null) return null;
            if (pre == null) pre = post;
            if (post == null) post = pre;
            return new Keyframe(time, pre, post, mode);
        }
        return null;
    }

    private static float[] parseVec3(JsonElement el, boolean toRadians, boolean divide16) {
        if (el == null || !el.isJsonArray()) return null;
        JsonArray arr = el.getAsJsonArray();
        if (arr.size() < 3) return null;
        float x = asFloat(arr.get(0));
        float y = asFloat(arr.get(1));
        float z = asFloat(arr.get(2));
        if (toRadians) {
            x = (float) Math.toRadians(x);
            y = (float) Math.toRadians(y);
            z = (float) Math.toRadians(z);
        }
        if (divide16) {
            x /= 16f;
            y /= 16f;
            z /= 16f;
        }
        return new float[]{x, y, z};
    }

    private static float asFloat(JsonElement el) {
        if (el == null || el.isJsonNull()) return 0f;
        if (el.isJsonPrimitive()) {
            var p = el.getAsJsonPrimitive();
            if (p.isNumber()) return p.getAsFloat();
            if (p.isString()) {
                try {
                    return Float.parseFloat(p.getAsString().trim());
                } catch (NumberFormatException ignored) {
                    return 0f;
                }
            }
        }
        return 0f;
    }

    // ---- TACZ-Faithful Multi-Track Animator ----

    public static final class Animator {
        private enum MoveState {
            NONE, IDLE, WALK_FORWARD, WALK_BACKWARD, WALK_SIDEWAY, RUN_START, RUN, RUN_HOLD, RUN_END
        }

        private static final class TrackState {
            BedrockAnimation anim;
            BedrockAnimation prevAnim;
            float time;
            float prevTime;
            float transitionDur;
            float transitionElapsed;
            boolean loop;
            boolean holdOnFinish;
            boolean finished;
            boolean externalTime;
            float fadeOutDur;
            float fadeOutElapsed;
            int nextSoundIdx;

            void play(BedrockAnimation next, boolean loop, float transitionSec, boolean externalTime) {
                play(next, loop, false, transitionSec, externalTime);
            }

            void play(BedrockAnimation next, boolean loop, boolean holdOnFinish, float transitionSec, boolean externalTime) {
                if (next == null) return;
                if (transitionSec > 0f && this.anim != null) {
                    this.prevAnim = this.anim;
                    this.prevTime = this.time;
                    this.transitionDur = transitionSec;
                    this.transitionElapsed = 0f;
                } else {
                    this.prevAnim = null;
                    this.transitionDur = 0f;
                    this.transitionElapsed = 0f;
                }
                this.anim = next;
                this.time = 0f;
                this.loop = loop;
                this.holdOnFinish = holdOnFinish;
                this.finished = false;
                this.externalTime = externalTime;
                this.fadeOutDur = 0f;
                this.fadeOutElapsed = 0f;
                this.nextSoundIdx = 0;
            }

            void setNormalizedProgress(float progress01) {
                if (anim == null || anim.length <= 0f) return;
                float p = progress01 - (float) Math.floor(progress01);
                this.time = p * anim.length;
            }

            void stop() {
                this.anim = null;
                this.prevAnim = null;
                this.holdOnFinish = false;
                this.finished = true;
                this.fadeOutDur = 0f;
                this.fadeOutElapsed = 0f;
            }

            boolean isActive() {
                return anim != null && (!finished || holdOnFinish || fadeOutElapsed < fadeOutDur);
            }

            boolean isPlayingAction() {
                return anim != null && !finished;
            }

            float currentWeight() {
                if (anim == null) return 0f;
                if (!finished || holdOnFinish) return 1f;
                if (fadeOutDur <= 1e-5f) return 0f;
                float t = Math.min(1f, Math.max(0f, fadeOutElapsed / fadeOutDur));
                return 1f - smoothstep(t);
            }

            void advance(float dt, Consumer<String> soundCallback, float autoFadeOutDur) {
                if (anim == null) return;
                if (transitionDur > 0f) {
                    transitionElapsed += dt;
                    if (transitionElapsed >= transitionDur) {
                        prevAnim = null;
                        transitionDur = 0f;
                    }
                }
                if (finished) {
                    if (!holdOnFinish && fadeOutDur > 0f) {
                        fadeOutElapsed += dt;
                        if (fadeOutElapsed >= fadeOutDur) {
                            stop();
                        }
                    }
                    return;
                }
                if (!externalTime) {
                    time += dt;
                    if (soundCallback != null && !anim.soundKeyframes.isEmpty()) {
                        while (nextSoundIdx < anim.soundKeyframes.size()
                                && anim.soundKeyframes.get(nextSoundIdx).time <= time) {
                            soundCallback.accept(anim.soundKeyframes.get(nextSoundIdx).effect);
                            nextSoundIdx++;
                        }
                    }
                    if (anim.length > 0f && time >= anim.length) {
                        if (loop) {
                            time = time % anim.length;
                            nextSoundIdx = 0;
                        } else {
                            time = anim.length;
                            finished = true;
                            fadeOutDur = holdOnFinish ? 0f : autoFadeOutDur;
                            fadeOutElapsed = 0f;
                        }
                    }
                }
            }
        }

        private final TrackState baseTrack = new TrackState();
        private final TrackState mainTrack = new TrackState();
        private final TrackState moveTrack = new TrackState();

        private MoveState moveState = MoveState.NONE;
        private float walkDistAnchor = 0f;
        private float moveTrackWeight = 1f;

        private long lastNanos = 0L;
        private final float[] tmpA = new float[3];
        private final float[] tmpB = new float[3];
        private final Quaternionf qTmpA = new Quaternionf();
        private final Quaternionf qTmpB = new Quaternionf();
        private final Quaternionf qIdent = new Quaternionf();

        public void reset() {
            baseTrack.stop();
            mainTrack.stop();
            moveTrack.stop();
            moveState = MoveState.NONE;
            walkDistAnchor = 0f;
            moveTrackWeight = 1f;
            lastNanos = 0L;
        }

        public void playBase(BedrockAnimation anim) {
            baseTrack.play(anim, true, 0f, false);
        }

        public void playMain(BedrockAnimation anim, float transitionSec) {
            mainTrack.play(anim, false, transitionSec, false);
        }

        public boolean isMainPlaying() {
            return mainTrack.isPlayingAction();
        }

        /**
         * Updates the TACZ-faithful movement state machine ({@code idle}, {@code walk_forward},
         * {@code walk_backward}, {@code walk_sideway}, {@code run_start}, {@code run}, {@code run_hold}, {@code run_end})
         * synchronized to {@code walkDist % 2.0}.
         */
        public void updateMovement(
                boolean smoothEnabled,
                boolean sprintEnabled,
                boolean moving,
                boolean sprinting,
                boolean onGround,
                boolean forward,
                boolean backward,
                boolean strafe,
                float walkDist,
                Map<String, BedrockAnimation> anims
        ) {
            if (!smoothEnabled) {
                if (moveState != MoveState.NONE) {
                    moveTrack.stop();
                    moveState = MoveState.NONE;
                }
                return;
            }

            boolean actionBusy = mainTrack.isPlayingAction();
            boolean wantRun = sprintEnabled && sprinting && moving && !actionBusy;

            if (wantRun) {
                if (!onGround) {
                    if (moveState != MoveState.RUN_HOLD) {
                        BedrockAnimation runHold = anims.get("run_hold");
                        if (runHold != null) {
                            moveTrack.play(runHold, true, 0.30f, false);
                        } else {
                            BedrockAnimation idle = anims.get("idle");
                            if (idle != null) moveTrack.play(idle, true, 0.30f, false);
                        }
                        moveState = MoveState.RUN_HOLD;
                    }
                } else {
                    if (moveState == MoveState.RUN_HOLD) {
                        BedrockAnimation run = anims.get("run");
                        if (run != null) {
                            walkDistAnchor = walkDist;
                            moveTrack.play(run, true, false, 0.20f, true);
                            moveState = MoveState.RUN;
                        }
                    } else if (moveState != MoveState.RUN_START && moveState != MoveState.RUN) {
                        BedrockAnimation runStart = anims.get("run_start");
                        BedrockAnimation run = anims.get("run");
                        walkDistAnchor = walkDist;
                        if (runStart != null) {
                            moveTrack.play(runStart, false, true, 0.14f, false);
                            moveState = MoveState.RUN_START;
                        } else if (run != null) {
                            moveTrack.play(run, true, false, 0.20f, true);
                            moveState = MoveState.RUN;
                        }
                    } else if (moveState == MoveState.RUN_START && moveTrack.finished) {
                        BedrockAnimation run = anims.get("run");
                        if (run != null) {
                            walkDistAnchor = walkDist;
                            moveTrack.play(run, true, false, 0.12f, true);
                            moveState = MoveState.RUN;
                        }
                    }
                    if (moveState == MoveState.RUN) {
                        float phase = ((walkDist - walkDistAnchor) % 2.0f) / 2.0f;
                        moveTrack.setNormalizedProgress(phase);
                    }
                }
                return;
            }

            // Transitioning out of sprint -> play run_end smoothly if available
            if (moveState == MoveState.RUN || moveState == MoveState.RUN_START || moveState == MoveState.RUN_HOLD) {
                BedrockAnimation runEnd = anims.get("run_end");
                if (runEnd != null && !actionBusy) {
                    moveTrack.play(runEnd, false, true, 0.14f, false);
                    moveState = MoveState.RUN_END;
                    return;
                }
            }
            if (moveState == MoveState.RUN_END) {
                if (!moveTrack.finished && !actionBusy) {
                    return;
                }
            }

            // Walking or Idle
            if (moving && onGround) {
                MoveState target;
                String animKey;
                if (forward && !backward) {
                    target = MoveState.WALK_FORWARD;
                    animKey = "walk_forward";
                } else if (backward && !forward) {
                    target = MoveState.WALK_BACKWARD;
                    animKey = "walk_backward";
                } else if (strafe) {
                    target = MoveState.WALK_SIDEWAY;
                    animKey = "walk_sideway";
                } else {
                    target = MoveState.WALK_FORWARD;
                    animKey = "walk_forward";
                }

                if (moveState != target) {
                    BedrockAnimation walkAnim = anims.get(animKey);
                    if (walkAnim == null) walkAnim = anims.get("walk_forward");
                    if (walkAnim != null) {
                        walkDistAnchor = walkDist;
                        moveTrack.play(walkAnim, true, 0.32f, true);
                    }
                    moveState = target;
                }
                float phase = ((walkDist - walkDistAnchor) % 2.0f) / 2.0f;
                moveTrack.setNormalizedProgress(phase);
            } else {
                if (moveState != MoveState.IDLE) {
                    BedrockAnimation idle = anims.get("idle");
                    if (idle != null) {
                        moveTrack.play(idle, true, onGround ? 0.35f : 0.45f, false);
                    } else {
                        moveTrack.stop();
                    }
                    moveState = MoveState.IDLE;
                }
            }
        }

        public float stepAndApply(BedrockModel model, Consumer<String> soundCallback) {
            long now = System.nanoTime();
            float dt = lastNanos == 0L ? 0.016f : (float) ((now - lastNanos) * 1e-9);
            lastNanos = now;
            if (dt > 0.1f) dt = 0.1f;
            if (dt < 0f) dt = 0f;

            baseTrack.advance(dt, null, 0f);
            mainTrack.advance(dt, soundCallback, 0.15f);
            moveTrack.advance(dt, null, 0f);

            // Smoothly fade movement track out during main actions (draw/inspect/slash) and back in afterward
            float targetMoveW = mainTrack.isPlayingAction() ? 0f : 1f;
            float rate = dt * 7.5f;
            if (moveTrackWeight < targetMoveW) moveTrackWeight = Math.min(targetMoveW, moveTrackWeight + rate);
            else if (moveTrackWeight > targetMoveW) moveTrackWeight = Math.max(targetMoveW, moveTrackWeight - rate);

            model.resetAnimationTransforms();
            if (baseTrack.anim != null) applyTrack(model, baseTrack, false, 1f);
            if (mainTrack.isActive()) {
                float w = mainTrack.currentWeight();
                if (w > 1e-3f) applyTrack(model, mainTrack, false, w);
            }
            if (moveTrack.isActive() && moveTrackWeight > 1e-3f) {
                applyTrack(model, moveTrack, true, moveTrackWeight);
            }
            return dt;
        }

        private void applyTrack(BedrockModel model, TrackState track, boolean additive, float weight) {
            BedrockAnimation cur = track.anim;
            if (cur == null || weight <= 1e-4f) return;
            float rawBlend = (track.prevAnim != null && track.transitionDur > 1e-5f)
                    ? Math.min(1f, Math.max(0f, track.transitionElapsed / track.transitionDur))
                    : 1f;
            float blend = rawBlend < 1f ? smoothstep(rawBlend) : 1f;

            boolean curLoop = track.loop || cur.loop;
            boolean prevLoop = track.prevAnim != null && track.prevAnim.loop;
            float prevLen = track.prevAnim != null ? track.prevAnim.length : 0f;

            for (Map.Entry<String, BoneTrack> entry : cur.boneTracks.entrySet()) {
                BedrockModel.Part part = model.getPart(entry.getKey());
                if (part == null) continue;
                BoneTrack bt = entry.getValue();
                BoneTrack prevBt = (blend < 1f && track.prevAnim != null)
                        ? track.prevAnim.boneTracks.get(entry.getKey()) : null;

                if (bt.position != null) {
                    float[] pos = bt.position.sample(track.time, curLoop, cur.length, tmpA);
                    if (pos != null) {
                        float px = pos[0], py = pos[1], pz = pos[2];
                        if (blend < 1f) {
                            float prevX = 0f, prevY = 0f, prevZ = 0f;
                            if (prevBt != null && prevBt.position != null) {
                                float[] prev = prevBt.position.sample(track.prevTime, prevLoop, prevLen, tmpB);
                                if (prev != null) {
                                    prevX = prev[0];
                                    prevY = prev[1];
                                    prevZ = prev[2];
                                }
                            }
                            px = prevX + (px - prevX) * blend;
                            py = prevY + (py - prevY) * blend;
                            pz = prevZ + (pz - prevZ) * blend;
                        }
                        if (additive) {
                            part.offsetX += px * weight;
                            part.offsetY -= py * weight;
                            part.offsetZ += pz * weight;
                        } else if (weight >= 0.999f) {
                            part.offsetX = px;
                            part.offsetY = -py;
                            part.offsetZ = pz;
                        } else {
                            part.offsetX = part.offsetX + (px - part.offsetX) * weight;
                            part.offsetY = part.offsetY + (-py - part.offsetY) * weight;
                            part.offsetZ = part.offsetZ + (pz - part.offsetZ) * weight;
                        }
                    }
                }

                if (bt.rotation != null) {
                    float[] rot = bt.rotation.sample(track.time, curLoop, cur.length, tmpA);
                    if (rot != null) {
                        toBedrockQuat(rot[0], rot[1], rot[2], qTmpA);
                        if (blend < 1f) {
                            if (prevBt != null && prevBt.rotation != null) {
                                float[] prev = prevBt.rotation.sample(track.prevTime, prevLoop, prevLen, tmpB);
                                if (prev != null) toBedrockQuat(prev[0], prev[1], prev[2], qTmpB);
                                else qTmpB.identity();
                            } else {
                                qTmpB.identity();
                            }
                            qTmpB.slerp(qTmpA, blend);
                            qTmpA.set(qTmpB);
                        }
                        if (additive) {
                            if (weight < 0.999f) {
                                qTmpB.set(qIdent).slerp(qTmpA, weight);
                                part.additionalQuaternion.mul(qTmpB);
                            } else {
                                part.additionalQuaternion.mul(qTmpA);
                            }
                        } else if (weight >= 0.999f) {
                            part.additionalQuaternion.set(qTmpA);
                        } else {
                            part.additionalQuaternion.slerp(qTmpA, weight);
                        }
                    }
                }

                if (bt.scale != null) {
                    float[] scl = bt.scale.sample(track.time, curLoop, cur.length, tmpA);
                    if (scl != null) {
                        float sx = scl[0], sy = scl[1], sz = scl[2];
                        if (blend < 1f) {
                            float psx = 1f, psy = 1f, psz = 1f;
                            if (prevBt != null && prevBt.scale != null) {
                                float[] prev = prevBt.scale.sample(track.prevTime, prevLoop, prevLen, tmpB);
                                if (prev != null) {
                                    psx = prev[0];
                                    psy = prev[1];
                                    psz = prev[2];
                                }
                            }
                            sx = psx + (sx - psx) * blend;
                            sy = psy + (sy - psy) * blend;
                            sz = psz + (sz - psz) * blend;
                        }
                        if (additive) {
                            part.xScale *= 1f + (sx - 1f) * weight;
                            part.yScale *= 1f + (sy - 1f) * weight;
                            part.zScale *= 1f + (sz - 1f) * weight;
                        } else if (weight >= 0.999f) {
                            part.xScale = sx;
                            part.yScale = sy;
                            part.zScale = sz;
                        } else {
                            part.xScale = part.xScale + (sx - part.xScale) * weight;
                            part.yScale = part.yScale + (sy - part.yScale) * weight;
                            part.zScale = part.zScale + (sz - part.zScale) * weight;
                        }
                    }
                }
            }

            // Smoothly fade out bones that were animated in prevAnim but not in cur (e.g., run -> walk_forward)
            if (blend < 1f && track.prevAnim != null) {
                float rem = (1f - blend) * weight;
                if (rem > 1e-4f) {
                    for (Map.Entry<String, BoneTrack> entry : track.prevAnim.boneTracks.entrySet()) {
                        if (cur.boneTracks.containsKey(entry.getKey())) continue;
                        BedrockModel.Part part = model.getPart(entry.getKey());
                        if (part == null) continue;
                        BoneTrack prevBt = entry.getValue();
                        if (prevBt.position != null) {
                            float[] prev = prevBt.position.sample(track.prevTime, prevLoop, prevLen, tmpB);
                            if (prev != null) {
                                if (additive) {
                                    part.offsetX += prev[0] * rem;
                                    part.offsetY -= prev[1] * rem;
                                    part.offsetZ += prev[2] * rem;
                                } else {
                                    part.offsetX = part.offsetX + (prev[0] - part.offsetX) * rem;
                                    part.offsetY = part.offsetY + (-prev[1] - part.offsetY) * rem;
                                    part.offsetZ = part.offsetZ + (prev[2] - part.offsetZ) * rem;
                                }
                            }
                        }
                        if (prevBt.rotation != null) {
                            float[] prev = prevBt.rotation.sample(track.prevTime, prevLoop, prevLen, tmpB);
                            if (prev != null) {
                                toBedrockQuat(prev[0], prev[1], prev[2], qTmpB);
                                if (additive) {
                                    qTmpA.set(qIdent).slerp(qTmpB, rem);
                                    part.additionalQuaternion.mul(qTmpA);
                                } else {
                                    part.additionalQuaternion.slerp(qTmpB, rem);
                                }
                            }
                        }
                    }
                }
            }
        }

        private static float smoothstep(float t) {
            return t * t * (3f - 2f * t);
        }

        private static void toBedrockQuat(float radX, float radY, float radZ, Quaternionf out) {
            out.identity().rotateZYX(radZ, radY, radX);
        }
    }
}

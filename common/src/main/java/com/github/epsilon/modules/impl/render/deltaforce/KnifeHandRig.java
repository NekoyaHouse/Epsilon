package com.github.epsilon.modules.impl.render.deltaforce;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Camera-space palm anchoring and the original per-clip grip corrections, evaluated locally. */
public final class KnifeHandRig {
    public record Frame(Matrix4f weapon, Matrix4f rightWrist, Matrix4f leftWrist, Matrix4f rightForearm, Matrix4f leftForearm) {}
    private KnifeHandRig() {}

    public static Frame sample(KnifeData data, KnifeData.Pose[] hands, String clip, double time, float scale) {
        Matrix4f right = hands[1].matrix(), left = hands[2].matrix();
        Vector3f rightPalm = palm(data, right, true), leftPalm = palm(data, left, false);
        Matrix4f weapon = new Matrix4f().translation(rightPalm).scale(scale)
            .translate(-rightPalm.x, -rightPalm.y, -rightPalm.z).mul(hands[0].matrix());
        leftPalm.sub(rightPalm).mul(scale).add(rightPalm);
        rightPalm.add(weapon.transformDirection(adjustment(data.gripAdjustments, weapon, rightPalm, clip, time, true), new Vector3f()));
        leftPalm.add(weapon.transformDirection(adjustment(data.gripAdjustments, weapon, leftPalm, clip, time, false), new Vector3f()));
        Matrix4f[] rightArm = arm(right, hands[3].matrix(), rightPalm, palmLength(data, true));
        Matrix4f[] leftArm = arm(left, hands[4].matrix(), leftPalm, palmLength(data, false));
        return new Frame(weapon, rightArm[0], leftArm[0], rightArm[1], leftArm[1]);
    }

    public static float palmLength(KnifeData data, boolean right) {
        String key = right ? "rightPalmLengthMeters" : "leftPalmLengthMeters";
        return data.grip.has(key) ? data.grip.get(key).getAsFloat() : .1037836f;
    }

    private static Vector3f palm(KnifeData data, Matrix4f wrist, boolean right) {
        JsonObject side = data.grip.getAsJsonObject(right ? "right" : "left");
        Vector3f offset = right ? new Vector3f(-.07459683f, -.01210031f, .01639169f)
            : new Vector3f(.07459683f, .01210031f, -.01639187f);
        if (side != null && side.has("palmOffset")) offset = vector(side.getAsJsonArray("palmOffset"));
        return wrist.transformPosition(offset, new Vector3f());
    }

    private static Matrix4f[] arm(Matrix4f wrist, Matrix4f forearm, Vector3f center, float palmLength) {
        Vector3f elbow = forearm.getTranslation(new Vector3f());
        Vector3f direction = wrist.getTranslation(new Vector3f()).sub(elbow);
        float length = direction.length();
        if (length < 1e-5f) return new Matrix4f[]{wrist, forearm};
        direction.div(length);
        Vector3f corrected = new Vector3f(center).fma(-palmLength, direction);
        return new Matrix4f[]{new Matrix4f(wrist).setTranslation(corrected),
            new Matrix4f(forearm).setTranslation(new Vector3f(corrected).fma(-length, direction))};
    }

    private static Vector3f adjustment(JsonObject settings, Matrix4f weapon, Vector3f palm, String clip, double time, boolean right) {
        Vector3f result = new Vector3f();
        String proximityName = right ? "nearGrip" : "leftNearGrip";
        if (settings.has(proximityName)) {
            JsonObject near = settings.getAsJsonObject(proximityName);
            Vector3f local = new Matrix4f(weapon).invert().transformPosition(new Vector3f(palm));
            float distance = local.distance(vector(near.getAsJsonArray("reference")));
            float full = near.get("fullDistance").getAsFloat(), release = near.get("releaseDistance").getAsFloat();
            float weight = 1 - smooth((distance - full) / (release - full));
            result.set(vector(near.getAsJsonArray("offset"))).mul(weight);
        }
        String tracksName = right ? "clips" : "leftClips";
        JsonObject tracks = settings.getAsJsonObject(tracksName);
        if (tracks == null) return result;
        String key = tracks.has(clip) ? clip : clip.replace("sheathed_", "");
        JsonArray segments = tracks.getAsJsonArray(key);
        if (segments == null) return result;
        for (var element : segments) {
            JsonObject segment = element.getAsJsonObject();
            double start = segment.get("start").getAsDouble(), end = segment.get("end").getAsDouble();
            if (time < start || time > end) continue;
            double fade = segment.get("fade").getAsDouble();
            float weight = fade > 0 ? smooth(Math.min(time - start, end - time) / fade) : 1;
            Vector3f offset;
            if (segment.has("offset")) offset = vector(segment.getAsJsonArray("offset"));
            else {
                JsonArray samples = segment.getAsJsonArray("samples");
                int first = 0, last = samples.size() - 1;
                while (last - first > 1) {
                    int middle = (first + last) >>> 1;
                    if (time < samples.get(middle).getAsJsonObject().get("time").getAsDouble()) last = middle;
                    else first = middle;
                }
                JsonObject a = samples.get(first).getAsJsonObject(), b = samples.get(last).getAsJsonObject();
                double t0 = a.get("time").getAsDouble(), t1 = b.get("time").getAsDouble();
                float blend = t1 > t0 ? (float) Math.max(0, Math.min(1, (time - t0) / (t1 - t0))) : 0;
                offset = vector(a.getAsJsonArray("offset")).lerp(vector(b.getAsJsonArray("offset")), blend);
            }
            result.fma(weight, offset);
            break;
        }
        return result;
    }
    private static float smooth(double value) {
        float v = (float) Math.max(0, Math.min(1, value));
        return v * v * (3 - 2 * v);
    }
    private static Vector3f vector(JsonArray values) { return new Vector3f(values.get(0).getAsFloat(), values.get(1).getAsFloat(), values.get(2).getAsFloat()); }
}

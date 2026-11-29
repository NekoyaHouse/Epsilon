package com.github.epsilon.modules.impl.movement.elytrafly;

import java.util.function.Function;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Airborne axis-limit algorithms ported from SlimefunHelper ElytraOptimizeUtils,
 * d942e9aab12b7c9163d6e06d9567d6c065338ae5 (GPL-3.0).
 * State is owned by one controller; simulation never mutates global player state.
 * Fluid and packet-queue extensions of ElytraExtra are outside this air-flight pipeline.
 */
public final class ElytraAxisLimiter {
    public Vec3 lastVelocity = Vec3.ZERO;
    public float lastPitch;
    public float lastYaw;
    public double gravity = 0.08;
    public double amount = 1.7;
    public double threshold = 1E-4;
    public Double upwardSpeedLimit;
    public Double downwardSpeedLimit;
    public boolean supportsDuplicateRotation;
    private Vec3 overrideVelocity;

    private static final float V5_PITCH = -89.9F;
    private static final int V5_YAW_CANDIDATE_COUNT = 360;
    private final double[] V5_EXTRA_YAWS = {0.0D, 90.0D, 180.0D, 270.0D};
    private final double V5_FALLBACK_REQUEST_SPEED = 1.7D;
    private final double V5_EPSILON = 1E-9D;
    private final double V3_GREEDY_REQUEST_SPEED = 1.7D;
    private final float[] V3_GREEDY_YAWS = {45.0F, 135.0F, 225.0F, 315.0F};

    public AxisLimit getPullupOnlyAl(AxisLimit al) {
        return switch (al) {
            case V3, V3_PULLUP_ONLY -> AxisLimit.V3_PULLUP_ONLY;
            case V4, V5, V5_PULLUP_ONLY -> AxisLimit.V5_PULLUP_ONLY;
            default -> al;
        };
    }

    public Vec2 calculateBestPullupSpeed(float pitch, float yaw, AxisLimit al) {
        if (al == null) return new Vec2(pitch, yaw);
        Vec3 vec3d = FlightPhysics.pitchYawToRotation(pitch, yaw);
        switch (al) {
            case V3 -> {
                return calculateBestV3ClimbingSpeed(pitch, yaw);
            }
            case V3_PULLUP_ONLY -> {
                return calculateBestV3GreedyClimbingSpeed();
            }
            case V4 -> {
                if (!supportsDuplicateRotation) {
                    return calculateBestV3ClimbingSpeed(pitch, yaw);
                }
                return calculateBestV4ClimbingSpeed(pitch, yaw);
            }
            case V5 -> {
                if (!supportsDuplicateRotation) {
                    return calculateBestV3ClimbingSpeed(pitch, yaw);
                }
                if (pitch < V5_PITCH) {
                    return new Vec2(pitch, yaw);
                }
                double pitchDeg = -5;
                if (pitch > pitchDeg) {
                    return new Vec2(pitch, yaw);
                }
                return new Vec2(V5_PITCH, yaw);
            }
            case V5_PULLUP_ONLY -> {
                if (!supportsDuplicateRotation) {
                    return calculateBestV3GreedyClimbingSpeed();
                }
                return calculateBestV5ClimbingSpeed(pitch, yaw);
            }
            case V1 -> {
                double horizontal = vec3d.horizontalDistance();
                if (horizontal < 1E-6) {
                    vec3d = vec3d.with(Direction.Axis.X, 5);
                    horizontal = vec3d.horizontalDistance();
                }
                double pitchDeg = -36;
                double pitchRad = Math.toRadians(pitchDeg);

                double newY = -horizontal * Math.tan(pitchRad);

                return new Vec2(-36.0F, yaw);
            }
            case V2 -> {
                double horizontal = vec3d.horizontalDistance();
                if (horizontal < 1E-6) {
                    vec3d = vec3d.with(Direction.Axis.X, 5);
                    horizontal = vec3d.horizontalDistance();
                }
                double pitchDeg = -54.5;
                double pitchRad = Math.toRadians(pitchDeg);

                double newY = -horizontal * Math.tan(pitchRad);

                return new Vec2(-54.5F, yaw);
            }
        }
        return new Vec2(pitch, yaw);
    }

    public float calculateBestPullUpAngle(float yaw, AxisLimit al) {
        return calculateBestPullUpRotation(yaw, al).x;
    }

    public Vec2 calculateBestPullUpRotation(float yaw, AxisLimit al) {
        return calculateBestPullupSpeed(-45.0F, yaw, al);
    }

    public Vec2 calculateBestV3ClimbingSpeed(float pitch, float yaw) {
        float yawDeg = yaw;

        double yawRad = Math.toRadians(yawDeg);
        double sinY = Math.abs(Math.sin(yawRad));
        double cosY = Math.abs(Math.cos(yawRad));
        double M = Math.max(sinY, cosY);

        double cosPitchCrit = 0.5 / M;

        double newPitchRad = -Math.acos(cosPitchCrit);
        float newPitchDeg = (float) Math.toDegrees(newPitchRad);

        return new Vec2(newPitchDeg, yawDeg);
    }

    public Vec2 calculateBestV3GreedyClimbingSpeed() {

        Vec3 velocity = lastVelocity;
        Vec3 previousLook = FlightPhysics.pitchYawToRotation(
                        lastPitch, lastYaw)
                .normalize();
        float previousYaw = FlightPhysics.rotationToPitchYaw(previousLook).y;
        double autoRescaleAmount = amount;
        double bestScore = Double.NEGATIVE_INFINITY;
        float bestYaw = previousYaw;
        float bestPitch = 45;
        float bestSecondYaw = previousYaw;
        for (float firstYaw : V3_GREEDY_YAWS) {
            Vec2 firstAngles = calculateBestV3ClimbingSpeed(-45.0F, firstYaw);
            Vec3 firstLook =
                    FlightPhysics.pitchYawToRotation(firstAngles.x, firstAngles.y).normalize();
            Vec3 firstRequest = firstLook.scale(V3_GREEDY_REQUEST_SPEED);
            Vec3 firstVelocity = simulateV3GreedyCandidate(
                    velocity, previousLook, firstRequest, firstAngles.x, firstAngles.y, autoRescaleAmount);
            for (float secondYaw : V3_GREEDY_YAWS) {
                Vec2 secondAngles = calculateBestV3ClimbingSpeed(-45.0F, secondYaw);
                Vec3 secondRequest = FlightPhysics.pitchYawToRotation(secondAngles.x, secondAngles.y)
                        .normalize()
                        .scale(V3_GREEDY_REQUEST_SPEED);
                Vec3 secondVelocity = simulateV3GreedyCandidate(
                        firstVelocity, firstLook, secondRequest, secondAngles.x, secondAngles.y, autoRescaleAmount);
                double score = firstVelocity.horizontalDistance() + secondVelocity.horizontalDistance();
                double currentDelta = absoluteYawDelta(firstYaw, previousYaw);
                double bestDelta = absoluteYawDelta(bestYaw, previousYaw);
                boolean currentSwitches = firstYaw != secondYaw;
                boolean bestSwitches = bestYaw != bestSecondYaw;
                if (score > bestScore
                        || (Double.compare(score, bestScore) == 0
                                && (currentSwitches != bestSwitches ? !currentSwitches : currentDelta < bestDelta))) {
                    bestScore = score;
                    bestYaw = firstYaw;
                    bestPitch = firstAngles.x;
                    bestSecondYaw = secondYaw;
                }
            }
        }
        return new Vec2(bestPitch, bestYaw);
    }

    private Vec3 simulateV3GreedyCandidate(
            Vec3 velocity, Vec3 previousLook, Vec3 request, float pitch, float yaw, double autoRescaleAmount) {
        Vec3 savedVelocity = lastVelocity;
        float savedPitch = lastPitch;
        float savedYaw = lastYaw;
        Vec2 previousAngles = FlightPhysics.rotationToPitchYaw(previousLook);
        lastVelocity = velocity;
        lastPitch = previousAngles.x;
        lastYaw = previousAngles.y;
        try {
            return applyAxisLimit30_Greedy(request, pitch, yaw, autoRescaleAmount, false);
        } finally {
            lastVelocity = savedVelocity;
            lastPitch = savedPitch;
            lastYaw = savedYaw;
        }
    }

    public Vec2 calculateBestV4ClimbingSpeed(float pitch, float yaw) {
        float yawDeg = yaw;
        double yawRad = Math.toRadians(yawDeg);
        double sinY = Math.abs(Math.sin(yawRad));
        double cosY = Math.abs(Math.cos(yawRad));
        double m = Math.max(sinY, cosY);

        double cosPitchCrit =
                supportsDuplicateRotation ? Math.max(-1.0, Math.min(1.0, 1.0 / m - 1.0)) : 0.5 / m;
        float newPitchDeg = (float) -Math.toDegrees(Math.acos(cosPitchCrit));
        return new Vec2(Math.clamp(newPitchDeg, -88, 88), yawDeg);
    }

    public Vec2 calculateBestV5ClimbingSpeed(float pitch, float yaw) {
        if (!supportsDuplicateRotation) {
            return calculateBestV3ClimbingSpeed(pitch, yaw);
        }
        double requestSpeed = 1.7D;
        double autoRescaleAmount = amount;
        Vec3 lastVelocity = this.lastVelocity;
        float previousYaw = yaw;
        double anchorYaw = lastVelocity.horizontalDistance() > V5_EPSILON
                ? Math.toDegrees(Math.atan2(-lastVelocity.x, lastVelocity.z))
                : previousYaw;

        float bestInputYaw = wrapV5Yaw(yaw);
        double bestScore = Double.NEGATIVE_INFINITY;
        float bestExtraYaw = 0.0F;
        for (int index = 0; index < V5_YAW_CANDIDATE_COUNT; index++) {
            float inputYaw = wrapV5Yaw(anchorYaw + index);
            for (double extraYaw : V5_EXTRA_YAWS) {
                double score = scoreV5Candidate(
                        lastVelocity, inputYaw, (float) extraYaw, V5_PITCH, yaw, requestSpeed, autoRescaleAmount);
                double yawDelta = absoluteYawDelta(inputYaw, previousYaw);
                double bestYawDelta = absoluteYawDelta(bestInputYaw, previousYaw);
                if (score > bestScore + V5_EPSILON
                        || (Math.abs(score - bestScore) <= V5_EPSILON
                                && (yawDelta < bestYawDelta - V5_EPSILON
                                        || (Math.abs(yawDelta - bestYawDelta) <= V5_EPSILON
                                                && extraYaw < bestExtraYaw)))) {
                    bestInputYaw = inputYaw;
                    bestExtraYaw = (float) extraYaw;
                    bestScore = score;
                }
            }
        }
        return new Vec2(V5_PITCH, bestInputYaw);
    }

    private record V5Bounds(double uMinX, double uMaxX, double uMinY, double uMaxY, double uMinZ, double uMaxZ) {}

    private float wrapV5Yaw(double yaw) {
        double wrapped = yaw % 360.0D;
        if (wrapped < 0.0D) wrapped += 360.0D;
        return (float) wrapped;
    }

    private double absoluteYawDelta(double left, double right) {
        double delta = (left - right + 180.0D) % 360.0D - 180.0D;
        return Math.abs(delta);
    }

    private Vec3 simulateV5Velocity(Vec3 velocity, Vec3 rotation) {
        return FlightPhysics.glide(velocity, rotation, gravity);
    }

    private V5Bounds calculateV5Bounds(
            Vec3 lastVelocity,
            Vec3 simulated,
            Vec3 currentLook,
            Vec3 extraLook,
            Vec3 currentMotion,
            double autoRescaleAmount) {
        double antiTickSkipping = 0.05D;
        currentLook = currentLook.normalize();
        extraLook = extraLook.normalize();

        double minX = Math.min(-antiTickSkipping, currentLook.x) + Math.min(-antiTickSkipping, extraLook.x);
        double minY = Math.min(-antiTickSkipping, currentLook.y) + Math.min(-antiTickSkipping, extraLook.y);
        double minZ = Math.min(-antiTickSkipping, currentLook.z) + Math.min(-antiTickSkipping, extraLook.z);
        double maxX = Math.max(antiTickSkipping, currentLook.x) + Math.max(antiTickSkipping, extraLook.x);
        double maxY = Math.max(antiTickSkipping, currentLook.y) + Math.max(antiTickSkipping, extraLook.y);
        double maxZ = Math.max(antiTickSkipping, currentLook.z) + Math.max(antiTickSkipping, extraLook.z);

        double threshold = Math.min(autoRescaleAmount, currentMotion.length());
        minX = Math.max(-threshold, minX * threshold);
        maxX = Math.min(threshold, maxX * threshold);
        minY = Math.max(-threshold, minY * threshold);
        maxY = Math.min(threshold, maxY * threshold);
        minZ = Math.max(-threshold, minZ * threshold);
        maxZ = Math.min(threshold, maxZ * threshold);

        double eMinX = Math.min(0.0D, minX - lastVelocity.x);
        double eMaxX = Math.max(0.0D, maxX - lastVelocity.x);
        double eMinY = Math.min(0.0D, minY - lastVelocity.y);
        double eMaxY = Math.max(0.0D, maxY - lastVelocity.y);
        double eMinZ = Math.min(0.0D, minZ - lastVelocity.z);
        double eMaxZ = Math.max(0.0D, maxZ - lastVelocity.z);
        double thresholdLeft = threshold;

        return new V5Bounds(
                simulated.x + eMinX + thresholdLeft,
                simulated.x + eMaxX - thresholdLeft,
                simulated.y + eMinY + thresholdLeft,
                simulated.y + eMaxY - thresholdLeft,
                simulated.z + eMinZ + thresholdLeft,
                simulated.z + eMaxZ - thresholdLeft);
    }

    private double scoreV5Candidate(
            Vec3 lastVelocity,
            float inputYaw,
            float extraYaw,
            float pitch,
            float currentInputYaw,
            double requestSpeed,
            double autoRescaleAmount) {
        Vec3 currentLook = FlightPhysics.pitchYawToRotation(pitch, inputYaw).normalize();
        Vec3 extraLook = FlightPhysics.pitchYawToRotation(0.0F, extraYaw).normalize();
        Vec3 request = currentLook.scale(requestSpeed);
        Vec3 simulated = simulateV5Velocity(lastVelocity, currentLook);
        V5Bounds bounds =
                calculateV5Bounds(lastVelocity, simulated, currentLook, extraLook, request, autoRescaleAmount);
        return Math.max(bounds.uMinX() * bounds.uMinX(), bounds.uMaxX() * bounds.uMaxX())
                + Math.max(bounds.uMinZ() * bounds.uMinZ(), bounds.uMaxZ() * bounds.uMaxZ());
    }

    private float getV5ExtraYaw(Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount) {
        Vec3 lastVelocity = this.lastVelocity;
        float inputYaw = yaw;
        float bestExtraYaw = 0.0F;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (double extraYaw : V5_EXTRA_YAWS) {
            double score = scoreV5Candidate(
                    lastVelocity, inputYaw, (float) extraYaw, pitch, yaw, currentMotion.length(), autoRescaleAmount);
            if (score > bestScore + V5_EPSILON
                    || (Math.abs(score - bestScore) <= V5_EPSILON && extraYaw < bestExtraYaw)) {
                bestExtraYaw = (float) extraYaw;
                bestScore = score;
            }
        }
        return bestExtraYaw;
    }

    public Vec2 calculateBestDownForwardSpeed(
            float pitch, float yaw, AxisLimit al, boolean natural, boolean downward) {
        if (al.isIn(AxisLimit.V3, AxisLimit.V3_PULLUP_ONLY)) {
            return downwardLimitor(pitch, yaw, 30.5F, natural, downward);
        }
        if (al.isIn(AxisLimit.V4, AxisLimit.V5, AxisLimit.V5_PULLUP_ONLY)) {
            if (!supportsDuplicateRotation) {
                return downwardLimitor(pitch, yaw, 30.5F, natural, downward);
            }
            return downwardLimitor(pitch, yaw, 5.0F, natural, downward);
        }
        if (al.isIn(AxisLimit.V1)) {
            return downwardLimitor(pitch, yaw, 36.0F, natural, downward);
        }
        return new Vec2(pitch, yaw);
    }

    private Vec2 downwardLimitor(float pitch, float yaw, float bestPitch, boolean natural, boolean downward) {
        if (downward && pitch > 75) {
            return new Vec2(pitch, yaw);
        }
        float pitchDeg = bestPitch;
        if (natural && pitch < pitchDeg) {
            return new Vec2(pitch, yaw);
        }
        return new Vec2(pitchDeg, yaw);
    }

    private void setOverridingFireworkVelocity(Vec3 vec3d) {
        overrideVelocity = vec3d;
    }

    public Vec3 applyAxisLimit(
            @Nullable AxisLimit al, Vec3 currentMotion, float pitch, float yaw, boolean applyGravity) {
        return applyAxisLimit(al, currentMotion, pitch, yaw, true, applyGravity);
    }

    private Vec3 applyAxisLimit(
            @Nullable AxisLimit al,
            Vec3 currentMotion,
            float pitch,
            float yaw,
            boolean apply,
            boolean applyGravity) {
        clearApplyOverrides(apply);
        Vec3 result;
        if (al == null) {
            result = applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, applyGravity);
        } else {
            double autoRescaleAmount = amount;
            result = switch (al) {
                case V1 -> applyAxisLimit1(currentMotion, pitch, yaw, apply);
                case V2 -> applyAxisLimit2(currentMotion, pitch, yaw, apply);
                case V3 -> applyAxisLimit3_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);
                case V3_PULLUP_ONLY -> applyAxisLimit3_1(currentMotion, pitch, yaw, autoRescaleAmount, apply);
                case V4 -> applyAxisLimit4(currentMotion, pitch, yaw, autoRescaleAmount, apply);
                case V5, V5_PULLUP_ONLY -> applyAxisLimit5_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);};
        }
        return result;
    }

    private void clearApplyOverrides(boolean apply) {
        if (apply) {
            extraRotation = null;
            setOverridingFireworkVelocity(null);
        }
    }

    private Vec3 applyAxisLimitWithoutAlgorithm(
            Vec3 currentMotion, float pitch, float yaw, boolean apply, boolean applyGravity) {
        if (currentMotion.lengthSqr() < 1E-6) {
            if (apply) setOverridingFireworkVelocity(currentMotion);
            return currentMotion;
        }
        Vec3 currentRotation = FlightPhysics.pitchYawToRotation(pitch, yaw);
        Vec3 cuttingMotion =
                FlightPhysics.glide(currentMotion, currentRotation, applyGravity ? gravity : 0.0);
        Vec3 lastTickVelocity = lastVelocity;
        Vec3 simulatedMotion = FlightPhysics.glide(lastTickVelocity, currentRotation, gravity);

        ElytraAxisLimiter extra = this;
        Vec3 previousRotation = FlightPhysics.pitchYawToRotation(
                lastPitch, lastYaw);
        Vec3 currentLook = currentRotation.normalize();
        Vec3 previousLook = previousRotation.normalize();
        double antiTickSkipping = 0.05;

        double threshold = currentMotion.length();
        double minX = Math.min(-antiTickSkipping, currentLook.x) + Math.min(-antiTickSkipping, previousLook.x);
        double minY = Math.min(-antiTickSkipping, currentLook.y) + Math.min(-antiTickSkipping, previousLook.y);
        double minZ = Math.min(-antiTickSkipping, currentLook.z) + Math.min(-antiTickSkipping, previousLook.z);
        double maxX = Math.max(antiTickSkipping, currentLook.x) + Math.max(antiTickSkipping, previousLook.x);
        double maxY = Math.max(antiTickSkipping, currentLook.y) + Math.max(antiTickSkipping, previousLook.y);
        double maxZ = Math.max(antiTickSkipping, currentLook.z) + Math.max(antiTickSkipping, previousLook.z);

        minX = Math.max(-threshold, minX * threshold);
        maxX = Math.min(threshold, maxX * threshold);
        minY = Math.max(-threshold, minY * threshold);
        maxY = Math.min(threshold, maxY * threshold);
        minZ = Math.max(-threshold, minZ * threshold);
        maxZ = Math.min(threshold, maxZ * threshold);

        double minDeltaX = Math.min(0, minX - lastTickVelocity.x);
        double maxDeltaX = Math.max(0, maxX - lastTickVelocity.x);
        double minDeltaY = Math.min(0, minY - lastTickVelocity.y);
        double maxDeltaY = Math.max(0, maxY - lastTickVelocity.y);
        double minDeltaZ = Math.min(0, minZ - lastTickVelocity.z);
        double maxDeltaZ = Math.max(0, maxZ - lastTickVelocity.z);
        double thresholdLeft = threshold;
        double uMinX = simulatedMotion.x + minDeltaX + thresholdLeft;
        double uMaxX = simulatedMotion.x + maxDeltaX - thresholdLeft;
        double uMinY = simulatedMotion.y + minDeltaY + thresholdLeft;
        double uMaxY = simulatedMotion.y + maxDeltaY - thresholdLeft;
        double uMinZ = simulatedMotion.z + minDeltaZ + thresholdLeft;
        double uMaxZ = simulatedMotion.z + maxDeltaZ - thresholdLeft;

        Vec3 result = cuttingMotion;
        boolean outsideFireworkBox = cuttingMotion.x < uMinX
                || cuttingMotion.x > uMaxX
                || cuttingMotion.y < uMinY
                || cuttingMotion.y > uMaxY
                || cuttingMotion.z < uMinZ
                || cuttingMotion.z > uMaxZ;
        if (outsideFireworkBox) {
            double shrinkFactor = 1.0;
            if (cuttingMotion.x > uMaxX) {
                shrinkFactor = Math.min(shrinkFactor, uMaxX > 0 ? uMaxX / cuttingMotion.x : 0.0);
            } else if (cuttingMotion.x < uMinX) {
                shrinkFactor = Math.min(shrinkFactor, uMinX < 0 ? uMinX / cuttingMotion.x : 0.0);
            }
            if (cuttingMotion.y > uMaxY) {
                shrinkFactor = Math.min(shrinkFactor, uMaxY > 0 ? uMaxY / cuttingMotion.y : 0.0);
            } else if (cuttingMotion.y < uMinY) {
                shrinkFactor = Math.min(shrinkFactor, uMinY < 0 ? uMinY / cuttingMotion.y : 0.0);
            }
            if (cuttingMotion.z > uMaxZ) {
                shrinkFactor = Math.min(shrinkFactor, uMaxZ > 0 ? uMaxZ / cuttingMotion.z : 0.0);
            } else if (cuttingMotion.z < uMinZ) {
                shrinkFactor = Math.min(shrinkFactor, uMinZ < 0 ? uMinZ / cuttingMotion.z : 0.0);
            }
            result = cuttingMotion.scale(Math.max(0.0, Math.min(1.0, shrinkFactor)));
        }
        if (apply) {
            setOverridingFireworkVelocity(result);
        }
        return result;
    }

    private Vec3 applySpeedLimit(Vec3 vec3d) {
        ElytraAxisLimiter extra = this;
        Double speedLimit = vec3d.y > 0 ? upwardSpeedLimit : downwardSpeedLimit;
        if (speedLimit != null && vec3d.length() > speedLimit) {
            if (vec3d.y > 0) {
                double horizontal = vec3d.horizontalDistanceSqr();
                double newY = Math.sqrt(Math.max(0, (speedLimit * speedLimit) - horizontal));
                return vec3d.with(Direction.Axis.Y, newY);
            }
            double vertical = Math.abs(vec3d.y);
            double newXZ = Math.sqrt(Math.max(0, (speedLimit * speedLimit) - (vertical * vertical)));
            double horizontal = vec3d.horizontalDistance();
            double percentage = horizontal < 1E-12 ? 0.0 : newXZ / horizontal;
            return vec3d.multiply(percentage, 1, percentage);
        }
        return vec3d;
    }

    private Vec3 applyAxisLimit1(Vec3 currentMotion, float pitch, float yaw, boolean realApply) {
        ElytraAxisLimiter extra = this;
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, realApply, false);
        }
        Vec3 currentRotation = FlightPhysics.pitchYawToRotation(pitch, yaw);
        Vec3 lastTickVelocity = lastVelocity;
        Vec3 thisTickSimulationVelocity =
                FlightPhysics.glide(lastTickVelocity, currentRotation, gravity);

        double antiTickSkipping = 0.05;
        Vec3 currentLook = currentRotation.normalize();
        double minX = Math.min(-antiTickSkipping, currentLook.x);
        double minY = Math.min(-antiTickSkipping, currentLook.y);
        double minZ = Math.min(-antiTickSkipping, currentLook.z);
        double maxX = Math.max(antiTickSkipping, currentLook.x);
        double maxY = Math.max(antiTickSkipping, currentLook.y);
        double maxZ = Math.max(antiTickSkipping, currentLook.z);

        double threshold = Math.min(amount, currentMotion.length());
        minX = Math.max(-threshold, minX * threshold);
        maxX = Math.min(threshold, maxX * threshold);
        minY = Math.max(-threshold, minY * threshold);
        maxY = Math.min(threshold, maxY * threshold);
        minZ = Math.max(-threshold, minZ * threshold);
        maxZ = Math.min(threshold, maxZ * threshold);
        Vec3 v1 = lastTickVelocity;
        Vec3 v3 = thisTickSimulationVelocity;
        double eMinX = Math.min(0, minX - v1.x);
        double eMaxX = Math.max(0, maxX - v1.x);
        double eMinY = Math.min(0, minY - v1.y);
        double eMaxY = Math.max(0, maxY - v1.y);
        double eMinZ = Math.min(0, minZ - v1.z);
        double eMaxZ = Math.max(0, maxZ - v1.z);
        double thresholdLeft = threshold;
        double uMinX = v3.x + eMinX + thresholdLeft;
        double uMaxX = v3.x + eMaxX - thresholdLeft;
        double uMinY = v3.y + eMinY + thresholdLeft;
        double uMaxY = v3.y + eMaxY - thresholdLeft;
        double uMinZ = v3.z + eMinZ + thresholdLeft;
        double uMaxZ = v3.z + eMaxZ - thresholdLeft;

        double dx = currentMotion.x;
        double dz = currentMotion.z;
        double exceedX = 0.0;
        double exceedZ = 0.0;
        if (dx > 0) exceedX = dx / uMaxX;
        else if (dx < 0) exceedX = dx / uMinX;
        if (dz > 0) exceedZ = dz / uMaxZ;
        else if (dz < 0) exceedZ = dz / uMinZ;

        double maxScale = Math.max(exceedX, exceedZ);
        if (maxScale < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, realApply, false);
        }
        Vec3 clampedMotion = currentMotion.scale(1 / maxScale);
        if (clampedMotion.y > 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMaxY);
        } else if (clampedMotion.y < 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMinY);
        }
        clampedMotion = applySpeedLimit(clampedMotion);
        if (realApply) setOverridingFireworkVelocity(clampedMotion);
        return clampedMotion;
    }

    private Vec3 applyAxisLimit2(Vec3 currentMotion, float pitch, float yaw, boolean apply) {
        ElytraAxisLimiter extra = this;
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        Vec3 currentRotation = FlightPhysics.pitchYawToRotation(pitch, yaw);
        Vec3 lastTickVelocity = lastVelocity;
        Vec3 thisTickSimulationVelocity =
                FlightPhysics.glide(lastTickVelocity, currentRotation, gravity);

        Vec3 lastPitchYaw = FlightPhysics.pitchYawToRotation(
                lastPitch, lastYaw);
        double antiTickSkipping = 0.05;
        Vec3 currentLook = currentRotation.normalize();
        Vec3 lastLook = lastPitchYaw.normalize();
        double minX = Math.min(-antiTickSkipping, currentLook.x);
        minX += Math.min(-antiTickSkipping, lastLook.x);
        double minY = Math.min(-antiTickSkipping, currentLook.y);
        minY += Math.min(-antiTickSkipping, lastLook.y);
        double minZ = Math.min(-antiTickSkipping, currentLook.z);
        minZ += Math.min(-antiTickSkipping, lastLook.z);
        double maxX = Math.max(antiTickSkipping, currentLook.x);
        maxX += Math.max(antiTickSkipping, lastLook.x);
        double maxY = Math.max(antiTickSkipping, currentLook.y);
        maxY += Math.max(antiTickSkipping, lastLook.y);
        double maxZ = Math.max(antiTickSkipping, currentLook.z);
        maxZ += Math.max(antiTickSkipping, lastLook.z);

        double threshold = Math.min(amount, currentMotion.length());
        minX = Math.max(-threshold, minX * threshold);
        maxX = Math.min(threshold, maxX * threshold);
        minY = Math.max(-threshold, minY * threshold);
        maxY = Math.min(threshold, maxY * threshold);
        minZ = Math.max(-threshold, minZ * threshold);
        maxZ = Math.min(threshold, maxZ * threshold);
        Vec3 v1 = lastTickVelocity;
        Vec3 v3 = thisTickSimulationVelocity;
        double eMinX = Math.min(0, minX - v1.x);
        double eMaxX = Math.max(0, maxX - v1.x);
        double eMinY = Math.min(0, minY - v1.y);
        double eMaxY = Math.max(0, maxY - v1.y);
        double eMinZ = Math.min(0, minZ - v1.z);
        double eMaxZ = Math.max(0, maxZ - v1.z);
        double thresholdLeft = threshold;
        double uMinX = v3.x + eMinX + thresholdLeft;
        double uMaxX = v3.x + eMaxX - thresholdLeft;
        double uMinY = v3.y + eMinY + thresholdLeft;
        double uMaxY = v3.y + eMaxY - thresholdLeft;
        double uMinZ = v3.z + eMinZ + thresholdLeft;
        double uMaxZ = v3.z + eMaxZ - thresholdLeft;

        double dx = currentMotion.x;
        double dy = currentMotion.y;
        double dz = currentMotion.z;
        double exceedX = 0.0;
        double exceedY = 0.0;
        double exceedZ = 0.0;
        if (dx > 0) exceedX = dx / uMaxX;
        else if (dx < 0) exceedX = dx / uMinX;
        if (dy > 0) exceedY = dy / uMaxY;
        else if (dy < 0) exceedY = dy / uMinY;
        if (dz > 0) exceedZ = dz / uMaxZ;
        else if (dz < 0) exceedZ = dz / uMinZ;

        double maxScale = Math.max(exceedX, Math.max(exceedY, exceedZ));
        Vec3 clampedMotion;
        if (maxScale < 1E-6) {
            clampedMotion = currentMotion;
        } else {
            clampedMotion = currentMotion.scale(1 / maxScale);
        }
        clampedMotion = applySpeedLimit(clampedMotion);
        if (apply) setOverridingFireworkVelocity(clampedMotion);
        return clampedMotion;
    }

    private Vec3 applyAxisLimit30(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean realApply) {
        Vec3 currentRotation = FlightPhysics.pitchYawToRotation(pitch, yaw);
        Vec3 lastTickVelocity = lastVelocity;
        Vec3 thisTickSimulationVelocity =
                FlightPhysics.glide(lastTickVelocity, currentRotation, gravity);

        Vec3 lastPitchYaw = FlightPhysics.pitchYawToRotation(
                lastPitch, lastYaw);
        double antiTickSkipping = 0.05;
        Vec3 currentLook = currentRotation.normalize();
        Vec3 lastLook = lastPitchYaw.normalize();
        double minX = Math.min(-antiTickSkipping, currentLook.x) + Math.min(-antiTickSkipping, lastLook.x);
        double minY = Math.min(-antiTickSkipping, currentLook.y) + Math.min(-antiTickSkipping, lastLook.y);
        double minZ = Math.min(-antiTickSkipping, currentLook.z) + Math.min(-antiTickSkipping, lastLook.z);
        double maxX = Math.max(antiTickSkipping, currentLook.x) + Math.max(antiTickSkipping, lastLook.x);
        double maxY = Math.max(antiTickSkipping, currentLook.y) + Math.max(antiTickSkipping, lastLook.y);
        double maxZ = Math.max(antiTickSkipping, currentLook.z) + Math.max(antiTickSkipping, lastLook.z);

        double threshold = Math.min(autoRescaleAmount, currentMotion.length());
        minX *= threshold;
        maxX *= threshold;
        minY *= threshold;
        maxY *= threshold;
        minZ *= threshold;
        maxZ *= threshold;
        minX = Math.max(-threshold, minX);
        maxX = Math.min(threshold, maxX);
        minY = Math.max(-threshold, minY);
        maxY = Math.min(threshold, maxY);
        minZ = Math.max(-threshold, minZ);
        maxZ = Math.min(threshold, maxZ);

        Vec3 v1 = lastTickVelocity;
        Vec3 v3 = thisTickSimulationVelocity;
        double eMinX = Math.min(0, minX - v1.x);
        double eMaxX = Math.max(0, maxX - v1.x);
        double eMinY = Math.min(0, minY - v1.y);
        double eMaxY = Math.max(0, maxY - v1.y);
        double eMinZ = Math.min(0, minZ - v1.z);
        double eMaxZ = Math.max(0, maxZ - v1.z);
        double zeroPointThreeTest = 0.0;
        double thresoldLeft = threshold;
        double uMinX = v3.x + eMinX - zeroPointThreeTest + thresoldLeft;
        double uMaxX = v3.x + eMaxX + zeroPointThreeTest - thresoldLeft;
        double uMinY = v3.y + eMinY + thresoldLeft;
        double uMaxY = v3.y + eMaxY - thresoldLeft;
        double uMinZ = v3.z + eMinZ - zeroPointThreeTest + thresoldLeft;
        double uMaxZ = v3.z + eMaxZ + zeroPointThreeTest - thresoldLeft;

        double dx = currentMotion.x, dz = currentMotion.z;
        double exceedX = 0.0, exceedZ = 0.0;

        if (dx > 0) exceedX = dx / uMaxX;
        else if (dx < 0) exceedX = dx / uMinX; // 注意 dx 为负，uMinX 也为负，比值 >1 若 dx < uMinX

        if (dz > 0) exceedZ = dz / uMaxZ;
        else if (dz < 0) exceedZ = dz / uMinZ;

        double maxScale = Math.max(exceedX, exceedZ);

        Vec3 clampedMotion = maxScale > 1E-6 ? currentMotion.scale(1 / maxScale) : currentMotion;

        if (clampedMotion.y > 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMaxY);
        } else if (clampedMotion.y < 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMinY);
        }
        clampedMotion = applySpeedLimit(clampedMotion);

        if (realApply) setOverridingFireworkVelocity(clampedMotion); // <-- 保存边界值
        return clampedMotion;
    }

    private Vec3 applyAxisLimit3_0(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        ;
        if (pitch > 0) {
            if (pitch > 60) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else if (pitch < 1) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            }
        } else {
            if (pitch < -70) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else if (pitch > -1) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            }
        }
        return applyAxisLimit30(currentMotion, pitch, yaw, autoRescaleAmount, apply);
    }

    private Vec3 applyAxisLimit3_1(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        return applyAxisLimit30_Greedy(currentMotion, pitch, yaw, autoRescaleAmount, apply);
    }

    public Vec3 calculateTowardsTargetV3Direction(AxisLimit al, Vec3 targetPosition, double speed) {
        Vec3 targetDirection = targetPosition.normalize();
        Vec2 pitchYaw = FlightPhysics.rotationToPitchYaw(targetDirection);
        float p = pitchYaw.x;
        float y = pitchYaw.y;
        float startPitch;
        float endPitch;
        float minDelta = 1;
        float minDot = 3.0F;

        if (pitchYaw.x > 0) {

            startPitch = 1.14F;
            endPitch = 85.8F;
        } else {
            startPitch = -85.6F;
            endPitch = -1.14F;
        }
        if (p < startPitch || p > endPitch) {
            return targetDirection;
        }
        float startDot;
        float endDot;

        Function<Float, Float> dotFunction = (pitch) -> {
            Vec3 simulateVec3 = FlightPhysics.pitchYawToRotation(pitch, y).normalize();
            Vec3 tickSpeed = simulateAxisLimitSpeed(al, simulateVec3.scale(speed), pitch, y);
            float movingPitch = FlightPhysics.rotationToPitch(tickSpeed.normalize());
            return movingPitch - p;
        };
        startDot = dotFunction.apply(startPitch);
        endDot = dotFunction.apply(endPitch);
        if (startDot * endDot >= 0) {

            return targetDirection;
        }
        float midPitch = p;
        float midDot = dotFunction.apply(midPitch);
        while (!(Math.abs(midDot) < minDot || Math.abs(startPitch - endPitch) < minDelta)) {
            if (midDot == 0) break;
            if (midDot * startDot < 0) {
                endPitch = midPitch;
                endDot = midDot;
            } else {
                startPitch = midPitch;
                startDot = midDot;
            }
            midPitch = (startPitch + endPitch) / 2;
            midDot = dotFunction.apply(midPitch);
        }
        return FlightPhysics.pitchYawToRotation(midPitch, y);
    }

    public Vec3 calculateLookTowardsTargetV3Direction(AxisLimit al, Vec3 targetPosition, double speed) {
        Vec3 targetDirection = targetPosition.normalize();
        Vec2 pitchYaw = FlightPhysics.rotationToPitchYaw(targetDirection);
        float p = pitchYaw.x;
        float y = pitchYaw.y;
        float startPitch;
        float endPitch;
        float minDelta = 1;
        float minDot = 3.0F;

        if (pitchYaw.x > 0) {

            startPitch = 1.14F;
            endPitch = 85.8F;
        } else {
            startPitch = -85.6F;
            endPitch = -1.14F;
        }
        if (p < startPitch || p > endPitch) {
            return targetDirection;
        }
        float startDot;
        float endDot;

        Function<Float, Float> dotFunction = (pitch) -> {
            Vec3 simulateVec3 = FlightPhysics.pitchYawToRotation(pitch, y).normalize();
            Vec3 tickSpeed = simulateAxisLimitSpeed(al, simulateVec3.scale(speed), pitch, y);
            Vec3 predictLook = targetPosition.subtract(tickSpeed);
            float realNeedPitch = FlightPhysics.rotationToPitch(predictLook.normalize());
            return realNeedPitch - pitch;
        };
        startDot = dotFunction.apply(startPitch);
        endDot = dotFunction.apply(endPitch);
        if (startDot * endDot >= 0) {

            return targetDirection;
        }
        float midPitch = p;
        float midDot = dotFunction.apply(midPitch);
        while (!(Math.abs(midDot) < minDot || Math.abs(startPitch - endPitch) < minDelta)) {
            if (midDot == 0) break;
            if (midDot * startDot < 0) {
                endPitch = midPitch;
                endDot = midDot;
            } else {
                startPitch = midPitch;
                startDot = midDot;
            }
            midPitch = (startPitch + endPitch) / 2;
            midDot = dotFunction.apply(midPitch);
        }
        return FlightPhysics.pitchYawToRotation(midPitch, y);
    }

    public Vec3 simulateAxisLimitSpeed(AxisLimit al, Vec3 currentMotion, float pitch, float yaw) {
        return applyAxisLimit(al, currentMotion, pitch, yaw, false, true);
    }

    private Vec3 simulateAxisLimitSpeed(
            AxisLimit al,
            Vec3 currentMotion,
            float pitch,
            float yaw,
            Vec3 lastVelocity,
            float lastPitch,
            float lastYaw) {

        Vec3 savedVelocity = this.lastVelocity;
        float savedPitch = this.lastPitch;
        float savedYaw = this.lastYaw;
        this.lastVelocity = lastVelocity;
        this.lastPitch = lastPitch;
        this.lastYaw = lastYaw;
        try {
            return simulateAxisLimitSpeed(al, currentMotion, pitch, yaw);
        } finally {
            this.lastVelocity = savedVelocity;
            this.lastPitch = savedPitch;
            this.lastYaw = savedYaw;
        }
    }

    private Vec2 extraRotation;

    public Vec2 consumeExtraRotation() { Vec2 value = extraRotation; extraRotation = null; return value; }

    private Vec3 applyAxisLimit4(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        return applyAxisLimit4_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);
    }

    private Vec3 applyAxisLimit4_0(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        Vec3 currentRotation = FlightPhysics.pitchYawToRotation(pitch, yaw);
        if (!supportsDuplicateRotation) {
            return applyAxisLimit3_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);
        }
        Vec3 extraTargeting = null;
        if (pitch > 0) {
            if (pitch > 60) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else {
                double len = 1.01 - Math.abs(currentRotation.y);
                Vec3 targetTo = new Vec3(0, -len, 0);
                double lenSqr = targetTo.lengthSqr();
                if (lenSqr < 1) {
                    Vec3 horizontal =
                            FlightPhysics.pitchYawToRotation(0, yaw).normalize().scale(Math.sqrt(1 - lenSqr));
                    targetTo = targetTo.add(horizontal);
                }
                targetTo = targetTo.normalize();
                extraTargeting = targetTo;
            }
        } else {
            if (pitch > -7) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else {

                Vec3 horizontal = new Vec3(currentRotation.x, 0, currentRotation.z);
                Vec3 targetHorizontal = FlightPhysics.pitchYawToRotation(0, yaw);
                double scale = Math.min(1.01 / Math.abs(targetHorizontal.x), 1.01 / Math.abs(targetHorizontal.z));
                targetHorizontal = targetHorizontal.scale(scale);
                Vec3 targetTo = targetHorizontal.subtract(horizontal);
                double lenSqr = targetTo.lengthSqr();
                if (lenSqr < 1) {
                    targetTo = targetTo.add(0, Math.sqrt(1 - lenSqr), 0);
                }
                targetTo = targetTo.normalize();
                extraTargeting = targetTo;
            }
        }
        float lastPitch = this.lastPitch;
        float lastYaw = this.lastYaw;
        if (extraTargeting != null) {
            float extraPitch = FlightPhysics.rotationToPitch(extraTargeting);
            float extraYaw = FlightPhysics.rotationToYaw(extraTargeting);
            if (apply) extraRotation = new Vec2(extraPitch, extraYaw);
            this.lastPitch = extraPitch;
            this.lastYaw = extraYaw;
        }
        Vec3 result = applyAxisLimit30(currentMotion, pitch, yaw, autoRescaleAmount, apply);
        this.lastPitch = lastPitch;
        this.lastYaw = lastYaw;
        return result;
    }

    private Vec3 applyAxisLimit30_Greedy(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean realApply) {
        Vec3 currentRotation = FlightPhysics.pitchYawToRotation(pitch, yaw);
        Vec3 lastTickVelocity = lastVelocity;
        Vec3 thisTickSimulationVelocity =
                FlightPhysics.glide(lastTickVelocity, currentRotation, gravity);

        Vec3 lastPitchYaw = FlightPhysics.pitchYawToRotation(
                lastPitch, lastYaw);
        double antiTickSkipping = 0.05;
        Vec3 currentLook = currentRotation.normalize();
        Vec3 lastLook = lastPitchYaw.normalize();
        double minX = Math.min(-antiTickSkipping, currentLook.x) + Math.min(-antiTickSkipping, lastLook.x);
        double minY = Math.min(-antiTickSkipping, currentLook.y) + Math.min(-antiTickSkipping, lastLook.y);
        double minZ = Math.min(-antiTickSkipping, currentLook.z) + Math.min(-antiTickSkipping, lastLook.z);
        double maxX = Math.max(antiTickSkipping, currentLook.x) + Math.max(antiTickSkipping, lastLook.x);
        double maxY = Math.max(antiTickSkipping, currentLook.y) + Math.max(antiTickSkipping, lastLook.y);
        double maxZ = Math.max(antiTickSkipping, currentLook.z) + Math.max(antiTickSkipping, lastLook.z);

        double threshold = Math.min(autoRescaleAmount, currentMotion.length());
        minX *= threshold;
        maxX *= threshold;
        minY *= threshold;
        maxY *= threshold;
        minZ *= threshold;
        maxZ *= threshold;
        minX = Math.max(-threshold, minX);
        maxX = Math.min(threshold, maxX);
        minY = Math.max(-threshold, minY);
        maxY = Math.min(threshold, maxY);
        minZ = Math.max(-threshold, minZ);
        maxZ = Math.min(threshold, maxZ);

        Vec3 v1 = lastTickVelocity;
        Vec3 v3 = thisTickSimulationVelocity;
        double eMinX = Math.min(0, minX - v1.x);
        double eMaxX = Math.max(0, maxX - v1.x);
        double eMinY = Math.min(0, minY - v1.y);
        double eMaxY = Math.max(0, maxY - v1.y);
        double eMinZ = Math.min(0, minZ - v1.z);
        double eMaxZ = Math.max(0, maxZ - v1.z);
        double zeroPointThreeTest = 0.0;
        double thresoldLeft = threshold;
        double uMinX = v3.x + eMinX - zeroPointThreeTest + thresoldLeft;
        double uMaxX = v3.x + eMaxX + zeroPointThreeTest - thresoldLeft;
        double uMinY = v3.y + eMinY + thresoldLeft;
        double uMaxY = v3.y + eMaxY - thresoldLeft;
        double uMinZ = v3.z + eMinZ - zeroPointThreeTest + thresoldLeft;
        double uMaxZ = v3.z + eMaxZ + zeroPointThreeTest - thresoldLeft;
        double dx = currentMotion.x, dz = currentMotion.z;

        Vec3 clampedMotion = currentMotion;

        if (clampedMotion.y > 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMaxY);
        } else if (clampedMotion.y < 0) {
            clampedMotion = clampedMotion.with(Direction.Axis.Y, uMinY);
        }
        if (Math.abs(uMaxX) > Math.abs(uMinX)) {
            clampedMotion = clampedMotion.with(Direction.Axis.X, uMaxX);
        } else {
            clampedMotion = clampedMotion.with(Direction.Axis.X, uMinX);
        }
        if (Math.abs(uMaxZ) > Math.abs(uMinZ)) {
            clampedMotion = clampedMotion.with(Direction.Axis.Z, uMaxZ);
        } else {
            clampedMotion = clampedMotion.with(Direction.Axis.Z, uMinZ);
        }
        clampedMotion = applySpeedLimit(clampedMotion);

        if (realApply) setOverridingFireworkVelocity(clampedMotion); // <-- 保存边界值
        return clampedMotion;
    }

    private Vec3 applyAxisLimit5_0(
            Vec3 currentMotion, float pitch, float yaw, double autoRescaleAmount, boolean apply) {
        if (currentMotion.lengthSqr() < 1E-6) {
            return applyAxisLimitWithoutAlgorithm(currentMotion, pitch, yaw, apply, false);
        }
        Vec3 currentRotation = FlightPhysics.pitchYawToRotation(pitch, yaw);
        if (!supportsDuplicateRotation) {
            return applyAxisLimit3_0(currentMotion, pitch, yaw, autoRescaleAmount, apply);
        }
        Vec3 extraTargeting = null;
        if (pitch > 0) {
            if (pitch > 60) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else {
                double len = 1.01 - Math.abs(currentRotation.y);
                Vec3 targetTo = new Vec3(0, -len, 0);
                double lenSqr = targetTo.lengthSqr();
                if (lenSqr < 1) {
                    Vec3 horizontal =
                            FlightPhysics.pitchYawToRotation(0, yaw).normalize().scale(Math.sqrt(1 - lenSqr));
                    targetTo = targetTo.add(horizontal);
                }
                targetTo = targetTo.normalize();
                extraTargeting = targetTo;
            }
        } else {
            if (pitch > -7 || pitch < -89.9999) {
                return applyAxisLimit2(currentMotion, pitch, yaw, apply);
            } else {
                float extraYaw = getV5ExtraYaw(currentMotion, pitch, yaw, autoRescaleAmount);
                extraTargeting = FlightPhysics.pitchYawToRotation(0.0F, extraYaw);
            }
        }
        float lastPitch = this.lastPitch;
        float lastYaw = this.lastYaw;
        if (extraTargeting != null) {
            float extraPitch = FlightPhysics.rotationToPitch(extraTargeting);
            float extraYaw = FlightPhysics.rotationToYaw(extraTargeting);
            if (apply) extraRotation = new Vec2(extraPitch, extraYaw);
            this.lastPitch = extraPitch;
            this.lastYaw = extraYaw;
        }
        Vec3 result = applyAxisLimit30_Greedy(currentMotion, pitch, yaw, autoRescaleAmount, apply);
        this.lastPitch = lastPitch;
        this.lastYaw = lastYaw;
        return result;
    }

}

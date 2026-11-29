package com.github.epsilon.modules.impl.movement.elytrafly;

import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Pure airborne physics and input geometry used by the port and its tests. */
public final class FlightPhysics {
    private FlightPhysics() {}

    public static Vec3 pitchYawToRotation(float pitch, float yaw) {
        double p = Math.toRadians(pitch);
        double y = Math.toRadians(yaw);
        return new Vec3(-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p));
    }

    public static float rotationToPitch(Vec3 direction) {
        return (float) -Math.toDegrees(Math.atan2(direction.y, direction.horizontalDistance()));
    }

    public static float rotationToYaw(Vec3 direction) {
        return (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
    }

    /** Vec2 uses the upstream order (pitch, yaw). */
    public static Vec2 rotationToPitchYaw(Vec3 direction) {
        return new Vec2(rotationToPitch(direction), rotationToYaw(direction));
    }

    public static Vec2 inputRotation(double sideways, double upward, double forward, float yaw) {
        double horizontal = Math.hypot(sideways, forward);
        if (horizontal < 1E-7) return new Vec2(upward == 0 ? 0 : upward > 0 ? -90 : 90, yaw);
        return new Vec2((float) -Math.toDegrees(Math.atan2(upward, horizontal)),
                yaw + (float) Math.toDegrees(Math.atan2(-sideways, forward)));
    }

    public static Vec3 lookRelative(float pitch, float yaw, double sideways, double upward, double forward) {
        Vec3 look = pitchYawToRotation(pitch, yaw);
        Vec3 side = pitchYawToRotation(0, yaw - 90);
        return look.scale(forward).add(side.scale(sideways)).add(0, upward, 0);
    }

    /** LivingEntity.updateFallFlyingMovement, checked against the 26.3 sources. */
    public static Vec3 glide(Vec3 movement, Vec3 look, double gravity) {
        double pitch = Math.toRadians(rotationToPitch(look));
        double lookHorizontal = look.horizontalDistance();
        double speedHorizontal = movement.horizontalDistance();
        double lift = Math.cos(pitch) * Math.cos(pitch);
        movement = movement.add(0, gravity * (-1.0 + lift * 0.75), 0);
        if (movement.y < 0 && lookHorizontal > 0) {
            double convert = movement.y * -0.1 * lift;
            movement = movement.add(look.x * convert / lookHorizontal, convert, look.z * convert / lookHorizontal);
        }
        if (pitch < 0 && lookHorizontal > 0) {
            double convert = speedHorizontal * -Math.sin(pitch) * 0.04;
            movement = movement.add(-look.x * convert / lookHorizontal, convert * 3.2, -look.z * convert / lookHorizontal);
        }
        if (lookHorizontal > 0) movement = movement.add(
                (look.x / lookHorizontal * speedHorizontal - movement.x) * 0.1, 0,
                (look.z / lookHorizontal * speedHorizontal - movement.z) * 0.1);
        return movement.multiply(0.99F, 0.98F, 0.99F);
    }
}

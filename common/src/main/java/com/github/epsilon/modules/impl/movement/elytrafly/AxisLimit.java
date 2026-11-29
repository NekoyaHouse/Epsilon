package com.github.epsilon.modules.impl.movement.elytrafly;

/** SlimefunHelper ElytraExtra.Al; V4/V5 fall back to V3 on modern protocols. */
public enum AxisLimit {
    V1, V2, V3, V3_PULLUP_ONLY, V4, V5, V5_PULLUP_ONLY;

    public boolean isIn(AxisLimit... values) {
        for (AxisLimit value : values) if (this == value) return true;
        return false;
    }
}

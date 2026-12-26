package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import java.util.Collection;

public class DragonAction {

    public enum Type {
        WANDER_ORBIT,
        REJOIN_ORBIT,
        SPECIAL_BA,
        ELEMENT_SKILL,
        ELEMENT_SHIFT,
        FINISHER,
        LANDED_HOLD,
        MOUNTED
    }

    public final Type type;
    public final int priority;
    public final int minTicks;
    public final int maxTicks;
    public final String reason;
    public final boolean requireOuterOrbit;

    public int elapsedTicks = 0;

    public DragonAction(Type type, int priority, int minTicks, int maxTicks,
                        String reason, boolean requireOuterOrbit) {
        this.type = type;
        this.priority = priority;
        this.minTicks = Math.max(0, minTicks);
        this.maxTicks = Math.max(this.minTicks, maxTicks);
        this.reason = reason == null ? "" : reason;
        this.requireOuterOrbit = requireOuterOrbit;
    }

    public boolean isExpired() {
        return elapsedTicks >= maxTicks;
    }

    public boolean reachedMin() {
        return elapsedTicks >= minTicks;
    }

    public String shortLabel() {
        String dur = String.format("%.1fs", maxTicks / 20.0);
        return reason.isEmpty() ? type.name() + "(" + dur + ")" : type.name() + "(" + dur + ":" + reason + ")";
    }

    public static String formatQueue(Collection<DragonAction> actions) {
        if (actions == null || actions.isEmpty()) return "[]";
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (DragonAction a : actions) {
            if (!first) sb.append(", ");
            sb.append(a.type.name());
            first = false;
        }
        sb.append(']');
        return sb.toString();
    }
}
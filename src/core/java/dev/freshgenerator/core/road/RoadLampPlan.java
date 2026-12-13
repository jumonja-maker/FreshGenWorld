package dev.freshgenerator.core.road;

/** One stable opportunity per stretch of path. A rejected site cannot shift later opportunities. */
public final class RoadLampPlan {
    private RoadLampPlan() { }

    public enum Wear { KEPT, WEATHERED, EMPTY_HOOK, STUMP }
    public record Design(int style, Wear wear, int side, int reach, int height) {
        public boolean lit() { return wear == Wear.KEPT || wear == Wear.WEATHERED; }
        public boolean chain() { return height == 6; }
    }

    /** The centre of a slot owns its lamp even if the builder shifts it to clear a tree. */
    public static int anchor(long id, int slot) {
        return 21 + 42 * slot + (int) (RoadHash.unit(id, slot, 71) * 9) - 4;
    }

    /** Live rooted stems and leaf cover in the same 16x16 patch. A lone oak in a field is not a wood. */
    public static boolean woodland(int trees, int cover, int nearestSquared) {
        return trees >= 2 && cover >= 40 && nearestSquared <= 100;
    }

    /** Thinner stands get fewer posts. Give priority to a gateway, fork or bridge approach. */
    public static boolean keep(long id, int i, int trees, int cover, boolean landmark) {
        double chance = cover >= 120 && trees >= 3 ? 1 : cover >= 78 ? 0.78 : 0.48;
        return landmark || RoadHash.unit(id, i, 72) < chance;
    }

    public static Design design(long id, int i, int length, boolean ruinedBridge) {
        int style = (int) (RoadHash.unit(id, i, 73) * 6);
        double distance = Math.clamp(Math.min(i, length - 1 - i) / 390.0, 0, 1);
        double wear = RoadHash.unit(id, i, 74);
        double neglect = ruinedBridge ? 1 : distance;
        Wear state = wear < 0.037 * neglect ? Wear.STUMP
                : wear < 0.115 * neglect ? Wear.EMPTY_HOOK
                : wear < 0.13 + 0.56 * neglect ? Wear.WEATHERED : Wear.KEPT;
        return new Design(style, state, RoadHash.unit(id, i, 75) < 0.5 ? 1 : -1,
                style == 0 || style == 3 ? 1 : 2, style == 0 || style == 4 ? 5 : 6);
    }
}

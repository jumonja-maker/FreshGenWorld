package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.GradientNoise;

/** One causal observation, not an age tick. The caller spaces observations and supplies actual weather. */
public final class TreeVitalityModel {
    private TreeVitalityModel() {}

    public static final int SHADE = 1, WATER = 2, ROOT_LOSS = 4, FIRE_LIGHTNING = 8;
    public enum Stage { HEALTHY, STRESSED, DECLINING, SNAG }
    public enum Action { NONE, SHED_SHADED_LEAVES, PRUNE_DEAD_TWIGS, CONVERT_TO_SNAG, FALL }

    /** On-disk layout (bits 30..31 reserved). A clean living root has no attachment, regardless of time. */
    public record State(int shadeStress, int waterStress, int rootLoss, int fireTrauma,
                        Stage stage, int causeMask, int lastEvalDay) {
        public static final State HEALTHY = new State(0, 0, 0, 0, Stage.HEALTHY, 0, 0);
        public State {
            if (((shadeStress | waterStress | rootLoss | fireTrauma | causeMask) & ~15) != 0)
                throw new IllegalArgumentException("Vitality counters and mask must fit in four bits");
            lastEvalDay &= 255;
        }
        public boolean empty() {
            return stage == Stage.HEALTHY && (shadeStress | waterStress | rootLoss | fireTrauma) == 0;
        }
        public int pack() {
            return shadeStress | waterStress << 4 | rootLoss << 8 | fireTrauma << 12 |
                    stage.ordinal() << 16 | causeMask << 18 | lastEvalDay << 22;
        }
        public static State unpack(int bits) {
            return new State(bits & 15, bits >>> 4 & 15, bits >>> 8 & 15, bits >>> 12 & 15,
                    Stage.values()[bits >>> 16 & 3], bits >>> 18 & 15, bits >>> 22 & 255);
        }
    }

    public record Decision(State state, Action action) {}
    public record SiteSnapshot(int naturalCanopySky, boolean shadedByArtificial, double crownLeafRatio,
                               boolean submergedStem, int waterSidesAtBase, boolean missingBaseSupport,
                               int missingRingSupport, double steepSlope, double crownLeanMag, int fireDamageDelta,
                               boolean isThundering, boolean nearPlayerBuild, int woodCount, int trunkHeight,
                               int baseRadius, long positionKey, long stormEpoch, int day) {}
    public record SpeciesResilience(double floodTolerance, double windStability) {}
    public static SpeciesResilience resilience(TreeSpecies species) {
        return switch (species) {
            case MANGROVE -> new SpeciesResilience(1, .90);
            case OAK -> new SpeciesResilience(.45, .85);
            case DARK_OAK, PALE_OAK -> new SpeciesResilience(.35, .85);
            case BIRCH -> new SpeciesResilience(.55, .55);
            case POPLAR -> new SpeciesResilience(.65, .55);
            case SPRUCE -> new SpeciesResilience(.30, .60);
            case PINE -> new SpeciesResilience(.20, .70);
            case JUNGLE -> new SpeciesResilience(.60, .80);
            case ACACIA -> new SpeciesResilience(.10, .65);
            case CHERRY -> new SpeciesResilience(.25, .65);
            case AZALEA -> new SpeciesResilience(.50, .95);
        };
    }

    private static int combined(int a, int b, int c, int d) {
        int ab = Math.max(a, b), cd = Math.max(c, d);
        int second = Math.max(Math.min(ab, cd), Math.max(Math.min(a, b), Math.min(c, d)));
        return Math.max(ab, cd) + second / 2;
    }

    private static Decision transition(State old, int shade, int water, int loss, int fire, double leafRatio, int day) {
        int load = combined(shade, water, loss, fire);
        int causes = (shade > 0 ? SHADE : 0) | (water > 0 ? WATER : 0) |
                (loss > 0 ? ROOT_LOSS : 0) | (fire > 0 ? FIRE_LIGHTNING : 0);
        Stage stage;
        if (old.stage == Stage.SNAG || fire >= 10 || load >= 12 || (load >= 9 && leafRatio < .08)) stage = Stage.SNAG;
        else if (load >= 8) stage = Stage.DECLINING;
        else if (load >= 4) stage = Stage.STRESSED;
        else stage = Stage.HEALTHY;
        if (old.stage == Stage.SNAG) causes |= old.causeMask; // Preserve the original scar through subsequent weather.
        State state = new State(shade, water, loss, fire, stage, causes, day);
        if (state.empty()) return new Decision(State.HEALTHY, Action.NONE);
        Action action = Action.NONE;
        if (stage == Stage.SNAG && old.stage != Stage.SNAG) action = Action.CONVERT_TO_SNAG;
        // Do not repeatedly strip a recovering tree or one with a stable, healed-over scar.
        else if (load > combined(old.shadeStress, old.waterStress, old.rootLoss, old.fireTrauma)) {
            if (stage == Stage.DECLINING) action = Action.PRUNE_DEAD_TWIGS;
            if (stage == Stage.STRESSED) action = Action.SHED_SHADED_LEAVES;
        }
        return new Decision(state, action);
    }

    /** An immediate burn is independent of the slower light, water and anchorage observations. */
    public static Decision impulse(State previous, int fireDamageDelta, int day) {
        if (fireDamageDelta <= 0) return new Decision(previous, Action.NONE);
        return transition(previous, previous.shadeStress, previous.waterStress, previous.rootLoss,
                Math.min(15, previous.fireTrauma + Math.min(15, fireDamageDelta)), 1, day);
    }

    public static Decision step(TreeSpecies species, State previous, SiteSnapshot s) {
        int need = (int) Math.round(11 - 5 * species.shadeTolerance());
        int shade = previous.shadeStress;
        if (previous.stage != Stage.SNAG) {
            if (s.shadedByArtificial || s.nearPlayerBuild || s.naturalCanopySky >= need) shade = Math.max(0, shade - 2);
            else if (s.naturalCanopySky < need - 1) shade = Math.min(15, shade + (s.naturalCanopySky < need - 3 ? 2 : 1));
        }

        double tolerance = resilience(species).floodTolerance;
        int water = previous.waterStress;
        if (tolerance >= .99 || s.nearPlayerBuild) water = Math.max(0, water - 2);
        else if (s.submergedStem || s.waterSidesAtBase >= 3) water = Math.min(15, water + (tolerance < .35 ? 3 : 2));
        else if (s.waterSidesAtBase == 2 && tolerance < .30) water = Math.min(15, water + 1);
        else water = Math.max(0, water - 2);

        int raw = s.nearPlayerBuild ? 0 : (s.missingBaseSupport ? 6 : 0);
        if (!s.nearPlayerBuild) {
            if (s.missingRingSupport >= 5) raw += 4;
            if (s.missingRingSupport >= 3 && s.waterSidesAtBase >= 1) raw += 3;
            if (s.missingRingSupport >= 4 && s.steepSlope >= .65 && s.crownLeanMag >= 1.5) raw += 2;
        }
        int loss = raw == 0 ? Math.max(0, previous.rootLoss - 2)
                : Math.min(15, previous.rootLoss + Math.max(1, raw / 2));

        int fire = Math.min(15, previous.fireTrauma + Math.clamp(s.fireDamageDelta, 0, 15));
        // Only a light injury can heal, at most one point across a 16-observation-period boundary.
        if (s.fireDamageDelta == 0 && previous.stage != Stage.SNAG && fire > 0 && fire <= 6
                && (shade | loss | water) == 0 && ((previous.lastEvalDay ^ s.day) & 0xf0) != 0) fire--;

        Decision next = transition(previous, shade, water, loss, fire, s.crownLeafRatio, s.day);
        if (next.action == Action.CONVERT_TO_SNAG && !critical(next.state, s)) return next;
        return shouldFall(species, next.state, s) ? new Decision(next.state, Action.FALL) : next;
    }

    private static boolean critical(State state, SiteSnapshot s) {
        return state.rootLoss >= 13 && (s.missingBaseSupport || s.missingRingSupport >= 5);
    }

    /** Repeated storm notifications have the same result within an epoch and never advance stress counters. */
    public static boolean shouldFall(TreeSpecies species, State state, SiteSnapshot s) {
        if (s.nearPlayerBuild || s.woodCount < 5 || s.trunkHeight < 4) return false;
        if (critical(state, s)) return true;
        if (!s.isThundering) return false;
        boolean unstable = state.rootLoss >= 7 || (s.steepSlope >= .55 && s.crownLeanMag >= 1.8);
        if (state.stage != Stage.SNAG && !(state.stage == Stage.DECLINING && unstable)) return false;
        double resistance = resilience(species).windStability;
        double chance = .012 + .075 * (1 - resistance) + .007 * (8 - Math.clamp(s.baseRadius, 2, 8))
                + .004 * state.rootLoss + .009 * Math.clamp(s.crownLeanMag, 0, 4);
        double gust = GradientNoise.unit(0xCA11A95E6A4BL, s.positionKey, s.stormEpoch);
        return gust < chance;
    }
}

package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Active, island and submarine volcanoes and rifts (user request 26.11, third iteration of docs/world-1.0.md). */
class LandformSitesTest {
    /** Active volcanoes with a lava crater on flat ground 70, searched over the cells of a seed. */
    private static List<Landforms.Volcano> lavaVolcanoes(Landforms m, Landforms.Ground ground, int cells) {
        List<Landforms.Volcano> out = new ArrayList<>();
        for (int j = -cells; j < cells; j++) for (int i = -cells; i < cells; i++) {
            var v = m.volcano(i, j, ground);
            if (v != null && v.lavaCrater()) out.add(v);
        }
        return out;
    }

    @Test void activeCraterHoldsAContainedCrustedLakeInItsPit() {
        Landforms.Ground flat = (x, z) -> 70;
        int checked = 0;
        for (long seed = 1; seed <= 6 && checked < 6; seed++) {
            Landforms m = new Landforms(seed);
            var cache = new Landforms.MapCache();
            for (var v : lavaVolcanoes(m, flat, 10)) {
                double level = m.lavaLevel(v, flat, cache);
                if (Double.isNaN(level)) continue;
                checked++;
                double centre = m.apply(v.x, v.z, 70, flat, cache);
                assertTrue(level >= centre + 3, "a lake at least three blocks deep: " + level + " over " + centre);
                // The lake stays in its pit: the ground round the pit stands two blocks above the lava.
                for (int k = 0; k < 48; k++) {
                    double a = k * Math.PI / 24, d = Math.min(v.pitRadius(a) + 3, v.craterR - 1);
                    int px = (int) Math.round(v.x + Math.cos(a) * d), pz = (int) Math.round(v.z + Math.sin(a) * d);
                    assertTrue(m.apply(px, pz, 70, flat, cache) >= level + 1.5, "the pit rim holds the lava");
                }
                // The pit is well inside the crater and the lake is partly crusted.
                assertTrue(v.pitR < 0.6 * v.craterR, "the pit is smaller than the crater");
                int crust = 0, n = 0;
                for (int dz = -(int) v.pitR; dz <= v.pitR; dz++) for (int dx = -(int) v.pitR; dx <= v.pitR; dx++) {
                    if (Math.hypot(dx, dz) > 0.8 * v.pitR) continue;
                    n++;
                    if (v.crust(v.x + dx, v.z + dz)) crust++;
                }
                double share = crust / (double) n;
                assertTrue(share > 0.15 && share < 0.9, "crust plates between glowing cracks: " + share);
            }
        }
        assertTrue(checked > 0, "lava lakes were found");
    }

    /** Karst needs soluble rock: the edifice of a volcano is volcanic rock from its summit to its foot and gates no cave
     * entrance (a doline 95 blocks deep stood on the flank of a stratovolcano, seed 31337 X-2930 Z-7581). */
    @Test void volcanoesAreVolcanicGroundWithoutKarstEntrances() {
        Landforms.Ground flat = (x, z) -> 90;
        int found = 0;
        for (long seed = 1; seed <= 6 && found < 6; seed++) {
            Landforms m = new Landforms(seed);
            var cache = new Landforms.MapCache();
            for (int j = -6; j < 6; j++) for (int i = -6; i < 6; i++) {
                var v = m.volcano(i, j, flat);
                if (v == null || v.kind == Landforms.Kind.CINDER) continue;
                found++;
                assertEquals(1.0, Landforms.volcanicGround(m.near(v.x, v.z, flat, cache), v.x, v.z), 1e-9, "the summit");
                int flank = (int) Math.round(v.x + 0.6 * v.radius);
                assertEquals(1.0, Landforms.volcanicGround(m.near(flank, v.z, flat, cache), flank, v.z), 1e-9, "the flank");
                // Continuous fade to 0 strictly inside v.reach() so touching() never leaves a compass-circle step (iter53 R3-3).
                int rim = (int) Math.floor(v.x + v.radius - 1);
                if (!v.hasFlows()) {
                    double nearEdge = Landforms.volcanicGround(m.near(rim, v.z, flat, cache), rim, v.z);
                    assertTrue(nearEdge < 0.05, "volcanicGround fades smoothly before reach edge: " + nearEdge);
                }
                int far = (int) Math.ceil(v.x + v.reach() + 200);
                assertEquals(0.0, Landforms.volcanicGround(m.near(far, v.z, flat, cache), far, v.z), 1e-9, "beyond the volcano");
            }
        }
        assertTrue(found > 0, "volcanoes were found");
    }

    @Test void hotGroundAndNoBuildZonesBelongToTheLandforms() {
        Landforms.Ground flat = (x, z) -> 70;
        Landforms m = new Landforms(3);
        var cache = new Landforms.MapCache();
        int found = 0;
        for (long seed = 1; seed <= 8 && found == 0; seed++) {
            m = new Landforms(seed);
            for (var v : lavaVolcanoes(m, flat, 10)) {
                found++;
                List<Object> sites = m.near(v.x, v.z, flat, cache);
                assertTrue(LandformMaterials.hot(sites, v.x, v.z), "the summit crater is hot");
                assertTrue(LandformMaterials.noBuild(sites, v.x, v.z), "nothing is built on an active cone");
                int far = (int) (v.x + v.reach() + 200);
                List<Object> away = m.near(far, v.z, flat, cache);
                assertFalse(LandformMaterials.hot(away, far, v.z));
                assertFalse(LandformMaterials.noBuild(away, far, v.z));
                // Hot ground is the crater, its ash fan and the narrow live flows, not the whole cone (the live flow is
                // still on its way: it reaches a quarter of the radius, not always the middle flanks).
                int hot = 0, all = 0;
                for (int k = 0; k < 720; k++) {
                    double a = k * Math.PI / 360, r = v.radius * 0.25;
                    int px = (int) Math.round(v.x + Math.cos(a) * r), pz = (int) Math.round(v.z + Math.sin(a) * r);
                    all++;
                    if (LandformMaterials.hot(m.near(px, pz, flat, cache), px, pz)) hot++;
                }
                assertTrue(hot > 0 && hot < all * 0.5, "live flows streak the upper flanks: " + hot + " of " + all);
            }
        }
        assertTrue(found > 0, "an active volcano was found");
    }

    @Test void islandFlowsStayOnTheIsland() {
        Landforms.Ground sea = (x, z) -> 40;
        int islands = 0;
        for (long seed = 1; seed <= 12 && islands < 4; seed++) {
            Landforms m = new Landforms(seed);
            for (int j = -10; j < 10; j++) for (int i = -10; i < 10; i++) {
                var v = m.volcano(i, j, sea);
                if (v == null || !v.ocean || v.kind == Landforms.Kind.CINDER) continue;
                double shore = v.shore();
                assertTrue(shore >= 0 && shore <= 1, "shore share in [0, 1]: " + shore);
                if (shore <= 0) continue;
                islands++;
                // Beyond its shore the island's flows cover nothing (they crossed the sea onto another coast).
                for (int k = 0; k < 360; k++) {
                    double a = k * Math.PI / 180, u = Math.min(0.81, shore + 0.06);
                    if (u <= shore + 0.04) continue;
                    int px = (int) Math.round(v.x + Math.cos(a) * u * v.radius), pz = (int) Math.round(v.z + Math.sin(a) * u * v.radius);
                    assertEquals(LandformMaterials.Cover.NATIVE, LandformMaterials.flow(v, px, pz, u, true, 0.1, 0, 0.82));
                }
            }
        }
        assertTrue(islands > 0, "volcanic islands were found");
    }

    @Test void riftsStayOnLandAboveTheirFloorLimitAndVary() {
        // Land east of x = 0, sea to the west: no rift may run into the sea.
        Landforms.Ground coast = (x, z) -> x >= 0 ? 112 + 0.004 * x : 40;
        double minLen = Double.MAX_VALUE, maxLen = 0, minDepth = Double.MAX_VALUE, maxDepth = 0;
        int rifts = 0;
        for (long seed = 1; seed <= 10; seed++) {
            Landforms m = new Landforms(seed);
            for (int j = -6; j < 6; j++) for (int i = -6; i < 6; i++) {
                var rf = m.rift(i, j, coast);
                if (rf == null) continue;
                rifts++;
                minLen = Math.min(minLen, rf.length); maxLen = Math.max(maxLen, rf.length);
                minDepth = Math.min(minDepth, rf.depth); maxDepth = Math.max(maxDepth, rf.depth);
                for (double s = 0; s <= rf.length; s += 8) {
                    double[] p = rf.pointAt(s);
                    assertTrue(coast.at((int) Math.floor(p[0]), (int) Math.floor(p[1])) >= Landforms.RIFT_LAND,
                            "the rift line stays on land: " + p[0] + "," + p[1]);
                    assertTrue(rf.floorAt(s) >= Landforms.RIFT_FLOOR_MIN, "the floor stays far above the bedrock");
                }
            }
        }
        assertTrue(rifts >= 10, "rifts appear: " + rifts);
        assertTrue(maxLen > 2 * minLen, "short and long rifts: " + minLen + " .. " + maxLen);
        assertTrue(maxDepth > 1.6 * minDepth, "shallow and deep rifts: " + minDepth + " .. " + maxDepth);
    }

    @Test void riftCutsAMountainDownToTheLowGroundBesideIt() {
        // A ridge 160 blocks high along the middle of a row of rift cells (z0) on a plain at 90: a rift crossing it keeps
        // its floor near the plain's level.
        final int z0 = Landforms.RIFT_CELL / 2;
        Landforms.Ground ridge = (x, z) -> 90 + 160 * Math.exp(-(double) (z - z0) * (z - z0) / (2 * 150.0 * 150.0));
        for (long seed = 1; seed <= 40; seed++) {
            Landforms m = new Landforms(seed);
            var cache = new Landforms.MapCache();
            for (int j = -3; j < 3; j++) for (int i = -3; i < 3; i++) {
                var rf = m.rift(i, j, ridge);
                // A gorge (a graben keeps off mountains, a fissure leaves the height field alone); on the axis of a segment
                // in its full section (the segments of a long gorge step aside from its line, user request 02.12).
                if (rf == null || rf.kind != Landforms.RiftKind.GORGE || rf.length < 1200) continue;
                double[] n = new double[3];
                for (double s = 0.2 * rf.length; s <= 0.8 * rf.length; s += 8) {
                    int seg = -1;
                    for (int k = 0; k < rf.strands.a().length; k++) if (rf.strandQ(k, s) >= 1) seg = k;
                    if (seg < 0) continue;
                    double[] p = rf.pointAt(s), nrm = rf.normalAt(s);
                    double off = rf.strands.offAt(seg, s);
                    int px = (int) Math.floor(p[0] + nrm[0] * off), pz = (int) Math.floor(p[1] + nrm[1] * off);
                    if (Math.abs(pz - z0) > 60 || !rf.nearest(px, pz, n)) continue;
                    double floor = m.apply(px, pz, ridge.at(px, pz), ridge, cache);
                    // The floor follows the low ground on either side, so the cut through the crest is deeper than the
                    // rift's own depth on flat ground; it keeps a share of the ridge's height over the low ground (user
                    // request 02.12: shallower on high ground - a cut down to the plain through every hill read as a canal).
                    assertTrue(ridge.at(px, pz) - floor > rf.depth && floor > 90 + 0.2 * (ridge.at(px, pz) - 90),
                            "the rift splits the ridge: floor " + floor + " under " + ridge.at(px, pz) + ", depth " + rf.depth);
                    return;
                }
            }
        }
        fail("no long rift crossed the ridge");
    }

    /** A narrow valley along z (sides 0.5 blocks per block, floor falling 0.01 to +z) and a stratovolcano 300 blocks to
     * its west, built directly. */
    private static final Landforms.Ground VALLEY = (x, z) -> 100 + 0.5 * Math.abs(x) - 0.01 * z;
    private static Landforms.Volcano valleyVolcano(boolean active) {
        double[][] none = {new double[0], new double[0], new double[0], new double[0]};
        return new Landforms.Volcano(-300, 0, Landforms.Kind.STRATO, 60, 300, 20, 12, 77, none, false, active,
                new GradientNoise(5), VALLEY.at(-300, 0));
    }

    @Test void lavaFlowsRunDownhillAndSpreadOnFlatGround() {
        Landforms m = new Landforms(9);
        var v = valleyVolcano(true);
        var f = m.traceFlow(v, VALLEY, 0, 900, 8, 7, true);
        assertNotNull(f, "a flow is traced");
        for (int i = 1; i < f.n; i++) assertTrue(f.zc[i] <= f.zc[i - 1] + 1.5, "the flow never climbs: " + f.zc[i - 1] + " -> " + f.zc[i]);
        // Narrow on the steep cone, wide on the gentle valley floor.
        double cone = Double.MAX_VALUE, floor = 0;
        for (int i = 0; i < f.n; i++) {
            if (Math.hypot(f.x[i] + 300, f.z[i]) < 150 && f.s[i] > 30) cone = Math.min(cone, f.w[i]);
            if (Math.abs(f.x[i]) < 8) floor = Math.max(floor, f.w[i]);
        }
        assertTrue(floor > 2 * cone, "the flow spreads on the valley floor: " + cone + " -> " + floor);
    }

    @Test void aLavaFlowDamsANarrowValley() {
        Landforms m = new Landforms(9);
        var v = valleyVolcano(true);
        var f = m.traceFlow(v, VALLEY, 0, 900, 8, 7, true);
        v.lavaFlows = new Landforms.Flow[]{f};
        // Where the flow comes down to the valley axis, the valley is closed across from side to side above the floor
        // 60 blocks upstream: the river behind it ponds (the drainage model makes a lake there).
        int ia = 0;
        for (int i = 0; i < f.n; i++) if (Math.abs(f.x[i]) < Math.abs(f.x[ia])) ia = i;
        int za = (int) Math.round(f.z[ia]);
        assertTrue(Math.abs(f.x[ia]) < 8, "the flow reaches the valley axis");
        double upstream = VALLEY.at(0, za - 60), crest = Double.MAX_VALUE;
        for (int x = -40; x <= 40; x++) crest = Math.min(crest, v.flowSurface(x, za, VALLEY.at(x, za)));
        assertTrue(crest > upstream + 2, "the flow dams the valley: crest " + crest + " over the floor upstream " + upstream);
        // It came down into the valley from the side and filled it from side to side: a dam at the valley entry.
        assertTrue(f.dammed() && Math.abs(f.damPoint()[0]) < 40, "a dam where the flow enters the valley");
        // On an open slope (no valley sides rising above the crest) a flow makes no dam.
        Landforms.Ground slope = (x, z) -> 200 - 0.3 * x;
        var open = m.traceFlow(valleyVolcano(true), slope, 0, 600, 8, 7, true);
        assertTrue(open == null || !open.dammed(), "no dam on an open slope");
    }


    /** Fifth iteration (audits 26.11 Opus N-1/N-3/N-9, KO-01/KO-03/KO-08) and sixth (audit 27.11 Opus N-2, KO-02/KO-03). */
    @Test void riftsKeepAwayFromLowGroundBesideThem() {
        // Land at Y100 with diagonal strips of ground below the sea (Y55), 60 blocks wide every 700 blocks: the dry air of
        // a rift beside sea-filled low ground stood as a wall of water.
        Landforms.Ground striped = (x, z) -> Math.floorMod(x + z, 700) < 60 ? 55 : 100;
        int rifts = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Landforms m = new Landforms(seed);
            for (int j = -4; j < 4; j++) for (int i = -4; i < 4; i++) {
                var rf = m.rift(i, j, striped);
                // A graben keeps its floor above the sea level (GRABEN_FLOOR): no dry air under it, nothing to keep out.
                if (rf == null || rf.kind == Landforms.RiftKind.GRABEN) continue;
                rifts++;
                for (double s = 0; s <= rf.length; s += 4) {
                    double[] p = rf.pointAt(s), q = rf.pointAt(Math.min(rf.length, s + 1));
                    double tx = q[0] - p[0], tz = q[1] - p[1], tl = Math.max(1e-6, Math.hypot(tx, tz));
                    for (double o = -(rf.width / 2 + 30); o <= rf.width / 2 + 30; o += 4) {
                        int x = (int) Math.floor(p[0] - tz / tl * o), z = (int) Math.floor(p[1] + tx / tl * o);
                        assertTrue(striped.at(x, z) >= Landforms.SEA + 1, "low ground beside a rift at " + x + "," + z + " (seed " + seed + ")");
                    }
                }
            }
        }
        assertTrue(rifts >= 3, "rifts appear between the strips: " + rifts);
    }

    @Test void closedCraterAndCalderaBowlsHoldNoSea() {
        Landforms m = new Landforms(5);
        Landforms.Ground low = (x, z) -> 66, coast = (x, z) -> x > 60 ? 50 : 66;
        var crater = new Landforms.Crater(0, 0, 100, 30, 6, Landforms.Age.FRESH, false);
        assertTrue(m.closedBowl(List.of(crater), 0, 0, low, null), "a crater bowl below the sea, its rim above it all round");
        assertFalse(m.closedBowl(List.of(crater), 0, 150, low, null), "outside the bowl");
        var open = new Landforms.Crater(0, 0, 100, 30, 6, Landforms.Age.FRESH, false);
        assertFalse(m.closedBowl(List.of(open), 0, 0, coast, null), "a bowl open to the sea stays sea");
        double[][] none = {new double[0], new double[0], new double[0], new double[0]};
        var caldera = new Landforms.Volcano(0, 0, Landforms.Kind.CALDERA, 60, 600, 250, 70, 7, none, false, false, new GradientNoise(5), 66);
        assertTrue(m.closedBowl(List.of(caldera), 0, 0, low, null), "a caldera floor below the sea inside a closed ring");
        var openCaldera = new Landforms.Volcano(0, 0, Landforms.Kind.CALDERA, 60, 600, 250, 70, 7, none, false, false, new GradientNoise(5), 66);
        Landforms.Ground breached = (x, z) -> x > 200 ? 40 : 66;
        assertFalse(m.closedBowl(List.of(openCaldera), 0, 0, breached, null), "a caldera ring broken to the sea");
    }

    /** Audit 01.12 B-1: on a hill steeper than the scarp of its age the cut of a crater ran out to its reach (3R) and ended
     * there in a ring wall of up to 96 blocks. The cut now fades out by two radii beyond the rim: no cut there, and no step
     * of the surface beyond the slope's own anywhere past the rim zone, for every age and slope. */
    @Test void largeAncientBasinRetainsLowSedimentReliefWithoutInteriorCliffs() {
        var c = new Landforms.Crater(19, -31, 160, 13, 5, Landforms.Age.ANCIENT, false);
        for (long seed : new long[]{111, 733, 1741, -9927}) {
            var land = new Landforms(seed);
            double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
            for (int z = -60; z <= 60; z++) {
                double prior = Double.NaN;
                for (int x = -60; x <= 60; x++) {
                    if (Math.hypot(x, z) > 60) continue;
                    double bed = land.crater(c, c.x + x, c.z + z, 120, 100);
                    assertTrue(bed < 99, "a filled basin still lies below the shoulder");
                    if (Double.isFinite(prior)) assertTrue(Math.abs(bed - prior) < .5);
                    prior = bed;
                    min = Math.min(min, bed);
                    max = Math.max(max, bed);
                }
            }
            assertTrue(max - min > 1.5, "a single flat layer across the sediment floor");
        }
    }

    @Test void aCraterCutFadesOutOnAnySlope() {
        Landforms m = new Landforms(11);
        Landforms.Ground flat = (x, z) -> 120;
        int checked = 0;
        java.util.EnumSet<Landforms.Age> ages = java.util.EnumSet.noneOf(Landforms.Age.class);
        for (int j = -8; j < 8 && checked < 24; j++) for (int i = -8; i < 8 && checked < 24; i++) {
            Landforms.Crater found = m.crater(i, j, flat);
            if (found == null) continue;
            for (double slope : new double[]{0.25, 0.5, 0.8}) {
                final int cx = found.x;
                Landforms.Ground hill = (x, z) -> 120 + slope * (x - cx);
                Landforms.Crater c = m.crater(i, j, hill);
                if (c == null) continue;
                var cache = new Landforms.MapCache();
                List<Object> sites = List.of(c);
                checked++; ages.add(c.age);
                for (int k = 0; k < 24; k++) {
                    double a = k * Math.PI / 12, prev = Double.NaN, prevG = Double.NaN;
                    for (double r = 1.25 * c.radius; r < 3.05 * c.radius; r += 1) {
                        int x = (int) Math.floor(c.x + Math.cos(a) * r), z = (int) Math.floor(c.z + Math.sin(a) * r);
                        double g = hill.at(x, z), out = m.apply(x, z, g, sites, hill, cache);
                        if (r >= 2.2 * c.radius) assertTrue(out >= g - 1e-9, "a cut at " + (r / c.radius) + " R of a " + c.age + " crater on slope " + slope + ": " + (g - out));
                        if (!Double.isNaN(prev)) {
                            double step = Math.abs((out - prev) - (g - prevG));
                            assertTrue(step < 3.5, "a step of " + step + " at " + (r / c.radius) + " R of a " + c.age + " crater on slope " + slope);
                        }
                        prev = out; prevG = g;
                    }
                }
            }
        }
        assertTrue(checked >= 12, "craters checked: " + checked);
        assertTrue(ages.size() >= 2, "ages checked: " + ages);
    }

    /** Audit 01.12 B-3: a caldera on a slope stood behind a vertical step of the slope's height at its outline (75 blocks).
     * The inner wall now climbs to the ground of the slope: no jump across the outline on any side. */
    @Test void aCalderaOnASlopeHasNoStepAtItsOutline() {
        int checked = 0;
        for (long seed = 1; seed <= 12 && checked < 4; seed++) {
        Landforms m = new Landforms(seed);
        Landforms.Ground flat = (x, z) -> 100;
        for (int j = -12; j < 12 && checked < 4; j++) for (int i = -12; i < 12 && checked < 4; i++) {
            var v0 = m.volcano(i, j, flat);
            if (v0 == null || v0.kind != Landforms.Kind.CALDERA) continue;
            final int vx = v0.x;
            Landforms.Ground hill = (x, z) -> 100 + 0.4 * (x - vx);
            var v = m.volcano(i, j, hill);
            if (v == null || v.kind != Landforms.Kind.CALDERA) continue;
            checked++;
            for (int k = 0; k < 48; k++) {
                double a = k * Math.PI / 24, uc = v.craterR * v.calderaOutline(a), prev = Double.NaN;
                for (double r = 0.9 * uc; r < 1.1 * uc; r += 1) {
                    int x = (int) Math.floor(v.x + Math.cos(a) * r), z = (int) Math.floor(v.z + Math.sin(a) * r);
                    double out = m.volcano(v, x, z, hill.at(x, z), v.base);
                    if (!Double.isNaN(prev)) assertTrue(Math.abs(out - prev) < 8, "a step of " + (out - prev) + " at the outline of a caldera on a slope (angle " + k + ")");
                    prev = out;
                }
            }
        }
        }
        assertTrue(checked > 0, "no caldera found");
    }

    /** Audit 01.12 B-2: a crater stood on the flank of a caldera and cut it from Y150 to Y75. No crater within reach of a
     * volcano that stands. */
    @Test void noCraterOnAVolcano() {
        Landforms m = new Landforms(3);
        Landforms.Ground flat = (x, z) -> 100;
        int craters = 0;
        for (int j = -14; j < 14; j++) for (int i = -14; i < 14; i++) {
            Landforms.Crater c = m.crater(i, j, flat);
            if (c == null) continue;
            craters++;
            int vi = Math.floorDiv(c.x, Landforms.VOLCANO_CELL), vj = Math.floorDiv(c.z, Landforms.VOLCANO_CELL);
            for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) {
                var v = m.volcano(vi + di, vj + dj, flat);
                if (v != null) assertTrue(Math.hypot(v.x - c.x, v.z - c.z) >= v.radius + c.reach(), "a crater within reach of a volcano at " + c.x + "," + c.z);
            }
        }
        assertTrue(craters > 10, "craters: " + craters);
    }

    /** Audit 01.12 B-4: the box of a rift ended the shore band beside its walls (40 blocks, HydrologyDensity.RIFT_SHORE)
     * 7-24 blocks out beyond its tips and on the outside of its bends. Measured from the cut of a gorge (its segments
     * stepped aside, user request 02.12) and from the cracks of a fissure or of the ends of a gorge. */
    @Test void theShoreBandOfARiftReachesItsFullWidthAtTheTips() {
        Landforms m = new Landforms(21);
        Landforms.Ground flat = (x, z) -> 110;
        int checked = 0, inBand = 0;
        for (int j = -6; j < 6; j++) for (int i = -6; i < 6; i++) {
            Landforms.Rift rf = m.rift(i, j, flat);
            if (rf == null || rf.kind == Landforms.RiftKind.GRABEN) continue;
            List<Object> sites = List.of(rf);
            // Round both tips: the band (beyond the edge of the cut or of a crack under the walls + 40) by the rift's own
            // measure, and nearRift must agree with it - the box must not end it.
            for (int end = 0; end < 2; end++) {
                int a = end == 0 ? 0 : rf.px.length - 1;
                for (int dz = -110; dz <= 110; dz += 3) for (int dx = -110; dx <= 110; dx += 3) {
                    int x = (int) Math.floor(rf.px[a]) + dx, z = (int) Math.floor(rf.pz[a]) + dz;
                    boolean band = rf.edge(x, z) < Landforms.WALL_BAND + 40 - 0.5 || rf.crackEdge(x + 0.5, z + 0.5) < Landforms.WALL_BAND + 40 - 0.5;
                    if (!band) continue;
                    inBand++;
                    assertTrue(Landforms.nearRift(sites, x, z, 40), "the shore band of a rift cut off at " + x + "," + z);
                }
                checked++;
            }
        }
        assertTrue(checked >= 4 && inBand > 1000, "rift tips checked: " + checked + ", band points " + inBand);
    }

    /** Audit 01.12 B-5: the cones of a cinder field are its relief (its radius is 0): their islets in the sea are islands. */
    @Test void theConesOfACinderFieldCoverTheirGround() {
        Landforms m = new Landforms(17);
        Landforms.Ground flat = (x, z) -> 100;
        int fields = 0;
        for (int j = -16; j < 16 && fields < 3; j++) for (int i = -16; i < 16 && fields < 3; i++) {
            var v = m.volcano(i, j, flat);
            if (v == null || v.kind != Landforms.Kind.CINDER) continue;
            fields++;
            for (int c = 0; c < v.coneX.length; c++) assertTrue(v.covers(v.coneX[c], v.coneZ[c]), "a cinder cone not covered");
            assertFalse(v.covers(v.x + v.reach() + 10, v.z), "ground beyond the field covered");
        }
        assertTrue(fields > 0, "no cinder field");
    }

    /** User decision 29.11: changes of the landforms only lower their chances - the regional abundance stays within
     * [MIN_ABUNDANCE, 1] of the base chance, and the base chances of the craters never rise above those of 29.11. */
    @Test void abundanceOnlyLowersTheChances() {
        Landforms m = new Landforms(9);
        for (int kind : new int[]{Landforms.VOLCANOES, Landforms.CRATERS, Landforms.RIFTS})
            for (int i = 0; i < 3000; i++) {
                double a = m.abundance(i * 977.0 - 500_000, i * 613.0 + 12_345, kind);
                assertTrue(a >= Landforms.MIN_ABUNDANCE - 1e-12 && a <= 1 + 1e-12, "abundance " + a + " of kind " + kind);
            }
        assertTrue(Landforms.P_CRATER <= 0.10 && Landforms.FRESH_SHARE <= 0.20, "the chance of a crater rose");
    }

    @Test void aConeNeverLowersTheGroundItStandsOn() {
        // A cone in a valley at Y66 between plateaus at Y178: the old damping cut a moat into the plateaus round it.
        Landforms m = new Landforms(3);
        Landforms.Ground valley = (x, z) -> 66 + 112 * Landforms.smooth(150, 450, Math.abs(x));
        double[][] none = {new double[0], new double[0], new double[0], new double[0]};
        for (Landforms.Kind kind : new Landforms.Kind[]{Landforms.Kind.STRATO, Landforms.Kind.SHIELD, Landforms.Kind.CALDERA}) {
            var v = new Landforms.Volcano(0, 0, kind, 147, 827, kind == Landforms.Kind.CALDERA ? 200 : 60, 20, 11, none, false, false, new GradientNoise(3), 66);
            for (int x = -820; x <= 820; x += 5) {
                if (Math.abs(x) <= v.craterR + 2) continue;
                double h = valley.at(x, 0);
                assertTrue(m.volcano(v, x, 0, h, 66) >= h - 1e-9, kind + " lowers the ground at x " + x);
            }
        }
    }

    // ---- user request 02.12: three kinds of rift -------------------------------------------------------------------

    /** A site cache with a climate of the given aridity everywhere (the world reads the escarpment aridity). */
    private static Landforms.SiteCache aridity(double a) {
        var c = new Landforms.MapCache();
        return new Landforms.SiteCache() {
            @Override public Landforms.Volcano volcano(int i, int j, Landforms m, Landforms.Ground g) { return c.volcano(i, j, m, g); }
            @Override public Landforms.Crater crater(int i, int j, Landforms m, Landforms.Ground g) { return c.crater(i, j, m, g); }
            @Override public double base(int x, int z, Landforms.Ground g) { return c.base(x, z, g); }
            @Override public double aridity(int x, int z) { return a; }
        };
    }

    /** The kinds reshape the candidates of 26.11 and share their chance: whatever kind a cell's rift takes (an arid
     * climate makes fissures of dry plateaus), the same cells hold a rift and the others none. */
    @Test void riftKindsShareTheCandidatesOfOneChance() {
        Landforms.Ground plateau = (x, z) -> 100 + 8 * Math.sin(x / 700.0) * Math.cos(z / 900.0);
        var counts = new java.util.EnumMap<Landforms.RiftKind, Integer>(Landforms.RiftKind.class);
        int cells = 0;
        for (long seed = 1; seed <= 8; seed++) {
            Landforms m = new Landforms(seed);
            var dry = aridity(1); var humid = aridity(0);
            for (int j = -5; j < 5; j++) for (int i = -5; i < 5; i++) {
                var a = m.rift(i, j, plateau, dry); var b = m.rift(i, j, plateau, humid);
                assertEquals(a == null, b == null, "a kind added or took a rift at cell " + i + "," + j + " (seed " + seed + ")");
                if (a == null) continue;
                cells++;
                assertEquals(a.x, b.x); assertEquals(a.z, b.z);
                counts.merge(a.kind, 1, Integer::sum);
                if (b.kind == Landforms.RiftKind.FISSURE) assertTrue(b.volcanic, "a fissure in a humid climate is one of a lava field");
            }
        }
        assertTrue(cells >= 20, "rifts: " + cells);
        for (Landforms.RiftKind k : Landforms.RiftKind.values()) assertTrue(counts.getOrDefault(k, 0) > 0, "no " + k + " among " + counts);
    }

    /** A graben: a valley 200-600 blocks wide, its shoulders untouched, its floor well below them and above the sea level,
     * stepped scarps down its sides; relief for the drainage network, not a sink, no dry band. */
    @Test void aGrabenIsASteppedFaultValleyAboveTheSea() {
        Landforms.Ground upland = (x, z) -> 110 + 6 * Math.sin(x / 500.0) * Math.cos(z / 650.0);
        int grabens = 0, stepped = 0;
        for (long seed = 1; seed <= 40 && grabens < 4; seed++) {
            Landforms m = new Landforms(seed);
            var cache = new Landforms.MapCache();
            for (int j = -4; j < 4 && grabens < 4; j++) for (int i = -4; i < 4 && grabens < 4; i++) {
                var rf = m.rift(i, j, upland, cache);
                if (rf == null || rf.kind != Landforms.RiftKind.GRABEN) continue;
                grabens++;
                assertTrue(rf.width >= 200 - 1e-9 && rf.width <= 600 + 1e-9, "graben width " + rf.width);
                List<Object> sites = List.of(rf);
                double s = rf.length / 2, lowest = Double.MAX_VALUE;
                double[] p = rf.pointAt(s), nrm = rf.normalAt(s);
                double[] prof = new double[(int) rf.width + 61];
                for (int k = 0; k < prof.length; k++) {
                    double o = -rf.width / 2 - 30 + k;
                    int x = (int) Math.floor(p[0] + nrm[0] * o), z = (int) Math.floor(p[1] + nrm[1] * o);
                    double h = upland.at(x, z), g = m.apply(x, z, h, sites, upland, cache);
                    prof[k] = g;
                    assertTrue(g <= h + 1e-9, "a graben never raises the ground");
                    if (Math.abs(o) > rf.width / 2 + 2) assertEquals(h, g, 1e-9, "the shoulders keep their ground");
                    assertTrue(g >= Landforms.GRABEN_FLOOR - 1e-9, "a graben floor stays above the sea: " + g);
                    assertFalse(Landforms.sink(sites, x, z), "a graben is no sink of the drainage");
                    assertFalse(Landforms.nearGorge(sites, x, z, Landforms.RIFT_DRY_MARGIN), "a graben has no dry band");
                    lowest = Math.min(lowest, g);
                }
                assertTrue(upland.at((int) Math.floor(p[0]), (int) Math.floor(p[1])) - lowest >= Landforms.GRABEN_SHALLOWEST - 1, "a graben is a valley: " + lowest);
                // Scarps: runs steeper than 0.7 per block parted by benches gentler than 0.25.
                int scarps = 0; boolean onScarp = false;
                for (int k = 1; k < prof.length; k++) {
                    double slope = Math.abs(prof[k] - prof[k - 1]);
                    if (slope > 0.7 && !onScarp) { scarps++; onScarp = true; }
                    else if (slope < 0.25) onScarp = false;
                }
                if (scarps >= 3) stepped++;
            }
        }
        assertTrue(grabens >= 2, "grabens on an upland: " + grabens);
        assertTrue(stepped >= 1, "stepped scarps: " + stepped + " of " + grabens);
    }

    /** The fault belts of a graben stand in from the shoulder line in bays and headlands: the side the lake of a graben
     * leans on is no ruled line (audit 02.12: the middle 60% of the long shores within 0.9-1.8 blocks of a line). */
    @Test void theFaultBeltsOfAGrabenAreNotRuled() {
        Landforms.Ground upland = (x, z) -> 120;
        int sides = 0; double sum = 0, least = Double.MAX_VALUE;
        for (long seed = 1; seed <= 120 && sides < 12; seed++) {
            Landforms m = new Landforms(seed);
            var cache = new Landforms.MapCache();
            for (int j = -4; j < 4 && sides < 12; j++) for (int i = -4; i < 4 && sides < 12; i++) {
                var rf = m.rift(i, j, upland, cache);
                if (rf == null || rf.kind != Landforms.RiftKind.GRABEN) continue;
                for (int side = -1; side <= 1; side += 2) {
                    // Outermost place (blocks from the axis) where the ground is 4 blocks down, at stations along the middle half.
                    int n = 0; double sx = 0, sy = 0, sxx = 0, sxy = 0; java.util.List<double[]> pts = new java.util.ArrayList<>();
                    for (double s = 0.25 * rf.length; s <= 0.75 * rf.length; s += 8) {
                        double q = Double.NaN;
                        for (double o = rf.width / 2; o > 0; o -= 1) if (rf.grabenDrop(side * o, s) >= 4) { q = o; break; }
                        if (Double.isNaN(q)) continue;
                        pts.add(new double[]{s, q}); n++; sx += s; sy += q; sxx += s * s; sxy += s * q;
                    }
                    if (n < 20) continue;
                    double b = (n * sxy - sx * sy) / (n * sxx - sx * sx), k = (sy - b * sx) / n, s2 = 0;
                    for (double[] e : pts) { double d = e[1] - k - b * e[0]; s2 += d * d; }
                    double rms = Math.sqrt(s2 / n);
                    sides++; sum += rms; least = Math.min(least, rms);
                }
            }
        }
        assertTrue(sides >= 8, "sides of grabens on an upland: " + sides);
        assertTrue(sum / sides > 4, "mean deviation of the fault belts from a line " + sum / sides);
        assertTrue(least > 1.5, "a ruled side " + least);
    }

    /** A graben across a slope keeps its scarps on both sides: in its middle the floor lies under the lower shoulder too,
     * mostly well under it (its fill followed the axis, and a fifth of the grabens across slopes of 0.2 stood open to
     * the low side, 3-26 blocks over the lower shoulder: a bench with scarps on the high side only). */
    @Test void aGrabenAcrossASlopeLiesUnderBothShoulders() {
        // Long slopes of 0.2 rising east, every 1600 blocks back down (a triangle wave): a graben running north-south
        // stands across one of them.
        Landforms.Ground tilted = (x, z) -> {
            double u = Math.floorMod((long) Math.floor(x), 1600L) / 1600.0;
            return 150 + 160 * (u < 0.5 ? u : 1 - u) * 2 - 80 + 4 * Math.sin(z / 700.0);
        };
        int across = 0, deep = 0;
        for (long seed = 1; seed <= 200 && across < 24; seed++) {
            Landforms m = new Landforms(seed);
            var cache = new Landforms.MapCache();
            for (int j = -4; j < 4 && across < 24; j++) for (int i = -4; i < 4 && across < 24; i++) {
                var rf = m.rift(i, j, tilted, cache);
                if (rf == null || rf.kind != Landforms.RiftKind.GRABEN) continue;
                List<Object> sites = List.of(rf);
                double s = rf.length / 2, half = rf.width / 2;
                double[] p = rf.pointAt(s), nrm = rf.normalAt(s);
                java.util.function.DoubleUnaryOperator at = o -> {
                    int x = (int) Math.floor(p[0] + nrm[0] * o), z = (int) Math.floor(p[1] + nrm[1] * o);
                    return m.apply(x, z, tilted.at(x, z), sites, tilted, cache);
                };
                double left = at.applyAsDouble(-half - 3), right = at.applyAsDouble(half + 3);
                if (Math.abs(left - right) < 30) continue;
                across++;
                double floor = Double.MAX_VALUE;
                for (double o = -0.5 * half; o <= 0.5 * half; o += 2) floor = Math.min(floor, at.applyAsDouble(o));
                double under = Math.min(left, right) - floor;
                assertTrue(under >= -0.5, "the floor " + Math.round(floor) + " stands over the lower shoulder: "
                        + Math.round(left) + " / " + Math.round(right) + " (seed " + seed + ", cell " + i + "," + j + ")");
                if (under >= 8) deep++;
            }
        }
        assertTrue(across >= 12, "grabens across a slope: " + across);
        assertTrue(deep >= 0.8 * across, "floors well under the lower shoulder: " + deep + " of " + across);
    }

    /** A fissure: cracks 2-6 blocks wide and deep in a dry plateau, cut only where the drainage field is dry (never
     * through water), each column from its own ground down; the height field and the drainage network do not see it. */
    @Test void aFissureIsANarrowCrackThatWaterShuts() {
        Landforms.Ground plateau = (x, z) -> 105;
        int fissures = 0;
        for (long seed = 1; seed <= 60 && fissures < 3; seed++) {
            Landforms m = new Landforms(seed);
            var dry = aridity(1);
            for (int j = -4; j < 4 && fissures < 3; j++) for (int i = -4; i < 4 && fissures < 3; i++) {
                var rf = m.rift(i, j, plateau, dry);
                if (rf == null || rf.kind != Landforms.RiftKind.FISSURE) continue;
                fissures++;
                List<Object> sites = List.of(rf);
                assertTrue(rf.cracks.count() >= 2, "en echelon strands: " + rf.cracks.count());
                for (int k = 0; k < rf.cracks.count(); k++) {
                    double s = 0.5 * (rf.cracks.a()[k] + rf.cracks.b()[k]);
                    double[] p = rf.pointAt(s), nrm = rf.normalAt(s);
                    int open = 0;
                    for (double o = -12; o <= 12; o += 0.5) {
                        double off = rf.crackOff(k, s) + o;
                        int x = (int) Math.floor(p[0] + nrm[0] * off), z = (int) Math.floor(p[1] + nrm[1] * off);
                        assertEquals(105, m.apply(x, z, 105, sites, plateau, null), 1e-9, "the height field keeps no fissure");
                        assertFalse(Landforms.sink(sites, x, z), "a fissure is no sink");
                        double cut = Landforms.crackGround(sites, x, z, 105, () -> 1), wet = Landforms.crackGround(sites, x, z, 105, () -> 0);
                        assertEquals(105, wet, 1e-9, "no crack by the water");
                        assertTrue(cut <= 105 && cut >= Landforms.FISSURE_FLOOR - 1e-9, "a crack floor at " + cut);
                        if (cut <= 105 - 8) open++;
                    }
                    // Two blocks per step of 0.5 along the cross line: a crack 2-6 blocks wide (8 samples per 4 blocks).
                    assertTrue(open >= 2 && open <= 2 * 7, "crack width in half-block samples across strand " + k + ": " + open);
                }
                assertNull(Landforms.riftSnap(rf, rf.x, rf.z, 16), "no lattice node snaps to a fissure");
            }
        }
        assertTrue(fissures >= 1, "fissures on a dry plateau: " + fissures);
    }

    /** A long gorge steps en echelon: its segments overlap side by side (one ends to one side of the line where the next
     * starts to the other), and at both ends it narrows into a crack. */
    @Test void aLongGorgeStepsEnEchelonAndNarrowsIntoACrack() {
        Landforms.Ground low = (x, z) -> 74;
        int gorges = 0, relays = 0;
        for (long seed = 1; seed <= 40 && gorges < 4; seed++) {
            Landforms m = new Landforms(seed);
            for (int j = -4; j < 4 && gorges < 4; j++) for (int i = -4; i < 4 && gorges < 4; i++) {
                var rf = m.rift(i, j, low, aridity(0));
                if (rf == null || rf.kind != Landforms.RiftKind.GORGE || rf.strands.a().length < 3) continue;
                gorges++;
                var st = rf.strands;
                for (int k = 0; k + 1 < st.a().length; k++) {
                    double mid = 0.5 * (st.a()[k + 1] + st.b()[k]);
                    if (Math.abs(st.offAt(k, mid) - st.offAt(k + 1, mid)) > 0.6 * rf.width) relays++;
                }
                // The ends: the cut narrows to a notch, a crack runs on to the end of the line.
                double s0 = st.a()[0] + 3, max = 0;
                for (double s = st.a()[0]; s < st.b()[0]; s += 8) max = Math.max(max, rf.strandHalf(0, s, 1));
                assertTrue(rf.strandHalf(0, s0, 1) < 0.4 * max, "the segment narrows at its tip: " + rf.strandHalf(0, s0, 1) + " of " + max);
                assertEquals(2, rf.cracks.count(), "a crack at each end");
                assertEquals(0, rf.cracks.a()[0], 1e-9);
                assertEquals(rf.length, rf.cracks.b()[1], 1e-9);
            }
        }
        assertTrue(gorges >= 2, "long gorges: " + gorges);
        assertTrue(relays >= 2, "segments side by side across their overlaps: " + relays);
    }

    @Test void riftGorgeWallsMeanderInsteadOfRunningRulerStraight() {
        Landforms.Ground flat = (x, z) -> 90;
        Landforms.Rift gorge = null;
        for (long seed = 1; seed <= 40 && gorge == null; seed++) {
            Landforms m = new Landforms(seed);
            for (int j = -4; j < 4 && gorge == null; j++) for (int i = -4; i < 4 && gorge == null; i++) {
                var rf = m.rift(i, j, flat, aridity(0));
                if (rf != null && rf.kind == Landforms.RiftKind.GORGE && rf.length > 400) gorge = rf;
            }
        }
        assertNotNull(gorge, "Should find a gorge rift");
        double a = gorge.strands.a()[0], b = gorge.strands.b()[0];
        double minOff = Double.POSITIVE_INFINITY, maxOff = Double.NEGATIVE_INFINITY;
        double minEdge = Double.POSITIVE_INFINITY, maxEdge = Double.NEGATIVE_INFINITY;
        for (double s = a + 30; s <= b - 30; s += 8) {
            double o = gorge.strandOff(0, s);
            double w = gorge.strandHalf(0, s, 1);
            minOff = Math.min(minOff, o);
            maxOff = Math.max(maxOff, o);
            minEdge = Math.min(minEdge, o + w);
            maxEdge = Math.max(maxEdge, o + w);
        }
        assertTrue(maxOff - minOff >= 3.0, "Gorge centerline must meander naturally: span=" + (maxOff - minOff));
        assertTrue(maxEdge - minEdge >= 6.0, "Gorge wall outline must vary organically: span=" + (maxEdge - minEdge));
        // Bounding box must fully encompass the meandered walls.
        for (double s = a; s <= b; s += 16) {
            double[] pt = gorge.pointAt(s), nrm = gorge.normalAt(s);
            double o = gorge.strandOff(0, s);
            double w = gorge.strandHalf(0, s, 1) + Landforms.WALL_BAND;
            assertTrue(gorge.inBox(pt[0] + nrm[0] * (o + w), pt[1] + nrm[1] * (o + w)), "inBox covers +1 meandered wall");
            double w2 = gorge.strandHalf(0, s, -1) + Landforms.WALL_BAND;
            assertTrue(gorge.inBox(pt[0] + nrm[0] * (o - w2), pt[1] + nrm[1] * (o - w2)), "inBox covers -1 meandered wall");
        }
    }
}

package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The coast forms (user request 04.12): skerries on cold coasts, karst towers in the humid tropics, coral reefs and
 * atolls in the warm seas - each only where its climate and ground say, raising the ground only (no reef above the sea),
 * pure functions of the seed and the inputs. */
class CoastFormsTest {
    /** A straight coast along x = C0: the sea west over a shelf at seaGround, land east rising from 64. */
    static final int C0 = 320;
    static CoastForms.Inputs world(double zone, double moisture, double karst, double seaGround) {
        return new CoastForms.Inputs() {
            @Override public double shore(int x, int z) { return x - C0; }
            @Override public double zone(int x, int z) { return zone; }
            @Override public double ground(int x, int z) { return x < C0 ? seaGround : Math.min(90, 64 + (x - C0) * 0.05); }
            @Override public double moisture(int x, int z) { return moisture; }
            @Override public double karst(int x, int z) { return karst; }
        };
    }

    @Test void skerriesRiseOnlyOffColdCoasts() {
        CoastForms.Inputs cold = world(-0.4, 0, -1, 52);
        int sites = 0;
        for (long seed = 1; seed < 12; seed++) {
            Skerries s = new Skerries(seed);
            for (int j = -6; j <= 6; j++) {
                Skerries.Site site = s.site(0, j, cold);
                if (site == null) continue;
                sites++;
                for (Skerries.Islet i : site.islets) {
                    assertTrue(i.x() < C0, "islets stand in the sea");
                    assertTrue(i.top() <= Skerries.SEA + 9, "low whalebacks");
                }
            }
            // Only raises; dry land is never touched.
            for (int x = C0 - 300; x < C0 + 40; x += 7) for (int z = -2000; z < 2000; z += 11) {
                double h = cold.ground(x, z);
                double v = s.apply(x, z, h, cold);
                assertTrue(v >= h);
                if (h >= Skerries.SEA + 9) assertEquals(h, v, 0);
            }
        }
        assertTrue(sites > 0, "a cold coast has skerries");
        CoastForms.Inputs warm = world(0.3, 0, -1, 52);
        for (long seed = 1; seed < 12; seed++) for (int j = -6; j <= 6; j++) assertNull(new Skerries(seed).site(0, j, warm), "no skerries on a warm coast");
    }

    @Test void towersStandInTheHumidTropicsOnTheKarst() {
        CoastForms.Inputs tropic = world(0.36, 0.25, 0.5, 52);
        TowerKarst t = new TowerKarst(3);
        int towers = 0;
        for (int ci = 0; ci <= 2; ci++) for (int cj = -2; cj <= 2; cj++) {
            TowerKarst.Province p = t.province(ci, cj, tropic);
            if (p == null) continue;
            for (TowerKarst.Tower tw : p.towers()) {
                towers++;
                double h = tropic.ground((int) tw.x(), (int) tw.z());
                double v = t.apply((int) tw.x(), (int) tw.z(), h, tropic);
                assertTrue(v > h + 15, "a tower stands over the plain");
                assertTrue(v - tw.base() <= TowerKarst.MAX_RISE + 1);
                assertTrue(t.rise((int) tw.x(), (int) tw.z(), tropic) > 15);
            }
        }
        assertTrue(towers > 10);
        // Not in a desert (too hot and dry), not off the karst, not in the cold.
        assertNull(new TowerKarst(3).province(1, 0, world(0.62, 0.0, 0.5, 52)));
        assertNull(new TowerKarst(3).province(1, 0, world(0.36, 0.25, 0.0, 52)));
        assertNull(new TowerKarst(3).province(1, 0, world(-0.2, 0.25, 0.5, 52)));
    }

    @Test void reefsStayUnderTheSeaAndAtollsHaveMotuLagoonAndPass() {
        CoastForms.Inputs warm = world(0.5, 0.1, -1, 50);
        int reefs = 0;
        for (long seed = 1; seed < 10; seed++) {
            CoralReefs r = new CoralReefs(seed);
            for (int j = -4; j <= 4; j++) if (r.reef(0, j, warm) != null) reefs++;
            for (int x = C0 - 260; x < C0 - 2; x += 5) for (int z = -1500; z < 1500; z += 9) {
                double h = warm.ground(x, z), v = r.apply(x, z, h, warm);
                assertTrue(v >= h && v <= CoralReefs.CREST + 0.6 + 1e-9, "a reef raises the floor, never above its crest");
            }
        }
        assertTrue(reefs > 0, "a warm coast has reefs");
        // An atoll in the open warm sea (deep ground everywhere, the shore far away).
        CoastForms.Inputs ocean = new CoastForms.Inputs() {
            @Override public double shore(int x, int z) { return -2000; }
            @Override public double zone(int x, int z) { return 0.5; }
            @Override public double ground(int x, int z) { return 10; }
            @Override public double moisture(int x, int z) { return 0; }
            @Override public double karst(int x, int z) { return -1; }
        };
        CoralReefs.Atoll a = null;
        CoralReefs reefs2 = null;
        for (long seed = 1; seed < 40 && a == null; seed++) {
            reefs2 = new CoralReefs(seed);
            for (int ci = 0; ci < 4 && a == null; ci++) a = reefs2.atoll(ci, 0, ocean);
        }
        assertNotNull(a, "the open warm sea has atolls");
        int motu = 0;
        double minPass = Double.POSITIVE_INFINITY;
        for (int k = 0; k < 720; k++) {
            double th = k * Math.PI / 360, r = a.ring() * a.outline(th);
            double s = reefs2.surface(a, a.x() + Math.cos(th) * r, a.z() + Math.sin(th) * r);
            if (s > CoralReefs.SEA) motu++;
            minPass = Math.min(minPass, s);
        }
        assertTrue(motu > 20, "islets on the ring");
        assertTrue(minPass < CoralReefs.SEA - 3, "a pass through the ring");
        assertTrue(reefs2.surface(a, a.x(), a.z()) < CoralReefs.SEA - 2, "a lagoon inside");
    }

    /** Audit c3dd6c0b (34): past the ends of a reef the floor was raised to a flat shelf at SEA - REEF_DEEPEST over deep
     * ground, cut by the frame of the reef into straight walls up to 59 blocks. A reef now sinks at its ends and its frame
     * reaches past its drop-off: over a flat deep floor nothing it raises steps more than its own slopes. */
    @Test void reefEndsAndFramesLeaveNoShelfAndNoWall() {
        // A shelf at Y50 for 70 blocks off the shore, then a deep floor at Y-20.
        CoastForms.Inputs warm = new CoastForms.Inputs() {
            @Override public double shore(int x, int z) { return x - C0; }
            @Override public double zone(int x, int z) { return 0.5; }
            @Override public double ground(int x, int z) { return x >= C0 ? 64 + (x - C0) * 0.05 : x >= C0 - 70 ? 50 : -20; }
            @Override public double moisture(int x, int z) { return 0.1; }
            @Override public double karst(int x, int z) { return -1; }
        };
        int reefs = 0;
        double worst = 0;
        for (long seed = 1; seed < 14; seed++) {
            CoralReefs r = new CoralReefs(seed);
            for (int j = -4; j <= 4; j++) {
                CoralReefs.Reef reef = r.reef(0, j, warm);
                if (reef == null) continue;
                reefs++;
                for (int x = (int) reef.minX() - 4; x < Math.min(C0 - 71, (int) reef.maxX() + 4); x++)
                    for (int z = (int) reef.minZ() - 4; z < (int) reef.maxZ() + 4; z++) {
                        double v = r.apply(x, z, -20, warm), vx = r.apply(x + 1, z, -20, warm), vz = r.apply(x, z + 1, -20, warm);
                        worst = Math.max(worst, Math.max(Math.abs(vx - v), Math.abs(vz - v)));
                    }
            }
        }
        assertTrue(reefs > 0, "a warm coast has reefs");
        assertTrue(worst <= CoralReefs.DEEP_SLOPE * 1.6 + 1, "no wall over the deep floor: " + worst);
    }

    /** Cliffed coasts (user request 08.12): on a high temperate coast the waves cut the land back to a cliff line inland of
     * the old shore and leave a bench under the sea; stacks stand on it; the land behind the cliff is untouched. */
    @Test void highCoastsGetCliffsBenchesAndStacks() {
        // The sea west over a floor at Y48, the land east rising fast from the shore to Y90.
        CoastForms.Inputs high = new CoastForms.Inputs() {
            @Override public double shore(int x, int z) { return x - C0; }
            @Override public double zone(int x, int z) { return 0.05; }
            @Override public double ground(int x, int z) { return x < C0 ? 48 : Math.min(90, 64 + (x - C0) * 1.2); }
            @Override public double moisture(int x, int z) { return 0.1; }
            @Override public double karst(int x, int z) { return -1; }
        };
        int sites = 0, stacks = 0;
        for (long seed = 1; seed < 12; seed++) {
            SeaCliffs c = new SeaCliffs(seed);
            for (int j = -6; j <= 6; j++) {
                SeaCliffs.Site st = c.site(Math.floorDiv(C0, SeaCliffs.CELL), j, high);
                if (st == null) continue;
                sites++;
                int mid = st.xs().length / 2;
                double lx = st.xs()[mid], lz = st.zs()[mid];
                assertTrue(lx > C0 + SeaCliffs.RETREAT_MIN - 1, "the cliff line lies inland of the old shore");
                // Seaward of the ragged cliff line (coves/buttresses shift it by up to ~6 blocks): a bench under the sea;
                // behind it: the land as it was.
                int benchPts = 0, stackPts = 0;
                for (int d = 1; d <= 16; d++) {
                    int bx = (int) Math.floor(lx - d), bz = (int) Math.floor(lz);
                    double b = c.apply(bx, bz, high.ground(bx, bz), high);
                    if (c.stackAt(bx, bz, high) != null) stackPts++;
                    else if (b < SeaCliffs.SEA && b > SeaCliffs.SEA - 4) benchPts++;
                }
                assertTrue(benchPts >= 4 || stackPts > 0, "a bench under the water seaward of the cliff (bench=" + benchPts + ", stack=" + stackPts + ")");
                double behind = high.ground((int) (lx + 12), (int) lz);
                assertEquals(behind, c.apply((int) (lx + 12), (int) lz, behind, high), 1e-9, "the land behind the cliff stays");
                for (SeaCliffs.Stack k : st.stacks()) {
                    stacks++;
                    assertTrue(k.top() > SeaCliffs.SEA + 4 && k.top() <= 90, "a stack stands over the sea, not over the cliff");
                }
            }
        }
        assertTrue(sites > 0, "a high coast has cliffs");
        assertTrue(stacks > 0, "and stacks");
        // A low coast keeps its beach: no cliffs.
        for (long seed = 1; seed < 8; seed++) for (int j = -4; j <= 4; j++)
            assertNull(new SeaCliffs(seed).site(Math.floorDiv(C0, SeaCliffs.CELL), j, world(0.05, 0.1, -1, 48)), "no cliff on a low coast");
    }

    @Test void theFormsArePure() {
        CoastForms.Inputs in = world(0.36, 0.25, 0.5, 52);
        CoastForms a = new CoastForms(11, in), b = new CoastForms(11, in);
        for (int x = -200; x < 1200; x += 13) for (int z = -900; z < 900; z += 17) {
            double h = in.ground(x, z);
            assertEquals(a.apply(x, z, h), b.apply(x, z, h), 0);
            assertEquals(a.island(x, z), b.island(x, z));
        }
    }

    /** Audit of a36794bd (seed 8392047162519 X-5357 Z-68 / X-5220 Z-479): marine coast forms (fjords, skerries,
     * reefs, atolls, sea cliffs) must only form on open seas (>= ~1.1 km2), never on enclosed inland sea-level pockets
     * whose biomes CoastBiomes converts back to land. */
    @Test void openSeaRejectsEnclosedInlandPocketsAndAcceptsOceans() {
        // Enclosed sea-level pocket 896x896 (~784 cells < OCEAN_CELLS = 1088) at x in [0, 896), z in [0, 896),
        // surrounded by dry land (Y=70), plus open ocean for x < -2000.
        CoastForms.OpenSea sea = new CoastForms.OpenSea((x, z) ->
                x < -2000 || (x >= 0 && x < 896 && z >= 0 && z < 896) ? 45.0 : 70.0);
        assertFalse(sea.open(450, 450), "enclosed < 1 km2 pocket is not open sea");
        assertFalse(sea.open(16, 16), "pocket corner is not open sea");
        assertTrue(sea.open(-2200, 0), "vast ocean is open sea");
        assertTrue(sea.open(-2016, 128), "ocean near coast is open sea");
        assertFalse(sea.open(1500, 1500), "dry land far from water is not open sea");
        // Determinism: opposite query order gives identical verdicts.
        CoastForms.OpenSea sea2 = new CoastForms.OpenSea((x, z) ->
                x < -2000 || (x >= 0 && x < 896 && z >= 0 && z < 896) ? 45.0 : 70.0);
        assertTrue(sea2.open(-2016, 128));
        assertFalse(sea2.open(450, 450));
    }

    @Test void marineFormsSkipEnclosedPockets() {
        CoastForms.Inputs closedCold = new CoastForms.Inputs() {
            @Override public double shore(int x, int z) { return x - C0; }
            @Override public double zone(int x, int z) { return -0.4; }
            @Override public double ground(int x, int z) { return x < C0 ? 48 : Math.min(130, 64 + (x - C0) * 0.8); }
            @Override public boolean openSea(int x, int z) { return false; }
            @Override public double moisture(int x, int z) { return 0; }
            @Override public double karst(int x, int z) { return -1; }
        };
        CoastForms.Inputs closedWarm = new CoastForms.Inputs() {
            @Override public double shore(int x, int z) { return x - C0; }
            @Override public double zone(int x, int z) { return 0.5; }
            @Override public double ground(int x, int z) { return x < C0 ? 50 : Math.min(90, 64 + (x - C0) * 0.05); }
            @Override public boolean openSea(int x, int z) { return false; }
            @Override public double moisture(int x, int z) { return 0.1; }
            @Override public double karst(int x, int z) { return -1; }
        };
        CoastForms.Inputs closedCliff = new CoastForms.Inputs() {
            @Override public double shore(int x, int z) { return x - C0; }
            @Override public double zone(int x, int z) { return 0.05; }
            @Override public double ground(int x, int z) { return x < C0 ? 48 : Math.min(90, 64 + (x - C0) * 1.2); }
            @Override public boolean openSea(int x, int z) { return false; }
            @Override public double moisture(int x, int z) { return 0.1; }
            @Override public double karst(int x, int z) { return -1; }
        };
        for (long seed = 1; seed < 12; seed++) {
            Fjords f = new Fjords(seed);
            Skerries s = new Skerries(seed);
            CoralReefs r = new CoralReefs(seed);
            SeaCliffs c = new SeaCliffs(seed);
            for (int j = -6; j <= 6; j++) {
                assertNull(f.fjord(0, j, closedCold), "no fjord on closed pocket");
                assertNull(s.site(0, j, closedCold), "no skerries on closed pocket");
                assertNull(r.reef(0, j, closedWarm), "no reef on closed pocket");
                assertNull(c.site(Math.floorDiv(C0, SeaCliffs.CELL), j, closedCliff), "no sea cliff on closed pocket");
            }
        }
    }
}

package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Ponors and karst springs in the drainage model (docs/underworld-ocean-1.0.md section 7). */
class KarstWaterTest {
    /** The pit plane of HydroModelTest with a ponor at the bottom of its pit (and karst everywhere for the springs). */
    record Karst(HydroModelTest.Field base, int px, int pz, double radius, double depth) implements HydroInputs {
        public double height(int x, int z) { return base.height(x, z); }
        public double continents(int x, int z) { return base.continents(x, z); }
        public double temperature(int x, int z) { return base.temperature(x, z); }
        public double moisture(int x, int z) { return base.moisture(x, z); }
        public double erosion(int x, int z) { return base.erosion(x, z); }
        @Override public boolean ponor(int x, int z) { return radius > 0 && Math.hypot(x - px, z - pz) < radius; }
        /** The doline as the valleys below cut it: depth at its centre, sigma 10. */
        @Override public double ponorDepth(int x, int z) {
            return ponor(x, z) ? depth * Math.exp(-((x - px) * (double) (x - px) + (z - pz) * (double) (z - pz)) / (2 * 10.0 * 10.0)) : 0;
        }
        @Override public int[] snap(int cx, int cz, int half) {
            // Half-open like the cells (HydrologyDensity.Inputs.snap): a bottom on the edge of two cells belongs to one node.
            return radius > 0 && px - cx >= -half && px - cx < half && pz - cz >= -half && pz - cz < half ? new int[]{px, pz} : null;
        }
        @Override public double karst(int x, int z) { return 1; }
    }

    /** A valley heading at a divide (x = 0) and running down along +x, its sides rising with |z| from the axis at z = axis;
     * a doline of depth 8 (sigma 10) on its floor at x = px (none with depth 0). */
    static double valley(int x, int z, int px, int axis, double depth) {
        double floor = x >= 0 ? 130 - 0.03 * x : 130 + 0.1 * x;
        return floor + 0.05 * Math.abs(z - axis) - depth * Math.exp(-((x - px) * (double) (x - px) + (z - axis) * (double) (z - axis)) / (2 * 10.0 * 10.0));
    }
    /** Continentalness of the valley country: the land ends in the sea some 700 blocks behind the divide and 1700 blocks
     * down the valley (the descent of every node ends at a pit or the sea). */
    static double valleyContinents(int x) { return 0.3 - Math.abs(x - 300) / 1200.0; }
    static HydroModelTest.Field valley(int px, double depth) {
        return new HydroModelTest.Field((x, z) -> valley(x, z, px, 0, depth), (x, z) -> valleyContinents(x), 0, 0.15, 0);
    }

    /** A ponor at the bottom of a doline on the floor of a valley head takes the stream of the head; the valley below
     * loses that water and nothing leaks. */
    @Test void aPonorAtTheHeadOfAValleySwallowsItsStream() {
        HydroModel open = new HydroModel(valley(560, 0), 7);
        HydroModel m = new HydroModel(new Karst(valley(560, 8), 560, 0, 14, 8), 7);
        long pit = m.terminal(HydroModel.nodeAt(560, 0));
        HydroModel.Group g = m.decided(m.group(pit));
        assertTrue(g.ponor, "the doline takes the water of the valley head");
        assertEquals(HydroModel.Group.BASIN, g.kind, "a closed basin");
        assertEquals(HydroModel.Group.DRY, g.state, "no lake: the water sinks");
        assertEquals(HydroModel.NO_WATER, m.water(g));
        assertEquals(560, m.x(g.deepest), "the bottom node stands on the swallow hole");
        HydroField field = new HydroField(m);
        assertNotNull(field.ponorHole(560, 0), "a swallow hole at the end of the stream");
        HydroField.Column c = new HydroField.Column();
        int wetNear = 0;
        for (int z = -40; z <= 40; z++) for (int x = 500; x <= 620; x++) {
            field.column(x, z, c);
            assertTrue(c.kind != HydroField.LAKE, "no lake water at " + x + "," + z);
            if (c.wet() && Math.hypot(x - 560, z) < 12) wetNear++;
        }
        assertTrue(wetNear > 0, "a stream reaches the swallow hole");
        long below = HydroModel.nodeAt(900, 0);
        assertTrue(m.flow(below) < open.flow(below) - 1e-9, "the valley below loses the water of its head: "
                + m.flow(below) + " < " + open.flow(below));
        int leaks = 0;
        for (int z = -300; z <= 300; z += 1) for (int x = -100; x <= 1000; x += 1) {
            field.column(x, z, c);
            if (!c.wet()) continue;
            for (int d = 0; d < 4; d++) {
                HydroField.Column n = new HydroField.Column();
                field.column(x + (d == 0 ? 1 : d == 1 ? -1 : 0), z + (d == 2 ? 1 : d == 3 ? -1 : 0), n);
                if (!n.wetIncludingSea() && n.terrain < c.water) leaks++;
            }
        }
        assertEquals(0, leaks, "contained water");
    }

    /** A ponor takes a stream, not a basin's lake: at the bottom of a deep closed basin that holds a lake (several hundred
     * blocks across) the doline stays under the lake, without a swallow hole (audit 30.11: a lake 500 blocks across ran dry,
     * and the rivers below it changed for kilometres). */
    @Test void aPonorUnderALakeLeavesTheLake() {
        HydroModel m = new HydroModel(new Karst(HydroModelTest.pitPlane(0, 0.15), 300, 0, 40, 0), 7);
        HydroModel.Group g = m.decided(m.group(m.terminal(HydroModel.nodeAt(300, 0))));
        assertFalse(g.ponor, "no ponor under the lake");
        assertEquals(HydroModel.Group.LAKE, g.state, "the pit holds its lake");
        assertNull(new HydroField(m).ponorHole(300, 0), "no swallow hole under the lake");
    }

    /** A doline on the floor of a lake basin, off its deepest point: the lake spills into it as it fills (a mutual spill,
     * so the two depressions are one) - no ponor, and one depression whichever pit is asked first (the order of the
     * chunks). The ponor of c1 drained such a lake 500-800 blocks across (audit 30.11, seed 31415926 X-2231 Z3476). */
    @Test void aDolineUnderALakeBelongsToTheLake() {
        // A round basin closed by a ring of higher ground 330 blocks from its centre (the land falls away beyond it), so the
        // doline's own catchment is small: only the lake spilling into it denies it.
        HydroModelTest.Field floor = new HydroModelTest.Field((x, z) -> {
            double r = Math.hypot(x - 300.0, z);
            return 120 - 26 * Math.exp(-r * r / (2 * 110.0 * 110.0)) - 0.03 * Math.max(0, r - 330)
                    - 8 * Math.exp(-((x - 200.0) * (x - 200.0) + z * (double) z) / (2 * 10.0 * 10.0));
        }, (x, z) -> 0.3 - Math.hypot(x - 300.0, z) / 3000.0, 0, 0.15, 0);
        HydroModel dolineFirst = new HydroModel(new Karst(floor, 200, 0, 14, 8), 7), lakeFirst = new HydroModel(new Karst(floor, 200, 0, 14, 8), 7);
        long doline = dolineFirst.terminal(HydroModel.nodeAt(200, 0));
        assertEquals(HydroModel.nodeAt(200, 0), doline, "the doline is a pit of its own");
        HydroModel.Group a = dolineFirst.decided(dolineFirst.group(doline));
        HydroModel.Group lake = lakeFirst.decided(lakeFirst.group(lakeFirst.terminal(HydroModel.nodeAt(300, 0))));
        HydroModel.Group b = lakeFirst.group(lakeFirst.terminal(HydroModel.nodeAt(200, 0)));
        assertFalse(a.ponor, "no ponor under the lake");
        assertSame(lake, b, "the doline's pit belongs to the lake");
        assertArrayEquals(lake.pits, a.pits, "the same depression in either order");
        assertEquals(HydroModel.Group.LAKE, a.state, "the lake holds");
    }

    /** A doline on the side of a valley, 40 blocks off its stream: the node on its bottom, lowered by the doline, pulls the
     * stream of the valley off its course - no ponor (a dry bottom would grade that stream down into it through a gorge;
     * seed 777 X1253 Z2568: walls of 24-31 blocks). */
    @Test void aDolineThatWouldCaptureAStreamTakesNoWater() {
        HydroModelTest.Field side = new HydroModelTest.Field((x, z) -> valley(x, z, 560, 0, 0)
                - 9 * Math.exp(-((x - 560.0) * (x - 560.0) + (z - 40.0) * (z - 40.0)) / (2 * 10.0 * 10.0)), (x, z) -> valleyContinents(x), 0, 0.15, 0);
        HydroModel m = new HydroModel(new Karst(side, 560, 40, 14, 9), 7);
        long pit = m.terminal(HydroModel.nodeAt(560, 40));
        assertEquals(HydroModel.nodeAt(560, 40), pit, "the doline is a pit");
        assertFalse(m.decided(m.group(pit)).ponor, "no ponor: it would take the stream of the valley");
        assertNull(new HydroField(m).ponorHole(560, 40), "no swallow hole");
    }

    /** Two valleys side by side, each with a doline on its floor: each ponor takes the stream of its own valley. */
    record TwoValleys() implements HydroInputs {
        public double height(int x, int z) { return valley(x, z, 560, z < 0 ? -250 : 250, 8); }
        public double continents(int x, int z) { return valleyContinents(x); }
        public double temperature(int x, int z) { return 0; }
        public double moisture(int x, int z) { return 0.15; }
        public double erosion(int x, int z) { return 0; }
        @Override public boolean ponor(int x, int z) { return Math.hypot(x - 560, z - 250) < 14 || Math.hypot(x - 560, z + 250) < 14; }
        @Override public double ponorDepth(int x, int z) {
            double r2 = Math.min((x - 560.0) * (x - 560.0) + (z - 250.0) * (z - 250.0), (x - 560.0) * (x - 560.0) + (z + 250.0) * (z + 250.0));
            return 8 * Math.exp(-r2 / (2 * 10.0 * 10.0));
        }
        @Override public int[] snap(int cx, int cz, int half) {
            for (int pz : new int[]{-250, 250}) if (560 - cx >= -half && 560 - cx < half && pz - cz >= -half && pz - cz < half) return new int[]{560, pz};
            return null;
        }
        @Override public double karst(int x, int z) { return 1; }
    }

    @Test void eachPonorKeepsItsOwnWater() {
        HydroModel m = new HydroModel(new TwoValleys(), 5);
        HydroModel.Group[] gs = new HydroModel.Group[2];
        for (int k = 0; k < 2; k++) {
            int pz = k == 0 ? -250 : 250;
            HydroModel.Group g = gs[k] = m.decided(m.group(m.terminal(HydroModel.nodeAt(560, pz))));
            assertTrue(g.ponor, "the doline at z " + pz + " is a ponor");
            assertEquals(560, m.x(g.deepest), "the doline at z " + pz + " ends its own water");
            assertEquals(pz, m.z(g.deepest), "the doline at z " + pz + " ends its own water");
            assertEquals(HydroModel.Group.DRY, g.state, "no lake in the doline at z " + pz);
        }
        assertNotSame(gs[0], gs[1], "two basins");
    }

    @Test void lowlandSeepsConnectToTheHeadAndHaveNaturalBanks() {
        HydroModel m = new HydroModel(HydroModelTest.island(0, 0.35), 11);
        HydroField f = new HydroField(m);
        var c = new HydroField.Column();
        var n = new HydroField.Column();
        int pools = 0;
        for (HydroReach r : f.reachesIn(-2400, -2400, 2400, 2400)) {
            var p = r.seep(m);
            if (p == null) continue;
            assertTrue(m.springHead(r.from));
            assertNull(r.resurgence(m));
            assertTrue(p.radiusSquared(r.px[0], r.pz[0]) < 1);
            assertEquals(r.waterLevel(m, 0), p.water());
            assertSame(p, r.seep(m));
            int cells = 0;
            for (int x = (int)p.x()-7; x <= (int)p.x()+7; x++)
                for (int z = (int)p.z()-7; z <= (int)p.z()+7; z++) {
                    if (p.radiusSquared(x,z) > 1) continue;
                    cells++;
                    f.column(x,z,c);
                    assertTrue(c.wet(), "dry hole in the spring");
                    for (int side = 0; side < 4; side++) {
                        f.column(x + (side==0?1:side==1?-1:0), z + (side==2?1:side==3?-1:0), n);
                        assertTrue(n.wetIncludingSea() || n.terrain > c.water, "open rim");
                    }
                }
            assertTrue(cells >= 9 && cells <= 65, "unexpected footprint: " + cells);
            pools++;
        }
        assertTrue(pools > 0);
    }

    @Test void karstSpringsRiseFromContainedPools() {
        HydroModel m = new HydroModel(new Karst(HydroModelTest.island(0, 0.35), 0, 0, 0, 0), 11);
        HydroField field = new HydroField(m);
        java.util.List<double[]> springs = field.springsIn(-2400, -2400, 2400, 2400);
        assertTrue(springs.size() >= 3, "karst springs on a humid karst island: " + springs.size());
        HydroField.Column c = new HydroField.Column(), n = new HydroField.Column();
        for (double[] sp : springs) {
            int level = (int) sp[3], cx = (int) Math.floor(sp[0]), cz = (int) Math.floor(sp[1]);
            field.column(cx, cz, c);
            assertEquals(level, c.water, "the pool stands at the stream's level at " + cx + "," + cz);
            assertTrue(c.terrain <= level - HydroReach.SPRING_CENTRE + 1.5, "deep at its centre: " + c.terrain + " under " + level);
            int r = (int) Math.ceil(sp[2]) + 2;
            for (int z = cz - r; z <= cz + r; z++) for (int x = cx - r; x <= cx + r; x++) {
                field.column(x, z, c);
                if (!c.wet()) continue;
                for (int d = 0; d < 4; d++) {
                    field.column(x + (d == 0 ? 1 : d == 1 ? -1 : 0), z + (d == 2 ? 1 : d == 3 ? -1 : 0), n);
                    assertFalse(!n.wetIncludingSea() && n.terrain < c.water, "spring pool spills at " + x + "," + z);
                }
            }
        }
    }
}

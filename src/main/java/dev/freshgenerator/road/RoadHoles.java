package dev.freshgenerator.road;

import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.core.CaveRooms;
import dev.freshgenerator.core.Dolines;
import dev.freshgenerator.core.LavaTubes;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.road.RoadRouter;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.landform.CaveRoomDensity;
import dev.freshgenerator.landform.LandformDensity;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** The holes the noise fill cuts through the ground of the current world, which the road planner's terrain (the drainage
 * model) does not have: the funnel and shaft of a collapse doline over a great chamber, the skylight of a garden hall and
 * the windows of a lava tube (audit 01.12, seed 1691630830430811 X7700-7712 Z-3172..-3158: a painted path ran down into a
 * doline and across its shaft, 130 blocks deep). The same tests as the surface structures (DeepStructureMixin.inHole) with
 * a margin for the path: every candidate, whether it opened or not (no drainage model is read). One instance per road
 * plan (not thread-safe: it remembers the dolines of the chambers it met). */
final class RoadHoles implements RoadRouter.Blocked {
    /** Blocks kept between a path and a hole besides the margins of the structures. */
    static final int MARGIN = 2;
    /** Offsets probed round a column for the narrow windows of a lava tube. */
    private static final int[][] TUBE_PROBES = {{0, 0}, {3, 0}, {-3, 0}, {0, 3}, {0, -3}};
    private final LandformDensity.World landforms;
    private final CaveHallDensity.Model halls;
    private final CaveRoomDensity.Model rooms;
    private final BaseTerrain terrain;
    /** The doline of each chamber met: {mouth x, z, keep-off radius}, or an empty array where its roof held. */
    private final Map<CaveRooms.Room, double[]> dolines = new IdentityHashMap<>();

    RoadHoles(LandformDensity.World landforms, CaveHallDensity.Model halls, CaveRoomDensity.Model rooms, BaseTerrain terrain) {
        this.landforms = landforms; this.halls = halls; this.rooms = rooms; this.terrain = terrain;
    }

    @Override public boolean test(int x, int z) {
        if (halls != null && halls.skyCandidateNear(x, z, CaveHalls.SKY_REACH + 8 + MARGIN)) return true;
        if (rooms != null && terrain != null) {
            CaveRooms.Room room = rooms.near(x, z);
            if (room != null) {
                double[] d = dolines.computeIfAbsent(room, this::doline);
                if (d.length > 0 && Math.hypot(x - d[0], z - d[1]) < d[2]) return true;
            }
        }
        if (landforms != null) {
            // Cracks (fissures and the cracked ends of gorges) are cut after the drainage model, which the road follows:
            // the route keeps off them as off the other holes of the noise (02.12, three kinds of rifts).
            if (landforms.nearCrack(x, z, 2 + MARGIN)) return true;
            List<Object> sites = landforms.near(x, z);
            // The funnel of a ponor: a path along its edge broke for 18 blocks on its steep side (audit of c3dd6c0b, seed
            // -2275362263751131 X7005..7054 Z-1613).
            for (Object o : sites)
                if (o instanceof dev.freshgenerator.core.Landforms.Ponor p && Math.hypot(x - p.x, z - p.z) < p.radius * 1.25 + MARGIN) return true;
            if (!sites.isEmpty()) for (int[] o : TUBE_PROBES) {
                double[] tube = LavaTubes.span(sites, x + o[0], z + o[1]);
                if (tube != null && tube[2] > 0) return true;
            }
        }
        return false;
    }

    private double[] doline(CaveRooms.Room room) {
        Dolines.Doline d = Dolines.of(room, terrain::at);
        if (d == null) return new double[0];
        double ground = terrain.at(d.topX(), d.topZ());
        return new double[]{d.axisX(ground), d.axisZ(ground), d.radius() * 2 + 12 + MARGIN};
    }
}

package dev.freshgenerator.underground;

import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

import java.util.function.Predicate;

/** A place to stand in a cave biome, for the biome search (/locate biome; user 30.11: "locate put me into a wall or
 * somewhere unclear, I could not find the ice caves"). The search reads biome cells, and most cells of a cave biome lie
 * in solid rock: the answer was the probe height (Y208 inside a mountain for the ice caves). Here a column of cells is an
 * answer only where the rock of the world leaves a place to stand in a cell of the wanted biome: two blocks of air over
 * a solid floor by the final density of the world (sampled at the blocks, with a margin for the interpolation of the
 * game's noise cells), the air of a lava tube as the noise fill cuts it, the biome of all the cells a block may read
 * there (the game blends a block's biome from the cells round it), and no lava, magma or boiling pool under the feet.
 * Not on the coast or under the sea (the native water stays in those caves), never under the deep lava. The search
 * thread only: the sampling context is not shared.
 * <p>No drainage model is built for a place (the search runs on the server thread, at any distance): the density of the
 * world reads the carved ground through the model, and every probe in unexplored land built its tiles there (code review
 * 01.12). While a place is looked for the reads of this thread are built-only (HydrologyDensity.readBuiltOnly): a column
 * the model has not built reads the ground before the rivers and opens no cave mouth, a lava tube there is taken as on
 * dry land, and the cave layer reads its own columns so (CaveBiomes, Mode.READY). The place found is made exact by the
 * blocks of the world (refine). */
public final class CaveSpot {
    /** Density under which a block is surely air, and over which surely rock (the cave fields fall about 0.1 a block). */
    static final double AIR = -0.06, ROCK = 0.04;

    private final DensitySampler density;
    private final SamplerContext context = SamplerContext.builder().enableCaches().build();
    private final HydroField field;
    private final BaseTerrain terrain;
    private final LandformDensity.World landforms;
    private final CaveBiomes caves;
    private final NoiseBiomeResolver original, land, landAbove;
    private final long seed;
    private final int minY;
    private final HydroField.Column column = new HydroField.Column();
    private final java.util.HashMap<Long, Holder<Biome>> cells = new java.util.HashMap<>();

    private CaveSpot(DensitySampler density, HydroField field, LandformDensity.World landforms, CaveBiomes caves, NoiseBiomeResolver original,
                     NoiseBiomeResolver land, NoiseBiomeResolver landAbove, long seed, int minY) {
        this.density = density; this.field = field; this.terrain = field.model().terrain(); this.landforms = landforms;
        this.caves = caves; this.original = original; this.land = land; this.landAbove = landAbove; this.seed = seed; this.minY = minY;
    }

    /** The finder of one search, or null outside the current world. land: the stored biome of a cell without the cave
     * layer, as the chunk fills it (rivers, islands, coasts); landAbove: the same without the rivers - the cave layer reads
     * the land above from it, as in the chunk (from the raw source a stony shore the chunk turned into badlands let the
     * search answer dripstone caves in the badlands, audit 30.11, seed 13579 X353 Y7 Z577). */
    public static CaveSpot of(RandomState state, NoiseGeneratorSettings settings, HydroField field, CaveBiomes caves, NoiseBiomeResolver original,
                              NoiseBiomeResolver land, NoiseBiomeResolver landAbove) {
        if (settings == null || field == null || caves == null) return null;
        LandformDensity.World landforms = LandformDensity.boundWorld(state);
        if (landforms == null) return null;
        return new CaveSpot(state.getSampler(settings.noiseRouter().finalDensity()), field, landforms, caves, original, land, landAbove,
                state.seed(), settings.noiseSettings().minY());
    }

    /** The biome of the cell of block (x, y, z) as the search sees it. */
    public Holder<Biome> biomeAt(int x, int y, int z) { return cell(x >> 2, y >> 2, z >> 2); }

    /** The biome of cell (qx, qy, qz) as the chunk stores it: the land's with the cave layer. */
    private Holder<Biome> cell(int qx, int qy, int qz) {
        long key = ((long) qx & 0x1FFFFF) << 42 | ((long) qy & 0x1FFFFF) << 21 | ((long) qz & 0x1FFFFF);
        Holder<Biome> b = cells.get(key);
        if (b == null) {
            if (cells.size() > 4096) cells.clear();
            b = caves.on(land.getNoiseBiome(qx, qy, qz), original, landAbove, qx, qy, qz);
            cells.put(key, b);
        }
        return b;
    }

    /** A place to stand (the block of the feet: {x, y, z}) in the cell column (qx, qz) in a wanted cave biome, the highest
     * one, or null (also once the search has exhausted its deterministic column probe budget on the server thread). */
    public int[] find(int qx, int qz, Predicate<Holder<Biome>> wanted) {
        if (spent >= columnBudget) return null;
        boolean was = dev.freshgenerator.hydrology.HydrologyDensity.readBuiltOnly(true);
        try {
            held = false;
            spent++;
            int[] s = findIn(qx, qz, wanted);
            if (s != null || !held) return s;
            // The probe column may hold the biome but has no place to stand: the cell columns round it, over the square the
            // probe stands for (the search steps 32 blocks; small caves of a rare biome fell between the probes - lush caves
            // 1.4 km from the spawn of seed 13579 were not found, audit 30.11).
            for (int[] o : AROUND) {
                if (spent >= columnBudget) break;
                spent++;
                s = findIn(qx + o[0], qz + o[1], wanted);
                if (s != null) return s;
            }
            return null;
        } finally {
            dev.freshgenerator.hydrology.HydrologyDensity.readBuiltOnly(was);
        }
    }
    /** Cell columns round a probe (cells of 4 blocks): two and four cells out. */
    private static final int[][] AROUND = {{2, 0}, {-2, 0}, {0, 2}, {0, -2}, {2, 2}, {2, -2}, {-2, 2}, {-2, -2},
            {4, 0}, {-4, 0}, {0, 4}, {0, -4}, {4, 2}, {4, -2}, {-4, 2}, {-4, -2}, {2, 4}, {-2, 4}, {2, -4}, {-2, -4},
            {4, 4}, {4, -4}, {-4, 4}, {-4, -4}};
    /** Whether the last column read may hold the wanted biome (its fields allow it). */
    private boolean held;
    /** Deterministic probe budget (columns checked) replacing wall-clock nanoTime so /locate biome is CPU-speed independent. */
    static final int BUDGET = 4096;
    private int spent;
    private int columnBudget = BUDGET;

    /** A search limited to the ice tiers can inspect exact hall sites as well as the native grid columns. */
    public void reserveHallSearch() { columnBudget = BUDGET * 3 / 4; }

    public net.minecraft.core.BlockPos iceHallSpot(net.minecraft.server.level.ServerLevel server, int ox, int oz,
                                                    int radius, Predicate<Holder<Biome>> wanted, int remainingChecks) {
        int hallBudget = Math.max(0, BUDGET - spent);
        int cell = dev.freshgenerator.core.CaveHalls.CELL, ci = Math.floorDiv(ox, cell), cj = Math.floorDiv(oz, cell);
        int rings = radius / cell + 1;
        for (int r = 0; r <= rings; r++) {
            for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++) {
                if (Math.max(Math.abs(di), Math.abs(dj)) != r) continue;
                if (remainingChecks <= 0 || hallBudget <= 0) return null;
                hallBudget--;
                var h = caves.iceHall(ci + di, cj + dj, wanted);
                if (h == null) continue;
                // Pillars can stand in the very centre. Choose a genuinely open floor from the carved shape.
                for (int k = 0; k < 9; k++) {
                    int x = (int)Math.round(h.x) + (k % 3 - 1) * 8, z = (int)Math.round(h.z) + (k / 3 - 1) * 8;
                    long dx = (long)x - ox, dz = (long)z - oz;
                    if (dx * dx + dz * dz > (long) radius * radius) continue;
                    int y = (int)Math.ceil(h.floor(x, z)) + 1;
                    if (h.density(x, y + 2, z, 2) >= 0 || IceLavaCraters.possibleThermal(seed, x, y, z)) continue;
                    if (remainingChecks-- <= 0 || hallBudget-- <= 0) return null;
                    var at = refine(server, new int[] {x, y, z}, wanted);
                    if (at != null) {
                        dx = (long)at.getX() - ox; dz = (long)at.getZ() - oz;
                        if (dx * dx + dz * dz <= (long)radius * radius) return at;
                    }
                }
            }
        }
        return null;
    }

    private int[] findIn(int qx, int qz, Predicate<Holder<Biome>> wanted) {
        int cx = (qx << 2) + 2, cz = (qz << 2) + 2;
        // Most columns cannot hold the wanted biome at all, and where they can only within its band of heights: told from
        // the fields of the column, before its cells (every cell of a column read cost the search its budget before it
        // came to the lush caves 1.4 km away: audit 30.11, seed 13579).
        if (!caves.may(original, qx, qz, wanted)) return null;
        // Not on the coast (before the land is read: the coast layer explores the sea there).
        double ground = terrain.at(cx, cz);
        if (ground < MARINE || UnderLayers.coastal(terrain, cx, cz)) return null;
        int[] span = caves.span(landAbove, qx, qz, wanted);
        if (span == null) return null;
        held = true;
        int baseTop = Math.min((int) Math.floor(ground) - CaveBiomes.SHALLOW, span[1] + 4);
        int tubeTop = Math.min((int) Math.floor(ground) - (CaveBiomes.TUBE_SHALLOW - 2), span[1] + 4);
        int top = caves.wantsTubes(wanted) ? Math.max(baseTop, tubeTop) : baseTop;
        int bottom = Math.max(minY + CaveDecor.DEEP_LAVA + 2, span[0] - 1);
        int qTop = Math.floorDiv(top, 4), qBottom = Math.floorDiv(bottom, 4) + 1;
        double[][] tubes = new double[16][];
        boolean[] tubeLooked = new boolean[16];
        corners.clear();
        // A place of two blocks of air only, kept while one of three is looked for in the column.
        int[] fallback = null;
        int[] shallowTubeFallback = null;
        // The wanted cells of the column, top down (every cell: a cave biome may be a single cell thick at its edge).
        for (int qy = qTop; qy >= qBottom; qy--) {
            Holder<Biome> b = cell(qx, qy, qz);
            if (!wanted.test(b) || !caves.isCave(b)) continue;
            int kind = kind(b);
            int cellTop = kind == CaveDecor.TUBES ? tubeTop : baseTop;
            // No air in the cell unless a corner of its noise cell is air (the game interpolates between them).
            if (kind != CaveDecor.TUBES && !open(qx, qy, qz)) continue;
            double[] d = new double[7];
            for (int[] o : ORDER) {
                int x = (qx << 2) + o[0], z = (qz << 2) + o[1], i = o[1] << 2 | o[0], y0 = (qy << 2) - 1;
                // The air of a lava tube is cut by the noise fill whatever the density there (HydroAquifer).
                if (kind == CaveDecor.TUBES && !tubeLooked[i]) { tubes[i] = UnderLayers.tube(landforms, field, column, x, z, true); tubeLooked[i] = true; }
                double[] tube = kind == CaveDecor.TUBES ? tubes[i] : null;
                java.util.Arrays.fill(d, Double.NaN);
                for (int y = (qy << 2) + 3; y >= qy << 2; y--) {
                    if (y + 1 > cellTop || y - 1 < bottom) continue;
                    if (state(x, y, z, tube, d, y - y0) != 0 || state(x, y + 1, z, tube, d, y + 1 - y0) != 0 || state(x, y - 1, z, tube, d, y - 1 - y0) != 1) continue;
                    if (!safe(kind, x, y, z)) continue;
                    if (!blended(x, y, z, wanted)) continue;
                    if (!blended(x, y + 1, z, wanted)) {
                        // A shallow lava tube just under TUBE_SHALLOW can have its feet strictly in lava_tubes
                        // while the head quart blends with surface rock; refine() verifies the final block biome.
                        if (kind == CaveDecor.TUBES && shallowTubeFallback == null) shallowTubeFallback = new int[]{x, y, z};
                        continue;
                    }
                    // Three blocks of air over the floor: the feet a block over it - the floor of a cave carries what the
                    // features put there after the noise (an azalea bush of a lush cave, a stalagmite, a knob of basalt),
                    // and /locate put the feet into an azalea (audit 30.11, seed 2718281828 X547 Y112 Z640).
                    if (y + 2 <= cellTop && state(x, y + 2, z, tube, d, y + 2 - y0) == 0 && blended(x, y + 2, z, wanted)) return new int[]{x, y + 1, z};
                    if (fallback == null) fallback = new int[]{x, y, z};
                }
            }
        }
        return fallback != null ? fallback : shallowTubeFallback;
    }
    /** Whether a corner of the noise cell of (qx, qy, qz) is air (the density there under zero). */
    private boolean open(int qx, int qy, int qz) {
        for (int i = 0; i < 8; i++) {
            int x = (qx + (i & 1)) << 2, y = (qy + (i >> 1 & 1)) << 2, z = (qz + (i >> 2 & 1)) << 2;
            long key = ((long) x & 0x1FFFFF) << 42 | ((long) y & 0x1FFFFF) << 21 | ((long) z & 0x1FFFFF);
            Double v = corners.get(key);
            if (v == null) { v = (double) density.sampleValue(context, x, y, z); corners.put(key, v); }
            if (v < 0) return true;
        }
        return false;
    }
    private final java.util.HashMap<Long, Double> corners = new java.util.HashMap<>();
    /** The place found, made exact by the blocks of the world (on the server thread only: the chunk is generated there if
     * it is not yet, as the teleport would): the nearest block within REFINE columns and heights where the feet and the
     * head are free of blocks and of fluid, over a floor with a full top that is no magma, in the wanted biome - or null
     * where there is none, and the search goes on. What the features put after the noise decides: the lakes that fill the
     * basins (a flooded passage, water to its roof, 30.11, seed 2718281828 X464 Y160 Z496), an azalea bush, a stalagmite. */
    public static net.minecraft.core.BlockPos refine(net.minecraft.world.level.LevelReader level, int[] spot, Predicate<Holder<Biome>> wanted) {
        if (!(level instanceof net.minecraft.server.level.ServerLevel server) || !server.getServer().isSameThread())
            return new net.minecraft.core.BlockPos(spot[0], spot[1], spot[2]);
        server.getChunk(spot[0] >> 4, spot[2] >> 4);
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int r = 0; r <= REFINE; r++)
            for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                int x = spot[0] + dx, z = spot[2] + dz;
                if ((x >> 4) != (spot[0] >> 4) || (z >> 4) != (spot[2] >> 4)) server.getChunk(x >> 4, z >> 4);
                for (int i = 0; i < 2 * REFINE + 1; i++) {
                    int y = spot[1] + (i % 2 == 0 ? i / 2 : -(i + 1) / 2);
                    if (standable(server, p, x, y, z) && wanted.test(server.getBiome(p.set(x, y, z)))) return new net.minecraft.core.BlockPos(x, y, z);
                }
            }
        return null;
    }
    /** Columns and heights a refined place may move (each way). */
    static final int REFINE = 6;
    private static boolean standable(net.minecraft.world.level.LevelReader level, net.minecraft.core.BlockPos.MutableBlockPos p, int x, int y, int z) {
        for (int dy = 0; dy <= 1; dy++) {
            p.set(x, y + dy, z);
            var s = level.getBlockState(p);
            if (!s.getFluidState().isEmpty() || !s.getCollisionShape(level, p).isEmpty()
                    || s.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)) return false;
        }
        p.set(x, y - 1, z);
        var floor = level.getBlockState(p);
        return floor.getFluidState().isEmpty() && floor.isFaceSturdy(level, p, net.minecraft.core.Direction.UP)
                && !floor.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK) && !floor.is(net.minecraft.world.level.block.Blocks.BRITTLE_ICE)
                && !floor.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW) && !floor.is(net.minecraft.world.level.block.Blocks.ICICLE);
    }

    /** Columns of a cell in the order they are tried (its middle first: a block reads the cells round it). */
    private static final int[][] ORDER = {{1, 1}, {2, 2}, {1, 2}, {2, 1}, {0, 0}, {3, 3}, {0, 3}, {3, 0}, {0, 1}, {1, 0}, {2, 0}, {0, 2},
            {3, 1}, {1, 3}, {3, 2}, {2, 3}};
    /** Ground below which the land counts as sea floor (CaveBiomes: marine). */
    private static final double MARINE = 58;

    /** 0: air, 1: rock, -1: not sure (near a wall, where the game's interpolation may differ from the field). The density
     * of the column is kept in memo[i] (NaN: not sampled yet). */
    private int state(int x, int y, int z, double[] tube, double[] memo, int i) {
        if (tube != null && y >= tube[0] && y <= tube[1]) return y < tube[0] + tube[3] ? 1 : 0;
        double d = memo[i];
        if (Double.isNaN(d)) memo[i] = d = density.sampleValue(context, x, y, z);
        return d < AIR ? 0 : d > ROCK ? 1 : -1;
    }
    /** Whether every cell a block at (x, y, z) may read its biome from (BiomeManager: the cells round x-2, y-2, z-2) is wanted. */
    private boolean blended(int x, int y, int z, Predicate<Holder<Biome>> wanted) {
        int qx = (x - 2) >> 2, qy = (y - 2) >> 2, qz = (z - 2) >> 2;
        for (int i = 0; i < 8; i++) {
            Holder<Biome> b = cell(qx + (i & 1), qy + (i >> 1 & 1), qz + (i >> 2 & 1));
            if (!wanted.test(b) || !caves.isCave(b)) return false;
        }
        return true;
    }
    /** Whether the floor at (x, z) and round it is safe to stand on in a cave of the kind (no lava, magma, boiling pool). */
    private boolean safe(int kind, int x, int y, int z) {
        if (CaveDecor.isIce(kind) && IceLavaCraters.possibleThermal(seed, x, y, z)) return false;
        for (int d = 0; d < 5; d++) {
            int nx = x + (d == 1 ? 1 : d == 2 ? -1 : 0), nz = z + (d == 3 ? 1 : d == 4 ? -1 : 0);
            if (kind == CaveDecor.MAGMA && !CaveDecor.hotFloorSafe(seed, nx, nz)) return false;
            if (kind == CaveDecor.SULFUR && CaveDecor.noise(seed, 31, nx, nz, 16) > 0.3) return false;
        }
        return true;
    }
    private int kind(Holder<Biome> b) {
        if (b.is(CaveBiomes.UPPER_ICE_CAVES)) return CaveDecor.UPPER_ICE;
        if (b.is(CaveBiomes.ICE_CAVES)) return CaveDecor.ICE;
        if (b.is(CaveBiomes.MAGMA_CAVES)) return CaveDecor.MAGMA;
        if (b.is(CaveBiomes.LAVA_TUBES)) return CaveDecor.TUBES;
        if (b.is(CaveBiomes.SULFUR_CAVES)) return CaveDecor.SULFUR;
        return CaveDecor.NONE;
    }
}

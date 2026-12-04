package dev.freshgenerator.underground;

import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.landform.CaveHallDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.util.random.WeightedList;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.BigDripleafBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.LeafLitterBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SegmentableBlock;
import net.minecraft.world.level.block.SmallDripleafBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.featuresize.TwoLayersFeatureSize;
import net.minecraft.world.level.levelgen.feature.foliageplacers.CherryFoliagePlacer;
import net.minecraft.world.level.levelgen.feature.foliageplacers.FancyFoliagePlacer;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.levelgen.feature.stateproviders.WeightedStateProvider;
import net.minecraft.world.level.levelgen.feature.treedecorators.LeaveVineDecorator;
import net.minecraft.world.level.levelgen.feature.trunkplacers.CherryTrunkPlacer;
import net.minecraft.world.level.levelgen.feature.trunkplacers.FancyTrunkPlacer;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/** The forest of the garden halls of the lush caves (CaveHalls, Kind.GARDEN; user request 01.12: "make open spaces filled with an
 * azalea forest in the caves; fill the whole space, not only the floor and the roof - it is nature, nature that has won").
 * <p>The life of the hall feeds on what comes through its thin roof - water and the roots of the forest above - and on
 * the light of its glow berries. Here, in the chunk being decorated:
 * <ul><li>the floor: moss over a soil of dirt (one to three blocks) where the floor is level, clay and mud on the shores of
 * its pools;</li>
 * <li>the forest: azalea trees of three forms - the native small azalea, an old sprawling azalea and a tall branching one,
 * vines hanging from their crowns - in groves and glades, thickest on the knolls;</li>
 * <li>the undergrowth: ferns, grass, azalea bushes, leaf litter under the crowns, firefly bushes and dripleaf by the water,
 * mushrooms in the dark corners;</li>
 * <li>the roof: the roots of the forest above (rooted dirt, hanging roots), moss, curtains of cave vines with glow berries
 * hanging deep into the hall, spore blossoms;</li>
 * <li>the walls and the pillars: moss climbing them, vines hanging down them, glow lichen.</li></ul>
 * Only blocks of the game, only where they hold (each plant on a block it survives on). Everything is a function of the
 * seed and the block; blocks are written in this chunk only, but the crowns of its trees, which reach into the next
 * chunks as the native trees do. Nothing is placed in the cells of other biomes or at the blocks of structures. */
final class CaveGardenDecor {
    private CaveGardenDecor() { }

    /** The block itself and its six face neighbours. */
    static final int[][] FACES = {{0, 0, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    /** Grid of the tree sites (one candidate per cell, jittered). */
    static final int TREE_CELL = 5;
    /** Headroom (air over the floor) the three forms of tree need. */
    static final int SMALL_ROOM = 9, SPRAWL_ROOM = 14, TALL_ROOM = 20;
    /** Rock under the carved ground within which the roof carries the roots of the forest above. */
    static final int ROOT_DEPTH = 30;
    /** Longest curtain of cave vines. */
    static final int VINE_MAX = 26;
    /** The roof of an air run open to the sky (under a skylight). */
    static final int OPEN = Integer.MAX_VALUE;
    /** Reach of the daylight round the axis of a skylight on the hall's floor (beyond its radius). */
    static final double LIGHT = 7;

    /** boxes: the structure pieces round the chunk (CaveWater.structures, 20 blocks out). */
    static void dress(WorldGenLevel level, ChunkGenerator generator, ChunkAccess chunk, int x0, int z0, int minY, long seed,
                      int[] kind, int cells, int[] ground, CaveHallDensity.Model model,
                      java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> boxes, BlockPos.MutableBlockPos p) {
        if (model == null) return;
        for (CaveHalls.Hall g : here(model, x0, z0, CaveHalls.Kind.GARDEN))
            new Hall(level, generator, chunk, x0, z0, minY, seed, kind, cells, ground, g, model.skyOpen(g), boxes, p).dress();
    }
    /** The halls of a kind whose box reaches into the chunk at x0, z0. */
    static List<CaveHalls.Hall> here(CaveHallDensity.Model model, int x0, int z0, CaveHalls.Kind kind) {
        List<CaveHalls.Hall> out = new ArrayList<>(2);
        for (CaveHalls.Hall g : model.all(x0 + 8, z0 + 8, 10))
            if (g.kind == kind && !out.contains(g) && g.maxX() >= x0 - 2 && g.minX() <= x0 + 17 && g.maxZ() >= z0 - 2 && g.minZ() <= z0 + 17) out.add(g);
        return out;
    }

    /** One hall in one chunk. */
    private static final class Hall {
        final WorldGenLevel level; final ChunkGenerator generator; final ChunkAccess chunk; final int x0, z0, minY, cells; final long seed;
        final int[] kind, ground; final CaveHalls.Hall g; final BlockPos.MutableBlockPos p;
        final int yLo, yHi;
        /** Whether the hall's skylight opened (its daylight on the floor), and the boxes of the structure pieces round the
         * chunk (nothing is set by them: a neighbour's corridor cut the rock under a plant later, audit 01.12). */
        final boolean sky;
        final java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> boxes;
        private Feature azalea;
        /** Per column: the floors and roofs of the air runs of the hall (pairs: floor block y, roof block y). */
        final int[][] runs = new int[256][];

        Hall(WorldGenLevel level, ChunkGenerator generator, ChunkAccess chunk, int x0, int z0, int minY, long seed, int[] kind, int cells,
             int[] ground, CaveHalls.Hall g, boolean sky, java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> boxes,
             BlockPos.MutableBlockPos p) {
            this.level = level; this.generator = generator; this.chunk = chunk; this.x0 = x0; this.z0 = z0; this.minY = minY; this.seed = seed;
            this.kind = kind; this.cells = cells; this.ground = ground; this.g = g; this.p = p; this.sky = sky; this.boxes = boxes;
            yLo = Math.max(minY + 1, (int) Math.floor(g.floor0) - 12);
            yHi = Math.min(minY + chunk.getHeight() - 2, (int) Math.ceil(g.top) + 4);
        }

        void dress() {
            // The air runs of the hall, column by column (a floor under, a roof over each).
            boolean any = false;
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz;
                if (g.outline(x, z) > 1.12) continue;
                runs[dz << 4 | dx] = airRuns(x, z);
                any |= runs[dz << 4 | dx].length > 0;
            }
            if (!any) return;
            soil();
            trees();
            roofs();
            walls();
            undergrowth();
        }

        // ---- reading -----------------------------------------------------------------------------------------------
        boolean inside(int x, int z) { int dx = x - x0, dz = z - z0; return dx >= 0 && dx < 16 && dz >= 0 && dz < 16; }
        BlockState get(int x, int y, int z) {
            if (y < minY || y >= minY + chunk.getHeight()) return Blocks.AIR.defaultBlockState();
            if (inside(x, z)) { LevelChunkSection s = chunk.getSection(chunk.getSectionIndex(y)); return s.getBlockState(x - x0, y & 15, z - z0); }
            return level.getBlockState(p.set(x, y, z));
        }
        void set(int x, int y, int z, BlockState s) { if (inside(x, z)) level.setBlock(p.set(x, y, z), s, 2); }
        boolean lush(int x, int y, int z) { return CaveDecor.kindAt(kind, cells, x0, z0, minY, x, y, z) == CaveDecor.LUSH; }
        /** Rock and earth the dressing may replace (not the blocks of a structure, not the hall's own soil, not the ores:
         * a seam of coal or a vein in the wall of a hall stays in sight - moss and soil laid over it hid the geology,
         * code review 01.12). */
        static boolean rock(BlockState s) {
            return s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(Blocks.GRAVEL) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT)
                    || s.is(Blocks.CALCITE) || s.is(Blocks.DRIPSTONE_BLOCK) || s.is(Blocks.SMOOTH_BASALT);
        }
        /** A full block a plant or vine may hang from or stand on (rock, ore, earth, moss). */
        static boolean firm(BlockState s) {
            return rock(s) || s.is(BlockTags.ORES) || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.CLAY) || s.is(Blocks.MUD);
        }
        /** Horizontal distance from the axis of the opened skylight (infinity without one). */
        double fromSky(double x, double z) { return sky ? g.fromSky(x, z) : Double.POSITIVE_INFINITY; }
        /** Whether a structure piece's box lies within CaveWater.LAKE_CLEAR blocks of (x, y, z). */
        boolean pieceNear(int x, int y, int z) { return !boxes.isEmpty() && CaveWater.nearPiece(boxes, x, y - 1, y + 1, z); }
        boolean nearArtificial(int x, int y, int z) {
            if (pieceNear(x, y, z)) return true;
            // The block and its six faces (the pieces of the structures are in their boxes: the features of the dungeons
            // here; 27 reads a call were a tenth of the dressing of a hall, bench 01.12).
            for (int[] d : FACES) {
                BlockState s = get(x + d[0], y + d[1], z + d[2]);
                if (s.is(BlockTags.PLANKS) || s.is(BlockTags.FENCES) || s.is(BlockTags.RAILS) || s.is(Blocks.COBWEB) || s.is(BlockTags.STONE_BRICKS)
                        || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.COBBLESTONE) || s.is(Blocks.CHEST) || s.is(Blocks.SPAWNER)) return true;
            }
            return false;
        }
        /** The air runs of a column in the hall's band: floor block and roof block of each (both solid; OPEN for the roof of
         * a run that rises to the sky through the skylight). */
        int[] airRuns(int x, int z) {
            int[] out = new int[8]; int n = 0;
            int y = yLo;
            boolean sky = fromSky(x + 0.5, z + 0.5) < CaveHalls.SKY_REACH;
            while (y <= yHi) {
                if (!get(x, y, z).isAir()) { y++; continue; }
                int a = y;
                int limit = sky ? minY + chunk.getHeight() - 1 : yHi + 40;
                while (y <= limit && get(x, y, z).isAir()) y++;
                int floor = a - 1, roof = y;
                if (sky && y > limit) roof = OPEN;
                if (floor >= yLo - 1 && !get(x, floor, z).isAir() && (roof == OPEN || !get(x, roof, z).isAir())) {
                    if (n + 2 > out.length) out = java.util.Arrays.copyOf(out, out.length * 2);
                    out[n++] = floor; out[n++] = roof;
                }
            }
            return java.util.Arrays.copyOf(out, n);
        }
        double u(int salt, int x, int y, int z) { return CaveDecor.unit(seed ^ salt * 0x9E3779B97F4A7C15L, x, y, z); }
        double noise(int salt, double x, double z, double period) { return CaveDecor.noise(seed, salt, x, z, period); }
        boolean waterBeside(int x, int y, int z) {
            for (Direction d : Direction.Plane.HORIZONTAL) if (get(x + d.getStepX(), y, z + d.getStepZ()).getFluidState().is(FluidTags.WATER)) return true;
            return get(x, y - 1, z).getFluidState().is(FluidTags.WATER);
        }

        // ---- the floor: soil and shores ----------------------------------------------------------------------------------
        void soil() {
            for (int c = 0; c < 256; c++) {
                int[] r = runs[c]; if (r == null) continue;
                int x = x0 + (c & 15), z = z0 + (c >> 4);
                for (int k = 0; k < r.length; k += 2) {
                    int f = r[k], top = r[k + 1];
                    if (!lush(x, f + 1, z) || top != OPEN && top - f < 3) continue;
                    BlockState floor = get(x, f, z);
                    if (!rock(floor) || nearArtificial(x, f + 1, z)) continue;
                    boolean shore = waterBeside(x, f + 1, z) || waterBeside(x, f, z);
                    double v = u(1, x, f, z);
                    if (shore) {
                        // Shores: clay and mud the water laid, moss where they dried.
                        set(x, f, z, v < 0.4 ? Blocks.CLAY.defaultBlockState() : v < 0.65 ? Blocks.MUD.defaultBlockState() : Blocks.MOSS_BLOCK.defaultBlockState());
                        continue;
                    }
                    // A step of the floor (open beside the floor block): bare moss on rock, no soil.
                    boolean step = false;
                    for (Direction d : Direction.Plane.HORIZONTAL) if (get(x + d.getStepX(), f, z + d.getStepZ()).isAir()) { step = true; break; }
                    // Under the skylight the floor lies in the daylight: grass over it, moss in the twilight beyond.
                    boolean lit = fromSky(x + 0.5, z + 0.5) < g.skyR + LIGHT;
                    set(x, f, z, (lit ? Blocks.GRASS_BLOCK : Blocks.MOSS_BLOCK).defaultBlockState());
                    if (step) continue;
                    // Soil under the moss: one to three blocks of dirt (the humus of the forest).
                    int depth = 1 + (int) (2.99 * (0.5 + 0.5 * noise(2, x, z, 9)));
                    for (int d = 1; d <= depth; d++) {
                        BlockState under = get(x, f - d, z);
                        if (!rock(under)) break;
                        set(x, f - d, z, Blocks.DIRT.defaultBlockState());
                    }
                }
            }
        }

        // ---- the forest --------------------------------------------------------------------------------------------------
        void trees() {
            int i0 = Math.floorDiv(x0, TREE_CELL), i1 = Math.floorDiv(x0 + 15, TREE_CELL);
            int j0 = Math.floorDiv(z0, TREE_CELL), j1 = Math.floorDiv(z0 + 15, TREE_CELL);
            for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
                long h = GradientNoise.mix(seed ^ GradientNoise.mix(i * 0x632BE59BD9B4E019L + j * 0x85157AF5L + 0xA2A1EAL));
                int x = i * TREE_CELL + (int) ((h >>> 8) % TREE_CELL), z = j * TREE_CELL + (int) ((h >>> 20) % TREE_CELL);
                // Trees stand in the domes, not in the passages at their edge (a crown would close a passage).
                if (!inside(x, z) || g.outline(x, z) > 0.95) continue;
                // Groves and glades: the forest thickens on the knolls (the cone of fallen roof) and thins by the walls.
                double grove = 0.5 + 0.45 * noise(3, x, z, 40) + 0.25 * Math.max(0, 1 - g.fromCone(x, z)) - 0.35 * Math.max(0, g.outline(x, z) - 0.75) / 0.25
                        + 0.35 * Math.max(0, 1 - fromSky(x, z) / (g.skyR + 3 * LIGHT));
                if (((h >>> 32) & 0xffff) / 65536.0 >= grove) continue;
                int[] r = runs[(z - z0) << 4 | (x - x0)];
                if (r == null) continue;
                for (int k = 0; k < r.length; k += 2) {
                    int f = r[k], room = r[k + 1] == OPEN ? 64 : r[k + 1] - f - 1;
                    BlockState floor = get(x, f, z);
                    if (room < SMALL_ROOM - 3 || !lush(x, f + 1, z) || !(floor.is(Blocks.MOSS_BLOCK) || floor.is(Blocks.DIRT) || floor.is(Blocks.GRASS_BLOCK))) continue;
                    if (nearArtificial(x, f + 1, z)) continue;
                    double pick = ((h >>> 48) & 0xffff) / 65536.0;
                    // The old sprawling azalea only where its limbs and crown have room: its trunk placer goes on through
                    // rock (a limb and its leaves beyond a pillar or a pendant, review 01.12).
                    boolean wide = room >= SPRAWL_ROOM && spread(x, f, z);
                    Feature tree = room >= TALL_ROOM && pick < 0.28 ? TALL : wide && pick < 0.62 ? SPRAWL : room >= SMALL_ROOM ? nativeAzalea() : null;
                    BlockPos at = new BlockPos(x, f + 1, z);
                    if (tree == null || !tree.place(level, generator, RandomSource.create(h ^ seed), at)) {
                        // No tree fits: an azalea bush.
                        if (get(x, f + 1, z).isAir()) set(x, f + 1, z, (pick < 0.4 ? Blocks.FLOWERING_AZALEA : Blocks.AZALEA).defaultBlockState());
                    }
                    break;
                }
            }
        }

        // ---- the roof: roots, moss, curtains of vines, spore blossoms --------------------------------------------------------
        void roofs() {
            for (int c = 0; c < 256; c++) {
                int[] r = runs[c]; if (r == null) continue;
                int x = x0 + (c & 15), z = z0 + (c >> 4);
                for (int k = 0; k < r.length; k += 2) {
                    int f = r[k], top = r[k + 1], air = top - f - 1;
                    if (top == OPEN || air < 3 || !lush(x, top - 1, z)) continue;
                    BlockState roof = get(x, top, z);
                    if (!rock(roof) || nearArtificial(x, top - 1, z)) continue;
                    boolean roots = ground[c] - top < ROOT_DEPTH && noise(4, x, z, 11) > -0.05;
                    if (roots) {
                        set(x, top, z, Blocks.ROOTED_DIRT.defaultBlockState());
                        if (u(5, x, top, z) < 0.45 && get(x, top - 1, z).isAir()) { set(x, top - 1, z, Blocks.HANGING_ROOTS.defaultBlockState()); continue; }
                    } else if (noise(6, x, z, 9) > -0.15) set(x, top, z, Blocks.MOSS_BLOCK.defaultBlockState());
                    if (!get(x, top - 1, z).isAir()) continue;
                    // Curtains of cave vines: thick in bands, a few strands elsewhere; deep into the hall, clear of the floor.
                    double curtain = noise(7, x, z, 13);
                    double v = u(8, x, top, z);
                    if (v < (curtain > 0.22 ? 0.42 : 0.035)) {
                        int len = 2 + (int) (u(9, x, top, z) * Math.min(VINE_MAX, air * 0.8));
                        caveVine(x, top - 1, z, Math.min(len, air - 2));
                    } else if (v > 0.985 && get(x, top, z).is(Blocks.MOSS_BLOCK)) set(x, top - 1, z, Blocks.SPORE_BLOSSOM.defaultBlockState());
                }
            }
        }
        void caveVine(int x, int y, int z, int len) {
            for (int i = 0; i < len; i++) {
                if (!get(x, y - i, z).isAir() || !get(x, y - i - 1, z).isAir()) { len = i; break; }
            }
            for (int i = 0; i < len; i++) {
                boolean berries = u(10, x, y - i, z) < 0.24;
                BlockState b = i == len - 1 ? Blocks.CAVE_VINES.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE, 25)
                        : Blocks.CAVE_VINES_PLANT.defaultBlockState();
                set(x, y - i, z, b.setValue(CaveVines.BERRIES, berries));
            }
        }

        // ---- the walls and pillars: moss, vines, lichen ------------------------------------------------------------------
        void walls() {
            for (int c = 0; c < 256; c++) {
                int[] r = runs[c]; if (r == null) continue;
                int x = x0 + (c & 15), z = z0 + (c >> 4);
                for (int k = 0; k < r.length; k += 2) {
                    int f = r[k], top = r[k + 1] == OPEN ? yHi : r[k + 1];
                    for (int y = top - 1; y > f; y--) {
                        if (!get(x, y, z).isAir() || !lush(x, y, z)) continue;
                        // Nothing by the pieces of a structure (a shaft through the hall cut the wall a moss or a vine held to:
                        // the walls were set without the check the rest of the dressing makes, code review 01.12). By the
                        // boxes of the pieces: every block of every wall read seven times was too dear for the serial step.
                        if (pieceNear(x, y, z)) continue;
                        for (Direction d : Direction.Plane.HORIZONTAL) {
                            int wx = x + d.getStepX(), wz = z + d.getStepZ();
                            if (!inside(wx, wz)) continue;
                            BlockState w = get(wx, y, wz);
                            if (!rock(w)) continue;
                            double m = noise(11, wx + 0.35 * y, wz - 0.35 * y, 8);
                            if (m > 0.0) set(wx, y, wz, Blocks.MOSS_BLOCK.defaultBlockState());
                            else if (u(12, x, y, z) < 0.05) lichen(x, y, z);
                        }
                        // Vines down the walls from high up (the moss and rock of the wall hold them).
                        if (y - f > 6 && u(13, x, y, z) < 0.018) wallVine(x, y, z, f);
                    }
                }
            }
        }
        void lichen(int x, int y, int z) {
            if (!get(x, y, z).isAir()) return;
            BlockState l = Blocks.GLOW_LICHEN.defaultBlockState();
            boolean any = false;
            for (Direction d : Direction.values()) {
                if (d == Direction.DOWN || !inside(x + d.getStepX(), z + d.getStepZ())) continue;
                if (!firm(get(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ()))) continue;
                l = l.setValue(MultifaceBlock.getFaceProperty(d), true); any = true;
            }
            if (any) set(x, y, z, l);
        }
        void wallVine(int x, int y, int z, int floor) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int wx = x + d.getStepX(), wz = z + d.getStepZ();
                if (!inside(wx, wz) || !firm(get(wx, y, wz))) continue;
                BlockState v = Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(d), true);
                int len = 3 + (int) (u(14, x, y, z) * 12);
                for (int i = 0; i < len && y - i > floor + 1; i++) {
                    if (!get(x, y - i, z).isAir() || !firm(get(wx, y - i, wz)) || pieceNear(x, y - i, z)) return;
                    set(x, y - i, z, v);
                }
                return;
            }
        }

        // ---- the undergrowth -----------------------------------------------------------------------------------------------
        void undergrowth() {
            for (int c = 0; c < 256; c++) {
                int[] r = runs[c]; if (r == null) continue;
                int x = x0 + (c & 15), z = z0 + (c >> 4);
                for (int k = 0; k < r.length; k += 2) {
                    int f = r[k], y = f + 1;
                    if (!get(x, y, z).isAir() || !lush(x, y, z) || nearArtificial(x, y, z)) continue;
                    BlockState floor = get(x, f, z);
                    boolean soil = floor.is(Blocks.MOSS_BLOCK) || floor.is(Blocks.DIRT) || floor.is(Blocks.ROOTED_DIRT) || floor.is(Blocks.GRASS_BLOCK);
                    if (r[k + 1] != OPEN && r[k + 1] - f < 3) continue;
                    boolean wetSoil = floor.is(Blocks.CLAY) || floor.is(Blocks.MUD);
                    if (!soil && !wetSoil) continue;
                    boolean water = waterBeside(x, y, z) || waterBeside(x, f, z);
                    boolean canopy = leavesAbove(x, y, z, 12);
                    boolean lit = fromSky(x + 0.5, z + 0.5) < g.skyR + LIGHT;
                    double v = u(15, x, y, z), dense = 0.5 + 0.5 * noise(16, x, z, 17);
                    boolean tall = get(x, y + 1, z).isAir();
                    if (water) {
                        if (v < 0.16 && floor.is(Blocks.CLAY) || v < 0.10 && floor.is(Blocks.MOSS_BLOCK)) dripleaf(x, y, z);
                        else if (v < 0.24 && tall) BigDripleafBlock.placeWithRandomHeight(level, RandomSource.create(seed ^ (long) x * 341873128712L ^ (long) z * 132897987541L ^ y), p.set(x, y, z).immutable(), Direction.Plane.HORIZONTAL.getRandomDirection(RandomSource.create(seed + x * 31L + z)));
                        else if (v < 0.34 && soil) set(x, y, z, Blocks.FIREFLY_BUSH.defaultBlockState());
                        else if (v < 0.52 && soil) set(x, y, z, Blocks.MOSS_CARPET.defaultBlockState());
                        continue;
                    }
                    if (!soil) continue;
                    if (canopy && v < 0.30) {
                        int amount = 1 + (int) (u(17, x, y, z) * 3.99);
                        set(x, y, z, Blocks.LEAF_LITTER.defaultBlockState().setValue(SegmentableBlock.AMOUNT, amount)
                                .setValue(LeafLitterBlock.FACING, Direction.Plane.HORIZONTAL.getRandomDirection(RandomSource.create(seed ^ x * 7L ^ z * 13L))));
                        continue;
                    }
                    if (lit) {
                        // The daylight under the skylight: ferns and grass grow tall and thick.
                        if (v < 0.18 && tall) DoublePlantBlock.placeAt(level, Blocks.LARGE_FERN.defaultBlockState(), p.set(x, y, z), 2);
                        else if (v < 0.42) set(x, y, z, Blocks.FERN.defaultBlockState());
                        else if (v < 0.52 && tall) DoublePlantBlock.placeAt(level, Blocks.TALL_GRASS.defaultBlockState(), p.set(x, y, z), 2);
                        else if (v < 0.72) set(x, y, z, Blocks.SHORT_GRASS.defaultBlockState());
                        else if (v < 0.78) set(x, y, z, Blocks.FLOWERING_AZALEA.defaultBlockState());
                        continue;
                    }
                    double w = v / Math.max(0.2, dense);
                    if (w < 0.16) set(x, y, z, Blocks.FERN.defaultBlockState());
                    else if (w < 0.30) set(x, y, z, Blocks.SHORT_GRASS.defaultBlockState());
                    else if (w < 0.36 && tall) DoublePlantBlock.placeAt(level, Blocks.LARGE_FERN.defaultBlockState(), p.set(x, y, z), 2);
                    else if (w < 0.40 && tall) DoublePlantBlock.placeAt(level, Blocks.TALL_GRASS.defaultBlockState(), p.set(x, y, z), 2);
                    else if (w < 0.46) set(x, y, z, Blocks.AZALEA.defaultBlockState());
                    else if (w < 0.50) set(x, y, z, Blocks.FLOWERING_AZALEA.defaultBlockState());
                    else if (w < 0.64) set(x, y, z, Blocks.MOSS_CARPET.defaultBlockState());
                    else if (w < 0.67 && !canopy && dark(x, y, z)) set(x, y, z, (u(18, x, y, z) < 0.6 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM).defaultBlockState());
                }
            }
        }
        void dripleaf(int x, int y, int z) {
            if (!get(x, y + 1, z).isAir()) return;
            Direction facing = Direction.Plane.HORIZONTAL.getRandomDirection(RandomSource.create(seed ^ x * 31L ^ z * 17L));
            BlockState lower = Blocks.SMALL_DRIPLEAF.defaultBlockState().setValue(SmallDripleafBlock.FACING, facing).setValue(SmallDripleafBlock.HALF, DoubleBlockHalf.LOWER);
            set(x, y, z, lower);
            set(x, y + 1, z, lower.setValue(SmallDripleafBlock.HALF, DoubleBlockHalf.UPPER));
        }
        /** Room for a sprawling crown round (x, z) over the floor f: the roof at least 12 blocks up within 6 blocks, no
         * pillar within 7, not by the wall. */
        boolean spread(int x, int f, int z) {
            if (g.outline(x, z) > 0.85 || g.fromPillar(x, z) < 7) return false;
            for (int q = 0; q < 8; q++) {
                double a = q * Math.PI / 4;
                double roof = g.roof(x + 6 * Math.cos(a), z + 6 * Math.sin(a));
                if (roof - f < 12) return false;
            }
            return true;
        }
        /** The native azalea tree of this world's registry (minecraft:azalea_tree). */
        Feature nativeAzalea() {
            if (azalea == null) azalea = level.registryAccess().lookupOrThrow(Registries.FEATURE).getOptional(Identifier.withDefaultNamespace("azalea_tree")).orElse(SPRAWL);
            return azalea;
        }
        boolean leavesAbove(int x, int y, int z, int reach) {
            for (int d = 1; d <= reach; d++) { BlockState s = get(x, y + d, z); if (s.is(BlockTags.LEAVES)) return true; if (!s.isAir() && !s.is(BlockTags.LOGS)) return false; }
            return false;
        }
        /** A nook: rock close round the block on three sides (mushrooms keep to the dark corners). */
        boolean dark(int x, int y, int z) {
            int n = 0;
            for (Direction d : Direction.Plane.HORIZONTAL) for (int r = 1; r <= 2; r++) if (!get(x + d.getStepX() * r, y, z + d.getStepZ() * r).isAir()) { n++; break; }
            return n >= 3;
        }
    }

    // ---- the trees -------------------------------------------------------------------------------------------------------
    /** An old azalea: a short trunk that splits into sprawling bent limbs under a wide flat crown, vines hanging from it. */
    static final Feature SPRAWL = new TreeFeature.Builder(BlockStateProvider.of(Blocks.OAK_LOG),
            new CherryTrunkPlacer(5, 2, 1, UniformInt.of(2, 3), UniformInt.of(2, 4), UniformInt.of(-4, -3), UniformInt.of(-1, 0)),
            leaves(), new CherryFoliagePlacer(ConstantInt.of(4), ConstantInt.of(0), ConstantInt.of(4), 0.25f, 0.5f, 0.2f, 0.35f),
            new TwoLayersFeatureSize(1, 0, 2), BlockStateProvider.holderOf(Blocks.ROOTED_DIRT))
            .decorators(List.of(new LeaveVineDecorator(0.18f))).build();
    /** A tall azalea reaching for the dome: a branching trunk with clusters of leaves at its limbs. */
    static final Feature TALL = new TreeFeature.Builder(BlockStateProvider.of(Blocks.OAK_LOG), new FancyTrunkPlacer(9, 6, 0), leaves(),
            new FancyFoliagePlacer(ConstantInt.of(2), ConstantInt.of(3), 4), new TwoLayersFeatureSize(0, 0, 0, OptionalInt.of(4)),
            BlockStateProvider.holderOf(Blocks.ROOTED_DIRT))
            .decorators(List.of(new LeaveVineDecorator(0.25f))).build();
    private static WeightedStateProvider leaves() {
        return new WeightedStateProvider(WeightedList.<BlockState>builder()
                .add(Blocks.AZALEA_LEAVES.defaultBlockState(), 3).add(Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState(), 1));
    }
}

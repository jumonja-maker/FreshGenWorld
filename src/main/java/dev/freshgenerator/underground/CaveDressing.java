package dev.freshgenerator.underground;

import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;

/** The ordinary caves of the current world dressed by the place they lie in (user 30.11: "the caves are empty, no
 * stalagmites, no lianas, no earth slides - just open passages"). The native cave features only dress the cells of their
 * own biomes, and most cells of the caves carry the biome of the land above. Here, with the blocks of the game only:
 * <ul><li>speleothems where water seeps through the rock - stalactites from the roofs, stalagmites under them, now and
 * then a column - thick in the karst, common in humid land, none in the dry or frozen lands;</li>
 * <li>under living soil the roots of the plants above hang from the roofs of shallow caves (rooted dirt, hanging roots),
 * and under warm humid forest long strands of cave vines;</li>
 * <li>glow lichen in patches on the damp walls and roofs, more by water;</li>
 * <li>at a mouth open to the sky: grass, ferns, soil, coarse dirt and gravel on its lit floor (sand in the deserts,
 * gravel in the cold), vines down its lit walls in humid warm land, and the soil washed in from it spread over the floors
 * of the passages round it - an earth slide thinning out within a few blocks;</li>
 * <li>in high halls: blocks fallen from the roof and gravel on the floor; moss and clay on the shores of the cave lakes;
 * cobwebs in the corners of narrow dead passages;</li>
 * <li>in the karst: flowstone (calcite) streaks on the walls, dripstone rock round the roots of the stalactites.</li></ul>
 * Nothing in the cells of the dressed biomes (hot, ice, sulfur, tubes, deep dark) or of the native lush and dripstone
 * caves, nothing by the blocks of a structure, in a lava tube or in the throat of a swallow hole. Every choice is a
 * function of the seed and the block; blocks are written only inside the chunk. */
final class CaveDressing {
    private CaveDressing() { }

    /** Depth under the open surface from which speleothems grow and from which lichen covers walls; deepest roots and
     * cave vines (tree roots reach a few tens of metres into fissured rock). */
    static final int DRIP_DEPTH = 8, LICHEN_DEPTH = 10, ROOT_DEPTH = 20, VINE_DEPTH = 26;
    /** Rock over the top of the hot bottom that stays dry (UnderLayers.hotTop; its cells reach 4 blocks over it). */
    static final int HEAT = 12;

    /** Whether a hot or sulfur cell of the chunk lies at (x, y, z), a cell beside it or one or two cells under it. */
    static boolean nearHot(int[] kind, int cells, int x0, int z0, int minY, int x, int y, int z) {
        for (int dy = 0; dy >= -8; dy -= 4) for (int d = 0; d < 5; d++) {
            int nx = x + (d == 1 ? 4 : d == 2 ? -4 : 0), nz = z + (d == 3 ? 4 : d == 4 ? -4 : 0);
            if (nx < x0 || nx > x0 + 15 || nz < z0 || nz > z0 + 15) continue;
            int k = CaveDecor.kindAt(kind, cells, x0, z0, minY, nx, y + dy, nz);
            if (k == CaveDecor.MAGMA || k == CaveDecor.SULFUR) return true;
        }
        return false;
    }
    /** Reach of the soil washed in from a mouth along the floors round it (blocks), and its height range about the mouth's floor. */
    static final int SLIDE_REACH = 5, SLIDE_DROP = 8, SLIDE_RISE = 2;
    /** Margin of the ring of columns read for the mouths round the chunk. */
    private static final int M = SLIDE_REACH;

    static void dress(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, int lo, int hi, int[] surface, int[] ground, HydroField field,
                      UnderLayers layers, CaveDecor.Cols cols, long seed, int[] kind, boolean[] decorAllowed, int cells, int minY,
                      boolean[] tubed, boolean[] throat, BlockPos.MutableBlockPos p) {
        if (hi <= lo) return;
        Ctx ctx = new Ctx(level, chunk, x0, z0, p, decorAllowed, cells);
        Place at = new Place();
        at.seed = seed;
        at.mouths = mouths(level, field, x0, z0, surface, ground, p);
        at.hasMouths = false;
        for (int mv : at.mouths) if (mv != Integer.MIN_VALUE) { at.hasMouths = true; break; }
        // Sections without air hold nothing to dress: passed over whole.
        int bottom = chunk.getMinY(), sections = chunk.getSectionsCount();
        boolean[] airy = new boolean[sections];
        for (int i = 0; i < airy.length; i++) airy[i] = CaveDecor.mayAir(chunk.getSection(i));
        // The cells of the special caves, cells by the hot bottom or a sulfur plume (nearHot), and cells with CAVE_DECOR disabled.
        boolean[] skip = new boolean[16 * cells];
        for (int cy = 0; cy < cells; cy++) for (int cz = 0; cz < 4; cz++) for (int cx = 0; cx < 4; cx++) {
            int i = (cy * 4 + cz) * 4 + cx;
            skip[i] = kind[i] != CaveDecor.NONE
                    || (decorAllowed != null && !decorAllowed[i])
                    || nearHot(kind, cells, x0, z0, minY, x0 + cx * 4, minY + cy * 4, z0 + cz * 4);
        }
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int c = dz << 4 | dx, x = x0 + dx, z = z0 + dz;
            if (tubed != null && tubed[c] || throat != null && throat[c]) continue;
            at.column(cols.setting[c], cols.wet[c], layers.karst(x, z), ctx.get(x, surface[c] - 1, z), surface[c], ground[c]);
            // Over the hot bottom the rock is dry and hot: nothing wet grows within HEAT blocks of its top.
            int yTop = Math.min(Math.min(hi, Math.max(surface[c], ground[c])), bottom + (sections << 4) - 1);
            int yBot = Math.max(Math.max(lo, cols.dry[c]), bottom);
            for (int y = yTop; y >= yBot; ) {
                int si = (y - bottom) >> 4, base = bottom + (si << 4);
                if (!airy[si]) { y = base - 1; continue; }
                LevelChunkSection sec = chunk.getSection(si);
                for (int stop = Math.max(base, yBot); y >= stop; y--) {
                    if (!sec.getBlockState(dx, y - base, dz).isAir()) continue;
                    int cy = (y - minY) >> 2;
                    if (cy < 0 || cy >= cells || skip[(cy * 4 + (dz >> 2)) * 4 + (dx >> 2)]) continue;
                    dressAir(ctx, at, x, y, z, x0, z0);
                }
            }
        }
    }

    /** The place of the column being dressed. */
    private static final class Place {
        long seed;
        int[] mouths;
        boolean hasMouths;
        boolean arid, cold, warmHumid, tropical, humid, karst, rooted;
        double wet, dripBase;
        int surface, ground;
        void column(HydroClimate.Setting s, double wet, double karstField, BlockState soil, int surface, int ground) {
            arid = s == HydroClimate.Setting.DESERT || s == HydroClimate.Setting.BADLANDS;
            cold = s == HydroClimate.Setting.ARCTIC;
            warmHumid = s == HydroClimate.Setting.TEMPERATE || s == HydroClimate.Setting.TROPICAL || s == HydroClimate.Setting.WETLAND;
            tropical = s == HydroClimate.Setting.TROPICAL || s == HydroClimate.Setting.WETLAND;
            humid = warmHumid || s == HydroClimate.Setting.BOREAL || s == HydroClimate.Setting.ALPINE;
            karst = !arid && !cold && karstField > UnderLayers.KARST - 0.02;
            this.wet = wet; this.surface = surface; this.ground = ground;
            // Living soil over the column: the roots of its plants reach the roofs of shallow caves.
            rooted = !arid && !cold && (soil.is(Blocks.GRASS_BLOCK) || soil.is(Blocks.PODZOL) || soil.is(Blocks.MYCELIUM)
                    || soil.is(Blocks.ROOTED_DIRT) || soil.is(Blocks.MOSS_BLOCK) || soil.is(Blocks.MUD));
            // Speleothems: karst, humid, else few; never in the dry or frozen lands.
            dripBase = arid || cold ? 0 : karst ? 0.14 : humid ? 0.06 : 0.02;
            if (wet < -0.25) dripBase *= 0.4;
        }
    }

    /** The dressing of one air block of an ordinary cave (the first rule that takes it). */
    private static void dressAir(Ctx ctx, Place at, int x, int y, int z, int x0, int z0) {
        long seed = at.seed;
        int depth = at.surface - y;
        boolean lit = y >= at.surface;
        // Inside the ground of its column (a cave, or a mouth or pit below the general ground).
        if (lit && y >= at.ground - 2) return;
        BlockState up = ctx.get(x, y + 1, z), down = ctx.get(x, y - 1, z);
        boolean roof = ctx.rock(x, y + 1, z), floor = ctx.rock(x, y - 1, z);
        double u = CaveDecor.unit(seed ^ 0xD3E55L, x, y, z);
        // 1. Speleothems from the roof (and a stalagmite under them).
        if (roof && !lit && depth >= DRIP_DEPTH && at.dripBase > 0 && ctx.isNatural(up)) {
            double cluster = smooth(-0.15, 0.3, CaveDecor.noise(seed, 51, x + 0.6 * y, z - 0.6 * y, 18));
            if (u < at.dripBase * cluster && !ctx.nearArtificial(x, y, z)) { speleothems(ctx, seed, x, y, z, up); return; }
        }
        // 2. Strands of cave vines under warm humid cover.
        // Underground tree roots (rooted_dirt + 3D <family>_root + hanging_roots) are grown strictly top-down
        // by UndergroundRootSolver from actual living surface trees during VEGETAL_DECORATION (zero treeless roots).
        if (roof && at.rooted && at.warmHumid && !lit && depth >= 2 && depth <= VINE_DEPTH
                && (up.is(BlockTags.BASE_STONE_OVERWORLD) || up.is(BlockTags.DIRT))
                && CaveDecor.noise(seed, 55, x, z, 7) > -0.05 && !ctx.nearArtificial(x, y, z)) {
            double fade = 1 - (double) depth / (VINE_DEPTH + 4);
            if (u < (at.tropical ? 0.3 : 0.12) * fade && ctx.allowedRange(x, y - 6, y + 1, z)) {
                ctx.set(x, y + 1, z, Blocks.MOSS_BLOCK.defaultBlockState());
                caveVine(ctx, seed, x, y, z);
                return;
            }
        }
        // 3. The floor: soil and plants at a lit mouth, the soil washed in round it, fallen blocks in high halls,
        // moss by the cave lakes.
        // Nothing by the blocks of a structure (the fences of a mineshaft kept their old connections beside new blocks:
        // audit 30.11, seed 2718281828).
        if (floor && ctx.isNatural(down)) {
            if (lit) { if (!ctx.nearArtificial(x, y, z)) mouthFloor(ctx, seed, x, y, z, down, at.arid, at.cold, at.humid); return; }
            int slide = at.hasMouths ? slide(at.mouths, x - x0, y - 1, z - z0) : -1;
            if (slide >= 0 && !ctx.nearArtificial(x, y, z) && slideFloor(ctx, seed, x, y, z, down, slide, at.arid, at.cold)) return;
            if (at.humid && u < 0.55 && shore(ctx, x, y, z)) {
                if ((down.is(BlockTags.BASE_STONE_OVERWORLD) || down.is(Blocks.DIRT) || down.is(Blocks.GRAVEL)) && !ctx.nearArtificial(x, y, z)) {
                    double v = CaveDecor.unit(seed ^ 0x5409L, x, y, z);
                    ctx.set(x, y - 1, z, v < 0.6 ? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.CLAY.defaultBlockState());
                    if (v < 0.25) ctx.set(x, y, z, Blocks.MOSS_CARPET.defaultBlockState());
                }
                return;
            }
            int room = ctx.airUp(x, y, z, 14);
            if (room >= 10 && depth >= 10 && !ctx.nearArtificial(x, y, z)) {
                if (down.is(BlockTags.BASE_STONE_OVERWORLD) && CaveDecor.noise(seed, 53, x, z, 9) > 0.32 && ctx.rock(x, y - 2, z))
                    ctx.set(x, y - 1, z, Blocks.GRAVEL.defaultBlockState());
                if (u < 0.02) { ctx.set(x, y, z, rubble(seed, x, y, z, at.humid, y < 0)); return; }
            }
            // A lone stalagmite where drops fall from a wet roof out of sight.
            if (depth >= DRIP_DEPTH && at.dripBase > 0 && u < at.dripBase * 0.08 && room >= 3 && !ctx.nearArtificial(x, y, z)) {
                stalagmite(ctx, x, y, z, 1 + (int) (CaveDecor.unit(seed ^ 0x57A6L, x, y, z) * 2.5), room);
                return;
            }
        }
        // 4. Vines down the lit walls of a mouth in humid warm land.
        if (lit) { if (at.warmHumid && u < 0.35 && !ctx.nearArtificial(x, y, z)) vine(ctx, x, y, z); return; }
        // 5. Glow lichen on damp walls and roofs.
        if (!at.arid && !at.cold && depth >= LICHEN_DEPTH && u < 0.4) {
            double patch = CaveDecor.noise(seed, 52, x + 0.5 * y, z - 0.5 * y, 11) + (at.karst ? 0.08 : 0) + 0.25 * Math.max(0, at.wet);
            if (patch > 0.36 && !ctx.nearArtificial(x, y, z)) { lichen(ctx, x, y, z); return; }
        }
        // 6. Flowstone on the walls of the karst.
        if (at.karst && depth >= DRIP_DEPTH && CaveDecor.noise(seed, 54, x + 0.1 * y, z - 0.1 * y, 5) > 0.34 && !ctx.nearArtificial(x, y, z))
            flowstone(ctx, x, y, z);
        // 7. Cobwebs in the roof corners of narrow dead passages.
        if (roof && depth >= 16 && u > 0.994 && ctx.walls(x, y, z) >= 3) ctx.set(x, y, z, Blocks.COBWEB.defaultBlockState());
    }

    // ---- mouths and the soil washed in from them ----------------------------------------------------------------------

    /** The floor of each mouth round the chunk (the open surface 3 blocks or more under the ground of the drainage model,
     * so the bottom of a shaft, pit or entrance; MIN_VALUE elsewhere), over the chunk and a margin of M columns. */
    private static int[] mouths(WorldGenLevel level, HydroField field, int x0, int z0, int[] surface, int[] ground, BlockPos.MutableBlockPos p) {
        int w = 16 + 2 * M;
        int[] m = new int[w * w];
        java.util.Arrays.fill(m, Integer.MIN_VALUE);
        HydroField.Column column = new HydroField.Column();
        for (int dz = -M; dz < 16 + M; dz++) for (int dx = -M; dx < 16 + M; dx++) {
            boolean inside = dx >= 0 && dx < 16 && dz >= 0 && dz < 16;
            int s, g;
            if (inside) { s = surface[dz << 4 | dx]; g = ground[dz << 4 | dx]; }
            else { s = CaveDecor.openSurface(level, x0 + dx, z0 + dz, p); g = Geology.ground(level, field, column, x0 + dx, z0 + dz); }
            if (s < g - 2) m[(dz + M) * w + dx + M] = s - 1;
        }
        return m;
    }
    /** Distance (blocks, Chebyshev) from the floor block at chunk-local (dx, y, dz) to the nearest mouth whose floor lies
     * at most SLIDE_RISE under it and SLIDE_DROP over it, or -1 when none within SLIDE_REACH. */
    private static int slide(int[] mouths, int dx, int y, int dz) {
        int w = 16 + 2 * M;
        for (int r = 1; r <= SLIDE_REACH; r++)
            for (int j = -r; j <= r; j++) for (int i = -r; i <= r; i++) {
                if (Math.max(Math.abs(i), Math.abs(j)) != r) continue;
                int f = mouths[(dz + j + M) * w + dx + i + M];
                if (f != Integer.MIN_VALUE && y <= f + SLIDE_RISE && y >= f - SLIDE_DROP) return r;
            }
        return -1;
    }
    /** The floor of a passage d blocks from a mouth: soil and stones washed in, thinning out with the distance. */
    private static boolean slideFloor(Ctx ctx, long seed, int x, int y, int z, BlockState floor, int d, boolean arid, boolean cold) {
        if (!(floor.is(BlockTags.BASE_STONE_OVERWORLD) || floor.is(Blocks.GRAVEL) || floor.is(Blocks.DIRT))) return false;
        double v = CaveDecor.unit(seed ^ 0x511DEL, x, y, z) + 0.25 * CaveDecor.noise(seed, 57, x, z, 4);
        if (v > 1.05 - 0.17 * d) return false;
        double n = CaveDecor.noise(seed, 56, x, z, 6);
        BlockState top = arid ? (n > -0.1 ? Blocks.SAND.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState())
                : cold ? Blocks.GRAVEL.defaultBlockState()
                : n > 0.22 ? Blocks.GRAVEL.defaultBlockState() : n > -0.05 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.DIRT.defaultBlockState();
        if ((top.is(Blocks.SAND) || top.is(Blocks.GRAVEL)) && !ctx.rock(x, y - 2, z)) top = Blocks.COARSE_DIRT.defaultBlockState();
        ctx.set(x, y - 1, z, top);
        return true;
    }
    /** The floor of a mouth open to the sky: soil and stones washed in, grass and ferns in the light; sand in the deserts,
     * gravel in the cold. */
    private static void mouthFloor(Ctx ctx, long seed, int x, int y, int z, BlockState floor, boolean arid, boolean cold, boolean humid) {
        if (!(floor.is(BlockTags.BASE_STONE_OVERWORLD) || floor.is(Blocks.GRAVEL) || floor.is(Blocks.DIRT))) return;
        double n = CaveDecor.noise(seed, 56, x, z, 6), u = CaveDecor.unit(seed ^ 0x6074L, x, y, z);
        BlockState top;
        if (arid) top = n > -0.1 ? Blocks.SAND.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
        else if (cold) top = n > 0.1 ? Blocks.GRAVEL.defaultBlockState() : null;
        else top = n > 0.3 ? Blocks.GRAVEL.defaultBlockState() : n > 0.12 ? Blocks.COARSE_DIRT.defaultBlockState()
                : humid ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.DIRT.defaultBlockState();
        if (top == null) return;
        // Sand and gravel only on rock that holds them.
        if ((top.is(Blocks.SAND) || top.is(Blocks.GRAVEL)) && !ctx.rock(x, y - 2, z)) top = Blocks.COARSE_DIRT.defaultBlockState();
        ctx.set(x, y - 1, z, top);
        if (top.is(Blocks.GRASS_BLOCK)) {
            if (ctx.get(x, y - 2, z).is(BlockTags.BASE_STONE_OVERWORLD)) ctx.set(x, y - 2, z, Blocks.DIRT.defaultBlockState());
            if (u < 0.30) ctx.set(x, y, z, Blocks.SHORT_GRASS.defaultBlockState());
            else if (u < 0.42) ctx.set(x, y, z, Blocks.FERN.defaultBlockState());
        }
    }

    // ---- speleothems -------------------------------------------------------------------------------------------------

    /** A stalactite from the roof over (x, y, z) - its root rock turned to dripstone now and then - and the stalagmite the
     * drops build under it on the floor; where the room is low they meet in a column. */
    private static void speleothems(Ctx ctx, long seed, int x, int y, int z, BlockState root) {
        if (TerrainSupport.unsupportedCeiling(ctx.level, ctx.chunk, new BlockPos(x, y + 1, z))) return;
        int run = ctx.airDown(x, y, z, 24);
        if (run < 3) return;
        int floorY = y - run;   // the block under the air run
        // Check whole multi-block speleothem range before writing a single block when per-biome filter is active
        if (!ctx.allowedRange(x, floorY + 1, y + 1, z)) return;
        double a = CaveDecor.unit(seed ^ 0x57A1L, x, y, z), b = CaveDecor.unit(seed ^ 0x57A2L, x, y, z);
        if (root.is(BlockTags.BASE_STONE_OVERWORLD) && a < 0.45) ctx.set(x, y + 1, z, Blocks.DRIPSTONE_BLOCK.defaultBlockState());
        boolean floor = run < 24 && ctx.rock(x, floorY, z) && natural(ctx.get(x, floorY, z));
        if (floor && run <= 6 && b < 0.22) {
            // A column: the stalactite and the stalagmite meet.
            int down = run / 2 + run % 2, upLen = run - down;
            column(ctx, x, y, z, down, Direction.DOWN, true);
            column(ctx, x, floorY + 1, z, upLen, Direction.UP, true);
            return;
        }
        int n = Math.min(1 + (int) (a * (run >= 9 ? 4 : run >= 6 ? 3 : 2)), run - 2);
        if (n < 1) return;
        column(ctx, x, y, z, n, Direction.DOWN, false);
        if (floor && b < 0.65) {
            int m = Math.min(1 + (int) (b * 3), run - n - 1);
            if (m >= 1) column(ctx, x, floorY + 1, z, m, Direction.UP, false);
        }
    }
    private static void stalagmite(Ctx ctx, int x, int y, int z, int len, int room) {
        int m = Math.min(len, room - 1);
        if (m >= 1 && ctx.allowedRange(x, y, y + m - 1, z)) column(ctx, x, y, z, m, Direction.UP, false);
    }
    /** A speleothem of len blocks from (x, y, z) towards its tip (down from a roof, up from a floor), with the thickness the
     * game gives it (PointedDripstoneBlock): base, middle, frustum, tip (tip_merge where it meets another). */
    private static void column(Ctx ctx, int x, int y, int z, int len, Direction tip, boolean merge) {
        BlockState d = Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION, tip);
        int step = tip == Direction.DOWN ? -1 : 1;
        for (int i = 0; i < len; i++) {
            int yy = y + i * step;
            if (!ctx.get(x, yy, z).isAir()) return;
            ctx.set(x, yy, z, d.setValue(SpeleothemBlock.THICKNESS, thickness(i, len, merge)));
        }
    }
    /** Thickness of block i (0 at the root) of a speleothem of len blocks, as the game computes it from its neighbours
     * (PointedDripstoneBlock: the tip, the frustum behind it, the base at the root, the middle between). */
    static SpeleothemThickness thickness(int i, int len, boolean merge) {
        int fromTip = len - 1 - i;
        return fromTip == 0 ? (merge ? SpeleothemThickness.TIP_MERGE : SpeleothemThickness.TIP)
                : fromTip == 1 ? SpeleothemThickness.FRUSTUM : i == 0 ? SpeleothemThickness.BASE : SpeleothemThickness.MIDDLE;
    }

    // ---- plants and the rest ------------------------------------------------------------------------------------------

    /** A strand of cave vines down from the roof over (x, y, z): 2 to 7 blocks, leaving two blocks of air under it, a few
     * with glow berries. */
    private static void caveVine(Ctx ctx, long seed, int x, int y, int z) {
        int run = ctx.airDown(x, y, z, 10);
        int len = Math.min(2 + (int) (CaveDecor.unit(seed ^ 0xC7E5L, x, y, z) * 6), run - 2);
        if (len < 1 || !ctx.allowedRange(x, y - len + 1, y + 1, z)) return;
        for (int i = 0; i < len; i++) {
            boolean berries = CaveDecor.unit(seed ^ 0xBE7L, x, y - i, z) < 0.12;
            BlockState b = i == len - 1 ? Blocks.CAVE_VINES.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE, 25)
                    : Blocks.CAVE_VINES_PLANT.defaultBlockState();
            ctx.set(x, y - i, z, b.setValue(CaveVines.BERRIES, berries));
        }
    }
    /** Glow lichen in an air block, on the rock faces of its walls and roof (none on the floor, as the game's own) - only
     * on rock of this chunk: a neighbour places its part of a structure after this chunk is dressed, and a mineshaft
     * corridor cut the rock a lichen held to (audit 30.11, seed 2718281828 X366 Y-40 Z512). */
    private static void lichen(Ctx ctx, int x, int y, int z) {
        BlockState l = Blocks.GLOW_LICHEN.defaultBlockState();
        boolean any = false;
        for (Direction d : Direction.values()) {
            if (d == Direction.DOWN || !ctx.inside(x + d.getStepX(), z + d.getStepZ()) || !ctx.rock(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ())) continue;
            if (!natural(ctx.get(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ()))) return;
            l = l.setValue(MultifaceBlock.getFaceProperty(d), true);
            any = true;
        }
        if (any) ctx.set(x, y, z, l);
    }
    /** Vines on a rock wall round a lit air block, hanging down while the wall goes on (up to six blocks); on walls of this
     * chunk only (lichen). */
    private static void vine(Ctx ctx, int x, int y, int z) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int wx = x + d.getStepX(), wz = z + d.getStepZ();
            if (!ctx.inside(wx, wz) || !ctx.rock(wx, y, wz) || !natural(ctx.get(wx, y, wz))) continue;
            BlockState v = Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(d), true);
            for (int i = 0; i < 6; i++) {
                int yy = y - i;
                if (!ctx.get(x, yy, z).isAir() || !ctx.rock(wx, yy, wz) || !natural(ctx.get(wx, yy, wz))) return;
                ctx.set(x, yy, z, v);
            }
            return;
        }
    }
    /** A block fallen from the roof of a high hall. */
    private static BlockState rubble(long seed, int x, int y, int z, boolean humid, boolean deep) {
        double v = CaveDecor.unit(seed ^ 0x2BB1EL, x, y, z);
        if (deep) return v < 0.6 ? Blocks.COBBLED_DEEPSLATE.defaultBlockState() : Blocks.TUFF.defaultBlockState();
        return v < 0.45 ? Blocks.COBBLESTONE.defaultBlockState() : v < 0.7 && humid ? Blocks.MOSSY_COBBLESTONE.defaultBlockState()
                : Blocks.ANDESITE.defaultBlockState();
    }
    /** Flowstone: the stone walls round a karst passage streaked with calcite. */
    private static void flowstone(Ctx ctx, int x, int y, int z) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int wx = x + d.getStepX(), wz = z + d.getStepZ();
            if (!ctx.inside(wx, wz)) continue;
            BlockState s = ctx.get(wx, y, wz);
            if (s.is(BlockTags.BASE_STONE_OVERWORLD) && !s.is(Blocks.DEEPSLATE) && !s.is(Blocks.TUFF)) ctx.set(wx, y, wz, Blocks.CALCITE.defaultBlockState());
        }
    }
    /** Whether the air block at (x, y, z) over a floor lies on the shore of a cave lake: water beside it, or beside its
     * floor - the water of a lake stands level with the floor of its shore (CaveWater: no water faces air beside it), so
     * looked for at the height of the air alone the shores of the lakes were never found (code review 01.12). */
    private static boolean shore(Ctx ctx, int x, int y, int z) {
        for (Direction d : Direction.Plane.HORIZONTAL)
            if (ctx.get(x + d.getStepX(), y, z + d.getStepZ()).getFluidState().is(FluidTags.WATER)
                    || ctx.get(x + d.getStepX(), y - 1, z + d.getStepZ()).getFluidState().is(FluidTags.WATER)) return true;
        return false;
    }

    /** Rock and earth of the world - the blocks a decoration may lean on or replace (not the blocks of a structure). */
    static boolean natural(BlockState s) {
        return s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.DIRT) || s.is(Blocks.GRAVEL) || s.is(Blocks.SAND) || s.is(Blocks.CLAY)
                || s.is(Blocks.CALCITE) || s.is(Blocks.DRIPSTONE_BLOCK) || s.is(Blocks.SMOOTH_BASALT)
                || s.is(BlockTags.ORES) || s.is(BlockTags.TERRACOTTA) || s.is(Blocks.SANDSTONE) || s.is(Blocks.RED_SANDSTONE);
    }
    /** The blocks of the structures (mineshafts, strongholds, dungeons, cities, workings). */
    private static boolean artificial(BlockState s) {
        Block b = s.getBlock();
        return s.is(BlockTags.PLANKS) || s.is(BlockTags.FENCES) || s.is(BlockTags.RAILS) || s.is(BlockTags.STONE_BRICKS) || s.is(BlockTags.WOOL)
                || b == Blocks.COBWEB || b == Blocks.SPAWNER || b == Blocks.CHEST || b == Blocks.MOSSY_COBBLESTONE || b == Blocks.COBBLESTONE
                || b == Blocks.DEEPSLATE_TILES || b == Blocks.CRACKED_DEEPSLATE_TILES || b == Blocks.DEEPSLATE_BRICKS || b == Blocks.CRACKED_DEEPSLATE_BRICKS
                || b == Blocks.POLISHED_DEEPSLATE || b == Blocks.REINFORCED_DEEPSLATE || b == Blocks.COBBLED_DEEPSLATE || b == Blocks.TORCH || b == Blocks.WALL_TORCH;
    }

    static double smooth(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    /** The blocks of the chunk being dressed (and of its neighbours, read through the region where a rule looks across). */
    private static final class Ctx {
        final WorldGenLevel level; final ChunkAccess chunk; final LevelChunkSection[] sections; final int x0, z0, minY, maxY; final BlockPos.MutableBlockPos p;
        final boolean[] decorAllowed; final int cells;
        final java.util.IdentityHashMap<Block, Boolean> artCache = new java.util.IdentityHashMap<>(32);
        final java.util.IdentityHashMap<Block, Boolean> natCache = new java.util.IdentityHashMap<>(32);
        Ctx(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, BlockPos.MutableBlockPos p, boolean[] decorAllowed, int cells) {
            this.level = level; this.chunk = chunk; this.sections = chunk.getSections();
            this.x0 = x0; this.z0 = z0; this.minY = chunk.getMinY(); this.maxY = minY + chunk.getHeight(); this.p = p;
            this.decorAllowed = decorAllowed; this.cells = cells;
        }
        boolean allowedRange(int x, int yLo, int yHi, int z) {
            if (decorAllowed == null) return true;
            for (int y = yLo; y <= yHi; y++) {
                if (!CaveDecor.allowedAt(decorAllowed, cells, x0, z0, minY, x, y, z)) return false;
            }
            return true;
        }
        boolean inside(int x, int z) { int dx = x - x0, dz = z - z0; return (dx | dz) >= 0 && dx < 16 && dz < 16; }
        BlockState get(int x, int y, int z) {
            if (y < minY || y >= maxY) return Blocks.AIR.defaultBlockState();
            int dx = x - x0, dz = z - z0;
            if ((dx | dz) >= 0 && dx < 16 && dz < 16) return sections[(y - minY) >> 4].getBlockState(dx, y & 15, dz);
            return level.getBlockState(p.set(x, y, z));
        }
        /** Rock (neither air, fluid nor replaceable). Across the border only the cobwebs ask (walls): read there directly -
         * a ring of the neighbours' rock read for every chunk (5 000-20 000 reads in the serial decoration step) served them
         * alone (code review 01.12). */
        boolean rock(int x, int y, int z) { return CaveWater.solid(get(x, y, z)); }
        void set(int x, int y, int z, BlockState s) { if (inside(x, z)) level.setBlock(p.set(x, y, z), s, 2); }
        int airDown(int x, int y, int z, int max) { int n = 0; while (n < max && get(x, y - n, z).isAir()) n++; return n; }
        int airUp(int x, int y, int z, int max) { int n = 0; while (n < max && get(x, y + n, z).isAir()) n++; return n; }
        int walls(int x, int y, int z) { int n = 0; for (Direction d : Direction.Plane.HORIZONTAL) if (rock(x + d.getStepX(), y, z + d.getStepZ())) n++; return n; }
        boolean isNatural(BlockState s) {
            if (s.isAir()) return false;
            Block b = s.getBlock();
            Boolean cached = natCache.get(b);
            if (cached != null) return cached;
            boolean v = natural(s);
            natCache.put(b, v);
            return v;
        }
        boolean isArtificial(BlockState s) {
            if (s.isAir()) return false;
            Block b = s.getBlock();
            Boolean cached = artCache.get(b);
            if (cached != null) return cached;
            boolean v = artificial(s);
            artCache.put(b, v);
            return v;
        }
        boolean nearArtificial(int x, int y, int z) {
            for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++)
                if (isArtificial(get(x + dx, y + dy, z + dz))) return true;
            return false;
        }
    }
}

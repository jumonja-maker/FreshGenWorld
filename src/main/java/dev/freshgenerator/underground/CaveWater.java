package dev.freshgenerator.underground;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import dev.freshgenerator.landform.LandformDensity;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.material.Fluids;

/** The water of the caves of the current world (user 30.11: "the pools still look like a tank standing out of the wall",
 * "I saw no underground rivers with waterfalls"). The noise fill keeps the caves dry above the deep lava (HydroAquifer):
 * the native aquifer gave every cell of its grid its own level, and a passage crossing into a lower cell ended its water
 * in a vertical face, walled in by CavePools. Here the water stands only where the rock holds it:
 * <ul><li>lakes in the basins of the cave floors - the water rises from a low point of a floor through the voids the
 * noise left (CaveVoids), across the borders of the chunks, as long as the rock holds it; the shore follows the cave;
 * mud, clay or gravel on the bottom;</li>
 * <li>seeps: under a river or lake of the surface a few blocks over a cave roof, the water drips through the rock and falls
 * from the roof as a thin waterfall that runs on along the floor;</li>
 * <li>springs: in the wet rock, water runs out of a wall over the floor of a passage and down it.</li></ul>
 * The lakes are decided from the voids of the noise, which no decoration changes, so every chunk of a basin finds the same
 * lake whichever is decorated first; the seeps and springs are written in their own chunk only. A no-op where the climate
 * is dry (deserts, badlands) or in the hot, sulfur, deep and tube caves. */
final class CaveWater {
    private CaveWater() { }

    /** Deepest a lake stands (from the lowest point of its bed to its surface), the most its surface rises over the floor
     * it is found from, the most water one lake holds, and the rock between the ground and the water of a lake. */
    static final int LAKE_DEPTH = 10, LAKE_RISE = 8, LAKE_VOLUME = 2500, LAKE_COVER = 5;
    /** Share of the wet cave ground where hollows hold lakes (a field over about 160 blocks). */
    static final double LAKE_GATE = -0.25;
    /** Blocks a chunk may look at while it finds its lakes: a bound on the work of the serial decoration step. */
    static final int LAKE_WORK = 60_000;
    /** Rock between the bed of a river or lake and a cave roof that drips under it, and the most seeps of a chunk (the
     * caves of the current world lie deep: within 16 blocks of a bed a seep stood in none of 256 chunks, seed 42). */
    static final int SEEP_MIN = 3, SEEP_MAX = 40, SEEPS = 2;
    /** Chance that a chunk of wet cave rock holds a spring in a wall, and the most of a chunk. */
    static final double SPRING_CHANCE = 0.4;
    static final int SPRINGS = 1;

    /** Lakes in the basins of the cave floors found in the chunk at x0, z0, filled across the borders of its neighbours
     * (user 30.11: "the underground lakes are small - make them across the chunk borders"). A basin is the void the noise
     * left (CaveVoids) under a level: from a low point of a floor the water rises block by block and takes every void
     * below its level that it reaches, as long as the lake stays within the 3 x 3 chunks round this one (their blocks may
     * be written), under the ground, out of the hot, sulfur, tube and deep cells, over the dry rock of the hot bottom and
     * away from structures, no deeper than LAKE_DEPTH and no larger than LAKE_VOLUME. The last level it reached is the
     * lake: every void block of it below that level is water, so no water faces air beside or under it, whichever chunk
     * holds it. Every chunk of a basin finds its lake from the same voids (the decorations of the neighbours do not change
     * them), so the lakes do not depend on the order of generation: the first chunk fills the basin, the others find it
     * filled, and a chunk whose 3 x 3 chunks hold more of the basin raises it to the same level whenever it comes. Air a
     * feature cut into the rock after the noise (a dungeon, a geode, a working of the deep dark) stops a lake, as do lava
     * (a lava lake or spring of the game: the water never touches it) and voids not known (a chunk generated by an earlier
     * build). boxes: the structure pieces round the chunk (structures), voids: the voids of the 3 x 3 chunks (CaveVoids). */
    static void lakes(WorldGenLevel level, int x0, int z0, int lo, int[] surface, CaveDecor.Cols cols, long seed,
                      int[] kind, int cells, int minY, HydroField field, UnderLayers layers, LandformDensity.World landforms,
                      dev.freshgenerator.landform.CaveHallDensity.Model halls, java.util.List<BoundingBox> boxes, CaveVoids.Source voids,
                      BlockPos.MutableBlockPos p) {
        Basins b = null;
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int c = dz << 4 | dx;
            HydroClimate.Setting s = cols.setting[c];
            if (s == HydroClimate.Setting.DESERT || s == HydroClimate.Setting.BADLANDS) continue;
            // The dry field keeps its hollows dry, but for the garden halls of the lush caves (CaveHalls): their pools
            // are the water the forest lives on. Only inside a garden hall (not in the lush rock round it, review 01.12).
            boolean gate = cols.wet[c] >= LAKE_GATE;
            if (!gate && !garden(halls, x0 + dx, z0 + dz)) continue;
            if (b == null) {
                b = new Basins(level, field, layers, landforms, x0, z0, minY, lo, kind, cells, seed, boxes, cols.craters, voids, p);
                // The voids of this chunk are not known (generated by an earlier build): no lake from it.
                if (!b.known) return;
            }
            int x = x0 + dx, z = z0 + dz, top = surface[c] - LAKE_COVER, low = Math.max(lo, cols.dry[c]);
            boolean inGarden = garden(halls, x, z);
            for (int a = top; a > low + 1 && b.work < LAKE_WORK; a--) {
                // a: a void over rock in the noise, lower than the floors round it (the water gathers there first).
                if (!b.voidAt(x, a, z) || b.voidAt(x, a - 1, z) || b.lower(x, a, z) || b.done(x, a, z)) continue;
                b.fill(x, a, z, inGarden);
            }
        }
        // A bank inside this chunk samples the four neighbouring faces. A pool whose
        // lowest floor is just outside the chunk used to appear after the bank was
        // planted. Resolve those seeds before dressing the garden. The 14-block
        // garden span plus this one-block apron fits inside the 16-block halo.
        if (b == null || halls == null || halls.all(x0 + 8, z0 + 8, 10).stream()
                .noneMatch(h -> h.kind == dev.freshgenerator.core.CaveHalls.Kind.GARDEN)) return;
        for (int side = 0; side < 4; side++) for (int i = 0; i < 16; i++) {
            int x = x0 + (side < 2 ? i : side == 2 ? -1 : 16);
            int z = z0 + (side >= 2 ? i : side == 0 ? -1 : 16);
            if (!garden(halls, x, z)) continue;
            var setting = field.model().setting(HydroModel.nodeAt(x, z));
            if (setting == HydroClimate.Setting.DESERT || setting == HydroClimate.Setting.BADLANDS) continue;
            int low = Math.max(lo, (int) Math.ceil(layers.hotTop(x, z, layers.geothermal(landforms, x, z))) + CaveDressing.HEAT);
            int top = (int) Math.floor(field.terrainAt(x, z)) - LAKE_COVER;
            for (int a = top; a > low + 1 && b.work < LAKE_WORK; a--) {
                if (!b.voidAt(x, a, z) || b.voidAt(x, a - 1, z) || b.lower(x, a, z) || b.done(x, a, z)) continue;
                if (CaveGardenDecor.inGardenHall(halls, x, a, z)) b.fill(x, a, z, true);
            }
        }
    }

    /** The basins round one chunk: the voids of the 3 x 3 chunks round it, the blocks read and written through the region. */
    static final class Basins {
        static final int W = 48, ROCK = 0, OPEN = 1, STOP = 2;
        static final int[] NX = {1, -1, 0, 0, 0, 0}, NY = {0, 0, 0, 0, -1, 1}, NZ = {0, 0, 1, -1, 0, 0};
        final WorldGenLevel level; final HydroField field; final UnderLayers layers; final LandformDensity.World landforms;
        final int x0, z0, wx0, wz0, minY, lo, cells; final int[] kind; final long seed; final BlockPos.MutableBlockPos p;
        final CaveVoids.Snap[] snaps = new CaveVoids.Snap[9];
        final ChunkAccess[] chunks = new ChunkAccess[9];
        final int maxY;
        final boolean known;
        /** Per column of the window: the lowest height of the wet rock over the hot bottom and the ground (not read yet: MIN_VALUE). */
        final int[] dry = new int[W * W], ground = new int[W * W];
        /** Per column of the window: whether its top water freezes (the arctic of the drainage model; 0 not read yet, 1 no,
         * 2 yes) - by the column of each block, not of the seed: a lake across the border of the arctic froze or not by
         * the chunk that filled it (code review 01.12). */
        final byte[] frozen = new byte[W * W];
        final java.util.List<BoundingBox> boxes;
        final java.util.List<IceLavaCraters.Crater> craters;
        final IntOpenHashSet done = new IntOpenHashSet();
        int work;

        Basins(WorldGenLevel level, HydroField field, UnderLayers layers, LandformDensity.World landforms, int x0, int z0, int minY, int lo,
               int[] kind, int cells, long seed, java.util.List<BoundingBox> boxes, java.util.List<IceLavaCraters.Crater> craters, CaveVoids.Source voids, BlockPos.MutableBlockPos p) {
            this.craters = craters;
            this.level = level; this.field = field; this.layers = layers; this.landforms = landforms; this.x0 = x0; this.z0 = z0;
            this.minY = minY; this.maxY = minY + (cells << 2); this.lo = lo; this.kind = kind; this.cells = cells; this.seed = seed; this.boxes = boxes; this.p = p;
            wx0 = x0 - 16; wz0 = z0 - 16;
            boolean region = level instanceof WorldGenRegion;
            for (int j = 0; j < 3; j++) for (int i = 0; i < 3; i++) {
                int cx = (x0 >> 4) - 1 + i, cz = (z0 >> 4) - 1 + j;
                snaps[j * 3 + i] = voids.get(cx, cz);
                if (region) chunks[j * 3 + i] = level.getChunk(cx, cz);
            }
            known = snaps[4] != null;
            java.util.Arrays.fill(dry, Integer.MIN_VALUE);
        }
        int cell(int x, int y, int z) { return (x - wx0) | ((z - wz0) << 6) | ((y - minY) << 12); }
        int cx(int c) { return wx0 + (c & 63); }
        int cz(int c) { return wz0 + ((c >>> 6) & 63); }
        int cy(int c) { return minY + (c >>> 12); }

        CaveVoids.Snap snap(int x, int z) {
            int i = (x - wx0) >> 4, j = (z - wz0) >> 4;
            return i < 0 || i > 2 || j < 0 || j > 2 ? null : snaps[j * 3 + i];
        }
        /** Whether (x, y, z) was void after the noise (false where that is not known). */
        boolean voidAt(int x, int y, int z) { CaveVoids.Snap s = snap(x, z); return s != null && s.open(x, y, z); }
        /** Whether a floor beside the void (x, y, z) lies lower: the water of this floor runs off there. */
        boolean lower(int x, int y, int z) {
            for (int d = 0; d < 4; d++) if (voidAt(x + NX[d], y, z + NZ[d]) && voidAt(x + NX[d], y - 1, z + NZ[d])) return true;
            return false;
        }
        boolean done(int x, int y, int z) { return done.contains(cell(x, y, z)); }

        private BlockState blockAt(int i, int j, int x, int y, int z) {
            ChunkAccess ch = chunks[j * 3 + i];
            if (ch != null && y >= minY && y < maxY)
                return ch.getSection((y - minY) >> 4).getBlockState(x & 15, y & 15, z & 15);
            return level.getBlockState(p.set(x, y, z));
        }

        int at(int x, int y, int z) {
            int i = (x - wx0) >> 4, j = (z - wz0) >> 4;
            if (i < 0 || i > 2 || j < 0 || j > 2) return STOP;
            CaveVoids.Snap s = snaps[j * 3 + i];
            if (s == null) return STOP;
            BlockState now = blockAt(i, j, x, y, z);
            if (now.getFluidState().is(Fluids.LAVA)) return STOP;
            if (s.open(x, y, z)) return OPEN;
            return now.isAir() ? STOP : ROCK;
        }
        /** Whether the top water of column (x, z) of the window freezes: the arctic of the drainage model there. */
        boolean freezes(int x, int z) {
            int w = (x - wx0) + W * (z - wz0);
            if (frozen[w] == 0)
                frozen[w] = (byte) (field.model().setting(HydroModel.nodeAt(x, z)) == HydroClimate.Setting.ARCTIC ? 2 : 1);
            return frozen[w] == 2;
        }
        /** Whether the void block (x, y, z) may be under water. */
        boolean allowed(int x, int y, int z) {
            // One block of the window is kept for the walls of the lake.
            if (x <= wx0 || x >= wx0 + W - 1 || z <= wz0 || z >= wz0 + W - 1 || y <= lo) return false;
            int w = (x - wx0) + W * (z - wz0);
            if (dry[w] == Integer.MIN_VALUE) {
                dry[w] = (int) Math.ceil(layers.hotTop(x, z, layers.geothermal(landforms, x, z))) + CaveDressing.HEAT;
                ground[w] = (int) Math.floor(field.terrainAt(x, z));
            }
            if (y < dry[w] || y > ground[w] - LAKE_COVER || IceCraterDecor.thermal(craters, x, y, z)) return false;
            int k = kind(x, y, z);
            if (k == CaveDecor.MAGMA || k == CaveDecor.SULFUR || k == CaveDecor.TUBES || k == CaveDecor.DEEP) return false;
            // No lake by a structure: a piece a neighbour places later cuts its air beside the water (a mineshaft corridor
            // of the next chunk opened a lake on its clay floor: audit 30.11, seed 2718281828 X-273 Y4 Z1738).
            return boxes.isEmpty() || !nearPiece(boxes, x, y, y, z);
        }
        int kind(int x, int y, int z) {
            if (x >= x0 && x < x0 + 16 && z >= z0 && z < z0 + 16) {
                if (chunks[4] != null) return CaveDecor.kindOf(chunks[4].getBiome(x, y, z));
                return CaveDecor.kindAt(kind, cells, x0, z0, minY, x, y, z);
            }
            return CaveDecor.kindOf(level.getBiome(x, y, z));
        }

        /** The lake of the floor under the void (sx, sy, sz), filled if one holds there. */
        void fill(int sx, int sy, int sz, boolean boundedSpan) {
            IntArrayList body = new IntArrayList(), up = new IntArrayList();
            IntOpenHashSet in = new IntOpenHashSet();
            int start = cell(sx, sy, sz);
            if (!allowed(sx, sy, sz)) { done.add(start); return; }
            body.add(start); in.add(start);
            int top = sy, low = sy, head = 0, valid = 0, validTop = Integer.MIN_VALUE;
            int minX = sx, maxX = sx, minZ = sz, maxZ = sz;
            grow:
            while (true) {
                // Every void the water reaches at this level: beside and under the water, and what lies just over it for
                // the next level.
                while (head < body.size()) {
                    int c = body.getInt(head++), x = cx(c), y = cy(c), z = cz(c);
                    for (int d = 0; d < 6; d++) {
                        int nx = x + NX[d], ny = y + NY[d], nz = z + NZ[d], n = cell(nx, ny, nz);
                        if (in.contains(n)) continue;
                        work++;
                        int a = at(nx, ny, nz);
                        if (a == STOP) break grow;
                        if (a == ROCK) continue;
                        if (ny > top) { up.add(n); continue; }
                        if (!allowed(nx, ny, nz)) break grow;
                        if (boundedSpan) {
                            if (nx < minX) minX = nx;
                            if (nx > maxX) maxX = nx;
                            if (nz < minZ) minZ = nz;
                            if (nz > maxZ) maxZ = nz;
                            // Inside garden halls, keep every pool within span <= 14 so every overlapping chunk's
                            // 48x48 window reaches the exact same final water level before CaveGardenDecor plants trees.
                            if (maxX - minX > 14 || maxZ - minZ > 14) break grow;
                        }
                        in.add(n); body.add(n);
                        low = Math.min(low, ny);
                        if (body.size() > LAKE_VOLUME || top - low + 1 > LAKE_DEPTH) break grow;
                    }
                }
                // A level is a lake only whole and within the limits: the blocks over the water that the last rise took were
                // accepted without the checks of the spread (audit 03.12: a lake of 11 under a limit of 10, and more than
                // LAKE_VOLUME in a shaft with sheer walls) - then the lake is the level below.
                if (body.size() > LAKE_VOLUME || top - low + 1 > LAKE_DEPTH) break;
                valid = body.size(); validTop = top;
                if (top - sy + 1 >= LAKE_RISE) break;
                // A block higher: the voids just over the water join it. None: the void is full to its roof.
                top++;
                boolean rose = false;
                for (int i = 0; i < up.size(); i++) {
                    int n = up.getInt(i);
                    if (in.contains(n)) continue;
                    int ux = cx(n), uz = cz(n);
                    if (!allowed(ux, top, uz)) break grow;
                    if (boundedSpan) {
                        if (ux < minX) minX = ux;
                        if (ux > maxX) maxX = ux;
                        if (uz < minZ) minZ = uz;
                        if (uz > maxZ) maxZ = uz;
                        if (maxX - minX > 14 || maxZ - minZ > 14) break grow;
                    }
                    in.add(n); body.add(n); rose = true;
                }
                up.clear();
                if (!rose) break;
            }
            if (validTop == Integer.MIN_VALUE) {
                // No lake at the level of this floor: neither on the floor round it at the same height.
                for (int i = 0; i < body.size(); i++) { int c = body.getInt(i); if (cy(c) == sy) done.add(c); }
                return;
            }
            // Reject tiny isolated rock micro-bubbles (< 6 blocks) and completely sealed pockets with no cave headroom above.
            int openHeadroom = 0;
            if (valid >= 6) {
                for (int i = 0; i < valid; i++) {
                    int c = body.getInt(i);
                    if (cy(c) == validTop && voidAt(cx(c), validTop + 1, cz(c))) {
                        if (++openHeadroom >= 2) break;
                    }
                }
            }
            if (valid < 6 || openHeadroom < 2) {
                for (int i = 0; i < valid; i++) done.add(body.getInt(i));
                return;
            }
            IntOpenHashSet lake = new IntOpenHashSet(valid * 2);
            for (int i = 0; i < valid; i++) { lake.add(body.getInt(i)); done.add(body.getInt(i)); }
            BlockState water = Blocks.WATER.defaultBlockState(), ice = Blocks.ICE.defaultBlockState();
            for (int i = 0; i < valid; i++) {
                int c = body.getInt(i), x = cx(c), y = cy(c), z = cz(c);
                // An ice cave keeps its lake frozen whole, whichever chunk fills it: the ice caves froze the water of their own
                // chunk only, and a lake a neighbour filled later stayed liquid there (a seam of ice and water along the
                // border, review 01.12). The cell of each block decides; the top of a lake in the arctic freezes by the
                // column of each block (not of the seed: a lake across the border of the arctic was frozen or open by the
                // chunk that filled it).
                boolean iceCell = CaveDecor.isIce(kind(x, y, z));
                BlockState now = level.getBlockState(p.set(x, y, z)), w = iceCell || y == validTop && freezes(x, z) ? ice : water;
                // The frozen top of a lower lake that this one raised (the same basin filled from a narrower window before)
                // is under the water now: water, not a sheet of ice inside the lake (code review 01.12).
                if (IceDecor.nativeIceFeature(now)) continue;
                if (w == ice && IceDecor.brittleAbove(level, x, y, z, p)) w = water;
                p.set(x, y, z);
                if (now.is(Blocks.ICE) && w == water) { level.setBlock(p, water, 2); continue; }
                // A block standing in the lake (a stalagmite, a fallen block, a trunk) stays, wet where it can be. The plants
                // a neighbour decorated before put in the hollow drown - its moss carpets, ferns, bushes, the lower half of a
                // tall plant (with its upper half): the same lake whichever chunk comes first (review 01.12).
                if (now.isAir()) level.setBlock(p, w, 2);
                else if (drowns(now)) {
                    if (now.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && now.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                            && level.getBlockState(p.set(x, y + 1, z)).is(now.getBlock()) && !lake.contains(cell(x, y + 1, z)))
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                    level.setBlock(p.set(x, y, z), w, 2);
                }
                else if (now.hasProperty(BlockStateProperties.WATERLOGGED)) { if (!now.getValue(BlockStateProperties.WATERLOGGED)) level.setBlock(p, now.setValue(BlockStateProperties.WATERLOGGED, true), 2); }
                else if (now.getFluidState().isEmpty() && (now.canBeReplaced() || now.getCollisionShape(level, p).isEmpty())) level.setBlock(p, w, 2);
                // The bottom of a lake: the silt of still water on the rock (mud in the shallows, clay deeper, gravel here and there).
                if (lake.contains(cell(x, y - 1, z))) continue;
                BlockState bed = level.getBlockState(p.set(x, y - 1, z));
                boolean ground = bed.is(BlockTags.BASE_STONE_OVERWORLD) || bed.is(Blocks.DIRT) || bed.is(Blocks.GRAVEL)
                        || bed.is(Blocks.MOSS_BLOCK) || bed.is(Blocks.GRASS_BLOCK) || bed.is(Blocks.ROOTED_DIRT);
                if (ground || bed.is(Blocks.MUD)) {
                    double u = CaveDecor.unit(seed ^ 0x1A4EL, x, y - 1, z), nz = CaveDecor.noise(seed, 42, x, z, 7);
                    // Gravel only where rock bears it (a thin floor over another passage).
                    boolean borne = solid(level.getBlockState(p.set(x, y - 2, z)));
                    BlockState silt = nz > 0.25 && borne ? Blocks.GRAVEL.defaultBlockState() : validTop - y >= 1 && u < 0.55 ? Blocks.CLAY.defaultBlockState()
                            : u < 0.35 ? Blocks.MUD.defaultBlockState() : null;
                    // The mud of the shallows of a lower lake turns to clay when a higher one deepens the water over it, never
                    // back: the bottom is that of the highest lake whichever chunk came first (code review 01.12).
                    if (silt != null && (ground || silt.is(Blocks.CLAY))) level.setBlock(p.set(x, y - 1, z), silt, 2);
                }
            }
        }
    }

    /** Whether column (x, z) lies inside a garden hall. */
    private static boolean garden(dev.freshgenerator.landform.CaveHallDensity.Model halls, int x, int z) {
        if (halls == null) return false;
        for (var h : halls.all(x, z, 0)) if (h.kind == dev.freshgenerator.core.CaveHalls.Kind.GARDEN && h.inside(x, z)) return true;
        return false;
    }

    /** The small plants of a cave floor a lake drowns (they do not stand in water): moss carpets, grass and ferns, bushes,
     * flowers, mushrooms, leaf litter, the dripleaf (which holds water otherwise through its waterlogged state). */
    static boolean drowns(BlockState s) {
        return s.is(Blocks.MOSS_CARPET) || s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.FERN) || s.is(Blocks.LARGE_FERN)
                || s.is(Blocks.AZALEA) || s.is(Blocks.FLOWERING_AZALEA) || s.is(Blocks.FIREFLY_BUSH) || s.is(Blocks.LEAF_LITTER)
                || s.is(Blocks.BROWN_MUSHROOM) || s.is(Blocks.RED_MUSHROOM) || s.is(BlockTags.SMALL_FLOWERS);
    }

    /** Blocks between a cave lake and the pieces of a structure. */
    static final int LAKE_CLEAR = 2;
    /** The boxes of the structure pieces within margin blocks of the chunk at x0, z0: the starts stored in chunks up to
     * eight out from the chunk being decorated are read directly (VolcanicVents.nearStructure: the feature step may read
     * them, references could name a start past the readable ring). */
    static java.util.List<BoundingBox> structures(WorldGenLevel level, int x0, int z0, int margin) {
        java.util.List<BoundingBox> out = new java.util.ArrayList<>();
        if (!(level instanceof WorldGenRegion region) || !level.getLevel().structureManager().shouldGenerateStructures()) return out;
        ChunkPos centre = region.getCenter();
        for (int cx = centre.x() - 8; cx <= centre.x() + 8; cx++)
            for (int cz = centre.z() - 8; cz <= centre.z() + 8; cz++) {
                ChunkAccess chunk = region.getChunk(cx, cz, ChunkStatus.STRUCTURE_STARTS, false);
                if (chunk == null) continue;
                for (StructureStart start : chunk.getAllStarts().values()) {
                    if (start.getPieces().isEmpty()) continue;
                    for (var piece : start.getPieces()) {
                        BoundingBox b = piece.getBoundingBox();
                        if (b.maxX() >= x0 - margin && b.minX() <= x0 + 15 + margin && b.maxZ() >= z0 - margin && b.minZ() <= z0 + 15 + margin) out.add(b);
                    }
                }
            }
        return out;
    }
    /** Whether water from y0 up to y1 at (x, z) would lie within LAKE_CLEAR blocks of a piece. */
    static boolean nearPiece(java.util.List<BoundingBox> boxes, int x, int y0, int y1, int z) {
        for (BoundingBox b : boxes)
            if (b.maxX() >= x - LAKE_CLEAR && b.minX() <= x + LAKE_CLEAR && b.maxZ() >= z - LAKE_CLEAR && b.minZ() <= z + LAKE_CLEAR
                    && b.maxY() >= y0 - LAKE_CLEAR && b.minY() <= y1 + LAKE_CLEAR) return true;
        return false;
    }

    /** Seeps: under the water of a river or lake of the surface, a cave roof SEEP_MIN..SEEP_MAX blocks under its bed drips:
     * a source in the roof falls to the floor and runs on as a stream (its tick is scheduled, so it flows from the start). */
    static void seeps(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, HydroField field, long seed,
                      java.util.List<IceLavaCraters.Crater> craters, java.util.List<BoundingBox> boxes,
                      BlockPos.MutableBlockPos p) {
        HydroField.Column column = new HydroField.Column();
        java.util.List<int[]> found = new java.util.ArrayList<>();
        int minY = chunk.getMinY() + 2;
        for (int dz = 2; dz < 14; dz++) for (int dx = 2; dx < 14; dx++) {
            int x = x0 + dx, z = z0 + dz;
            field.column(x, z, column);
            if (!column.wet() || column.water == HydroModel.NO_WATER) continue;
            int bed = (int) Math.floor(column.terrain);
            for (int y = bed - SEEP_MIN; y >= bed - SEEP_MAX && y > minY + 4; y--) {
                BlockState roof = section(chunk, y).getBlockState(dx, y & 15, dz);
                if (!solid(roof)) break;
                if (!section(chunk, y - 1).getBlockState(dx, (y - 1) & 15, dz).isAir()) continue;
                // Must have solid rock above so a roof seep never hangs from thin air.
                if (!solid(section(chunk, y + 1).getBlockState(dx, (y + 1) & 15, dz))) break;
                // Rock all round the source in the roof: the water falls, it does not run off sideways, and nothing that
                // leans on the roof block (lichen beside it) loses its hold.
                boolean walled = true;
                for (int d = 0; d < 4 && walled; d++) walled = CaveDressing.natural(section(chunk, y).getBlockState(dx + DX[d], y & 15, dz + DZ[d]));
                if (!walled) break;
                // Verify an open drop of 3..24 blocks onto a solid non-lava cave floor (never a 1x1 blind tube or lava lake).
                int fall = 0;
                int landingY = Integer.MIN_VALUE;
                boolean hitLava = false;
                for (int dy = 1; dy <= 24 && y - dy >= minY; dy++) {
                    BlockState below = section(chunk, y - dy).getBlockState(dx, (y - dy) & 15, dz);
                    if (below.isAir()) {
                        fall++;
                    } else if (below.getFluidState().is(Fluids.LAVA)) {
                        hitLava = true;
                        break;
                    } else if (solid(below)) {
                        landingY = y - dy;
                        break;
                    } else {
                        break;
                    }
                }
                if (hitLava || fall < 3 || landingY == Integer.MIN_VALUE) break;
                // Require an open cave passage around the drop/landing (not a trapped 1x1 rock plug) and no adjacent lava.
                boolean openChamber = false;
                boolean nearLava = false;
                for (int d = 0; d < 4; d++) {
                    int nx = dx + DX[d], nz = dz + DZ[d];
                    if (section(chunk, landingY + 1).getBlockState(nx, (landingY + 1) & 15, nz).isAir()) openChamber = true;
                    if (section(chunk, landingY).getBlockState(nx, landingY & 15, nz).getFluidState().is(Fluids.LAVA)
                            || section(chunk, landingY + 1).getBlockState(nx, (landingY + 1) & 15, nz).getFluidState().is(Fluids.LAVA)) {
                        nearLava = true;
                    }
                }
                if (!openChamber || nearLava) break;
                if (!boxes.isEmpty() && nearPiece(boxes, x, landingY, y + 2, z)) break;
                int k = CaveDecor.kindOf(chunk.getBiome(x, y - 1, z));
                if (roof.is(BlockTags.BASE_STONE_OVERWORLD) && k != CaveDecor.MAGMA && k != CaveDecor.TUBES && k != CaveDecor.DEEP && !CaveDecor.isIce(k)
                        && !IceCraterDecor.springNear(craters, x, y, z))
                    found.add(new int[]{x, y, z, (int) (CaveDecor.unit(seed ^ 0x5EE9L, x, y, z) * 1e6)});
                break;
            }
        }
        place(level, found, SEEPS, p);
    }

    /** Springs: water runs out of the wall of a wet passage two to five blocks over its floor and down the wall. */
    static void springs(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, int lo, int[] surface, CaveDecor.Cols cols, long seed,
                        java.util.List<BoundingBox> boxes, BlockPos.MutableBlockPos p) {
        long id = GradientNoise.mix(seed ^ 0x5B21E6L ^ GradientNoise.mix(x0 * 0x9E3779B97F4A7C15L + z0 * 0xC2B2AE3D27D4EB4FL));
        if (GradientNoise.unit(id, 1, 0) >= SPRING_CHANCE) return;
        java.util.List<int[]> found = new java.util.ArrayList<>();
        LevelChunkSection[] sections = chunk.getSections();
        int bottom = chunk.getMinY();
        boolean[] airy = new boolean[sections.length];
        for (int i = 0; i < airy.length; i++) airy[i] = CaveDecor.mayAir(sections[i]);
        // Keep dx/dz in [2..13] so both ox (1..14) and ox2 (0..15) stay strictly inside this chunk's sections.
        for (int dz = 2; dz < 14; dz++) for (int dx = 2; dx < 14; dx++) {
            int x = x0 + dx, z = z0 + dz, c = dz << 4 | dx;
            HydroClimate.Setting s = cols.setting[c];
            if (s == HydroClimate.Setting.DESERT || s == HydroClimate.Setting.BADLANDS || s == HydroClimate.Setting.ARCTIC) continue;
            if (cols.wet[c] < LAKE_GATE) continue;
            // Not over the hot bottom (CaveDressing.HEAT).
            int yMin = Math.max(lo, cols.dry[c]);
            for (int y = surface[c] - 12; y > yMin; y -= 3) {
                // A spring opens on a passage: jump past any section of rock alone while preserving the exact y -= 3 phase.
                int si = (y - bottom) >> 4;
                if (!airy[si]) {
                    int secBase = bottom + (si << 4);
                    y -= ((y - secBase) / 3) * 3;
                    continue;
                }
                LevelChunkSection sec = sections[si];
                int ly = y & 15;
                BlockState s0 = sec.getBlockState(dx, ly, dz);
                if (s0.isAir()) continue;
                // Check the 4 horizontal neighbours first (99% of rock blocks have 0 open sides -> skips 9 TagKey/SetN lookups).
                int open = -1, rocks = 0;
                for (int d = 0; d < 4; d++) {
                    BlockState n = sec.getBlockState(dx + DX[d], ly, dz + DZ[d]);
                    if (n.isAir()) open = open == -1 ? d : -2; else if (solid(n)) rocks++;
                }
                if (open < 0 || rocks != 3) continue;
                int ox = dx + DX[open], oz = dz + DZ[open];
                int ox2 = ox + DX[open], oz2 = oz + DZ[open];
                // Require genuine 2-block-deep open cave chamber in front (never a 1-block pocket or 1-block plug!).
                if (!sec.getBlockState(ox2, ly, oz2).isAir()
                        || !sections[(y + 1 - bottom) >> 4].getBlockState(ox, (y + 1) & 15, oz).isAir()
                        || !sections[(y - 1 - bottom) >> 4].getBlockState(ox, (y - 1) & 15, oz).isAir()
                        || !sections[(y - 2 - bottom) >> 4].getBlockState(ox, (y - 2) & 15, oz).isAir()
                        || !sections[(y - 1 - bottom) >> 4].getBlockState(ox2, (y - 1) & 15, oz2).isAir()) continue;
                // Verify a solid non-lava landing floor within 3..18 blocks below the spring cascade.
                int landingY = Integer.MIN_VALUE;
                boolean hitLava = false;
                for (int dy = 3; dy <= 18 && y - dy >= yMin; dy++) {
                    BlockState below = sections[(y - dy - bottom) >> 4].getBlockState(ox, (y - dy) & 15, oz);
                    if (below.isAir()) continue;
                    if (below.getFluidState().is(Fluids.LAVA)) { hitLava = true; break; }
                    if (solid(below)) { landingY = y - dy; break; }
                    break;
                }
                if (hitLava || landingY == Integer.MIN_VALUE) continue;
                boolean nearLava = false;
                for (int d = 0; d < 4 && !nearLava; d++) {
                    int nx = ox + DX[d], nz = oz + DZ[d];
                    if (nx < 0 || nx > 15 || nz < 0 || nz > 15) continue;
                    if (sections[(landingY - bottom) >> 4].getBlockState(nx, landingY & 15, nz).getFluidState().is(Fluids.LAVA)
                            || sections[(landingY + 1 - bottom) >> 4].getBlockState(nx, (landingY + 1) & 15, nz).getFluidState().is(Fluids.LAVA)) {
                        nearLava = true;
                    }
                }
                if (nearLava) continue;
                if (!boxes.isEmpty() && nearPiece(boxes, x, landingY, y + 2, z)) continue;
                int k = CaveDecor.kindOf(chunk.getBiome(x, y, z));
                int ko = CaveDecor.kindOf(chunk.getBiome(x0 + ox, y, z0 + oz));
                // No spring in the lush caves either: a spring in the wall of a garden hall floods its forest floor (audit
                // 01.12); its water stands in the pools of its hollows.
                if (k == CaveDecor.MAGMA || k == CaveDecor.SULFUR || k == CaveDecor.TUBES || k == CaveDecor.DEEP || CaveDecor.isIce(k) || k == CaveDecor.LUSH
                        || ko == CaveDecor.MAGMA || ko == CaveDecor.SULFUR || ko == CaveDecor.TUBES || ko == CaveDecor.DEEP || CaveDecor.isIce(ko) || ko == CaveDecor.LUSH) continue;
                if (!s0.is(BlockTags.BASE_STONE_OVERWORLD) || IceCraterDecor.springNear(cols.craters, x, y, z)) continue;
                // Rock above and below that nothing hangs from or stands on (a stalactite under the spring block fell
                // off when the water took its root: audit 30.11, seed 42 X-267 Y-42 Z-152).
                if (!CaveDressing.natural(sections[(y + 1 - bottom) >> 4].getBlockState(dx, (y + 1) & 15, dz))
                        || !CaveDressing.natural(sections[(y - 1 - bottom) >> 4].getBlockState(dx, (y - 1) & 15, dz))) continue;
                found.add(new int[]{x, y, z, (int) (CaveDecor.unit(id, x, y, z) * 1e6)});
            }
        }
        place(level, found, SPRINGS, p);
    }

    /** Sources at the best-ranked of the found places (deterministic), at least six blocks apart, flowing from the start. */
    private static void place(WorldGenLevel level, java.util.List<int[]> found, int most, BlockPos.MutableBlockPos p) {
        found.sort((a, b) -> a[3] != b[3] ? Integer.compare(a[3], b[3]) : Integer.compare(a[0] * 31 + a[2], b[0] * 31 + b[2]));
        java.util.List<int[]> placed = new java.util.ArrayList<>();
        for (int[] f : found) {
            if (placed.size() >= most) break;
            boolean near = false;
            for (int[] q : placed) if (Math.abs(q[0] - f[0]) + Math.abs(q[2] - f[2]) < 6) near = true;
            if (near) continue;
            placed.add(f);
            p.set(f[0], f[1], f[2]);
            level.setBlock(p, Blocks.WATER.defaultBlockState(), 2);
            level.scheduleTick(p.immutable(), Fluids.WATER, 0);
        }
    }

    /** Rock for the water: neither air nor a fluid nor a block anything may replace (plants, snow). */
    static boolean solid(BlockState s) { return !s.isAir() && s.getFluidState().isEmpty() && !s.canBeReplaced(); }
    private static LevelChunkSection section(ChunkAccess chunk, int y) { return chunk.getSection(chunk.getSectionIndex(y)); }
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};
}

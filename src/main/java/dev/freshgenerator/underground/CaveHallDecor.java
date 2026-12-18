package dev.freshgenerator.underground;

import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.landform.CaveHallDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;

/** The volume of the ice and dripstone halls (CaveHalls; user request 01.12: "fill the whole space, not only the floor
 * and the roof"). The rock faces of an ice hall are already under ice (CaveDecor.ice) and the native features of the
 * dripstone caves set their speleothems; here the forms that join the floor and the roof and stand in the air:
 * <ul><li>ice halls (the ice caves of the limestone Alps, Eisriesenwelt): columns of ice where water dripping from the
 * roof froze down to the floor, icicles hanging in clusters, ice figures standing on the floor, frozen falls over the
 * walls;</li>
 * <li>dripstone halls (the decorated caves, Carlsbad, Postojna): columns of dripstone from the floor to the roof, the rock
 * pillars and the walls clad in flowstone - draperies hanging down them.</li></ul>
 * Only blocks of the game, written in this chunk only; nothing in the cells of other biomes or at the blocks of a
 * structure. Functions of the seed and the block. */
final class CaveHallDecor {
    private CaveHallDecor() { }

    /** Tallest ice or dripstone column (taller air runs keep their icicles and speleothems apart). */
    static final int COLUMN_MAX = 30;
    /** Grid of the column sites (one candidate per cell, jittered) and the radius of a column. */
    static final int SITE = 7;
    static final double COLUMN_R = 1.0, COLUMN_R_VAR = 1.2;

    private static final CaveHalls.Kind[] HALL_KINDS = {CaveHalls.Kind.ICE, CaveHalls.Kind.DEEP_ICE, CaveHalls.Kind.DRIP};

    /** boxes: the structure pieces round the chunk (CaveWater.structures, 20 blocks out). */
    static void dress(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, int minY, long seed, int[] kind, boolean[] decorAllowed, int cells,
                      CaveHallDensity.Model model, java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> boxes,
                      IceDecor ice, BlockPos.MutableBlockPos p) {
        for (CaveHalls.Kind k : HALL_KINDS)
            for (CaveHalls.Hall h : CaveGardenDecor.here(model, x0, z0, k))
                new Room(level, chunk, x0, z0, minY, seed, kind, decorAllowed, cells, h, boxes, ice, p).dress();
    }

    private static final class Room {
        final WorldGenLevel level; final ChunkAccess chunk; final int x0, z0, minY, cells; final long seed; final int[] kind;
        final boolean[] decorAllowed;
        final IceDecor iceDecor;
        final CaveHalls.Hall h; final BlockPos.MutableBlockPos p;
        final int yLo, yHi, biome;
        /** The boxes of the structure pieces round the chunk: nothing is set by them (a neighbour's corridor cut a column
         * or the rock under a speleothem later, audit 01.12). */
        final java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> boxes;
        final int[][] runs = new int[256][];

        Room(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, int minY, long seed, int[] kind, boolean[] decorAllowed, int cells, CaveHalls.Hall h,
             java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> boxes, IceDecor iceDecor, BlockPos.MutableBlockPos p) {
            this.level = level; this.chunk = chunk; this.x0 = x0; this.z0 = z0; this.minY = minY; this.seed = seed; this.kind = kind;
            this.decorAllowed = decorAllowed; this.cells = cells;
            this.iceDecor = iceDecor; this.h = h; this.p = p; this.boxes = boxes;
            yLo = Math.max(minY + 1, (int) Math.floor(h.floor0) - 12);
            yHi = Math.min(minY + chunk.getHeight() - 2, (int) Math.ceil(h.top) + 4);
            biome = h.kind == CaveHalls.Kind.DRIP ? CaveDecor.DRIP : CaveDecor.ICE;
        }

        void dress() {
            boolean any = false;
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz;
                if (h.outline(x, z) > 1.12) continue;
                runs[dz << 4 | dx] = airRuns(x, z);
                any |= runs[dz << 4 | dx].length > 0;
            }
            if (!any) return;
            if (biome == CaveDecor.DRIP) drip(); else if (iceDecor != null) ice();
        }

        // ---- reading ---------------------------------------------------------------------------------------------------
        boolean inside(int x, int z) { int dx = x - x0, dz = z - z0; return dx >= 0 && dx < 16 && dz >= 0 && dz < 16; }
        BlockState get(int x, int y, int z) {
            if (y < minY || y >= minY + chunk.getHeight()) return Blocks.AIR.defaultBlockState();
            if (inside(x, z)) { LevelChunkSection s = chunk.getSection(chunk.getSectionIndex(y)); return s.getBlockState(x - x0, y & 15, z - z0); }
            return level.getBlockState(p.set(x, y, z));
        }
        void set(int x, int y, int z, BlockState s) { if (inside(x, z)) level.setBlock(p.set(x, y, z), s, 2); }
        boolean ours(int x, int y, int z) {
            if (biome == CaveDecor.ICE) {
                return iceDecor != null && CaveDecor.isIce(iceDecor.kind(x, y, z)) && iceDecor.decorAllowed(x, y, z);
            }
            return CaveDecor.kindAt(kind, cells, x0, z0, minY, x, y, z) == biome
                    && CaveDecor.allowedAt(decorAllowed, cells, x0, z0, minY, x, y, z);
        }
        /** Rock, earth and the ice the dressing laid: what a column may stand on and hang from. */
        static boolean firm(BlockState s) {
            return s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE) || s.is(Blocks.ICE) || s.is(Blocks.SNOW_BLOCK)
                    || s.is(Blocks.DRIPSTONE_BLOCK) || s.is(Blocks.CALCITE) || s.is(Blocks.GRAVEL) || s.is(Blocks.DIRT) || s.is(Blocks.CLAY)
                    || s.is(BlockTags.ORES);
        }
        /** The rock the flowstone clads: not the ores (a seam or a vein in the wall stays in sight, code review 01.12). */
        static boolean rock(BlockState s) { return s.is(BlockTags.BASE_STONE_OVERWORLD); }
        /** Whether a structure piece's box lies within CaveWater.LAKE_CLEAR blocks of (x, y, z). */
        boolean pieceNear(int x, int y, int z) { return !boxes.isEmpty() && CaveWater.nearPiece(boxes, x, y - 1, y + 1, z); }
        boolean artificialNear(int x, int y, int z) {
            if (pieceNear(x, y, z)) return true;
            for (int[] d : CaveGardenDecor.FACES) {
                BlockState s = get(x + d[0], y + d[1], z + d[2]);
                if (s.is(BlockTags.PLANKS) || s.is(BlockTags.FENCES) || s.is(BlockTags.RAILS) || s.is(Blocks.COBWEB) || s.is(BlockTags.STONE_BRICKS)
                        || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.COBBLESTONE) || s.is(Blocks.CHEST) || s.is(Blocks.SPAWNER)) return true;
            }
            return false;
        }
        int[] airRuns(int x, int z) {
            int[] out = new int[8]; int n = 0;
            int y = yLo;
            while (y <= yHi) {
                if (!get(x, y, z).isAir()) { y++; continue; }
                int a = y;
                while (y <= yHi + 40 && get(x, y, z).isAir()) y++;
                int floor = a - 1, roof = y;
                if (!get(x, floor, z).isAir() && !get(x, roof, z).isAir()) {
                    if (n + 2 > out.length) out = java.util.Arrays.copyOf(out, out.length * 2);
                    out[n++] = floor; out[n++] = roof;
                }
            }
            return java.util.Arrays.copyOf(out, n);
        }
        double u(int salt, int x, int y, int z) { return CaveDecor.unit(seed ^ salt * 0x9E3779B97F4A7C15L, x, y, z); }
        /** How far (x, z) lies inside a column (its radius minus the distance from its axis; negative outside any): the
         * column sites stand in groves (a field over the hall, by salt) and only where the grove is thick. */
        double column(int salt, int x, int z) {
            int i0 = Math.floorDiv(x, SITE), j0 = Math.floorDiv(z, SITE);
            double best = -1;
            for (int j = j0 - 1; j <= j0 + 1; j++) for (int i = i0 - 1; i <= i0 + 1; i++) {
                long hh = dev.freshgenerator.core.GradientNoise.mix(seed ^ salt * 0x2545F4914F6CDD1DL ^ dev.freshgenerator.core.GradientNoise.mix(i * 0x632BE59BD9B4E019L + j * 0x85157AF5L));
                double sx = i * SITE + ((hh >>> 8) & 0xffff) / 65536.0 * SITE, sz = j * SITE + ((hh >>> 24) & 0xffff) / 65536.0 * SITE;
                double grove = noise(salt, sx, sz, 16);
                if (((hh >>> 40) & 0xffff) / 65536.0 >= 0.2 + 0.6 * Math.max(0, grove)) continue;
                double r = COLUMN_R + COLUMN_R_VAR * ((hh >>> 56) & 0xff) / 256.0;
                best = Math.max(best, r - Math.hypot(x + 0.5 - sx, z + 0.5 - sz));
            }
            return best;
        }
        double noise(int salt, double x, double z, double period) { return CaveDecor.noise(seed, salt, x, z, period); }

        // ---- the ice hall (varied per hall style so no two ice halls feel identical) ---------------------------------
        void ice() {
            BlockState ice = Blocks.ICE.defaultBlockState(), packed = Blocks.PACKED_ICE.defaultBlockState(), blue = Blocks.BLUE_ICE.defaultBlockState();
            int style = h.style;
            // Style-driven personality multipliers + continuous per-hall seed variation.
            double mood = 0.75 + 0.50 * dev.freshgenerator.core.GradientNoise.unit(h.seed, 201, 0);
            double colCutoff = switch (style) {
                case 0 -> 0.55; // rift / colonnade: rarer dramatic columns so long sightlines stay open
                case 1 -> 0.0;  // terraced grotto / rotunda: frequent ice columns in alcoves
                case 2 -> 0.25; // alpine cavern / twin vault: thick columns near flanks
                default -> 0.42; // minimalist basilica / split chamber: sparse monumental columns
            };
            double icicleScale = (style == 0 ? 1.35 : style == 1 ? 0.90 : style == 3 ? 0.75 : 1.15) * mood;
            double moundScale = (style == 1 ? 1.55 : style == 0 ? 0.45 : style == 3 ? 0.55 : 0.95) * mood;
            double fallThresh = style == 0 ? 0.16 : style == 2 ? 0.24 : style == 1 ? 0.42 : 0.48;
            for (int c = 0; c < 256; c++) {
                int[] r = runs[c]; if (r == null) continue;
                int x = x0 + (c & 15), z = z0 + (c >> 4);
                for (int k = 0; k < r.length; k += 2) {
                    int f = r[k], top = r[k + 1], air = top - f - 1;
                    if (air < 2 || !ours(x, f + 1, z) || artificialNear(x, f + 1, z)) continue;
                    boolean floor = firm(get(x, f, z)), roof = firm(get(x, top, z));
                    double cluster = noise(31, x, z, style == 1 ? 11 : 16), v = u(32, x, f, z);
                    double in = column(31, x, z);
                    if (floor && roof && air >= 6 && air <= COLUMN_MAX && h.outline(x, z) < 0.88 && in > colCutoff
                            && iceDecor.clearAir(x, f + 1, top - 1, z)) {
                        // A column of ice from the floor to the roof, blue at its heart.
                        for (int y = f + 1; y < top; y++) set(x, y, z, in > colCutoff + 0.9 ? blue : packed);
                        continue;
                    }
                    if (roof && cluster > -0.18 && v < (0.11 + 0.30 * Math.max(0, cluster)) * icicleScale && !artificialNear(x, top - 1, z)) {
                        int maxLen = style == 0 ? 6 : style == 3 ? 3 : 5;
                        int length = 1 + (int) (u(33, x, top, z) * Math.min(maxLen, Math.max(1, air / 4)));
                        int root = air >= 14 ? (style == 0 ? 1 + (int) (v * 4) : 1 + (int) (v * 2.5)) : 0;
                        iceDecor.icicle(x, top, z, root, Math.min(length, air - root - 2));
                    }
                    if (floor && cluster > -0.05 && u(34, x, f, z) < (0.04 + 0.13 * Math.max(0, cluster)) * moundScale
                            && h.outline(x, z) < 0.84) {
                        // An ice hummock / stalagmite on the floor (clear of wall passage mouths).
                        int len = 1 + (int) (u(35, x, f, z) * Math.min(style == 1 ? 5 : 4, Math.max(1, air / 5)));
                        if (iceDecor.clearAir(x, f + 1, Math.min(f + len, top - 3), z))
                            for (int i = 1; i <= len && f + i < top - 2; i++)
                                set(x, f + i, z, i == len ? ice : (style == 2 && i == 1 ? blue : packed));
                    }
                }
            }
            // Frozen waterfalls & wall draperies: dense curtains in rifts/caverns, sparse glazed sheets in minimalist halls.
            for (int c = 0; c < 256; c++) {
                int[] r = runs[c]; if (r == null) continue;
                int x = x0 + (c & 15), z = z0 + (c >> 4);
                if (noise(36, x, z, style == 0 ? 11 : 9) < fallThresh) continue;
                for (int k = 0; k < r.length; k += 2) {
                    int f = r[k], top = r[k + 1];
                    if (artificialNear(x, f + 1, z)) continue;
                    for (int y = top - 1; y > f; y--) {
                        if (!get(x, y, z).isAir() || !ours(x, y, z) || iceDecor.thermal(x, y, z) || artificialNear(x, y, z)) continue;
                        boolean wall = false;
                        for (Direction d : Direction.Plane.HORIZONTAL) {
                            int wx = x + d.getStepX(), wz = z + d.getStepZ();
                            if (inside(wx, wz) && firm(get(wx, y, wz)) && get(x - d.getStepX(), y, z - d.getStepZ()).isAir()
                                    && get(x - 2 * d.getStepX(), y, z - 2 * d.getStepZ()).isAir()) { wall = true; break; }
                        }
                        if (wall) set(x, y, z, y % 4 == 0 ? blue : y % 3 == 0 ? ice : packed);
                    }
                }
            }
        }

        // ---- the dripstone hall ------------------------------------------------------------------------------------------
        void drip() {
            BlockState block = Blocks.DRIPSTONE_BLOCK.defaultBlockState(), calcite = Blocks.CALCITE.defaultBlockState();
            for (int c = 0; c < 256; c++) {
                int[] r = runs[c]; if (r == null) continue;
                int x = x0 + (c & 15), z = z0 + (c >> 4);
                for (int k = 0; k < r.length; k += 2) {
                    int f = r[k], top = r[k + 1], air = top - f - 1;
                    if (air < 3 || !ours(x, f + 1, z) || artificialNear(x, f + 1, z)) continue;
                    boolean floor = firm(get(x, f, z)), roof = firm(get(x, top, z));
                    // Columns where a stalactite met its stalagmite and grew thick: in groves over the hall.
                    double in = column(41, x, z);
                    if (floor && roof && air >= 6 && air <= COLUMN_MAX && h.outline(x, z) < 0.9 && in > 0
                            && (boxes.isEmpty() || !CaveWater.nearPiece(boxes, x, f, top, z))) {
                        for (int y = f + 1; y < top; y++) set(x, y, z, in > 1.4 && (y & 3) == 0 ? calcite : block);
                        continue;
                    }
                    // The walls and the rock pillars clad in flowstone; draperies of calcite down the walls in bands - not by a
                    // structure at that height (the check at the floor of the run alone, code review 01.12).
                    for (int y = top - 1; y > f; y--) {
                        if (!get(x, y, z).isAir() || pieceNear(x, y, z)) continue;
                        for (Direction d : Direction.Plane.HORIZONTAL) {
                            int wx = x + d.getStepX(), wz = z + d.getStepZ();
                            if (!inside(wx, wz) || !rock(get(wx, y, wz))) continue;
                            double band = noise(43, wx * 0.7 + wz * 0.7, y * 0.25 + wx * 0.1, 6);
                            boolean pillar = h.fromPillar(wx + 0.5, wz + 0.5) < 2.5;
                            if (pillar || band > 0.18) set(wx, y, wz, band > 0.42 ? calcite : block);
                        }
                    }
                }
            }
        }
    }
}

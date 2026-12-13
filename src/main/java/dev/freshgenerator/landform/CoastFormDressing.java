package dev.freshgenerator.landform;

import dev.freshgenerator.core.CoastForms;
import dev.freshgenerator.core.CoralReefs;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.Skerries;
import dev.freshgenerator.core.TowerKarst;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

import java.util.List;

/** The cover of the coast forms (CoastForms; user request 04.12), on the step of local modifications, before the trees:
 * <ul>
 * <li>skerries: bare scoured rock (granite, stone, a little diorite and andesite) over the waterline, a few patches of turf
 * in the hollows of the larger islets (the trees of the climate grow there only), rock and gravel on the flanks under the
 * water;</li>
 * <li>karst towers: rock walls (no turf ledges on the steep), vines hanging down the faces;</li>
 * <li>coral reefs and the ring of an atoll: coral blocks and sand on the crest, coral and fans on it, sea pickles; sand on
 * the reef flat and in the lagoon;</li>
 * <li>the motu of an atoll: groves of jungle trees and bushes on the coral sand.</li></ul>
 * Only the own columns of the chunk are written; every decision is a pure function of the forms (sites) and the place. */
public final class CoastFormDressing {
    private CoastFormDressing() { }
    private record SeededNoise(long seed, GradientNoise noise) { }
    private static volatile SeededNoise lastPatch;
    public static void clearLast() { lastPatch = null; }

    private static GradientNoise patchOf(long seed) {
        SeededNoise lp = lastPatch;
        if (lp != null && lp.seed == seed) return lp.noise;
        GradientNoise n = new GradientNoise(seed);
        lastPatch = new SeededNoise(seed, n);
        return n;
    }

    static boolean dress(WorldGenLevel level, NoiseBasedChunkGenerator noise, RandomState state, NoiseGeneratorSettings settings, int x0, int z0) {
        CoastForms f = CoastFormDensity.forms(state, settings);
        if (f == null) return false;
        var in = f.inputs();
        List<Skerries.Islet> islets = f.skerries.near(x0, z0, x0 + 15, z0 + 15, in);
        List<TowerKarst.Tower> towers = f.towers.near(x0, z0, x0 + 15, z0 + 15, in);
        long seed = level.getSeed() ^ 0x636f617374L;
        // 9-point fjord probe (corners, edge midpoints, center) eliminates 16-block border grass strips on fjord walls.
        boolean fjordNear = f.fjords.across(x0, z0, in) >= 0 || f.fjords.across(x0 + 15, z0, in) >= 0 || f.fjords.across(x0, z0 + 15, in) >= 0
                || f.fjords.across(x0 + 15, z0 + 15, in) >= 0 || f.fjords.across(x0 + 8, z0 + 8, in) >= 0
                || f.fjords.across(x0 + 8, z0, in) >= 0 || f.fjords.across(x0 + 8, z0 + 15, in) >= 0
                || f.fjords.across(x0, z0 + 8, in) >= 0 || f.fjords.across(x0 + 15, z0 + 8, in) >= 0;
        GradientNoise patch = patchOf(seed);
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        boolean any = false;
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int x = x0 + dx, z = z0 + dz;
            if (!islets.isEmpty()) any |= skerry(level, f.skerries, islets, x, z, seed, patch, at);
            if (!towers.isEmpty()) any |= tower(level, towers, x, z, seed, at);
            int atoll = f.reefs.atollZone(x, z, in);
            int reef = atoll == 2 ? 1 : atoll == 3 ? 2 : atoll == 1 ? 4 : f.reefs.reefZone(x, z, in);
            if (reef != 0) any |= reef(level, reef, x, z, seed, patch, at);
            if (atoll == 1) any |= motu(level, noise, x, z, seed, at);
            if (fjordNear) any |= fjordWall(level, f.fjords.across(x, z, in), x, z, seed, at);
        }
        return any;
    }

    private static double unit(long seed, long a, long b) { return GradientNoise.unit(seed, a, b); }
    private static BlockState get(WorldGenLevel l, BlockPos.MutableBlockPos at, int x, int y, int z) { return l.getBlockState(at.set(x, y, z)); }
    private static void set(WorldGenLevel l, BlockPos.MutableBlockPos at, int x, int y, int z, BlockState s) { l.setBlock(at.set(x, y, z), s, 2); }
    /** The top solid block of a column under plants, snow layers and water (the floor under the sea), or MIN_VALUE. */
    static int floor(WorldGenLevel l, BlockPos.MutableBlockPos at, int x, int z) {
        int top = l.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
        int minY = Math.max(l.getMinY(), top - 80);
        for (int y = top; y >= minY; y--) {
            BlockState s = get(l, at, x, y, z);
            if (s.isAir() || s.canBeReplaced() || s.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock
                    || s.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock
                    || s.is(net.minecraft.tags.BlockTags.LEAVES) || s.is(net.minecraft.tags.BlockTags.LOGS)) continue;
            return y;
        }
        return Integer.MIN_VALUE;
    }
    private static boolean soft(BlockState s) {
        // Rooted dirt and packed mud too: the soil of a cloud forest on a high tower top stayed as brown bands on its faces
        // (audit of aed8b0a2, seed 8675309 X-5614 Z3594).
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.PODZOL) || s.is(Blocks.SAND)
                || s.is(Blocks.GRAVEL) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.CLAY) || s.is(Blocks.MUD)
                || s.is(Blocks.SANDSTONE) || s.is(Blocks.MYCELIUM) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.PACKED_MUD);
    }
    /** Clears plants (both halves of tall ones) over a block about to be rock. */
    private static void clearPlants(WorldGenLevel l, BlockPos.MutableBlockPos at, int x, int y, int z) {
        for (int k = 1; k <= 2; k++) {
            BlockState s = get(l, at, x, y + k, z);
            if (s.isAir() || !s.getFluidState().isEmpty() && !s.canBeReplaced()) return;
            if (!(s.canBeReplaced() || s.is(Blocks.SNOW) || !s.isSolid() && !s.is(net.minecraft.tags.BlockTags.LEAVES) && !s.is(net.minecraft.tags.BlockTags.LOGS))) return;
            set(l, at, x, y + k, z, s.getFluidState().isEmpty() ? Blocks.AIR.defaultBlockState() : Blocks.WATER.defaultBlockState());
        }
    }

    // ---- skerries ---------------------------------------------------------------------------------------------------------
    private static boolean skerry(WorldGenLevel l, Skerries skerries, List<Skerries.Islet> islets, int x, int z, long seed, GradientNoise patch, BlockPos.MutableBlockPos at) {
        Skerries.Islet best = null; double be = Double.MAX_VALUE;
        for (Skerries.Islet i : islets) {
            double e = Skerries.normOf(i, x + 0.5, z + 0.5);
            if (e < be) { be = e; best = i; }
        }
        if (best == null || be > 1.9) return false;
        int y = floor(l, at, x, z);
        if (y == Integer.MIN_VALUE) return false;
        // Only where the islet makes the ground (its surface reaches the column's top): the mainland beach and turf beside an
        // islet were painted rock in ellipses, cut straight at the chunk border (audit of aed8b0a2, seed 8675309 X7122 Z5703).
        if (skerries.surfaceOf(best, x + 0.5, z + 0.5) < y - 0.5) return false;
        BlockState top = get(l, at, x, y, z);
        if (!soft(top) && !top.is(Blocks.STONE)) return false;
        boolean land = y >= Skerries.SEA - 1;
        // Turf only in the hollows of the larger islets, over the waterline.
        if (land && best.r() >= 6 && be < 0.62 && patch.value(x / 6.0, z / 6.0) > 0.05) {
            if (top.is(Blocks.SAND) || top.is(Blocks.GRAVEL)) set(l, at, x, y, z, Blocks.GRASS_BLOCK.defaultBlockState());
            return true;
        }
        BlockState rock = rock(best, x, y, z, patch);
        if (!land && unit(seed, x * 31L + 7, z) < 0.25) rock = Blocks.GRAVEL.defaultBlockState();
        clearPlants(l, at, x, y, z);
        set(l, at, x, y, z, rock);
        // The soil under it too, a few blocks (rock to the depth a turf ledge would show).
        for (int k = 1; k <= 3; k++) {
            BlockState s = get(l, at, x, y - k, z);
            if (!soft(s)) break;
            set(l, at, x, y - k, z, rock(best, x, y - k, z, patch));
        }
        return true;
    }
    /** The scoured rock of a skerry: one rock per islet (grey stone or pink granite) with smooth patches of the other
     * and thin veins of diorite and andesite - not a block-by-block mixture (it read as a pink-grey checkerboard). */
    private static BlockState rock(Skerries.Islet i, int x, int y, int z, GradientNoise patch) {
        boolean pink = (i.key() & 3) == 0;
        double p = patch.value(x / 13.0 + 300, z / 13.0 + y * 0.05), vein = Math.abs(patch.value(x / 3.0 + 900, z / 11.0));
        if (vein < 0.03) return Blocks.DIORITE.defaultBlockState();
        if (p > 0.55) return Blocks.ANDESITE.defaultBlockState();
        if (p > 0.32) return (pink ? Blocks.STONE : Blocks.GRANITE).defaultBlockState();
        return (pink ? Blocks.GRANITE : Blocks.STONE).defaultBlockState();
    }

    // ---- karst towers ------------------------------------------------------------------------------------------------------
    private static final Direction[] SIDES = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    private static boolean tower(WorldGenLevel l, List<TowerKarst.Tower> towers, int x, int z, long seed, BlockPos.MutableBlockPos at) {
        TowerKarst.Tower best = null; double be = Double.MAX_VALUE;
        for (TowerKarst.Tower t : towers) {
            double e = TowerKarst.normOf(t, x + 0.5, z + 0.5);
            if (e < be) { be = e; best = t; }
        }
        if (best == null || be > 1.4) return false;
        boolean any = false;
        int y = floor(l, at, x, z);
        if (y == Integer.MIN_VALUE) return false;
        // The wall: rock to the top (the turf of the ledges the 4-block terrain grid leaves on a wall looked like stripes);
        // on the top only the turf itself - the soil under it showed as brown bands on the faces beside it.
        if (be < 1.02 && y > best.base() + 4) {
            BlockState top = get(l, at, x, y, z);
            boolean summit = be < 0.42;
            if (soft(top)) {
                if (!summit) clearPlants(l, at, x, y, z);
                for (int k = summit ? 1 : 0; k <= 4; k++) {
                    BlockState s = get(l, at, x, y - k, z);
                    if (!soft(s)) break;
                    set(l, at, x, y - k, z, (unit(seed, x * 5L + y - k, z * 3L) < 0.12 ? Blocks.MOSSY_COBBLESTONE : unit(seed, x, z * 7L + y - k) < 0.2 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState());
                }
                any = true;
            }
        }
        // Vines down the faces: from the air beside the rock of a tower, in hanging strands.
        if (be > 0.75) {
            double topY = best.base() + best.height();
            int from = Math.max(y + 2, (int) best.base() + 2), to = (int) Math.min(topY, best.base() + best.height() * 0.95);
            if (unit(seed, x * 11L + 3, z * 17L + 5) < 0.42) {
                int strandTop = to - (int) (unit(seed, x * 13L, z * 3L + 1) * 6), strand = 4 + (int) (unit(seed, x * 19L + 9, z) * 16);
                for (int yy = strandTop; yy >= Math.max(from, strandTop - strand); yy--) {
                    if (!get(l, at, x, yy, z).isAir()) continue;
                    BlockState vine = null;
                    for (Direction d : SIDES) {
                        // Any solid face (the soil of a neighbour's wall before its own dressing too): the strand is the same
                        // whichever chunk was decorated first.
                        BlockState s = get(l, at, x + d.getStepX(), yy, z + d.getStepZ());
                        if (!s.isAir() && s.isSolid() && s.getFluidState().isEmpty() && !s.is(net.minecraft.tags.BlockTags.LEAVES) && !s.is(Blocks.VINE)) {
                            vine = (vine == null ? Blocks.VINE.defaultBlockState() : vine).setValue(VineBlock.getPropertyForFace(d), true);
                        }
                    }
                    if (vine == null) continue;
                    set(l, at, x, yy, z, vine);
                    any = true;
                }
            }
        }
        return any;
    }

    // ---- fjord walls ---------------------------------------------------------------------------------------------------------
    /** The walls of a fjord over the water: rock (stone, andesite, a little mossy cobble), not the soil and turf ledges the
     * 4-block terrain grid leaves on a steep slope (audit of aed8b0a2: seed 42 X7480 Z-4380, seed 5551234 X-6330 Z640). */
    private static boolean fjordWall(WorldGenLevel l, double across, int x, int z, long seed, BlockPos.MutableBlockPos at) {
        if (across < 0.45) return false;
        int y = floor(l, at, x, z);
        if (y == Integer.MIN_VALUE || y < CoralReefs.SEA + 1) return false;
        BlockState top = get(l, at, x, y, z);
        if (!soft(top) || top.is(Blocks.SNOW_BLOCK) || top.is(Blocks.SAND)) return false;
        clearPlants(l, at, x, y, z);
        for (int k = 0; k <= 4; k++) {
            BlockState s = get(l, at, x, y - k, z);
            if (!soft(s)) break;
            double u = unit(seed, x * 3L + y - k, z * 7L + 5);
            set(l, at, x, y - k, z, (u < 0.1 ? Blocks.MOSSY_COBBLESTONE : u < 0.3 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState());
        }
        return true;
    }

    // ---- reefs and atolls ---------------------------------------------------------------------------------------------------
    private static final Block[] CORAL_BLOCKS = {Blocks.TUBE_CORAL_BLOCK, Blocks.BRAIN_CORAL_BLOCK, Blocks.BUBBLE_CORAL_BLOCK, Blocks.FIRE_CORAL_BLOCK, Blocks.HORN_CORAL_BLOCK};
    private static final Block[] CORALS = {Blocks.TUBE_CORAL, Blocks.BRAIN_CORAL, Blocks.BUBBLE_CORAL, Blocks.FIRE_CORAL, Blocks.HORN_CORAL,
            Blocks.TUBE_CORAL_FAN, Blocks.BRAIN_CORAL_FAN, Blocks.BUBBLE_CORAL_FAN, Blocks.FIRE_CORAL_FAN, Blocks.HORN_CORAL_FAN};
    /** zone 1: the crest of a reef or the ring of an atoll (corals over most of it); 2: a reef flat or a lagoon (sand with a
     * few coral heads); 3: the upper fore-reef (corals in patches); 4: the shore of a motu (coral sand, no rock). The
     * corals grow in colonies: the colour of a patch of several blocks is one species (a per-block mixture was confetti). */
    private static boolean reef(WorldGenLevel l, int zone, int x, int z, long seed, GradientNoise patch, BlockPos.MutableBlockPos at) {
        int y = floor(l, at, x, z);
        if (y == Integer.MIN_VALUE) return false;
        BlockState top = get(l, at, x, y, z);
        if (zone == 4) {
            // The motu's foot at and just under the sea: coral sand (the rock of the ring showed as a grey skirt).
            if (y >= CoralReefs.SEA - 4 && y <= CoralReefs.SEA + 1 && (top.is(Blocks.STONE) || top.is(Blocks.GRAVEL) || top.is(Blocks.DIRT))) {
                set(l, at, x, y, z, Blocks.SAND.defaultBlockState());
                return true;
            }
            return false;
        }
        if (y >= CoralReefs.SEA - 1 || !get(l, at, x, y + 1, z).is(Blocks.WATER)) {
            if (zone == 1 && y >= CoralReefs.SEA - 1 && y <= CoralReefs.SEA + 1 && (top.is(Blocks.STONE) || top.is(Blocks.GRAVEL))) {
                set(l, at, x, y, z, Blocks.SAND.defaultBlockState());
                return true;
            }
            return false;
        }
        if (!soft(top) && !top.is(Blocks.STONE)) return false;
        double cover = zone == 1 ? 0.62 : zone == 3 ? 0.30 : 0.07;
        // Colonies: a slow noise decides where corals grow, another their species.
        double colony = 0.5 + 0.5 * patch.value(x / 4.0 + 1700, z / 4.0);
        boolean coral = colony < cover * 1.15 && unit(seed, x * 41L + 3, z * 37L + y) < 0.9;
        int species = Math.floorMod((int) Math.floor((patch.value(x / 6.0 - 900, z / 6.0) + 1) * 2.6), CORAL_BLOCKS.length);
        if (coral) set(l, at, x, y, z, CORAL_BLOCKS[species].defaultBlockState());
        else if (!top.is(Blocks.SAND)) set(l, at, x, y, z, Blocks.SAND.defaultBlockState());
        // Corals and fans on the colonies; now and then sea pickles.
        BlockState above = get(l, at, x, y + 1, z);
        if (coral && above.is(Blocks.WATER) && above.getFluidState().isSource()) {
            double v = unit(seed, x * 7L + 1, z * 11L + 2);
            if (v < 0.35) set(l, at, x, y + 1, z, CORALS[species + (v < 0.17 ? 0 : CORAL_BLOCKS.length)].defaultBlockState());
            else if (v < 0.37) set(l, at, x, y + 1, z, Blocks.SEA_PICKLE.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.SeaPickleBlock.PICKLES, 1 + (int) (unit(seed, x, z) * 4)));
        }
        return true;
    }
    /** A grove on the motu of an atoll: jungle trees and bushes on the coral sand (a patch of turf under each). */
    private static boolean motu(WorldGenLevel l, NoiseBasedChunkGenerator noise, int x, int z, long seed, BlockPos.MutableBlockPos at) {
        double u = unit(seed, x * 23L + 5, z * 29L + 7);
        if (u >= 0.045) return false;
        int y = floor(l, at, x, z);
        if (y == Integer.MIN_VALUE || y < CoralReefs.SEA) return false;
        if (!get(l, at, x, y, z).is(Blocks.SAND) || !get(l, at, x, y + 1, z).isAir()) return false;
        set(l, at, x, y, z, Blocks.GRASS_BLOCK.defaultBlockState());
        var base=new BlockPos(x,y+1,z);
        if(u<.02)dev.freshgenerator.tree.DynamicTreeWorldgen.placeSpecies(l,base,dev.freshgenerator.core.tree.TreeSpecies.JUNGLE,true);
        else dev.freshgenerator.tree.DynamicTreeWorldgen.placeSpecies(l,base,dev.freshgenerator.core.tree.TreeSpecies.JUNGLE,true,
                3+(int)(GradientNoise.unit(seed,x,z)*3));
        return true;
    }
}

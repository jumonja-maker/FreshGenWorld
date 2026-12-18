package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

import static dev.freshgenerator.core.LandBiomeRules.*;
import static net.minecraft.world.level.block.Blocks.*;

/** A one-block-deep depression wholly enclosed in its generating chunk. */
final class SmallPool {
    static final String SHORE = "minecraft:stony_shore";

    private SmallPool() { }

    static boolean place(DecorClearance ctx, String biome, int x, int y, int z) {
        if (!ctx.decorEnabled(biome, DecorCategory.HYDRO_DECOR)) return false;
        boolean coast = SHORE.equals(biome);
        boolean ice = ctx.freezes(x, y + 1, z);
        if (ice && !TUNDRA.equals(biome)) return false;
        HydroField.Column column = new HydroField.Column();
        List<BlockPos> cells = footprint(ctx.seed, new BlockPos(x, y, z),
                p -> suitable(ctx, biome, ice, column, p.getX(), y, p.getZ()));
        if (cells.isEmpty()) return false;

        // All clearance and support checks finish before the first write. Keep
        // the original rock floor at the coast, even under aquatic plants.
        BlockState bed = (SALT_FLAT.equals(biome) ? CALCITE : MUD).defaultBlockState();
        BlockState water = (ice ? ICE : WATER).defaultBlockState();
        for (BlockPos p : cells) {
            if (!coast) ctx.set(p.getX(), y - 1, p.getZ(), bed);
            ctx.set(p.getX(), y, p.getZ(), water);
        }
        return true;
    }

    /** A 2x2 core with one, three or five lobes. Each lobe shares a face
     * with the core. Odd sizes and excluded corners rule out rectangles. */
    static List<BlockPos> footprint(long seed, BlockPos anchor, Predicate<BlockPos> valid) {
        if (!valid.test(anchor)) return List.of();
        int x = anchor.getX(), z = anchor.getZ();
        int first = (int) (4 * GradientNoise.unit(seed ^ 0x71DE_6A32L, x, z));
        int target = 1 + 2 * (int) (3 * GradientNoise.unit(seed ^ 0x71DE_6A33L, x, z));
        for (int i = first; i < first + 4; i++) {
            int sx = (i & 1) == 0 ? 1 : -1;
            int sz = (i & 2) == 0 ? 1 : -1;
            BlockPos a = anchor.offset(sx, 0, 0), b = anchor.offset(0, 0, sz), c = anchor.offset(sx, 0, sz);
            if (!valid.test(a) || !valid.test(b) || !valid.test(c)) continue;
            List<BlockPos> lobes = new ArrayList<>(8);
            for (int k = 0; k < 2; k++) {
                lobes.add(anchor.offset(-sx, 0, k * sz));
                lobes.add(anchor.offset(2 * sx, 0, k * sz));
                lobes.add(anchor.offset(k * sx, 0, -sz));
                lobes.add(anchor.offset(k * sx, 0, 2 * sz));
            }
            lobes.removeIf(valid.negate());
            if (lobes.isEmpty()) continue;
            lobes.sort(Comparator.comparingDouble(p ->
                    GradientNoise.unit(seed ^ 0x71DE_6A34L, p.getX(), p.getZ())));
            List<BlockPos> result = new ArrayList<>(List.of(anchor, a, b, c));
            int count = Math.min(target, lobes.size());
            result.addAll(lobes.subList(0, (count & 1) == 0 ? count - 1 : count));
            return result;
        }
        return List.of();
    }

    static boolean interior(boolean coast, int dx, int dz) {
        return coast ? dx >= 1 && dx <= 14 && dz >= 1 && dz <= 14 : HabitatDecor.poolInterior(dx, dz);
    }

    static boolean rock(BlockState s) {
        return s.is(STONE) || s.is(ANDESITE) || s.is(DIORITE) || s.is(GRANITE) || s.is(TUFF) || s.is(CALCITE);
    }

    static boolean substrate(String biome, BlockState surface, BlockState floor) {
        if (SHORE.equals(biome)) return rock(surface) && rock(floor);
        if (!HabitatDecor.bank(surface) || !HabitatDecor.bank(floor)) return false;
        return switch (biome) {
            case SALT_FLAT -> BiomeSoil.evaporiteHost(surface.getBlock());
            case FEN, TUNDRA, PARAMO -> DecorClearance.isSoil(surface);
            default -> false;
        };
    }

    private static boolean suitable(DecorClearance ctx, String biome, boolean ice,
                                    HydroField.Column column, int x, int y, int z) {
        boolean coast = SHORE.equals(biome);
        if (!interior(coast, x - ctx.x0, z - ctx.z0) || ctx.surfaceGround(x, z) != y
                || !ctx.get(x, y + 1, z).isAir() || !ctx.get(x, y + 2, z).isAir()
                || !substrate(biome, ctx.get(x, y, z), ctx.get(x, y - 1, z))
                || !coast && !HabitatDecor.bank(ctx.get(x, y - 2, z))) return false;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int nx = x + d.getStepX(), nz = z + d.getStepZ();
            if (!rim(ctx, coast, nx, y, nz) || !ctx.get(nx, y + 1, nz).getFluidState().isEmpty()) return false;
        }
        if (!biome.equals(DecorClearance.biomeId(ctx.biome(x, y + 1, z)))
                || ctx.freezes(x, y + 1, z) != ice || !ctx.clear(x, z, 4, 3) || ctx.nearArtificial(x, y, z))
            return false;
        ctx.field.column(x, z, column);
        if (column.wet()) return false;
        if (coast) return column.wetDistance > 3.5;
        return SALT_FLAT.equals(biome) || column.nearWater < y - 4 || column.wetDistance > 2;
    }

    // A neighbouring gravel or sand column may remain on a rock shore only
    // if its stack is supported. Never excavate it or build on it.
    private static boolean rim(DecorClearance ctx, boolean coast, int x, int y, int z) {
        BlockState s = ctx.get(x, y, z);
        if (coast) {
            for (int depth = 1; depth <= 12 && s.getBlock() instanceof FallingBlock; depth++) {
                if (!DecorClearance.isNaturalGround(s)) return false;
                s = ctx.get(x, y - depth, z);
            }
        }
        return HabitatDecor.bank(s) && !s.is(SNOW_BLOCK);
    }
}

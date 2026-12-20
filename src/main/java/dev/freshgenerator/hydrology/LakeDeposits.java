package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.HydroField;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Fine sediment in sheltered parts of a lake, exposed rock on its steeper sides.
 * Only the surface of an existing gravel bed changes. */
final class LakeDeposits {
    private LakeDeposits() { }

    static boolean place(DecorClearance ctx, HydroField.Column c, int x, int z) {
        if (!patch(c, ctx.noise, x, z)) return false;
        int y = (int) Math.ceil(c.terrain) - 1;
        if (!exposedGravel(ctx.get(x, y, z), ctx.get(x, y + 1, z))) return false;
        Block cover = cover(ctx.slope(x, z));
        if (cover == null || !ctx.clear(x, z, 3, 2) || ctx.nearArtificial(x, y, z)) return false;
        ctx.set(x, y, z, cover.defaultBlockState());
        return true;
    }

    static boolean patch(HydroField.Column c, GradientNoise noise, int x, int z) {
        // Five or more blocks of water above the floor, away from tributary channels.
        return c.kind == HydroField.LAKE && c.width == 0 && c.terrain <= c.water - 4
                && noise.fractal(x + 1827.0, z - 4541.0, 13, 2) > .23;
    }

    static boolean exposedGravel(BlockState bed, BlockState above) {
        return bed.is(Blocks.GRAVEL) && above.is(Blocks.WATER) && above.getFluidState().isSource();
    }

    static Block cover(double slope) {
        if (slope <= .36) return Blocks.CLAY;
        if (slope >= .60) return Blocks.STONE;
        return null;
    }
}

package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroClimate.Setting;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Small, irregular stands on the low, dry side of open lakes. */
final class LakeBankPlants {
    private LakeBankPlants() {}

    static boolean candidate(HydroField.Column c, Setting climate) {
        return c.wetDistance <= 3 && c.wetDistance >= 1 && c.kind == HydroField.NONE
                && c.nearWater > HydroModel.SEA_WATER && c.terrain >= c.nearWater && c.terrain <= c.nearWater + 2
                && !climate.arid && !climate.semiArid && climate != Setting.ARCTIC && climate != Setting.ALPINE;
    }

    static boolean patch(DecorClearance ctx, int x, int z, double distance) {
        double roll = ctx.unit(0x4C414B45L, x, z);
        if (roll >= .32) return false;
        double stand = ctx.patch(x, z, 9, -376, 208);
        return roll < (.32 - .07 * (distance - 1)) * Math.clamp((stand + .08) * 3, 0, 1);
    }

    // wetDistance is shared with rivers and ponds. Require the nearest shell to contain real
    // lake water at the same elevation. Lake mask distances are rounded down to quarter blocks.
    private static boolean openLake(DecorClearance ctx, int x, int z, HydroField.Column c) {
        double d = c.wetDistance;
        for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
            int r2 = dx * dx + dz * dz;
            if (r2 < d * d || r2 >= (d + .25) * (d + .25)) continue;
            var lake = ctx.field.lakeAt(x + dx, z + dz);
            if (lake == null || lake.lakeLevel() != c.nearWater) continue;
            var water = ctx.get(x + dx, c.nearWater, z + dz).getFluidState();
            if (!water.is(FluidTags.WATER) || !water.isSource()) continue;
            int ice = lake.ice;
            if (ice == 0) lake.ice = ice = HydroIce.decide(lake, ctx.generator, ctx.state, ctx.level.getSeaLevel());
            if (ice == HydroModel.Group.ICE_OPEN) return true;
        }
        return false;
    }

    static Block species(Setting climate, boolean muddy, double roll) {
        if (climate == Setting.BOREAL) return roll < .72 ? Blocks.FERN : Blocks.SHORT_GRASS;
        if ((muddy || climate == Setting.WETLAND) && roll < .14) return Blocks.BLUE_ORCHID;
        if (climate == Setting.TROPICAL && roll > .78) return Blocks.BUSH;
        if (climate == Setting.TEMPERATE && !muddy && roll < .10) return Blocks.AZURE_BLUET;
        return roll < .52 ? Blocks.FERN : Blocks.SHORT_GRASS;
    }

    static boolean place(DecorClearance ctx, int x, int z, HydroField.Column c, Setting climate) {
        if (!openLake(ctx, x, z, c) || ctx.slope(x, z) > .42) return false;
        int y = ctx.surfaceGround(x, z);
        if (y < c.nearWater || y > c.nearWater + 1 || !ctx.get(x, y + 1, z).isAir()) return false;
        var soil = ctx.get(x, y, z);
        if (!DecorClearance.isSoil(soil) || soil.is(Blocks.ROOTED_DIRT) || soil.is(Blocks.MYCELIUM)
                || ctx.freezes(x, y + 1, z) || !ctx.clear(x, z, 4, 3) || ctx.nearArtificial(x, y, z)) return false;
        Block plant = species(climate, soil.is(Blocks.MUD), ctx.unit(0x53484F52L, x, z));
        if (!ctx.decorEnabledAt(x, y + 1, z, DecorCategory.HYDRO_DECOR)
                || !ctx.decorEnabledAt(x, y + 1, z, plant == Blocks.BUSH ? DecorCategory.UNDERSTORY : DecorCategory.GROUND_FLORA))
            return false;
        var state = plant.defaultBlockState();
        if (!state.canSurvive(ctx.level, ctx.at.set(x, y + 1, z))) return false;
        ctx.set(x, y + 1, z, state);
        return true;
    }
}

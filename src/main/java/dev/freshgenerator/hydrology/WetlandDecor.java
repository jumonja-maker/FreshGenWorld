package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;

/** Sparse plant colonies following the local waterline. Keep the open centre of channels clear. */
final class WetlandDecor {
    private WetlandDecor() {}

    /** Oak seedlings can establish on the few hummocks between flooded flats. Keep open
     * reed beds and already shaded groves. Placement still goes through the live tree solver. */
    static boolean hummockOak(DecorClearance ctx) {
        if (!ctx.anyProbeBiome("minecraft:swamp"::equals)) return false;
        if (ctx.patch(ctx.x0+8,ctx.z0+8,65,29,-713)<-.18) return false;
        for (int i=0;i<7;i++) {
            int cell=(int)(256*ctx.unit(0x50454154L+i,ctx.x0,ctx.z0));
            int x=ctx.x0+(cell&15), z=ctx.z0+(cell>>4);
            int y=ctx.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG,x,z);
            if (y<63 || y>66 || !ctx.biome(x,y,z).is(Biomes.SWAMP)) continue;
            var bed=ctx.get(x,y-1,z);
            if (!bed.is(Blocks.MUD) && !bed.is(Blocks.GRASS_BLOCK) && !bed.is(Blocks.DIRT)) continue;
            if (!ctx.get(x,y,z).isAir() || !ctx.clear(x,z,6,4)) continue;
            boolean bank=ctx.get(x-3,62,z).is(Blocks.WATER) || ctx.get(x+3,62,z).is(Blocks.WATER)
                    || ctx.get(x,62,z-3).is(Blocks.WATER) || ctx.get(x,62,z+3).is(Blocks.WATER);
            if (bank && dev.freshgenerator.tree.DynamicTreeWorldgen.placeSpecies(ctx.level,
                    new net.minecraft.core.BlockPos(x,y,z),dev.freshgenerator.core.tree.TreeSpecies.OAK,false)) {
                ctx.invalidateGroundCache();
                return true;
            }
        }
        return false;
    }

    /** Only dress shallow, quiet fen water. Never lower a bank to make room for vegetation. */
    private static boolean fenMargin(DecorClearance ctx, HydroField.Column[] cols) {
        boolean placed = false;
        for (int i=0;i<256;i++) {
            var c=cols[i];
            if (c.kind == HydroField.RIVER || c.kind == HydroField.DRY) continue;
            int x=ctx.x0+(i&15), z=ctx.z0+(i>>4);
            if (ctx.unit(0xFE1074L,x,z) > .19 || ctx.patch(x,z,12,512,109) < -.03) continue;
            int y=ctx.chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x&15,z&15);
            if (y<62 || y>74 || !ctx.ownBiomeId(x,y,z).equals(LandBiomeRules.FEN)) continue;
            var water=ctx.get(x,y,z);
            if (!water.is(Blocks.WATER) || !water.getFluidState().isSource() || !ctx.get(x,y+1,z).isAir()
                    || ctx.freezes(x,y+1,z) || !ctx.clear(x,z,4,3) || ctx.nearArtificial(x,y,z)) continue;
            var bed=ctx.get(x,y-1,z);
            if (!(bed.is(Blocks.MUD) || bed.is(Blocks.CLAY) || bed.is(Blocks.DIRT))) continue;
            var pad=Blocks.LILY_PAD.defaultBlockState();
            if (!pad.canSurvive(ctx.level,ctx.at.set(x,y+1,z))) continue;
            ctx.set(x,y+1,z,pad);
            placed=true;
        }
        return placed;
    }

    static boolean place(DecorClearance ctx, HydroField.Column[] cols) {
        boolean placed = ctx.decorEnabled(LandBiomeRules.FEN, DecorCategory.HYDRO_DECOR)
                && ctx.anyProbeBiome(LandBiomeRules.FEN::equals) && fenMargin(ctx,cols);
        if (!ctx.anyProbeBiome(id -> id.equals("minecraft:swamp") || id.equals("minecraft:mangrove_swamp"))) return placed;
        for (int i=0; i<256; i++) {
            int x=ctx.x0+(i&15), z=ctx.z0+(i>>4);
            var c=cols[i];
            if (c.terrain < 58 || c.terrain > 67 || c.kind != HydroField.NONE || c.seaFree) continue;
            double patch=ctx.patch(x,z,19,541,-177);
            double roll=ctx.unit(0x46454e31L,x,z);
            if (patch < -.15 || roll > .16 + .44*patch) continue;
            var biome=ctx.biome(x,63,z);
            boolean salt=biome.is(Biomes.MANGROVE_SWAMP);
            if (!salt && !biome.is(Biomes.SWAMP) || ctx.freezes(x,63,z) || !ctx.clear(x,z,3,2)) continue;
            if (!ctx.decorEnabled(salt ? "minecraft:mangrove_swamp" : "minecraft:swamp", DecorCategory.HYDRO_DECOR)) continue;
            var water=ctx.get(x,62,z);
            if (water.is(Blocks.WATER) && water.getFluidState().isSource()) {
                var bed=ctx.get(x,61,z);
                if (!(bed.is(Blocks.CLAY) || bed.is(Blocks.MUD) || bed.is(Blocks.DIRT)
                        || bed.is(Blocks.SAND) || bed.is(Blocks.GRASS_BLOCK))) continue;
                if (!ctx.get(x,63,z).isAir()) continue;
                if (salt) {
                    var grass=Blocks.SEAGRASS.defaultBlockState();
                    if (!grass.canSurvive(ctx.level,ctx.at.set(x,62,z))) continue;
                    ctx.set(x,62,z,grass);
                } else {
                    ctx.set(x,63,z,Blocks.LILY_PAD.defaultBlockState());
                }
                placed=true;
                continue;
            }
            int y=ctx.surfaceGround(x,z);
            if (y<62 || y>65 || !ctx.get(x,y+1,z).isAir()) continue;
            var bed=ctx.get(x,y,z);
            if (!bed.is(Blocks.GRASS_BLOCK) && !bed.is(Blocks.MUD) && !bed.is(Blocks.DIRT)) continue;
            if (y<=63 && !salt && patch>.13 && bed.is(Blocks.GRASS_BLOCK)) {
                ctx.set(x,y,z,Blocks.MUD.defaultBlockState());
                placed=true;
            }
            if (roll>.12) continue;
            boolean shore=ctx.get(x-1,y,z).is(Blocks.WATER) || ctx.get(x+1,y,z).is(Blocks.WATER)
                    || ctx.get(x,y,z-1).is(Blocks.WATER) || ctx.get(x,y,z+1).is(Blocks.WATER);
            var plant=(shore && roll<.045 ? Blocks.FIREFLY_BUSH
                    : patch>.18 ? Blocks.FERN : Blocks.MOSS_CARPET).defaultBlockState();
            if (!plant.canSurvive(ctx.level,ctx.at.set(x,y+1,z))) continue;
            ctx.set(x,y+1,z,plant);
            placed=true;
        }
        return placed;
    }
}

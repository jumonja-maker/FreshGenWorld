package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.ForestHabitat;
import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.hydro.HydroClimate.Setting;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import dev.freshgenerator.flower.FlowerKind;
import dev.freshgenerator.flower.FlowerLife;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.levelgen.Heightmap;

import static dev.freshgenerator.flower.FlowerKind.*;

/** New terrestrial cohorts fill vacant microsites after native vegetation, never replace it. */
final class FlowerPatches {
    private static final double FIELD_LIMIT = .32, BANK_LIMIT = .46;

    private FlowerPatches() {}

    static boolean place(DecorClearance ctx, HydroField.Column[] columns, Setting[] climate) {
        // This is the additional wild cohort, independent of the existing biome and lake decor.
        if (!ctx.worldConfig.flowersEnabled() || !FreshWorld.is(ctx.generator)
                || !ctx.anyProbeDecorEnabled(DecorCategory.GROUND_FLORA)) return false;
        int count = 0;
        var adjacent = new HydroField.Column();
        // Traverse a full permutation, so the rare population cap cannot draw a north/south line.
        int offset = (int)(256 * ctx.unit(0x5EED, ctx.x0, ctx.z0));
        for (int n = 0; n < 256 && count < 18; n++) {
            int i = (offset + 109 * n) & 255;
            var col = columns[i];
            var zone = climate[i];
            if (col.wet() || zone.arid || zone == Setting.ARCTIC) continue;
            int x = ctx.x0 + (i & 15), z = ctx.z0 + (i >> 4);
            boolean near = col.wetDistance <= 4 && col.nearWater >= ctx.level.getSeaLevel();
            double lottery = ctx.unit(0x524F4F54, x, z);
            if (lottery > (near ? BANK_LIMIT : FIELD_LIMIT)) continue;
            double meadow = ctx.patch(x, z, 42, -281, 706);
            // Smaller hollows break the broad field into loose groups, with bare paths between them.
            double family = ctx.patch(x, z, 7.5, 328, -116) + .58 * ctx.patch(x, z, 3.8, -82, 517);
            double cover = coverage(meadow, family, near);
            // Until the freshwater check a coastal or cliffside location can still be upland.
            if (lottery >= cover && (!near || lottery >= coverage(meadow, family, false))) continue;
            int y = ctx.surfaceGround(x, z);
            if (y < ctx.level.getSeaLevel() || y + 2 > ctx.level.getMaxY()) continue;
            var soil = ctx.get(x, y, z);
            if (!(soil.is(Blocks.GRASS_BLOCK) || soil.is(Blocks.DIRT) || soil.is(Blocks.MUD)
                    || soil.is(Blocks.PODZOL) || soil.is(Blocks.MOSS_BLOCK))) continue;
            if (!ctx.get(x, y + 1, z).isAir() || !ctx.get(x, y + 2, z).isAir() || ctx.freezes(x, y + 1, z)) continue;
            String id = DecorClearance.biomeId(ctx.biome(x, y + 1, z));
            if (!ctx.decorEnabled(id, DecorCategory.GROUND_FLORA)) continue;

            int distance = near ? freshBank(ctx, x, y, z, adjacent) : 0;
            boolean bank = distance > 0;
            if (bank && !ctx.decorEnabled(id, DecorCategory.HYDRO_DECOR)) continue;
            var habitat = ForestHabitat.forBiome(id);
            if (habitat == null && !(bank && id.equals("minecraft:river"))
                    && !id.equals(LandBiomeRules.COLD_STEPPE) && !id.equals(LandBiomeRules.MIRE)) continue;
            if (habitat == ForestHabitat.MANGROVE || zone.semiArid && !bank) continue;
            double density = bank ? 1.0 / (1 + .39 * (distance - 1)) :
                    habitat == ForestHabitat.GRASSLAND ? 1.0 : habitat == ForestHabitat.WOODLAND ? .67 : .43;
            if (lottery >= (bank ? cover : coverage(meadow, family, false)) * density) continue;
            if (!ctx.clear(x, z, 5, 3) || ctx.nearArtificial(x, y, z) || ctx.slope(x, z) > .84) continue;

            float sky = exposure(ctx, x, y, z);
            if (sky < .19f) continue;
            float wet = moisture(zone, soil.is(Blocks.MUD), distance, ctx.patch(x, z, 64, 922, 273));
            double regional = ctx.patch(x, z, 280, 740, -503);
            double group = ctx.patch(x, z, 19, -132, 218);
            double mix = ctx.unit(0x50455441, x, z);
            var kind = select(id, wet, sky, bank, regional, group, mix);
            if (kind == null) continue;
            double fitness = kind.suitability(wet, sky);
            if (fitness < .24 || ctx.unit(0x42554453, x, z) > fitness * room(ctx, x, y, z)) continue;
            BlockPos pos = new BlockPos(x, y + 1, z);
            var state = kind.block.defaultBlockState();
            if (!ctx.level.ensureCanWrite(pos) || !state.canSurvive(ctx.level, pos)) continue;
            if (kind.block instanceof DoublePlantBlock && !ctx.level.ensureCanWrite(pos.above())) continue;
            // An adjacent chunk can still place native vegetation here. Keep only the proposal.
            FlowerLife.generated(ctx.chunk, pos, kind, wet, bank, ctx.seed);
            count++;
        }
        return count != 0;
    }

    static double coverage(double meadow, double family, boolean bank) {
        // Concentrate the extra shoots at the heart of a colony. Keep the low-signal
        // margins open instead of applying the same density increase across a biome.
        if (bank) return Math.clamp(.19 + .40 * meadow + .68 * family, 0, BANK_LIMIT);
        double signal = .006 + .145 * meadow + .198 * family;
        double core = Math.clamp((signal - .032) / .096, 0, 1);
        return Math.clamp(signal * (.74 + .96 * core * core * (3 - 2 * core)), 0, FIELD_LIMIT);
    }

    static float moisture(Setting zone, boolean mud, int distance, double patch) {
        double climate = switch (zone) {
            case TROPICAL, WETLAND -> .75;
            case SAVANNA, BADLANDS, DESERT -> .25;
            default -> .49;
        };
        double ambient = mud ? .84 : climate + .24 * patch;
        if (distance > 0) ambient = Math.max(ambient, .98 - .076 * distance);
        return (float)Math.clamp(ambient, 0, 1);
    }

    static FlowerKind select(String biome, float wet, float sky, boolean bank, double regional, double group, double mix) {
        if (bank || wet > .77f) {
            if (sky < .53f) return LILY_OF_THE_VALLEY;
            // Waterline, moist margin and drier meadow overlap. Keep the local stand's
            // dominant species but admit scattered neighbours on the same shoreline.
            double orchid = Math.clamp(.12 + 2.45 * (wet - .67) + .61 * group, .06, .84);
            if (mix < orchid) return BLUE_ORCHID;
            if (bank && wet < .77f && sky > .72f && mix > .74 + .15 * group) return OXEYE_DAISY;
            return AZURE_BLUET;
        }
        if (biome.equals(LandBiomeRules.MIRE) || biome.equals("minecraft:swamp") || biome.equals(LandBiomeRules.FEN))
            return BLUE_ORCHID;
        if (biome.equals("minecraft:cherry_grove") && wet >= .38f && sky >= .35f
                && mix < .47 + .38 * group) return PINK_PETALS;
        if (sky < .63f) return wet > .44f ? LILY_OF_THE_VALLEY : null;
        if (biome.equals("minecraft:sunflower_plains") && sky > .84f && group > .05 && mix < .53) return SUNFLOWER;
        if ((biome.equals("minecraft:meadow") || biome.equals("minecraft:plains")
                || biome.equals("minecraft:sunflower_plains")) && wet >= .38f && wet < .68f
                && group > -.08 && mix < .15 + .46 * group) return WILDFLOWERS;
        if ((biome.equals("minecraft:forest") || biome.equals("minecraft:birch_forest")
                || biome.equals("minecraft:flower_forest")) && mix < .24)
            return group > .15 ? LILAC : group < -.15 ? ROSE_BUSH : PEONY;
        if (biome.equals("minecraft:flower_forest") || biome.equals("minecraft:plains") && regional > .28) {
            double tulip = group + .14 * (mix - .5);
            if (tulip > -.2) return tulip < -.04 ? RED_TULIP : tulip < .14 ? ORANGE_TULIP :
                    tulip < .31 ? PINK_TULIP : WHITE_TULIP;
        }
        if (wet > .61f) return mix < .73 ? AZURE_BLUET : OXEYE_DAISY;
        double belt = regional + .54 * group + .14 * (mix - .5);
        if (mix < .095) return wet < .48f ? DANDELION : OXEYE_DAISY;
        return switch (Math.clamp((int)Math.floor(2.6 + belt * 5), 0, 5)) {
            case 0 -> POPPY;
            case 1 -> CORNFLOWER;
            case 2 -> OXEYE_DAISY;
            case 3 -> DANDELION;
            case 4 -> ALLIUM;
            default -> AZURE_BLUET;
        };
    }

    /** A river/lake footprint and a real exposed water surface at bank height must agree.
     * The nearest four rays distinguish the river lip from a high cliff or ocean. */
    private static int freshBank(DecorClearance ctx, int x, int y, int z, HydroField.Column nearby) {
        for (int distance = 1; distance <= 4; distance++) {
            for (int axis = 0; axis < 4; axis++) {
                int px = x + (axis == 0 ? distance : axis == 1 ? -distance : 0);
                int pz = z + (axis == 2 ? distance : axis == 3 ? -distance : 0);
                for (int h = y; h >= y - 1; h--) {
                    var water = ctx.get(px, h, pz).getFluidState();
                    if (!water.is(FluidTags.WATER) || !water.isSource()) continue;
                    var cover = ctx.get(px, h + 1, pz);
                    if (!cover.isAir() && !cover.is(Blocks.LILY_PAD)) continue;
                    ctx.field.column(px, pz, nearby);
                    if (nearby.water == h && (nearby.kind == HydroField.RIVER || nearby.kind == HydroField.LAKE))
                        return distance;
                }
            }
        }
        return 0;
    }

    // Skylight has not yet propagated at FEATURES. Estimate canopy openness from the five actual columns.
    private static float exposure(DecorClearance ctx, int x, int y, int z) {
        float total = 0;
        for (int i = 0; i < 5; i++) {
            int px = x + (i == 1 ? 2 : i == 2 ? -2 : 0);
            int pz = z + (i == 3 ? 2 : i == 4 ? -2 : 0);
            int top = ctx.level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, px, pz) - 1;
            float transmission = 1;
            for (int h = top; h > y + 1 && h >= top - 12; h--) {
                var state = ctx.get(px, h, pz);
                if (state.is(BlockTags.LEAVES)) transmission *= .69f;
                else if (state.isSolidRender() || state.is(BlockTags.LOGS)) {
                    transmission = 0;
                    break;
                }
            }
            total += transmission * (i == 0 ? .4f : .15f);
        }
        return total;
    }

    private static double room(DecorClearance ctx, int x, int y, int z) {
        int neighbours = 0;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var adjacent = ctx.get(x + dx, y + 1, z + dz);
            if (adjacent.is(BlockTags.FLOWERS) || adjacent.is(BlockTags.LOGS)) neighbours++;
        }
        return 1.0 / (1 + .35 * neighbours);
    }
}

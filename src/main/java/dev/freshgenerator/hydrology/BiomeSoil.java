package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.SnowLine;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

import java.util.Set;

import static dev.freshgenerator.core.hydro.HydroClimate.smooth;

/**
 * Soil catenas of the land biomes. Only changes the material of contiguous terrain
 * under the open sky, before structures, roots, ore veins and decoration. Native
 * profiles still define the deep horizons, flood beds and exposed stratigraphy.
 */
public final class BiomeSoil {
    private BiomeSoil() {}

    // Diorite is both BASE_STONE_OVERWORLD and STONE_ORE_REPLACEABLES. A vein
    // from a neighbour can reach it even after this chunk finishes decoration.
    // Both layers and the later polygon seams must be outside those targets.
    static boolean evaporiteHost(Block b) {
        return b == Blocks.CALCITE || b == Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.WHITE)
                || b == Blocks.DIORITE || b == Blocks.MUD || b == Blocks.CLAY
                || b == Blocks.PACKED_MUD || b == Blocks.TERRACOTTA || b == Blocks.SAND
                || b == Blocks.STONE || b == Blocks.GRAVEL || b == Blocks.ANDESITE || b == Blocks.GRANITE
                || b == Blocks.COPPER_ORE || b == Blocks.IRON_ORE || b == Blocks.COAL_ORE;
    }

    private static void sealPan(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int y, int z) {
        for (int depth = 0; depth < 2; depth++) {
            pos.set(x, y - depth, z);
            Block old = chunk.getBlockState(pos).getBlock();
            if (!evaporiteHost(old)) break;
            if (old != Blocks.CALCITE) chunk.setBlockState(pos, Blocks.CALCITE.defaultBlockState());
        }
    }

    static Block saltSeam(long seed, int x, int z, double wetDistance) {
        GradientNoise noise = DecorClearance.noiseOf(seed);
        double crust = noise.fractal(x - 1240.0, z + 910.0, 36.0, 2);
        double breakup = noise.value((x + 41.0) / 7.5, (z - 88.0) / 7.5);
        double visibility = smooth(-0.35, 0.42, crust + 0.32 * breakup);
        double seamWidth = 0.095 * visibility;
        if (seamWidth <= 0.004) return Blocks.CALCITE;
        double wx = x + 1.8 * noise.value((x + 317.0) / 14.0, (z - 521.0) / 14.0);
        double wz = z + 1.8 * noise.value((x - 613.0) / 14.0, (z + 289.0) / 14.0);
        double rim = BiomeMicroDecor.polygonalRim(seed, wx, wz, 14.5);
        if (rim > seamWidth) return Blocks.CALCITE;
        if (wetDistance <= 12 && rim < seamWidth * 0.32) return Blocks.PACKED_MUD;
        if (rim < seamWidth * 0.28 && visibility > 0.55) return Blocks.CLAY;
        return Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.WHITE);
    }

    private static String target(Holder<Biome> biome) {
        var key = biome.unwrapKey().orElse(null);
        if (key == null || !key.identifier().getNamespace().equals("freshgenerator")) return null;
        String path = key.identifier().getPath();
        return switch (path) {
            case "salt_flat", "volcanic_field", "alpine_heath", "tundra", "cold_steppe", "paramo",
                    "mire", "fen", "monsoon_forest", "dry_woodland" -> path;
            default -> null;
        };
    }

    private static boolean present(Set<Holder<Biome>> possibleBiomes) {
        // ChunkStatusTasks collected this set from the local palettes before buildTerrain.
        for (var biome : possibleBiomes) if (target(biome) != null) return true;
        return false;
    }

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings,
                             LandformDensity.World world, BiomeSource source, Set<Holder<Biome>> possibleBiomes) {
        if (settings.seaLevel() == dev.freshgenerator.core.hydro.HydroModel.SEA_LEVEL
                && possibleBiomes.stream().anyMatch(b -> b.is(net.minecraft.world.level.biome.Biomes.WINDSWEPT_HILLS))) {
            WindsweptShore.apply(chunk, state, settings);
        }
        if (!present(possibleBiomes)) return;
        HydroField field = HydrologyDensity.field(state, settings);
        if (field == null) return;
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        var pos = new BlockPos.MutableBlockPos();
        var c = new HydroField.Column();
        var terrain = field.model().terrain();
        GradientNoise noise = DecorClearance.noiseOf(state.seed());
        MountainRelief relief = null;
        BiomeMargins margins = null;
        double[] ash = null;
        Holder<Biome> lastBiome = null;
        String lastTarget = null;
        int minY = chunk.getMinY() + 2;
        int seaFloor = settings.seaLevel() - 1;
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int x = x0 + dx, z = z0 + dz;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz);
            if (y < minY) continue;
            // ChunkAccess.getBiome reads this chunk's stored paletted section in MC 26.4.
            Holder<Biome> holder = chunk.getBiome(x, y, z);
            String biome;
            if (holder == lastBiome) {
                biome = lastTarget;
            } else {
                lastBiome = holder;
                biome = lastTarget = target(holder);
            }
            if (biome == null) continue;
            if (biome.equals("salt_flat")) {
                sealPan(chunk, pos, x, y, z);
                continue;
            }
            if (y < seaFloor) continue;
            Block old = chunk.getBlockState(pos.set(x, y, z)).getBlock();
            // Native stone, scree, vent rock and lava flows have priority over pedogenesis.
            if (!soil(old)) continue;
            field.column(x, z, c);
            if (c.wet() || (c.wetIncludingSea() && y < seaFloor) || Math.abs(y - c.terrain) > 5) continue;
            if (relief == null) relief = new MountainRelief(terrain, x0, z0);
            double slope = relief.slope(dx, dz), hollow = relief.hollow(dx, dz);
            double bank = c.nearWater >= y - 4 ? 1 - smooth(1, 10, c.wetDistance) : 0;
            Block next;
            switch (biome) {
                case "volcanic_field" -> {
                    if (world == null) continue;
                    if (ash == null) ash = new double[] {
                            world.volcanicGround(x0, z0), world.volcanicGround(x0 + 16, z0),
                            world.volcanicGround(x0, z0 + 16), world.volcanicGround(x0 + 16, z0 + 16)};
                    next = volcanic(noise, x, z, slope, hollow, bank, relief.moisture(dx, dz),
                            SnowLine.bilinear(ash[0], ash[1], ash[2], ash[3], x, z));
                }
                case "paramo" -> next = paramo(noise, x, z, slope, hollow, bank,
                        SnowLine.biomeCold(relief.temperature(dx, dz), x, y + 20, z));
                case "cold_steppe" -> next = steppe(noise, x, z, slope, hollow, bank);
                case "alpine_heath" -> next = heath(noise, x, z, slope, hollow, bank);
                case "tundra" -> next = tundra(noise, x, z, hollow, bank);
                case "fen" -> next = fen(noise, x, z, hollow, bank);
                case "mire" -> {
                    if (margins == null) margins = BiomeMargins.sample(state, settings, source, field, x0, z0);
                    next = mireEdge(noise, x, z, hollow, bank, margins.taiga.at(dx, dz));
                }
                case "dry_woodland" -> next = woodland(noise, x, z, slope, hollow, bank);
                case "monsoon_forest" -> next = monsoon(noise, x, z, slope, hollow, bank);
                default -> { continue; }
            }
            // Neither loose gravel nor a steppe caliche outcrop belongs on a thin
            // cave roof. Preserve exposed walls and never fill a cavity.
            Block sub = subsoil(next, biome);
            if (sub != null) {
                pos.set(x, y - 1, z);
                Block under = chunk.getBlockState(pos).getBlock();
                if (soil(under) && under != sub) chunk.setBlockState(pos, sub.defaultBlockState());
            }
            if (next == Blocks.GRAVEL || next == Blocks.CALCITE) {
                var bed = chunk.getBlockState(pos.set(x, y - 1, z));
                if (!supportsExposedMineral(bed)) next = biome.equals("volcanic_field") ? Blocks.TUFF : Blocks.COARSE_DIRT;
            }
            if (old != next) chunk.setBlockState(pos.set(x, y, z), next.defaultBlockState());
        }
    }

    static boolean supportsExposedMineral(BlockState bed) {
        return bed.isSolidRender() && bed.getFluidState().isEmpty()
                && !(bed.getBlock() instanceof FallingBlock);
    }

    // Deliberately excludes gravel. In tundra this keeps the native cryoturbation
    // polygons intact. Rooted dirt belongs to live trees, never to a blanket profile.
    static boolean soil(Block b) {
        return b == Blocks.GRASS_BLOCK || b == Blocks.DIRT || b == Blocks.COARSE_DIRT
                || b == Blocks.PODZOL || b == Blocks.MOSS_BLOCK || b == Blocks.MUD;
    }

    static Block subsoil(Block top, String biome) {
        if (top == Blocks.MUD) return biome.equals("mire") ? Blocks.MUD : Blocks.CLAY;
        if (top == Blocks.BASALT || top == Blocks.SMOOTH_BASALT || top == Blocks.BLACKSTONE) return top;
        if (top == Blocks.GRAVEL && biome.equals("volcanic_field")) return Blocks.TUFF;
        if (top == Blocks.GRAVEL) return Blocks.COARSE_DIRT;
        if (top == Blocks.TUFF || top == Blocks.STONE || top == Blocks.ANDESITE || top == Blocks.GRANITE) return top;
        if (top == Blocks.PODZOL && !biome.equals("mire")) return Blocks.COARSE_DIRT;
        // Otherwise keep the biome's existing deeper profile (peat, gley, clay, ash, carbonate).
        return null;
    }

    /** The exposed lava ribs are colonised first from damp depressions and along the old flow margins. */
    static Block volcanic(GradientNoise noise, int x, int z, double slope, double hollow, double bank,
                          double moisture, double rock) {
        double flow = noise.value((x + .48 * z) / 17.5, (z - .48 * x) / 7.5);
        double grain = noise.value((x - 341.) / 3.8, (z + 956.) / 3.8);
        double deposit = noise.value((x - 729.) / 11, (z + 38.) / 11);
        double age = .73 * flow + .42 * deposit + .31 * grain
                + .19 * hollow + .14 * bank + .19 * (1 - smooth(.30, .96, rock))
                - .15 * smooth(.24, .89, slope);
        if (age < -.25) return grain < -.30 ? Blocks.BLACKSTONE
                : deposit < -.06 ? Blocks.BASALT : Blocks.SMOOTH_BASALT;
        if (age < -.01) return Blocks.TUFF;
        if (age < .18) return grain > .17 || slope > .55 ? Blocks.GRAVEL : Blocks.COARSE_DIRT;
        if (moisture < -.10 || deposit - grain < .10) return Blocks.GRASS_BLOCK;
        return hollow + bank + .30 * grain > .05 ? Blocks.MOSS_BLOCK : Blocks.PALE_MOSS_BLOCK;
    }

    /** Oblique deflation strips on the steppe. Caliche only reaches the surface on eroded scarps. */
    static Block steppe(GradientNoise noise, int x, int z, double slope, double hollow, double bank) {
        double wind = noise.value((x * .88 + z * .475) / 24, (z * .88 - x * .475) / 8);
        double sand = noise.value((x + 118.) / 4, (z - 1161.) / 4);
        double bare = wind + .34 * sand - .20 * hollow - .25 * bank + .18 * smooth(.16, .54, slope);
        if (slope >= .35 && bare > .76 && hollow < -.10) return Blocks.CALCITE;
        if (bare > .57) return Blocks.GRAVEL;
        if (bare > .205) return Blocks.COARSE_DIRT;
        return Blocks.GRASS_BLOCK;
    }

    /** Scoured ridges, short turf and acid humus with moss in the lee of a summit. */
    static Block heath(GradientNoise noise, int x, int z, double slope, double hollow, double bank) {
        double cushion = noise.fractal(x + 312., z - 847., 11, 2);
        double grit = noise.value((x - 93.) / 4.4, (z + 191.) / 4.4);
        double pocket = cushion + .31 * grit + .22 * hollow + .24 * bank;
        if ((slope >= .45 || hollow <= -.40) && pocket < -.26 - .10 * bank) {
            return grit > -.09 ? Blocks.GRAVEL : cushion < -.23 ? Blocks.ANDESITE : Blocks.STONE;
        }
        if (pocket > .31) return Blocks.MOSS_BLOCK;
        if (pocket > .14) return Blocks.PODZOL;
        if (pocket < -.27) return Blocks.COARSE_DIRT;
        return Blocks.GRASS_BLOCK;
    }

    /** Low sedge meadows. Clay holds water along channels, moss only forms on moist turf. */
    static Block fen(GradientNoise noise, int x, int z, double hollow, double bank) {
        double seep = noise.fractal(x - 1522., z + 222., 9.5, 2) + .32 * hollow + .40 * bank;
        if (seep > .23) return Blocks.MUD;
        if (seep > .02 && noise.value((x + 71.) / 4.8, (z - 416.) / 4.8) > .22) return Blocks.MOSS_BLOCK;
        return Blocks.GRASS_BLOCK;
    }

    /** Peat strings and flarks of a raised bog, with the driest summits tending to brown humus. */
    static Block mire(GradientNoise noise, int x, int z, double hollow, double bank) {
        double string = noise.value((x - .36 * z) / 18, (z + .36 * x) / 9);
        double hummock = noise.value((x + 400.) / 6.3, (z - 635.) / 6.3);
        double dry = string + .36 * hummock - .30 * hollow - .44 * bank;
        if (dry < -.36) return Blocks.MUD;
        if (dry > .495) return Blocks.COARSE_DIRT;
        if (dry > .29) return Blocks.PODZOL;
        if (dry > .015 && hummock < .03) return Blocks.PALE_MOSS_BLOCK;
        return Blocks.MOSS_BLOCK;
    }

    static Block mireEdge(GradientNoise noise, int x, int z, double hollow, double bank, double taiga) {
        Block peat = mire(noise, x, z, hollow, bank);
        if (taiga <= 0 || bank > .5 || peat == Blocks.MUD) return peat;
        double edge = BiomeMargins.fringe(noise, x, z, taiga) - .32 * bank - .16 * Math.clamp(hollow, 0, 1);
        if (edge > .29) return Blocks.GRASS_BLOCK;
        if (edge > .19 && peat != Blocks.MOSS_BLOCK) return Blocks.PODZOL;
        return peat;
    }

    /** Lichen cushions stay between the gravel polygons, clear of the saturated troughs. */
    static Block tundra(GradientNoise noise, int x, int z, double hollow, double bank) {
        double lens = noise.fractal(x - 935., z - 513., 12, 2);
        double peat = noise.value((x - 526.) / 5, (z + 233.) / 5);
        double rise = lens - .29 * hollow - .35 * bank + .39 * peat;
        if (rise > .237) return Blocks.PALE_MOSS_BLOCK;
        if (rise < -.275) return Blocks.MOSS_BLOCK;
        if (peat < -.30 && rise > -.18) return Blocks.COARSE_DIRT;
        return Blocks.GRASS_BLOCK;
    }

    /** Thick tussock humus gives way to moss in saddles, and to bare ash near the snow line. */
    static Block paramo(GradientNoise noise, int x, int z, double slope, double hollow, double bank, boolean nival) {
        double surge = noise.value((x + .28 * z) / 12, (z - .28 * x) / 9);
        double clump = noise.value((x - 627.) / 3.8, (z + 798.) / 3.8);
        double wet = surge + .37 * clump + .38 * hollow + .32 * bank - .13 * smooth(.12, .60, slope);
        if ((nival || slope >= .48) && wet < (nival ? -.05 : -.47))
            return clump < -.10 ? Blocks.ANDESITE : Blocks.TUFF;
        if (wet > .34 && slope < .52) return clump < .06 ? Blocks.PALE_MOSS_BLOCK : Blocks.MOSS_BLOCK;
        if (wet < -.345) return clump < -.20 ? Blocks.COARSE_DIRT : Blocks.PODZOL;
        return Blocks.GRASS_BLOCK;
    }

    /** Dry woodland. Hard-packed clearings can only be placed after trees have been sited. */
    static Block woodland(GradientNoise noise, int x, int z, double slope, double hollow, double bank) {
        double sun = noise.fractal(x - 171., z + 569., 13, 2);
        double dry = sun + .39 * noise.value((x - 133.) / 4.4, (z - 762.) / 4.4)
                - .27 * hollow - .29 * bank + .08 * smooth(.10, .55, slope);
        if (slope >= .35 && dry > .63) return Blocks.GRANITE;
        return dry > .12 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK;
    }

    /** A leached, dark bed in sheltered monsoon ravines, lighter seasonal litter on the ridges. */
    static Block monsoon(GradientNoise noise, int x, int z, double slope, double hollow, double bank) {
        double wash = noise.fractal(x + 1375., z + 243., 11.5, 2);
        double mat = noise.value((x + 602.) / 4.6, (z - 938.) / 4.6);
        double wet = wash + .32 * mat + .38 * hollow + .40 * bank - .08 * smooth(.20, .68, slope);
        if (bank > .50 && wet > .25) return Blocks.MUD;
        if (wet > .22 && hollow > .02 && mat > .14) return Blocks.MOSS_BLOCK;
        if (wet > .24) return Blocks.PODZOL;
        if (wet < -.28) return Blocks.COARSE_DIRT;
        return Blocks.GRASS_BLOCK;
    }
}

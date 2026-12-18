package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.List;

/** Natural water, arid-wash and coastal micro-decorations (Modules B1-B3, B5, C1-C2, D1, D3):
 * <ul>
 * <li><b>B1</b>: sparse underwater seagrass in calm lowland river reaches and lake shallows (none in fast mountain streams);</li>
 * <li><b>B2</b>: mossy/fern mist halo around waterfall plunge pools;</li>
 * <li><b>B3</b>: subtle stone-and-fern spring cradles at slope headwater stream origins (zero water changes);</li>
 * <li><b>B5</b>: rare warm dusk firefly-bush pockets beside oxbows and sheltered still waters;</li>
 * <li><b>C1</b>: ephemeral dry washes (wadis) along {@code HydroField.DRY} in arid lands;</li>
 * <li><b>C2</b>: narrow capillary mud/halophyte transition ring around salt-flat playas;</li>
 * <li><b>D1</b>: upper-beach foredune marram grass (dry grass anchoring sandy crests);</li>
 * <li><b>D3</b>: watertight rock tidepools on stony shores at Y63 with moss, seagrass and rare warm sea pickles.</li>
 * </ul>
 * Every placement obeys a triple rarity gate (niche x large patch x local fill), writes only own columns,
 * keeps clear of villages and roads, and checks survival/stability invariants. */
final class WaterCoastDecor {
    private WaterCoastDecor() { }

    static boolean place(DecorClearance ctx, HydroField.Column[] cols, HydroClimate.Setting[] settings) {
        boolean any = false;
        boolean oxbowNear = ctx.field.oxbowNearChunk(ctx.x0, ctx.z0);
        boolean playaNear = ctx.field.playaNearChunk(ctx.x0, ctx.z0);
        boolean hasBeachOrStony = ctx.anyProbeBiome(id -> id.equals("minecraft:beach") || id.equals("minecraft:stony_shore"));
        boolean nearSea = false;
        if (hasBeachOrStony) {
            for (int i = 0; i < 256; i++) {
                double m = cols[i].base;
                if (m >= 60.0 && m <= 72.0) { nearSea = true; break; }
            }
        }
        // Per-column passes: B1 (submerged seagrass), B5 (warm backwater fireflies), C1 (arid wadis),
        // C2 (salt-flat capillary rim), D1 (beach foredunes), D3 (rock tidepools).
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int idx = (dz << 4) | dx;
            int x = ctx.x0 + dx, z = ctx.z0 + dz;
            HydroField.Column c = cols[idx];
            HydroClimate.Setting s = settings[idx];
            int probeY = c.wet() ? c.water : Math.max(63, (int) Math.floor(c.terrain) + 1);
            if (!ctx.decorEnabledAt(x, probeY, z, DecorCategory.HYDRO_DECOR)) continue;
            if (c.wet()) {
                any |= submergedRiverbed(ctx, x, z, c, s);
                continue;
            }
            if (c.kind == HydroField.DRY) {
                any |= aridWadi(ctx, x, z, s);
            }
            if (playaNear && c.playa == HydroModel.NO_WATER) {
                any |= playaRim(ctx, x, z);
            }
            if (c.wetDistance <= 2.5) {
                any |= duskBackwater(ctx, x, z, c, s, oxbowNear);
            }
            if (nearSea && c.wetDistance > 3.5) {
                any |= coastalBeachAndTidepool(ctx, x, z, dx, dz);
            }
        }
        // Site-based passes with fast chunk gates: B2 (waterfall spray), B3 (headwater springs).
        any |= waterfallMist(ctx);
        any |= headwaterSprings(ctx);
        return any;
    }

    // ---- B1: Calm lowland riverbeds & lake shallows ---------------------------------------------------------------
    private static boolean submergedRiverbed(DecorClearance ctx, int x, int z, HydroField.Column c, HydroClimate.Setting s) {
        if (s == HydroClimate.Setting.ARCTIC || s == HydroClimate.Setting.ALPINE) return false;
        if (c.kind != HydroField.LAKE && !(c.kind == HydroField.RIVER && c.width >= 4.5)) return false;
        if (c.hold > c.water) return false; // skip riffles and rapid steps
        if (c.kind == HydroField.RIVER && ctx.slope(x, z) > 0.04) return false;
        if (ctx.freezes(x, c.water, z)) return false;
        // PatchGate (~28% of calm shallows) + LocalFill (~18%).
        if (ctx.patch(x, z, 120, 1400, -900) < 0.28) return false;
        if (ctx.unit(0x5EA6_7A55L, x, z) >= 0.18) return false;
        int floor = ctx.level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
        int depth = c.water - floor;
        if (depth < 1 || depth > 3) return false;
        BlockState bed = ctx.get(x, floor, z);
        if (!(bed.is(Blocks.SAND) || bed.is(Blocks.GRAVEL) || bed.is(Blocks.DIRT) || bed.is(Blocks.CLAY)
                || bed.is(Blocks.MUD) || bed.is(Blocks.GRASS_BLOCK))) return false;
        BlockState w1 = ctx.get(x, floor + 1, z);
        if (!w1.is(Blocks.WATER) || !w1.getFluidState().isSource()) return false;
        if (depth >= 3 && ctx.unit(0x7A11_5EA6L, x, z) < 0.25) {
            BlockState w2 = ctx.get(x, floor + 2, z);
            if (w2.is(Blocks.WATER) && w2.getFluidState().isSource()) {
                ctx.set(x, floor + 1, z, Blocks.TALL_SEAGRASS.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER));
                ctx.set(x, floor + 2, z, Blocks.TALL_SEAGRASS.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
                return true;
            }
        }
        ctx.set(x, floor + 1, z, Blocks.SEAGRASS.defaultBlockState());
        return true;
    }

    // ---- B2: Waterfall plunge-pool mist zone ----------------------------------------------------------------------
    private static boolean waterfallMist(DecorClearance ctx) {
        List<double[]> pools = ctx.field.plungePoolsNearChunk(ctx.x0, ctx.z0);
        if (pools.isEmpty()) return false;
        boolean any = false;
        for (double[] pool : pools) {
            double px = pool[0], pz = pool[1], r = pool[2];
            int waterLvl = (int) pool[3], fallTop = (int) pool[4];
            if (fallTop - waterLvl < 3) continue;
            HydroClimate.Setting s = ctx.field.model().setting(HydroModel.nodeAt((int) Math.floor(px), (int) Math.floor(pz)));
            if (s == HydroClimate.Setting.DESERT || s == HydroClimate.Setting.BADLANDS || s == HydroClimate.Setting.ARCTIC) continue;
            if (ctx.freezes((int) Math.floor(px), waterLvl, (int) Math.floor(pz))) continue;
            double reach = r + 4.5;
            int xMin = Math.max(ctx.x0, (int) Math.floor(px - reach));
            int xMax = Math.min(ctx.x0 + 15, (int) Math.ceil(px + reach));
            int zMin = Math.max(ctx.z0, (int) Math.floor(pz - reach));
            int zMax = Math.min(ctx.z0 + 15, (int) Math.ceil(pz + reach));
            for (int z = zMin; z <= zMax; z++) for (int x = xMin; x <= xMax; x++) {
                double d = Math.hypot(x + 0.5 - px, z + 0.5 - pz);
                if (d > reach) continue;
                int g = ctx.surfaceGround(x, z);
                if (g == Integer.MIN_VALUE || g < waterLvl - 1 || g > fallTop + 2) continue;
                if (!ctx.clear(x, z, 3, 2)) continue;
                double fade = 1.0 - Math.max(0, (d - r) / 4.5);
                double u = ctx.unit(0xFA11_59A7L, x, z);
                BlockState top = ctx.get(x, g, z);
                if (u < 0.52 * fade) {
                    if (top.is(Blocks.STONE) || top.is(Blocks.ANDESITE) || top.is(Blocks.COBBLESTONE) || top.is(Blocks.GRAVEL)) {
                        ctx.clearSoftAbove(x, g, z);
                        ctx.set(x, g, z, Blocks.MOSSY_COBBLESTONE.defaultBlockState());
                        any = true;
                    } else if (top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.DIRT) || top.is(Blocks.COARSE_DIRT)) {
                        ctx.clearSoftAbove(x, g, z);
                        ctx.set(x, g, z, Blocks.MOSS_BLOCK.defaultBlockState());
                        any = true;
                    }
                }
                BlockState above = ctx.get(x, g + 1, z);
                if (above.isAir() && !ctx.freezes(x, g + 1, z)) {
                    double p = ctx.unit(0xFA11_F32EL, x, z);
                    if (p < 0.16 * fade) {
                        BlockState fern = Blocks.FERN.defaultBlockState();
                        if (fern.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) { ctx.set(x, g + 1, z, fern); any = true; }
                    } else if (p < 0.24 * fade && ctx.get(x, g + 2, z).isAir()) {
                        BlockState lf = Blocks.LARGE_FERN.defaultBlockState();
                        if (lf.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) {
                            ctx.set(x, g + 1, z, lf.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER));
                            ctx.set(x, g + 2, z, lf.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
                            any = true;
                        }
                    } else if (p < 0.42 * fade) {
                        BlockState floor = ctx.get(x, g, z);
                        BlockState mc = Blocks.MOSS_CARPET.defaultBlockState();
                        if (floor.getFluidState().isEmpty()
                                && floor.isFaceSturdy(ctx.level, ctx.at.set(x, g, z), Direction.UP)
                                && mc.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) {
                            ctx.set(x, g + 1, z, mc);
                            any = true;
                        }
                    }
                }
                // Rare dim glow_lichen tucked strictly under overhanging wet rock beside the spray.
                if (d <= r + 3.0 && ctx.unit(0xFA11_610BL, x, z) < 0.08) {
                    for (int y = waterLvl + 1; y <= Math.min(fallTop, g - 1); y++) {
                        if (ctx.get(x, y, z).isAir() && ctx.get(x, y + 1, z).is(BlockTags.BASE_STONE_OVERWORLD)) {
                            ctx.set(x, y, z, Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(Direction.UP), true));
                            any = true;
                            break;
                        }
                    }
                }
            }
        }
        return any;
    }

    // ---- B3: Headwater spring cradles (zero water block edits -> zero leaks) --------------------------------------
    private static boolean headwaterSprings(DecorClearance ctx) {
        List<double[]> heads = ctx.field.headwatersNearChunk(ctx.x0, ctx.z0);
        if (heads.isEmpty()) return false;
        boolean any = false;
        for (double[] hw : heads) {
            double hx = hw[0], hz = hw[1], upX = hw[3], upZ = hw[4], sl = hw[5];
            int waterLvl = (int) hw[2];
            if (sl < 0.12) {
                any |= seepBanks(ctx, hw);
                continue;
            }
            if (sl > 0.72) continue;
            if (ctx.unit(0x5921_6EADL, Math.round(hx), Math.round(hz)) >= 0.60) continue;
            HydroClimate.Setting s = ctx.field.model().setting(HydroModel.nodeAt((int) Math.floor(hx), (int) Math.floor(hz)));
            if (s == HydroClimate.Setting.DESERT || s == HydroClimate.Setting.BADLANDS) continue;
            boolean cold = s == HydroClimate.Setting.ARCTIC || ctx.freezes((int) Math.floor(hx), waterLvl, (int) Math.floor(hz));
            int xMin = Math.max(ctx.x0, (int) Math.floor(hx - 3));
            int xMax = Math.min(ctx.x0 + 15, (int) Math.ceil(hx + 3));
            int zMin = Math.max(ctx.z0, (int) Math.floor(hz - 3));
            int zMax = Math.min(ctx.z0 + 15, (int) Math.ceil(hz + 3));
            for (int z = zMin; z <= zMax; z++) for (int x = xMin; x <= xMax; x++) {
                double dx = x + 0.5 - hx, dz = z + 0.5 - hz;
                double d = Math.hypot(dx, dz);
                if (d < 0.9 || d > 2.6) continue;
                // Uphill semicircular cradle only (never blocks the downstream exit of the creek).
                double dot = (dx * upX + dz * upZ) / d;
                if (dot < -0.25) continue;
                int g = ctx.surfaceGround(x, z);
                if (g == Integer.MIN_VALUE || g < waterLvl || g > waterLvl + 2) continue;
                if (!ctx.clear(x, z, 4, 3)) continue;
                BlockState top = ctx.get(x, g, z);
                if (!DecorClearance.isSoil(top) && !top.is(Blocks.STONE) && !top.is(Blocks.ANDESITE) && !top.is(Blocks.GRAVEL)) continue;
                double u = ctx.unit(0x5921_20CBL, x, z);
                if (d <= 2.1 && u < 0.62) {
                    BlockState rock = cold
                            ? (u < 0.32 ? Blocks.ANDESITE : Blocks.COBBLESTONE).defaultBlockState()
                            : (u < 0.42 ? Blocks.MOSSY_COBBLESTONE : Blocks.ANDESITE).defaultBlockState();
                    ctx.clearSoftAbove(x, g, z);
                    ctx.set(x, g, z, rock);
                    any = true;
                }
                if (!cold && ctx.get(x, g + 1, z).isAir()) {
                    double p = ctx.unit(0x5921_F32EL, x, z);
                    if (p < 0.28) {
                        BlockState fern = Blocks.FERN.defaultBlockState();
                        if (fern.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) { ctx.set(x, g + 1, z, fern); any = true; }
                    } else if (p < 0.48) {
                        BlockState mc = Blocks.MOSS_CARPET.defaultBlockState();
                        if (mc.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) { ctx.set(x, g + 1, z, mc); any = true; }
                    }
                }
            }
        }
        return any;
    }

    /** Dark sediment in the dry swale, restricted to the first two bank rows beside water.
     * The cold rim stays mineral. Leave trees, their roots, crops and structures untouched. */
    private static boolean seepBanks(DecorClearance ctx, double[] hw) {
        int hx = (int) Math.round(hw[0]), hz = (int) Math.round(hw[1]), y = (int) hw[2];
        var c = new HydroField.Column();
        boolean changed = false;
        for (int z = Math.max(ctx.z0, hz - 6); z <= Math.min(ctx.z0 + 15, hz + 6); z++)
            for (int x = Math.max(ctx.x0, hx - 6); x <= Math.min(ctx.x0 + 15, hx + 6); x++) {
                double dx = x - hw[0], dz = z - hw[1];
                if (dx * dx + dz * dz > 36 || dx * hw[3] + dz * hw[4] < -1.5) continue;
                ctx.field.column(x, z, c);
                if (c.wetIncludingSea() || c.nearWater != y || c.wetDistance > 1.6) continue;
                int g = ctx.surfaceGround(x, z);
                if (g < y || g > y + 1 || !ctx.get(x, g + 1, z).isAir()) continue;
                var top = ctx.get(x, g, z);
                if (!(top.is(Blocks.DIRT) || top.is(Blocks.COARSE_DIRT) || top.is(Blocks.GRASS_BLOCK)
                        || top.is(Blocks.SAND) || top.is(Blocks.GRAVEL))) continue;
                if (!ctx.clear(x, z, 4, 3) || ctx.nearArtificial(x, g, z)) continue;
                double u = ctx.unit(0x532A_7031L, x, z);
                if (u > 0.94 - 0.35 * c.wetDistance) continue;
                Block sediment = ctx.freezes(x, y, z) ? Blocks.ANDESITE
                        : u < 0.32 && c.wetDistance < 0.9 ? Blocks.MUD : Blocks.COARSE_DIRT;
                ctx.set(x, g, z, sediment.defaultBlockState());
                changed = true;
            }
        return changed;
    }

    // ---- B5: Rare warm dusk firefly-bush backwaters ---------------------------------------------------------------
    private static boolean duskBackwater(DecorClearance ctx, int x, int z, HydroField.Column c, HydroClimate.Setting s, boolean oxbowNear) {
        if (s == HydroClimate.Setting.DESERT || s == HydroClimate.Setting.BADLANDS
                || s == HydroClimate.Setting.ARCTIC || s == HydroClimate.Setting.ALPINE) return false;
        if (ctx.zoneTemperature(x, z) <= 0.25) return false;
        // PatchGate (~10% of warm still shores) + sparse micro-cluster.
        if (ctx.patch(x, z, 220, -3100, 1700) < 0.56) return false;
        if (ctx.unit(0xF12E_F17BL, x, z) >= 0.065) return false;
        int g = ctx.surfaceGround(x, z);
        if (g == Integer.MIN_VALUE || c.nearWater == HydroModel.NO_WATER || Math.abs(g - c.nearWater) > 2) return false;
        if (ctx.freezes(x, g + 1, z)) return false;
        if (!ctx.clear(x, z, 3, 2)) return false;
        // Skip biomes that already generate firefly bushes natively.
        String bid = ctx.biomeId(ctx.biome(x, g + 1, z));
        if (bid.equals(LandBiomeRules.FEN) || bid.equals(LandBiomeRules.MONSOON_FOREST)
                || bid.equals("minecraft:swamp") || bid.equals("minecraft:mangrove_swamp")) return false;
        // Require still water nearby (oxbow, lake shore, or wide calm river).
        boolean still = (oxbowNear && nearOxbowWater(ctx, x, z))
                || ctx.field.lakeAt(x + 2, z) != null || ctx.field.lakeAt(x - 2, z) != null
                || ctx.field.lakeAt(x, z + 2) != null || ctx.field.lakeAt(x, z - 2) != null;
        if (!still) {
            HydroField.Column probe = new HydroField.Column();
            for (Direction d : Direction.Plane.HORIZONTAL) {
                ctx.field.column(x + d.getStepX() * 2, z + d.getStepZ() * 2, probe);
                if (probe.wet() && (probe.kind == HydroField.LAKE || (probe.kind == HydroField.RIVER && probe.width >= 6.0 && probe.hold <= probe.water))) {
                    still = true; break;
                }
            }
        }
        if (!still) return false;
        BlockState top = ctx.get(x, g, z);
        if (!DecorClearance.isSoil(top)) return false;
        if (!ctx.get(x, g + 1, z).isAir()) return false;
        BlockState fb = Blocks.FIREFLY_BUSH.defaultBlockState();
        if (!fb.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) return false;
        ctx.set(x, g + 1, z, fb);
        return true;
    }

    private static boolean nearOxbowWater(DecorClearance ctx, int x, int z) {
        for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
            if (ctx.field.oxbowAt(x + dx, z + dz)) return true;
        }
        return false;
    }

    // ---- C1: Ephemeral arid washes — Wadis (HydroField.DRY) -------------------------------------------------------
    private static boolean aridWadi(DecorClearance ctx, int x, int z, HydroClimate.Setting s) {
        if (s != HydroClimate.Setting.DESERT && s != HydroClimate.Setting.BADLANDS && s != HydroClimate.Setting.SAVANNA) {
            String bid = ctx.biomeId(ctx.biome(x, (int) Math.floor(ctx.model(x, z)) + 1, z));
            if (!bid.equals(LandBiomeRules.SEMI_DESERT) && !bid.equals(LandBiomeRules.ARID_HIGHLANDS)) return false;
        }
        int g = ctx.surfaceGround(x, z);
        if (g == Integer.MIN_VALUE || g < 64 || ctx.freezes(x, g + 1, z)) return false;
        if (!ctx.clear(x, z, 3, 2)) return false;
        BlockState top = ctx.get(x, g, z);
        if (!(top.is(Blocks.SAND) || top.is(Blocks.RED_SAND) || top.is(Blocks.SANDSTONE) || top.is(Blocks.RED_SANDSTONE)
                || top.is(Blocks.COARSE_DIRT) || top.is(Blocks.GRAVEL) || top.is(Blocks.GRASS_BLOCK)
                || top.is(Blocks.DIRT) || top.is(BlockTags.TERRACOTTA))) return false;
        BlockState below = ctx.get(x, g - 1, z);
        if (below.isAir() || !below.getFluidState().isEmpty()) return false;
        BlockState above = ctx.get(x, g + 1, z);
        // Never replace sand underneath an existing cactus (audit dec-s3: cactus broke on packed_mud).
        if (above.is(Blocks.CACTUS) || above.is(Blocks.CACTUS_FLOWER)) return false;
        boolean any = false;
        // Patchy flash-flood alluvial thread (~40% of dry wash length — never a solid painted ribbon).
        double bedNoise = ctx.patch(x, z, 36, 4200, -1800);
        if (bedNoise > 0.12) {
            double u = ctx.unit(0xBAD1_BED5L, x, z);
            BlockState bed;
            if (top.is(Blocks.SAND)) {
                // Sun-bleached pale desert wash: packed mud, sandstone crust and light gravel (avoids harsh dark dirt stripes on cream dunes).
                bed = u < 0.45 ? Blocks.PACKED_MUD.defaultBlockState()
                        : u < 0.75 ? Blocks.SANDSTONE.defaultBlockState()
                        : Blocks.GRAVEL.defaultBlockState();
            } else {
                bed = u < 0.42 ? Blocks.COARSE_DIRT.defaultBlockState()
                        : u < 0.72 ? Blocks.PACKED_MUD.defaultBlockState()
                        : Blocks.GRAVEL.defaultBlockState();
            }
            if (!top.is(bed.getBlock())) {
                ctx.clearSoftAbove(x, g, z);
                ctx.set(x, g, z, bed);
                top = bed;
                any = true;
            }
        }
        // Sparse drought-adapted flora tapping subsurface moisture (~7-9% along wash, rare lone scrub bush).
        if (ctx.get(x, g + 1, z).isAir()) {
            double p = ctx.unit(0xBAD1_F102L, x, z);
            if (p < 0.0055 && ctx.clear(x, z, 5, 3) && !ctx.nearArtificial(x, g + 1, z) && !nearCactus(ctx, x, g + 1, z)) {
                // Rare lone thorny scrub or miniature dynamic desert acacia shrub (~1 per ~180-260 blocks of dry wash).
                int lx = x & 15, lz = z & 15;
                if (s == HydroClimate.Setting.SAVANNA && lx >= 1 && lx <= 14 && lz >= 1 && lz <= 14
                        && ctx.unit(0xBAD1_ACA1L, x, z) < 0.35 && top.is(Blocks.COARSE_DIRT)
                        && ctx.get(x, g + 2, z).isAir()) {
                    BlockState rootSoil = dev.freshgenerator.tree.DynamicRootySoilBlock.stateFor(
                            top, dev.freshgenerator.core.tree.TreeSpecies.ACACIA, 15);
                    if (rootSoil != null) {
                        ctx.set(x, g, z, rootSoil);
                        ctx.set(x, g + 1, z, dev.freshgenerator.tree.TreeBlocks
                                .branch(dev.freshgenerator.tree.WoodFamily.ACACIA, false)
                                .nodeState(3, false, 1 << Direction.DOWN.ordinal()));
                        BlockState leaf = Blocks.ACACIA_LEAVES.defaultBlockState()
                                .setValue(LeavesBlock.DISTANCE, 1).setValue(LeavesBlock.PERSISTENT, false);
                        ctx.set(x, g + 2, z, leaf);
                        for (Direction d : Direction.Plane.HORIZONTAL) {
                            int nx = x + d.getStepX(), nz = z + d.getStepZ();
                            if (ctx.get(nx, g + 1, nz).isAir() && !ctx.get(nx, g, nz).isAir()
                                    && ctx.unit(0xBAD1_1EAFL, nx, nz) < 0.65) {
                                ctx.set(nx, g + 1, nz, leaf);
                            }
                        }
                        return true;
                    }
                }
                BlockState bush = Blocks.BUSH.defaultBlockState();
                if (bush.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) { ctx.set(x, g + 1, z, bush); return true; }
            }
            if (p < 0.085) {
                BlockState plant = p < 0.050 ? Blocks.SHORT_DRY_GRASS.defaultBlockState()
                        : p < 0.068 ? Blocks.TALL_DRY_GRASS.defaultBlockState()
                        : Blocks.DEAD_BUSH.defaultBlockState();
                if (plant.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) {
                    ctx.set(x, g + 1, z, plant);
                    any = true;
                }
            }
        }
        return any;
    }

    // ---- C2: Capillary transition collar around salt-flat playas --------------------------------------------------
    private static boolean playaRim(DecorClearance ctx, int x, int z) {
        double d = ctx.field.playaDistance(x, z);
        if (d <= 0.0 || d > 6) return false;
        int g = ctx.surfaceGround(x,z);
        if (g == Integer.MIN_VALUE || !ctx.get(x,g+1,z).isAir()
                || ctx.ownBiomeId(x,g+1,z).equals(dev.freshgenerator.core.LandBiomeRules.SALT_FLAT)
                || !ctx.clear(x,z,4,3) || ctx.nearArtificial(x,g,z)) return false;
        BlockState top = ctx.get(x,g,z);
        if (!(top.is(Blocks.SAND) || top.is(Blocks.RED_SAND) || top.is(Blocks.COARSE_DIRT)
                || top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.PACKED_MUD) || top.is(Blocks.DIRT)
                || top.is(Blocks.GRAVEL))) return false;
        boolean any = false;
        double n = ctx.patch(x,z,13,6300,2900);
        double u = ctx.unit(0x5A1721A1L,x,z);
        if (d < 3.4 + 1.1*n && u < .86 - .15*d) {
            BlockState crust = (u < .32 - .05*d ? Blocks.CALCITE : d < 2 ? Blocks.PACKED_MUD : Blocks.COARSE_DIRT)
                    .defaultBlockState();
            if (crust.canSurvive(ctx.level,ctx.at.set(x,g,z))) {
                ctx.set(x,g,z,crust);
                any = true;
            }
        }
        if (d >= 1 && ctx.unit(0x5A174A10L,x,z) < .081 * HabitatDecor.stand(n,ctx.patch(x,z,4,918,-714),0)) {
            var flora = (u < .65 ? Blocks.SHORT_DRY_GRASS : Blocks.DEAD_BUSH).defaultBlockState();
            if (flora.canSurvive(ctx.level,ctx.at.set(x,g+1,z))) {
                ctx.set(x,g+1,z,flora);
                any = true;
            }
        }
        return any;
    }

    // ---- D1 (Foredune grass) & D3 (Watertight rock tidepools) -----------------------------------------------------
    private static boolean coastalBeachAndTidepool(DecorClearance ctx, int x, int z, int dx, int dz) {
        // Fast patch/unit pre-filter BEFORE any surfaceGround or biome lookup.
        String bid = ctx.ownBiomeId(x, 65, z);
        if (bid.equals("minecraft:stony_shore")) {
            if (dx < 1 || dx > 14 || dz < 1 || dz > 14) return false;
            if (ctx.unit(0x71DE_9001L, x, z) >= 0.065 || ctx.patch(x, z, 120, 7700, -3300) < 0.12) return false;
            int g = ctx.surfaceGround(x, z);
            if ((g == 63 || g == 64) && !ctx.freezes(x, g + 1, z)) return rockTidepool(ctx, x, z, g);
            return false;
        }
        if (bid.equals("minecraft:beach")) {
            double u = ctx.unit(0xD04E_62A5L, x, z);
            if (u >= 0.16 || ctx.patch(x, z, 140, -5400, 4100) < 0.25) return false;
            int g = ctx.surfaceGround(x, z);
            if (g < 65 || g > 68 || ctx.freezes(x, g + 1, z)) return false;
            if (!ctx.get(x, g, z).is(Blocks.SAND) || !ctx.get(x, g + 1, z).isAir()) return false;
            if (!ctx.clear(x, z, 3, 2)) return false;
            BlockState grass = u < 0.128 ? Blocks.SHORT_DRY_GRASS.defaultBlockState() : Blocks.TALL_DRY_GRASS.defaultBlockState();
            if (!grass.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) return false;
            ctx.set(x, g + 1, z, grass);
            return true;
        }
        return false;
    }

    private static boolean rockTidepool(DecorClearance ctx, int x, int z, int y) {
        if (ctx.patch(x, z, 120, 7700, -3300) < 0.12) return false;
        if (ctx.unit(0x71DE_9001L, x, z) >= 0.065) return false;
        BlockState top = ctx.get(x, y, z);
        if (!(top.is(Blocks.STONE) || top.is(Blocks.ANDESITE) || top.is(Blocks.GRANITE) || top.is(Blocks.DIORITE) || top.is(Blocks.GRAVEL))) return false;
        if (!ctx.get(x, y + 1, z).isAir()) return false;
        BlockState floor = ctx.get(x, y - 1, z);
        if (floor.isAir() || !floor.getFluidState().isEmpty() || !floor.isSolid()) return false;
        // Strict watertight enclosure: all 4 horizontal neighbours at y must be solid rock (zero possible leak).
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockState nb = ctx.get(x + d.getStepX(), y, z + d.getStepZ());
            if (nb.isAir() || !nb.getFluidState().isEmpty() || !nb.isSolid() || DecorClearance.isArtificial(nb)) return false;
        }
        if (!ctx.clear(x, z, 4, 3)) return false;
        double v = ctx.unit(0x71DE_11FEL, x, z);
        if (v < 0.40) {
            ctx.set(x, y, z, Blocks.SEAGRASS.defaultBlockState());
        } else if (v < 0.55 && ctx.zoneTemperature(x, z) > 0.20) {
            int pickles = 1 + (int) (ctx.unit(0x71DE_91C5L, x, z) * 2);
            ctx.set(x, y, z, Blocks.SEA_PICKLE.defaultBlockState()
                    .setValue(SeaPickleBlock.PICKLES, pickles)
                    .setValue(SeaPickleBlock.WATERLOGGED, true));
        } else {
            ctx.set(x, y, z, Blocks.WATER.defaultBlockState());
        }
        // Subtle wet mossy lip on 1-2 rim stones.
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int nx = x + d.getStepX(), nz = z + d.getStepZ();
            BlockState nb = ctx.get(nx, y, nz);
            if ((nb.is(Blocks.STONE) || nb.is(Blocks.ANDESITE)) && ctx.unit(0x71DE_A055L, nx, nz) < 0.42) {
                ctx.clearSoftAbove(nx, y, nz);
                ctx.set(nx, y, nz, Blocks.MOSSY_COBBLESTONE.defaultBlockState());
            }
        }
        return true;
    }

    private static boolean nearCactus(DecorClearance ctx, int x, int y, int z) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (ctx.get(x + d.getStepX(), y, z + d.getStepZ()).is(Blocks.CACTUS)) return true;
        }
        return false;
    }
}

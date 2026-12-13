package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.SnowLine;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.landform.LandformDensity;
import dev.freshgenerator.underground.UnderLayers;
import net.minecraft.core.Direction;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FlowerBedBlock;
import net.minecraft.world.level.block.GlowLichenBlock;
import net.minecraft.world.level.block.LeafLitterBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SegmentableBlock;
import net.minecraft.world.level.block.ShelfMushroomBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

/** Ecological surface micro-decorations for forests, ecotones, treelines, arid dunes, karst rims,
 * alpine ridges and forest road verges (Modules A1, A3-A5, C3, E1-E2, F2).
 * <p>No glacial erratic boulders (forbidden by user rule 04.12), no fantasy props, and every pass uses
 * a cheap chunk-level gate plus triple rarity filtering (niche x large patch x local fill) so 80-92%
 * of every biome stays clean, open natural ground. */
final class BiomeMicroDecor {
    private BiomeMicroDecor() { }

    static boolean place(DecorClearance ctx, NoiseGeneratorSettings settings,
                         HydroField.Column[] cols, HydroClimate.Setting[] settingsArr) {
        boolean any = false;
        int cx = ctx.x0 + 8, cz = ctx.z0 + 8;
        double centerH = ctx.model(cx, cz);
        // Ocean chunks below sea level need zero terrestrial micro-decorations.
        if (centerH < 61.0 && ctx.model(ctx.x0, ctx.z0) < 61.0 && ctx.model(ctx.x0 + 15, ctx.z0) < 61.0
                && ctx.model(ctx.x0, ctx.z0 + 15) < 61.0 && ctx.model(ctx.x0 + 15, ctx.z0 + 15) < 61.0) {
            return false;
        }
        double centerT = ctx.zoneTemperature(cx, cz);
        // Fast chunk-level gates using already-stored 3x3 chunk biomes (zero uncached noise-biome recomputation!).
        boolean treelineChunk = centerH >= 90.0 && !SnowLine.cold(centerT, cx, (int) Math.floor(centerH) - 10, cz)
                && SnowLine.cold(centerT, cx, (int) Math.ceil(centerH) + 26, cz);
        boolean highChunk = centerH >= 88.0;
        boolean edgeChunk = isForestEdgeChunk(ctx, cx, cz, Math.max(64, (int) Math.floor(centerH) + 1));
        boolean hasDamp = ctx.anyProbeBiome(BiomeMicroDecor::isDampMushroomForest);
        boolean hasLitter = ctx.anyProbeBiome(BiomeMicroDecor::isDeciduousLitterForest);
        boolean hasUnderstory = ctx.anyProbeBiome(BiomeMicroDecor::isUnderstoryForestBiome);
        boolean hasDesert = ctx.anyProbeBiome(id -> id.equals("minecraft:desert") || id.equals(LandBiomeRules.SEMI_DESERT));
        boolean hasAlpineTundra = highChunk || ctx.anyProbeBiome(id -> id.equals(LandBiomeRules.TUNDRA) || id.equals(LandBiomeRules.ALPINE_HEATH));
        boolean hasFenMire = ctx.anyProbeBiome(id -> id.equals(LandBiomeRules.FEN) || id.equals(LandBiomeRules.MIRE));
        boolean hasCloudForest = ctx.anyProbeBiome(id -> id.equals(LandBiomeRules.CLOUD_FOREST));
        boolean hasSaltFlat = ctx.anyProbeBiome(id -> id.equals(LandBiomeRules.SALT_FLAT));
        boolean hasParamo = ctx.anyProbeBiome(id -> id.equals(LandBiomeRules.PARAMO));
        boolean checkRoadVerge = ctx.anyProbeBiome(BiomeMicroDecor::isDenseForestId) && ctx.hasRoadsNearChunk();

        if (hasDamp || hasLitter || hasUnderstory || edgeChunk || treelineChunk || hasDesert
                || hasAlpineTundra || hasFenMire || hasCloudForest || hasSaltFlat || hasParamo || checkRoadVerge) {
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int idx = (dz << 4) | dx;
                HydroField.Column c = cols[idx];
                if (c.wet()) continue;
                int x = ctx.x0 + dx, z = ctx.z0 + dz;
                int estY = Math.max(64, (int) Math.floor(c.terrain) + 1);
                String bid = ctx.ownBiomeId(x, estY, z);
                boolean doDamp = hasDamp && isDampMushroomForest(bid);
                boolean doLitter = hasLitter && isDeciduousLitterForest(bid);
                boolean doUnderstory = hasUnderstory && isUnderstoryForestBiome(bid);
                boolean doDesert = hasDesert && (bid.equals("minecraft:desert") || bid.equals(LandBiomeRules.SEMI_DESERT));
                boolean doAlpine = hasAlpineTundra && (highChunk || bid.equals(LandBiomeRules.TUNDRA) || bid.equals(LandBiomeRules.ALPINE_HEATH));
                boolean doFenMire = hasFenMire && (bid.equals(LandBiomeRules.FEN) || bid.equals(LandBiomeRules.MIRE));
                boolean doCloud = hasCloudForest && bid.equals(LandBiomeRules.CLOUD_FOREST);
                boolean doSalt = hasSaltFlat && bid.equals(LandBiomeRules.SALT_FLAT);
                boolean doParamo = hasParamo && bid.equals(LandBiomeRules.PARAMO);
                boolean doRoad = checkRoadVerge && isDenseForestId(bid);
                if (!doDamp && !doLitter && !doUnderstory && !edgeChunk && !treelineChunk && !doDesert
                        && !doAlpine && !doFenMire && !doCloud && !doSalt && !doParamo && !doRoad) continue;
                // Only scan real blocks when at least one pass is active in this column.
                int g = ctx.surfaceGround(x, z);
                if (g == Integer.MIN_VALUE || g < 63) continue;
                if (doDamp) any |= shelfMushroom(ctx, x, z, g);
                if (doLitter) any |= canopyLeafLitter(ctx, x, z, g);
                if (doUnderstory) any |= canopyUnderstory(ctx, x, z, g, bid);
                if (edgeChunk) any |= forestEdgeFlora(ctx, x, z, g, bid);
                if (treelineChunk && g >= 100 && c.wetDistance >= 4.0) any |= treelineKrummholz(ctx, x, z, g, bid);
                if (doDesert) any |= desertMicroDecor(ctx, x, z, g);
                if (doAlpine) any |= alpineAndTundraMicro(ctx, x, z, g, bid, c.wetDistance);
                if (doFenMire) any |= fenAndMireEndemic(ctx, x, z, g, bid, c.wetDistance);
                if (doCloud) any |= cloudForestEndemic(ctx, x, z, g);
                if (doSalt) any |= saltFlatEndemic(ctx, x, z, g, c.wetDistance);
                if (doParamo) any |= paramoEndemic(ctx, x, z, g, c.wetDistance);
                if (doRoad) any |= forestRoadVerge(ctx, x, z, g);
            }
        }
        // E1: Karst cave-mouth surface "cool breath" halo (only in karst provinces).
        any |= karstMouthBreath(ctx, settings, centerT, settingsArr[136]);
        return any;
    }

    // ---- A1: Bracket fungi (shelf_mushroom) on damp shaded tree trunks --------------------------------------------
    private static boolean shelfMushroom(DecorClearance ctx, int x, int z, int g) {
        if (ctx.patch(x, z, 160, 2100, -4700) < 0.38) return false;
        // Scan 1..3 blocks up for a real unstripped tree trunk (fast exit on non-trunk columns).
        for (int dy = 1; dy <= 3; dy++) {
            int y = g + dy;
            BlockState s = ctx.get(x, y, z);
            if (!s.is(BlockTags.LOGS) || isStrippedLog(s)) continue;
            if (ctx.unit(0x54E1_F001L, x * 31L + y, z) >= 0.085) continue;
            if (!hasLeavesAbove(ctx, x, y, z)) return false;
            if (!ctx.clear(x, z, 4, 3)) return false;
            // Shaded side preference: north or east bark.
            Direction dir = ctx.unit(0x54E1_D120L, x, z) < 0.6 ? Direction.NORTH : Direction.EAST;
            int nx = x + dir.getStepX(), nz = z + dir.getStepZ();
            if (!ctx.own(nx, nz) || !ctx.get(nx, y, nz).isAir()) continue;
            int age = ctx.unit(0x54E1_A6E0L, nx, nz) < 0.55 ? 0 : 1;
            BlockState mush = Blocks.SHELF_MUSHROOM.defaultBlockState()
                    .setValue(ShelfMushroomBlock.FACING, dir)
                    .setValue(ShelfMushroomBlock.AGE, age);
            if (mush.canSurvive(ctx.level, ctx.at.set(nx, y, nz))) {
                ctx.set(nx, y, nz, mush);
                return true;
            }
        }
        return false;
    }

    private static boolean hasLeavesAbove(DecorClearance ctx, int x, int y0, int z) {
        for (int dy = 2; dy <= 38; dy++) {
            if (ctx.get(x, y0 + dy, z).is(BlockTags.LEAVES)) return true;
        }
        return false;
    }

    private static boolean isStrippedLog(BlockState s) {
        if (s.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock b) return b.stripped();
        return s.is(Blocks.STRIPPED_OAK_LOG) || s.is(Blocks.STRIPPED_SPRUCE_LOG) || s.is(Blocks.STRIPPED_BIRCH_LOG)
                || s.is(Blocks.STRIPPED_JUNGLE_LOG) || s.is(Blocks.STRIPPED_ACACIA_LOG) || s.is(Blocks.STRIPPED_DARK_OAK_LOG)
                || s.is(Blocks.STRIPPED_MANGROVE_LOG) || s.is(Blocks.STRIPPED_CHERRY_LOG) || s.is(Blocks.STRIPPED_PALE_OAK_LOG)
                || s.is(Blocks.STRIPPED_POPLAR_LOG);
    }

    // ---- A3: Canopy-driven leaf litter strictly beneath deciduous crowns (only biomes without heavy native litter) -
    private static boolean canopyLeafLitter(DecorClearance ctx, int x, int z, int g) {
        if (ctx.patch(x, z, 140, -1900, 6200) < 0.32) return false;
        double u = ctx.unit(0x1EAF_1177L, x, z);
        if (u >= 0.16) return false;
        if (ctx.freezes(x, g + 1, z)) return false;
        if (!ctx.get(x, g + 1, z).isAir()) return false;
        BlockState top = ctx.get(x, g, z);
        if (!DecorClearance.isSoil(top)) return false;
        // Require a real deciduous leaf directly overhead (0% on open clearings, 0% under pure spruce).
        boolean deciduousOver = false;
        for (int dy = 2; dy <= 38; dy++) {
            BlockState s = ctx.get(x, g + dy, z);
            if (isDeciduousLeaves(s)) { deciduousOver = true; break; }
            if (s.is(Blocks.SPRUCE_LEAVES) || s.is(Blocks.PALE_OAK_LEAVES)) return false;
        }
        if (!deciduousOver) return false;
        if (!ctx.clear(x, z, 3, 2)) return false;
        boolean nearTrunk = false;
        for (int dz = -2; dz <= 2 && !nearTrunk; dz++) for (int dx = -2; dx <= 2; dx++) {
            if (ctx.get(x + dx, g + 1, z + dz).is(BlockTags.LOGS)) { nearTrunk = true; break; }
        }
        int amount = nearTrunk ? (u < 0.12 ? 4 : 3) : (u < 0.14 ? 2 : 1);
        BlockState litter = Blocks.LEAF_LITTER.defaultBlockState()
                .setValue(SegmentableBlock.AMOUNT, amount)
                .setValue(LeafLitterBlock.FACING, DecorClearance.horizontalDir(ctx.unit(0x1EAF_D120L, x, z)));
        if (!litter.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) return false;
        ctx.set(x, g + 1, z, litter);
        return true;
    }

    private static boolean isDeciduousLeaves(BlockState s) {
        return s.is(Blocks.OAK_LEAVES) || s.is(Blocks.BIRCH_LEAVES) || s.is(Blocks.DARK_OAK_LEAVES)
                || s.is(Blocks.CHERRY_LEAVES) || s.is(Blocks.JUNGLE_LEAVES) || s.is(Blocks.ACACIA_LEAVES)
                || s.is(Blocks.YELLOW_POPLAR_LEAVES) || s.is(Blocks.ORANGE_POPLAR_LEAVES) || s.is(Blocks.RED_POPLAR_LEAVES);
    }

    // ---- A3b: Canopy-coupled forest understory (conifer shade vs broadleaf shade vs sunlit canopyGap flush) ------
    private static boolean canopyUnderstory(DecorClearance ctx, int x, int z, int g, String bid) {
        double u = ctx.unit(0xCA00_9E71L, x, z);
        if (u >= 0.14) return false;
        if (ctx.freezes(x, g + 1, z)) return false;
        if (!ctx.get(x, g + 1, z).isAir()) return false;
        BlockState top = ctx.get(x, g, z);
        if (!DecorClearance.isSoil(top)) return false;
        // Classify real overhead foliage directly above this floor cell.
        boolean coniferOver = false, broadleafOver = false;
        for (int dy = 2; dy <= 36; dy++) {
            BlockState s = ctx.get(x, g + dy, z);
            if (s.is(BlockTags.LEAVES)) {
                if (s.is(Blocks.SPRUCE_LEAVES) || s.is(Blocks.PALE_OAK_LEAVES)) coniferOver = true;
                else broadleafOver = true;
                break;
            }
        }
        double gap = ForestStandModel.canopyGap(ctx.seed ^ 0x6F7265737445434FL, x, z, 0.72);
        BlockState flora = null;
        boolean tall = false;
        if (coniferOver) {
            // Sparse mossy/mushroom floor under dark spruce/pine canopies (no sunlit weeds).
            if (u >= 0.055 || ctx.patch(x, z, 110, 4100, -2900) < 0.12) return false;
            if (u < 0.022) flora = Blocks.MOSS_CARPET.defaultBlockState();
            else if (u < 0.036) flora = Blocks.BROWN_MUSHROOM.defaultBlockState();
            else if (u < 0.044) flora = Blocks.RED_MUSHROOM.defaultBlockState();
            else flora = Blocks.FERN.defaultBlockState();
        } else if (!broadleafOver && gap >= 0.62 && isDenseForestId(bid)) {
            // Sunlit canopy light-well inside a closed forest: burst of ferns, berries, bushes & wildflowers.
            if (u >= 0.12 || !hasNearbyCanopy(ctx, x, g, z)) return false;
            boolean cool = bid.contains("taiga") || bid.equals("minecraft:grove") || ctx.zoneTemperature(x, z) < 0.05;
            boolean humid = bid.equals(LandBiomeRules.CLOUD_FOREST) || bid.equals(LandBiomeRules.MONSOON_FOREST)
                    || bid.equals("minecraft:jungle") || bid.equals("minecraft:sparse_jungle");
            if (cool) {
                if (u < 0.040) flora = Blocks.FERN.defaultBlockState();
                else if (u < 0.064 && ctx.get(x, g + 2, z).isAir()) { flora = Blocks.LARGE_FERN.defaultBlockState(); tall = true; }
                else if (u < 0.095) flora = Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, u < 0.080 ? 1 : 2);
                else flora = Blocks.BUSH.defaultBlockState();
            } else if (humid) {
                if (u < 0.048) flora = Blocks.FERN.defaultBlockState();
                else if (u < 0.080 && ctx.get(x, g + 2, z).isAir()) { flora = Blocks.LARGE_FERN.defaultBlockState(); tall = true; }
                else if (u < 0.098) flora = Blocks.AZALEA.defaultBlockState();
                else flora = Blocks.MOSS_CARPET.defaultBlockState();
            } else {
                if (u < 0.042) flora = Blocks.FERN.defaultBlockState();
                else if (u < 0.068 && ctx.get(x, g + 2, z).isAir()) { flora = Blocks.LARGE_FERN.defaultBlockState(); tall = true; }
                else if (u < 0.095) flora = Blocks.WILDFLOWERS.defaultBlockState()
                        .setValue(FlowerBedBlock.AMOUNT, 1 + (int) (ctx.unit(0xCA00_FA01L, x, z) * 3))
                        .setValue(FlowerBedBlock.FACING, DecorClearance.horizontalDir(ctx.unit(0xCA00_D120L, x, z)));
                else flora = Blocks.BUSH.defaultBlockState();
            }
        } else if (broadleafOver) {
            // Dappled broadleaf shade: subtle shade ferns and damp mushrooms.
            if (u >= 0.042 || ctx.patch(x, z, 120, -3200, 5100) < 0.18) return false;
            if (u < 0.022) flora = Blocks.FERN.defaultBlockState();
            else if (u < 0.032) flora = Blocks.BROWN_MUSHROOM.defaultBlockState();
            else flora = Blocks.MOSS_CARPET.defaultBlockState();
        }
        if (flora == null) return false;
        if (!ctx.clear(x, z, 3, 2) || ctx.nearArtificial(x, g + 1, z)) return false;
        if (!flora.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) return false;
        if (tall) {
            ctx.set(x, g + 1, z, flora.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER));
            ctx.set(x, g + 2, z, flora.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
        } else {
            ctx.set(x, g + 1, z, flora);
        }
        return true;
    }

    private static boolean hasNearbyCanopy(DecorClearance ctx, int x, int g, int z) {
        int[][] offsets = {{5, 0}, {-5, 0}, {0, 5}, {0, -5}};
        int maxDy = Math.min(16, ctx.level.getMaxY() - 2 - g);
        for (int[] o : offsets) {
            int nx = x + o[0], nz = z + o[1];
            for (int dy = 4; dy <= maxDy; dy += 3) {
                BlockState s = ctx.get(nx, g + dy, nz);
                if (s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS)) return true;
            }
        }
        return false;
    }

    // ---- A4: Sunlit forest-meadow edge wildflowers & subalpine red_shrub ------------------------------------------
    private static boolean isForestEdgeChunk(DecorClearance ctx, int cx, int cz, int y) {
        boolean anyWooded = false, anyOpen = false;
        // Sample within loaded 3x3 WorldGenRegion (O(1) stored chunk biome reads, zero noise-graph recomputation).
        int[][] pts = {{0, 0}, {16, 0}, {-16, 0}, {0, 16}, {0, -16}};
        for (int[] p : pts) {
            String id = DecorClearance.biomeId(ctx.regionBiome(cx + p[0], y, cz + p[1]));
            if (isWoodedEdgeBiome(id)) anyWooded = true;
            else if (isOpenEdgeBiome(id)) anyOpen = true;
            if (anyWooded && anyOpen) return true;
        }
        return false;
    }

    private static boolean forestEdgeFlora(DecorClearance ctx, int x, int z, int g, String bid) {
        if (!isWoodedEdgeBiome(bid) && !isOpenEdgeBiome(bid)) return false;
        if (ctx.patch(x, z, 180, 5200, 3800) < 0.42) return false;
        double u = ctx.unit(0xED6E_F102L, x, z);
        if (u >= 0.14) return false;
        if (ctx.freezes(x, g + 1, z)) return false;
        if (!ctx.get(x, g, z).is(Blocks.GRASS_BLOCK) || !ctx.get(x, g + 1, z).isAir()) return false;
        // Must be sunlit (no canopy overhead).
        for (int dy = 2; dy <= 12; dy++) {
            if (ctx.get(x, g + dy, z).is(BlockTags.LEAVES)) return false;
        }
        if (!ctx.clear(x, z, 3, 2)) return false;
        double t = ctx.zoneTemperature(x, z);
        boolean cool = t < 0.05 || bid.equals(LandBiomeRules.ALPINE_HEATH) || bid.equals("minecraft:grove")
                || bid.equals("minecraft:taiga") || bid.equals(LandBiomeRules.TUNDRA) || bid.equals(LandBiomeRules.COLD_STEPPE);
        BlockState flora;
        if (cool) {
            flora = Blocks.RED_SHRUB.defaultBlockState();
        } else {
            int amt = 1 + (int) (ctx.unit(0xED6E_A001L, x, z) * 4);
            flora = Blocks.WILDFLOWERS.defaultBlockState()
                    .setValue(FlowerBedBlock.AMOUNT, Math.min(4, amt))
                    .setValue(FlowerBedBlock.FACING, DecorClearance.horizontalDir(ctx.unit(0xED6E_D120L, x, z)));
        }
        if (!flora.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) return false;
        ctx.set(x, g + 1, z, flora);
        return true;
    }

    // ---- A5: Treeline Krummholz in sheltered lee hollows below SnowLine -------------------------------------------
    private static boolean treelineKrummholz(DecorClearance ctx, int x, int z, int g, String bid) {
        if (bid.equals("minecraft:desert") || bid.equals(LandBiomeRules.SEMI_DESERT)
                || bid.equals(LandBiomeRules.SALT_FLAT) || bid.equals(LandBiomeRules.ARID_HIGHLANDS)
                || bid.contains("badlands")) return false;
        double t = ctx.zoneTemperature(x, z);
        if (SnowLine.cold(t, x, g, z) || !SnowLine.cold(t, x, g + 18, z)) return false;
        if (ctx.patch(x, z, 160, -7100, -2300) < 0.36) return false;
        if (ctx.slope(x, z) > 0.45 || ctx.concavity(x, z, 8) > -0.55) return false; // lee hollows only; crests stay bare
        BlockState top = ctx.get(x, g, z);
        if (!(top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.PODZOL) || top.is(Blocks.COARSE_DIRT) || top.is(Blocks.MOSS_BLOCK))) return false;
        if (!ctx.get(x, g + 1, z).isAir()) return false;
        double u = ctx.unit(0xC20A_4012L, x, z);
        if (u >= 0.175) return false;
        if (!ctx.clear(x, z, 4, 3) || ctx.nearArtificial(x, g + 1, z)) return false;
        // Prostrate dwarf spruce tuft anchored by a ground-flush spruce log (distance 1-2 -> never decays!).
        if (u < 0.035) {
            ctx.set(x, g, z, Blocks.SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y));
            BlockState leaf = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1).setValue(LeavesBlock.PERSISTENT, false);
            ctx.set(x, g + 1, z, leaf);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int nx = x + d.getStepX(), nz = z + d.getStepZ();
                if (ctx.own(nx, nz) && ctx.get(nx, g + 1, nz).isAir() && !ctx.get(nx, g, nz).isAir()
                        && ctx.unit(0xC20A_1EAFL, nx, nz) < 0.55) {
                    ctx.set(nx, g + 1, nz, leaf.setValue(LeavesBlock.DISTANCE, 2));
                }
            }
            return true;
        }
        BlockState shrub = u < 0.085 ? Blocks.BUSH.defaultBlockState()
                : u < 0.130 ? Blocks.RED_SHRUB.defaultBlockState()
                : Blocks.MOSS_CARPET.defaultBlockState();
        if (!shrub.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) return false;
        ctx.set(x, g + 1, z, shrub);
        return true;
    }

    // ---- C3: Desert/semi-desert cactus_flower blooms & rare inter-dune dry pockets --------------------------------
    private static boolean desertMicroDecor(DecorClearance ctx, int x, int z, int g) {
        boolean any = false;
        // 1. Rare regional cactus_flower bloom patches crowning existing cacti.
        if (ctx.patch(x, z, 280, 9100, -6400) > 0.50) {
            int top = ctx.level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
            if (top > g && top <= g + 5 && ctx.get(x, top, z).is(Blocks.CACTUS) && ctx.get(x, top + 1, z).isAir()) {
                if (ctx.unit(0xCAC7_F10EL, x, z) < 0.45) {
                    BlockState fl = Blocks.CACTUS_FLOWER.defaultBlockState();
                    if (fl.canSurvive(ctx.level, ctx.at.set(x, top + 1, z))) {
                        ctx.set(x, top + 1, z, fl);
                        any = true;
                    }
                }
            }
        }
        // 2. Sheltered inter-dune dry pockets (too dry/shallow for an Oasis; 99.8%+ of dunes stay clean).
        BlockState ground = ctx.get(x, g, z);
        if ((ground.is(Blocks.SAND) || ground.is(Blocks.RED_SAND)) && ctx.get(x, g + 1, z).isAir()) {
            if (ctx.patch(x, z, 200, -8300, 4400) > 0.52 && ctx.unit(0xD04E_4011L, x, z) < 0.14
                    && ctx.concavity(x, z, 10) <= -0.80 && ctx.clear(x, z, 3, 2)) {
                BlockState dry = ctx.unit(0xD04E_D271L, x, z) < 0.72
                        ? Blocks.SHORT_DRY_GRASS.defaultBlockState() : Blocks.DEAD_BUSH.defaultBlockState();
                if (dry.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) {
                    ctx.set(x, g + 1, z, dry);
                    any = true;
                }
            }
        }
        return any;
    }

    // ---- E1: Surface "cool breath" halo around karst cave mouths & sinkholes --------------------------------------
    private static boolean karstMouthBreath(DecorClearance ctx, NoiseGeneratorSettings settings,
                                            double centerT, HydroClimate.Setting centerSet) {
        if (centerT <= -0.20 || centerSet == HydroClimate.Setting.DESERT
                || centerSet == HydroClimate.Setting.BADLANDS || centerSet == HydroClimate.Setting.ARCTIC) return false;
        LandformDensity.World landforms = LandformDensity.world(ctx.state, settings);
        if (landforms == null) return false;
        UnderLayers layers = UnderLayers.of(ctx.seed, landforms);
        if (layers.karst(ctx.x0 + 8, ctx.z0 + 8) < UnderLayers.KARST - 0.05) return false;
        // Fast stride-4 pre-scan to skip karst chunks with no open sky-mouth in 49 probes instead of 256.
        boolean anyDrop = false;
        for (int dz = -8; dz <= 22 && !anyDrop; dz += 4) for (int dx = -8; dx <= 22; dx += 4) {
            int mx = ctx.x0 + dx, mz = ctx.z0 + dz;
            double m = ctx.model(mx, mz);
            if (m >= 68.0 && ctx.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, mx, mz) - 1 < m - 5.5) {
                anyDrop = true; break;
            }
        }
        if (!anyDrop) return false;
        // Detect sky-open karst shafts/mouths across the chunk plus an 8-block margin (stride 2) for seamless halos.
        final int M = 8, W = 16; // 32 blocks / 2 = 16 samples per axis
        boolean[] openMouth = new boolean[W * W];
        boolean hasMouth = false;
        HydroField.Column c = new HydroField.Column();
        for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
            int mx = ctx.x0 - M + i * 2, mz = ctx.z0 - M + j * 2;
            double m = ctx.model(mx, mz);
            if (m < 68.0) continue;
            int open = ctx.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, mx, mz) - 1;
            if (open >= m - 5.5) continue;
            ctx.field.column(mx, mz, c);
            if (c.wet() || c.wetDistance < 6.0) continue;
            openMouth[j * W + i] = true;
            hasMouth = true;
        }
        if (!hasMouth) return false;
        boolean any = false;
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int x = ctx.x0 + dx, z = ctx.z0 + dz;
            // Pure spatial patch gate (~38% of karst entrances get a noticeable humid moss/fern halo, seamless across chunks).
            if (ctx.patch(x, z, 96, 8400, -5200) < 0.16) continue;
            double bestD = Double.POSITIVE_INFINITY;
            for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
                if (!openMouth[j * W + i]) continue;
                double d = Math.hypot(x - (ctx.x0 - M + i * 2), z - (ctx.z0 - M + j * 2));
                if (d < bestD) bestD = d;
            }
            if (bestD < 2.2 || bestD > 7.2) continue;
            int g = ctx.surfaceGround(x, z);
            if (g == Integer.MIN_VALUE || g < ctx.model(x, z) - 3.5 || ctx.freezes(x, g + 1, z)) continue;
            if (!ctx.clear(x, z, 4, 3)) continue;
            double fade = 1.0 - (bestD - 2.2) / 5.0;
            BlockState top = ctx.get(x, g, z);
            double u = ctx.unit(0xCA57_21A1L, x, z);
            if (u < 0.25 * fade && (top.is(Blocks.STONE) || top.is(Blocks.ANDESITE))) {
                ctx.set(x, g, z, Blocks.MOSSY_COBBLESTONE.defaultBlockState());
                any = true;
            }
            if (!ctx.get(x, g + 1, z).isAir()) continue;
            double p = ctx.unit(0xCA57_F102L, x, z);
            if (centerT > 0.45 && bestD <= 4.5 && p < 0.025 && DecorClearance.isSoil(top)) {
                BlockState az = (p < 0.008 ? Blocks.FLOWERING_AZALEA : Blocks.AZALEA).defaultBlockState();
                if (az.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) {
                    ctx.set(x, g + 1, z, az);
                    any = true;
                    continue;
                }
            }
            if (p < 0.16 * fade) {
                BlockState fern = Blocks.FERN.defaultBlockState();
                if (fern.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) { ctx.set(x, g + 1, z, fern); any = true; }
            } else if (p < 0.22 * fade && ctx.get(x, g + 2, z).isAir()) {
                BlockState lf = Blocks.LARGE_FERN.defaultBlockState();
                if (lf.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) {
                    ctx.set(x, g + 1, z, lf.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER));
                    ctx.set(x, g + 2, z, lf.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
                    any = true;
                }
            } else if (p < 0.34 * fade) {
                BlockState mc = Blocks.MOSS_CARPET.defaultBlockState();
                if (mc.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) { ctx.set(x, g + 1, z, mc); any = true; }
            }
        }
        return any;
    }

    // ---- E2: Frost-shattered bare rock slabs on convex crests & tundra/alpine lee cushions ------------------------
    private static boolean alpineAndTundraMicro(DecorClearance ctx, int x, int z, int g, String bid, double wetDist) {
        if (wetDist < 3.0) return false;
        BlockState top = ctx.get(x, g, z);
        if (!ctx.get(x, g + 1, z).isAir()) return false;
        // 1. Walkable half-block frost-shattered slabs strictly on bare exposed stone/andesite ridge crests (NO boulders!).
        if (g >= 95 && (top.is(Blocks.STONE) || top.is(Blocks.ANDESITE))
                && (bid.equals("minecraft:stony_peaks") || bid.equals("minecraft:windswept_hills")
                || bid.equals("minecraft:windswept_gravelly_hills") || bid.equals(LandBiomeRules.ALPINE_HEATH)
                || bid.equals(LandBiomeRules.ARID_HIGHLANDS) || bid.equals(LandBiomeRules.TUNDRA))) {
            if (ctx.patch(x, z, 140, 3300, 8100) > 0.30 && ctx.unit(0x51AB_C2E5L, x, z) < 0.09
                    && ctx.concavity(x, z, 6) >= 0.55 && ctx.slope(x, z) <= 0.65 && ctx.clear(x, z, 4, 3)) {
                Block slab = top.is(Blocks.ANDESITE) ? Blocks.ANDESITE_SLAB : Blocks.STONE_SLAB;
                ctx.set(x, g + 1, z, slab.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
                return true;
            }
        }
        // 2. Sheltered lee-hollow cushion mats in tundra & alpine_heath.
        if ((bid.equals(LandBiomeRules.TUNDRA) || bid.equals(LandBiomeRules.ALPINE_HEATH))
                && !ctx.freezes(x, g + 1, z) && DecorClearance.isSoil(top)) {
            if (ctx.patch(x, z, 160, -4400, -7600) > 0.36 && ctx.concavity(x, z, 8) <= -0.55) {
                double u = ctx.unit(0x704D_C054L, x, z);
                if (u < 0.14 && ctx.clear(x, z, 3, 2)) {
                    BlockState cushion = u < 0.055 ? Blocks.MOSS_CARPET.defaultBlockState()
                            : u < 0.105 ? Blocks.RED_SHRUB.defaultBlockState()
                            : Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, u < 0.125 ? 1 : 2);
                    if (cushion.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) {
                        ctx.set(x, g + 1, z, cushion);
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // ---- G1: Endemic peat hummocks (fen & mire) + watertight fen sedge hollows ------------------------------------
    private static boolean fenAndMireEndemic(DecorClearance ctx, int x, int z, int g, String bid, double wetDist) {
        if (ctx.freezes(x, g + 1, z)) return false;
        BlockState top = ctx.get(x, g, z);
        if (!DecorClearance.isSoil(top) || !ctx.get(x, g + 1, z).isAir()) return false;
        double u = ctx.unit(0xFE40_40A1L, x, z);
        if (u >= 0.14) return false;
        if (!ctx.clear(x, z, 4, 3) || ctx.nearArtificial(x, g + 1, z)) return false;

        // 1. Watertight shallow sedge hollows in fen (SurfaceDebris.bogPools covers mire only).
        if (bid.equals(LandBiomeRules.FEN) && u < 0.042 && wetDist >= 3.0
                && x >= ctx.x0 + 2 && x <= ctx.x0 + 13 && z >= ctx.z0 + 2 && z <= ctx.z0 + 13
                && ctx.slope(x, z) <= 0.08 && ctx.patch(x, z, 18, 1700, -3400) > 0.34) {
            if (isEnclosedSolidDepression(ctx, x, g, z, false)) {
                ctx.set(x, g - 1, z, Blocks.MUD.defaultBlockState());
                ctx.set(x, g, z, Blocks.WATER.defaultBlockState());
                return true;
            }
        }

        // 2. Peat hummocks & cranberry-moss tussocks on flat/damp fen & mire ground.
        if (ctx.slope(x, z) > 0.18 || ctx.patch(x, z, 42, -5100, 2900) < 0.20) return false;
        // Rare 1-block raised mossy peat tussock only when all 4 cardinal neighbours are solid ground.
        if (u < 0.024 && ctx.get(x, g + 2, z).isAir() && allCardinalsSolidGround(ctx, x, g, z)) {
            ctx.set(x, g + 1, z, Blocks.MOSS_BLOCK.defaultBlockState());
            BlockState cap = u < 0.010 ? Blocks.MOSS_CARPET.defaultBlockState()
                    : u < 0.017 ? Blocks.RED_SHRUB.defaultBlockState()
                    : Blocks.FERN.defaultBlockState();
            if (cap.canSurvive(ctx.level, ctx.at.set(x, g + 2, z))) ctx.set(x, g + 2, z, cap);
            return true;
        }
        // Flush mossy peat cushion + bog herbs.
        if (top.is(Blocks.MUD) || top.is(Blocks.GRASS_BLOCK)) {
            if (u < 0.065) ctx.set(x, g, z, Blocks.MOSS_BLOCK.defaultBlockState());
        }
        BlockState flora = u < 0.055 ? Blocks.MOSS_CARPET.defaultBlockState()
                : u < 0.090 ? Blocks.FERN.defaultBlockState()
                : u < 0.118 ? Blocks.RED_SHRUB.defaultBlockState()
                : Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 1);
        if (!flora.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) return false;
        ctx.set(x, g + 1, z, flora);
        return true;
    }

    // ---- G2: Endemic cloud_forest epiphytic lichen drapes & slope-seated mossy rock outcrops ----------------------
    private static boolean cloudForestEndemic(DecorClearance ctx, int x, int z, int g) {
        boolean any = false;
        if (ctx.freezes(x, g + 1, z)) return false;
        // 1. Epiphytic glow_lichen clinging to sturdy tree trunks (r == 8) or damp exposed slope rock ledges.
        double lu = ctx.unit(0xC10D_E910L, x, z);
        if (lu < 0.16) {
            for (int dy = 0; dy <= 5; dy++) {
                int y = g + dy;
                BlockState s = ctx.get(x, y, z);
                boolean barkOrRock = dy > 0 ? s.is(BlockTags.LOGS)
                        : (s.is(Blocks.STONE) || s.is(Blocks.ANDESITE) || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.MOSS_BLOCK));
                if (!barkOrRock) continue;
                Direction dir = lu < 0.08 ? Direction.NORTH : Direction.WEST;
                if (!s.isFaceSturdy(ctx.level, ctx.at.set(x, y, z), dir)) continue;
                int nx = x + dir.getStepX(), nz = z + dir.getStepZ();
                if (!ctx.own(nx, nz) || !ctx.get(nx, y, nz).isAir()) continue;
                BlockState lichen = Blocks.GLOW_LICHEN.defaultBlockState()
                        .setValue(GlowLichenBlock.getFaceProperty(dir.getOpposite()), true);
                if (lichen.canSurvive(ctx.level, ctx.at.set(nx, y, nz))) {
                    ctx.set(nx, y, nz, lichen);
                    any = true;
                    break;
                }
            }
        }
        // 2. Embedded flush mossy rock outcrop steps on damp misty slopes (NEVER freestanding boulders).
        double u = ctx.unit(0xC10D_007CL, x, z);
        if (u < 0.085 && ctx.get(x, g + 1, z).isAir() && ctx.patch(x, z, 64, 3400, -6100) > 0.22) {
            double sl = ctx.slope(x, z);
            BlockState top = ctx.get(x, g, z);
            if (sl >= 0.22 && sl <= 0.78 && DecorClearance.isSoil(top) && ctx.clear(x, z, 4, 3) && !ctx.nearArtificial(x, g + 1, z)) {
                ctx.set(x, g, z, (u < 0.048 ? Blocks.MOSSY_COBBLESTONE : Blocks.MOSS_BLOCK).defaultBlockState());
                BlockState drape = u < 0.040 ? Blocks.MOSS_CARPET.defaultBlockState()
                        : u < 0.068 ? Blocks.FERN.defaultBlockState()
                        : Blocks.AZALEA.defaultBlockState();
                if (drape.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) ctx.set(x, g + 1, z, drape);
                any = true;
            }
        }
        return any;
    }

    // ---- G3: Endemic salt_flat flush polygonal evaporite crust rims & rare watertight edge brine mirrors ----------
    /** Pure deterministic 2D Voronoi cellular edge distance in [0..1] (0 at polygon rim, ~1 at cell interior). */
    static double polygonalRim(long seed, int x, int z, double cellSize) {
        double fx = x / cellSize, fz = z / cellSize;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        double d1 = Double.POSITIVE_INFINITY, d2 = Double.POSITIVE_INFINITY;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            int cx = ix + dx, cz = iz + dz;
            long h = GradientNoise.mix(seed ^ 0x5A17_F1A7L ^ (cx * 0x9E3779B97F4A7C15L) ^ (cz * 0xC2B2AE3D27D4EB4FL));
            double px = cx + 0.15 + 0.70 * GradientNoise.unit(h, 1, 3);
            double pz = cz + 0.15 + 0.70 * GradientNoise.unit(h, 5, 7);
            double d = Math.hypot(fx - px, fz - pz);
            if (d < d1) { d2 = d1; d1 = d; }
            else if (d < d2) { d2 = d; }
        }
        return Math.clamp(d2 - d1, 0.0, 1.0);
    }

    private static boolean saltFlatEndemic(DecorClearance ctx, int x, int z, int g, double wetDist) {
        BlockState top = ctx.get(x, g, z);
        if (!ctx.get(x, g + 1, z).isAir()) return false;
        boolean saltCrust = top.is(Blocks.CALCITE) || top.is(Blocks.DIORITE)
                || top.is(Blocks.PACKED_MUD) || top.is(Blocks.CLAY) || top.is(Blocks.SAND) || top.is(Blocks.TERRACOTTA);
        if (!saltCrust) return false;
        if (!ctx.clear(x, z, 4, 3) || ctx.nearArtificial(x, g + 1, z)) return false;

        // 1. Rare watertight shallow brine mirror strictly near pan margins (never freezing, never gravity rim).
        double u = ctx.unit(0x5A17_B21EL, x, z);
        if (u < 0.032 && wetDist >= 4.0 && wetDist <= 15.0 && !ctx.freezes(x, g + 1, z)
                && x >= ctx.x0 + 2 && x <= ctx.x0 + 13 && z >= ctx.z0 + 2 && z <= ctx.z0 + 13
                && ctx.slope(x, z) <= 0.06 && ctx.patch(x, z, 28, -7200, 4600) > 0.42) {
            if (isEnclosedSolidDepression(ctx, x, g, z, true)) {
                ctx.set(x, g - 1, z, Blocks.CALCITE.defaultBlockState());
                ctx.set(x, g, z, Blocks.WATER.defaultBlockState());
                return true;
            }
        }

        // 2. Flush polygonal evaporite crust seams (calcite/diorite desiccation hexagons, 0 raised blocks).
        double rim = polygonalRim(ctx.seed, x, z, 11.0);
        if (rim <= 0.11 && ctx.patch(x, z, 96, 6300, -1900) > -0.18) {
            BlockState seam = (wetDist <= 12.0 && u < 0.35)
                    ? Blocks.PACKED_MUD.defaultBlockState()
                    : (top.is(Blocks.CALCITE) ? Blocks.DIORITE : Blocks.CALCITE).defaultBlockState();
            ctx.set(x, g, z, seam);
            return true;
        }
        return false;
    }

    // ---- G4: Endemic paramo high-altitude cushion tufts -----------------------------------------------------------
    private static boolean paramoEndemic(DecorClearance ctx, int x, int z, int g, double wetDist) {
        if (wetDist < 3.0 || ctx.freezes(x, g + 1, z)) return false;
        BlockState top = ctx.get(x, g, z);
        if (!DecorClearance.isSoil(top) || !ctx.get(x, g + 1, z).isAir()) return false;
        double u = ctx.unit(0x9A2A_4011L, x, z);
        if (u >= 0.13) return false;
        if (ctx.patch(x, z, 88, -2800, 7400) < 0.22 || ctx.concavity(x, z, 8) > -0.15) return false;
        if (!ctx.clear(x, z, 4, 3) || ctx.nearArtificial(x, g + 1, z)) return false;
        if (u < 0.058 && (top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.COARSE_DIRT) || top.is(Blocks.DIRT))) {
            ctx.set(x, g, z, Blocks.MOSS_BLOCK.defaultBlockState());
        }
        BlockState tuft = u < 0.045 ? Blocks.MOSS_CARPET.defaultBlockState()
                : u < 0.078 ? Blocks.RED_SHRUB.defaultBlockState()
                : u < 0.105 ? Blocks.FERN.defaultBlockState()
                : u < 0.120 ? Blocks.BUSH.defaultBlockState()
                : (u < 0.126 ? Blocks.AZALEA : Blocks.FLOWERING_AZALEA).defaultBlockState();
        if (!tuft.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) return false;
        ctx.set(x, g + 1, z, tuft);
        return true;
    }

    private static boolean allCardinalsSolidGround(DecorClearance ctx, int x, int g, int z) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockState n = ctx.get(x + d.getStepX(), g, z + d.getStepZ());
            if (!DecorClearance.isNaturalGround(n) || !n.getFluidState().isEmpty()) return false;
        }
        return true;
    }

    /** Verifies a 1-block depressed water cell at (x, g, z) is completely walled by solid natural ground
     * on all 4 cardinal sides and sits on solid 2-deep substrate (never leaking or dropping gravity blocks). */
    private static boolean isEnclosedSolidDepression(DecorClearance ctx, int x, int g, int z, boolean forbidGravity) {
        BlockState bed1 = ctx.get(x, g - 1, z);
        BlockState bed2 = ctx.get(x, g - 2, z);
        if (!DecorClearance.isNaturalGround(bed1) || !DecorClearance.isNaturalGround(bed2)) return false;
        if (forbidGravity && (isGravityBlock(bed1) || isGravityBlock(bed2))) return false;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockState n = ctx.get(x + d.getStepX(), g, z + d.getStepZ());
            if (!DecorClearance.isNaturalGround(n) || !n.getFluidState().isEmpty()) return false;
            if (forbidGravity && isGravityBlock(n)) return false;
        }
        return true;
    }

    private static boolean isGravityBlock(BlockState s) {
        return s.is(Blocks.SAND) || s.is(Blocks.RED_SAND) || s.is(Blocks.GRAVEL);
    }

    // ---- F2: Sunlit roadside wildflowers along dark-forest road verges --------------------------------------------
    private static boolean forestRoadVerge(DecorClearance ctx, int x, int z, int g) {
        if (ctx.freezes(x, g + 1, z)) return false;
        if (!ctx.get(x, g, z).is(Blocks.GRASS_BLOCK) || !ctx.get(x, g + 1, z).isAir()) return false;
        if (ctx.patch(x, z, 120, -6100, 1200) < 0.35) return false;
        double u = ctx.unit(0x20AD_F102L, x, z);
        if (u >= 0.045) return false;
        if (!ctx.onRoadVerge(x, z)) return false;
        BlockState flora = u < 0.025
                ? Blocks.WILDFLOWERS.defaultBlockState()
                        .setValue(FlowerBedBlock.AMOUNT, u < 0.012 ? 1 : 2)
                        .setValue(FlowerBedBlock.FACING, DecorClearance.horizontalDir(ctx.unit(0x20AD_D120L, x, z)))
                : Blocks.SHORT_GRASS.defaultBlockState();
        if (!flora.canSurvive(ctx.level, ctx.at.set(x, g + 1, z))) return false;
        ctx.set(x, g + 1, z, flora);
        return true;
    }

    // ---- Biome classifiers ----------------------------------------------------------------------------------------
    static boolean isDeciduousLitterForest(String id) {
        // Excludes forest, dark_forest, dappled_forest, monsoon_forest, dry_woodland, cloud_forest
        // which already generate native MC 26.4 leaf_litter (audit dec-s2/dec-s3 avoided doubling litter).
        return id.equals("minecraft:birch_forest") || id.equals("minecraft:old_growth_birch_forest")
                || id.equals("minecraft:flower_forest") || id.equals("minecraft:cherry_grove")
                || id.equals("minecraft:sparse_jungle");
    }

    static boolean isDampMushroomForest(String id) {
        return id.equals("minecraft:old_growth_spruce_taiga") || id.equals("minecraft:old_growth_pine_taiga")
                || id.equals("minecraft:old_growth_birch_forest") || id.equals("minecraft:dark_forest")
                || id.equals("minecraft:dappled_forest") || id.equals("minecraft:swamp")
                || id.equals("minecraft:mangrove_swamp") || id.equals(LandBiomeRules.CLOUD_FOREST)
                || id.equals(LandBiomeRules.MONSOON_FOREST) || id.equals(LandBiomeRules.MIRE);
    }

    private static boolean isDenseForestId(String id) {
        return id.equals("minecraft:dark_forest") || id.equals("minecraft:forest")
                || id.equals("minecraft:birch_forest") || id.equals("minecraft:old_growth_birch_forest")
                || id.equals("minecraft:old_growth_spruce_taiga") || id.equals("minecraft:old_growth_pine_taiga")
                || id.equals("minecraft:taiga") || id.equals("minecraft:jungle")
                || id.equals("minecraft:dappled_forest") || id.equals(LandBiomeRules.CLOUD_FOREST)
                || id.equals(LandBiomeRules.MONSOON_FOREST);
    }

    private static boolean isUnderstoryForestBiome(String id) {
        return isDenseForestId(id) || id.equals("minecraft:grove") || id.equals("minecraft:flower_forest")
                || id.equals("minecraft:cherry_grove") || id.equals("minecraft:sparse_jungle")
                || id.equals(LandBiomeRules.DRY_WOODLAND);
    }

    private static boolean isWoodedEdgeBiome(String id) {
        return isDenseForestId(id) || id.equals("minecraft:taiga") || id.equals("minecraft:grove")
                || id.equals("minecraft:flower_forest") || id.equals("minecraft:cherry_grove")
                || id.equals(LandBiomeRules.DRY_WOODLAND);
    }

    private static boolean isOpenEdgeBiome(String id) {
        return id.equals("minecraft:plains") || id.equals("minecraft:sunflower_plains")
                || id.equals("minecraft:meadow") || id.equals(LandBiomeRules.ALPINE_HEATH)
                || id.equals(LandBiomeRules.TUNDRA) || id.equals(LandBiomeRules.COLD_STEPPE)
                || id.equals("minecraft:windswept_hills") || id.equals(LandBiomeRules.PARAMO);
    }
}

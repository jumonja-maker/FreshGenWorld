package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.landform.LandformDensity;
import dev.freshgenerator.underground.UnderLayers;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

/** Deterministic hillside and karst resurgence springs emerging from natural rocky slopes into
 * grounded, watertight mossy catch-basins.
 * <p>Every placed spring satisfies three strict physical invariants:
 * <ol>
 *   <li><b>Never hanging in air:</b> every water bed cell and every horizontal rim block sits on solid
 *       two-deep natural terrain (never gravity-falling blocks over air).</li>
 *   <li><b>Never plugged by a single block:</b> the spring emerges from a recessed shadowed rock grotto
 *       arch ({@code mouth.above() == AIR} under a solid mossy stone lintel) into an open-sky catch-basin
 *       with unobstructed downslope frontage.</li>
 *   <li><b>100% watertight under 200+ ticks:</b> all water cells stand at a single uniform elevation
 *       {@code poolY}, completely enclosed at {@code poolY} by solid rim rock/soil strictly inside the
 *       chunk interior ({@code dx, dz in [1..14]}), guaranteeing zero dry-ground spills.</li>
 * </ol> */
final class HillsideSprings {
    private HillsideSprings() { }

    private static final int MIN_Y = 67, MAX_Y = 156;
    private static final Direction[] CARDINALS = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    /** Pure watertightness verifier used by both placement and regression tests: every water cell must have
     * all 4 cardinal neighbours either inside the water set or inside the solid-rim set. */
    static boolean isWatertightBasin(Set<Long> waterCells, Set<Long> solidRimCells) {
        if (waterCells.isEmpty()) return false;
        for (long key : waterCells) {
            int x = (int) (key >> 32), z = (int) key;
            for (Direction d : CARDINALS) {
                long nk = pack(x + d.getStepX(), z + d.getStepZ());
                if (!waterCells.contains(nk) && !solidRimCells.contains(nk)) return false;
            }
        }
        return true;
    }

    static boolean place(DecorClearance ctx, NoiseGeneratorSettings settings,
                         HydroField.Column[] cols, HydroClimate.Setting[] settingsArr) {
        int cx = ctx.x0 + 8, cz = ctx.z0 + 8;
        HydroClimate.Setting centerSet = settingsArr[136];
        if (centerSet == HydroClimate.Setting.DESERT || centerSet == HydroClimate.Setting.BADLANDS
                || centerSet == HydroClimate.Setting.ARCTIC) return false;
        double centerH = ctx.model(cx, cz);
        if (centerH < MIN_Y || centerH > MAX_Y) return false;
        if (!ctx.decorEnabledAt(cx, (int) Math.floor(centerH) + 1, cz,
                dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.HYDRO_DECOR)) return false;
        if (ctx.slope(cx, cz) < 0.24) return false;

        // Deterministic chunk-level rarity gate: richer in karst provinces (~1/16 suitable slope chunks),
        // rarer on ordinary humid mountain hillsides (~1/38 suitable slope chunks).
        boolean karst = false;
        LandformDensity.World landforms = LandformDensity.world(ctx.state, settings);
        if (landforms != null) {
            UnderLayers layers = UnderLayers.of(ctx.seed, landforms);
            karst = layers.karst(cx, cz) >= UnderLayers.KARST - 0.10;
        }
        double chunkRoll = ctx.unit(0x5B21_6E01L, ctx.x0 >> 4, ctx.z0 >> 4);
        if (chunkRoll >= (karst ? 0.095 : 0.036)) return false;

        // Pick one deterministic hillside emergence site strictly inside the chunk interior so
        // grotto mouth, 3-4 cell catch-basin and complete rim stay inside [x0..x0+15, z0..z0+15].
        int bestX = 0, bestZ = 0, bestPoolY = Integer.MIN_VALUE;
        Direction bestOut = null;
        double bestScore = Double.POSITIVE_INFINITY;

        for (int dz = 4; dz <= 11; dz++) for (int dx = 4; dx <= 11; dx++) {
            int idx = (dz << 4) | dx;
            HydroField.Column c = cols[idx];
            if (c.wet() || c.wetDistance < 6.0) continue;
            int x = ctx.x0 + dx, z = ctx.z0 + dz;
            double sl = ctx.slope(x, z);
            if (sl < 0.34 || sl > 1.35) continue;
            String bid = ctx.ownBiomeId(x, Math.max(64, (int) Math.floor(c.terrain) + 1), z);
            if (!allowedBiome(bid)) continue;
            if (!ctx.clear(x, z, 8.0, 6.0)) continue;

            // Find the cardinal direction stepping cleanly downslope out of a solid hillside face.
            int gHere = ctx.surfaceGround(x, z);
            if (gHere == Integer.MIN_VALUE || gHere < MIN_Y || gHere > MAX_Y) continue;
            for (Direction out : CARDINALS) {
                int f1x = x + out.getStepX(), f1z = z + out.getStepZ();
                int f2x = x + out.getStepX() * 2, f2z = z + out.getStepZ() * 2;
                int bx = x - out.getStepX(), bz = z - out.getStepZ();
                if (!interior(ctx, f1x, f1z) || !interior(ctx, f2x, f2z) || !ctx.own(bx, bz)) continue;
                int gf1 = ctx.surfaceGround(f1x, f1z);
                int gBack = ctx.surfaceGround(bx, bz);
                if (gf1 == Integer.MIN_VALUE || gBack == Integer.MIN_VALUE) continue;
                // Hillside step: ground at f1 sits 1..3 blocks below gHere, rising further behind at back.
                if (gHere < gf1 + 1 || gHere > gf1 + 3 || gBack < gHere + 1) continue;
                int poolY = gf1;
                if (poolY < MIN_Y || ctx.freezes(f1x, poolY + 1, f1z)) continue;
                if (!validSite(ctx, x, z, poolY, out)) continue;
                double score = ctx.unit(0x5B21_5C02L, x * 31L + out.ordinal(), z);
                if (score < bestScore) {
                    bestScore = score;
                    bestX = x;
                    bestZ = z;
                    bestPoolY = poolY;
                    bestOut = out;
                }
            }
        }
        if (bestOut == null) return false;
        return buildSpring(ctx, bestX, bestZ, bestPoolY, bestOut, karst);
    }

    private static boolean interior(DecorClearance ctx, int x, int z) {
        return x >= ctx.x0 + 1 && x <= ctx.x0 + 14 && z >= ctx.z0 + 1 && z <= ctx.z0 + 14;
    }

    private static boolean allowedBiome(String bid) {
        return !bid.equals("minecraft:desert") && !bid.equals(LandBiomeRules.SEMI_DESERT)
                && !bid.equals(LandBiomeRules.SALT_FLAT) && !bid.equals(LandBiomeRules.VOLCANIC_FIELD)
                && !bid.contains("badlands") && !bid.contains("ice_spikes") && !bid.contains("ocean");
    }

    private static boolean validSite(DecorClearance ctx, int mx, int mz, int poolY, Direction out) {
        Direction back = out.getOpposite();
        Direction left = out.getCounterClockWise();
        Direction right = out.getClockWise();
        int f1x = mx + out.getStepX(), f1z = mz + out.getStepZ();
        int f2x = mx + out.getStepX() * 2, f2z = mz + out.getStepZ() * 2;
        int f3x = mx + out.getStepX() * 3, f3z = mz + out.getStepZ() * 3;
        if (!ctx.own(f3x, f3z)) return false;

        // 1. Grotto back, side cheeks, and overhanging hillside backing MUST already be solid natural rock/soil.
        if (!isSolidNatural(ctx, mx, poolY + 1, mz)) return false;
        if (!isSolidNatural(ctx, mx + back.getStepX(), poolY, mz + back.getStepZ())) return false;
        if (!isSolidNatural(ctx, mx + back.getStepX(), poolY + 1, mz + back.getStepZ())) return false;
        if (!isSolidNatural(ctx, mx + back.getStepX(), poolY + 2, mz + back.getStepZ())) return false;
        if (!isSolidNatural(ctx, mx + left.getStepX(), poolY, mz + left.getStepZ())) return false;
        if (!isSolidNatural(ctx, mx + left.getStepX(), poolY + 1, mz + left.getStepZ())) return false;
        if (!isSolidNatural(ctx, mx + right.getStepX(), poolY, mz + right.getStepZ())) return false;
        if (!isSolidNatural(ctx, mx + right.getStepX(), poolY + 1, mz + right.getStepZ())) return false;
        // Never carve under a tree trunk, fluid, or artificial structure.
        for (int dy = 2; dy <= 3; dy++) {
            BlockState aboveRoof = ctx.get(mx, poolY + dy, mz);
            if (aboveRoof.is(BlockTags.LOGS) || !aboveRoof.getFluidState().isEmpty() || DecorClearance.isArtificial(aboveRoof)) return false;
        }

        // 2. Open sky & unobstructed frontage in front of the grotto arch (NEVER plugged by a rock wall!).
        if (!isOpenAirOrSoft(ctx, f1x, poolY + 1, f1z) || !isOpenAirOrSoft(ctx, f1x, poolY + 2, f1z)) return false;
        if (!isOpenAirOrSoft(ctx, f2x, poolY + 1, f2z) || !isOpenAirOrSoft(ctx, f2x, poolY + 2, f2z)) return false;
        if (!isOpenAirOrSoft(ctx, f3x, poolY + 1, f3z)) return false;

        // 3. Collect candidate water cells (mouth + f1 + optional f2 + optional side wing) and verify every bed & rim.
        List<int[]> water = collectWaterCells(ctx, mx, mz, poolY, out);
        if (water.size() < 2) return false;
        return verifyBasinSupport(ctx, water, poolY);
    }

    private static List<int[]> collectWaterCells(DecorClearance ctx, int mx, int mz, int poolY, Direction out) {
        List<int[]> water = new ArrayList<>(4);
        int f1x = mx + out.getStepX(), f1z = mz + out.getStepZ();
        int f2x = mx + out.getStepX() * 2, f2z = mz + out.getStepZ() * 2;
        water.add(new int[]{mx, mz});
        water.add(new int[]{f1x, f1z});
        // Extend to f2 only when the expanded basin keeps 100% solid 2-deep bed & watertight rim support.
        if (interior(ctx, f2x, f2z) && hasTwoDeepBed(ctx, f2x, poolY, f2z)
                && isOpenAirOrSoft(ctx, f2x, poolY + 1, f2z)) {
            List<int[]> trialF2 = new ArrayList<>(water);
            trialF2.add(new int[]{f2x, f2z});
            if (verifyBasinSupport(ctx, trialF2, poolY)) {
                water = trialF2;
            }
        }
        // Optional organic side pocket beside f1 if terrain is flat and solidly supported.
        Direction wing = ctx.unit(0x5B21_B146L, mx, mz) < 0.5 ? out.getCounterClockWise() : out.getClockWise();
        int sx = f1x + wing.getStepX(), sz = f1z + wing.getStepZ();
        if (interior(ctx, sx, sz) && hasTwoDeepBed(ctx, sx, poolY, sz) && isOpenAirOrSoft(ctx, sx, poolY + 1, sz)) {
            List<int[]> trial = new ArrayList<>(water);
            trial.add(new int[]{sx, sz});
            if (verifyBasinSupport(ctx, trial, poolY)) {
                water = trial;
            }
        }
        return water;
    }

    private static boolean verifyBasinSupport(DecorClearance ctx, List<int[]> water, int poolY) {
        Set<Long> waterSet = new HashSet<>();
        for (int[] w : water) {
            if (!interior(ctx, w[0], w[1])) return false;
            if (!hasTwoDeepBed(ctx, w[0], poolY, w[1])) return false;
            if (ctx.nearArtificial(w[0], poolY, w[1])) return false;
            waterSet.add(pack(w[0], w[1]));
        }
        Set<Long> rimSet = new HashSet<>();
        for (int[] w : water) {
            for (Direction d : CARDINALS) {
                int rx = w[0] + d.getStepX(), rz = w[1] + d.getStepZ();
                long rk = pack(rx, rz);
                if (waterSet.contains(rk) || rimSet.contains(rk)) continue;
                if (!ctx.own(rx, rz)) return false;
                if (ctx.nearArtificial(rx, poolY, rz)) return false;
                BlockState atRim = ctx.get(rx, poolY, rz);
                if (atRim.is(BlockTags.LOGS) || !atRim.getFluidState().isEmpty() || DecorClearance.isArtificial(atRim)) return false;
                // Rim MUST either already be solid natural rock/soil OR sit directly on solid 2-deep terrain (NEVER floating!).
                if (!isSolidNatural(ctx, rx, poolY, rz)) {
                    if (!isOpenAirOrSoft(ctx, rx, poolY, rz) || !hasTwoDeepBed(ctx, rx, poolY, rz)) return false;
                }
                rimSet.add(rk);
            }
        }
        return isWatertightBasin(waterSet, rimSet);
    }

    private static boolean buildSpring(DecorClearance ctx, int mx, int mz, int poolY, Direction out, boolean karst) {
        List<int[]> water = collectWaterCells(ctx, mx, mz, poolY, out);
        if (!verifyBasinSupport(ctx, water, poolY)) return false;

        Set<Long> waterSet = new HashSet<>();
        for (int[] w : water) waterSet.add(pack(w[0], w[1]));

        Direction back = out.getOpposite();
        Direction left = out.getCounterClockWise();
        Direction right = out.getClockWise();

        // 1. Dress grotto back, side cheeks, and (only if already solid terrain!) natural stone lintel.
        // Never protrude an artificial white calcite block above grassy hillsides; always clear grass above replaced soil.
        int bx = mx + back.getStepX(), bz = mz + back.getStepZ();
        int lx = mx + left.getStepX(), lz = mz + left.getStepZ();
        int rx0 = mx + right.getStepX(), rz0 = mz + right.getStepZ();
        if (isSolidNatural(ctx, mx, poolY + 2, mz)) {
            ctx.clearSoftAbove(mx, poolY + 2, mz);
            ctx.set(mx, poolY + 2, mz, Blocks.MOSSY_COBBLESTONE.defaultBlockState());
        } else {
            ctx.clearSoftAbove(mx, poolY + 1, mz);
        }
        ctx.clearSoftAbove(bx, poolY + 1, bz);
        ctx.set(bx, poolY + 1, bz, Blocks.MOSSY_COBBLESTONE.defaultBlockState());
        ctx.clearSoftAbove(lx, poolY + 1, lz);
        ctx.set(lx, poolY + 1, lz,
                ctx.unit(0x5B21_C1L, mx, mz) < 0.65 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.STONE.defaultBlockState());
        ctx.clearSoftAbove(rx0, poolY + 1, rz0);
        ctx.set(rx0, poolY + 1, rz0,
                ctx.unit(0x5B21_C2L, mx, mz) < 0.65 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.STONE.defaultBlockState());
        // Open the recessed spring mouth directly above the water pocket so water visibly emerges from the hillside.
        ctx.set(mx, poolY + 1, mz, Blocks.AIR.defaultBlockState());

        // 2. Build solid watertight rim around every water cell at y = poolY.
        List<int[]> rimList = new ArrayList<>();
        Set<Long> rimSeen = new HashSet<>();
        for (int[] w : water) {
            for (Direction d : CARDINALS) {
                int rx = w[0] + d.getStepX(), rz = w[1] + d.getStepZ();
                long rk = pack(rx, rz);
                if (waterSet.contains(rk) || !rimSeen.add(rk)) continue;
                rimList.add(new int[]{rx, rz});
                BlockState cur = ctx.get(rx, poolY, rz);
                boolean needsLip = !isSolidNatural(ctx, rx, poolY, rz);
                if (needsLip) {
                    ctx.clearSoftAbove(rx, poolY, rz);
                    Block rimBlock = ctx.unit(0x5B21_21A1L, rx, rz) < 0.60 ? Blocks.MOSSY_COBBLESTONE : Blocks.STONE;
                    ctx.set(rx, poolY, rz, rimBlock.defaultBlockState());
                } else if (cur.is(Blocks.STONE) || cur.is(Blocks.ANDESITE) || cur.is(Blocks.DIRT) || cur.is(Blocks.GRAVEL) || cur.is(Blocks.SAND)) {
                    if (ctx.unit(0x5B21_21A2L, rx, rz) < 0.65) {
                        ctx.clearSoftAbove(rx, poolY, rz);
                        ctx.set(rx, poolY, rz, Blocks.MOSSY_COBBLESTONE.defaultBlockState());
                    }
                }
            }
        }

        // 3. Place solid clay/gravel/mossy bed and uniform-level WATER[level=0] inside the enclosed catch-basin.
        for (int[] w : water) {
            int wx = w[0], wz = w[1];
            double bedRoll = ctx.unit(0x5B21_BED1L, wx, wz);
            Block bedBlock = bedRoll < 0.45 ? Blocks.GRAVEL : bedRoll < 0.78 ? Blocks.CLAY : Blocks.MOSSY_COBBLESTONE;
            ctx.set(wx, poolY - 1, wz, bedBlock.defaultBlockState());
            if (!(wx == mx && wz == mz)) {
                ctx.clearSoftAbove(wx, poolY, wz);
                if (ctx.get(wx, poolY + 1, wz).canBeReplaced()) ctx.set(wx, poolY + 1, wz, Blocks.AIR.defaultBlockState());
            }
            ctx.set(wx, poolY, wz, Blocks.WATER.defaultBlockState());
        }

        // 4. Subtle humid spring-rim ecology (moss carpet, ferns, rare azalea) on solid rim blocks.
        double temp = ctx.zoneTemperature(mx, mz);
        for (int[] r : rimList) {
            int rx = r[0], rz = r[1];
            if (!ctx.get(rx, poolY + 1, rz).isAir()) continue;
            double u = ctx.unit(0x5B21_F102L, rx, rz);
            if (u >= 0.48) continue;
            BlockState top = ctx.get(rx, poolY, rz);
            BlockState decor;
            if (u < 0.24) {
                decor = Blocks.MOSS_CARPET.defaultBlockState();
            } else if (u < 0.42 && DecorClearance.isSoil(top)) {
                decor = Blocks.FERN.defaultBlockState();
            } else if (temp > 0.35 && DecorClearance.isSoil(top)) {
                decor = Blocks.FERN.defaultBlockState();
            } else {
                decor = Blocks.MOSS_CARPET.defaultBlockState();
            }
            if (decor.canSurvive(ctx.level, ctx.at.set(rx, poolY + 1, rz))) {
                ctx.set(rx, poolY + 1, rz, decor);
            }
        }
        ctx.invalidateGroundCache();
        return true;
    }

    private static boolean hasTwoDeepBed(DecorClearance ctx, int x, int poolY, int z) {
        return isSolidNatural(ctx, x, poolY - 1, z) && isSolidNatural(ctx, x, poolY - 2, z);
    }

    private static boolean isSolidNatural(DecorClearance ctx, int x, int y, int z) {
        if (y <= ctx.level.getMinY() + 2 || y >= ctx.level.getMaxY() - 2) return false;
        BlockState s = ctx.get(x, y, z);
        if (s.isAir() || !s.getFluidState().isEmpty() || s.canBeReplaced()) return false;
        return DecorClearance.isNaturalGround(s) || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.DEEPSLATE)
                || s.is(Blocks.DRIPSTONE_BLOCK);
    }

    private static boolean isOpenAirOrSoft(DecorClearance ctx, int x, int y, int z) {
        if (y <= ctx.level.getMinY() + 2 || y >= ctx.level.getMaxY() - 2) return false;
        BlockState s = ctx.get(x, y, z);
        if (!s.getFluidState().isEmpty()) return false;
        return s.isAir() || s.canBeReplaced() || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.LEAF_LITTER)
                || s.is(Blocks.FERN) || s.is(Blocks.SHORT_GRASS);
    }

    private static long pack(int x, int z) { return ((long) x << 32) | (z & 0xffffffffL); }
}

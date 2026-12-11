package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;

import java.util.Objects;

/** Rivers and lakes enter the native noise fill at their own levels (open air above the carved ground only);
 * caves and the sea stay native. A column below a higher neighbour by two or more blocks gets the falling
 * water of the waterfall right away (visible before any fluid tick and in distant views); only step lips and
 * curtains are scheduled for fluid updates, flat lake and river surfaces stay still. */
public final class HydroAquifer implements Aquifer {
    /** Scoped noise settings passed from NoiseBasedChunkGenerator.createNoiseChunk into NoiseChunk.<init> in MC 26.4. */
    private static final ThreadLocal<net.minecraft.world.level.levelgen.NoiseGeneratorSettings> ACTIVE_SETTINGS = new ThreadLocal<>();
    public static net.minecraft.world.level.levelgen.NoiseGeneratorSettings enterSettings(net.minecraft.world.level.levelgen.NoiseGeneratorSettings s) {
        var prev = ACTIVE_SETTINGS.get();
        ACTIVE_SETTINGS.set(s);
        return prev;
    }
    public static void exitSettings(net.minecraft.world.level.levelgen.NoiseGeneratorSettings prev) {
        if (prev == null) ACTIVE_SETTINGS.remove(); else ACTIVE_SETTINGS.set(prev);
    }
    public static net.minecraft.world.level.levelgen.NoiseGeneratorSettings activeSettings() { return ACTIVE_SETTINGS.get(); }
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState FLOWING = WATER.setValue(LiquidBlock.LEVEL, 1);
    private static final BlockState FALLING = WATER.setValue(LiquidBlock.LEVEL, 8);
    private static final BlockState LAVA = Blocks.LAVA.defaultBlockState(), CRUST = Blocks.MAGMA_BLOCK.defaultBlockState(),
            AIR = Blocks.AIR.defaultBlockState(), GRAVEL = Blocks.GRAVEL.defaultBlockState();
    /** Depth under the predicted ground down to which the open air of a rift stays dry, and the margin beyond its walls
     * (the terrain grid of 4 blocks lowers the ground a little past the wall: 1-block columns of sea water clung there). */
    private static final int RIFT_DRY = 6;
    /** Chamber ellipsoid parameter within which the aquifer keeps the air dry (the dome is q < 1; its rim pockets and
     * the first blocks of its conduits to 1.35 - a lava pocket at q 1.14-1.31 stood against the dome air). */
    private static final double DOME_DRY = 1.35;
    /** Band beyond DOME_DRY where a fluid block touching the dry zone is sealed (|grad q| is at most about 1/9 per block). */
    private static final double DOME_SEAL = 0.15;
    /** Conduit density ((distance / radius)^2 - 1) below which a conduit of a chamber is dry (the tube and the margin the
     * 4-block interpolation of the cave graph opens round it: distance up to 1.25 radii), and below which a fluid block
     * touching that dry tube is sealed: a face neighbour lies up to sqrt 3 blocks farther, (1.25 + 1.8 / 2.8)^2 - 1 for the
     * thinnest conduit (a band of 1.0 let four sources stand open against the tube: X-910 Y2..5 Z-415 on the seed above). */
    private static final double CONDUIT_DRY = 0.5625, CONDUIT_SEAL = 2.6;
    private final dev.freshgenerator.landform.CaveRoomDensity.Model rooms;
    /** The halls of the cave biomes, for the skylights of the garden halls (null: none). */
    private dev.freshgenerator.landform.CaveHallDensity.Model halls;
    /** With the halls of the cave biomes: the skylights of the garden halls are cut here (CaveHalls.Hall.skyShaft). */
    public HydroAquifer halls(dev.freshgenerator.landform.CaveHallDensity.Model halls) { this.halls = halls; return this; }
    private final int deepLava;
    private dev.freshgenerator.core.CaveRooms.Room room;
    private static final double RIFT_MARGIN = dev.freshgenerator.core.Landforms.RIFT_DRY_MARGIN;
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};
    private final Aquifer nativeAquifer;
    private final boolean fastSolid;
    private final int nativeSkipAboveY;
    private final Aquifer.FluidPicker nativeFluidPicker;
    private boolean cleanBeardAndBlender, drySkipsNative, prelimMatches;
    private int seaLevel = (int) HydroModel.SEA_LEVEL;
    private int nativeSafeAirY = Integer.MAX_VALUE;
    private int skyAboveY = Integer.MAX_VALUE, colSafeAirY = Integer.MAX_VALUE;
    private final HydroField field;
    /** Landforms of the world (active volcanoes hold a lava lake in their summit crater), or null. */
    private final dev.freshgenerator.landform.LandformDensity.World landforms;
    private int lavaTop = Integer.MIN_VALUE;
    private boolean crust, rift;
    private final HydroField.Column column = new HydroField.Column(), neighbour = new HydroField.Column(), tubeCol = new HydroField.Column();
    private int lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
    private int lastUnderX = Integer.MIN_VALUE, lastUnderZ = Integer.MIN_VALUE;
    private Under lastUnder;
    private int ground, water, curtain, surfaceLevel;
    /** Top of the waterfall a river or lake pours down the wall of a rift in this column, or NO_WATER. */
    private int riftFall = HydroModel.NO_WATER;
    private boolean lowerNeighbour;
    private boolean ours, schedule;
    private final dev.freshgenerator.underground.UnderLayers layers;
    /** The underground of each column of the chunk, computed once (a cache of the chunk's columns: the noise fill of 26.3
     * runs column by column, and the height queries of the structures ask single columns anywhere). */
    private final Under[] under = new Under[256];
    private final java.util.HashMap<Long, Boolean> dolines = new java.util.HashMap<>();
    /** Karst spring pools round the chunk being filled (HydroField.springsIn) and its corner. */
    private java.util.List<double[]> chunkSprings = java.util.List.of();
    private java.util.List<dev.freshgenerator.core.hydro.SeaGrottoes.Grotto> chunkGrottoes = java.util.List.of();
    private int springsX = Integer.MIN_VALUE, springsZ = Integer.MIN_VALUE;

    /** With the landforms of the world, the chamber model, the top of the deep lava (the native lava level near the bottom
     * of the world) and the fields of the underground (docs/underworld-ocean-1.0.md): lava tubes, collapse dolines, the
     * tight deep dark and the dry karst (each null: none). */
    public HydroAquifer(Aquifer nativeAquifer, HydroField field, dev.freshgenerator.landform.LandformDensity.World landforms,
                        dev.freshgenerator.landform.CaveRoomDensity.Model rooms, int deepLava, dev.freshgenerator.underground.UnderLayers layers) {
        this.layers = layers;
        this.rooms = rooms;
        this.deepLava = deepLava;
        this.nativeAquifer = Objects.requireNonNull(nativeAquifer);
        this.fastSolid = nativeAquifer instanceof Aquifer.NoiseBasedAquifer
                || nativeAquifer.getClass().getEnclosingClass() == Aquifer.class;
        if (nativeAquifer instanceof dev.freshgenerator.mixin.NoiseBasedAquiferAccessor acc) {
            this.nativeSkipAboveY = acc.freshgenerator$skipSamplingAboveY();
            this.nativeFluidPicker = acc.freshgenerator$globalFluidPicker();
        } else {
            this.nativeSkipAboveY = Integer.MAX_VALUE;
            this.nativeFluidPicker = null;
        }
        this.field = Objects.requireNonNull(field);
        this.landforms = landforms;
    }

    /** Records chunk-wide context from NoiseChunk.<init> so doFill and iterateNoiseColumn can prove sky-air bounds. */
    public HydroAquifer chunkContext(boolean cleanBeardAndBlender, int seaLevel) {
        return chunkContext(cleanBeardAndBlender, seaLevel, false, false);
    }
    public HydroAquifer chunkContext(boolean cleanBeardAndBlender, int seaLevel, boolean fluidDefault) {
        return chunkContext(cleanBeardAndBlender, seaLevel, fluidDefault, false);
    }
    public HydroAquifer chunkContext(boolean cleanBeardAndBlender, int seaLevel, boolean fluidDefault, boolean prelimMatches) {
        this.cleanBeardAndBlender = cleanBeardAndBlender;
        this.seaLevel = seaLevel;
        this.drySkipsNative = fastSolid && fluidDefault;
        this.prelimMatches = prelimMatches;
        // NoiseBasedAquifer sets skipSamplingAboveY = (floorDiv(maxSurface + 20, 12) + 1) * 12 + 10 >= maxSurface + 31.
        // Every Voronoi cell has fluidLevel <= max(seaLevel, maxSurface), so for y >= max(seaLevel, maxSurface) + 5
        // every cell's fluid.at(y) is AIR and calculatePressure gives r <= -5.5/2.5 = -2.2 < -2.0 (barrier = 0, pressure < 0).
        this.nativeSafeAirY = (nativeFluidPicker != null && nativeSkipAboveY != Integer.MAX_VALUE)
                ? Math.max(seaLevel, nativeSkipAboveY - 31) + 5 : Integer.MAX_VALUE;
        return this;
    }

    /** Whether solid blocks ({@code density > 0}) in column {@code (x, z)} are guaranteed to return {@code null}
     * ({@code defaultBlock}) with no fluid update, letting {@code FastChunkFill.doFill} skip {@code computeSubstance}. */
    public boolean isFastSolidColumn(int x, int z) {
        if (!fastSolid) return false;
        if (layers == null) return true;
        Under u;
        if (x == lastUnderX && z == lastUnderZ) u = lastUnder;
        else { u = under(x, z); lastUnderX = x; lastUnderZ = z; lastUnder = u; }
        return u == null || !u.carves;
    }

    /** Whether sky-air clipping in doFill is valid for this NoiseChunk (no beardifier, no blender, native NoiseBasedAquifer). */
    public boolean canSkyClip() {
        return cleanBeardAndBlender && nativeFluidPicker != null && nativeSkipAboveY != Integer.MAX_VALUE;
    }

    /** Strict upper bound (exclusive, aligned to 4 blocks) on every non-air block in the chunk volume, or volume.maxBlockY() + 1
     * when clipping is not safe (rifts/craters or unsupported fluid picker). Every y >= result is guaranteed AIR. */
    public int maxNonAirY(net.minecraft.world.level.levelgen.densityfunction.DensityVolume volume) {
        int fullTop = volume.maxBlockY() + 1;
        if (!canSkyClip()) return fullTop;
        int minX = volume.minBlockX(), maxX = volume.maxBlockX();
        int minZ = volume.minBlockZ(), maxZ = volume.maxBlockZ();
        int maxY;
        if (nativeFluidPicker.computeFluid(minX, seaLevel, minZ).at(seaLevel) == AIR) {
            int safeAquiferTop = Math.max(seaLevel, nativeSkipAboveY - 31) + 4;
            if (prelimMatches) {
                int localTop = Math.max(seaLevel, (int) Math.floor(field.maxTerrainBoundBox(minX - 8, minZ - 8, maxX + 8, maxZ + 8) - 8.0)) + 4;
                if (localTop < safeAquiferTop) safeAquiferTop = localTop;
            }
            maxY = safeAquiferTop;
        } else {
            maxY = Math.max(seaLevel, nativeSkipAboveY);
        }
        if (nativeFluidPicker.computeFluid(minX, maxY + 1, minZ).at(maxY + 1) != AIR) return fullTop;
        for (double[] sp : field.springsNearChunk(minX & ~15, minZ & ~15)) {
            int sy = (int) Math.ceil(sp[3]);
            if (sy > maxY) maxY = sy;
        }
        boolean checkLava = landforms != null && (hasLavaCandidate(minX, minZ) || hasLavaCandidate(maxX, minZ)
                || hasLavaCandidate(minX, maxZ) || hasLavaCandidate(maxX, maxZ));
        for (int z = minZ; z <= maxZ; z++) {
            boolean edgeZ = z == minZ || z == maxZ;
            for (int x = minX; x <= maxX; x++) {
                field.column(x, z, column);
                if (column.seaFree) return fullTop;
                int g = (int) Math.ceil(Math.max(column.terrain, column.base));
                if (g > maxY) maxY = g;
                if (column.wet() && column.water > maxY) maxY = column.water;
                if (checkLava) {
                    double lava = landforms.lavaAt(x, z);
                    if (!Double.isNaN(lava)) {
                        int lt = (int) Math.floor(lava);
                        if (lt > maxY) maxY = lt;
                    }
                }
                if ((edgeZ || x == minX || x == maxX) && column.effectiveWater() != HydroModel.NO_WATER) {
                    if (x == minX) maxY = Math.max(maxY, neighbourWater(x - 1, z));
                    if (x == maxX) maxY = Math.max(maxY, neighbourWater(x + 1, z));
                    if (z == minZ) maxY = Math.max(maxY, neighbourWater(x, z - 1));
                    if (z == maxZ) maxY = Math.max(maxY, neighbourWater(x, z + 1));
                }
            }
        }
        lastX = Integer.MIN_VALUE; lastZ = Integer.MIN_VALUE;
        int topExcl = (maxY + 4) & ~3;
        int minAllowed = Math.min(fullTop, volume.minBlockY() + 4);
        return Math.min(fullTop, Math.max(minAllowed, topExcl));
    }

    /** Strict upper bound (exclusive, aligned to 4 blocks) on every non-air block in a single column (x, z) for banded getBaseHeight. */
    public int maxNonAirYForColumn(int x, int z, int minY, int fullTop) {
        if (nativeFluidPicker == null || nativeSkipAboveY == Integer.MAX_VALUE) return fullTop;
        int maxY;
        if (nativeFluidPicker.computeFluid(x, seaLevel, z).at(seaLevel) == AIR) {
            int safeAquiferTop = Math.max(seaLevel, nativeSkipAboveY - 31) + 4;
            if (prelimMatches) {
                int localTop = Math.max(seaLevel, (int) Math.floor(field.maxTerrainBound8(x, z) - 8.0)) + 4;
                if (localTop < safeAquiferTop) safeAquiferTop = localTop;
            }
            maxY = safeAquiferTop;
        } else {
            maxY = Math.max(seaLevel, nativeSkipAboveY);
        }
        if (nativeFluidPicker.computeFluid(x, maxY + 1, z).at(maxY + 1) != AIR) return fullTop;
        load(x, z);
        int g = (int) Math.ceil(Math.max(column.terrain, column.base));
        if (g > maxY) maxY = g;
        if (lavaTop > maxY) maxY = lavaTop;
        if (water > maxY) maxY = water;
        if (curtain > maxY) maxY = curtain;
        if (riftFall > maxY) maxY = riftFall;
        if (layers != null) {
            Under u = (x == lastUnderX && z == lastUnderZ) ? lastUnder : under(x, z);
            lastUnderX = x; lastUnderZ = z; lastUnder = u;
            if (u != null && u.springs != null) {
                for (double[] sp : u.springs) {
                    int sy = (int) Math.ceil(sp[3]);
                    if (sy > maxY) maxY = sy;
                }
            }
        }
        int topExcl = (maxY + 4) & ~3;
        int minAllowed = Math.min(fullTop, minY + 4);
        return Math.min(fullTop, Math.max(minAllowed, topExcl));
    }

    private boolean hasLavaCandidate(int x, int z) {
        return landforms.hasLavaNear(x, z);
    }

    private int neighbourWater(int nx, int nz) {
        field.column(nx, nz, neighbour);
        return neighbour.wetIncludingSea() ? neighbour.effectiveWater() : Integer.MIN_VALUE;
    }

    private void load(int x, int z) {
        if (x == lastX && z == lastZ) return;
        lastX = x; lastZ = z;
        room = rooms == null ? null : rooms.near(x, z);
        field.column(x, z, column);
        ground = (int) Math.ceil(column.terrain);
        double lava = landforms == null ? Double.NaN : landforms.lavaAt(x, z);
        lavaTop = Double.isNaN(lava) ? Integer.MIN_VALUE : (int) Math.floor(lava);
        crust = lavaTop != Integer.MIN_VALUE && landforms.crustAt(x, z);
        rift = landforms != null && landforms.nearRift(x, z, RIFT_MARGIN);
        // Rivers and lakes pour into a rift: a column of the rift (dry, its ground well below) beside river or lake
        // water outside it carries a waterfall from that water down its wall (the river ended in a pool at the brink).
        riftFall = HydroModel.NO_WATER;
        boolean colWet = column.wet();
        water = colWet ? column.water : HydroModel.NO_WATER;
        // In and beside a rift, and in a crater bowl closed above the sea level, the ground below the sea level is no
        // sea (seaFree; rifts stay away from other low ground): a plunge pool at Y27 counted as sea water at Y62, and
        // the river at Y63 above it got no waterfall (seed 424242 X-7793 Z-1168). Each neighbour by its own rule.
        int self = column.effectiveWater();
        surfaceLevel = Math.max(water, self);
        curtain = HydroModel.NO_WATER;
        lowerNeighbour = false;
        boolean needRiftFall = rift && !colWet;
        // Dry inland columns above sea level (not in a rift) cannot have riftFall, curtain or lowerNeighbour: skip the 4 neighbours.
        if (needRiftFall || self != HydroModel.NO_WATER || water != HydroModel.NO_WATER) {
            for (int d = 0; d < 4; d++) {
                field.column(x + DX[d], z + DZ[d], neighbour);
                if (needRiftFall && neighbour.wet() && neighbour.water >= ground + 3 && neighbour.water > riftFall)
                    riftFall = neighbour.water;
                int w = neighbour.effectiveWater();
                if (w != HydroModel.NO_WATER && neighbour.wetIncludingSea()) {
                    if (self != HydroModel.NO_WATER && w >= self + 2 && w > curtain) curtain = w;
                    if (water != HydroModel.NO_WATER && w < water) lowerNeighbour = true;
                } else if (water != HydroModel.NO_WATER && !lowerNeighbour && neighbour.terrain <= water) {
                    // a dry neighbour lower than our surface: water will run over the edge (lip)
                    lowerNeighbour = true;
                }
            }
        }
        skyAboveY = column.seaFree ? Integer.MAX_VALUE : Math.max(Math.max(ground - 1, lavaTop), Math.max(water, curtain));
        int safe = Integer.MAX_VALUE;
        if (nativeFluidPicker != null && nativeSafeAirY != Integer.MAX_VALUE
                && nativeFluidPicker.computeFluid(x, seaLevel, z).at(seaLevel) == AIR) {
            safe = nativeSafeAirY;
            if (prelimMatches && skyAboveY + 1 < safe) {
                int localSafe = Math.max(seaLevel, (int) Math.floor(field.maxTerrainBound8(x, z) - 8.0)) + 5;
                if (localSafe < safe) safe = localSafe;
            }
        }
        colSafeAirY = safe;
    }

    @Override
    public BlockState computeSubstance(int x, int y, int z, double density) {
        ours = false; schedule = false;
        Under u;
        if (layers == null) u = null;
        else if (x == lastUnderX && z == lastUnderZ) u = lastUnder;
        else { u = under(x, z); lastUnderX = x; lastUnderZ = z; lastUnder = u; }
        if (density > 0.0 && fastSolid && (u == null || !u.carves)) {
            ours = true; schedule = false;
            return null;
        }
        if (u != null && u.carves) {
            // Lava tubes (LavaTubes) and collapse dolines (Dolines) open the rock and keep their air dry; the fallen roof
            // of a doline lies on the chamber floor below it (docs/underworld-ocean-1.0.md, sections 3-4).
            if (u.tubeTop > u.tubeBottom && y >= u.tubeBottom && y <= u.tubeTop) {
                ours = true;
                // Under a window the fallen roof lies heaped on the tube floor.
                return y < u.tubeBottom + u.tubeMound ? tubeRubble(x, y, z) : AIR;
            }
            // The skylight of a garden hall: the shaft from its dome to the forest floor above, dry like a doline.
            if (u.sky != null && u.sky.skyShaft(x + 0.5, y + 0.5, z + 0.5, u.ground)) { ours = true; return AIR; }
            if (u.doline != null) {
                if (u.doline.shaft(x + 0.5, y + 0.5, z + 0.5, u.ground)) { ours = true; return AIR; }
                // The fallen roof lies in the chamber: in its dome and from a few blocks under the foot of the cone up. Without
                // a floor every cave under the cone down to the bottom of the world was filled with rubble - plugs of stone in
                // the passages of the deep dark under the chamber (code review 01.12).
                if (density <= 0 && y <= u.coneTop && (y >= u.doline.coneY() - CONE_FLOOR || u.dolineRoom.q(x + 0.5, y + 0.5, z + 0.5) < 1))
                    { ours = true; return rubble(x, y, z); }
            }
            // The swallow hole of a ponor (Landforms.Ponor): an open mouth in the bed of its doline, then a winding shaft
            // into the karst ending in a small chamber. The mouth is cut in each column from its own ground down - a
            // straight well as wide as the swing of the shaft below it, its rim cut back at 45 degrees where the ground
            // rises faster: nothing hangs over the hole (audits 30.11: gravel over the slot where the winding shaft ran
            // under the bed, closed voids under the rim where the top layer was cut at the level of the centre). The
            // water of a stream ending over it pours in (its lowest block over the hole is scheduled).
            if (u.ponor != null && y >= u.shaftTop - u.shaftLen - 3) {
                double t = u.shaftTop - y, mx = x + 0.5 - u.holeX, mz = z + 0.5 - u.holeZ;
                double rho = Math.sqrt(mx * mx + mz * mz), mouth = u.shaftR + SHAFT_SWING;
                if (t < MOUTH_DEPTH) {
                    load(x, z);
                    int top = ground - 1, lowest = rho < mouth ? u.shaftTop - MOUTH_DEPTH + 1 : u.shaftTop + (int) Math.ceil(rho - mouth);
                    if (lowest <= top) {
                        if (y >= lowest && y <= top) { ours = true; return AIR; }
                        if (y == top + 1 && water != HydroModel.NO_WATER && y <= water) { ours = true; schedule = true; return WATER; }
                    }
                } else {
                    double a = u.shaftPhase + t / 5.0;
                    double cx = u.holeX + SHAFT_SWING * Math.cos(a), cz = u.holeZ + SHAFT_SWING * Math.sin(a);
                    double r = t > u.shaftLen - 1 ? Math.max(3.0, u.shaftR) : u.shaftR, dx = x + 0.5 - cx, dz = z + 0.5 - cz;
                    if (dx * dx + dz * dz < r * r) { ours = true; return AIR; }
                }
            }
            // Sea caves at the foot of the cliffs (SeaGrottoes): sea water up to the surface, air above, gravel on the floor.
            if (u.grottoes != null && y >= GROTTO_LOW && y <= u.carved) for (double[] g : u.grottoes) {
                int k = dev.freshgenerator.core.hydro.SeaGrottoes.Grotto.at(g, y);
                if (k == 1) { ours = true; return WATER; }
                if (k == 2) { ours = true; return AIR; }
                // The gravel of the floor only replaces rock: in front of the mouth the sea floor lies lower and the layer
                // hung over the water (code review 30.11).
                if (k == 3 && density > 0) { ours = true; return GRAVEL; }
            }
            // The vent at the bottom of a karst spring pool (HydroReach.resurgence): a well down from the bottom of the
            // pool, then the flooded passage into the rock under the hill the water comes from. The passage leaves the
            // well SUMP_WELL blocks under the bottom: run just under the floor, it left the sand of the floor hanging over
            // its water (audit 30.11, seed 31415926 X1448 Y179-181 Z820: three blocks of sand over five of water).
            if (u.springs != null) for (double[] sp : u.springs) {
                if (y > sp[3]) continue;
                double bottom = sp[3] - dev.freshgenerator.core.hydro.HydroReach.SPRING_CENTRE;
                double px = x + 0.5 - (sp[0] + 0.5 * sp[4]), pz = z + 0.5 - (sp[1] + 0.5 * sp[5]);
                if (px * px + pz * pz < WELL_R * WELL_R && y >= bottom - SUMP_WELL - 1) { ours = true; return WATER; }
                // Along the passage: horizontal into the rock and down at about 40 degrees.
                double py = y + 0.5 - (bottom - SUMP_WELL);
                double ax = sp[4] * 0.78, az = sp[5] * 0.78, ay = -0.63, along = px * ax + py * ay + pz * az;
                if (along < 0 || along > SUMP_LENGTH) continue;
                double qx = px - along * ax, qy = py - along * ay, qz = pz - along * az, rr = SUMP_R * (1 - 0.25 * along / SUMP_LENGTH);
                if (qx * qx + qy * qy + qz * qz < rr * rr) { ours = true; return WATER; }
            }
        }
        if (density <= 0) {
            load(x, z);
            if (y > skyAboveY && (u == null || !u.tight || y >= u.deepTop)) {
                if (y >= colSafeAirY && nativeFluidPicker.computeFluid(x, y, z).at(y) == AIR) {
                    ours = true; schedule = false;
                    return AIR;
                }
                if (y > nativeSkipAboveY && nativeFluidPicker != null) {
                    ours = true; schedule = false;
                    return nativeFluidPicker.computeFluid(x, y, z).at(y);
                }
                return nativeAquifer.computeSubstance(x, y, z, density);
            }
            if (y >= ground - 1) {
                // The lava lake of an active summit crater (a sink of the drainage network: no water there).
                // Its surface is partly crusted over: magma plates between glowing cracks.
                if (y <= lavaTop) { ours = true; schedule = false; return y == lavaTop && crust ? CRUST : LAVA; }
                if (water != HydroModel.NO_WATER && y <= water) {
                    ours = true; schedule = y == water && lowerNeighbour;
                    return WATER;
                }
                int surface = surfaceLevel;
                if (curtain != HydroModel.NO_WATER && surface != HydroModel.NO_WATER && y > surface && y <= curtain) {
                    ours = true; schedule = true;
                    return y == curtain ? FLOWING : FALLING;
                }
            }
            // A rift is dry inside: its floor may lie far below the sea level, where the native aquifer filled it with
            // sea water as if it were the sea. The water the drainage model brings in (rivers, falls) is placed above.
            // So is a crater bowl closed above the sea level that the drainage model keeps dry (a desert crater stood
            // full at Y62: audit 26.11 Opus N-9).
            // The great chambers are dry above the deep lava: the native aquifer gave each of its cells its own level
            // and fluid with a barrier of one block between them, and in a dome tens of blocks high that hung a lake of
            // water or lava over open air on a shelf of one block (audit 26.11 Opus N-8: 13 blocks of water over one
            // block of deepslate over 13 blocks of air, seed 7391827364 X1170 Z1094; 12 976 water and 5621 lava cells in
            // one dome, X925 Y-72 Z488). Lava pools on the floor at the deep lava level stay.
            if (room != null && y > deepLava && y < ground - 8) {
                double q = room.q(x, y, z);
                if (q < DOME_DRY) { ours = true; schedule = false; return AIR; }
                // So are the conduits leaving its walls: past the dome the native aquifer gave a conduit its cells' levels,
                // water in one part and air in the next with a barrier block between them - the end of the conduit was a
                // closed pocket (audit 28.11 caves: seed -869037079925913110, chamber X250 Y-49 Z-1066, conduit 13 dry to
                // q 1.32, water to q 1.72, deepslate at X203 Y-56 Z-1096, a closed pocket of 381 blocks of air beyond; 17 of
                // 55 conduits of that chamber not reachable from it).
                double cd = q > 0.85 ? room.conduitDensity(x, y, z, CONDUIT_SEAL) : CONDUIT_SEAL;
                if (cd < CONDUIT_DRY) { ours = true; schedule = false; return AIR; }
                // Its border is sealed: the native aquifer cut there gave water or lava standing open against the dry air,
                // and it poured down the dome walls - 772 open sources round one chamber against 63 before, 1586 blocks
                // of water and lava in 15 s (audit 27.11 Opus N-1, code KO-01: seed 7391827364 X1182 Y-40 Z1094). A fluid
                // block with a face on the dry zone becomes rock; fluid farther out keeps its native barriers.
                if (q < DOME_DRY + DOME_SEAL || cd < CONDUIT_SEAL) {
                    BlockState native_ = nativeAquifer.computeSubstance(x, y, z, density);
                    if (native_ != null && !native_.getFluidState().isEmpty() && touchesDryDome(x, y, z)) {
                        ours = true; schedule = false; return null;
                    }
                    return native_;
                }
            }
            if (column.seaFree && y >= ground - RIFT_DRY) {
                if (riftFall != HydroModel.NO_WATER && y >= ground - 1 && y <= riftFall) {
                    ours = true; schedule = true;
                    return y == riftFall ? FLOWING : FALLING;
                }
                ours = true; schedule = false; return AIR;
            }
            if (u != null) {
                // The deep dark of the quiet regions is a little tighter: a thin margin of its passages stays rock (user
                // request 30.11, section 5). It was a band of 0.075 - most passages pinched shut and the biome was seen as
                // scraps ending after a few blocks (user 30.11) - now a crust. Not in the great chambers.
                if (u.tight && y < u.deepTop && y > u.hotTop + dev.freshgenerator.underground.UnderLayers.DEEP_MARGIN
                        && density > -TIGHT && (room == null || room.q(x, y, z) > 2.2)) { ours = true; return null; }
                // The caves are dry above the deep lava: the random cells of the native aquifer give way to the water the
                // cave decoration lays where the rock holds it (CaveWater: lakes in the hollows of the floors, seeps under
                // rivers and lakes, springs; CaveDecor: the rivers of the karst at its water table). Each native cell
                // filled its piece of a passage to its own level, and where the passage ran on into a lower cell the water
                // ended in a vertical face that CavePools walled in: a tank of water standing out of the wall (user 30.11).
                // Only in the rock a few blocks under the carved ground, and away from the sea (UnderLayers.coastal): the
                // sea over a shore below Y63 comes from the native fill too.
                // From the deep lava level up: native water stood on the lava below it (audit 30.11, seed 2718281828 X277-280
                // Y-102 Z-80..-76, water touching lava in a hot cave).
                if (u.dry && y >= deepLava && y < ground - KARST_ROOF) {
                    // When nativeAquifer is NoiseBasedAquifer (or disabled) with a real fluid default, its only possible
                    // outputs for density <= 0 are null (barrier), a fluid (water/lava), or AIR - all of which yield AIR
                    // here with no fluid update (skips ~14.8% of plains CPU spent in Voronoi aquifer evaluation).
                    if (drySkipsNative) { ours = true; schedule = false; return AIR; }
                    BlockState n = nativeAquifer.computeSubstance(x, y, z, density);
                    // Fluid and the barriers between the native cells alike: a barrier only parts two fluid levels, and in the
                    // dry karst it stood as a wall across a dry passage (code review 30.11). A source of the native fill left
                    // open beside it becomes rock before the features (CavePools).
                    if (n == null || !n.getFluidState().isEmpty()) { ours = true; schedule = false; return AIR; }
                    return n;
                }
            }
        }
        return nativeAquifer.computeSubstance(x, y, z, density);
    }

    /** Density margin of the passages of the deep dark that stays rock (the cave fields fall about 0.1 per block from
     * their walls). */
    static final double TIGHT = 0.025;
    /** Rock under the carved ground above which the caves keep their native water. */
    static final int KARST_ROOF = 4;
    /** Depth under the foot of the cone of a doline (its base on the chamber floor) to which its rubble fills the air
     * outside the dome (the floor of the chamber is uneven). */
    static final int CONE_FLOOR = 4;

    /** The underground of one column. */
    private static final class Under {
        int x, z;
        double ground, tubeBottom, tubeTop, tubeMound, coneTop = Double.NEGATIVE_INFINITY, hotTop, deepTop;
        boolean carves, tight, dry;
        dev.freshgenerator.core.Dolines.Doline doline;
        /** The chamber of the doline. */
        dev.freshgenerator.core.CaveRooms.Room dolineRoom;
        /** The garden hall whose skylight may reach this column. */
        dev.freshgenerator.core.CaveHalls.Hall sky;
        /** The ponor whose swallow hole may reach this column, its top (the bed at the centre), depth, radius and phase. */
        dev.freshgenerator.core.Landforms.Ponor ponor;
        double holeX, holeZ;
        int shaftTop;
        double shaftLen, shaftR, shaftPhase;
        /** Karst spring pools whose flooded passage may reach this column. */
        java.util.List<double[]> springs;
        /** Sea caves whose passage may reach this column, and the carved ground of the column (their arch opens to the sky
         * where less than two blocks of rock would stay over it). */
        java.util.List<double[]> grottoes;
        double carved;
    }
    /** Swallow hole of a ponor: sideways swing of its winding axis (blocks), and how far from the bottom node its shaft can
     * reach (the mouth up to PONOR_REACH off, the widest shaft of a broad stream and its swing). */
    static final double SHAFT_SWING = 1.2, PONOR_NEAR = HydroField.PONOR_REACH + 12;
    /** Depth of the straight mouth of a swallow hole under the bed at its centre (the soil and loose bed lie within it). */
    static final int MOUTH_DEPTH = 4;
    /** The swallow holes of the ponors round the chunk being filled: {mouth x, z, top, length, radius, phase}, or an empty
     * array where the model has no ponor or a lake covers it. */
    private final java.util.HashMap<dev.freshgenerator.core.Landforms.Ponor, double[]> holes = new java.util.HashMap<>();
    private double[] hole(dev.freshgenerator.core.Landforms.Ponor p) {
        double[] m = field.ponorHole(p.x, p.z);
        if (m == null) return new double[0];
        HydroField.Column c = new HydroField.Column();
        field.column((int) Math.floor(m[0]), (int) Math.floor(m[1]), c);
        if (c.kind == HydroField.LAKE) return new double[0];
        long h = dev.freshgenerator.core.GradientNoise.mix(((long) p.x << 32) ^ (p.z & 0xffffffffL) ^ 0x50C0L);
        // A broad stream falls into a wider hole: the shaft takes the stream's width.
        double r = Math.max(1.8 + 0.6 * (((h >>> 7) & 0xffff) / 65535.0), m[2] / 2 + 1);
        return new double[]{m[0], m[1], Math.ceil(c.terrain) - 1, 12 + 14 * ((h >>> 11) * 0x1.0p-53), Math.min(r, 6), ((h >>> 23) & 0xffff) / 65535.0 * 2 * Math.PI};
    }
    /** Lowest block a sea cave touches (the gravel under its floor at the mouth, SeaGrottoes.Grotto.floor). */
    static final int GROTTO_LOW = (int) HydroModel.SEA_LEVEL - 7;
    /** Flooded passage of a karst spring: length along its axis and radius at its mouth; the well down to it from the
     * bottom of the pool (radius, and depth of the passage's start under the bottom). */
    static final double SUMP_LENGTH = 14, SUMP_R = 2.0, WELL_R = 1.6, SUMP_WELL = 6;

    private Under under(int x, int z) {
        int slot = (x & 15) | (z & 15) << 4;
        Under u = under[slot];
        if (u != null && u.x == x && u.z == z) return u;
        u = new Under();
        u.x = x; u.z = z;
        dev.freshgenerator.core.hydro.BaseTerrain terrain = field.model().terrain();
        u.ground = terrain.at(x, z);
        u.tubeBottom = 0; u.tubeTop = -1;
        if (landforms != null) {
            // The tube as UnderLayers.tube cuts it: sealed under and beside water, a window only on dry ground.
            double[] tube = dev.freshgenerator.underground.UnderLayers.tube(landforms, field, tubeCol, x, z);
            if (tube != null) { u.tubeBottom = tube[0]; u.tubeTop = tube[1]; u.tubeMound = tube[3]; }
        }
        dev.freshgenerator.core.CaveRooms.Room r = rooms == null ? null : rooms.near(x, z);
        dev.freshgenerator.core.Dolines.Doline d = r == null ? null : dev.freshgenerator.core.Dolines.of(r, terrain::at);
        if (d != null) {
            long key = d.id();
            Boolean open = dolines.get(key);
            if (open == null) { open = layers.dolineOpen(d, r, terrain, field, landforms); dolines.put(key, open); }
            if (open) {
                u.doline = d;
                u.dolineRoom = r;
                u.coneTop = d.cone(x + 0.5, z + 0.5);
            }
        }
        if (landforms != null) {
            // The swallow hole of a ponor (shaft): only where the drainage model sees the ponor (HydroField.ponorHole), its
            // mouth at the end of the stream; none under a lake that covers the doline. Once per ponor and chunk.
            dev.freshgenerator.core.Landforms.Ponor p = landforms.ponorNear(x, z, PONOR_NEAR);
            if (p != null) {
                double[] hole = holes.computeIfAbsent(p, this::hole);
                if (hole.length > 0) {
                    double dx = x + 0.5 - hole[0], dz = z + 0.5 - hole[1], lim = hole[4] + SHAFT_SWING + 1.5;
                    if (dx * dx + dz * dz < lim * lim) {
                        u.ponor = p; u.holeX = hole[0]; u.holeZ = hole[1];
                        u.shaftTop = (int) hole[2]; u.shaftLen = hole[3]; u.shaftR = hole[4]; u.shaftPhase = hole[5];
                    }
                }
            }
        }
        // Spring pools near the chunk, looked up once per chunk (a reach query per column scanned whole tiles).
        int cx0 = x & ~15, cz0 = z & ~15;
        if (cx0 != springsX || cz0 != springsZ) {
            springsX = cx0; springsZ = cz0;
            chunkSprings = field.springsNearChunk(cx0, cz0);
            chunkGrottoes = field.grottoes().nearChunk(cx0, cz0);
        }
        for (var g : chunkGrottoes) {
            if (!g.inBox(x, z)) continue;
            double carved = u.grottoes == null ? field.terrainAt(x, z) : u.carved;
            double[] section = g.column(x, z, carved);
            if (section == null) continue;
            if (u.grottoes == null) { u.grottoes = new java.util.ArrayList<>(1); u.carved = carved; }
            u.grottoes.add(section);
        }
        double sumpLim2 = (SUMP_LENGTH + 4) * (SUMP_LENGTH + 4);
        for (double[] q : chunkSprings) {
            double dx = x - q[0], dz = z - q[1];
            if (dx * dx + dz * dz > sumpLim2) continue;
            if (u.springs == null) u.springs = new java.util.ArrayList<>(2);
            u.springs.add(q);
        }
        u.sky = halls == null ? null : halls.skyNear(x, z);
        // Only the columns the shaft can reach (its widest bulge, funnel and lean: under 2.5 radii and 8 blocks from its
        // axis) test it block by block.
        if (u.sky != null && u.sky.fromSky(x + 0.5, z + 0.5) > u.sky.skyHorizontalReach()) u.sky = null;
        u.carves = u.tubeTop >= u.tubeBottom || u.doline != null || u.ponor != null || u.springs != null || u.grottoes != null || u.sky != null;
        double geo = layers.geothermal(landforms, x, z);
        boolean marine = u.ground < 58;
        u.hotTop = layers.hotTop(x, z, geo);
        u.deepTop = layers.deepTop(x, z);
        u.tight = dev.freshgenerator.underground.UnderLayers.deepDark(layers.quiet(x, z, geo, marine), 0);
        double sea = HydroModel.SEA_LEVEL + 1;
        u.dry = !marine && u.ground >= sea && terrain.at(x + 16, z) >= sea && terrain.at(x - 16, z) >= sea
                && terrain.at(x, z + 16) >= sea && terrain.at(x, z - 16) >= sea;
        under[slot] = u;
        return u;
    }

    /** The fallen roof of a doline: broken rock of the roof (stone above Y0, deepslate below) with tuff and gravel. */
    private static BlockState rubble(int x, int y, int z) {
        long h = dev.freshgenerator.core.GradientNoise.mix(x * 0x9E3779B97F4A7C15L + y * 0xC2B2AE3D27D4EB4FL + z * 0x165667B19E3779F9L);
        double u = (h >>> 11) * 0x1.0p-53;
        if (y >= 0) return u < 0.5 ? Blocks.STONE.defaultBlockState() : u < 0.85 ? Blocks.COBBLESTONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState();
        return u < 0.45 ? Blocks.DEEPSLATE.defaultBlockState() : u < 0.85 ? Blocks.COBBLED_DEEPSLATE.defaultBlockState() : Blocks.TUFF.defaultBlockState();
    }

    /** The fallen roof of a lava tube window: the rock of the flow over it (basalt, blackstone, tuff). */
    private static BlockState tubeRubble(int x, int y, int z) {
        long h = dev.freshgenerator.core.GradientNoise.mix(x * 0x632BE59BD9B4E019L + y * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL);
        double u = (h >>> 11) * 0x1.0p-53;
        return u < 0.5 ? Blocks.BASALT.defaultBlockState() : u < 0.75 ? Blocks.TUFF.defaultBlockState() : u < 0.9 ? Blocks.BLACKSTONE.defaultBlockState() : Blocks.SMOOTH_BASALT.defaultBlockState();
    }

    /** Whether a face neighbour of (x, y, z) lies in the dry zone of the chamber (room set by load). */
    private boolean touchesDryDome(int x, int y, int z) {
        for (int d = 0; d < 6; d++) {
            int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = y + (d == 2 ? 1 : d == 3 ? -1 : 0), nz = z + (d == 4 ? 1 : d == 5 ? -1 : 0);
            if (ny <= deepLava) continue;
            double q = room.q(nx, ny, nz);
            if (q < DOME_DRY || (q > 0.85 && room.conduitDensity(nx, ny, nz, CONDUIT_DRY) < CONDUIT_DRY)) return true;
        }
        return false;
    }

    @Override
    public boolean shouldScheduleFluidUpdate() {
        return ours ? schedule : nativeAquifer.shouldScheduleFluidUpdate();
    }
}

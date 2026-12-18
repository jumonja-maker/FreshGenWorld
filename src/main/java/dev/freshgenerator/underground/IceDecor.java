package dev.freshgenerator.underground;

import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.landform.CaveHallDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrackingIceBlock;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Block-scale features below the interpolation limit of the terrain. All writes belong to one chunk. */
final class IceDecor {
    private final WorldGenLevel level;
    private final ChunkAccess chunk;
    private final int x0, z0, minY;
    private final int[] sections, split = new int[256];
    private final long seed;
    private final List<BoundingBox> boxes;
    private final List<IceLavaCraters.Crater> craters;
    private final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
    private final ChunkAccess[] neighbours = new ChunkAccess[9];
    private final byte[][] hotSections;
    private final boolean[] mayAir;
    private final dev.freshgenerator.core.tree.FreshWorldConfig filterCfg;

    IceDecor(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, List<BoundingBox> boxes,
             List<IceLavaCraters.Crater> craters, long seed, int[] sections) {
        this(level, chunk, x0, z0, boxes, craters, seed, sections, null);
    }

    IceDecor(WorldGenLevel level, ChunkAccess chunk, int x0, int z0, List<BoundingBox> boxes,
             List<IceLavaCraters.Crater> craters, long seed, int[] sections,
             dev.freshgenerator.core.tree.FreshWorldConfig filterCfg) {
        this.level = level; this.chunk = chunk; this.x0 = x0; this.z0 = z0; this.minY = chunk.getMinY();
        this.sections = sections; this.boxes = boxes; this.craters = craters; this.seed = seed;
        this.filterCfg = (filterCfg != null && !filterCfg.disabledDecorByBiome().isEmpty()) ? filterCfg : null;
        neighbours[4] = chunk;
        hotSections = new byte[9][chunk.getSectionsCount()];
        mayAir = new boolean[chunk.getSectionsCount()];
        Arrays.fill(split, Integer.MIN_VALUE);
    }

    /** True when per-biome CAVE_DECOR filtering allows decorating the exact block biome at (x, y, z). */
    boolean decorAllowed(int x, int y, int z) {
        if (filterCfg == null) return true;
        if (y < minY || y >= minY + chunk.getHeight()) return false;
        var holder = inside(x, z)
                ? chunk.getSection(chunk.getSectionIndex(y)).getBiome(x & 15, y & 15, z & 15)
                : level.getBiome(p.set(x, y, z));
        String bid = holder.unwrapKey().map(k -> k.identifier().toString()).orElse("");
        return filterCfg.isDecorEnabled(bid, dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.CAVE_DECOR);
    }

    /** First height above deep ice in this block column. A thin edge can sit between all sixteen quart samples. */
    int splitAboveDeep(int x, int z) {
        int dx = x & 15, dz = z & 15, column = dz * 16 + dx;
        if (split[column] != Integer.MIN_VALUE) return split[column];
        int boundary = minY - 24;
        for (int i = sections.length - 1; i >= 0; i--) {
            if (sections[i] == CaveDecor.ICE) {
                boundary = minY + 16 * (i + 1);
                break;
            }
            if (sections[i] >= 0) continue;
            var section = chunk.getSection(i);
            for (int dy = 15; dy >= 0; dy--) {
                if (section.getBiome(dx, dy, dz).is(CaveBiomes.ICE_CAVES)) {
                    boundary = minY + i * 16 + dy + 1;
                    break;
                }
            }
            if (boundary >= minY) break;
        }
        split[column] = boundary;
        return boundary;
    }

    /** After upscaleBiomes, 26.4 stores one biome per BLOCK. A four-block corner sample misses thin
     * edges. Most sections contain only one ice tier, so only mixed palettes need a per-block lookup. */
    static int[] iceSections(ChunkAccess chunk) {
        int[] out = null;
        for (int i = 0; i < chunk.getSectionsCount(); i++) {
            var biomes = chunk.getSection(i).getBiomes();
            boolean upper = biomes.maybeHas(b -> b.is(CaveBiomes.UPPER_ICE_CAVES));
            boolean deep = biomes.maybeHas(b -> b.is(CaveBiomes.ICE_CAVES));
            if (!upper && !deep) continue;
            if (out == null) out = new int[chunk.getSectionsCount()];
            var key = upper ? CaveBiomes.UPPER_ICE_CAVES : CaveBiomes.ICE_CAVES;
            out[i] = upper && deep || biomes.maybeHas(b -> !b.is(key)) ? -1 : upper ? CaveDecor.UPPER_ICE : CaveDecor.ICE;
        }
        return out;
    }
    boolean icySection(int index) { return sections[index] != CaveDecor.NONE; }
    int kind(int x, int y, int z) {
        if (y < minY || y >= minY + chunk.getHeight()) return CaveDecor.NONE;
        int i = chunk.getSectionIndex(y);
        return sections[i] < 0 ? CaveDecor.kindOf(chunk.getSection(i).getBiome(x & 15, y & 15, z & 15)) : sections[i];
    }
    private int kindWorld(int x, int y, int z) {
        if (y < minY || y >= minY + chunk.getHeight()) return CaveDecor.NONE;
        if (inside(x, z)) return kind(x, y, z);
        return level == null ? CaveDecor.NONE : CaveDecor.kindOf(level.getBiome(p.set(x, y, z)));
    }
    /** 0 inside pure deep minecraft:ice_caves, ramping toward 1 within ~6 blocks of lateral or bottom non-ice rock
     * so vanilla packed_ice walls feather organically into stone/deepslate/calcite instead of a 1-block LEGO cliff. */
    double edgeBlend(int x, int y, int z) {
        int secIdx = chunk.getSectionIndex(y);
        int belowIdx = y - 6 >= minY ? chunk.getSectionIndex(y - 6) : -1;
        if (sections[secIdx] == CaveDecor.ICE && belowIdx >= 0 && sections[belowIdx] == CaveDecor.ICE) return 0.0;
        int nonIce = 0;
        if (y - 6 < minY || !CaveDecor.isIce(kindWorld(x, y - 6, z))) nonIce += 2;
        if (!CaveDecor.isIce(kindWorld(x + 5, y, z))) nonIce++;
        if (!CaveDecor.isIce(kindWorld(x - 5, y, z))) nonIce++;
        if (!CaveDecor.isIce(kindWorld(x, y, z + 5))) nonIce++;
        if (!CaveDecor.isIce(kindWorld(x, y, z - 5))) nonIce++;
        return nonIce == 0 ? 0.0 : Math.min(1.0, nonIce / 5.0);
    }
    boolean inside(int x, int z) { return x >= x0 && x < x0 + 16 && z >= z0 && z < z0 + 16; }
    boolean thermal(int x, int y, int z) { return IceCraterDecor.thermal(craters, x, y, z); }

    BlockState get(int x, int y, int z) { return level.getBlockState(p.set(x, y, z)); }
    void set(int x, int y, int z, BlockState state) { level.setBlock(p.set(x, y, z), state, 2); }

    static boolean nativeIceFeature(BlockState s) {
        return s.is(Blocks.BRITTLE_ICE) || s.is(Blocks.ICICLE) || s.is(Blocks.ICE_CRYSTAL) || s.is(Blocks.POWDER_SNOW);
    }

    static boolean brittleAbove(WorldGenLevel level, int x, int y, int z, BlockPos.MutableBlockPos p) {
        for (int dy = 1; dy <= 8; dy++) if (level.getBlockState(p.set(x, y + dy, z)).is(Blocks.BRITTLE_ICE)) return true;
        return false;
    }

    static boolean rock(BlockState s) {
        return s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(Blocks.CALCITE) || s.is(Blocks.ICE)
                || s.is(Blocks.BLUE_ICE) || s.is(Blocks.PACKED_ICE);
    }
    static boolean artificial(BlockState s) {
        return s.hasBlockEntity() || s.is(BlockTags.PLANKS) || s.is(BlockTags.FENCES) || s.is(BlockTags.RAILS)
                || s.is(BlockTags.STONE_BRICKS) || s.is(Blocks.COBWEB) || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.COBBLESTONE);
    }
    static boolean artificialNear(WorldGenLevel level, int x, int y, int z, BlockPos.MutableBlockPos p) {
        for (int[] d : CaveGardenDecor.FACES)
            if (artificial(level.getBlockState(p.set(x + d[0], y + d[1], z + d[2])))) return true;
        return false;
    }

    private boolean safe(int x, int y, int z) {
        return inside(x, z) && CaveDecor.isIce(kind(x, y, z)) && decorAllowed(x, y, z) && !thermal(x, y, z)
                && !artificialNear(level, x, y, z, p);
    }
    boolean clearAir(int x, int bottom, int top, int z) {
        if (bottom > top || CaveWater.nearPiece(boxes, x, bottom, top, z)) return false;
        for (int y = bottom; y <= top; y++) if (!get(x, y, z).isAir() || !safe(x, y, z)) return false;
        return true;
    }

    /** Lighting is not propagated yet during FEATURES. Two-tier emitter check:
     * status 1 = cold (skip), status 2 = weak emitters only (light 5..7, reach <= 2 -> tiny 5x5x5 check),
     * status 3 = bright emitter (light > 7 or lava, full radius 12). Cuts ~98% of scan cost near glow_lichen/amethyst. */
    private boolean heated(int x, int low, int high, int z) {
        final int maxReach = 12;
        for (int cz = (z - maxReach) >> 4; cz <= (z + maxReach) >> 4; cz++) for (int cx = (x - maxReach) >> 4; cx <= (x + maxReach) >> 4; cx++) {
            int index = (cz - (z0 >> 4) + 1) * 3 + cx - (x0 >> 4) + 1;
            ChunkAccess ch = neighbours[index];
            if (ch == null) neighbours[index] = ch = level.getChunk(cx, cz);
            for (int sy = Math.max(low - maxReach, minY) >> 4; sy <= Math.min(high + maxReach, minY + chunk.getHeight() - 1) >> 4; sy++) {
                int sectionIndex = sy - (minY >> 4);
                byte status = hotSections[index][sectionIndex];
                var section = ch.getSection(sectionIndex);
                if (status == 0) {
                    if (section.maybeHas(s -> s.getFluidState().is(Fluids.LAVA) || s.getLightEmission() > 7)) status = 3;
                    else if (section.maybeHas(s -> s.getLightEmission() > 4)) status = 2;
                    else status = 1;
                    hotSections[index][sectionIndex] = status;
                }
                if (status == 1) continue;
                int reach = status == 3 ? maxReach : 2;
                int bz0 = Math.max(z - reach, cz * 16), bz1 = Math.min(z + reach, cz * 16 + 15);
                if (bz0 > bz1) continue;
                int bx0 = Math.max(x - reach, cx * 16), bx1 = Math.min(x + reach, cx * 16 + 15);
                if (bx0 > bx1) continue;
                int by0 = Math.max(low - reach, sy * 16), by1 = Math.min(high + reach, sy * 16 + 15);
                if (by0 > by1) continue;
                for (int bz = bz0; bz <= bz1; bz++)
                    for (int bx = bx0; bx <= bx1; bx++) {
                        int dx = Math.abs(bx - x), dz = Math.abs(bz - z);
                        if (status == 3 ? (dx * dx + dz * dz >= 169) : (dx + dz > 2)) continue;
                        for (int by = by0; by <= by1; by++) {
                            var s = section.getBlockState(bx & 15, by & 15, bz & 15);
                            int dy = Math.max(0, Math.max(low - by, by - high));
                            if (status == 3 && s.getFluidState().is(Fluids.LAVA) && dx * dx + dz * dz + dy * dy < 169
                                    || s.getLightEmission() - dx - dy - dz > 4) return true;
                        }
                    }
            }
        }
        return false;
    }

    static BlockState icicleState(int index, int length) {
        int remaining = length - index;
        SpeleothemThickness thickness = remaining == 1 ? SpeleothemThickness.TIP : remaining == 2 ? SpeleothemThickness.FRUSTUM
                : index == 0 ? SpeleothemThickness.BASE : SpeleothemThickness.MIDDLE;
        return Blocks.ICICLE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION, Direction.DOWN)
                .setValue(SpeleothemBlock.THICKNESS, thickness).setValue(SpeleothemBlock.WATERLOGGED, false)
                .setValue(BlockStateProperties.ATTACHED, index == 0);
    }

    void icicle(int x, int roof, int z, int root, int length) {
        int bottom = roof - root - length;
        if (length < 1 || !clearAir(x, bottom, roof - 1, z)) return;
        var ceiling = get(x, roof, z);
        if (!rock(ceiling) || !ceiling.isFaceSturdy(level, p, Direction.DOWN) || heated(x, bottom, roof - root - 1, z)) return;
        for (int y = bottom; y < roof - root; y++) {
            if (level.getBrightness(LightLayer.BLOCK, p.set(x, y, z)) > 4
                    || get(x, y - 1, z).is(BlockTags.MELTS_ICICLE_ABOVE) || get(x, y - 2, z).is(BlockTags.MELTS_ICICLE_ABOVE)) return;
        }
        for (int i = 1; i <= root; i++) set(x, roof - i, z, Blocks.PACKED_ICE.defaultBlockState());
        for (int i = 0; i < length; i++) set(x, roof - root - i - 1, z, icicleState(i, length));
    }

    static BlockState bridge() { return Blocks.BRITTLE_ICE.defaultBlockState().setValue(CrackingIceBlock.AGE, 0); }

    /** Plan floor cuts before removing any rock: an adjacent column of the same fissure is still a solid side wall
     * during inspection. A chunk border reads the original material, or an already cut continuation on the same line. */
    private record Cut(int x, int y, int z, int bottom, int landing, boolean bridge) { }

    void galleries(int[] surfaces, CaveHallDensity.Model halls, CaveVoids.Snap original) {
        var deepHalls = halls == null ? List.<CaveHalls.Hall>of() : CaveGardenDecor.here(halls, x0, z0, CaveHalls.Kind.DEEP_ICE);
        List<CaveHalls.Hall> allIceHalls = halls == null ? List.of() : nearbyIceHalls(halls);
        List<Cut> cuts = new ArrayList<>();
        for (int i = 0; i < mayAir.length; i++) mayAir[i] = CaveDecor.mayAir(chunk.getSection(i));
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int x = x0 + dx, z = z0 + dz;
            int top = Math.min(minY + chunk.getHeight() - 3, surfaces[dz * 16 + dx] - CaveDecor.SURFACE_KEEP - 1);
            double fault = fracture(x, z);
            boolean pocket = pocket(x, z);
            for (int y = minY + CaveDecor.DEEP_LAVA + 2; y <= top; y++) {
                int sectionIndex = chunk.getSectionIndex(y);
                if (!icySection(sectionIndex) || !mayAir[sectionIndex]) { y |= 15; continue; }
                if (!CaveDecor.isIce(kind(x, y, z))) continue;
                var section = chunk.getSection(sectionIndex);
                var s = section.getBlockState(dx, y & 15, dz);
                if (s.is(Blocks.GLOW_LICHEN) && decorAllowed(x, y, z) && inHall(deepHalls, x, y, z) && !artificialNear(level, x, y, z, p)
                        && !CaveWater.nearPiece(boxes, x, y, y, z)) {
                    set(x, y, z, Blocks.CAVE_AIR.defaultBlockState());
                    continue;
                }
                if (!s.isAir()) continue;
                if (pocket || fault < 1.35) {
                    int floor = y - 1;
                    if (rock(get(x, floor, z)) && !inIcePassage(allIceHalls, x, floor, z))
                        floorCut(cuts, x, floor, z, pocket, fault, original);
                }
                if (CaveDecor.unit(seed ^ 0x1C1CL, x, y, z) < 0.035 && rock(get(x, y + 1, z))) {
                    int n = 1 + (int) (CaveDecor.unit(seed ^ 781L, x, y, z) * 5);
                    if (get(x, y - n, z).isAir()) icicle(x, y + 1, z, 0, n);
                }
                double u = CaveDecor.unit(seed ^ 0xC2A57L, x, y, z);
                if (u < 0.0028) {
                    boolean cathedral = inHall(deepHalls, x, y, z);
                    if (cathedral || u < (kind(x, y, z) == CaveDecor.ICE ? 0.0008 : 0.00025))
                        crystal(x, y, z, cathedral);
                }
                if (CaveDecor.unit(seed ^ 0x517L, x, y, z) < 0.011) wallSlit(x, y, z, original);
            }
        }
        for (Cut c : cuts) finishCut(c);
    }

    /** Covers the full cathedral nave, side alcoves and pillar roots so zero glow_lichen survives inside DEEP_ICE. */
    private static boolean inHall(List<CaveHalls.Hall> halls, int x, int y, int z) {
        for (var h : halls) if (h.outline(x, z) < 1.18 && y >= h.floor0 - 12 && y <= h.top + 6) return true;
        return false;
    }

    private List<CaveHalls.Hall> nearbyIceHalls(CaveHallDensity.Model model) {
        int i0 = Math.floorDiv(x0 - (int) CaveHalls.STRUCTURE_REACH, CaveHalls.CELL);
        int i1 = Math.floorDiv(x0 + 15 + (int) CaveHalls.STRUCTURE_REACH, CaveHalls.CELL);
        int j0 = Math.floorDiv(z0 - (int) CaveHalls.STRUCTURE_REACH, CaveHalls.CELL);
        int j1 = Math.floorDiv(z0 + 15 + (int) CaveHalls.STRUCTURE_REACH, CaveHalls.CELL);
        List<CaveHalls.Hall> out = null;
        for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
            var h = model.hall(i, j);
            if (h == null || (h.kind != CaveHalls.Kind.ICE && h.kind != CaveHalls.Kind.DEEP_ICE)) continue;
            if (h.reaches(x0 + 8, z0 + 8) || h.reaches(x0, z0) || h.reaches(x0 + 15, z0 + 15)
                    || h.reaches(x0 + 15, z0) || h.reaches(x0, z0 + 15)) {
                if (out == null) out = new ArrayList<>(2);
                out.add(h);
            }
        }
        return out == null ? List.of() : out;
    }

    private static boolean inIcePassage(List<CaveHalls.Hall> halls, int x, int y, int z) {
        for (var h : halls) if (h.inIcePassage(x, y, z)) return true;
        return false;
    }

    private double fracture(int x, int z) {
        double n = CaveDecor.noise(seed, 101, x, z, 38);
        if (Math.abs(n) > 0.16) return 2;
        double dx = CaveDecor.noise(seed, 101, x + 1, z, 38) - n;
        double dz = CaveDecor.noise(seed, 101, x, z + 1, 38) - n;
        return Math.abs(n) / Math.max(0.001, Math.hypot(dx, dz));
    }
    private boolean pocket(int x, int z) {
        int i = Math.floorDiv(x, 12), j = Math.floorDiv(z, 12);
        double cx = i * 12 + 3.5 + 5 * CaveDecor.unit(seed ^ 93, i, 0, j);
        double cz = j * 12 + 3.5 + 5 * CaveDecor.unit(seed ^ 94, i, 0, j);
        double r = 1.5 + 2 * CaveDecor.unit(seed ^ 95, i, 0, j);
        return Math.hypot(x + 0.5 - cx, z + 0.5 - cz) < r;
    }
    private boolean supportsFeature(int x, int y, int z) {
        if (get(x, y - 1, z).is(Blocks.ICICLE) || get(x, y + 1, z).is(Blocks.SNOW)) return true;
        for (Direction d : Direction.values()) {
            var adjacent = get(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ());
            if (adjacent.is(Blocks.ICE_CRYSTAL) && adjacent.getValue(BlockStateProperties.FACING) == d) return true;
        }
        return false;
    }

    private boolean wetSide(int x, int y, int z) {
        for (var d : Direction.Plane.HORIZONTAL)
            if (!get(x + d.getStepX(), y, z + d.getStepZ()).getFluidState().isEmpty()) return true;
        return false;
    }

    /** An ore-bearing seam has the same extent as its host rock. Existing ore remains exposed in the cut. */
    private static boolean faultRock(BlockState state) { return rock(state) || state.is(BlockTags.ORES); }

    static boolean faultSide(WorldGenLevel level, BlockPos pos, BlockState side, boolean openRim) {
        if (side.isAir()) return openRim;
        return side.getFluidState().isEmpty() && !artificial(side)
                && !(side.getBlock() instanceof net.minecraft.world.level.block.FallingBlock)
                && side.isCollisionShapeFullBlock(level, pos);
    }

    private void floorCut(List<Cut> cuts, int x, int floor, int z, boolean pocket, double fault, CaveVoids.Snap original) {
        if (!get(x, floor + 1, z).isAir() || !safe(x, floor, z) || heated(x, floor, floor, z)) return;
        // Guard against stacked cuts in the same column undermining an earlier lower bridge.
        for (Cut prev : cuts) if (prev.x == x && prev.z == z && Math.abs(prev.y - floor) <= 10) return;
        // Natural V-shaped glacial crevasse: 2-3 blocks wide at the rim tapering to 1 block at depth 3..6
        // (no 1-block-wide 12-block-deep vertical barcode drill prongs!).
        int depth;
        if (fault >= 0.80 && fault < 1.35) {
            depth = 1 + (CaveDecor.unit(seed ^ 105L, x, floor, z) < 0.45 ? 1 : 0);
        } else {
            double vTaper = fault < 0.80 ? 1.0 - 0.55 * (fault / 0.80) : 1.0;
            depth = Math.max(3, (int) Math.round((3.2 + 3.6 * Math.clamp(0.5 + CaveDecor.noise(seed, 104, x, z, 18), 0, 1)) * vTaper));
        }
        int scan = pocket ? Math.max(depth, 7) : depth;
        int y = floor;
        for (; y >= floor - scan; y--) {
            var cur = get(x, y, z);
            // Never cut through an ore block mid-shaft (would leave a floating ore cube).
            if (cur.is(BlockTags.ORES)) return;
            if (!rock(cur)) break;
            // A neighbour may already have filled this original void with lake ice.
            if (original != null && original.open(x, y, z)) return;
            if (!safe(x, y, z) || wetSide(x, y, z)) return;
        }
        int thickness = floor - y;
        if (pocket && thickness >= 1 && thickness <= 7 && get(x, y, z).isAir()) {
            int landing = y;
            while (landing > minY + CaveDecor.DEEP_LAVA && get(x, landing, z).isAir()) landing--;
            if (y - landing >= 4 && rock(get(x, landing, z)) && safe(x, landing, z)
                    && !CaveWater.nearPiece(boxes, x, landing, floor, z))
                cuts.add(new Cut(x, floor, z, y + 1, landing, true));
        } else if (fault < 1.35 && thickness > depth && !CaveWater.nearPiece(boxes, x, floor - depth, floor, z)) {
            for (int by = floor - depth + 1; by <= floor; by++) for (var d : Direction.Plane.HORIZONTAL) {
                int nx = x + d.getStepX(), nz = z + d.getStepZ();
                var side = get(nx, by, nz);
                if (!rock(side) && !faultSide(level, p.set(nx, by, nz), side,
                        by == floor || side.isAir() && !inside(nx, nz) && fracture(nx, nz) < 1.35)) return;
            }
            cuts.add(new Cut(x, floor, z, floor - depth + 1, Integer.MIN_VALUE,
                    fault < 0.85 && CaveDecor.noise(seed, 106, x + floor * 0.3, z, 6) > 0.08));
        }
    }

    private void finishCut(Cut c) {
        for (int y = c.bottom; y <= c.y; y++) if (!rock(get(c.x, y, c.z)) || supportsFeature(c.x, y, c.z)) return;
        // Ensure any brittle_ice bridge is anchored on at least two sides (never an isolated floating tile).
        if (c.bridge) {
            int anchored = 0;
            for (var d : Direction.Plane.HORIZONTAL)
                if (!get(c.x + d.getStepX(), c.y, c.z + d.getStepZ()).isAir()) anchored++;
            if (anchored < 2) return;
        }
        if (c.landing != Integer.MIN_VALUE && c.y - c.landing >= 8) {
            int layers = 1 + (CaveDecor.unit(seed ^ 971, c.x, c.y, c.z) < 0.5 ? 1 : 0);
            if (!clearAir(c.x, c.landing + 1, c.landing + layers + 1, c.z)) return;
            set(c.x, c.landing + 1, c.z, Blocks.SNOW_BLOCK.defaultBlockState());
            for (int i = 1; i <= layers; i++) set(c.x, c.landing + 1 + i, c.z, Blocks.POWDER_SNOW.defaultBlockState());
        }
        for (int y = c.bottom; y <= c.y; y++) {
            set(c.x, y, c.z, y == c.y && c.bridge ? bridge() : Blocks.CAVE_AIR.defaultBlockState());
        }
        // Line the exposed walls of floor fissures with packed_ice / blue_ice so they look like natural glacial crevasses
        // instead of bare stone rectangular prongs.
        if (c.landing == Integer.MIN_VALUE) {
            for (int y = c.bottom; y <= c.y; y++) {
                double frac = (double) (c.y - y) / Math.max(1, c.y - c.bottom);
                for (var d : Direction.Plane.HORIZONTAL) {
                    int wx = c.x + d.getStepX(), wz = c.z + d.getStepZ();
                    if (!inside(wx, wz)) continue;
                    var ws = get(wx, y, wz);
                    if (ws.is(BlockTags.BASE_STONE_OVERWORLD) && safe(wx, y, wz) && !CaveWater.nearPiece(boxes, wx, y, y, wz)) {
                        set(wx, y, wz, (frac > 0.55 && CaveDecor.unit(seed ^ 443L, wx, y, wz) < 0.45
                                ? Blocks.BLUE_ICE : Blocks.PACKED_ICE).defaultBlockState());
                    }
                }
            }
        }
    }

    /** Symmetric ice-clad through-slits between nearby galleries, plus recessed glacial clefts in thick cave walls. */
    private void wallSlit(int x, int y, int z, CaveVoids.Snap original) {
        int height = 3 + (int) (6 * CaveDecor.unit(seed ^ 137, x, y, z));
        for (var d : Direction.Plane.HORIZONTAL) {
            int dx = d.getStepX(), dz = d.getStepZ(), depth = 1;
            while (depth <= 4 && rock(get(x + dx * depth, y, z + dz * depth))) depth++;
            if (depth >= 2 && depth <= 4 && get(x + dx * depth, y, z + dz * depth).isAir()) {
                boolean clear = true;
                for (int h = 0; h < height && clear; h++) {
                    if (!get(x, y + h, z).isAir() || !get(x + dx * depth, y + h, z + dz * depth).isAir()) { clear = false; break; }
                    for (int i = 1; i < depth; i++) {
                        int bx = x + dx * i, bz = z + dz * i;
                        if (!inside(bx, bz) || !rock(get(bx, y + h, bz)) || original != null && original.open(bx, y + h, bz)
                                || !safe(bx, y + h, bz) || wetSide(bx, y + h, bz) || supportsFeature(bx, y + h, bz)
                                || !get(bx, y + h + 1, bz).getFluidState().isEmpty() || !get(bx, y + h - 1, bz).getFluidState().isEmpty()
                                || CaveWater.nearPiece(boxes, bx, y, y + height, bz)) { clear = false; break; }
                    }
                }
                if (!clear) continue;
                for (int i = 1; i < depth; i++) for (int h = 0; h < height; h++) {
                    int bx = x + dx * i, by = y + h, bz = z + dz * i;
                    set(bx, by, bz, Blocks.CAVE_AIR.defaultBlockState());
                    BlockState cheek = (h < height / 2 ? Blocks.BLUE_ICE : Blocks.PACKED_ICE).defaultBlockState();
                    // Clad BOTH cheeks symmetrically.
                    for (int sign = -1; sign <= 1; sign += 2) {
                        int ex = bx + sign * dz, ez = bz + sign * dx;
                        if (inside(ex, ez) && rock(get(ex, by, ez)) && safe(ex, by, ez) && !CaveWater.nearPiece(boxes, ex, by, by, ez))
                            set(ex, by, ez, cheek);
                    }
                }
                return;
            }
            // Thick ice-cave wall: occasionally carve a 1-block-deep recessed vertical frost cleft for natural relief.
            if (depth > 4 && CaveDecor.unit(seed ^ 191L, x, y, z) < 0.16) {
                int bx = x + dx, bz = z + dz;
                if (!inside(bx, bz)) continue;
                boolean clear = true;
                for (int h = 0; h < height && clear; h++) {
                    if (!get(x, y + h, z).isAir() || !rock(get(bx, y + h, bz))
                            || original != null && original.open(bx, y + h, bz)
                            || !safe(bx, y + h, bz) || wetSide(bx, y + h, bz) || supportsFeature(bx, y + h, bz)
                            || !rock(get(bx + dx, y + h, bz + dz))
                            || !get(bx, y + h + 1, bz).getFluidState().isEmpty() || !get(bx, y + h - 1, bz).getFluidState().isEmpty()
                            || CaveWater.nearPiece(boxes, bx, y, y + height, bz)) clear = false;
                }
                if (!clear) continue;
                for (int h = 0; h < height; h++) {
                    int by = y + h;
                    set(bx, by, bz, Blocks.CAVE_AIR.defaultBlockState());
                    int backX = bx + dx, backZ = bz + dz;
                    if (inside(backX, backZ) && rock(get(backX, by, backZ)) && safe(backX, by, backZ))
                        set(backX, by, backZ, (h < height / 2 ? Blocks.BLUE_ICE : Blocks.PACKED_ICE).defaultBlockState());
                }
                return;
            }
        }
    }

    void crystal(int x, int y, int z, boolean cathedral) {
        if (!safe(x, y, z) || CaveWater.nearPiece(boxes, x, y, y, z) || !get(x, y, z).isAir()
                || level.getBrightness(LightLayer.BLOCK, p.set(x, y, z)) > 4) return;
        if (cathedral && kind(x, y, z) != CaveDecor.ICE) return;
        Direction[] faces = Direction.values();
        int start = (int) (CaveDecor.unit(seed ^ 87, x, y, z) * faces.length);
        for (int i = 0; i < faces.length; i++) {
            Direction face = faces[(start + i) % faces.length];
            int bx = x - face.getStepX(), by = y - face.getStepY(), bz = z - face.getStepZ();
            if (!inside(bx, bz) || !safe(bx, by, bz) || CaveWater.nearPiece(boxes, bx, by, by, bz)) continue;
            BlockState support = get(bx, by, bz);
            if (!rock(support) || !support.isFaceSturdy(level, p, face)) continue;
            if (cathedral) {
                floe(new BlockPos(x, y, z), face);
                return;
            }
            set(bx, by, bz, (i % 2 == 0 ? Blocks.BLUE_ICE : Blocks.PACKED_ICE).defaultBlockState());
            set(x, y, z, Blocks.ICE_CRYSTAL.defaultBlockState().setValue(BlockStateProperties.FACING, face)
                    .setValue(BlockStateProperties.WATERLOGGED, false));
            return;
        }
    }

    /** Three varied glowing ice floe morphologies in DEEP_ICE cathedrals (tapered rib, broad stepped hummock,
     * cantilevered fin/chandelier). Validates full in-chunk clearance before writing a single block. */
    private void floe(BlockPos root, Direction normal) {
        int x = root.getX(), y = root.getY(), z = root.getZ();
        int variant = (int) (3 * CaveDecor.unit(seed ^ 318L, x, y, z));
        int height = 2 + (int) (3 * CaveDecor.unit(seed ^ 316L, x, y, z));
        Direction[] faces = Direction.values();
        int first = (int) (faces.length * CaveDecor.unit(seed ^ 317L, x, y, z));
        Direction side = faces[first];
        for (int i = 1; side.getAxis() == normal.getAxis(); i++) side = faces[(first + i) % faces.length];
        Direction cross = faces[0];
        for (Direction d : faces) if (d.getAxis() != normal.getAxis() && d.getAxis() != side.getAxis()) { cross = d; break; }
        BlockPos wing = root.relative(side), heel = root.relative(side.getOpposite());
        List<BlockPos> shape = new ArrayList<>(height + 5);
        List<BlockPos> crystalPos = new ArrayList<>(4);
        List<Direction> crystalFace = new ArrayList<>(4);
        if (variant == 1) {
            // Broad stepped ice hummock / multi-facet crystal cluster.
            BlockPos side2 = root.relative(cross);
            shape.add(root); shape.add(root.relative(normal)); shape.add(wing); shape.add(side2);
            shape.add(wing.relative(normal));
            if (height >= 3) shape.add(root.relative(normal, 2));
            BlockPos top = root.relative(normal, height >= 3 ? 3 : 2);
            crystalPos.add(top); crystalFace.add(normal);
            crystalPos.add(wing.relative(side)); crystalFace.add(side);
            crystalPos.add(side2.relative(cross)); crystalFace.add(cross);
            crystalPos.add(wing.relative(normal, 2)); crystalFace.add(normal);
        } else if (variant == 2) {
            // Leaning cantilevered ice fin / hanging glacial chandelier.
            shape.add(root); shape.add(root.relative(normal));
            BlockPos elbow = root.relative(normal).relative(side);
            BlockPos outer = elbow.relative(normal);
            shape.add(elbow); shape.add(outer); shape.add(heel);
            if (height >= 3) shape.add(outer.relative(side));
            BlockPos far = height >= 3 ? outer.relative(side) : outer;
            crystalPos.add(far.relative(normal)); crystalFace.add(normal);
            crystalPos.add(far.relative(side)); crystalFace.add(side);
            crystalPos.add(heel.relative(normal)); crystalFace.add(normal);
        } else {
            // Classic anchored tapered rib.
            for (int i = 0; i < height; i++) shape.add(root.relative(normal, i));
            shape.add(wing); shape.add(heel);
            if (height > 2) shape.add(wing.relative(normal));
            crystalPos.add(root.relative(normal, height)); crystalFace.add(normal);
            crystalPos.add(wing.relative(side)); crystalFace.add(side);
            if (height > 2) { crystalPos.add(heel.relative(normal)); crystalFace.add(normal); }
        }
        for (var pos : shape) if (!floeAir(pos)) return;
        for (int i = 0; i < crystalPos.size(); i++) {
            var cp = crystalPos.get(i);
            if (!floeAir(cp) || (i == 0 && !floeAir(cp.relative(crystalFace.get(i))))) return;
        }
        for (var pos : shape) {
            var block = pos.equals(root) || pos.equals(wing) ? Blocks.BLUE_ICE : Blocks.PACKED_ICE;
            set(pos.getX(), pos.getY(), pos.getZ(), block.defaultBlockState());
        }
        for (int i = 0; i < crystalPos.size(); i++) setCrystal(crystalPos.get(i), crystalFace.get(i));
    }

    private boolean floeAir(BlockPos pos) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        return safe(x, y, z) && kind(x, y, z) == CaveDecor.ICE && !CaveWater.nearPiece(boxes, x, y, y, z)
                && get(x, y, z).isAir();
    }

    private void setCrystal(BlockPos pos, Direction face) {
        var support = pos.relative(face.getOpposite());
        if (level.getBlockState(support).isFaceSturdy(level, support, face))
            set(pos.getX(), pos.getY(), pos.getZ(), Blocks.ICE_CRYSTAL.defaultBlockState()
                    .setValue(BlockStateProperties.FACING, face).setValue(BlockStateProperties.WATERLOGGED, false));
    }
}

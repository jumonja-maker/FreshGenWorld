package dev.freshgenerator.tree;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.Landforms;
import dev.freshgenerator.core.tree.TreeEcotype;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import dev.freshgenerator.landform.LandformDensity;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/**
 * Real-cause bidirectional underground & cave root ecosystem for NatureWInTree's.
 *
 * <p>Two-phase safe architecture:
 * <ul>
 *   <li><b>Phase 1 (Solid Mantle Conduits):</b> writes strictly full, waterproof soil blocks
 *       ({@link Blocks#ROOTED_DIRT} / {@link Blocks#MUDDY_MANGROVE_ROOTS}) inside natural earth and
 *       fractured karst/thin cave roofs. Never punctures cave ceilings when a tree is felled by
 *       {@link TreeFeller}, never confuses {@link LocalTreeBuffer}'s foreign-wood shyness, and
 *       never leaks rivers or aquifers into caves.</li>
 *   <li><b>Phase 2 (Cave-Air Emergence):</b> executes ONLY when a real shallow cave, karst portal,
 *       lava tube, doline rim, or sea grotto lies within the tree species' biological rooting depth.
 *       Grows unique, species-accurate 3D {@code <family>_root} structures anchored into the cave
 *       ceiling ({@code UP=true}) or draped down cliff/doline walls, plus delicate {@code HANGING_ROOTS}
 *       tips and localized moss condensation over underground water.</li>
 * </ul>
 * Under treeless meadows, steppes, deserts, permafrost, deep rock, or solid craton granite with no
 * shallow void, zero cave roots are ever created.
 */
public final class UndergroundRootSolver {
    private UndergroundRootSolver() { }

    public enum Morphotype {
        HEART_TAPROOT,
        SHALLOW_PLATE,
        SLOPE_TENSION_ANCHOR,
        PHREATOPHYTE_SEEKER,
        SINKHOLE_WALL_DRAPE
    }

    private static final int WRITE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final int MAX_HORIZ = 8;
    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final int[][] PROBE_OFFSETS = {
            {0, 0}, {2, 0}, {-2, 0}, {0, 2}, {0, -2},
            {4, 0}, {-4, 0}, {0, 4}, {0, -4}, {2, 2}, {-2, 2}, {2, -2}, {-2, -2}
    };

    /** Entry point called after a worldgen or mature live tree succeeds. */
    public static void grow(WorldGenLevel level, ChunkGenerator generator, BlockPos origin, TreeSpecies species,
                            TreeSiteForces site, TreeVoxelGraph tree, long seed, LocalTreeBuffer.Protection protect) {
        if (tree.size() < 7) return;
        TreeEcotype ecotype = site.ecotype(species);
        if (ecotype == TreeEcotype.UNDERSTORY) return;

        int maxWoodY = 0;
        for (int i = 0; i < tree.size(); i++) {
            if (tree.kind(i) != TreeVoxelGraph.Kind.ROOT) maxWoodY = Math.max(maxWoodY, tree.y(i));
        }
        if (maxWoodY < 5) return;

        double karstW = 0.0;
        double cratonW = 0.45;
        var server = level.getLevel();
        if (generator instanceof NoiseBasedChunkGenerator noise) {
            var state = server.getChunkSource().randomState();
            var settings = noise.generatorSettings().value();
            var landforms = LandformDensity.world(state, settings);
            if (landforms != null) {
                karstW = Math.clamp((landforms.karst(origin.getX(), origin.getZ()) - Landforms.KARST) / 0.45, 0.0, 1.0);
            }
            cratonW = FreshWorld.models(level.getSeed()).craton().weight(origin.getX(), origin.getZ());
        }

        // Check whether the tree perches near a sheer doline/sinkhole/cliff rim (drop >= 4 within 2..4 blocks).
        Direction rimDir = detectRimDirection(level, origin);
        Morphotype morph = classify(species, ecotype, site, rimDir != null);

        // Compute biological max rooting depth & rock fracture tolerance from species, stature, karst, and craton.
        double stature = Math.clamp((maxWoodY - 5.0) / 24.0, 0.0, 1.0);
        int maxDepth = maxRootDepth(morph, species, stature, karstW, cratonW);
        int rockBudget = rockFractureBudget(morph, karstW, cratonW, stature);

        // Phase 1A: Always lay subtle, species-true underground soil root conduits (visible when digging/excavating).
        growSoilMantle(level, origin, morph, site, maxWoodY, seed, protect);

        // Phase 2A: Sinkhole / doline / cliff wall drape along exposed natural rock wall.
        if (morph == Morphotype.SINKHOLE_WALL_DRAPE && rimDir != null) {
            growWallDrape(level, origin, rimDir, species, maxWoodY, seed, protect);
        }

        // Fast O(1)-style CaveVoids pre-filter: skip deep cave tracing for ~94% of trees standing over solid rock.
        if (maxDepth < 4) return;
        BlockPos[] targets = findShallowCaveTargets(level, origin, maxDepth, seed);
        if (targets == null) return;

        // Phase 1B + Phase 2B: Trace downward conduits through soil & fractured roof into real cave air.
        traceIntoCave(level, origin, targets, morph, species, site, maxWoodY, maxDepth, rockBudget, karstW, seed, protect);
    }

    /** Deterministic biological morphotype selection (public for unit-test contracts). */
    public static Morphotype classify(TreeSpecies species, TreeEcotype ecotype, TreeSiteForces site, boolean nearRim) {
        if (nearRim) return Morphotype.SINKHOLE_WALL_DRAPE;
        if (species == TreeSpecies.SPRUCE || species == TreeSpecies.BIRCH || species == TreeSpecies.AZALEA
                || ecotype == TreeEcotype.WETLAND || ecotype == TreeEcotype.BOG_DWARF
                || ecotype == TreeEcotype.KRUMMHOLZ) {
            return site.slope() >= 0.42 ? Morphotype.SLOPE_TENSION_ANCHOR : Morphotype.SHALLOW_PLATE;
        }
        if (species == TreeSpecies.POPLAR || species == TreeSpecies.MANGROVE
                || ecotype == TreeEcotype.GALLERY
                || (species == TreeSpecies.JUNGLE && ecotype == TreeEcotype.EMERGENT)) {
            return Morphotype.PHREATOPHYTE_SEEKER;
        }
        if (site.slope() >= 0.35) return Morphotype.SLOPE_TENSION_ANCHOR;
        return Morphotype.HEART_TAPROOT;
    }

    public static int maxRootDepth(Morphotype morph, TreeSpecies species, double stature, double karstW, double cratonW) {
        double raw = switch (morph) {
            case SHALLOW_PLATE -> 3.0 + 2.0 * stature;
            case SLOPE_TENSION_ANCHOR -> (species == TreeSpecies.SPRUCE || species == TreeSpecies.BIRCH ? 5.0 : 10.5)
                    + 4.5 * stature + 3.0 * karstW;
            case SINKHOLE_WALL_DRAPE -> 8.0 + 4.5 * stature + 3.5 * karstW;
            case HEART_TAPROOT -> 10.0 + 7.5 * stature + 4.0 * karstW - 2.5 * cratonW;
            case PHREATOPHYTE_SEEKER -> 12.5 + 7.5 * stature + 3.5 * karstW - 2.0 * cratonW;
        };
        int cap = morph == Morphotype.SHALLOW_PLATE ? 5 : 22;
        return Math.clamp((int) Math.round(raw), 3, cap);
    }

    private static int rockFractureBudget(Morphotype morph, double karstW, double cratonW, double stature) {
        if (morph == Morphotype.SHALLOW_PLATE) return 2;
        double base = morph == Morphotype.PHREATOPHYTE_SEEKER ? 9.5 : 7.5;
        double val = base + 5.5 * karstW + 4.5 * stature - 3.0 * cratonW;
        return Math.clamp((int) Math.round(val), 2, 17);
    }

    /** Detects a genuine cliff / doline / sinkhole rim drop (>= 4 blocks deep within 2..4 horizontal blocks). */
    private static Direction detectRimDirection(WorldGenLevel level, BlockPos origin) {
        int baseY = origin.getY() - 1;
        Direction best = null;
        int bestDrop = 3;
        var p = new BlockPos.MutableBlockPos();
        for (Direction d : HORIZONTAL) {
            for (int dist = 2; dist <= 4; dist++) {
                int sx = origin.getX() + d.getStepX() * dist;
                int sz = origin.getZ() + d.getStepZ() * dist;
                if (!DynamicTreeWorldgen.canReadTerrain(level, sx >> 4, sz >> 4)) break;
                // Must be open sky/void at baseY and open downward at least 4 blocks.
                if (!level.getBlockState(p.set(sx, baseY, sz)).isAir()) continue;
                int drop = 0;
                for (int dy = 1; dy <= 7; dy++) {
                    if (baseY - dy <= level.getMinY() + 4) break;
                    if (level.getBlockState(p.set(sx, baseY - dy, sz)).isAir()) drop++;
                    else break;
                }
                if (drop > bestDrop) {
                    // Confirm there is a solid natural cliff wall one step closer to the tree.
                    int wx = origin.getX() + d.getStepX() * (dist - 1);
                    int wz = origin.getZ() + d.getStepZ() * (dist - 1);
                    BlockState wall = level.getBlockState(p.set(wx, baseY - 2, wz));
                    if (isNaturalSoil(wall) || isFracturedRoofRock(wall)) {
                        bestDrop = drop;
                        best = d;
                    }
                }
            }
        }
        return best;
    }

    /** Ultra-fast section-palette pre-filter returning up to 3 real shallow cave ceiling targets
     * (both noise caves {@code air} and carver caves {@code cave_air}) under this tree, or null. */
    private static BlockPos[] findShallowCaveTargets(WorldGenLevel level, BlockPos origin, int maxDepth, long seed) {
        int ox = origin.getX(), oy = origin.getY() - 1, oz = origin.getZ();
        int minY = Math.max(level.getMinY() + 6, oy - maxDepth);
        int baseCx = ox >> 4, baseCz = oz >> 4;
        ChunkAccess baseChunk = level.getChunk(baseCx, baseCz, ChunkStatus.EMPTY, false);
        if (baseChunk == null) return null;
        int minSectionY = baseChunk.getMinY();
        BlockPos[] found = null;
        int count = 0;
        int startIdx = (int) (PROBE_OFFSETS.length * unit(seed, 0x4A11L));

        for (int k = 0; k < PROBE_OFFSETS.length && count < 3; k++) {
            int[] off = PROBE_OFFSETS[(startIdx + k) % PROBE_OFFSETS.length];
            int x = ox + off[0], z = oz + off[1];
            int cx = x >> 4, cz = z >> 4;
            ChunkAccess chunk = (cx == baseCx && cz == baseCz) ? baseChunk
                    : (DynamicTreeWorldgen.canReadTerrain(level, cx, cz) ? level.getChunk(cx, cz, ChunkStatus.EMPTY, false) : null);
            if (chunk == null) continue;
            LevelChunkSection[] sections = chunk.getSections();
            int lx = x & 15, lz = z & 15;
            int d = 4;
            while (d <= maxDepth) {
                int y = oy - d;
                if (y < minY) break;
                int si = (y - minSectionY) >> 4;
                if (si < 0 || si >= sections.length) break;
                LevelChunkSection sec = sections[si];
                if (!sec.maybeHas(BlockState::isAir)) {
                    // Jump cleanly past the entire solid 16-block section in O(1).
                    int secBottom = minSectionY + (si << 4);
                    d = Math.max(d + 1, oy - secBottom + 1);
                    continue;
                }
                BlockState here = sec.getBlockState(lx, y & 15, lz);
                if (here.isAir()) {
                    int ry = y + 1;
                    int rsi = (ry - minSectionY) >> 4;
                    BlockState roof = (rsi >= 0 && rsi < sections.length)
                            ? sections[rsi].getBlockState(lx, ry & 15, lz)
                            : Blocks.AIR.defaultBlockState();
                    if (!roof.isAir() && (isNaturalSoil(roof) || isFracturedRoofRock(roof))) {
                        if (found == null) found = new BlockPos[3];
                        found[count++] = new BlockPos(x, ry, z);
                        break;
                    }
                }
                d++;
            }
        }
        return found;
    }

    /** Phase 1A: Underground soil root network beneath the turf (strictly waterproof ROOTED_DIRT / MUDDY_MANGROVE_ROOTS). */
    static void growSoilMantle(WorldGenLevel level, BlockPos origin, Morphotype morph,
                                       TreeSiteForces site, int maxWoodY, long seed,
                                       LocalTreeBuffer.Protection protect) {
        var p = new BlockPos.MutableBlockPos();
        int ox = origin.getX(), oy = origin.getY() - 1, oz = origin.getZ();

        // Direct vertical collar root plug right under rooty_soil (y = oy-1 .. oy-2/3).
        int plugDepth = morph == Morphotype.SHALLOW_PLATE ? 1 : (maxWoodY >= 18 ? 3 : 2);
        for (int dy = 1; dy <= plugDepth; dy++) {
            p.set(ox, oy - dy, oz);
            if (!replaceSoil(level, p, protect)) {
                if (dy == 1) return;
                break;
            }
        }

        int rays = switch (morph) {
            case SHALLOW_PLATE -> 4 + (int) (3 * unit(seed, 0x101L));
            case SLOPE_TENSION_ANCHOR -> 3 + (int) (2 * unit(seed, 0x102L));
            case PHREATOPHYTE_SEEKER -> 3 + (int) (2 * unit(seed, 0x103L));
            default -> 3 + (int) (2 * unit(seed, 0x104L));
        };

        double baseAngle;
        if (morph == Morphotype.SLOPE_TENSION_ANCHOR && site.slope() > 0.05) {
            // Primary tension anchors pull UPHILL (-downX, -downZ) to resist gravitational toppling (Stokes 2009).
            baseAngle = Math.atan2(-site.downZ(), -site.downX());
        } else if (morph == Morphotype.PHREATOPHYTE_SEEKER
                && (site.site().toWaterX() != 0 || site.site().toWaterZ() != 0)) {
            baseAngle = Math.atan2(site.site().toWaterZ(), site.site().toWaterX());
        } else {
            baseAngle = 2.0 * Math.PI * unit(seed, 0x109L);
        }

        for (int i = 0; i < rays; i++) {
            double a;
            if (morph == Morphotype.SLOPE_TENSION_ANCHOR && i < Math.max(2, rays - 1)) {
                // Cluster primary tension strands in the uphill semicircle.
                a = baseAngle + (i - 0.5 * (rays - 2)) * 0.68 + 0.28 * (unit(seed, 0x200L + i) - 0.5);
            } else {
                a = baseAngle + i * (2.0 * Math.PI / rays) + 0.45 * (unit(seed, 0x200L + i) - 0.5);
            }
            double dx = Math.cos(a), dz = Math.sin(a);
            int len = switch (morph) {
                case SHALLOW_PLATE -> 2 + (int) Math.round(3.0 * unit(seed, 0x300L + i) + Math.min(2.0, maxWoodY * 0.08));
                case SLOPE_TENSION_ANCHOR -> (i < Math.max(2, rays - 1) ? 4 : 2) + (int) Math.round(3.0 * unit(seed, 0x300L + i));
                default -> 2 + (int) Math.round(2.5 * unit(seed, 0x300L + i) + Math.min(2.0, maxWoodY * 0.06));
            };
            len = Math.min(len, MAX_HORIZ - 1);

            p.set(ox, oy - 1, oz);
            for (int step = 1; step <= len; step++) {
                int x = ox + (int) Math.round(dx * step);
                int z = oz + (int) Math.round(dz * step);
                // Follow slope gently upward when pulling uphill; otherwise descend 1-2 blocks below turf.
                double slopeFollow = site.slope() * (-site.downX() * (x - ox) - site.downZ() * (z - oz));
                int depthOff = morph == Morphotype.SHALLOW_PLATE ? 1 + (step >= 3 ? 1 : 0)
                        : 1 + (step / 2);
                int y = oy + (int) Math.round(slopeFollow) - depthOff;
                // Rasterizing only the rounded endpoints leaves diagonal gaps, especially on slopes.
                // Descend before crossing a downslope and ascend after crossing an upslope.
                boolean connected = true;
                while (p.getX() != x || p.getY() != y || p.getZ() != z) {
                    if (p.getY() > y) p.move(Direction.DOWN);
                    else if (p.getX() != x) p.move(p.getX() < x ? Direction.EAST : Direction.WEST);
                    else if (p.getZ() != z) p.move(p.getZ() < z ? Direction.SOUTH : Direction.NORTH);
                    else p.move(Direction.UP);
                    if (!DynamicTreeWorldgen.canReadTerrain(level, p) || level.getBlockState(p.above()).isAir()
                            || !replaceSoil(level, p, protect)) {
                        connected = false;
                        break;
                    }
                }
                if (!connected) break;
            }
        }
    }

    /** Phase 1B + 2B: Trace conduits through soil & fractured cave roof toward real discovered voids. */
    private static void traceIntoCave(WorldGenLevel level, BlockPos origin, BlockPos[] targets, Morphotype morph,
                                      TreeSpecies species, TreeSiteForces site, int maxWoodY, int maxDepth,
                                      int rockBudget, double karstW, long seed, LocalTreeBuffer.Protection protect) {
        int ox = origin.getX(), oy = origin.getY() - 1, oz = origin.getZ();
        int maxStrands = switch (morph) {
            case SHALLOW_PLATE -> 2 + (unit(seed, 0x501L) < 0.65 ? 1 : 0);
            case PHREATOPHYTE_SEEKER -> 1 + (unit(seed, 0x502L) < 0.65 ? 1 : 0);
            case HEART_TAPROOT -> 1 + (unit(seed, 0x503L) < 0.45 + 0.35 * karstW ? 1 : 0);
            default -> 1 + (unit(seed, 0x504L) < 0.40 ? 1 : 0);
        };

        int emerged = 0;
        var p = new BlockPos.MutableBlockPos();
        for (int s = 0; s < targets.length && emerged < maxStrands; s++) {
            BlockPos targetRoof = targets[s];
            if (targetRoof == null) break;
            int tx = targetRoof.getX(), tz = targetRoof.getZ();
            int curX = ox, curZ = oz;
            int rockUsed = 0;
            BlockPos[] conduit = new BlockPos[maxDepth + 12];
            int conduitLen = 0;
            BlockPos roofBreak = null;

            boolean allowRock = level instanceof net.minecraft.server.level.WorldGenRegion;
            for (int depth = 1; depth <= maxDepth; depth++) {
                int curY = oy - depth;
                if (curY <= level.getMinY() + 6) break;
                // Steer gently horizontally toward the real roof fissure with organic lateral variation.
                // Record the vertical step at (curX, curY, curZ) before stepping laterally so ROOTED_DIRT stays 6-connected.
                boolean stepped = false;
                if (depth > 1 && (curX != tx || curZ != tz)) {
                    int remY = Math.max(1, curY - targetRoof.getY());
                    int remH = Math.abs(tx - curX) + Math.abs(tz - curZ);
                    int maxLateral = remH > remY ? 2 : 1;
                    boolean verticalPivotRecorded = false;
                    for (int lat = 0; lat < maxLateral && (curX != tx || curZ != tz); lat++) {
                        if (lat == 0 && remH < remY && unit(seed, 0x700L + s * 37L + depth) >= 0.62) break;
                        int nx = curX, nz = curZ;
                        if (Math.abs(tx - curX) >= Math.abs(tz - curZ)) nx += Integer.signum(tx - curX);
                        else nz += Integer.signum(tz - curZ);
                        if (Math.abs(nx - ox) >= MAX_HORIZ || Math.abs(nz - oz) >= MAX_HORIZ) break;
                        if (!verticalPivotRecorded) {
                            p.set(curX, curY, curZ);
                            if (!DynamicTreeWorldgen.canReadTerrain(level, p) || !level.ensureCanWrite(p) || !protect.allows(p)) break;
                            BlockState pivot = level.getBlockState(p);
                            if (isNaturalSoil(pivot)) {
                                if (conduitLen < conduit.length) conduit[conduitLen++] = p.immutable();
                                verticalPivotRecorded = true;
                            } else if (allowRock && isFracturedRoofRock(pivot) && rockUsed < rockBudget) {
                                rockUsed++;
                                if (conduitLen < conduit.length) conduit[conduitLen++] = p.immutable();
                                verticalPivotRecorded = true;
                            } else {
                                break;
                            }
                        }
                        p.set(nx, curY, nz);
                        if (!DynamicTreeWorldgen.canReadTerrain(level, p) || !level.ensureCanWrite(p) || !protect.allows(p)) break;
                        BlockState side = level.getBlockState(p);
                        if (side.isAir()) {
                            if (depth >= 4 && isSafeCaveSpace(level, p) && !hasLavaOrMagmaBelow(level, p, 14)) {
                                BlockPos aboveAir = p.above().immutable();
                                BlockState aboveState = level.getBlockState(aboveAir);
                                if (!aboveState.isAir() && (isNaturalSoil(aboveState) || (allowRock && isFracturedRoofRock(aboveState)))) {
                                    // The roof above a lateral opening is diagonal to this pivot.
                                    // Include the intervening cell, or abandon this strand at a barrier.
                                    var bridge = new BlockPos(curX, curY + 1, curZ);
                                    if (!level.ensureCanWrite(bridge) || !protect.allows(bridge)
                                            || !level.ensureCanWrite(aboveAir) || !protect.allows(aboveAir)) break;
                                    var material = level.getBlockState(bridge);
                                    if (!isNaturalSoil(material)) {
                                        if (!allowRock || !isFracturedRoofRock(material) || ++rockUsed > rockBudget) break;
                                    }
                                    if (!isNaturalSoil(aboveState) && ++rockUsed > rockBudget) break;
                                    if (conduitLen + 2 > conduit.length) break;
                                    conduit[conduitLen++] = bridge;
                                    conduit[conduitLen++] = aboveAir;
                                    roofBreak = aboveAir;
                                }
                            }
                            stepped = true;
                            curX = nx; curZ = nz;
                            break;
                        }
                        if (isNaturalSoil(side)) {
                            curX = nx; curZ = nz;
                            if (conduitLen < conduit.length) conduit[conduitLen++] = p.immutable();
                            stepped = true;
                        } else if (allowRock && isFracturedRoofRock(side) && rockUsed < rockBudget) {
                            rockUsed++;
                            curX = nx; curZ = nz;
                            if (conduitLen < conduit.length) conduit[conduitLen++] = p.immutable();
                            stepped = true;
                        } else {
                            break;
                        }
                    }
                }
                if (roofBreak != null) break;
                if (stepped) continue;
                if (Math.abs(curX - ox) >= MAX_HORIZ || Math.abs(curZ - oz) >= MAX_HORIZ) break;
                p.set(curX, curY, curZ);
                if (!DynamicTreeWorldgen.canReadTerrain(level, p) || !level.ensureCanWrite(p) || !protect.allows(p)) break;

                BlockState state = level.getBlockState(p);
                if (state.isAir()) {
                    if (depth >= 4 && conduitLen > 0) {
                        BlockPos roof = conduit[conduitLen - 1];
                        if (isSafeCaveSpace(level, p) && !hasLavaOrMagmaBelow(level, p, 14)) roofBreak = roof;
                    }
                    break;
                }
                if (isHazardousOrProtected(state)) break;
                if (isNaturalSoil(state)) {
                    if (conduitLen < conduit.length) conduit[conduitLen++] = p.immutable();
                } else if (allowRock && isFracturedRoofRock(state)) {
                    rockUsed++;
                    if (rockUsed > rockBudget) break;
                    if (conduitLen < conduit.length) conduit[conduitLen++] = p.immutable();
                } else {
                    break;
                }
            }

            if (roofBreak == null) continue;
            boolean connected = true;
            for (int k = 0; k < conduitLen; k++) {
                if (!replaceSoilOrRoof(level, conduit[k], protect)) {
                    connected = false;
                    break;
                }
            }
            if (!connected) continue;
            long strandSeed = GradientNoise.mix(seed ^ (s * 0x9E3779B97F4A7C15L) ^ roofBreak.asLong());
            emergeCaveRoot(level, roofBreak, morph, species, maxWoodY, strandSeed, protect);
            emerged++;
        }
    }

    /** Phase 2: Grows an individualized 3D wooden root hanging/branching from a cave ceiling block. */
    private static void emergeCaveRoot(WorldGenLevel level, BlockPos roofPos, Morphotype morph, TreeSpecies species,
                                       int maxWoodY, long seed, LocalTreeBuffer.Protection protect) {
        BlockPos start = roofPos.below();
        if (!canPlaceCaveAir(level, start, protect) || hasLavaOrMagmaBelow(level, start, 14)) return;

        // Measure vertical air headroom and detect underground water below this emergence point.
        int headroom = 0;
        int waterDist = -1;
        var p = new BlockPos.MutableBlockPos();
        for (int dy = 0; dy < 14; dy++) {
            p.set(start.getX(), start.getY() - dy, start.getZ());
            if (!level.isInsideBuildHeight(p)) break;
            BlockState s = level.getBlockState(p);
            if (isLavaOrMagma(s)) return;
            if (s.isAir()) {
                headroom++;
            } else {
                if (s.getFluidState().is(FluidTags.WATER)) waterDist = dy;
                break;
            }
        }
        if (headroom < 2) {
            // Very low crawlspace: place only delicate hanging_roots so player headroom stays clear.
            if (headroom == 1) level.setBlock(start, Blocks.HANGING_ROOTS.defaultBlockState(), WRITE);
            return;
        }

        WoodFamily family = WoodFamily.of(species);
        DynamicSurfaceRootBlock rootBlock = TreeBlocks.root(family);
        int maxDrop;
        int startRadius;
        if (morph == Morphotype.SHALLOW_PLATE) {
            maxDrop = Math.min(headroom - 1, 1 + (int) (2.4 * unit(seed, 0x801L)));
            startRadius = 2;
        } else if (morph == Morphotype.PHREATOPHYTE_SEEKER && waterDist >= 2) {
            // Water-seeking root reaches downward toward the underground pool/stream!
            maxDrop = Math.min(waterDist, 3 + (int) (5.0 * unit(seed, 0x802L)));
            startRadius = maxWoodY >= 20 ? 3 : 2;
        } else {
            maxDrop = Math.min(headroom - 1, 2 + (int) (3.8 * unit(seed, 0x803L)));
            startRadius = maxWoodY >= 20 ? 4 : (maxWoodY >= 13 ? 3 : 2);
        }
        boolean seeking = morph == Morphotype.PHREATOPHYTE_SEEKER && waterDist >= 2;
        maxDrop = Math.clamp(maxDrop, 1, Math.max(1, seeking ? headroom : headroom - 1));

        // Build vertical main hanging shaft (every block has UP=true -> centered 3D limb, zero seam shear!).
        BlockPos[] shaft = new BlockPos[maxDrop];
        int[] radii = new int[maxDrop];
        int[] masks = new int[maxDrop];
        int placed = 0;

        for (int i = 0; i < maxDrop; i++) {
            BlockPos pos = start.below(i);
            if (!canPlaceCaveAir(level, pos, protect)) break;
            shaft[placed] = pos;
            double frac = maxDrop == 1 ? 1.0 : i / (double) (maxDrop - 1);
            radii[placed] = Math.clamp((int) Math.round(startRadius - frac * (startRadius - 1)), 1, 4);
            masks[placed] = 1 << Direction.UP.ordinal();
            if (placed > 0) masks[placed - 1] |= 1 << Direction.DOWN.ordinal();
            placed++;
        }
        if (placed == 0) return;

        // Asymmetric lateral offshoots (horizontal arms with DOWN=false -> centered 3D matching shaft!).
        int sideArms = morph == Morphotype.SHALLOW_PLATE ? 1 : (placed >= 2 ? 1 + (unit(seed, 0x810L) < 0.55 ? 1 : 0) : 0);
        int rot = (int) (4 * unit(seed, 0x811L));
        for (int arm = 0; arm < sideArms; arm++) {
            int anchorIdx = Math.min(placed - 1, arm == 0 ? 0 : 1);
            Direction dir = HORIZONTAL[(rot + arm * 2 + (unit(seed, 0x820L + arm) < 0.5 ? 0 : 1)) & 3];
            int armLen = 1 + (unit(seed, 0x830L + arm) < 0.45 && placed >= 3 ? 1 : 0);
            BlockPos prev = shaft[anchorIdx];
            int armR = Math.max(1, radii[anchorIdx] - 1);

            for (int step = 1; step <= armLen; step++) {
                BlockPos next = prev.relative(dir);
                if (!canPlaceCaveAir(level, next, protect) || hasLavaOrMagmaBelow(level, next, 12)) break;
                int armMask = 1 << dir.getOpposite().ordinal();
                if (step < armLen && canPlaceCaveAir(level, next.relative(dir), protect)) {
                    armMask |= 1 << dir.ordinal();
                }
                // Check if arm reaches a nearby cave wall or ceiling to anchor naturally into rock!
                if (level.getBlockState(next.above()).isFaceSturdy(level, next.above(), Direction.DOWN)) {
                    armMask |= 1 << Direction.UP.ordinal();
                } else if (DynamicTreeWorldgen.canReadTerrain(level, next.relative(dir))
                        && level.getBlockState(next.relative(dir)).isFaceSturdy(level, next.relative(dir), dir.getOpposite())) {
                    armMask |= 1 << dir.ordinal();
                }
                if (step == 1) masks[anchorIdx] |= 1 << dir.ordinal();
                writeRootBlock(level, next, rootBlock, Math.max(1, armR - (step - 1)), armMask);
                // Delicate hanging_roots tip below horizontal arm end (never alters down property of wood!).
                if (step == armLen && unit(seed, 0x840L + arm) < 0.72 && canPlaceCaveAir(level, next.below(), protect)) {
                    level.setBlock(next.below(), Blocks.HANGING_ROOTS.defaultBlockState(), WRITE);
                }
                prev = next;
            }
        }

        // Write main vertical shaft blocks with finalized connection bitmasks.
        for (int i = 0; i < placed; i++) {
            writeRootBlock(level, shaft[i], rootBlock, radii[i], masks[i]);
        }

        // Tip decoration: hanging_roots below the final thin tip (unless already touching water).
        BlockPos tipBelow = shaft[placed - 1].below();
        if (canPlaceCaveAir(level, tipBelow, protect) && unit(seed, 0x850L) < 0.85) {
            level.setBlock(tipBelow, Blocks.HANGING_ROOTS.defaultBlockState(), WRITE);
        }

        // Localized moisture condensation: moss patch around the ceiling break when underground water sits below (worldgen only).
        if (level instanceof net.minecraft.server.level.WorldGenRegion
                && (waterDist >= 2 || morph == Morphotype.PHREATOPHYTE_SEEKER)) {
            for (Direction d : HORIZONTAL) {
                BlockPos rim = roofPos.relative(d);
                if (unit(seed, 0x860L + d.ordinal()) < 0.45 && DynamicTreeWorldgen.canReadTerrain(level, rim) && level.ensureCanWrite(rim)
                        && protect.allows(rim) && level.getBlockState(rim.below()).isAir()
                        && isFracturedRoofRock(level.getBlockState(rim))) {
                    level.setBlock(rim, Blocks.MOSS_BLOCK.defaultBlockState(), WRITE);
                }
            }
        }
    }

    /** Phase 2A: Doline / sinkhole / cliff rim wall-draping roots hugging the vertical rock face. */
    private static void growWallDrape(WorldGenLevel level, BlockPos origin, Direction rimDir, TreeSpecies species,
                                      int maxWoodY, long seed, LocalTreeBuffer.Protection protect) {
        int ox = origin.getX(), oy = origin.getY() - 1, oz = origin.getZ();
        // Find the horizontal distance (2..4) where the vertical cliff face drops open.
        int edgeDist = -1;
        var p = new BlockPos.MutableBlockPos();
        for (int d = 2; d <= 4; d++) {
            int sx = ox + rimDir.getStepX() * d;
            int sz = oz + rimDir.getStepZ() * d;
            if (!DynamicTreeWorldgen.canReadTerrain(level, sx >> 4, sz >> 4)) return;
            if (level.getBlockState(p.set(sx, oy, sz)).isAir()
                    && level.getBlockState(p.set(sx, oy - 2, sz)).isAir()) {
                edgeDist = d;
                break;
            }
        }
        if (edgeDist < 2) return;

        WoodFamily family = WoodFamily.of(species);
        DynamicSurfaceRootBlock rootBlock = TreeBlocks.root(family);
        DynamicBranchBlock branchBlock = TreeBlocks.branch(family, false);
        boolean allowRock = level instanceof net.minecraft.server.level.WorldGenRegion;
        Direction towardWall = rimDir.getOpposite();
        Direction perp = rimDir.getClockWise();
        int drapes = 1 + (unit(seed, 0x901L) < 0.55 ? 1 : 0);

        for (int k = 0; k < drapes; k++) {
            int lat = k == 0 ? 0 : (unit(seed, 0x910L + k) < 0.5 ? -1 : 1);
            int wx = ox + rimDir.getStepX() * edgeDist + perp.getStepX() * lat;
            int wz = oz + rimDir.getStepZ() * edgeDist + perp.getStepZ() * lat;
            int startY = oy - 2 - (k == 0 ? 0 : (int) (2 * unit(seed, 0x915L + k)));

            // Verify solid natural cliff face behind the drape start & connect soil conduit to the rim wall!
            BlockPos wallBehind = new BlockPos(wx + towardWall.getStepX(), startY, wz + towardWall.getStepZ());
            if (!DynamicTreeWorldgen.canReadTerrain(level, wallBehind) || !level.ensureCanWrite(wallBehind) || !protect.allows(wallBehind)) continue;
            BlockState behindState = level.getBlockState(wallBehind);
            if (!isNaturalSoil(behindState) && !(allowRock && isFracturedRoofRock(behindState))) continue;
            BlockPos airStart = new BlockPos(wx, startY, wz);
            if (!canPlaceCaveAir(level, airStart, protect) || hasLavaOrMagmaBelow(level, airStart, 14)) continue;

            // Connect Phase-1 subsoil conduit from trunk to wallBehind.
            connectSubsoil(level, ox, oz, wallBehind.getX(), wallBehind.getZ(), oy - 2, protect);
            replaceSoilOrRoof(level, wallBehind, protect);

            int maxLen = 3 + (int) Math.round(4.0 * unit(seed, 0x920L + k) + Math.min(2.0, maxWoodY * 0.08));
            BlockPos[] nodes = new BlockPos[maxLen];
            int[] masks = new int[maxLen];
            int[] radii = new int[maxLen];
            int count = 0;

            for (int dy = 0; dy < maxLen; dy++) {
                BlockPos cur = airStart.below(dy);
                if (!canPlaceCaveAir(level, cur, protect)) break;
                BlockPos rock = cur.relative(towardWall);
                if (!DynamicTreeWorldgen.canReadTerrain(level, rock) || !level.getBlockState(rock).isFaceSturdy(level, rock, rimDir)) break;
                nodes[count] = cur;
                int startR = maxWoodY >= 18 ? 3 : 2;
                double frac = maxLen == 1 ? 1.0 : dy / (double) (maxLen - 1);
                radii[count] = Math.clamp((int) Math.round(startR - frac * (startR - 1)), 1, 3);
                // Hug the cliff rock face (towardWall) AND chain vertically.
                masks[count] = 1 << towardWall.ordinal();
                if (count > 0) {
                    masks[count] |= 1 << Direction.UP.ordinal();
                    masks[count - 1] |= 1 << Direction.DOWN.ordinal();
                } else {
                    // Top node anchors UP if rock overhangs above, keeping centered 3D profile cleanly.
                    if (level.getBlockState(cur.above()).isFaceSturdy(level, cur.above(), Direction.DOWN)) {
                        masks[count] |= 1 << Direction.UP.ordinal();
                    }
                }
                count++;
            }
            if (count < 2) continue;
            BlockPos tip = nodes[count - 1].below();
            if (DynamicBranchBlock.rootFooting(level, tip, level.getBlockState(tip))) {
                masks[count - 1] |= 1 << Direction.DOWN.ordinal();
            }
            if ((masks[0] & (1 << Direction.UP.ordinal())) == 0) {
                BlockPos aboveWall = nodes[0].above().relative(towardWall);
                if (DynamicTreeWorldgen.canReadTerrain(level, aboveWall) && level.getBlockState(aboveWall).isFaceSturdy(level, aboveWall, rimDir)) {
                    replaceSoilOrRoof(level, aboveWall, protect);
                }
            }
            for (int i = 0; i < count; i++) {
                // Keep the top wall-drape node centered in 3D when it has down=true && up=false (no overhang),
                // avoiding switching to the flat ground-hugging root_core model.
                if (i == 0 && (masks[0] & (1 << Direction.UP.ordinal())) == 0) {
                    level.setBlock(nodes[0], branchBlock.nodeState(radii[0], false, masks[0]), WRITE);
                } else {
                    writeRootBlock(level, nodes[i], rootBlock, radii[i], masks[i]);
                }
            }
            if (canPlaceCaveAir(level, tip, protect) && unit(seed, 0x930L + k) < 0.70) {
                level.setBlock(tip, Blocks.HANGING_ROOTS.defaultBlockState(), WRITE);
            }
        }
    }

    private static void connectSubsoil(WorldGenLevel level, int x0, int z0, int x1, int z1, int y,
                                       LocalTreeBuffer.Protection protect) {
        var p = new BlockPos.MutableBlockPos();
        int x = x0, z = z0;
        for (int step = 0; step < 12 && (x != x1 || z != z1); step++) {
            if (Math.abs(x1 - x) >= Math.abs(z1 - z)) x += Integer.signum(x1 - x);
            else z += Integer.signum(z1 - z);
            p.set(x, y, z);
            if (!DynamicTreeWorldgen.canReadTerrain(level, p) || level.getBlockState(p.above()).isAir()) continue;
            replaceSoil(level, p, protect);
        }
    }

    private static void writeRootBlock(WorldGenLevel level, BlockPos pos, DynamicSurfaceRootBlock block, int r, int mask) {
        BlockState st = block.defaultBlockState()
                .setValue(DynamicSurfaceRootBlock.ROOT_RADIUS, Math.clamp(r, 1, 6))
                .setValue(DynamicBranchBlock.WATERLOGGED, false);
        for (Direction d : Direction.values()) {
            st = st.setValue(DynamicBranchBlock.connection(d), (mask & (1 << d.ordinal())) != 0);
        }
        level.setBlock(pos, st, WRITE);
    }

    private static boolean replaceSoil(WorldGenLevel level, BlockPos pos, LocalTreeBuffer.Protection protect) {
        if (!level.isInsideBuildHeight(pos) || !DynamicTreeWorldgen.canReadTerrain(level, pos) || !level.ensureCanWrite(pos) || !protect.allows(pos))
            return false;
        BlockState s = level.getBlockState(pos);
        if (!isNaturalSoil(s)) return false;
        BlockState target = s.is(Blocks.MUD) || s.is(Blocks.MUDDY_MANGROVE_ROOTS) ? Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState()
                : Blocks.ROOTED_DIRT.defaultBlockState();
        if (!s.is(target.getBlock())) level.setBlock(pos, target, WRITE);
        return true;
    }

    private static boolean replaceSoilOrRoof(WorldGenLevel level, BlockPos pos, LocalTreeBuffer.Protection protect) {
        if (!level.isInsideBuildHeight(pos) || !DynamicTreeWorldgen.canReadTerrain(level, pos) || !level.ensureCanWrite(pos) || !protect.allows(pos))
            return false;
        BlockState s = level.getBlockState(pos);
        if (isNaturalSoil(s)) {
            BlockState target = s.is(Blocks.MUD) || s.is(Blocks.MUDDY_MANGROVE_ROOTS) ? Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState()
                    : Blocks.ROOTED_DIRT.defaultBlockState();
            if (!s.is(target.getBlock())) level.setBlock(pos, target, WRITE);
            return true;
        }
        if (level instanceof net.minecraft.server.level.WorldGenRegion && isFracturedRoofRock(s)) {
            level.setBlock(pos, Blocks.ROOTED_DIRT.defaultBlockState(), WRITE);
            return true;
        }
        return false;
    }

    private static boolean canPlaceCaveAir(WorldGenLevel level, BlockPos pos, LocalTreeBuffer.Protection protect) {
        return level.isInsideBuildHeight(pos) && DynamicTreeWorldgen.canReadTerrain(level, pos) && level.ensureCanWrite(pos)
                && protect.allows(pos) && level.getBlockState(pos).isAir() && isSafeCaveSpace(level, pos);
    }

    private static boolean isLavaOrMagma(BlockState s) {
        return s.getFluidState().is(FluidTags.LAVA) || s.is(Blocks.LAVA) || s.is(Blocks.MAGMA_BLOCK);
    }

    /** Rejects any cave-air cell sitting directly above (or beside the rim of) underground lava or magma
     * within {@code maxScan} vertical blocks so flammable cave roots never spawn over hot cavities. */
    private static boolean hasLavaOrMagmaBelow(WorldGenLevel level, BlockPos caveAirStart, int maxScan) {
        var q = new BlockPos.MutableBlockPos();
        int x = caveAirStart.getX(), y0 = caveAirStart.getY(), z = caveAirStart.getZ();
        int floorY = Integer.MIN_VALUE;
        for (int dy = 0; dy <= maxScan; dy++) {
            int y = y0 - dy;
            if (y <= level.getMinY() + 2) break;
            q.set(x, y, z);
            if (!DynamicTreeWorldgen.canReadTerrain(level, q)) break;
            BlockState s = level.getBlockState(q);
            if (isLavaOrMagma(s)) return true;
            if (!s.isAir()) {
                floorY = y;
                break;
            }
        }
        if (floorY != Integer.MIN_VALUE) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int fy = floorY; fy <= floorY + 1; fy++) {
                        q.set(x + dx, fy, z + dz);
                        if (!DynamicTreeWorldgen.canReadTerrain(level, q)) continue;
                        if (isLavaOrMagma(level.getBlockState(q))) return true;
                    }
                }
            }
        }
        return false;
    }

    /** Rejects cave air cells near artificial structures, lit player bases, lava, magma, or frozen permafrost ice. */
    private static boolean isSafeCaveSpace(WorldGenLevel level, BlockPos pos) {
        if (!(level instanceof net.minecraft.server.level.WorldGenRegion)
                && level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos) > 0) {
            return false;
        }
        var q = new BlockPos.MutableBlockPos();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -2; dy <= 1; dy++) {
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 3) continue;
                    q.set(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz);
                    if (!DynamicTreeWorldgen.canReadTerrain(level, q)) continue;
                    BlockState s = level.getBlockState(q);
                    if (s.isAir()) continue;
                    if (s.getFluidState().is(FluidTags.LAVA) || s.is(Blocks.LAVA) || s.is(Blocks.MAGMA_BLOCK)
                            || s.is(Blocks.ICE) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)
                            || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.POWDER_SNOW)
                            || (Math.abs(dx) + Math.abs(dz) <= 1 && dy >= 0 && s.getFluidState().is(FluidTags.WATER))
                            || isArtificial(s)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean isNaturalSoil(BlockState s) {
        return s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.ROOTED_DIRT)
                || s.is(Blocks.PODZOL) || s.is(Blocks.CLAY) || s.is(Blocks.GRAVEL)
                || s.is(Blocks.MUD) || s.is(Blocks.MUDDY_MANGROVE_ROOTS)
                || s.is(Blocks.SAND) || s.is(Blocks.RED_SAND)
                || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.PALE_MOSS_BLOCK) || s.is(Blocks.MYCELIUM);
    }

    private static boolean isFracturedRoofRock(BlockState s) {
        return s.is(Blocks.STONE) || s.is(Blocks.ANDESITE) || s.is(Blocks.TUFF)
                || s.is(Blocks.CALCITE) || s.is(Blocks.DRIPSTONE_BLOCK)
                || s.is(Blocks.SANDSTONE) || s.is(Blocks.RED_SANDSTONE)
                || s.is(Blocks.TERRACOTTA) || s.is(Blocks.GRANITE) || s.is(Blocks.DIORITE)
                || s.is(Blocks.BASALT) || s.is(Blocks.SMOOTH_BASALT);
    }

    private static boolean isHazardousOrProtected(BlockState s) {
        return !s.getFluidState().isEmpty()
                || s.is(Blocks.LAVA) || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.BEDROCK)
                || s.is(Blocks.ICE) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)
                || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.POWDER_SNOW)
                || s.getBlock() instanceof DynamicRootySoilBlock
                || s.getBlock() instanceof DynamicBranchBlock;
    }

    private static boolean isArtificial(BlockState s) {
        Block b = s.getBlock();
        return s.is(BlockTags.PLANKS) || s.is(BlockTags.FENCES) || s.is(BlockTags.SLABS)
                || s.is(BlockTags.STAIRS) || s.is(BlockTags.WALLS) || s.is(BlockTags.DOORS)
                || s.is(BlockTags.RAILS) || s.is(BlockTags.BEDS) || s.is(BlockTags.CAMPFIRES)
                || s.is(Blocks.COBBLESTONE) || s.is(Blocks.MOSSY_COBBLESTONE)
                || s.is(Blocks.STONE_BRICKS) || s.is(Blocks.MOSSY_STONE_BRICKS)
                || s.is(Blocks.CRACKED_STONE_BRICKS) || s.is(Blocks.DEEPSLATE_BRICKS)
                || s.is(Blocks.DEEPSLATE_TILES) || s.is(Blocks.BRICKS)
                || s.is(Blocks.CHEST) || s.is(Blocks.SPAWNER) || s.is(Blocks.TORCH)
                || s.is(Blocks.WALL_TORCH) || s.is(Blocks.LANTERN) || s.is(Blocks.IRON_BARS)
                || s.is(Blocks.LADDER)
                || s.is(Blocks.TUFF_BRICKS) || s.is(Blocks.CHISELED_TUFF) || s.is(Blocks.CHISELED_TUFF_BRICKS)
                || s.is(Blocks.POLISHED_TUFF) || s.is(Blocks.VAULT) || s.is(Blocks.TRIAL_SPAWNER)
                || Blocks.COPPER_BULB.asList().contains(b)
                || Blocks.COPPER_GRATE.asList().contains(b)
                || Blocks.CHISELED_COPPER.asList().contains(b)
                || Blocks.CUT_COPPER.asList().contains(b);
    }

    private static double unit(long seed, long salt) {
        return (GradientNoise.mix(seed ^ (salt * 0x9E3779B97F4A7C15L)) >>> 11) * 0x1.0p-53;
    }
}

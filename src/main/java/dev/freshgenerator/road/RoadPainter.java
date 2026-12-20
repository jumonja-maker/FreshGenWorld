package dev.freshgenerator.road;

import dev.freshgenerator.core.road.Bridge;
import dev.freshgenerator.core.road.RoadHash;
import dev.freshgenerator.core.road.RoadLine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.minecraft.world.level.levelgen.Heightmap;

/** Draws roads and bridges into one chunk from their plans (native blocks only).
 * <ul>
 * <li>A path of native blocks on grass, dirt, podzol, mud, moss and snow: a dirt path along the axis, gravel in stony
 *     patches (more on slopes and in the cold), and at the edges coarse dirt, podzol in the taiga, rooted dirt in
 *     forests and mud by the water (code audit 01.12: one block, dirt_path, on 72% of the axis); smooth sandstone on the
 *     sand of deserts and badlands (the native desert street); bare rock, gravel, ice, glaciers and water stay as they
 *     are (the path seems to break off there).</li>
 * <li>The path breaks off where its ground climbs two blocks or more from one point of the line to the next or from the
 *     axis to the edge (audit 01.12, seed 1691630830430811 X-4543..-4532 Z-2630..-2604: six steps of two blocks where
 *     the line crossed a glacier, whose ice the planner's terrain does not have). At the village lip
 *     a single extra block of earth can ease the climb where both approaches still fit.</li>
 * <li>Bridges in the wood of the place (spruce in the taiga, acacia in the savanna, ...) or in cobblestone, stone bricks
 *     or sandstone, aged (mossy, cracked) when worn or ruined.</li>
 * </ul>
 * Writes only the columns of its own chunk. Plants, leaves and snow layers a neighbour's decoration already put on a
 * column are looked through (code audit 01.12 V-4: they made holes in paths and decks when the neighbour was decorated
 * first), so the path and the bridge are the same in any order of the chunks. */
final class RoadPainter {
    private RoadPainter() { }

    /** Blocks of one bridge. */
    record Materials(Block planks, Block slab, Block stairs, Block fence, Block log, Block stone, Block agedStone,
                     Block stoneStairs, Block agedStairs, Block wall, Block agedWall, Block stoneSlab) {
        static Materials of(Holder<Biome> biome, long seed) {
            String id = biome.unwrapKey().map(k -> k.identifier().getPath()).orElse("plains");
            String wood = dev.freshgenerator.core.road.RoadMaterials.wood(id), family = dev.freshgenerator.core.road.RoadMaterials.stone(id, seed);
            boolean sand = family.equals("sandstone"), bricks = family.equals("stone_brick");
            String s = family;
            String aged = sand ? "sandstone" : bricks ? "mossy_stone_brick" : "mossy_cobblestone";
            return new Materials(block(wood + "_planks"), block(wood + "_slab"), block(wood + "_stairs"), block(wood + "_fence"),
                    block(wood + "_log"),
                    block(sand ? "sandstone" : bricks ? "stone_bricks" : "cobblestone"),
                    block(sand ? "cut_sandstone" : bricks ? "mossy_stone_bricks" : "mossy_cobblestone"),
                    block(s + "_stairs"), block(aged + "_stairs"), block(s + "_wall"), block(aged + "_wall"), block(s + "_slab"));
        }
        private static Block block(String name) {
            Block b = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(name));
            return b == Blocks.AIR ? Blocks.OAK_PLANKS : b;
        }
    }

    /** Draws a road's path and bridges into the chunk (cx, cz). */
    static boolean paint(WorldGenLevel level, RoadNetwork.Road road, int cx, int cz) {
        RoadLine line = road.line();
        int x0 = cx << 4, z0 = cz << 4;
        boolean[] placed = {false};
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        java.util.HashMap<Integer, Integer> tops = new java.util.HashMap<>();
        int lineLength = line.length();
        line.cover(x0, z0, (x, z, chance, point, distance) -> {
            if (RoadHash.unit(line.id, x, z) >= chance) return;
            if (road.inVillage(x, z)) {
                // Close narrow unpainted grass seams inside tapered village street/terminator footprints
                // without ever touching buildings or non-soil village blocks (path() requires natural soil).
                boolean exitSeam = (point < 6 || point >= lineLength - 6) && distance <= RoadLine.AXIS
                        && !road.a().building(x, z, 1) && !road.b().building(x, z, 1);
                if (!exitSeam) return;
            }
            if (!even(level, line, point, x, z, distance, tops, at)) return;
            int role = distance <= RoadLine.AXIS ? AXIS : distance <= line.half[point] ? INNER : EDGE;
            if (path(level, x, z, role, line.surface[point], line.id, at)) placed[0] = true;
        });
        // The village can grade its street after the route was planned.
        // Recheck the two short approaches against actual walking surfaces.
        if (joinExit(level, road, cx, cz, false, at)) placed[0] = true;
        if (joinExit(level, road, cx, cz, true, at)) placed[0] = true;
        java.util.ArrayList<int[]> bridgeRails = null;
        for (int k = 0; k < line.bridges.size(); k++) {
            Bridge br = line.bridges.get(k);
            int[] box = br.box();
            if (box[2] < x0 || box[0] > x0 + 15 || box[3] < z0 || box[1] > z0 + 15) continue;
            Materials m = road.materials()[k];
            if (bridgeRails == null) bridgeRails = new java.util.ArrayList<>(16);
            else bridgeRails.clear();
            final java.util.ArrayList<int[]> railsOut = bridgeRails;
            for (int z = Math.max(z0, box[1]); z <= Math.min(z0 + 15, box[3]); z++)
                for (int x = Math.max(x0, box[0]); x <= Math.min(x0 + 15, box[2]); x++) {
                    if (road.inVillage(x, z)) continue;
                    final int fx = x, fz = z;
                    br.column(x, z, (y, role, variant, dir, links) -> {
                        if (bridgeBlock(level, br, m, fx, y, fz, role, variant, dir, links, at)) {
                            placed[0] = true;
                            if (role == Bridge.RAIL) railsOut.add(new int[]{fx, y, fz});
                        }
                    });
                }
            if (!bridgeRails.isEmpty()) {
                reconcileBridgeRails(level, road, br, m, x0, z0, bridgeRails, at);
            }
        }
        // Module F1: humble 2-block trail cairn ONLY at rare high rocky mountain passes (Y > 125, >= 480 blocks apart).
        if (mountainPassCairn(level, road, line, x0, z0, at)) placed[0] = true;
        return placed[0];
    }

    /** Fit only the painted lip outside the street. Preserve the route, village,
     * intentional gaps, rock faces and bridge approaches. Both columns belong
     * to this chunk, so a partially built neighbour cannot receive half a ramp. */
    private static boolean joinExit(WorldGenLevel level, RoadNetwork.Road road, int cx, int cz,
                                    boolean reverse, BlockPos.MutableBlockPos at) {
        RoadLine line = road.line();
        int n = line.length(), step = reverse ? -1 : 1, start = reverse ? n - 1 : 0;
        if (n < 4) return false;
        int sx = (int) Math.floor(line.x[start]), sz = (int) Math.floor(line.z[start]);
        if (Math.abs((sx >> 4) - cx) > 1 || Math.abs((sz >> 4) - cz) > 1 || !road.inVillage(sx, sz)) return false;
        int previous = -1, first = -1, second = -1;
        for (int k = 0; k < Math.min(n, 9); k++) {
            int i = start + step * k;
            if (line.density[i] < 0.75f || (line.surface[i] & RoadLine.WET) != 0) break;
            int x = (int) Math.floor(line.x[i]), z = (int) Math.floor(line.z[i]);
            for (Bridge bridge : line.bridges) {
                if (x >= bridge.minX() - 8 && x <= bridge.maxX() + 8
                        && z >= bridge.minZ() - 8 && z <= bridge.maxZ() + 8) return false;
            }
            if (second >= 0 && x == (int) Math.floor(line.x[second]) && z == (int) Math.floor(line.z[second])) continue;
            if (previous >= 0) {
                int ax = (int) Math.floor(line.x[first]), az = (int) Math.floor(line.z[first]);
                int bx = (int) Math.floor(line.x[second]), bz = (int) Math.floor(line.z[second]);
                if (ax >> 4 == cx && az >> 4 == cz && bx >> 4 == cx && bz >> 4 == cz
                        && Math.abs(ax - bx) + Math.abs(az - bz) == 1
                        && !road.inVillage(ax, az) && !road.inVillage(bx, bz)
                        && joinStep(level,
                            ground(level, (int) Math.floor(line.x[previous]), (int) Math.floor(line.z[previous]), at),
                            ground(level, ax, az, at), ground(level, bx, bz, at), ground(level, x, z, at), at)) return true;
            }
            previous = first;
            first = second;
            second = i;
        }
        return false;
    }

    private static BlockPos ground(WorldGenLevel level, int x, int z, BlockPos.MutableBlockPos at) {
        return new BlockPos(x, groundTop(level, x, z, at), z);
    }

    private static boolean earth(BlockState state) {
        return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.PODZOL) || state.is(Blocks.DIRT_PATH);
    }

    private static boolean clearStep(WorldGenLevel level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        return s.isAir() || s.is(Blocks.SHORT_GRASS) || s.is(BlockTags.SMALL_FLOWERS);
    }

    /** Heights in sixteenths include the recessed surface of dirt paths. */
    private static int walkHeight(WorldGenLevel level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        if ((!earth(s) && !s.is(Blocks.GRAVEL)) || !clearStep(level, p.above()) || !clearStep(level, p.above(2))) return NONE;
        return p.getY() * 16 + (s.is(Blocks.DIRT_PATH) ? 15 : 16);
    }

    private static boolean approach(WorldGenLevel level, BlockPos outer, BlockPos inner, BlockPos.MutableBlockPos at) {
        int a = walkHeight(level, outer), b = inner.getY() * 16 + 15;
        if (a == NONE) return false;
        int dx = Math.abs(outer.getX() - inner.getX()), dz = Math.abs(outer.getZ() - inner.getZ());
        if (dx + dz == 1) return Math.abs(a - b) <= 16;
        if (dx != 1 || dz != 1) return false;
        // A diagonal road still needs a walkable inside corner.
        int u = walkHeight(level, ground(level, outer.getX(), inner.getZ(), at));
        int v = walkHeight(level, ground(level, inner.getX(), outer.getZ(), at));
        return u != NONE && Math.abs(a - u) <= 16 && Math.abs(b - u) <= 16
                || v != NONE && Math.abs(a - v) <= 16 && Math.abs(b - v) <= 16;
    }

    static boolean joinStep(WorldGenLevel level, BlockPos before, BlockPos a, BlockPos b, BlockPos after,
                            BlockPos.MutableBlockPos at) {
        if (Math.abs(a.getY() - b.getY()) != 2) return false;
        boolean uphill = a.getY() < b.getY();
        BlockPos low = uphill ? a : b, high = uphill ? b : a;
        if (!earth(level.getBlockState(low)) || !earth(level.getBlockState(high))
                || !clearStep(level, low.above()) || !clearStep(level, low.above(2)) || !clearStep(level, low.above(3))
                || !clearStep(level, high.above()) || !clearStep(level, high.above(2))) return false;
        if (!approach(level, uphill ? before : after, low.above(), at)
                || !approach(level, uphill ? after : before, high, at)) return false;
        level.setBlock(low, Blocks.DIRT.defaultBlockState(), 2);
        level.setBlock(low.above(), Blocks.DIRT_PATH.defaultBlockState(), 2);
        if (!level.getBlockState(high.above()).isAir()) level.setBlock(high.above(), Blocks.AIR.defaultBlockState(), 2);
        level.setBlock(high, Blocks.DIRT_PATH.defaultBlockState(), 2);
        return true;
    }

    /** Spacing along a road between candidate mountain-pass cairns (blocks) and minimum altitude. */
    static final int CAIRN_STRIDE = 480, CAIRN_MIN_Y = 125;

    /** Places at most one humble 2-block stone cairn beside a high rocky pass where the dirt path naturally fades out. */
    private static boolean mountainPassCairn(WorldGenLevel level, RoadNetwork.Road road, RoadLine line,
                                             int x0, int z0, BlockPos.MutableBlockPos at) {
        if (line.length() < 120) return false;
        boolean any = false;
        // Deterministic candidate indices every CAIRN_STRIDE points along the road, staying well away from villages.
        for (int i = 60; i < line.length() - 60; i += CAIRN_STRIDE) {
            int px = (int) Math.floor(line.x[i]), pz = (int) Math.floor(line.z[i]);
            if (px < x0 - 6 || px > x0 + 21 || pz < z0 - 6 || pz > z0 + 21) continue;
            if (road.inVillage(px, pz)) continue;
            boolean onBridge = false;
            for (Bridge br : line.bridges) if (br.contains(px, pz)) { onBridge = true; break; }
            if (onBridge) continue;
            // Tangent perpendicular offset (~3 blocks to one side of the path, never obstructing travel).
            double tx = line.x[Math.min(line.length() - 1, i + 2)] - line.x[Math.max(0, i - 2)];
            double tz = line.z[Math.min(line.length() - 1, i + 2)] - line.z[Math.max(0, i - 2)];
            double tl = Math.hypot(tx, tz);
            if (tl < 1e-6) continue;
            double side = RoadHash.unit(line.id ^ 0xCA12L, i, 1) < 0.5 ? 1.0 : -1.0;
            int cx = (int) Math.floor(line.x[i] - (tz / tl) * side * (line.half[i] + 2.2));
            int cz = (int) Math.floor(line.z[i] + (tx / tl) * side * (line.half[i] + 2.2));
            if (cx < x0 || cx > x0 + 15 || cz < z0 || cz > z0 + 15) continue;
            if (road.inVillage(cx, cz)) continue;
            int top = groundTop(level, cx, cz, at);
            if (top < CAIRN_MIN_Y) continue;
            BlockState base = level.getBlockState(at.set(cx, top, cz));
            // Strictly on high rocky/alpine pass ground (stone, andesite, gravel, coarse dirt, snow).
            if (!(base.is(Blocks.STONE) || base.is(Blocks.ANDESITE) || base.is(Blocks.GRAVEL)
                    || base.is(Blocks.COARSE_DIRT) || base.is(Blocks.SNOW_BLOCK))) continue;
            if (glacier(level, cx, top, cz, at)) continue;
            BlockState a1 = level.getBlockState(at.set(cx, top + 1, cz));
            BlockState a2 = level.getBlockState(at.set(cx, top + 2, cz));
            if (!(a1.isAir() || a1.is(Blocks.SNOW)) || !a2.isAir()) continue;
            Block baseStone = RoadHash.unit(line.id ^ 0xCA13L, cx, cz) < 0.35 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE;
            level.setBlock(at.set(cx, top + 1, cz), baseStone.defaultBlockState(), 2);
            level.setBlock(at.set(cx, top + 2, cz), Blocks.COBBLESTONE_WALL.defaultBlockState()
                    .setValue(WallBlock.UP, true)
                    .setValue(WallBlock.NORTH, WallSide.NONE).setValue(WallBlock.SOUTH, WallSide.NONE)
                    .setValue(WallBlock.EAST, WallSide.NONE).setValue(WallBlock.WEST, WallSide.NONE), 2);
            any = true;
        }
        return any;
    }

    /** Roles of a column across the path: the axis, the band inside the half width, the fringe. */
    static final int AXIS = 0, INNER = 1, EDGE = 2;
    private static final int NONE = Integer.MIN_VALUE;

    /** Whether a column may be painted: the ground of its point's axis is within a block of the ground of the axes of the
     * points before and after it (where they are painted), and a column off the axis within a block of its point's axis.
     * The ground of a point next door may lie in a neighbouring chunk: it is read through the generation region (the
     * ground itself; the plants, leaves and logs its decoration put on it are looked through). */
    private static boolean even(WorldGenLevel level, RoadLine line, int i, int x, int z, double distance,
                                java.util.Map<Integer, Integer> tops, BlockPos.MutableBlockPos at) {
        int here = axisTop(level, line, i, tops, at);
        for (int j = i - 1; j <= i + 1; j += 2) {
            if (j < 0 || j >= line.length() || line.density[j] <= 0) continue;
            int there = axisTop(level, line, j, tops, at);
            if (Math.abs(there - here) >= 2) return false;
        }
        return distance <= RoadLine.AXIS || Math.abs(groundTop(level, x, z, at) - here) < 2;
    }
    private static int axisTop(WorldGenLevel level, RoadLine line, int i, java.util.Map<Integer, Integer> tops, BlockPos.MutableBlockPos at) {
        Integer t = tops.get(i);
        if (t == null) {
            t = groundTop(level, (int) Math.floor(line.x[i]), (int) Math.floor(line.z[i]), at);
            tops.put(i, t);
        }
        return t;
    }

    /** The top block of a column's ground (or of its water): what stands on it - plants, snow layers, leaves, logs,
     * mushrooms, pumpkins, carpets - is looked through. */
    static int groundTop(WorldGenLevel level, int x, int z, BlockPos.MutableBlockPos at) {
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
        for (int floor = Math.max(level.getMinY(), y - 48); y > floor; y--) {
            at.set(x, y, z);
            if (!standsOn(level, level.getBlockState(at), at)) return y;
        }
        return y;
    }
    /** Whether a block stands on the ground rather than being it (no fluid). */
    private static boolean standsOn(WorldGenLevel level, BlockState s, BlockPos at) {
        if (s.isAir()) return true;
        if (!s.getFluidState().isEmpty()) return false;
        return s.getCollisionShape(level, at).isEmpty() || s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.is(Blocks.SNOW)
                || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.PALE_MOSS_CARPET) || s.is(Blocks.CACTUS) || s.is(Blocks.BAMBOO)
                || s.is(Blocks.PUMPKIN) || s.is(Blocks.MELON) || s.is(Blocks.BROWN_MUSHROOM_BLOCK) || s.is(Blocks.RED_MUSHROOM_BLOCK)
                || s.is(Blocks.MUSHROOM_STEM) || s.is(Blocks.MANGROVE_ROOTS) || s.is(Blocks.BEE_NEST);
    }

    /** A path block on the ground of a column: the native blocks of a worn path by the column's role across it and the
     * ground class of its point; plants and snow layers on the column go (they cannot stand on a path). False where the
     * column is not painted: no soil, a glacier, something solid standing on it. */
    static boolean path(WorldGenLevel level, int x, int z, int role, int surface, long id, BlockPos.MutableBlockPos at) {
        int top = groundTop(level, x, z, at);
        at.set(x, top, z);
        BlockState ground = level.getBlockState(at);
        String climate = climate(level, x, top, z);
        BlockState out;
        if (soil(ground)) {
            if (glacier(level, x, top, z, at)) return false;
            out = material(role, surface, climate, id, x, z);
        } else if (ground.is(Blocks.SAND) && climate.equals("arid") && RoadHash.unit(id ^ 0x5A4D, x, z) < 0.7) {
            // The native desert street on the sand of deserts and badlands only (code audit 01.12 M-2: smooth sandstone on
            // every beach and sandy river bank, always at the ends of bridges).
            out = Blocks.SMOOTH_SANDSTONE.defaultBlockState();
        } else return false;
        // Nothing solid on it (a log, a leaf, a pumpkin: a path under a full block turns to dirt, and a trunk would stand on
        // it); plants and snow layers on it go, the upper half of a tall plant with them.
        at.set(x, top + 1, z);
        BlockState above = level.getBlockState(at);
        if (!above.isAir() && (!above.getFluidState().isEmpty() || above.is(BlockTags.LOGS) || !above.getCollisionShape(level, at).isEmpty() && !above.is(Blocks.SNOW))) return false;
        for (int y = top + 1; y <= top + 4; y++) {
            at.set(x, y, z);
            BlockState s = level.getBlockState(at);
            if (s.isAir() || !s.getFluidState().isEmpty() || (!s.getCollisionShape(level, at).isEmpty() && !s.is(Blocks.SNOW))) break;
            if (s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS)) break;
            level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
        }
        at.set(x, top, z);
        level.setBlock(at, out, 2);
        return true;
    }
    static boolean soil(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.PODZOL) || s.is(Blocks.ROOTED_DIRT)
                || s.is(Blocks.MYCELIUM) || s.is(Blocks.MUD) || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.PALE_MOSS_BLOCK) || s.is(Blocks.SNOW_BLOCK);
    }
    /** Whether the snow of a column lies on the ice of a glacier (GlacialSurface): no path is painted on a glacier. */
    private static boolean glacier(WorldGenLevel level, int x, int top, int z, BlockPos.MutableBlockPos at) {
        if (!level.getBlockState(at.set(x, top, z)).is(Blocks.SNOW_BLOCK)) return false;
        for (int y = top - 1; y >= top - 8; y--) {
            BlockState s = level.getBlockState(at.set(x, y, z));
            if (s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)) return true;
            if (!s.is(Blocks.SNOW_BLOCK)) return false;
        }
        return false;
    }

    /** The land of a column for the mix of path blocks: arid (deserts, badlands), dry (savanna), conifer (taiga, groves),
     * forest, cold (snow, ice, peaks and slopes) or open. */
    private static String climate(WorldGenLevel level, int x, int y, int z) {
        String id = level.getBiome(x, y, z).unwrapKey().map(k -> k.identifier().getPath()).orElse("plains");
        // The land biomes of the mod by their kind of ground (Gemini code audit of c3dd6c0b, C-13: all were "open").
        if (id.equals("salt_flat") || id.equals("semi_desert")) return "arid";
        if (id.equals("arid_highlands") || id.equals("dry_woodland")) return "dry";
        if (id.equals("mire")) return "conifer";
        if (id.equals("alpine_heath")) return "cold";
        if (id.contains("desert") || id.contains("badlands")) return "arid";
        if (id.contains("savanna")) return "dry";
        if (id.contains("taiga") || id.contains("grove")) return "conifer";
        if (id.contains("forest") || id.contains("jungle") || id.contains("cherry") || id.contains("pale_garden") || id.contains("swamp")) return "forest";
        if (id.contains("snowy") || id.contains("frozen") || id.contains("ice") || id.contains("peaks") || id.contains("slopes")) return "cold";
        return "open";
    }
    /** Shares of value noise (RoadHash.noise2) below a threshold: {share, threshold} - the noise is not uniform. */
    private static final double[][] SHARE = {{0, 0}, {0.02, 0.095}, {0.05, 0.149}, {0.08, 0.189}, {0.10, 0.211}, {0.15, 0.259},
            {0.20, 0.301}, {0.25, 0.338}, {0.30, 0.372}, {0.40, 0.439}, {0.50, 0.501}, {1, 1}};
    /** The noise threshold under which about the given share of columns falls. */
    static double threshold(double share) {
        for (int k = 1; k < SHARE.length; k++)
            if (share <= SHARE[k][0]) {
                double t = (share - SHARE[k - 1][0]) / (SHARE[k][0] - SHARE[k - 1][0]);
                return SHARE[k - 1][1] + (SHARE[k][1] - SHARE[k - 1][1]) * t;
            }
        return 1;
    }
    /** The block of a painted column: dirt path, gravel in stony patches across the whole path, and at the edges patches of
     * coarse dirt, podzol (taiga), rooted dirt (forest) or mud (by the water). Only blocks of the native game; on the axis
     * only those no tree or plant takes root in (dirt path, gravel). Pure function of the road, the column and its land. */
    static BlockState material(int role, int surface, String climate, long id, int x, int z) {
        boolean steep = (surface & RoadLine.STEEP) != 0, wet = (surface & RoadLine.WET) != 0, edge = role == EDGE;
        double gravel = switch (climate) { case "cold" -> 0.08; case "arid", "dry" -> 0.05; case "conifer", "forest" -> 0.03; default -> 0.04; }
                + (steep ? 0.12 : 0);
        if (RoadHash.noise2(id ^ 0x6A11L, x / 6.0, z / 6.0) < threshold(gravel)) return Blocks.GRAVEL.defaultBlockState();
        if (role == AXIS) return Blocks.DIRT_PATH.defaultBlockState();
        if (wet && RoadHash.noise2(id ^ 0x3D17L, x / 4.0, z / 4.0) < threshold(edge ? 0.45 : 0.25)) return Blocks.MUD.defaultBlockState();
        double coarse = switch (climate) { case "arid", "dry" -> edge ? 0.35 : 0.20; case "cold" -> edge ? 0.15 : 0.08;
                case "conifer" -> edge ? 0.12 : 0.06; case "forest" -> edge ? 0.15 : 0.08; default -> edge ? 0.22 : 0.10; } + (steep ? 0.08 : 0);
        double other = switch (climate) { case "conifer" -> edge ? 0.25 : 0.10; case "forest" -> edge ? 0.15 : 0.06; default -> 0; };
        // Ragged at the fringe: the patch noise with a column's own share.
        double v = RoadHash.noise2(id ^ 0x7731L, x / 3.5, z / 3.5);
        if (edge) v = 0.7 * v + 0.3 * RoadHash.unit(id ^ 0x7732L, x, z);
        if (v < threshold(coarse)) return Blocks.COARSE_DIRT.defaultBlockState();
        if (v < threshold(coarse + other)) return (climate.equals("conifer") ? Blocks.PODZOL : Blocks.ROOTED_DIRT).defaultBlockState();
        return Blocks.DIRT_PATH.defaultBlockState();
    }
    /** Whether a bridge block may go where this block is: air, water, plants, leaves and other replaceable blocks (a
     * neighbour's decoration put leaves and flowers there when it came first: code audit 01.12 V-4); never lava. */
    private static boolean open(BlockState s) {
        if (s.is(Blocks.LAVA) || s.getFluidState().is(FluidTags.LAVA)) return false;
        return s.isAir() || s.is(Blocks.WATER)
                || (!s.hasProperty(BlockStateProperties.WATERLOGGED) && s.getFluidState().is(FluidTags.WATER))
                || s.canBeReplaced() || s.is(BlockTags.LEAVES)
                || s.is(BlockTags.REPLACEABLE_BY_TREES) || s.is(BlockTags.FLOWERS) || s.is(BlockTags.SAPLINGS) || s.is(Blocks.SNOW);
    }
    static boolean pierVoid(BlockState state) {
        return state.is(Blocks.ICE) || state.is(Blocks.FROSTED_ICE)
                || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE)
                || state.is(BlockTags.LEAVES) || state.is(BlockTags.REPLACEABLE_BY_TREES)
                || !state.hasProperty(BlockStateProperties.WATERLOGGED) && open(state);
    }
    private static Direction along(Bridge br, int dir) {
        return br.alongX ? (dir > 0 ? Direction.EAST : Direction.WEST) : (dir > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    private static boolean bridgeBlock(WorldGenLevel level, Bridge br, Materials m, int x, int y, int z, int role, int variant, int dir, int links,
                                       BlockPos.MutableBlockPos at) {
        if (y <= level.getMinY() || y >= level.getMaxY()) return false;
        boolean stone = br.type == Bridge.Type.STONE;
        boolean aged = variant == Bridge.AGED;
        switch (role) {
            case Bridge.APPROACH -> { return path(level, x, z, AXIS, 0, br.seed, at); }
            case Bridge.PILLAR, Bridge.POST_UNDER -> {
                BlockState s = role == Bridge.POST_UNDER ? m.fence().defaultBlockState()
                        : stone ? (aged ? m.agedStone() : m.stone()).defaultBlockState()
                        : m.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
                boolean any = false;
                // Only commit a continuous pier. A frozen surface is not the bed:
                // follow the column through the ice and water to a load-bearing face.
                int bed = y;
                while (bed > level.getMinY() && pierVoid(level.getBlockState(at.set(x,bed,z)))) bed--;
                var foundation = level.getBlockState(at.set(x,bed,z));
                if (pierVoid(foundation) || !foundation.isFaceSturdy(level, at, Direction.UP)) return false;
                for (int yy = y; yy > bed; yy--) {
                    at.set(x, yy, z);
                    BlockState here = level.getBlockState(at);
                    BlockState put = s;
                    if (put.hasProperty(BlockStateProperties.WATERLOGGED)) put = put.setValue(BlockStateProperties.WATERLOGGED, here.getFluidState().is(FluidTags.WATER));
                    level.setBlock(at, put, 2);
                    any = true;
                }
                return any;
            }
            case Bridge.RUBBLE -> {
                for (int yy = y, n = 0; yy > level.getMinY() && n < 24; yy--, n++) {
                    at.set(x, yy - 1, z);
                    if (open(level.getBlockState(at))) continue;
                    at.set(x, yy, z);
                    if (!level.getBlockState(at).getFluidState().is(FluidTags.WATER)) return false;
                    level.setBlock(at, m.agedStone().defaultBlockState(), 2);
                    return true;
                }
                return false;
            }
            case Bridge.STEP -> {
                at.set(x, y, z);
                if (!open(level.getBlockState(at))) return false;
                Block b = aged ? Blocks.MOSSY_COBBLESTONE : RoadHash.unit(br.seed, x, z) < 0.5 ? Blocks.COBBLESTONE : Blocks.STONE;
                level.setBlock(at, b.defaultBlockState(), 2);
                // On the bed: fill one block of water below a stone.
                at.set(x, y - 1, z);
                if (level.getBlockState(at).getFluidState().is(FluidTags.WATER)) {
                    at.set(x, y - 2, z);
                    if (!open(level.getBlockState(at))) { at.set(x, y - 1, z); level.setBlock(at, b.defaultBlockState(), 2); }
                }
                return true;
            }
            default -> { }
        }
        at.set(x, y, z);
        BlockState here = level.getBlockState(at);
        // Ramps on land may replace the ground top (a stair up is cut into the edge of a high bank); everything else
        // stands in air or water.
        boolean onLand = role == Bridge.SUPPORT || role == Bridge.DECK || role == Bridge.STAIR;
        if (!open(here) && !(onLand && soil(here))) return false;
        boolean water = here.getFluidState().is(FluidTags.WATER);
        BlockState s = switch (role) {
            case Bridge.DECK -> variant == Bridge.SLAB ? (stone ? m.stoneSlab() : m.slab()).defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM)
                    : stone ? (aged ? m.agedStone() : m.stone()).defaultBlockState() : m.planks().defaultBlockState();
            case Bridge.SUPPORT -> stone ? (aged ? m.agedStone() : m.stone()).defaultBlockState() : m.planks().defaultBlockState();
            case Bridge.STAIR -> (stone ? (aged ? m.agedStairs() : m.stoneStairs()) : m.stairs()).defaultBlockState()
                    .setValue(StairBlock.FACING, along(br, dir)).setValue(StairBlock.HALF, Half.BOTTOM);
            case Bridge.ARCH -> (aged ? m.agedStairs() : m.stoneStairs()).defaultBlockState()
                    .setValue(StairBlock.FACING, along(br, dir)).setValue(StairBlock.HALF, Half.TOP);
            case Bridge.LOG -> m.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS, br.alongX ? Direction.Axis.X : Direction.Axis.Z);
            case Bridge.BEAM -> m.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS, br.alongX ? Direction.Axis.Z : Direction.Axis.X);
            case Bridge.RAIL -> stone ? wall(br, aged ? m.agedWall() : m.wall(), links) : fence(br, m.fence(), links);
            default -> null;
        };
        if (s == null) return false;
        if (s.hasProperty(BlockStateProperties.WATERLOGGED)) s = s.setValue(BlockStateProperties.WATERLOGGED, water);
        level.setBlock(at, s, 2);
        return true;
    }
    private static BlockState fence(Bridge br, Block fence, int links) {
        BlockState s = fence.defaultBlockState();
        boolean minus = (links & Bridge.LINK_MINUS) != 0, plus = (links & Bridge.LINK_PLUS) != 0;
        if (br.alongX) s = s.setValue(CrossCollisionBlock.WEST, minus).setValue(CrossCollisionBlock.EAST, plus);
        else s = s.setValue(CrossCollisionBlock.NORTH, minus).setValue(CrossCollisionBlock.SOUTH, plus);
        return s;
    }
    private static final Direction[] RAIL_DIRS = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};

    /** Reconciles bridge wall/fence connections against actual adjacent blocks (stairs, deck, pillars, terrain) and
     * planned cross-chunk bridge blocks so cobblestone/brick walls match Minecraft's updateShape rules in every direction
     * while strictly writing only inside the current chunk. */
    private static void reconcileBridgeRails(WorldGenLevel level, RoadNetwork.Road road, Bridge br, Materials m,
                                             int x0, int z0, java.util.List<int[]> rails, BlockPos.MutableBlockPos at) {
        BlockPos.MutableBlockPos nbPos = new BlockPos.MutableBlockPos();
        var random = level.getRandom();
        for (int[] pos : rails) {
            int x = pos[0], y = pos[1], z = pos[2];
            at.set(x, y, z);
            BlockState cur = level.getBlockState(at);
            if (!(cur.getBlock() instanceof WallBlock) && !(cur.getBlock() instanceof CrossCollisionBlock)) continue;
            BlockState updated = cur;
            for (Direction d : RAIL_DIRS) {
                int nx = x + d.getStepX(), ny = y + d.getStepY(), nz = z + d.getStepZ();
                nbPos.set(nx, ny, nz);
                BlockState nb = level.getBlockState(nbPos);
                if (nb.isAir() && d != Direction.UP && (nx < x0 || nx > x0 + 15 || nz < z0 || nz > z0 + 15)
                        && br.contains(nx, nz) && !road.inVillage(nx, nz)) {
                    BlockState planned = plannedBridgeBlock(br, m, nx, ny, nz);
                    if (planned != null) nb = planned;
                }
                updated = updated.updateShape(level, level, at, d, nbPos, nb, random);
            }
            if (!updated.equals(cur)) {
                level.setBlock(at, updated, 2);
            }
        }
    }

    /** Pure preview of the bridge block planned at (x, y, z) for cross-chunk rail reconciliation (no world writes). */
    private static BlockState plannedBridgeBlock(Bridge br, Materials m, int x, int y, int z) {
        BlockState[] out = new BlockState[1];
        boolean stone = br.type == Bridge.Type.STONE;
        br.column(x, z, (yy, role, variant, dir, links) -> {
            if (yy != y) return;
            boolean aged = variant == Bridge.AGED;
            out[0] = switch (role) {
                case Bridge.DECK -> variant == Bridge.SLAB ? (stone ? m.stoneSlab() : m.slab()).defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM)
                        : stone ? (aged ? m.agedStone() : m.stone()).defaultBlockState() : m.planks().defaultBlockState();
                case Bridge.SUPPORT -> stone ? (aged ? m.agedStone() : m.stone()).defaultBlockState() : m.planks().defaultBlockState();
                case Bridge.STAIR -> (stone ? (aged ? m.agedStairs() : m.stoneStairs()) : m.stairs()).defaultBlockState()
                        .setValue(StairBlock.FACING, along(br, dir)).setValue(StairBlock.HALF, Half.BOTTOM);
                case Bridge.ARCH -> (aged ? m.agedStairs() : m.stoneStairs()).defaultBlockState()
                        .setValue(StairBlock.FACING, along(br, dir)).setValue(StairBlock.HALF, Half.TOP);
                case Bridge.LOG -> m.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS, br.alongX ? Direction.Axis.X : Direction.Axis.Z);
                case Bridge.BEAM -> m.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS, br.alongX ? Direction.Axis.Z : Direction.Axis.X);
                case Bridge.RAIL -> stone ? wall(br, aged ? m.agedWall() : m.wall(), links) : fence(br, m.fence(), links);
                case Bridge.PILLAR -> stone ? (aged ? m.agedStone() : m.stone()).defaultBlockState()
                        : m.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
                case Bridge.POST_UNDER -> m.fence().defaultBlockState();
                default -> null;
            };
        });
        return out[0];
    }

    private static BlockState wall(Bridge br, Block wall, int links) {
        BlockState s = wall.defaultBlockState();
        boolean minus = (links & Bridge.LINK_MINUS) != 0, plus = (links & Bridge.LINK_PLUS) != 0;
        WallSide m = minus ? WallSide.LOW : WallSide.NONE, p = plus ? WallSide.LOW : WallSide.NONE;
        if (br.alongX) s = s.setValue(WallBlock.WEST, m).setValue(WallBlock.EAST, p);
        else s = s.setValue(WallBlock.NORTH, m).setValue(WallBlock.SOUTH, p);
        return s.setValue(WallBlock.UP, (links & Bridge.LINK_POST) != 0 || !(minus && plus));
    }
}

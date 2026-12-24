package dev.freshgenerator.underground;

import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Check the terrain at the end of decoration in a new chunk. Only edit the owning protochunk. */
public final class TerrainSupport {
    private TerrainSupport() {}
    private static final Direction[] FACES = Direction.values();
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final int MAX_FRAGMENT = 8;
    private static final int SEA = HydroModel.SEA_WATER;

    private static boolean brick(BlockState s) {
        return s.is(Blocks.DEEPSLATE_BRICKS) || s.is(Blocks.CRACKED_DEEPSLATE_BRICKS);
    }

    private static boolean abutment(BlockState s) {
        // The neighbouring cave can dress its backing rock between the two
        // owners' passes. The host stays solid. Its hanging tip carries no load.
        return rock(s) || s.is(Blocks.DRIPSTONE_BLOCK);
    }

    private static boolean foundation(BlockState s) {
        return rock(s) || s.is(Blocks.DEEPSLATE_TILES) || s.is(Blocks.CRACKED_DEEPSLATE_TILES)
                || s.is(Blocks.SCULK);
    }

    private static boolean rock(BlockState s) {
        return s.is(Blocks.DEEPSLATE) || s.is(Blocks.BASALT) || s.is(BlockTags.TERRACOTTA)
                || brick(s) || s.is(Blocks.STONE) || s.is(Blocks.TUFF)
                || s.is(Blocks.GRANITE) || s.is(Blocks.DIORITE) || s.is(Blocks.ANDESITE);
    }

    private static boolean unbraced(BlockState s) {
        // A vein on the side of a ruin can spread before or after decoration.
        return open(s) || s.is(Blocks.SCULK_VEIN);
    }

    private static boolean cold(BlockState s) {
        return s.is(BlockTags.ICE) || s.is(BlockTags.SNOW);
    }

    private static boolean open(BlockState s) {
        return s.isAir() || s.is(Blocks.WATER) || s.is(Blocks.LAVA);
    }

    private static boolean source(BlockState s) {
        return s.is(Blocks.WATER) && s.getFluidState().isSource();
    }

    /**
     * A badlands mine cuts two rows completely and only part of its roof.
     * Where the passage breaks out at the surface, adjacent pieces may carve
     * the apparent abutment after our chunk finishes. Open the unbraced,
     * one-block skin while placing the corridor. Never fill the headroom.
     */
    public static void openCut(WorldGenLevel level, BoundingBox tunnel, BoundingBox clip) {
        int y = tunnel.maxY();
        if (y < clip.minY() || y > clip.maxY() || tunnel.getYSpan() != 3) return;
        int maxX = Math.min(tunnel.maxX(), clip.maxX()), maxZ = Math.min(tunnel.maxZ(), clip.maxZ());
        var pos = new BlockPos.MutableBlockPos();
        for (int x = Math.max(tunnel.minX(), clip.minX()); x <= maxX; x++)
            for (int z = Math.max(tunnel.minZ(), clip.minZ()); z <= maxZ; z++) {
                if (level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) != y + 1) continue;
                pos.set(x, y, z);
                if (!level.getBlockState(pos).is(BlockTags.TERRACOTTA)) continue;
                if (!level.getBlockState(pos.below()).is(Blocks.CAVE_AIR)) continue;
                // Preserve the rock rib at the side of a cutting if seated on
                // the unexcavated wall. Ignore the ends of the next piece.
                Direction side = outerWall(tunnel, x, z);
                if (side != null) {
                    var q = pos.relative(side);
                    if (rock(level.getBlockState(q)) && rock(level.getBlockState(q.below()))) continue;
                }
                level.setBlock(pos, Blocks.CAVE_AIR.defaultBlockState(), 2);
            }
    }

    private static Direction outerWall(BoundingBox b, int x, int z) {
        if (b.getXSpan() == 3) return x == b.minX() ? Direction.WEST : x == b.maxX() ? Direction.EAST : null;
        return z == b.minZ() ? Direction.NORTH : z == b.maxZ() ? Direction.SOUTH : null;
    }

    /** Test exposed one-block ceilings before converting the host rock into
     * dripstone. A hanging tip is a load, not a new attachment to the cave. */
    static boolean unsupportedCeiling(LevelReader level, ChunkAccess owner, BlockPos p) {
        if (!rock(owner.getBlockState(p)) || !open(owner.getBlockState(p.above()))) return false;
        return new Scan(level, owner).isolated(p);
    }

    private static final class Scan {
        final LevelReader region;
        final ChunkAccess owner;
        final int cx, cz;
        final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        final Set<BlockPos> seen = new HashSet<>();
        final List<BlockPos> part = new ArrayList<>(MAX_FRAGMENT);
        final List<Change> writes = new ArrayList<>();

        Scan(LevelReader region, ChunkAccess owner) {
            this.region = region;
            this.owner = owner;
            cx = owner.getPos().x();
            cz = owner.getPos().z();
        }

        boolean local(BlockPos p) { return p.getX() >> 4 == cx && p.getZ() >> 4 == cz; }
        BlockState at(BlockPos p) { return local(p) ? owner.getBlockState(p) : region.getBlockState(p); }
        BlockState beside(BlockPos p, Direction d) { return at(probe.setWithOffset(p, d)); }

        boolean isolated(BlockPos start) {
            // Every detached component has an exposed underside. Reject connected
            // floors and ceilings before allocating a search.
            if (!unbraced(beside(start, Direction.DOWN)) || seen.contains(start)) return false;
            int adjacent = 0;
            for (Direction side : SIDES) if (!unbraced(beside(start, side))) adjacent++;
            if (adjacent == 4) return false;
            part.clear();
            part.add(start.immutable());
            for (int i = 0; i < part.size(); i++) {
                BlockPos pos = part.get(i);
                for (Direction face : FACES) {
                    var s = beside(pos, face);
                    if (unbraced(s) || part.contains(probe)) continue;
                    if (!rock(s) || part.size() == MAX_FRAGMENT) return false;
                    part.add(probe.immutable());
                }
            }
            // Preserve arches, dripstone, hanging roots and diagonal abutments.
            for (BlockPos p : part) for (int i = -1; i <= 1; i++)
                for (int j = -1; j <= 1; j++) for (int k = -1; k <= 1; k++) {
                    var s = at(probe.setWithOffset(p, i, j, k));
                    if (!unbraced(s) && !part.contains(probe)) return false;
                }
            return true;
        }

        void fragment(BlockPos start) {
            if (!isolated(start)) return;
            boolean masonry = false;
            for (BlockPos p : part) if (brick(at(p))) masonry = true;
            seen.addAll(part);
            // Restore a short vertical neck to a floor or ceiling only.
            // A lateral bridge can join two thin ends into one long, hanging
            // needle even when the rock beyond the gap reaches the wall.
            int span = masonry ? 12 : 2;
            BlockPos best = null;
            Direction dir = Direction.DOWN;
            for (BlockPos p : part) for (Direction face : FACES) {
                if (face.getAxis().isHorizontal() || (masonry && face != Direction.DOWN)) continue;
                for (int n = 1; n <= span + 1; n++) {
                    var q = p.relative(face, n);
                    var s = at(q);
                    if (part.contains(q) || s.is(Blocks.LAVA)) break;
                    if (open(s) || masonry && s.is(Blocks.SCULK_VEIN) && s.getFluidState().isEmpty()) continue;
                    if (part.contains(q.relative(face))) break;
                    // Ruined masonry can rest on the tiled base of the same
                    // structure. Sculk spread may have replaced either block.
                    if (masonry ? foundation(s) && foundation(at(q.below()))
                            : abutment(s) && abutment(at(q.relative(face)))) {
                        span = n - 1;
                        best = p;
                        dir = face;
                    }
                    break;
                }
            }
            if (best != null) {
                if (!local(best)) return;
                var stone = masonry ? Blocks.DEEPSLATE_BRICKS.defaultBlockState() : at(best);
                for (int n = 1; n <= span; n++) writes.add(new Change(best.relative(dir, n), stone));
            } else if (!masonry) {
                // Refuse the entire change before queuing any partial edits.
                for (BlockPos p : part) {
                    for (Direction face : FACES) {
                        BlockState s = beside(p, face);
                        if (s.is(Blocks.LAVA) || s.is(Blocks.SCULK_VEIN)) return;
                    }
                }
                for (BlockPos p : part) {
                    if (!local(p)) continue;
                    int wet = 0, dry = 0;
                    for (Direction face : FACES) {
                        var s = beside(p, face);
                        if (source(s)) wet++;
                        if (s.isAir()) dry++;
                    }
                    writes.add(new Change(p, (wet > 0 && dry == 0 ? Blocks.WATER : Blocks.AIR).defaultBlockState()));
                }
            }
        }

        /**
         * A lower mineshaft can remove the bed of a previously placed track.
         * Span a short gap to a sound bank without taking up either passage.
         * If no such bank exists, leave a break in the abandoned rail.
         */
        void rail(BlockPos track) {
            var bed = track.below();
            var state = at(bed);
            if (!state.is(Blocks.CAVE_AIR) && !state.is(BlockTags.TERRACOTTA)) return;
            if (!at(bed.below()).isAir() || !at(bed.below(2)).isAir()) {
                // Inserting a plank here would close the lower tunnel.
                if (state.isAir()) writes.add(new Change(track.immutable(), Blocks.CAVE_AIR.defaultBlockState()));
                return;
            }
            if (!state.isAir()) {
                for (Direction side : SIDES) if (!beside(bed, side).isAir()) return;
            }
            // Never anchor to another planned or unsupported track.
            for (int length = 1; length <= 2; length++) {
                for (Direction side : SIDES) {
                    var q = bed.relative(side, length);
                    var base = at(q);
                    if (!base.is(BlockTags.TERRACOTTA) && !base.is(BlockTags.PLANKS)) continue;
                    if (!local(q) || !rock(at(q.below())) && !rock(at(q.relative(side)))) continue;
                    var middle = bed.relative(side);
                    if (length == 2 && (!local(middle) || !at(middle).is(Blocks.CAVE_AIR)
                            || !at(middle.below()).isAir() || !at(middle.below(2)).isAir())) continue;
                    var wood = base.is(BlockTags.PLANKS) ? base : Blocks.DARK_OAK_PLANKS.defaultBlockState();
                    if (state.isAir()) writes.add(new Change(bed, wood));
                    if (length == 2) writes.add(new Change(middle, wood));
                    return;
                }
            }
            writes.add(new Change(track.immutable(), Blocks.CAVE_AIR.defaultBlockState()));
            if (!state.isAir()) writes.add(new Change(bed, Blocks.CAVE_AIR.defaultBlockState()));
        }

        /** Preserve findBlocks' bottom-up Y/Z/X order, including the order of queued writes.
         * Rock can only start a fragment above an unbraced cell. A section with none is
         * connected throughout, even at its bottom face. In mixed rock sections the first
         * row still needs isolated()'s cross-section lookup. Snow, ice and rails have their
         * own rules and must also be visited on solid ground. */
        void terrain(BlockPos.MutableBlockPos pos) {
            var sections = owner.getSections();
            for (int i = 0; i < sections.length; i++) {
                var section = sections[i];
                if (section.hasOnlyAir()) continue;
                int base = owner.getSectionYFromSectionIndex(i) << 4;
                boolean special = section.maybeHas(s -> cold(s) || s.is(Blocks.RAIL));
                if (!special && (!section.maybeHas(TerrainSupport::rock)
                        || !section.maybeHas(TerrainSupport::unbraced))) continue;
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    if (!special && y > 0 && !unbraced(section.getBlockState(x, y - 1, z))) continue;
                    BlockState state = section.getBlockState(x, y, z);
                    if (state.isAir()) continue;
                    check(pos.set((cx << 4) + x, base + y, (cz << 4) + z), state);
                }
            }
        }

        void check(BlockPos p, BlockState s) {
            if (s.is(Blocks.RAIL)) {
                rail(p);
            } else if (rock(s)) {
                fragment(p);
            } else if (cold(s)) {
                // A mobile cover cannot be the retaining lip of a high source.
                if (s.is(BlockTags.SNOW) && p.getY() > SEA && !open(beside(p, Direction.DOWN))) {
                    for (Direction d : SIDES) if (source(beside(p,d))
                            && open(at(p.relative(d.getOpposite()).below()))) {
                        writes.add(new Change(p.immutable(), Blocks.ANDESITE.defaultBlockState()));
                        return;
                    }
                }
                for (Direction d : FACES) {
                    var hot = beside(p,d);
                    if (hot.is(Blocks.MAGMA_BLOCK) || hot.is(Blocks.LAVA)) {
                        writes.add(new Change(p.immutable(), (s.is(Blocks.SNOW) ? Blocks.AIR : Blocks.BASALT).defaultBlockState()));
                        return;
                    }
                }
            }
        }

        void strand(BlockPos p) {
            var s = owner.getBlockState(p);
            if (source(s)) {
                for (Direction side : SIDES) {
                    var q = p.relative(side);
                    var other = at(q);
                    if (!(other.isAir() || other.is(Blocks.SHORT_GRASS))) continue;
                    if (!open(at(q.below())) && at(q.above()).isAir()) {
                        owner.markPosForPostProcessing(p.immutable());
                        break;
                    }
                }
                return;
            }
            if (!s.isAir() && !s.is(Blocks.SHORT_GRASS)) return;
            var floor = beside(p,Direction.DOWN);
            if (!floor.is(BlockTags.SAND) && !floor.is(Blocks.GRAVEL) && !floor.is(Blocks.DIRT)
                    && !floor.is(Blocks.GRASS_BLOCK)) return;
            if (!beside(p,Direction.UP).isAir()) return;
            for (Direction d : SIDES) {
                var q = p.relative(d);
                if (!source(at(q)) || !source(at(q.relative(d))) && !source(at(q.below()))) continue;
                // Only shallow, exposed notches beside an established water body.
                // Let the normal fluid tick decide which cells become sources.
                var water = Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 1);
                BlockPos notch = p.immutable();
                writes.add(new Change(notch, water));
                owner.markPosForPostProcessing(notch);
                return;
            }
        }
    }

    private record Change(BlockPos pos, BlockState state) {}

    /**
     * Neighbouring features can still place gravel across the chunk edge after
     * our FEATURES task. At LIGHT they have all finished. Only swap the bottom
     * of shallow lenses for equally opaque stone, in the owning protochunk.
     * Never fill a cave or change the height, light or fluid in the column.
     */
    public static void braceGravel(ChunkAccess owner) {
        int x0 = owner.getPos().getMinBlockX(), z0 = owner.getPos().getMinBlockZ();
        var sections = owner.getSections();
        var pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < sections.length; i++) {
            int base = owner.getSectionYFromSectionIndex(i) << 4;
            var section = sections[i];
            if (base + 15 < SEA - 12 || section.hasOnlyAir()
                    || !section.maybeHas(s -> s.is(Blocks.GRAVEL))) continue;
            // A lens starting at local Y=0 may span two sections.
            int end = section.maybeHas(s -> s.is(Blocks.CAVE_AIR)) ? 16 : 1;
            for (int y = Math.max(0, SEA - 12 - base); y < end; y++) {
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    if (!section.getBlockState(x, y, z).is(Blocks.GRAVEL)) continue;
                    if (!owner.getBlockState(pos.set(x0 + x, base + y - 1, z0 + z)).is(Blocks.CAVE_AIR)) continue;
                    for (int dy = 1; dy <= 12; dy++) {
                        var above = owner.getBlockState(pos.setY(base + y + dy));
                        if (above.is(Blocks.CAVE_AIR) || above.is(Blocks.LAVA)) break;
                        if (above.is(Blocks.AIR) || above.is(BlockTags.LEAVES)) {
                            owner.setBlockState(pos.setY(base + y), Blocks.STONE.defaultBlockState(), 2);
                            break;
                        }
                    }
                }
            }
        }
    }

    public static void finish(LevelReader region, ChunkAccess owner) {
        dev.freshgenerator.village.VillagePassages.finish(owner);
        Scan scan = new Scan(region, owner);
        var pos = new BlockPos.MutableBlockPos();
        scan.terrain(pos);
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++)
            scan.strand(pos.set((scan.cx << 4) + x, SEA, (scan.cz << 4) + z));
        for (Change c : scan.writes) owner.setBlockState(c.pos, c.state, 2);
    }
}

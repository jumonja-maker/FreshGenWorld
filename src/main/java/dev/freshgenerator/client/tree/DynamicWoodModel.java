package dev.freshgenerator.client.tree;

import dev.freshgenerator.tree.DynamicBranchBlock;
import dev.freshgenerator.tree.DynamicSurfaceRootBlock;
import dev.freshgenerator.tree.WoodFamily;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.Mesh;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableMesh;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadAtlas;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.ModelDebugName;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Neighbor-aware dynamic wood & surface-root block model:
 * - Renders axial tapering trunk and bough segments (r = 2..8, across Y, X, and Z) as full-block 16-pixel
 *   continuous conical frustums (splitting cleanly past any lateral fork or root collar) so trunks and limbs
 *   taper as smooth continuous cones rather than stepped cylindrical "telescopic batons".
 * - Merges straight unbroken trunk and branch segments into single 4-quad 16-pixel axial prisms so Sodium
 *   assigns directional face buckets (50% CPU backface culling in main & shadow passes) with -67% quad count.
 * - Pre-bakes and caches immutable FRAPI Meshes per (WoodFamily, stripped, isRoot) topology + cull mask, and
 *   bakes opaque log UVs in O(1) without scanning NativeImage pixels on chunk-builder threads.
 * - Flares elbow bends and sympodial multi-branch forks with watertight coplanar frustums while letting thin
 *   minor twigs exit thicker trunks at min(ownR, neighborR) without fat T-stubs.
 * - Bridges grounded deadwood butts (y = 0..2r+1) cleanly into lifted fallen-log segments (y = 8-r..8+r)
 *   with zero underside flaps or open hollow seams, and hugs hillside vertical root steps flush against earth banks.
 */
final class DynamicWoodModel extends WrapperBlockStateModel {
    private static final Direction[] DIRS = Direction.values(); // DOWN=0, UP=1, NORTH=2, SOUTH=3, WEST=4, EAST=5
    private static final Direction[] HORIZ_DIRS = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
    private static final int[] SOURCE_PRIORITY = {0, 1, 2, 3, 4, 5};
    private static final int[] CONE_AXIS_ORDER = {1, 0, 3, 2, 5, 4};
    private static final float INV16 = 1f / 16f;
    private static final float TIP_TOP = 15.984f; // 0.999f * 16f: avoids z-fighting with leaf top face
    private static final int MAX_MESH_CACHE_ENTRIES = 4096;
    private static final ThreadLocal<BlockPos.MutableBlockPos> CURSOR =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);
    @SuppressWarnings("unchecked")
    private static final Predicate<Direction>[] MASK_CULL_PREDICATES = new Predicate[64];
    static {
        for (int mask = 0; mask < 64; mask++) {
            final int m = mask;
            MASK_CULL_PREDICATES[mask] = d -> d != null && (m & (1 << d.ordinal())) != 0;
        }
    }

    /** Shared per-(family, stripped, isRoot) material & pre-baked FRAPI Mesh cache across all 1,024 BlockStates. */
    private static final class SharedVariant {
        final WoodFamily family;
        final boolean isRoot;
        final Material.Baked bark;
        final Material.Baked rings;
        final ConcurrentHashMap<Long, Mesh> meshCache = new ConcurrentHashMap<>(256);

        SharedVariant(WoodFamily family, boolean isRoot, Material.Baked bark, Material.Baked rings) {
            this.family = family;
            this.isRoot = isRoot;
            this.bark = bark;
            this.rings = rings;
        }
    }

    private final SharedVariant variant;

    private DynamicWoodModel(BlockStateModel wrapped, SharedVariant variant) {
        super(wrapped);
        this.variant = variant;
    }

    static DynamicWoodModel forTest(WoodFamily family, boolean isRoot, Material.Baked bark, Material.Baked rings) {
        return new DynamicWoodModel(null, new SharedVariant(family, isRoot, bark, rings));
    }

    static void register() {
        ModelLoadingPlugin.register(context -> {
            ConcurrentHashMap<Integer, SharedVariant> variants = new ConcurrentHashMap<>(36);
            context.modifyBlockModelAfterBake().register((model, ctx) -> {
                BlockState s = ctx.state();
                if (model == null || !(s.getBlock() instanceof DynamicBranchBlock b)) return model;
                boolean root = b instanceof DynamicSurfaceRootBlock;
                int vKey = (b.family().ordinal() << 2) | (b.stripped() ? 2 : 0) | (root ? 1 : 0);
                SharedVariant shared = variants.get(vKey);
                if (shared == null) {
                    String baseWood = b.family() == WoodFamily.AZALEA ? "oak" : b.family().id();
                    String skin = (b.stripped() ? "stripped_" : "") + baseWood;
                    ModelDebugName debug = () -> "freshgenerator:dynamic_wood/" + skin;
                    Material.Baked barkMat = ctx.baker().materials().get(
                            new Material(Identifier.withDefaultNamespace("block/" + skin + "_log")), debug);
                    Material.Baked ringMat = ctx.baker().materials().get(
                            new Material(Identifier.withDefaultNamespace("block/" + skin + "_log_top")), debug);
                    if (barkMat == null) barkMat = model.particleMaterial();
                    if (ringMat == null) ringMat = barkMat;
                    SharedVariant created = new SharedVariant(b.family(), root, barkMat, ringMat);
                    SharedVariant prev = variants.putIfAbsent(vKey, created);
                    shared = prev != null ? prev : created;
                }
                return new DynamicWoodModel(model, shared);
            });
        });
    }

    static int rootTopPx(int r) {
        return Math.min(16, 2 * r + 1);
    }

    public static boolean isLowGroundedRootState(BlockState s) {
        if (!(s.getBlock() instanceof DynamicSurfaceRootBlock r) || r.family() == WoodFamily.MANGROVE) return false;
        return s.getValue(DynamicBranchBlock.connection(Direction.DOWN))
                && !s.getValue(DynamicBranchBlock.connection(Direction.UP));
    }

    private boolean hasLeafTip(BlockAndTintGetter level, BlockPos pos, BlockPos.MutableBlockPos cursor) {
        int px = pos.getX(), py = pos.getY() + 1, pz = pos.getZ();
        BlockState leaf = level.getBlockState(cursor.set(px, py, pz));
        WoodFamily family = variant.family;
        boolean matching = leaf.is(family.leaves())
                || (family == WoodFamily.AZALEA && leaf.is(Blocks.FLOWERING_AZALEA_LEAVES))
                || (family == WoodFamily.POPLAR && (leaf.is(Blocks.ORANGE_POPLAR_LEAVES) || leaf.is(Blocks.RED_POPLAR_LEAVES)));
        if (!matching || leaf.getValue(LeavesBlock.PERSISTENT) || leaf.getValue(LeavesBlock.DISTANCE) != 1) return false;
        for (Direction side : HORIZ_DIRS) {
            BlockState support = level.getBlockState(cursor.set(px + side.getStepX(), py, pz + side.getStepZ()));
            if (support.getBlock() instanceof DynamicBranchBlock || support.is(BlockTags.PREVENTS_NEARBY_LEAF_DECAY)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Packs local connection topology into a single primitive long:
     * bits 0..23:  6 directions * 4 bits = conn[0..5] (0..8)
     * bits 24..27: ownR (1..8)
     * bits 28..33: 6 bits = mutualWoodSeam[0..5] (neighbor is connected wood covering the shared boundary)
     * bits 34..37: 4 bits = lowPeer[0..3] for NORTH..EAST (horizontal peer is low grounded surface root)
     * bits 38..41: 4 bits = liftedWoodPeer[0..3] for NORTH..EAST (horizontal peer is non-grounded centered wood, e.g. fallen log)
     * bits 42..44: 3 bits = hillsideWall (0 = none, 1..4 = NORTH..EAST earth bank behind a vertical hillside root step)
     * bit  45:     lowRoot (this block is a non-mangrove grounded/ledge-top surface root sitting on y=0..2r+1)
     * bit  46:     leafTip (r=1 terminal twig reaching into its capping leaf)
     */
    private long computeTopology(BlockAndTintGetter level, BlockPos pos, BlockState s) {
        int ownR = DynamicBranchBlock.radius(s);
        boolean isRoot = variant.isRoot;
        boolean lowRoot = isRoot && isLowGroundedRootState(s);
        long packed = ((long) ownR << 24) | (lowRoot ? (1L << 45) : 0L);

        int connCount = 0;
        int onlyDir = 0;
        BlockPos.MutableBlockPos cursor = CURSOR.get();
        for (int i = 0; i < 6; i++) {
            Direction d = DIRS[i];
            if (!s.getValue(DynamicBranchBlock.connection(d))) continue;
            connCount++;
            onlyDir = i;
            BlockState nb = level.getBlockState(cursor.setWithOffset(pos, d));
            int sr;
            boolean mutualWood = false;
            boolean lowPeer = false;
            boolean liftedPeer = false;
            if (nb.getBlock() instanceof DynamicBranchBlock) {
                int nbR = DynamicBranchBlock.radius(nb);
                sr = Math.min(ownR, nbR);
                mutualWood = nb.getValue(DynamicBranchBlock.connection(d.getOpposite()));
                if (i >= 2) {
                    if (isLowGroundedRootState(nb)) {
                        lowPeer = true;
                    } else if (!nb.getValue(DynamicBranchBlock.connection(Direction.DOWN))) {
                        liftedPeer = true;
                    }
                }
            } else {
                sr = ownR;
            }
            packed |= ((long) (sr & 15)) << (i * 4);
            if (mutualWood) packed |= 1L << (28 + i);
            if (lowPeer) packed |= 1L << (34 + (i - 2));
            if (liftedPeer) packed |= 1L << (38 + (i - 2));
        }

        // Detect hillside vertical root step hugging an earth ledge (covered from above by an overhanging lowRoot sleeve)
        if (isRoot && !lowRoot && variant.family != WoodFamily.MANGROVE && ownR <= 6
                && s.getValue(DynamicBranchBlock.connection(Direction.UP))
                && s.getValue(DynamicBranchBlock.connection(Direction.DOWN))) {
            BlockState above = level.getBlockState(cursor.setWithOffset(pos, Direction.UP));
            if (isLowGroundedRootState(above)) {
                for (int i = 2; i < 6; i++) {
                    Direction d = DIRS[i];
                    if (s.getValue(DynamicBranchBlock.connection(d))) continue;
                    if (!above.getValue(DynamicBranchBlock.connection(d))) continue;
                    cursor.setWithOffset(pos, d);
                    BlockState wall = level.getBlockState(cursor);
                    if (!(wall.getBlock() instanceof DynamicBranchBlock)
                            && wall.isFaceSturdy(level, cursor, d.getOpposite())) {
                        packed |= ((long) (i - 1)) << 42; // 1..4 -> NORTH..EAST
                        break;
                    }
                }
            }
        }

        if (!isRoot && ownR == 1 && connCount == 1 && onlyDir == 0 && hasLeafTip(level, pos, cursor)) {
            packed |= 1L << 46;
        }
        return packed;
    }

    private static int conn(long topo, int dir) {
        return (int) ((topo >>> (dir * 4)) & 15L);
    }

    private static boolean mutualWood(long topo, int dir) {
        return ((topo >>> (28 + dir)) & 1L) != 0L;
    }

    private static boolean lowPeer(long topo, int dir) {
        return dir >= 2 && ((topo >>> (34 + (dir - 2))) & 1L) != 0L;
    }

    private static boolean liftedWoodPeer(long topo, int dir) {
        return dir >= 2 && ((topo >>> (38 + (dir - 2))) & 1L) != 0L;
    }

    /** Only grounded vertical trunks/pillars (conn(DOWN) > 0) drop a horizontal collar to y = 0..2r+1;
     * lifted horizontal fallen-log segments (conn(DOWN) == 0) stay centered so sleeves never drop below their core. */
    private static boolean groundedCollar(long topo, int dir) {
        return dir >= 2 && conn(topo, 0) > 0 && lowPeer(topo, dir);
    }

    private static int hillsideWallDir(long topo) {
        int code = (int) ((topo >>> 42) & 7L);
        return (code >= 1 && code <= 4) ? (code + 1) : -1;
    }

    /** Computes the 6-bit mask of boundary faces that could actually carry a non-null cullFace for this topology. */
    private static int relevantBoundaryFacesMask(long topo) {
        int ownR = (int) ((topo >>> 24) & 15L);
        if (ownR == 8) return 0b111111;
        int mask = 0;
        boolean lowRoot = ((topo >>> 45) & 1L) != 0L;
        if (lowRoot) {
            mask |= 1; // DOWN face rests on y = 0
            for (int i = 2; i < 6; i++) {
                if (conn(topo, i) > 0) mask |= 1; // horizontal root sleeve undersides also rest on y = 0
            }
        }
        int wallDir = hillsideWallDir(topo);
        if (wallDir >= 2) {
            mask |= (1 << 0) | (1 << 1) | (1 << wallDir);
        }
        for (int i = 0; i < 6; i++) {
            if (conn(topo, i) > 0 && !mutualWood(topo, i)) {
                mask |= (1 << i);
                if (groundedCollar(topo, i)) mask |= 1;
            } else if (groundedCollar(topo, i)) {
                mask |= 1; // grounded collar bottom sits on y = 0
            }
        }
        return mask;
    }

    @Override
    public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState s, RandomSource random) {
        return computeTopology(level, pos, s);
    }

    @Override
    public void emitQuads(QuadEmitter out, BlockAndTintGetter level, BlockPos pos, BlockState s,
                          RandomSource random, Predicate<Direction> cull) {
        long topo = computeTopology(level, pos, s);
        Renderer renderer = Renderer.get();
        if (renderer == null) {
            emitFromTopology(out, topo, cull);
            return;
        }
        int culledMask = 0;
        if (cull != null) {
            int checkMask = relevantBoundaryFacesMask(topo);
            if (checkMask != 0) {
                for (int i = 0; i < 6; i++) {
                    if ((checkMask & (1 << i)) != 0 && cull.test(DIRS[i])) {
                        culledMask |= (1 << i);
                    }
                }
            }
        }
        long cacheKey = topo | ((long) culledMask << 48);
        ConcurrentHashMap<Long, Mesh> cache = variant.meshCache;
        Mesh mesh = cache.get(cacheKey);
        if (mesh == null) {
            MutableMesh mm = renderer.mutableMesh();
            emitFromTopology(mm.emitter(), topo, MASK_CULL_PREDICATES[culledMask]);
            mesh = mm.immutableCopy();
            if (cache.size() >= MAX_MESH_CACHE_ENTRIES) {
                cache.clear();
            }
            cache.put(cacheKey, mesh);
        }
        if (mesh.size() > 0) {
            mesh.outputTo(out);
        }
    }

    void emitFromTopology(QuadEmitter out, long topo, Predicate<Direction> cull) {
        int ownR = (int) ((topo >>> 24) & 15L);
        boolean lowRoot = ((topo >>> 45) & 1L) != 0L;
        boolean leafTip = ((topo >>> 46) & 1L) != 0L;

        if (lowRoot) {
            emitLowGroundedRoot(out, ownR, topo, cull);
            return;
        }
        int wallDir = hillsideWallDir(topo);
        if (wallDir >= 2) {
            emitHillsideVerticalRoot(out, ownR, topo, wallDir, cull);
            return;
        }
        emitCenteredWood(out, ownR, topo, leafTip, cull);
    }

    /**
     * Renders non-mangrove surface roots (down=true, up=false) flush on y = 0 .. min(16, 2*r+1).
     * When connecting horizontally to a lifted non-grounded wood block (such as a fallen deadwood trunk),
     * the horizontal sleeve bridges smoothly from [0..top] at the root core to [8-sr..8+sr] at the block edge.
     */
    private void emitLowGroundedRoot(QuadEmitter out, int ownR, long topo, Predicate<Direction> cull) {
        float lo = 8 - ownR;
        float hi = 8 + ownR;
        float top = rootTopPx(ownR);
        Material.Baked bark = variant.bark;

        int bestDir = -1, bestR = 0;
        int coveredSideMask = 0;
        for (int i = 2; i < 6; i++) {
            int c = conn(topo, i);
            if (c > 0) {
                coveredSideMask |= (1 << i);
                if (c > bestR) {
                    bestR = c;
                    bestDir = i;
                }
            }
        }
        Direction.Axis rootAxis = bestDir >= 0 ? DIRS[bestDir].getAxis() : Direction.Axis.Z;

        emitAxisBoxFace(out, Direction.UP, lo, 0, lo, hi, top, hi, rootAxis, bark, cull);
        int downSr = conn(topo, 0);
        if (!(mutualWood(topo, 0) && downSr >= ownR)) {
            emitAxisBoxFace(out, Direction.DOWN, lo, 0, lo, hi, top, hi, rootAxis, bark, cull);
        }
        for (int i = 2; i < 6; i++) {
            if ((coveredSideMask & (1 << i)) == 0) {
                Direction d = DIRS[i];
                Direction.Axis sideAxis = (d.getAxis() == Direction.Axis.Z) ? Direction.Axis.X : Direction.Axis.Z;
                emitAxisBoxFace(out, d, lo, 0, lo, hi, top, hi, sideAxis, bark, cull);
            }
        }

        for (int i = 2; i < 6; i++) {
            int sr = conn(topo, i);
            if (sr <= 0) continue;
            Direction d = DIRS[i];
            float sLo = 8 - sr;
            float sHi = 8 + sr;
            boolean bridgeToCentered = mutualWood(topo, i) && liftedWoodPeer(topo, i);
            float yBot1 = bridgeToCentered ? sLo : 0f;
            float yTop1 = bridgeToCentered ? sHi : rootTopPx(sr);
            boolean drawCap = !mutualWood(topo, i);
            emitHorizontalTrapezoidSleeve(out, d, lo, hi, lo, hi, 0f, top, sLo, sHi, yBot1, yTop1, drawCap, cull);
        }
    }

    /**
     * Renders a vertical hillside root step (up=true, down=true, tucked under an overhanging lowRoot)
     * hugging the solid earth ledge behind it on wallDir so no air gap appears behind the root step.
     */
    private void emitHillsideVerticalRoot(QuadEmitter out, int ownR, long topo, int wallIdx, Predicate<Direction> cull) {
        float lo = 8 - ownR;
        float hi = 8 + ownR;
        Material.Baked bark = variant.bark;
        Direction wallDir = DIRS[wallIdx];
        float x0 = wallDir == Direction.WEST ? 0f : lo;
        float x1 = wallDir == Direction.EAST ? 16f : hi;
        float z0 = wallDir == Direction.NORTH ? 0f : lo;
        float z1 = wallDir == Direction.SOUTH ? 16f : hi;

        if (!mutualWood(topo, 0)) {
            emitAxisBoxFace(out, Direction.DOWN, x0, 0f, z0, x1, 16f, z1, Direction.Axis.Y, bark, cull);
        }
        if (!mutualWood(topo, 1)) {
            emitAxisBoxFace(out, Direction.UP, x0, 0f, z0, x1, 16f, z1, Direction.Axis.Y, bark, cull);
        }
        for (int i = 2; i < 6; i++) {
            int sr = conn(topo, i);
            Direction d = DIRS[i];
            emitAxisBoxFace(out, d, x0, 0f, z0, x1, 16f, z1, Direction.Axis.Y, bark, cull);
            if (sr > 0 && d != wallDir) {
                boolean drawCap = !mutualWood(topo, i);
                float sLo = 8 - sr, sHi = 8 + sr;
                if (groundedCollar(topo, i)) {
                    float sTop = rootTopPx(sr);
                    emitHorizontalTrapezoidSleeve(out, d, lo, hi, sLo, sHi, 0f, sTop, sLo, sHi, 0f, sTop, drawCap, cull);
                } else {
                    emitStraightSleeve(out, d, ownR, sr, 16f, drawCap, cull);
                }
            }
        }
    }

    /**
     * Coplanar horizontal sleeve along direction d (NORTH/SOUTH/WEST/EAST):
     * starts axially at coreLo/coreHi with cross-section [lo0..hi0] x [yBot0..yTop0]
     * and reaches the block edge 0/16 with cross-section [lo1..hi1] x [yBot1..yTop1].
     */
    private void emitHorizontalTrapezoidSleeve(QuadEmitter out, Direction d,
                                               float coreLo, float coreHi,
                                               float lo0, float hi0, float yBot0, float yTop0,
                                               float lo1, float hi1, float yBot1, float yTop1,
                                               boolean drawEndCap, Predicate<Direction> cull) {
        Direction.Axis axis = d.getAxis();
        boolean posDir = d.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        float start = posDir ? coreHi : coreLo;
        float end = posDir ? 16f : 0f;
        if (Math.abs(end - start) <= 1e-4f) return;
        Material.Baked bark = variant.bark;
        Direction downCull = (yBot0 <= 1e-4f && yBot1 <= 1e-4f) ? Direction.DOWN : null;

        if (axis == Direction.Axis.Z) {
            float zN = posDir ? start : end;
            float zS = posDir ? end : start;
            float xLoN = posDir ? lo0 : lo1, xHiN = posDir ? hi0 : hi1;
            float yBotN = posDir ? yBot0 : yBot1, yTopN = posDir ? yTop0 : yTop1;
            float xLoS = posDir ? lo1 : lo0, xHiS = posDir ? hi1 : hi0;
            float yBotS = posDir ? yBot1 : yBot0, yTopS = posDir ? yTop1 : yTop0;

            emitPlanarBarkQuad(out, Direction.UP, null,
                    xLoN, yTopN, zN,
                    xLoS, yTopS, zS,
                    xHiS, yTopS, zS,
                    xHiN, yTopN, zN,
                    Direction.Axis.Z, bark, cull);
            emitPlanarBarkQuad(out, Direction.DOWN, downCull,
                    xLoS, yBotS, zS,
                    xLoN, yBotN, zN,
                    xHiN, yBotN, zN,
                    xHiS, yBotS, zS,
                    Direction.Axis.Z, bark, cull);
            emitPlanarBarkQuad(out, Direction.WEST, null,
                    xLoN, yTopN, zN,
                    xLoN, yBotN, zN,
                    xLoS, yBotS, zS,
                    xLoS, yTopS, zS,
                    Direction.Axis.Z, bark, cull);
            emitPlanarBarkQuad(out, Direction.EAST, null,
                    xHiS, yTopS, zS,
                    xHiS, yBotS, zS,
                    xHiN, yBotN, zN,
                    xHiN, yTopN, zN,
                    Direction.Axis.Z, bark, cull);
            if (drawEndCap) {
                emitAxisBoxFace(out, d, lo1, yBot1, posDir ? start : 0f, hi1, yTop1, posDir ? 16f : start, Direction.Axis.Z, bark, cull);
            }
        } else {
            float xW = posDir ? start : end;
            float xE = posDir ? end : start;
            float zLoW = posDir ? lo0 : lo1, zHiW = posDir ? hi0 : hi1;
            float yBotW = posDir ? yBot0 : yBot1, yTopW = posDir ? yTop0 : yTop1;
            float zLoE = posDir ? lo1 : lo0, zHiE = posDir ? hi1 : hi0;
            float yBotE = posDir ? yBot1 : yBot0, yTopE = posDir ? yTop1 : yTop0;

            emitPlanarBarkQuad(out, Direction.UP, null,
                    xW, yTopW, zLoW,
                    xW, yTopW, zHiW,
                    xE, yTopE, zHiE,
                    xE, yTopE, zLoE,
                    Direction.Axis.X, bark, cull);
            emitPlanarBarkQuad(out, Direction.DOWN, downCull,
                    xW, yBotW, zHiW,
                    xW, yBotW, zLoW,
                    xE, yBotE, zLoE,
                    xE, yBotE, zHiE,
                    Direction.Axis.X, bark, cull);
            emitPlanarBarkQuad(out, Direction.NORTH, null,
                    xE, yTopE, zLoE,
                    xE, yBotE, zLoE,
                    xW, yBotW, zLoW,
                    xW, yTopW, zLoW,
                    Direction.Axis.X, bark, cull);
            emitPlanarBarkQuad(out, Direction.SOUTH, null,
                    xW, yTopW, zHiW,
                    xW, yBotW, zHiW,
                    xE, yBotE, zHiE,
                    xE, yTopE, zHiE,
                    Direction.Axis.X, bark, cull);
            if (drawEndCap) {
                emitAxisBoxFace(out, d, posDir ? start : 0f, yBot1, lo1, posDir ? 16f : start, yTop1, hi1, Direction.Axis.X, bark, cull);
            }
        }
    }

    /**
     * Attempts to render an axial trunk/bough taper block (ownR in 2..8, along Y, X, or Z) as a full-block
     * 16-pixel continuous frustum (when no lateral limbs exit this block) or a clean split-block frustum
     * (straight lower body accommodating lateral branches/collars, smooth multi-pixel cone over the remainder).
     */
    private boolean tryEmitContinuousAxialCone(QuadEmitter out, int ownR, long topo, Predicate<Direction> cull) {
        if (ownR < 2) return false;
        Material.Baked bark = variant.bark;
        for (int outIdx : CONE_AXIS_ORDER) {
            Direction outDir = DIRS[outIdx];
            int inIdx = outDir.getOpposite().ordinal();
            if (groundedCollar(topo, inIdx) || groundedCollar(topo, outIdx)) continue;
            int inSr = conn(topo, inIdx);
            int outSr = conn(topo, outIdx);
            if (inSr != ownR || outSr <= 0 || outSr >= ownR || ownR - outSr > 2) continue;

            Direction.Axis axis = outDir.getAxis();
            boolean posOut = outDir.getAxisDirection() == Direction.AxisDirection.POSITIVE;

            boolean hasPerp = false;
            float splitPos = 0f;
            float splitNeg = 16f;
            boolean blocked = false;
            for (int pIdx = 0; pIdx < 6; pIdx++) {
                Direction pd = DIRS[pIdx];
                if (pd.getAxis() == axis) continue;
                int psr = conn(topo, pIdx);
                if (psr <= 0) continue;
                hasPerp = true;
                if (axis == Direction.Axis.Y && posOut) {
                    float neededTop = groundedCollar(topo, pIdx) ? rootTopPx(psr) : (8f + psr);
                    splitPos = Math.max(splitPos, neededTop);
                    if (splitPos > 14.5f) blocked = true;
                } else if (!groundedCollar(topo, pIdx) && ownR < 8) {
                    if (posOut) {
                        splitPos = Math.max(splitPos, 8f + psr);
                        if (splitPos > 14.5f) blocked = true;
                    } else {
                        splitNeg = Math.min(splitNeg, 8f - psr);
                        if (splitNeg < 1.5f) blocked = true;
                    }
                } else {
                    blocked = true;
                }
            }
            if (blocked) continue;

            if (!hasPerp) {
                if (!mutualWood(topo, inIdx)) {
                    float bLo = 8f - ownR, bHi = 8f + ownR;
                    float x0 = axis == Direction.Axis.X ? 0f : bLo;
                    float x1 = axis == Direction.Axis.X ? 16f : bHi;
                    float y0 = axis == Direction.Axis.Y ? 0f : bLo;
                    float y1 = axis == Direction.Axis.Y ? 16f : bHi;
                    float z0 = axis == Direction.Axis.Z ? 0f : bLo;
                    float z1 = axis == Direction.Axis.Z ? 16f : bHi;
                    emitAxisBoxFace(out, outDir.getOpposite(), x0, y0, z0, x1, y1, z1, axis, bark, cull);
                }
                emitAxialFrustumSleeve(out, outDir, ownR, outSr, posOut ? 0f : 16f, posOut ? 16f : 0f,
                        !mutualWood(topo, outIdx), cull);
                return true;
            }

            float lo = 8f - ownR, hi = 8f + ownR;
            float bMin = posOut ? 0f : splitNeg;
            float bMax = posOut ? splitPos : 16f;
            float bx0 = axis == Direction.Axis.X ? bMin : lo;
            float bx1 = axis == Direction.Axis.X ? bMax : hi;
            float by0 = axis == Direction.Axis.Y ? bMin : lo;
            float by1 = axis == Direction.Axis.Y ? bMax : hi;
            float bz0 = axis == Direction.Axis.Z ? bMin : lo;
            float bz1 = axis == Direction.Axis.Z ? bMax : hi;

            if (!mutualWood(topo, inIdx)) {
                emitAxisBoxFace(out, outDir.getOpposite(), bx0, by0, bz0, bx1, by1, bz1, axis, bark, cull);
            }
            for (int pIdx = 0; pIdx < 6; pIdx++) {
                Direction pd = DIRS[pIdx];
                if (pd.getAxis() == axis) continue;
                int psr = conn(topo, pIdx);
                boolean fullCovered = (ownR < 8 && psr == ownR && !groundedCollar(topo, pIdx))
                        || (ownR == 8 && mutualWood(topo, pIdx) && psr == 8);
                if (!fullCovered) {
                    emitAxisBoxFace(out, pd, bx0, by0, bz0, bx1, by1, bz1, axis, bark, cull);
                }
                if (psr > 0 && ownR < 8) {
                    boolean drawCap = !mutualWood(topo, pIdx);
                    if (groundedCollar(topo, pIdx)) {
                        float sLo = 8f - psr, sHi = 8f + psr, sTop = rootTopPx(psr);
                        emitHorizontalTrapezoidSleeve(out, pd, lo, hi, sLo, sHi, 0f, sTop, sLo, sHi, 0f, sTop, drawCap, cull);
                    } else if (ownR - psr == 1) {
                        float pStart = pd.getAxisDirection() == Direction.AxisDirection.POSITIVE ? hi : lo;
                        float pEnd = pd.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 16f : 0f;
                        if ((posOut && 8f + ownR <= splitPos + 1e-4f) || (!posOut && 8f - ownR >= splitNeg - 1e-4f)) {
                            emitAxialFrustumSleeve(out, pd, ownR, psr, pStart, pEnd, drawCap, cull);
                        } else {
                            emitStraightSleeve(out, pd, ownR, psr, 16f, drawCap, cull);
                        }
                    } else {
                        emitStraightSleeve(out, pd, ownR, psr, 16f, drawCap, cull);
                    }
                }
            }
            emitAxialFrustumSleeve(out, outDir, ownR, outSr, posOut ? splitPos : splitNeg, posOut ? 16f : 0f,
                    !mutualWood(topo, outIdx), cull);
            return true;
        }
        return false;
    }

    /**
     * Renders centered branches, trunks (r = 1..8), multi-limb forks, elbows, aerial mangrove stilts, and cave roots.
     * Merges straight full-radius axial spans directly into a single 4-quad box so Sodium directional backface culling
     * applies to 100% of straight segments and cuts straight-segment quad count by 67% (12 -> 4 quads).
     */
    private void emitCenteredWood(QuadEmitter out, int ownR, long topo, boolean leafTip, Predicate<Direction> cull) {
        if (!leafTip && tryEmitContinuousAxialCone(out, ownR, topo, cull)) {
            return;
        }

        int sourceIdx = -1, bestR = 0, connCount = 0;
        for (int idx : SOURCE_PRIORITY) {
            int c = conn(topo, idx);
            if (c > 0) {
                connCount++;
                if (c > bestR) {
                    bestR = c;
                    sourceIdx = idx;
                }
            }
        }
        Direction sourceDir = sourceIdx >= 0 ? DIRS[sourceIdx] : null;
        Direction.Axis coreAxis = sourceDir != null ? sourceDir.getAxis() : Direction.Axis.Y;
        Direction cutFace = (!variant.isRoot && ownR >= 3 && connCount == 1 && sourceDir != null)
                ? sourceDir.getOpposite() : null;

        boolean yStraight = conn(topo, 0) == ownR && conn(topo, 1) == ownR;
        boolean zStraight = conn(topo, 2) == ownR && conn(topo, 3) == ownR
                && !groundedCollar(topo, 2) && !groundedCollar(topo, 3);
        boolean xStraight = conn(topo, 4) == ownR && conn(topo, 5) == ownR
                && !groundedCollar(topo, 4) && !groundedCollar(topo, 5);
        boolean continuingStraight = yStraight || zStraight || xStraight;

        float lo = 8 - ownR;
        float hi = 8 + ownR;
        Material.Baked bark = variant.bark;
        Material.Baked rings = variant.rings;

        if (ownR == 8) {
            for (int i = 0; i < 6; i++) {
                if (mutualWood(topo, i) && conn(topo, i) == 8) continue;
                Direction face = DIRS[i];
                if (face == cutFace) {
                    emitCutRingFace(out, face, 0f, 16f, rings, cull);
                } else {
                    emitAxisBoxFace(out, face, 0f, 0f, 0f, 16f, 16f, 16f, coreAxis, bark, cull);
                }
            }
            return;
        }

        // Fast merged axial prism for straight through-cylinders (12 -> 4 quads) and single-ended stubs/tips (9 -> 5 quads)
        int mergedMask = 0;
        float bx0 = lo, bx1 = hi, by0 = lo, by1 = hi, bz0 = lo, bz1 = hi;
        if (!leafTip) {
            if (yStraight) {
                by0 = 0f; by1 = 16f;
                mergedMask = (1 << 0) | (1 << 1);
                coreAxis = Direction.Axis.Y;
            } else if (zStraight) {
                bz0 = 0f; bz1 = 16f;
                mergedMask = (1 << 2) | (1 << 3);
                coreAxis = Direction.Axis.Z;
            } else if (xStraight) {
                bx0 = 0f; bx1 = 16f;
                mergedMask = (1 << 4) | (1 << 5);
                coreAxis = Direction.Axis.X;
            } else if (connCount == 1 && sourceIdx >= 0 && conn(topo, sourceIdx) == ownR && !groundedCollar(topo, sourceIdx)) {
                mergedMask = 1 << sourceIdx;
                switch (DIRS[sourceIdx]) {
                    case DOWN -> by0 = 0f;
                    case UP -> by1 = 16f;
                    case NORTH -> bz0 = 0f;
                    case SOUTH -> bz1 = 16f;
                    case WEST -> bx0 = 0f;
                    case EAST -> bx1 = 16f;
                }
            }
        } else if (connCount == 1 && sourceIdx == 0 && conn(topo, 0) == 1) {
            // Merged single 5-quad [7..9] x [0..TIP_TOP] x [7..9] prism for r=1 leaf-capped terminal twigs!
            by0 = 0f;
            by1 = TIP_TOP;
            for (int i = 0; i < 6; i++) {
                if (i == 0 && mutualWood(topo, 0)) continue;
                emitAxisBoxFace(out, DIRS[i], lo, by0, lo, hi, by1, hi, Direction.Axis.Y, bark, cull);
            }
            return;
        }

        int frustumMask = 0;
        int coreCoveredMask = 0;
        int maxFlareDelta = continuingStraight ? 1 : 2;
        for (int i = 0; i < 6; i++) {
            if ((mergedMask & (1 << i)) != 0) {
                if (mutualWood(topo, i)) coreCoveredMask |= (1 << i);
                continue;
            }
            int sr = conn(topo, i);
            if (sr <= 0) continue;
            if (!groundedCollar(topo, i)) {
                if (sr == ownR) {
                    if (mergedMask == 0) coreCoveredMask |= (1 << i);
                } else if (ownR - sr <= maxFlareDelta) {
                    frustumMask |= (1 << i);
                    if (mergedMask == 0) coreCoveredMask |= (1 << i);
                }
            }
        }
        if (leafTip && conn(topo, 1) == 0) {
            coreCoveredMask |= (1 << 1);
        }

        for (int i = 0; i < 6; i++) {
            if ((coreCoveredMask & (1 << i)) != 0) continue;
            Direction face = DIRS[i];
            if (face == cutFace) {
                emitCutRingFace(out, face, lo, hi, rings, cull);
            } else {
                emitAxisBoxFace(out, face, bx0, by0, bz0, bx1, by1, bz1, coreAxis, bark, cull);
            }
        }

        for (int i = 0; i < 6; i++) {
            if ((mergedMask & (1 << i)) != 0) continue;
            int sr = conn(topo, i);
            if (sr <= 0) continue;
            Direction d = DIRS[i];
            boolean drawCap = !mutualWood(topo, i);
            if (groundedCollar(topo, i)) {
                float sLo = 8 - sr, sHi = 8 + sr, sTop = rootTopPx(sr);
                emitHorizontalTrapezoidSleeve(out, d, lo, hi, sLo, sHi, 0f, sTop, sLo, sHi, 0f, sTop, drawCap, cull);
            } else if ((frustumMask & (1 << i)) != 0) {
                float start = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? hi : lo;
                float end = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 16f : 0f;
                emitAxialFrustumSleeve(out, d, ownR, sr, start, end, drawCap, cull);
            } else {
                emitStraightSleeve(out, d, ownR, sr, 16f, drawCap, cull);
            }
        }

        if (leafTip && conn(topo, 1) == 0) {
            emitStraightSleeve(out, Direction.UP, 1, 1, TIP_TOP, true, cull);
        }
    }

    /**
     * Straight axis-aligned sleeve of radius sr protruding from the core face (8 +/- ownR) to outerBound (16 or TIP_TOP).
     */
    private void emitStraightSleeve(QuadEmitter out, Direction d, int ownR, int sr, float posOuter,
                                    boolean drawEndCap, Predicate<Direction> cull) {
        float sLo = 8 - sr, sHi = 8 + sr;
        boolean pos = d.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        float a0 = pos ? (8 + ownR) : (16f - posOuter);
        float a1 = pos ? posOuter : (8 - ownR);
        if (a1 - a0 <= 1e-4f) return;
        Direction.Axis axis = d.getAxis();
        Material.Baked bark = variant.bark;

        float x0 = axis == Direction.Axis.X ? a0 : sLo;
        float x1 = axis == Direction.Axis.X ? a1 : sHi;
        float y0 = axis == Direction.Axis.Y ? a0 : sLo;
        float y1 = axis == Direction.Axis.Y ? a1 : sHi;
        float z0 = axis == Direction.Axis.Z ? a0 : sLo;
        float z1 = axis == Direction.Axis.Z ? a1 : sHi;

        Direction opp = d.getOpposite();
        for (Direction side : DIRS) {
            if (side == opp) continue;
            if (side == d && !drawEndCap) continue;
            emitAxisBoxFace(out, side, x0, y0, z0, x1, y1, z1, axis, bark, cull);
        }
    }

    /**
     * Coplanar frustum along direction d, tapering smoothly from radius r0 at axialCoord=start
     * to radius r1 at axialCoord=end (spanning up to the entire 0..16 block).
     */
    private void emitAxialFrustumSleeve(QuadEmitter out, Direction d, float r0, float r1,
                                        float start, float end, boolean drawEndCap, Predicate<Direction> cull) {
        boolean pos = d.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        float cMin = pos ? start : end;
        float cMax = pos ? end : start;
        if (cMax - cMin <= 1e-4f) return;
        float rAtMin = pos ? r0 : r1;
        float rAtMax = pos ? r1 : r0;
        float loMin = 8f - rAtMin, hiMin = 8f + rAtMin;
        float loMax = 8f - rAtMax, hiMax = 8f + rAtMax;
        Direction.Axis axis = d.getAxis();
        Material.Baked bark = variant.bark;

        if (axis == Direction.Axis.Y) {
            emitPlanarBarkQuad(out, Direction.NORTH, null,
                    hiMax, cMax, loMax,
                    hiMin, cMin, loMin,
                    loMin, cMin, loMin,
                    loMax, cMax, loMax,
                    Direction.Axis.Y, bark, cull);
            emitPlanarBarkQuad(out, Direction.SOUTH, null,
                    loMax, cMax, hiMax,
                    loMin, cMin, hiMin,
                    hiMin, cMin, hiMin,
                    hiMax, cMax, hiMax,
                    Direction.Axis.Y, bark, cull);
            emitPlanarBarkQuad(out, Direction.WEST, null,
                    loMax, cMax, loMax,
                    loMin, cMin, loMin,
                    loMin, cMin, hiMin,
                    loMax, cMax, hiMax,
                    Direction.Axis.Y, bark, cull);
            emitPlanarBarkQuad(out, Direction.EAST, null,
                    hiMax, cMax, hiMax,
                    hiMin, cMin, hiMin,
                    hiMin, cMin, loMin,
                    hiMax, cMax, loMax,
                    Direction.Axis.Y, bark, cull);
            if (drawEndCap) {
                float sLo = 8f - r1, sHi = 8f + r1;
                emitAxisBoxFace(out, d, sLo, cMin, sLo, sHi, cMax, sHi, Direction.Axis.Y, bark, cull);
            }
        } else if (axis == Direction.Axis.Z) {
            emitPlanarBarkQuad(out, Direction.UP, null,
                    loMin, hiMin, cMin,
                    loMax, hiMax, cMax,
                    hiMax, hiMax, cMax,
                    hiMin, hiMin, cMin,
                    Direction.Axis.Z, bark, cull);
            emitPlanarBarkQuad(out, Direction.DOWN, null,
                    loMax, loMax, cMax,
                    loMin, loMin, cMin,
                    hiMin, loMin, cMin,
                    hiMax, loMax, cMax,
                    Direction.Axis.Z, bark, cull);
            emitPlanarBarkQuad(out, Direction.WEST, null,
                    loMin, hiMin, cMin,
                    loMin, loMin, cMin,
                    loMax, loMax, cMax,
                    loMax, hiMax, cMax,
                    Direction.Axis.Z, bark, cull);
            emitPlanarBarkQuad(out, Direction.EAST, null,
                    hiMax, hiMax, cMax,
                    hiMax, loMax, cMax,
                    hiMin, loMin, cMin,
                    hiMin, hiMin, cMin,
                    Direction.Axis.Z, bark, cull);
            if (drawEndCap) {
                float sLo = 8f - r1, sHi = 8f + r1;
                emitAxisBoxFace(out, d, sLo, sLo, cMin, sHi, sHi, cMax, Direction.Axis.Z, bark, cull);
            }
        } else {
            emitPlanarBarkQuad(out, Direction.UP, null,
                    cMin, hiMin, loMin,
                    cMin, hiMin, hiMin,
                    cMax, hiMax, hiMax,
                    cMax, hiMax, loMax,
                    Direction.Axis.X, bark, cull);
            emitPlanarBarkQuad(out, Direction.DOWN, null,
                    cMin, loMin, hiMin,
                    cMin, loMin, loMin,
                    cMax, loMax, loMax,
                    cMax, loMax, hiMax,
                    Direction.Axis.X, bark, cull);
            emitPlanarBarkQuad(out, Direction.NORTH, null,
                    cMax, hiMax, loMax,
                    cMax, loMax, loMax,
                    cMin, loMin, loMin,
                    cMin, hiMin, loMin,
                    Direction.Axis.X, bark, cull);
            emitPlanarBarkQuad(out, Direction.SOUTH, null,
                    cMin, hiMin, hiMin,
                    cMin, loMin, hiMin,
                    cMax, loMax, hiMax,
                    cMax, hiMax, hiMax,
                    Direction.Axis.X, bark, cull);
            if (drawEndCap) {
                float sLo = 8f - r1, sHi = 8f + r1;
                emitAxisBoxFace(out, d, cMin, sLo, sLo, cMax, sHi, sHi, Direction.Axis.X, bark, cull);
            }
        }
    }

    /**
     * Fast O(1) opaque block-atlas sprite UV & render-layer bake:
     * bypasses MutableQuadView.postMaterialBake -> ModelHelper.computeTransparency (which otherwise scanned
     * 256 off-heap NativeImage pixels per quad on chunk builder threads!).
     */
    private static void bakeOpaqueMaterial(QuadEmitter out, Material.Baked mat) {
        TextureAtlasSprite sprite = mat.sprite();
        float u0 = sprite.getU0(), uSpan = sprite.getU1() - u0;
        float v0 = sprite.getV0(), vSpan = sprite.getV1() - v0;
        for (int i = 0; i < 4; i++) {
            out.uv(i, u0 + (out.u(i) * INV16) * uSpan, v0 + (out.v(i) * INV16) * vSpan);
        }
        out.atlas(QuadAtlas.BLOCK);
        out.animated(sprite.contents().isAnimated());
        out.chunkLayer(ChunkSectionLayer.SOLID);
        out.itemRenderType(Sheets.cutoutBlockItemSheet());
        out.itemGlintRenderType(Sheets.cutoutBlockItemGlintSheet());
        out.itemGlintSpecialRenderType(Sheets.cutoutBlockItemGlintSpecialSheet());
    }

    private static void emitCutRingFace(QuadEmitter out, Direction face, float lo, float hi,
                                        Material.Baked ringsMat, Predicate<Direction> cull) {
        if (hi - lo <= 1e-4f) return;
        Direction cullDir = (lo <= 1e-4f && hi >= 16f - 1e-4f) ? face : null;
        if (cullDir != null && cull != null && cull.test(cullDir)) return;
        out.clear();
        out.nominalFace(face);
        out.cullFace(cullDir);
        setBoxFaceVertices(out, face, lo, lo, lo, hi, hi, hi);
        out.uv(0, lo, lo);
        out.uv(1, lo, hi);
        out.uv(2, hi, hi);
        out.uv(3, hi, lo);
        out.color(-1, -1, -1, -1);
        bakeOpaqueMaterial(out, ringsMat);
        out.emit();
    }

    private static void emitAxisBoxFace(QuadEmitter out, Direction face,
                                        float x0, float y0, float z0, float x1, float y1, float z1,
                                        Direction.Axis grainAxis, Material.Baked mat, Predicate<Direction> cull) {
        boolean nonEmpty = switch (face.getAxis()) {
            case X -> (y1 - y0 > 1e-4f) && (z1 - z0 > 1e-4f);
            case Y -> (x1 - x0 > 1e-4f) && (z1 - z0 > 1e-4f);
            case Z -> (x1 - x0 > 1e-4f) && (y1 - y0 > 1e-4f);
        };
        if (!nonEmpty) return;

        boolean onBoundary = switch (face) {
            case DOWN -> y0 <= 1e-4f;
            case UP -> y1 >= 16f - 1e-4f;
            case NORTH -> z0 <= 1e-4f;
            case SOUTH -> z1 >= 16f - 1e-4f;
            case WEST -> x0 <= 1e-4f;
            case EAST -> x1 >= 16f - 1e-4f;
        };
        Direction cullDir = onBoundary ? face : null;
        if (cullDir != null && cull != null && cull.test(cullDir)) return;

        out.clear();
        out.nominalFace(face);
        out.cullFace(cullDir);
        setBoxFaceVertices(out, face, x0, y0, z0, x1, y1, z1);
        for (int v = 0; v < 4; v++) {
            float px = out.x(v) * 16f;
            float py = out.y(v) * 16f;
            float pz = out.z(v) * 16f;
            applyWorldLockedBarkUv(out, v, face, grainAxis, px, py, pz);
        }
        out.color(-1, -1, -1, -1);
        bakeOpaqueMaterial(out, mat);
        out.emit();
    }

    private static void emitPlanarBarkQuad(QuadEmitter out, Direction nominal, Direction cullDir,
                                           float x0, float y0, float z0,
                                           float x1, float y1, float z1,
                                           float x2, float y2, float z2,
                                           float x3, float y3, float z3,
                                           Direction.Axis grainAxis, Material.Baked mat, Predicate<Direction> cull) {
        if (cullDir != null && cull != null && cull.test(cullDir)) return;
        float ux = x2 - x0, uy = y2 - y0, uz = z2 - z0;
        float vx = x1 - x0, vy = y1 - y0, vz = z1 - z0;
        float nx = vy * uz - vz * uy;
        float ny = vz * ux - vx * uz;
        float nz = vx * uy - vy * ux;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len <= 1e-5f) return;

        out.clear();
        out.nominalFace(nominal);
        out.cullFace(cullDir);
        out.pos(0, x0 * INV16, y0 * INV16, z0 * INV16);
        out.pos(1, x1 * INV16, y1 * INV16, z1 * INV16);
        out.pos(2, x2 * INV16, y2 * INV16, z2 * INV16);
        out.pos(3, x3 * INV16, y3 * INV16, z3 * INV16);

        nx /= len;
        ny /= len;
        nz /= len;
        for (int i = 0; i < 4; i++) out.normal(i, nx, ny, nz);

        applyWorldLockedBarkUv(out, 0, nominal, grainAxis, x0, y0, z0);
        applyWorldLockedBarkUv(out, 1, nominal, grainAxis, x1, y1, z1);
        applyWorldLockedBarkUv(out, 2, nominal, grainAxis, x2, y2, z2);
        applyWorldLockedBarkUv(out, 3, nominal, grainAxis, x3, y3, z3);
        out.color(-1, -1, -1, -1);
        bakeOpaqueMaterial(out, mat);
        out.emit();
    }

    private static void setBoxFaceVertices(QuadEmitter out, Direction face,
                                           float x0, float y0, float z0, float x1, float y1, float z1) {
        float ax0 = x0 * INV16, ay0 = y0 * INV16, az0 = z0 * INV16;
        float ax1 = x1 * INV16, ay1 = y1 * INV16, az1 = z1 * INV16;
        switch (face) {
            case UP -> {
                out.pos(0, ax0, ay1, az0);
                out.pos(1, ax0, ay1, az1);
                out.pos(2, ax1, ay1, az1);
                out.pos(3, ax1, ay1, az0);
            }
            case DOWN -> {
                out.pos(0, ax0, ay0, az1);
                out.pos(1, ax0, ay0, az0);
                out.pos(2, ax1, ay0, az0);
                out.pos(3, ax1, ay0, az1);
            }
            case NORTH -> {
                out.pos(0, ax1, ay1, az0);
                out.pos(1, ax1, ay0, az0);
                out.pos(2, ax0, ay0, az0);
                out.pos(3, ax0, ay1, az0);
            }
            case SOUTH -> {
                out.pos(0, ax0, ay1, az1);
                out.pos(1, ax0, ay0, az1);
                out.pos(2, ax1, ay0, az1);
                out.pos(3, ax1, ay1, az1);
            }
            case WEST -> {
                out.pos(0, ax0, ay1, az0);
                out.pos(1, ax0, ay0, az0);
                out.pos(2, ax0, ay0, az1);
                out.pos(3, ax0, ay1, az1);
            }
            case EAST -> {
                out.pos(0, ax1, ay1, az1);
                out.pos(1, ax1, ay0, az1);
                out.pos(2, ax1, ay0, az0);
                out.pos(3, ax1, ay1, az0);
            }
        }
    }

    private static void applyWorldLockedBarkUv(QuadEmitter out, int vertex, Direction face,
                                               Direction.Axis grainAxis, float px, float py, float pz) {
        float u, v;
        switch (grainAxis) {
            case Y -> {
                if (face.getAxis() == Direction.Axis.Y) {
                    u = px;
                    v = pz;
                } else if (face == Direction.NORTH) {
                    u = 16f - px;
                    v = 16f - py;
                } else if (face == Direction.SOUTH) {
                    u = px;
                    v = 16f - py;
                } else if (face == Direction.WEST) {
                    u = pz;
                    v = 16f - py;
                } else {
                    u = 16f - pz;
                    v = 16f - py;
                }
            }
            case Z -> {
                if (face.getAxis() == Direction.Axis.Z) {
                    u = face == Direction.NORTH ? 16f - px : px;
                    v = 16f - py;
                } else if (face == Direction.UP || face == Direction.DOWN) {
                    u = px;
                    v = pz;
                } else {
                    u = 16f - py;
                    v = pz;
                }
            }
            case X -> {
                if (face.getAxis() == Direction.Axis.X) {
                    u = face == Direction.EAST ? 16f - pz : pz;
                    v = 16f - py;
                } else if (face == Direction.UP || face == Direction.DOWN) {
                    u = pz;
                    v = px;
                } else {
                    u = 16f - py;
                    v = px;
                }
            }
            default -> throw new AssertionError(grainAxis);
        }
        out.uv(vertex, u, v);
    }
}

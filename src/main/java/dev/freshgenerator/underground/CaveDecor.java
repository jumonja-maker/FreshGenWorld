package dev.freshgenerator.underground;

import com.mojang.serialization.MapCodec;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;

/** The rock of the new caves of the current world (user request 30.11, docs/underworld-ocean-1.0.md, sections 1, 3-7),
 * dressed after the native cave features, only with blocks of the game and only where the stored biome (CaveBiomes) or
 * the shared fields (UnderLayers) say so:
 * <ul><li>hot bottom (magma_caves): magma in the floors, lava running in thin meandering channels and pooled in hollows -
 * only where rock holds it on every side and under it -, smooth basalt by the lava;</li>
 * <li>ice caves: packed ice on floors and walls, blue ice deep in, snow near the mouths, frozen water;</li>
 * <li>lava tubes: basalt walls and roof, a floor of smooth basalt, basalt and tuff (the last lava that pooled);</li>
 * <li>sulfur caves: travertine (calcite) floors and hot pools with magma under the water, which boils;</li>
 * <li>the floor of a collapse doline in the light: soil, grass, ferns and a few trees on the cone of fallen rock;</li>
 * <li>deep dark: abandoned workings of the ancient builders - straight tunnels with worn tiled floors, collapses,
 * rubble and cobwebs;</li>
 * <li>karst: underground rivers and lakes on the passage floors at the water table (UnderLayers.table).</li></ul>
 * Every choice is a function of the seed and the block, so neighbouring chunks agree. A no-op outside the current world. */
public record CaveDecor() implements Feature {
    public static final Identifier ID = Identifier.parse("freshgenerator:cave_decor");
    public static final MapCodec<CaveDecor> CODEC = MapCodec.unit(new CaveDecor());
    static final int NONE = 0, MAGMA = 1, ICE = 2, TUBES = 3, SULFUR = 4, DEEP = 5, LUSH = 6, DRIP = 7, UPPER_ICE = 8;
    static boolean isIce(int k) { return k == ICE || k == UPPER_ICE; }

    @Override public MapCodec<CaveDecor> codec() { return CODEC; }

    @Override public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
        if (!FreshWorld.is(generator) || !(generator instanceof NoiseBasedChunkGenerator noise)) return false;
        var state = level.getLevel().getChunkSource().randomState();
        dev.freshgenerator.core.tree.FreshWorldConfig cfg = FreshWorldSettings.of(state);
        if (!cfg.isDecorEnabled("*", dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.CAVE_DECOR)) return false;
        HydroField field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return false;
        int x0 = origin.getX() & ~15, z0 = origin.getZ() & ~15;
        decorate(level, generator, noise, state, field, x0, z0, cfg);
        return true;
    }

    private static void decorate(WorldGenLevel level, ChunkGenerator generator, NoiseBasedChunkGenerator noise, net.minecraft.world.level.levelgen.RandomState state,
                                 HydroField field, int x0, int z0, dev.freshgenerator.core.tree.FreshWorldConfig cfg) {
        LandformDensity.World landforms = LandformDensity.world(state, noise.generatorSettings().value());
        UnderLayers layers = UnderLayers.of(level.getSeed(), landforms);
        int minY = level.getMinY(), cells = level.getHeight() >> 2;
        long seed = level.getSeed();
        // Physical quart kinds stay untouched so hydrology, nearHot guards, and ice boundaries never shift;
        // per-biome CAVE_DECOR toggles are tracked in a dedicated permission mask.
        int[] kind = new int[16 * cells];
        boolean checkBiomeFilter = !cfg.disabledDecorByBiome().isEmpty();
        boolean[] decorAllowed = checkBiomeFilter ? new boolean[16 * cells] : null;
        boolean any = false;
        for (int cz = 0; cz < 4; cz++) for (int cx = 0; cx < 4; cx++) for (int cy = 0; cy < cells; cy++) {
            Holder<Biome> b = level.getBiome(x0 + (cx << 2), minY + (cy << 2), z0 + (cz << 2));
            int idx = (cy * 4 + cz) * 4 + cx;
            int k = kindOf(b);
            kind[idx] = k;
            if (decorAllowed != null) {
                String bid = b.unwrapKey().map(key -> key.identifier().toString()).orElse("");
                decorAllowed[idx] = cfg.isDecorEnabled(bid, dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.CAVE_DECOR);
            }
            any |= k != NONE;
        }
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(), q = new BlockPos.MutableBlockPos();
        // The open surface of each column (nothing is dressed under the sky but the floor of a tube window) without the trees
        // and plants on it, and the ground of the drainage model (the depth of the ice): the WG heightmaps hold the leaves and
        // trunks of the neighbours decorated before this chunk, and the rules read from them depended on the order of
        // generation (code review 30.11).
        int[] surface = new int[256], ground = new int[256];
        HydroField.Column column = new HydroField.Column();
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            surface[dz << 4 | dx] = openSurface(level, x0 + dx, z0 + dz, p);
            ground[dz << 4 | dx] = Geology.ground(level, field, column, x0 + dx, z0 + dz);
        }
        net.minecraft.world.level.chunk.ChunkAccess chunk = level.getChunk(x0 >> 4, z0 >> 4);
        int[] iceSections = IceDecor.iceSections(chunk);
        any |= iceSections != null;
        int lo = minY + DEEP_LAVA + 2, hi = lo;
        for (int c = 0; c < 256; c++) hi = Math.max(hi, Math.max(surface[c], ground[c]) + 1);
        hi = Math.min(hi, minY + level.getHeight() - 2);
        // The place of each column, read once for the water and the dressing: the climate setting, the wet field and the
        // top of the dry rock over the hot bottom (CaveDressing.HEAT).
        Cols cols = new Cols(field, layers, landforms, x0, z0, seed);
        // The pieces of the structures round the chunk, read once for the lakes and the halls (each read the starts of
        // 17 x 17 chunks: up to three times a chunk, code review 01.12).
        var craters = IceLavaCraters.inBounds(state, noise, field, landforms, x0 - 16, z0 - 16, x0 + 31, z0 + 31);
        cols.craters = craters;
        var boxes = CaveWater.structures(level, x0, z0, craters.isEmpty() ? 20 : 48);
        // Lakes first: the ice caves freeze them (dress), the special caves keep none.
        var halls = dev.freshgenerator.landform.CaveHallDensity.model(state, noise.generatorSettings().value());
        CaveVoids.Source voids = (cx, cz) -> CaveVoids.get(level, cx, cz);
        CaveWater.lakes(level, x0, z0, lo, surface, cols, seed, kind, cells, minY, field, layers, landforms, halls, boxes,
                voids, p);
        // The rivers of the karst before anything grows in the passages: their water stood on the plants of a garden hall and
        // leaned on them, and an update beside it broke the plant and let it run (code review 01.12).
        rivers(level, field, landforms, layers, x0, z0, minY, seed, boxes, cols.craters, voids, p, q);
        IceDecor ice = iceSections == null ? null : new IceDecor(level, chunk, x0, z0, boxes, craters, seed, iceSections, checkBiomeFilter ? cfg : null);
        MagmaVents vents = any ? dress(level, chunk, kind, decorAllowed, cells, x0, z0, minY, seed, surface, ground, ice, boxes, p, q) : null;
        // The halls of the cave biomes (after the lakes: their shores take clay and dripleaf, the ice halls freeze them):
        // the forest of the garden halls, the ice of the ice halls, the columns of the dripstone halls.
        if (any && halls != null) {
            CaveGardenDecor.dress(level, generator, chunk, x0, z0, minY, seed, kind, decorAllowed, cells, ground, halls, boxes, voids, p);
            CaveHallDecor.dress(level, chunk, x0, z0, minY, seed, kind, decorAllowed, cells, halls, boxes, ice, p);
        }
        boolean[] tubed = tubes(level, chunk, landforms, field, x0, z0, minY, cells, decorAllowed, checkBiomeFilter ? cfg : null, seed, surface, ground, cols, boxes, p, q);
        boolean[] throat = ponors(level, landforms, field, x0, z0, seed, surface, p, q);
        if (any) crystals(level, kind, decorAllowed, cells, x0, z0, minY, seed, p);
        excavations(level, kind, decorAllowed, cells, x0, z0, minY, seed, p);
        dolineFloors(level, generator, kind, decorAllowed, cells, field, x0, z0, minY, seed, surface, p);
        CaveDressing.dress(level, chunk, x0, z0, lo, hi, surface, ground, field, layers, cols, seed, kind, decorAllowed, cells, minY, tubed, throat, p);
        if (any) hotRock(level, chunk, kind, decorAllowed, cells, x0, z0, minY, seed, p);
        if (vents != null) vents.finish(cols.dry, craters);
        if (ice != null) ice.galleries(surface, halls, CaveVoids.get(level, x0 >> 4, z0 >> 4));
        IceCraterDecor.dress(level, x0, z0, seed, craters, boxes);
        // Run icicle heat and detached ice-scrap cleanup safely inside FEATURES (3x3 lock, before LIGHT).
        if (iceSections != null) IcicleStability.finishInFeatures(level, chunk, x0, z0, boxes);
        // Running cave water very last so no later cave pass can plug a spring mouth or seep drop.
        CaveWater.seeps(level, chunk, x0, z0, field, seed, craters, boxes, p);
        CaveWater.springs(level, chunk, x0, z0, lo, surface, cols, seed, boxes, p);
    }

    /** The place of the columns of a chunk for its cave water and dressing. */
    static final class Cols {
        java.util.List<IceLavaCraters.Crater> craters = java.util.List.of();
        final HydroClimate.Setting[] setting = new HydroClimate.Setting[256];
        /** The wet field (CaveWater.LAKE_GATE) and the lowest height of the wet rock over the hot bottom. */
        final double[] wet = new double[256];
        final int[] dry = new int[256];
        Cols(HydroField field, UnderLayers layers, LandformDensity.World landforms, int x0, int z0, long seed) {
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int c = dz << 4 | dx, x = x0 + dx, z = z0 + dz;
                setting[c] = field.model().setting(HydroModel.nodeAt(x, z));
                wet[c] = noise(seed, 41, x, z, 160);
                dry[c] = (int) Math.ceil(layers.hotTop(x, z, layers.geothermal(landforms, x, z))) + CaveDressing.HEAT;
            }
        }
    }

    /** Whether a section of a chunk may hold air, or a block that is no rock (CaveWater.solid): its palette has one. A
     * section of rock alone is passed over whole. */
    static boolean mayAir(net.minecraft.world.level.chunk.LevelChunkSection s) { return s.hasOnlyAir() || s.maybeHas(BlockState::isAir); }
    static boolean mayOpen(net.minecraft.world.level.chunk.LevelChunkSection s) { return s.hasOnlyAir() || s.maybeHas(b -> !CaveWater.solid(b)); }

    /** Height of the deep lava over the bottom of the world (DeepLavaMixin): every cave below it is full of lava. */
    static final int DEEP_LAVA = 10;

    private static final net.minecraft.resources.ResourceKey<Biome> SULFUR_KEY = net.minecraft.resources.ResourceKey.create(Registries.BIOME,
            Identifier.withDefaultNamespace("sulfur_caves"));
    static int kindOf(Holder<Biome> b) {
        if (b.is(CaveBiomes.MAGMA_CAVES)) return MAGMA;
        if (b.is(CaveBiomes.ICE_CAVES)) return ICE;
        if (b.is(CaveBiomes.UPPER_ICE_CAVES)) return UPPER_ICE;
        if (b.is(CaveBiomes.LAVA_TUBES)) return TUBES;
        if (b.is(SULFUR_KEY)) return SULFUR;
        if (b.is(Biomes.DEEP_DARK)) return DEEP;
        if (b.is(Biomes.LUSH_CAVES)) return LUSH;
        if (b.is(Biomes.DRIPSTONE_CAVES)) return DRIP;
        return NONE;
    }
    static int kindAt(int[] kind, int cells, int x0, int z0, int minY, int x, int y, int z) {
        int cy = (y - minY) >> 2;
        if (cy < 0 || cy >= cells) return NONE;
        return kind[(cy * 4 + ((z - z0) >> 2)) * 4 + ((x - x0) >> 2)];
    }

    static boolean allowedAt(boolean[] decorAllowed, int cells, int x0, int z0, int minY, int x, int y, int z) {
        if (decorAllowed == null) return true;
        int cy = (y - minY) >> 2;
        if (cy < 0 || cy >= cells) return false;
        int dx = x - x0, dz = z - z0;
        if (dx < 0 || dx >= 16 || dz < 0 || dz >= 16) return true;
        return decorAllowed[(cy * 4 + (dz >> 2)) * 4 + (dx >> 2)];
    }

    // ---- rock of the special caves ------------------------------------------------------------------------------------

    /** The open surface of a column - the first air over its ground - from WORLD_SURFACE_WG down past leaves, trunks, the
     * caps of huge mushrooms and plants (water and solid ground stop it). */
    static int openSurface(WorldGenLevel level, int x, int z, BlockPos.MutableBlockPos p) {
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1, min = level.getMinY();
        for (; y > min; y--) {
            BlockState s = level.getBlockState(p.set(x, y, z));
            if (s.isAir() || s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.is(Blocks.RED_MUSHROOM_BLOCK) || s.is(Blocks.BROWN_MUSHROOM_BLOCK)
                    || s.is(Blocks.MUSHROOM_STEM) || s.is(Blocks.BEE_NEST) || s.getFluidState().isEmpty() && s.canBeReplaced()) continue;
            break;
        }
        return y + 1;
    }

    private static MagmaVents dress(WorldGenLevel level, ChunkAccess chunk, int[] kind, boolean[] decorAllowed, int cells, int x0, int z0, int minY,
                                    long seed, int[] surface, int[] ground, IceDecor iceDecor, java.util.List<BoundingBox> boxes,
                                    BlockPos.MutableBlockPos p, BlockPos.MutableBlockPos q) {
        MagmaVents vents = null;
        // The air round the dressed cells, read once per block: dressing never makes or removes air (its blocks replace rock,
        // and water by ice), so the neighbour tests read this mask instead of the region up to seven times per block of the
        // hot bottom (about 40 000 reads a chunk - code review 30.11). The same blocks as before.
        boolean[][] air = new boolean[cells * 4 + 2][];
        for (int cy = 0; cy < cells; cy++) {
            boolean dressed = iceDecor != null && iceDecor.icySection(cy >> 2);
            for (int c = 0; c < 16 && !dressed; c++) { int k = kind[cy * 16 + c]; dressed = k == MAGMA || isIce(k) || k == SULFUR || k == DEEP; }
            if (!dressed) continue;
            for (int y = cy * 4 - 1; y <= cy * 4 + 4; y++) if (air[y + 1] == null) air[y + 1] = airLayer(level, chunk, x0, z0, minY + y, cells * 4, minY, p);
        }
        // The sections that hold water (the ice caves freeze it), by their palette: an ice cell of plain rock with no air
        // round it has nothing to dress - its blocks were all read (up to 30 000 reads a chunk under frozen land).
        boolean[] wet = new boolean[chunk.getSectionsCount()];
        for (int i = 0; i < wet.length; i++) {
            net.minecraft.world.level.chunk.LevelChunkSection s = chunk.getSection(i);
            wet[i] = !s.hasOnlyAir() && s.maybeHas(b -> b.is(Blocks.WATER));
        }
        for (int cy = 0; cy < cells; cy++) {
            int secIdx = cy >> 2;
            net.minecraft.world.level.chunk.LevelChunkSection sec = chunk.getSection(secIdx);
            boolean icy = iceDecor != null && iceDecor.icySection(secIdx);
            boolean water = icy && wet[secIdx];
            for (int cz = 0; cz < 4; cz++) for (int cx = 0; cx < 4; cx++) {
                int sampled = kind[(cy * 4 + cz) * 4 + cx];
                // The tubes are dressed by their own model (tubes), not by the cells of their biome.
                if (!icy && (sampled == NONE || sampled == LUSH || sampled == DRIP || sampled == TUBES)) continue;
                for (int dy = 0; dy < 4; dy++) for (int dz = 0; dz < 4; dz++) for (int dx = 0; dx < 4; dx++) {
                    int lx = cx * 4 + dx, lz = cz * 4 + dz;
                    int x = x0 + lx, y = minY + cy * 4 + dy, z = z0 + lz;
                    // Never the open surface or the soil just under it (packed ice strewn on cliffs, audit 30.11).
                    if (y >= surface[lz << 4 | lx] - SURFACE_KEEP) continue;
                    int ly = y - minY + 1, i = (lz + 1) * 18 + (lx + 1);
                    boolean up = air[ly + 1][i], down = air[ly - 1][i];
                    boolean side = air[ly][i + 1] || air[ly][i - 1] || air[ly][i + 18] || air[ly][i - 18];
                    // Fast path for buried blocks: only water blocks in icy sections need freezing.
                    if (!up && !down && !side) {
                        if (!water) continue;
                        BlockState bs = sec.getBlockState(lx, y & 15, lz);
                        if (!bs.is(Blocks.WATER) || !bs.getFluidState().isSource()) continue;
                        int k = iceDecor.kind(x, y, z);
                        if (isIce(k) && iceDecor.decorAllowed(x, y, z) && !iceDecor.thermal(x, y, z) && !IceDecor.brittleAbove(level, x, y, z, q))
                            level.setBlock(p.set(x, y, z), Blocks.ICE.defaultBlockState(), 2);
                        continue;
                    }
                    int k = icy ? iceDecor.kind(x, y, z) : sampled;
                    if (k == NONE || k == LUSH || k == DRIP || k == TUBES) continue;
                    if (decorAllowed != null) {
                        boolean ok = isIce(k) ? iceDecor.decorAllowed(x, y, z) : decorAllowed[(cy * 4 + cz) * 4 + cx];
                        if (!ok) continue;
                    }
                    BlockState s = sec.getBlockState(lx, y & 15, lz);
                    // The water itself freezes: a block standing in it with its water (a stalagmite, lichen, leaves) stays as it is.
                    if (isIce(k)) {
                        if (iceDecor.thermal(x, y, z)) continue;
                        if (s.is(Blocks.WATER) && s.getFluidState().isSource()) {
                            if (!IceDecor.brittleAbove(level, x, y, z, q)) level.setBlock(p.set(x, y, z), Blocks.ICE.defaultBlockState(), 2);
                            continue;
                        }
                        // Lateral and bottom permafrost feathering: gently break up vanilla 26.4 packed_ice right at
                        // the biome margin into frosted rock & calcite so caves exit minecraft:ice_caves naturally.
                        if (k == ICE && s.is(Blocks.PACKED_ICE)) {
                            double edge = iceDecor.edgeBlend(x, y, z);
                            if (edge > 0) {
                                BlockState feathered = iceEdgeFeather(seed, x, y, z, edge, unit(seed, x, y, z));
                                if (feathered != null) level.setBlock(p.set(x, y, z), feathered, 2);
                            }
                            continue;
                        }
                    }
                    // Rock of the cave and the soil the surface rules laid on shallow cave floors (grass in the dark).
                    if (!s.is(BlockTags.BASE_STONE_OVERWORLD) && !s.is(Blocks.DIRT) && !s.is(Blocks.GRAVEL) && !s.is(Blocks.GRASS_BLOCK)
                            && !s.is(Blocks.COARSE_DIRT) && !s.is(Blocks.PODZOL) && !s.is(Blocks.ROOTED_DIRT)) continue;
                    p.set(x, y, z);
                    double u = unit(seed, x, y, z);
                    BlockState now = switch (k) {
                        case MAGMA -> hot(level, seed, x, y, z, up, down, u, q);
                        case ICE, UPPER_ICE -> ice(seed, x, y, z, up, down, u, ground[lz << 4 | lx],
                                k == UPPER_ICE ? iceDecor.splitAboveDeep(x, z) : minY);
                        case SULFUR -> sulfur(level, seed, x, y, z, up, u, q);
                        case DEEP -> sculk(seed, x, y, z, up, down, side);
                        default -> null;
                    };
                    if (now != null) {
                        // Never replace soil/rock directly beneath an existing plant (e.g. azalea/grass spilled from a neighbour chunk).
                        BlockState above = level.getBlockState(q.set(x, y + 1, z));
                        if (above.isAir() || above.isSolid() || !above.getFluidState().isEmpty()) {
                            level.setBlock(p, now, 2);
                        }
                    }
                    if (k == MAGMA && y > minY + DEEP_LAVA) {
                        if (vents == null) vents = new MagmaVents(level, chunk, seed, x0, z0, boxes);
                        vents.exposed(lx, y, lz, up, down);
                    }
                }
            }
        }
        return vents;
    }

    /** Whether each block of a layer (the chunk and the ring round it, 18 x 18) is air. Out of the world: air, as the
     * region answers there. */
    private static boolean[] airLayer(WorldGenLevel level, net.minecraft.world.level.chunk.ChunkAccess chunk, int x0, int z0, int y, int height, int minY,
                                      BlockPos.MutableBlockPos p) {
        boolean[] a = new boolean[18 * 18];
        if (y < minY || y >= minY + height) { java.util.Arrays.fill(a, true); return a; }
        net.minecraft.world.level.chunk.LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y));
        int ly = y & 15;
        if (section.hasOnlyAir()) {
            for (int dz = 0; dz < 16; dz++) java.util.Arrays.fill(a, (dz + 1) * 18 + 1, (dz + 1) * 18 + 17, true);
        } else if (mayAir(section)) {
            for (int dz = 0; dz < 16; dz++) {
                int row = (dz + 1) * 18 + 1;
                for (int dx = 0; dx < 16; dx++) a[row + dx] = section.getBlockState(dx, ly, dz).isAir();
            }
        }
        // Border ring (68 columns from neighbours): always read via level.
        for (int dx = -1; dx <= 16; dx++) {
            a[dx + 1] = level.getBlockState(p.set(x0 + dx, y, z0 - 1)).isAir();
            a[17 * 18 + dx + 1] = level.getBlockState(p.set(x0 + dx, y, z0 + 16)).isAir();
        }
        for (int dz = 0; dz < 16; dz++) {
            int row = (dz + 1) * 18;
            a[row] = level.getBlockState(p.set(x0 - 1, y, z0 + dz)).isAir();
            a[row + 17] = level.getBlockState(p.set(x0 + 16, y, z0 + dz)).isAir();
        }
        return a;
    }

    /** Hot bottom: lava channels and pools held by rock, magma and smooth basalt in the floors - in patches round the
     * lava (the glowing crust of a cooling flow), not strewn block by block (a speckled floor of 26-46% magma, audit
     * 30.11, seed 1337). */
    private static BlockState hot(WorldGenLevel level, long seed, int x, int y, int z, boolean floor, boolean roof, double u, BlockPos.MutableBlockPos q) {
        if (!floor) return hotWall(seed, x, y, z, roof, u);
        return switch (hotFloor(seed, x, z, u)) {
            case FLOOR_LAVA -> held(level, x, y, z, q) ? Blocks.LAVA.defaultBlockState() : hotCrust(seed, x, z, u);
            case FLOOR_MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
            case FLOOR_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
            case FLOOR_BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
            default -> null;
        };
    }
    /** What the floor of the hot bottom at (x, z) is (u: the block's own random value): lava (where rock holds it), magma,
     * smooth basalt, blackstone or plain rock. */
    static final int FLOOR_ROCK = 0, FLOOR_LAVA = 1, FLOOR_MAGMA = 2, FLOOR_BASALT = 3, FLOOR_BLACKSTONE = 4;
    static int hotFloor(long seed, int x, int z, double u) {
        double channel = Math.abs(noise(seed, 11, x, z, 44));
        double pool = noise(seed, 12, x, z, 22);
        if (channel < 0.045 || pool > 0.42) return FLOOR_LAVA;
        return hotCrustKind(seed, x, z, u, channel, pool);
    }
    /** The floor where lava would run but the rock does not hold it. */
    private static BlockState hotCrust(long seed, int x, int z, double u) {
        double channel = Math.abs(noise(seed, 11, x, z, 44)), pool = noise(seed, 12, x, z, 22);
        return switch (hotCrustKind(seed, x, z, u, channel, pool)) {
            case FLOOR_MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
            case FLOOR_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
            case FLOOR_BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
            default -> null;
        };
    }
    private static int hotCrustKind(long seed, int x, int z, double u, double channel, double pool) {
        // Crust: magma near the lava (channel and pool fields) and in patches of its own, a ragged edge of a block.
        double near = Math.max(0.12 - channel, pool - 0.3), patch = noise(seed, 13, x, z, 9) + 0.12 * (u - 0.5);
        if (near > 0 && u < 0.85 || patch > 0.3) return FLOOR_MAGMA;
        if (noise(seed, 14, x, z, 13) + 0.1 * (u - 0.5) > 0.36) return FLOOR_BASALT;
        // Blackstone where the last flows cooled in the hollows of the floor.
        if (noise(seed, 18, x, z, 17) + 0.1 * (u - 0.5) > 0.38) return FLOOR_BLACKSTONE;
        return FLOOR_ROCK;
    }
    /** Whether the floor at (x, z) of the hot bottom stays plain rock: no lava, no magma there (CaveSpot: a place to stand). */
    static boolean hotFloorSafe(long seed, int x, int z) {
        double channel = Math.abs(noise(seed, 11, x, z, 44)), pool = noise(seed, 12, x, z, 22);
        return channel > 0.14 && pool < 0.26 && noise(seed, 13, x, z, 9) < 0.22;
    }
    /** Walls and roof of the hot bottom (user 30.11: "the lava cave looks fine but still empty and raw, the roof and the
     * walls above all"): the rock baked by the heat under it - basalt in columns on the roof and in streaks down the
     * walls, smooth basalt where the lava once glazed it, blackstone in bands, magma in veins still molten inside. */
    private static BlockState hotWall(long seed, int x, int y, int z, boolean roof, double u) {
        // Veins: thin sheets of magma running through the rock, within VEIN blocks of the zero surface of a slanted field -
        // the distance in blocks (field over its gradient), not a band of the field: where the field lay flat near zero
        // the band spread into plates of 30-40 blocks on the roofs (audit 30.11, seed 2718281828 X226-233 Y-90 Z-22..-15).
        if (vein(seed, x, y, z)) return Blocks.MAGMA_BLOCK.defaultBlockState();
        double patch = noise(seed, 17, x + 0.5 * y, z + 0.5 * y, 10) + 0.14 * (u - 0.5);
        if (roof) return patch > -0.05 ? BASALT_Y : patch > -0.3 ? Blocks.SMOOTH_BASALT.defaultBlockState() : null;
        // Bands: layers a few blocks thick following the height, stretched along the cave.
        double band = noise(seed, 16, x * 0.25 + y * 1.3, z * 0.25 - y * 0.9, 12);
        if (band > 0.26) return Blocks.BLACKSTONE.defaultBlockState();
        if (patch > 0.2) return Blocks.SMOOTH_BASALT.defaultBlockState();
        if (patch < -0.22) return BASALT_Y;
        return null;
    }
    private static final BlockState BASALT_Y = Blocks.BASALT.defaultBlockState().setValue(RotatedPillarBlock.AXIS, net.minecraft.core.Direction.Axis.Y);
    /** Half thickness of a magma vein (blocks). */
    static final double VEIN = 0.5;
    /** Whether (x, y, z) lies within VEIN blocks of the zero surface of the vein field: sheets that stand steeply (the
     * field is slanted along (0.8, 1, -0.6)), so they cross a roof or a wall in thin lines. */
    static boolean vein(long seed, int x, int y, int z) {
        double a = x + 0.8 * y, b = z - 0.6 * y, n = noise(seed, 15, a, b, 30);
        // The field changes by about 0.05 a block: farther than this from zero no vein can be near.
        if (Math.abs(n) > 0.08) return false;
        double ga = noise(seed, 15, a + 1, b, 30) - n, gb = noise(seed, 15, a, b + 1, 30) - n, gy = 0.8 * ga - 0.6 * gb;
        double g = Math.sqrt(ga * ga + gb * gb + gy * gy);
        return g > 1e-4 && Math.abs(n) < VEIN * g;
    }

    // A non-replaceable block (e.g. a sculk vein) may have no face that can bear rock or contain a pool.
    private static boolean rockFace(WorldGenLevel level, BlockPos pos, BlockState state, Direction face) {
        return CaveWater.solid(state) && !state.hasBlockEntity() && state.isFaceSturdy(level, pos, face);
    }

    /** The hot bottom in the open: basalt dripped from the roof (short pendants and, where the hall is low, columns down
     * to the floor) and blackstone knobs on the floor - the shapes of cooled lava, after the rock is dressed. Only in air
     * of hot cells, only inside the chunk; the lava and magma of the floor are left as they are. */
    static void hotRock(WorldGenLevel level, net.minecraft.world.level.chunk.ChunkAccess chunk, int[] kind, boolean[] decorAllowed, int cells, int x0, int z0, int minY,
                                long seed, BlockPos.MutableBlockPos p) {
        int top = minY + cells * 4;
        for (int cy = 0; cy < cells; cy++) {
            boolean hotCell = false;
            for (int c = 0; c < 16 && !hotCell; c++) hotCell = kind[cy * 16 + c] == MAGMA;
            if (!hotCell) continue;
            for (int dy = 0; dy < 4; dy++) {
                int y = minY + cy * 4 + dy;
                if (y <= minY + DEEP_LAVA + 1 || y >= top - 1) continue;
                for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                    int x = x0 + dx, z = z0 + dz;
                    if (kindAt(kind, cells, x0, z0, minY, x, y, z) != MAGMA
                            || !allowedAt(decorAllowed, cells, x0, z0, minY, x, y, z)) continue;
                    BlockState here = block(chunk, dx, y, dz);
                    if (!here.isAir()) continue;
                    BlockState above = block(chunk, dx, y + 1, dz);
                    double u = unit(seed ^ 0x6A7EL, x, y, z);
                    if (!above.isAir() && !above.is(Blocks.MAGMA_BLOCK) && rockFace(level, p.set(x, y + 1, z), above, Direction.DOWN)) {
                        // Pendants in clusters, a column where the floor is close.
                        if (noise(seed, 19, x, z, 11) < 0.05 || u > 0.09) continue;
                        int run = 0;
                        while (run < 8 && y - run > minY + DEEP_LAVA + 1 && block(chunk, dx, y - run, dz).isAir()) run++;
                        BlockState under = block(chunk, dx, y - run, dz);
                        boolean floor = run < 8 && rockFace(level, p.set(x, y - run, z), under, Direction.UP);
                        int len = floor && run <= 4 && u < 0.03 ? run : Math.min(run - 2, 1 + (int) (u * 30));
                        boolean allAllowed = true;
                        for (int i = 0; i < len && allAllowed; i++) {
                            allAllowed = allowedAt(decorAllowed, cells, x0, z0, minY, x, y - i, z);
                        }
                        if (!allAllowed) continue;
                        for (int i = 0; i < len; i++) level.setBlock(p.set(x, y - i, z), BASALT_Y, 2);
                    } else {
                        BlockState below = block(chunk, dx, y - 1, dz);
                        // A knob of blackstone on a plain floor (never on the lava or its crust).
                        if (u < 0.012 && !below.is(Blocks.MAGMA_BLOCK) && rockFace(level, p.set(x, y - 1, z), below, Direction.UP)
                                && above.isAir()
                                && hotFloorSafe(seed, x, z))
                            level.setBlock(p.set(x, y, z), u < 0.006 ? Blocks.BLACKSTONE.defaultBlockState() : BASALT_Y, 2);
                    }
                }
            }
        }
    }
    private static BlockState block(net.minecraft.world.level.chunk.ChunkAccess chunk, int dx, int y, int dz) {
        if (y < chunk.getMinY() || y >= chunk.getMinY() + chunk.getHeight()) return Blocks.AIR.defaultBlockState();
        return chunk.getSection(chunk.getSectionIndex(y)).getBlockState(dx, y & 15, dz);
    }
    /** Blocks under the open surface of a column that keep their own rock. */
    static final int SURFACE_KEEP = 3;
    /** Whether a liquid at (x, y, z) stays in place: rock or liquid beside it and rock under it. */
    static boolean held(WorldGenLevel level, int x, int y, int z, BlockPos.MutableBlockPos q) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockState n = level.getBlockState(q.set(x + side.getStepX(), y, z + side.getStepZ()));
            if (n.getFluidState().isEmpty() ? !rockFace(level, q, n, side.getOpposite()) : !n.getFluidState().isSource()) return false;
        }
        BlockState below = level.getBlockState(q.set(x, y - 1, z));
        return rockFace(level, q, below, Direction.UP);
    }
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Ice caves: natural frosted alpine floor & walls high up, smoothly ramping packed_ice, blue_ice and inclined
     * calcite seams over the 32 blocks approaching iceSplit so crossing into vanilla 26.4 minecraft:ice_caves is seamless. */
    private static BlockState ice(long seed, int x, int y, int z, boolean floor, boolean roof, double u, int ground, int split) {
        double depth = ground - y;
        double n = noise(seed, 21, x, z, 18) + 0.4 * noise(seed, 22, x + y, z - y, 9);
        // Smooth vertical transition over the bottom 32 blocks of the upper tier toward vanilla ice_cave_bands.
        double prox = (y >= split && y < split + 32 && depth > 10) ? Math.clamp(1.0 - (y - split) / 32.0, 0, 1) : 0.0;
        double bandField = Math.sin(0.062 * x + 0.10 * z + 0.52 * y + n * 1.15);
        if (floor) {
            if (depth < 14 && prox < 0.25 && u < 0.34) return Blocks.SNOW_BLOCK.defaultBlockState();
            if (prox > 0.2 && Math.abs(bandField) < prox * 0.24) return Blocks.CALCITE.defaultBlockState();
            if (prox > 0.5 && n > 0.34) return Blocks.BLUE_ICE.defaultBlockState();
            double packCut = 0.64 + 0.30 * prox;
            return u < packCut ? Blocks.PACKED_ICE.defaultBlockState() : u < 0.90 + 0.08 * prox ? Blocks.ICE.defaultBlockState() : null;
        }
        // Inclined calcite bands emerge smoothly across the 32-block transition zone, matching vanilla ice_cave_bands.
        if (prox > 0 && Math.abs(bandField) < prox * 0.36) return Blocks.CALCITE.defaultBlockState();
        // Occasional thin frost-calcite streaks even higher in deep alpine caves.
        if (depth > 22 && Math.abs(bandField) < 0.07 && n > 0.22) return Blocks.CALCITE.defaultBlockState();
        if (depth > 16 && n > 0.40 - 0.12 * prox) return Blocks.BLUE_ICE.defaultBlockState();
        // Packed-ice wall/ceiling coverage ramps smoothly from ~55% high up to ~98% right at iceSplit.
        double wallThreshold = (roof ? 0.06 : -0.08) - 1.15 * prox;
        if (n + 0.18 * (u - 0.5) > wallThreshold) return Blocks.PACKED_ICE.defaultBlockState();
        return null;
    }

    /** Softens the outer lateral and lower margins of vanilla minecraft:ice_caves packed_ice walls so tunnels
     * exiting the permafrost lens transition organically through frosted rock and calcite instead of a 1-block cliff. */
    private static BlockState iceEdgeFeather(long seed, int x, int y, int z, double edge, double u) {
        double n = noise(seed, 23, x + 0.45 * y, z - 0.45 * y, 10) + 0.22 * (u - 0.5);
        double threshold = 0.62 - 0.85 * edge;
        if (n > threshold) return null;
        if (n > threshold - 0.16) return Blocks.CALCITE.defaultBlockState();
        return (y < 0 ? Blocks.DEEPSLATE : Blocks.STONE).defaultBlockState();
    }

    /** Lava tubes from their model (LavaTubes): every rock face of the tube air - the walls, the roof, the floor and the
     * rim of its windows - is dressed, whatever cells the biome of the tube covers (the biome keeps a cell under the
     * ground, the tube may come closer). */
    /** Returns the columns of the chunk with a tube under them (or near: the ring of a column beside one), null if none. */
    private static boolean[] tubes(WorldGenLevel level, ChunkAccess chunk, LandformDensity.World landforms, HydroField field,
                                   int x0, int z0, int minY, int cells, boolean[] decorAllowed,
                                   dev.freshgenerator.core.tree.FreshWorldConfig filterCfg, long seed, int[] surfaces, int[] ground, Cols cols,
                                   java.util.List<BoundingBox> boxes, BlockPos.MutableBlockPos p, BlockPos.MutableBlockPos q) {
        if (landforms == null) return null;
        HydroField.Column column = new HydroField.Column();
        // The tube of every column of the chunk and of the ring round it (the rim of a window lies beside its hole).
        double[][] span = new double[18 * 18][];
        boolean any = false;
        for (int dz = -1; dz <= 16; dz++) for (int dx = -1; dx <= 16; dx++) {
            double[] t = UnderLayers.tube(landforms, field, column, x0 + dx, z0 + dz);
            span[(dz + 1) * 18 + dx + 1] = t;
            any |= t != null;
        }
        if (!any) return null;
        boolean[] tubed = new boolean[256];
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int i = (dz + 1) * 18 + dx + 1;
            tubed[dz << 4 | dx] = span[i] != null || span[i - 1] != null || span[i + 1] != null || span[i - 18] != null || span[i + 18] != null;
        }
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int i = (dz + 1) * 18 + dx + 1;
            double[] t = span[i];
            // A column beside the tube holds its side wall: dressed over the span of its neighbour (the walls of the
            // tubes stayed plain stone, 366 blocks of stone against 33 of basalt on the walls, audit 01.12).
            boolean wall = t == null;
            if (wall) {
                for (int d = 0; d < 4; d++) {
                    int n = d == 0 ? i - 1 : d == 1 ? i + 1 : d == 2 ? i - 18 : i + 18;
                    if (span[n] != null && (t == null || span[n][1] - span[n][0] > t[1] - t[0])) t = span[n];
                }
            }
            if (t == null) continue;
            int x = x0 + dx, z = z0 + dz, surface = surfaces[dz << 4 | dx];
            int lo = (int) Math.floor(t[0]) - 1, hi = (int) Math.min(Math.ceil(t[1]), surface) + 1;
            // The rim of a window: the walls of the hole are the rock of the flow up to its soil, not the stone beneath
            // (audit 30.11, seed 20251130 X3884 Z4652: plain stone walls over a basalt tube).
            if (!wall && t[2] == 0 && (window(span, dx + 2, dz + 1) || window(span, dx, dz + 1) || window(span, dx + 1, dz + 2) || window(span, dx + 1, dz)))
                hi = Math.max(hi, surface - 3);
            // A wall column beside a window keeps the soil of its rim (the span of the window reaches the sky).
            if (wall) hi = Math.min(hi, surface - SURFACE_KEEP);
            for (int y = lo; y <= hi; y++) {
                if (!allowedAt(decorAllowed, cells, x0, z0, minY, x, y, z)) continue;
                p.set(x, y, z);
                BlockState s = level.getBlockState(p);
                if (!s.is(BlockTags.BASE_STONE_OVERWORLD) && !s.is(Blocks.DIRT) && !s.is(Blocks.GRAVEL) && !s.is(Blocks.GRASS_BLOCK)
                        && !s.is(Blocks.COARSE_DIRT) && !s.is(Blocks.PODZOL) && !s.is(Blocks.ROOTED_DIRT)) continue;
                boolean up = air(level, q.setWithOffset(p, 0, 1, 0)), down = air(level, q.setWithOffset(p, 0, -1, 0));
                boolean side = air(level, q.setWithOffset(p, 1, 0, 0)) || air(level, q.setWithOffset(p, -1, 0, 0))
                        || air(level, q.setWithOffset(p, 0, 0, 1)) || air(level, q.setWithOffset(p, 0, 0, -1));
                if (!up && !down && !side) continue;
                BlockState rock = tube(up, unit(seed, x, y, z));
                if (!up && !down && y < surface - SURFACE_KEEP
                        && (boxes.isEmpty() || !CaveWater.nearPiece(boxes, x, y, y, z)))
                    rock = TubeInterior.stain(seed, x, y, z, surface - y, cols.setting[dz << 4 | dx], rock);
                level.setBlock(p, rock, 2);
            }
        }
        new TubeInterior(level, seed, x0, z0, boxes, filterCfg).dress(chunk, span, surfaces, ground, cols.setting);
        return tubed;
    }

    /** The throat of a ponor's swallow hole (Landforms.Ponor, HydroAquifer): the soil round the hole gives way to the
     * bare broken rock of its throat - stone, cobblestone, mossy cobblestone - on the ground within PONOR_THROAT blocks of
     * its centre and on the walls of the shaft down to PONOR_WALL blocks under the surface (a swallow hole never opens in
     * a lawn). Only blocks open to air or water; only soil and stone are replaced. */
    /** Returns the columns of the chunk in the throat of a swallow hole (null if none): the cave dressing leaves them bare. */
    private static boolean[] ponors(WorldGenLevel level, LandformDensity.World landforms, HydroField field, int x0, int z0, long seed, int[] surfaces,
                                    BlockPos.MutableBlockPos p, BlockPos.MutableBlockPos q) {
        if (landforms == null) return null;
        boolean[] throat = null;
        // The throat round the mouth of each swallow hole the drainage model has (HydroField.ponorHole; none under a lake),
        // its reach grown with the width of the stream (the shaft of HydroAquifer). Once per ponor.
        java.util.HashMap<dev.freshgenerator.core.Landforms.Ponor, double[]> holes = new java.util.HashMap<>();
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int x = x0 + dx, z = z0 + dz;
            dev.freshgenerator.core.Landforms.Ponor pn = landforms.ponorNear(x, z, HydroField.PONOR_REACH + 12);
            if (pn == null) continue;
            double[] hole = holes.computeIfAbsent(pn, k -> {
                double[] m = field.ponorHole(k.x, k.z);
                if (m == null) return new double[0];
                HydroField.Column c = new HydroField.Column();
                field.column((int) Math.floor(m[0]), (int) Math.floor(m[1]), c);
                return c.kind == HydroField.LAKE ? new double[0] : new double[]{m[0], m[1], Math.max(PONOR_THROAT, Math.min(6, m[2] / 2 + 1) + 2.5)};
            });
            if (hole.length == 0 || Math.hypot(x + 0.5 - hole[0], z + 0.5 - hole[1]) > hole[2] + 2) continue;
            if (throat == null) throat = new boolean[256];
            throat[dz << 4 | dx] = true;
            if (Math.hypot(x + 0.5 - hole[0], z + 0.5 - hole[1]) > hole[2]) continue;
            int surface = surfaces[dz << 4 | dx];
            for (int y = surface - PONOR_WALL; y <= surface; y++) {
                p.set(x, y, z);
                BlockState s = level.getBlockState(p);
                if (!s.is(BlockTags.BASE_STONE_OVERWORLD) && !s.is(Blocks.DIRT) && !s.is(Blocks.GRASS_BLOCK) && !s.is(Blocks.COARSE_DIRT)
                        && !s.is(Blocks.PODZOL) && !s.is(Blocks.ROOTED_DIRT) && !s.is(Blocks.MUD) && !s.is(Blocks.MOSS_BLOCK)) continue;
                boolean open = false;
                for (int d = 0; d < 5 && !open; d++) {
                    q.setWithOffset(p, d == 0 ? 1 : d == 1 ? -1 : 0, d == 4 ? 1 : 0, d == 2 ? 1 : d == 3 ? -1 : 0);
                    BlockState n = level.getBlockState(q);
                    open = n.isAir() || !n.getFluidState().isEmpty();
                }
                if (!open) continue;
                double u = unit(seed ^ 0x50C0L, x, y, z);
                level.setBlock(p, u < 0.45 ? Blocks.STONE.defaultBlockState() : u < 0.75 ? Blocks.COBBLESTONE.defaultBlockState()
                        : Blocks.MOSSY_COBBLESTONE.defaultBlockState(), 2);
                q.set(x, y + 1, z);
                BlockState up = level.getBlockState(q);
                if (!up.isAir() && up.getFluidState().isEmpty() && !up.isSolid() && !up.canSurvive(level, q)) {
                    if (up.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                            && up.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                            && level.getBlockState(q.set(x, y + 2, z)).is(up.getBlock())) {
                        level.setBlock(q, Blocks.AIR.defaultBlockState(), 2);
                    }
                    level.setBlock(q.set(x, y + 1, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        return throat;
    }
    static final double PONOR_THROAT = 4.5;
    static final int PONOR_WALL = 8;

    /** Whether the column at (i, j) of the ring array lies under a window of its tube. */
    private static boolean window(double[][] span, int i, int j) {
        double[] t = span[j * 18 + i];
        return t != null && t[2] > 0;
    }

    /** Lava tubes: basalt walls and roof, a floor of smooth basalt, basalt and tuff. */
    private static BlockState tube(boolean floor, double u) {
        if (floor) return u < 0.55 ? Blocks.SMOOTH_BASALT.defaultBlockState() : u < 0.78 ? Blocks.BASALT.defaultBlockState() : Blocks.TUFF.defaultBlockState();
        return u < 0.62 ? Blocks.BASALT.defaultBlockState().setValue(RotatedPillarBlock.AXIS, net.minecraft.core.Direction.Axis.Y) : Blocks.SMOOTH_BASALT.defaultBlockState();
    }

    /** The deep dark: the sculk climbs the walls and spreads over the roofs in patches (the floors carry the native sculk
     * patches) - its halls had sculk on the floor and bare deepslate up the walls (audit 01.12). Not in the floor. */
    private static BlockState sculk(long seed, int x, int y, int z, boolean floor, boolean roof, boolean side) {
        if (floor) return null;
        double n = noise(seed, 61, x + 0.35 * y, z - 0.35 * y, 9) + 0.35 * noise(seed, 62, x - 0.2 * y, z + 0.2 * y, 4);
        return n > (roof && !side ? 0.32 : 0.16) ? Blocks.SCULK.defaultBlockState() : null;
    }

    /** Sulfur caves: travertine floors (calcite) and hot pools - water held by rock with magma under it. */
    private static BlockState sulfur(WorldGenLevel level, long seed, int x, int y, int z, boolean floor, double u, BlockPos.MutableBlockPos q) {
        if (!floor) return null;
        double n = noise(seed, 31, x, z, 16);
        if (n > 0.38 && held(level, x, y, z, q)) {
            // Over hot rock the pool boils: magma under the water.
            level.setBlock(q.set(x, y - 1, z), (u < 0.6 ? Blocks.MAGMA_BLOCK : Blocks.CALCITE).defaultBlockState(), 2);
            return Blocks.WATER.defaultBlockState();
        }
        if (n > 0.08 || u < 0.25) return Blocks.CALCITE.defaultBlockState();
        return null;
    }

    // ---- crystal halls ------------------------------------------------------------------------------------------------

    /** Chance that a chunk with a deep hot chamber holds giant crystals, and the height below which they grow. */
    static final double CRYSTAL_CHANCE = 0.05;
    static final int CRYSTAL_TOP = -55;

    /** Giant crystals of the deepest geothermal chambers (the Cave of the Crystals at Naica, Mexico: beams grown in hot
     * mineral water over half a million years): amethyst beams leaning out of the floor and walls into the open hall,
     * budding amethyst in them, druses at their tips, calcite at their feet. Rare: a chunk whose sulfur cells below Y-55
     * hold a large open space. */
    static void crystals(WorldGenLevel level, int[] kind, boolean[] decorAllowed, int cells, int x0, int z0, int minY, long seed, BlockPos.MutableBlockPos p) {
        long id = GradientNoise.mix(seed ^ 0x3C6EF372FE94F82BL ^ GradientNoise.mix(x0 * 0x9E3779B97F4A7C15L + z0 * 0xC2B2AE3D27D4EB4FL));
        if (GradientNoise.unit(id, 1, 0) >= CRYSTAL_CHANCE) return;
        // Bases: rock next to open air in deep sulfur cells.
        java.util.List<int[]> bases = new java.util.ArrayList<>();
        int open = 0;
        for (int y = minY + 1; y < CRYSTAL_TOP; y++) for (int z = z0; z < z0 + 16; z++) for (int x = x0; x < x0 + 16; x++) {
            if (kindAt(kind, cells, x0, z0, minY, x, y, z) != SULFUR) continue;
            p.set(x, y, z);
            if (!level.getBlockState(p).isAir()) continue;
            open++;
            if (!allowedAt(decorAllowed, cells, x0, z0, minY, x, y, z) || unit(id, x, y, z) >= 0.02) continue;
            BlockState floor = level.getBlockState(p.set(x, y - 1, z));
            if (rockFace(level, p, floor, Direction.UP)) bases.add(new int[]{x, y, z});
        }
        if (open < 600) return;
        RandomSource r = RandomSource.create(id);
        BlockState amethyst = Blocks.AMETHYST_BLOCK.defaultBlockState(), budding = Blocks.BUDDING_AMETHYST.defaultBlockState();
        int beams = 0;
        for (int[] b : bases) {
            if (beams >= 8) break;
            double a = 2 * Math.PI * r.nextDouble(), up = 0.35 + 0.5 * r.nextDouble();
            double dx = Math.cos(a) * (1 - up), dz = Math.sin(a) * (1 - up), dy = up, l = Math.sqrt(dx * dx + dy * dy + dz * dz);
            dx /= l; dy /= l; dz /= l;
            int len = 5 + r.nextInt(10);
            if (decorAllowed != null) {
                if (!allowedAt(decorAllowed, cells, x0, z0, minY, b[0], b[1] - 1, b[2])) continue;
                double cx = b[0] + 0.5, cy = b[1] + 0.5, cz = b[2] + 0.5;
                boolean beamAllowed = true;
                int lastX = b[0], lastY = b[1], lastZ = b[2];
                for (int i = 0; i < len; i++) {
                    int bx = (int) Math.floor(cx), by = (int) Math.floor(cy), bz = (int) Math.floor(cz);
                    if (bx < x0 || bx > x0 + 15 || bz < z0 || bz > z0 + 15) break;
                    if (!level.getBlockState(p.set(bx, by, bz)).isAir()) break;
                    if (!allowedAt(decorAllowed, cells, x0, z0, minY, bx, by, bz)) { beamAllowed = false; break; }
                    lastX = bx; lastY = by; lastZ = bz;
                    cx += dx; cy += dy; cz += dz;
                }
                if (!beamAllowed || !allowedAt(decorAllowed, cells, x0, z0, minY, lastX, lastY + 1, lastZ)) continue;
            }
            int placed = 0;
            double x = b[0] + 0.5, y = b[1] + 0.5, z = b[2] + 0.5;
            level.setBlock(p.set(b[0], b[1] - 1, b[2]), Blocks.CALCITE.defaultBlockState(), 2);
            int lx = b[0], ly = b[1], lz = b[2];
            for (int i = 0; i < len; i++) {
                int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
                if (bx < x0 || bx > x0 + 15 || bz < z0 || bz > z0 + 15) break;
                p.set(bx, by, bz);
                if (!level.getBlockState(p).isAir()) break;
                level.setBlock(p, r.nextDouble() < 0.12 ? budding : amethyst, 2);
                lx = bx; ly = by; lz = bz; placed++;
                x += dx; y += dy; z += dz;
            }
            if (placed < 3) continue;
            beams++;
            p.set(lx, ly + 1, lz);
            if (level.getBlockState(p).isAir())
                level.setBlock(p, Blocks.AMETHYST_CLUSTER.defaultBlockState().setValue(net.minecraft.world.level.block.AmethystClusterBlock.FACING, net.minecraft.core.Direction.UP), 2);
        }
    }

    // ---- workings of the ancient builders in the deep dark -------------------------------------------------------------

    /** Lattice of the workings and the chance that a cell holds one. */
    static final int WORK_CELL = 176;
    static final double WORK_CHANCE = 0.5;

    /** Farthest a working runs from its start: four segments of up to 52 blocks, and the tunnel half-width. */
    static final int WORK_REACH = 4 * 52 + 4;

    private static void excavations(WorldGenLevel level, int[] kind, boolean[] decorAllowed, int cells, int x0, int z0, int minY, long seed, BlockPos.MutableBlockPos p) {
        // Every cell whose working can reach this chunk (a window of 64 blocks cut 7% of the workings at chunk borders:
        // a dead end on the line x=-816, audit 30.11, seed 7).
        int i0 = Math.floorDiv(x0 - WORK_REACH, WORK_CELL), i1 = Math.floorDiv(x0 + 15 + WORK_REACH, WORK_CELL);
        int j0 = Math.floorDiv(z0 - WORK_REACH, WORK_CELL), j1 = Math.floorDiv(z0 + 15 + WORK_REACH, WORK_CELL);
        for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
            long id = GradientNoise.mix(seed ^ 0x6A09E667F3BCC909L ^ GradientNoise.mix(i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL));
            if (GradientNoise.unit(id, 1, 0) >= WORK_CHANCE) continue;
            double x = (i + 0.2 + 0.6 * GradientNoise.unit(id, 2, 0)) * WORK_CELL, z = (j + 0.2 + 0.6 * GradientNoise.unit(id, 3, 0)) * WORK_CELL;
            double y = -36 - 26 * GradientNoise.unit(id, 4, 0), heading = 2 * Math.PI * GradientNoise.unit(id, 5, 0);
            int segments = 2 + (int) (3 * GradientNoise.unit(id, 6, 0));
            for (int s = 0; s < segments; s++) {
                double len = 22 + 30 * GradientNoise.unit(id, 10 + s, 0), slope = 0.12 * (GradientNoise.unit(id, 20 + s, 0) - 0.5);
                double ex = x + Math.cos(heading) * len, ez = z + Math.sin(heading) * len, ey = y + slope * len;
                carveWorking(level, kind, decorAllowed, cells, x0, z0, minY, id + s, x, y, z, ex, ey, ez, p);
                x = ex; y = ey; z = ez;
                heading += (GradientNoise.unit(id, 30 + s, 0) - 0.5) * 1.6;
            }
        }
    }

    /** One straight tunnel of the workings: 3 wide, 3 high, a worn floor of tiles and bricks, collapses and debris. */
    private static void carveWorking(WorldGenLevel level, int[] kind, boolean[] decorAllowed, int cells, int x0, int z0, int minY, long id,
                                     double ax, double ay, double az, double bx, double by, double bz, BlockPos.MutableBlockPos p) {
        double vx = bx - ax, vz = bz - az, l2 = vx * vx + vz * vz, len = Math.sqrt(l2);
        if (Math.max(ax, bx) + 3 < x0 || Math.min(ax, bx) - 3 > x0 + 15 || Math.max(az, bz) + 3 < z0 || Math.min(az, bz) - 3 > z0 + 15) return;
        BlockPos.MutableBlockPos check = new BlockPos.MutableBlockPos();
        for (int z = z0; z < z0 + 16; z++) for (int x = x0; x < x0 + 16; x++) {
            double t = ((x + 0.5 - ax) * vx + (z + 0.5 - az) * vz) / l2;
            if (t < 0 || t > 1) continue;
            double px = ax + t * vx, pz = az + t * vz, d = Math.hypot(x + 0.5 - px, z + 0.5 - pz);
            if (d > 1.6) continue;
            double along = t * len;
            int floor = (int) Math.floor(ay + t * (by - ay));
            // A collapse every few dozen blocks: the roof came down and filled the tunnel with rubble.
            boolean collapsed = GradientNoise.unit(id, (long) Math.floor(along / 9), 3) < 0.12;
            for (int y = floor; y <= floor + 2; y++) {
                if (kindAt(kind, cells, x0, z0, minY, x, y, z) != DEEP
                        || !allowedAt(decorAllowed, cells, x0, z0, minY, x, y, z)) continue;
                p.set(x, y, z);
                BlockState s = level.getBlockState(p);
                if (collapsed) {
                    if (s.isAir() || s.is(BlockTags.BASE_STONE_OVERWORLD)) level.setBlock(p, unit(id, x, y, z) < 0.6 ? Blocks.COBBLED_DEEPSLATE.defaultBlockState() : Blocks.DEEPSLATE.defaultBlockState(), 2);
                    continue;
                }
                // Rough walls: the edge blocks stay here and there.
                if (d > 1.15 && unit(id, x, y, z) < 0.25) continue;
                // Never open a pocket of water or lava of the aquifer: the rock next to a liquid stays.
                if ((s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(Blocks.DIRT) || s.is(Blocks.GRAVEL) || s.is(BlockTags.ORES)) && !nextToLiquid(level, x, y, z, check)) {
                    double u = unit(id ^ 77, x, y, z);
                    BlockState air = Blocks.CAVE_AIR.defaultBlockState();
                    if (y == floor && u < 0.05) air = Blocks.COBBLED_DEEPSLATE.defaultBlockState();
                    else if (y == floor + 2 && d > 0.9 && u > 0.97) air = Blocks.COBWEB.defaultBlockState();
                    level.setBlock(p, air, 2);
                    if (air.isAir()) {
                        check.set(x, y + 1, z);
                        BlockState up = level.getBlockState(check);
                        if (!up.isAir() && up.getFluidState().isEmpty() && !up.isSolid() && !up.canSurvive(level, check)) {
                            if (up.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                                    && up.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                                    && level.getBlockState(check.set(x, y + 2, z)).is(up.getBlock())) {
                                level.setBlock(check, Blocks.AIR.defaultBlockState(), 2);
                            }
                            level.setBlock(check.set(x, y + 1, z), Blocks.AIR.defaultBlockState(), 2);
                        }
                    }
                }
            }
            // The worn floor of the workings.
            if (!collapsed && kindAt(kind, cells, x0, z0, minY, x, floor - 1, z) == DEEP
                    && allowedAt(decorAllowed, cells, x0, z0, minY, x, floor - 1, z)) {
                p.set(x, floor - 1, z);
                BlockState s = level.getBlockState(p);
                if (s.is(BlockTags.BASE_STONE_OVERWORLD)) {
                    double u = unit(id ^ 91, x, floor, z);
                    BlockState f = u < 0.34 ? Blocks.DEEPSLATE_TILES.defaultBlockState() : u < 0.48 ? Blocks.CRACKED_DEEPSLATE_TILES.defaultBlockState()
                            : u < 0.58 ? Blocks.DEEPSLATE_BRICKS.defaultBlockState() : u < 0.64 ? Blocks.CRACKED_DEEPSLATE_BRICKS.defaultBlockState()
                            : u < 0.72 ? Blocks.SCULK.defaultBlockState() : null;
                    if (f != null) level.setBlock(p, f, 2);
                }
            }
        }
    }

    // ---- underground rivers of the karst -------------------------------------------------------------------------------

    /** Deepest water a river or lake of the karst stands over its floor at the water table (covers vadose keyhole canyons). */
    static final int RIVER_DEPTH = 8;
    /** Rings of columns round the chunk the karst rivers read: 2 rings (20 x 20) allow a pure, symmetric, finite-radius
     * interior/rim classification from immutable CaveVoids with zero chunk-order dependence and zero chunk-border water walls. */
    static final int RIVER_RING = 2;

    static void rivers(WorldGenLevel level, HydroField field, LandformDensity.World landforms, UnderLayers layers,
                       int x0, int z0, int minY, long seed, java.util.List<BoundingBox> boxes,
                       java.util.List<IceLavaCraters.Crater> craters, CaveVoids.Source voids,
                       BlockPos.MutableBlockPos p, BlockPos.MutableBlockPos q) {
        final int cx0 = x0 >> 4, cz0 = z0 >> 4;
        CaveVoids.Snap[] snaps = new CaveVoids.Snap[9];
        snaps[4] = voids.get(cx0, cz0);
        if (snaps[4] == null) return;
        BaseTerrain terrain = field.model().terrain();
        final int m = RIVER_RING, side = 16 + 2 * m;
        // Fast check: skip chunks completely outside any karst zone before reading neighbour chunks or climate lattice.
        boolean anyKarst = false;
        for (int dz = -m; dz < 16 + m && !anyKarst; dz += 4)
            for (int dx = -m; dx < 16 + m; dx += 4)
                if (layers.karst(x0 + dx, z0 + dz) > UnderLayers.KARST - 0.02) { anyKarst = true; break; }
        if (!anyKarst) return;

        ChunkAccess[] chunks = new ChunkAccess[9];
        boolean region = level instanceof net.minecraft.server.level.WorldGenRegion;
        for (int j = 0; j < 3; j++) for (int i = 0; i < 3; i++) {
            int idx = j * 3 + i;
            if (idx != 4) snaps[idx] = voids.get(cx0 - 1 + i, cz0 - 1 + j);
            if (region) chunks[idx] = level.getChunk(cx0 - 1 + i, cz0 - 1 + j);
        }
        int maxY = minY + level.getHeight();
        int wx0 = x0 - 16, wz0 = z0 - 16;

        // Precompute smooth climate eligibility on the 32-block HydroModel lattice covering [x0-m .. x0+15+m] (at most 3x3 nodes).
        int gi0 = (int) Math.floor((x0 - m - 15.5) / 32.0), gj0 = (int) Math.floor((z0 - m - 15.5) / 32.0);
        double[] climGrid = new double[9];
        for (int jj = 0; jj < 3; jj++) for (int ii = 0; ii < 3; ii++) {
            HydroClimate.Setting s = field.model().setting(HydroModel.nodeAt((gi0 + ii) << 5, (gj0 + jj) << 5));
            climGrid[jj * 3 + ii] = (s == HydroClimate.Setting.ARCTIC || s == HydroClimate.Setting.DESERT || s == HydroClimate.Setting.BADLANDS) ? 1.0 : 0.0;
        }

        int[] wl = new int[side * side], fl = new int[side * side];
        boolean any = false;
        for (int dz = -m; dz < 16 + m; dz++) for (int dx = -m; dx < 16 + m; dx++) {
            int i = (dz + m) * side + dx + m;
            wl[i] = Integer.MIN_VALUE;
            int x = x0 + dx, z = z0 + dz;
            double k = layers.karst(x, z);
            if (k <= UnderLayers.KARST) continue;
            // Smooth bilinear climate blend (eliminates 32-block HydroModel grid cliffs along chunk borders).
            double gx = (x - 15.5) / 32.0 - gi0, gz = (z - 15.5) / 32.0 - gj0;
            int ci = Math.clamp((int) Math.floor(gx), 0, 1), cj = Math.clamp((int) Math.floor(gz), 0, 1);
            double fx = Math.clamp(gx - ci, 0, 1), fz = Math.clamp(gz - cj, 0, 1);
            double sx = fx * fx * (3 - 2 * fx), sz = fz * fz * (3 - 2 * fz);
            double c0 = climGrid[cj * 3 + ci] + (climGrid[cj * 3 + ci + 1] - climGrid[cj * 3 + ci]) * sx;
            double c1 = climGrid[(cj + 1) * 3 + ci] + (climGrid[(cj + 1) * 3 + ci + 1] - climGrid[(cj + 1) * 3 + ci]) * sx;
            double climateBlock = c0 + (c1 - c0) * sz;
            if (climateBlock >= 0.90) continue;

            double ground = terrain.at(x, z);
            if (ground < 58 || UnderLayers.coastal(terrain, x, z)) continue;
            double geo = layers.geothermal(landforms, x, z);
            if (geo >= 0.20) continue;

            // Smoothly taper the water table downward near karst, climate, geothermal, coastal and deep-dark margins so
            // underground rivers naturally shallow onto their beds instead of stopping in abrupt cliffs.
            double baseTable = layers.table(terrain, x, z);
            double karstDrop = 6.0 * (1.0 - smooth01(UnderLayers.KARST, UnderLayers.KARST + 0.025, k));
            double climDrop = 6.0 * smooth01(0.15, 0.90, climateBlock);
            double geoDrop = 6.0 * smooth01(0.14, 0.20, geo);
            double groundDrop = 6.0 * (1.0 - smooth01(58.0, 66.0, ground));
            double deepDrop = 0.0;
            if (baseTable < layers.deepTop(x, z) + 8.0) {
                double quiet = layers.quiet(x, z, geo, false);
                deepDrop = 6.0 * smooth01(0.42, 0.50, quiet);
            }
            double drop = Math.max(Math.max(karstDrop, climDrop), Math.max(Math.max(geoDrop, groundDrop), deepDrop));
            int w = (int) Math.floor(baseTable - drop + 0.22 * noise(seed, 71, x, z, 11));
            if (w < UnderLayers.KARST_FLOOR || w > ground - 14) continue;
            if (IceCraterDecor.thermal(craters, x, w, z)) continue;

            int si = (x - wx0) >> 4, sj = (z - wz0) >> 4;
            int sIdx = sj * 3 + si;
            CaveVoids.Snap snap = snaps[sIdx];
            if (snap == null) continue;
            ChunkAccess ch = chunks[sIdx];
            int biomeKind = kindOf(ch != null ? ch.getBiome(x, w, z) : level.getBiome(x, w, z));
            if (biomeKind == DEEP || biomeKind == MAGMA || isIce(biomeKind)) continue;

            // Read immutable post-noise voids so neighbour decoration order (moss carpets, stalagmites, rims) cannot alter wl/fl.
            if (!riverOpen(snap, ch, level, minY, maxY, x, w, z, p)) continue;
            int floor = w - 1;
            while (floor >= w - RIVER_DEPTH && riverOpen(snap, ch, level, minY, maxY, x, floor, z, q)) floor--;
            if (floor < w - RIVER_DEPTH || !riverSolid(snap, ch, level, minY, maxY, x, floor, z, q)) continue;
            if (!boxes.isEmpty() && CaveWater.nearPiece(boxes, x, floor + 1, w, z)) continue;
            wl[i] = w; fl[i] = floor;
            if (dx >= 0 && dx < 16 && dz >= 0 && dz < 16) any = true;
        }
        if (!any) return;

        // Classify interior water columns on [-1..16] (symmetric across every chunk border because m = 2).
        // A column is interior water iff every face neighbour at every level y in (fl, wl] is either solid rock or a valid
        // river column (wl[n] >= y && fl[n] < y). Exposed boundary columns with at least one interior water neighbour become
        // solid-founded travertine/rock rims holding the river watertight with zero floating water walls and zero cascade across chunks.
        boolean[] interior = new boolean[side * side];
        for (int dz = -1; dz <= 16; dz++) for (int dx = -1; dx <= 16; dx++) {
            int i = (dz + m) * side + dx + m;
            if (wl[i] == Integer.MIN_VALUE) continue;
            boolean ok = true;
            for (int d = 0; d < 4 && ok; d++) {
                int nx = dx + SIDES[d][0], nz = dz + SIDES[d][1], n = (nz + m) * side + nx + m;
                int wx = x0 + nx, wz = z0 + nz;
                int si = (wx - wx0) >> 4, sj = (wz - wz0) >> 4;
                int sIdx = sj * 3 + si;
                CaveVoids.Snap nSnap = snaps[sIdx];
                ChunkAccess nCh = chunks[sIdx];
                for (int y = fl[i] + 1; y <= wl[i] && ok; y++) {
                    if (wl[n] != Integer.MIN_VALUE && fl[n] < y && wl[n] >= y) continue;
                    if (!riverSolid(nSnap, nCh, level, minY, maxY, wx, y, wz, p)) ok = false;
                }
            }
            interior[i] = ok;
        }

        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState calcite = Blocks.CALCITE.defaultBlockState();
        BlockState dripstone = Blocks.DRIPSTONE_BLOCK.defaultBlockState();
        BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();

        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int i = (dz + m) * side + dx + m;
            if (wl[i] == Integer.MIN_VALUE) continue;
            int wx = x0 + dx, wz = z0 + dz;
            if (interior[i]) {
                for (int y = fl[i] + 1; y <= wl[i]; y++) {
                    BlockState now = level.getBlockState(p.set(wx, y, wz));
                    if (IceDecor.nativeIceFeature(now)) continue;
                    // A block that holds water in itself (a waterlogged dripstone, slab, stair) stays, wet: water written over a
                    // drowned stalagmite left its tip standing on a plain source, which cannot bear it (audit 03.12, seed
                    // 374220604683044450 X6692 Y-28 Z-7480).
                    if (now.hasProperty(BlockStateProperties.WATERLOGGED)) {
                        if (!now.getValue(BlockStateProperties.WATERLOGGED)) level.setBlock(p, now.setValue(BlockStateProperties.WATERLOGGED, true), 2);
                        continue;
                    }
                    if (now.isAir() || now.getFluidState().is(Fluids.WATER) || (now.is(Blocks.ICE) && y < wl[i])
                            || CaveWater.drowns(now) || (now.getFluidState().isEmpty() && now.is(BlockTags.WASHED_AWAY_BY_FLUIDS))) {
                        if (y == wl[i] && now.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                                && now.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                                && level.getBlockState(q.set(wx, y + 1, wz)).is(now.getBlock())) {
                            level.setBlock(q, Blocks.AIR.defaultBlockState(), 2);
                        }
                        level.setBlock(p.set(wx, y, wz), water, 2);
                    }
                }
            } else {
                // Exposed border column: only build a solid-founded rim where it directly holds back an interior water neighbour.
                int rimTop = Integer.MIN_VALUE;
                for (int d = 0; d < 4; d++) {
                    int nx = dx + SIDES[d][0], nz = dz + SIDES[d][1], n = (nz + m) * side + nx + m;
                    if (interior[n] && fl[i] < wl[n]) {
                        int top = Math.min(wl[i], wl[n]);
                        if (top > rimTop) rimTop = top;
                    }
                }
                if (rimTop == Integer.MIN_VALUE || rimTop <= fl[i]) continue;
                boolean waterStep = false;
                for (int d = 0; d < 4; d++) {
                    int nx = dx + SIDES[d][0], nz = dz + SIDES[d][1], n = (nz + m) * side + nx + m;
                    if (wl[n] != Integer.MIN_VALUE && wl[n] < rimTop) { waterStep = true; break; }
                }
                for (int y = fl[i] + 1; y <= rimTop; y++) {
                    BlockState now = level.getBlockState(p.set(wx, y, wz));
                    if (IceDecor.nativeIceFeature(now)) continue;
                    // Never overwrite existing full solid rock/ore; replace air, water, ice, plants or thin non-full dripstone.
                    if (!now.isAir() && now.getFluidState().isEmpty() && !now.is(Blocks.ICE)
                            && !CaveWater.drowns(now) && !now.is(BlockTags.WASHED_AWAY_BY_FLUIDS)
                            && !now.is(Blocks.POINTED_DRIPSTONE)) continue;
                    if (y == rimTop && now.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                            && now.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                            && level.getBlockState(q.set(wx, y + 1, wz)).is(now.getBlock())) {
                        level.setBlock(q, Blocks.AIR.defaultBlockState(), 2);
                    }
                    BlockState rimBlock;
                    if (y == rimTop) {
                        double u = unit(seed ^ 0x470B5L, wx, y, wz);
                        if (waterStep) rimBlock = u < 0.65 ? calcite : dripstone;
                        else rimBlock = u < 0.45 ? dripstone : (y < 0 ? deepslate : stone);
                    } else {
                        rimBlock = y < 0 ? deepslate : stone;
                    }
                    level.setBlock(p.set(wx, y, wz), rimBlock, 2);
                }
            }
        }
    }

    private static BlockState riverBlock(ChunkAccess ch, WorldGenLevel level, int minY, int maxY, int x, int y, int z, BlockPos.MutableBlockPos p) {
        if (ch != null && y >= minY && y < maxY)
            return ch.getSection((y - minY) >> 4).getBlockState(x & 15, y & 15, z & 15);
        return level.getBlockState(p.set(x, y, z));
    }

    private static boolean riverOpen(CaveVoids.Snap snap, ChunkAccess ch, WorldGenLevel level, int minY, int maxY, int x, int y, int z, BlockPos.MutableBlockPos p) {
        if (snap == null) return false;
        BlockState now = riverBlock(ch, level, minY, maxY, x, y, z, p);
        if (snap.open(x, y, z)) return !now.getFluidState().is(Fluids.LAVA) && !IceDecor.nativeIceFeature(now);
        // Vanilla dripstone_cluster digs 1-block water pools into noise rock right before CaveDecor; treat those water cells
        // as open bed so the floor scan reaches the rock beneath instead of rejecting the column at chunk borders.
        return now.getFluidState().is(Fluids.WATER);
    }

    private static boolean riverSolid(CaveVoids.Snap snap, ChunkAccess ch, WorldGenLevel level, int minY, int maxY, int x, int y, int z, BlockPos.MutableBlockPos p) {
        if (snap == null || snap.open(x, y, z)) return false;
        return holds(riverBlock(ch, level, minY, maxY, x, y, z, p));
    }

    private static double smooth01(double a, double b, double x) {
        if (x <= a) return 0;
        if (x >= b) return 1;
        double t = (x - a) / (b - a);
        return t * t * (3 - 2 * t);
    }
    /** A block that holds the karst water beside or under it: no fluid, and not washed away by it (rock, earth, a
     * speleothem) - a fern or a strand of lichen in the wall of a neighbour held the water until an update broke it (code
     * review 01.12). */
    static boolean holds(BlockState s) { return s.getFluidState().isEmpty() && !s.isAir() && !s.is(BlockTags.WASHED_AWAY_BY_FLUIDS); }

    // ---- the lit floor of a collapse doline --------------------------------------------------------------------------

    private static void dolineFloors(WorldGenLevel level, ChunkGenerator generator, int[] kind, boolean[] decorAllowed, int cells, HydroField field,
                                     int x0, int z0, int minY, long seed, int[] surfaces, BlockPos.MutableBlockPos p) {
        Feature tree = null;
        for (int z = z0; z < z0 + 16; z++) for (int x = x0; x < x0 + 16; x++) {
            int top = surfaces[(z - z0) << 4 | (x - x0)] - 1;
            // Deep under the general ground, open to the sky: the floor of a doline (or of a lava tube window).
            double ground = field.model().terrain().at(x, z);
            if (top > ground - 16 || kindAt(kind, cells, x0, z0, minY, x, top + 1, z) != LUSH
                    || !allowedAt(decorAllowed, cells, x0, z0, minY, x, top + 1, z)) continue;
            p.set(x, top, z);
            BlockState s = level.getBlockState(p);
            if (!s.is(BlockTags.BASE_STONE_OVERWORLD) && !s.is(Blocks.COBBLESTONE) && !s.is(Blocks.COBBLED_DEEPSLATE) && !s.is(Blocks.GRAVEL)) continue;
            level.setBlock(p, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            for (int d = 1; d <= 2; d++) {
                BlockState under = level.getBlockState(p.set(x, top - d, z));
                if (under.is(BlockTags.BASE_STONE_OVERWORLD) || under.is(Blocks.COBBLESTONE) || under.is(Blocks.COBBLED_DEEPSLATE)) level.setBlock(p, Blocks.DIRT.defaultBlockState(), 2);
            }
            double u = unit(seed ^ 0x5EED, x, top, z);
            p.set(x, top + 1, z);
            if (u < 0.010) {
                var snow = dev.freshgenerator.climate.SnowCover.of(level.getLevel());
                boolean frozenDoline = snow != null && snow.cold(x, top + 1, z);
                if (!frozenDoline) {
                    if (tree == null) {
                        boolean warm = field.model().setting(HydroModel.nodeAt(x, z)) == HydroClimate.Setting.TROPICAL;
                        tree = level.registryAccess().lookupOrThrow(Registries.FEATURE)
                                .getOptional(Identifier.withDefaultNamespace(warm ? "jungle_tree_no_vine" : "oak")).orElse(null);
                    }
                    if (tree != null) tree.place(level, generator, RandomSource.create(GradientNoise.mix(seed ^ x * 31L ^ z * 17L)), p.immutable());
                }
            } else if (u < 0.40) level.setBlock(p, Blocks.SHORT_GRASS.defaultBlockState(), 2);
            else if (u < 0.52) level.setBlock(p, Blocks.FERN.defaultBlockState(), 2);
        }
    }

    // ---- helpers -------------------------------------------------------------------------------------------------------

    private static boolean air(WorldGenLevel level, BlockPos p) { return level.getBlockState(p).isAir(); }
    private static boolean nextToLiquid(WorldGenLevel level, int x, int y, int z, BlockPos.MutableBlockPos n) {
        for (int d = 0; d < 6; d++) {
            n.set(x + (d == 0 ? 1 : d == 1 ? -1 : 0), y + (d == 2 ? 1 : d == 3 ? -1 : 0), z + (d == 4 ? 1 : d == 5 ? -1 : 0));
            if (!level.getFluidState(n).isEmpty()) return true;
        }
        return false;
    }
    static double unit(long seed, int x, int y, int z) {
        return (GradientNoise.mix(seed ^ GradientNoise.mix(x * 0x9E3779B97F4A7C15L + y * 0xC2B2AE3D27D4EB4FL + z * 0x165667B19E3779F9L)) >>> 11) * 0x1.0p-53;
    }
    /** The noise of each salt for the current seed: a direct-mapped table over the salt (a hash map with a boxed key
     * allocated on every call, 3-4 times per block of a cave floor - code review 30.11). Pure: a replaced entry is the same
     * noise again. */
    private record Noise(long key, GradientNoise noise) { }
    private static final java.util.concurrent.atomic.AtomicReferenceArray<Noise> NOISES = new java.util.concurrent.atomic.AtomicReferenceArray<>(64);
    public static void clearLast() {
        for (int i = 0; i < 64; i++) NOISES.setRelease(i, null);
    }
    /** A seeded 2-D noise of the decoration (about -0.7..0.7), period in blocks. */
    static double noise(long seed, int salt, double x, double z, double period) {
        long key = seed * 31 + salt;
        int slot = salt & 63;
        Noise e = NOISES.getAcquire(slot);
        if (e == null || e.key != key) { e = new Noise(key, new GradientNoise(GradientNoise.mix(key))); NOISES.setRelease(slot, e); }
        return e.noise.fractal(x, z, period, 2);
    }
}

package dev.freshgenerator.underground;

import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.feature.*;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;

/** Thermal, darkness, and border-melting checks on final feature positions, after all native placement modifiers.
 * Uses an O(1) identity map per RegistryAccess so common features (grass/flowers) pay a single pointer lookup. */
public final class IceSprings {
    private static final Direction[] SPRING_SIDES = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    static final int K_SNOW_OR_CRYSTAL = 1, K_ICICLE_CLUSTER = 2, K_ICE_CREVASSE = 3, K_LARGE_ICICLE = 4,
            K_LAVA_LAKE = 5, K_SPRING_WATER = 6, K_SPRING_LAVA = 7, K_GLOW_LICHEN = 8, K_ORE_CLAY = 9;

    private static final Map<RegistryAccess, IdentityHashMap<PlacedFeature, Integer>> LOOKUPS = new java.util.WeakHashMap<>();
    private record LookupSlot(WeakReference<RegistryAccess> access, WeakReference<IdentityHashMap<PlacedFeature, Integer>> map) { }
    private static volatile LookupSlot lookup;
    public static void clearLast() { lookup = null; }

    private IceSprings() { }

    static int kindOf(RegistryAccess access, PlacedFeature placement) {
        LookupSlot l = lookup;
        IdentityHashMap<PlacedFeature, Integer> map = (l != null && l.access.get() == access) ? l.map.get() : null;
        if (map == null) {
            synchronized (LOOKUPS) {
                map = LOOKUPS.get(access);
                if (map == null) {
                    map = new IdentityHashMap<>(16);
                    Registry<PlacedFeature> reg = access.lookupOrThrow(Registries.PLACED_FEATURE);
                    put(reg, map, "snow_layers", K_SNOW_OR_CRYSTAL);
                    put(reg, map, "ice_crystals", K_SNOW_OR_CRYSTAL);
                    put(reg, map, "icicle_cluster", K_ICICLE_CLUSTER);
                    put(reg, map, "ice_crevasse", K_ICE_CREVASSE);
                    put(reg, map, "large_icicle", K_LARGE_ICICLE);
                    put(reg, map, "lake_lava_surface", K_LAVA_LAKE);
                    put(reg, map, "lake_lava_underground", K_LAVA_LAKE);
                    put(reg, map, "spring_water", K_SPRING_WATER);
                    put(reg, map, "spring_lava", K_SPRING_LAVA);
                    put(reg, map, "spring_lava_frozen", K_SPRING_LAVA);
                    put(reg, map, "glow_lichen", K_GLOW_LICHEN);
                    put(reg, map, "ore_clay", K_ORE_CLAY);
                    LOOKUPS.put(access, map);
                }
            }
            lookup = new LookupSlot(new WeakReference<>(access), new WeakReference<>(map));
        }
        Integer k = map.get(placement);
        return k == null ? 0 : k;
    }

    private static void put(Registry<PlacedFeature> reg, Map<PlacedFeature, Integer> map, String path, int kind) {
        reg.getOptional(Identifier.withDefaultNamespace(path)).ifPresent(pf -> map.put(pf, kind));
    }

    public static boolean blocked(Feature feature, PlacedFeature placement, ChunkGenerator generator,
                                  WorldGenLevel level, BlockPos at) {
        if (!(feature instanceof SpringFeature || feature instanceof LakeFeature || feature instanceof SimpleBlockFeature
                || feature instanceof SpeleothemClusterFeature || feature instanceof LargeSpeleothemFeature
                || feature instanceof CrevasseFeature || feature instanceof MultifaceGrowthFeature
                || feature instanceof OreFeature)) return false;
        if (!(level instanceof WorldGenRegion region) || !FreshWorld.is(generator)) return false;
        int kind = kindOf(level.registryAccess(), placement);
        if (kind == 0) return false;
        var noise = (NoiseBasedChunkGenerator) generator;
        int x = at.getX(), y = at.getY(), z = at.getZ();
        return switch (kind) {
            case K_SNOW_OR_CRYSTAL -> halo(region, noise, x, y, z, x, y, z);
            case K_ICICLE_CLUSTER -> {
                if (!(feature instanceof SpeleothemClusterFeature f)) yield false;
                int side = f.radius().maxInclusive();
                int height = f.floorToCeilingSearchRange() + f.speleothemBlockLayerThickness().maxInclusive()
                        + f.height().maxInclusive() + 1;
                yield halo(region, noise, x - side, y - height, z - side, x + side, y + height, z + side);
            }
            case K_ICE_CREVASSE -> {
                if (!(feature instanceof CrevasseFeature f)) yield false;
                int side = f.maxLength() + f.maxWidth() + 1;
                int height = (f.maxLength() + 1) * f.cursorSurfaceSearchRange() + f.columnSurfaceSearchRange();
                yield halo(region, noise, x - side, y - height - f.carveDepth().maxInclusive(), z - side, x + side, y + height, z + side);
            }
            case K_LARGE_ICICLE -> {
                var center = region.getCenter();
                int bx = center.getMinBlockX(), bz = center.getMinBlockZ();
                yield halo(region, noise, bx - 16, level.getMinY(), bz - 16, bx + 31, level.getMaxY(), bz + 31);
            }
            case K_LAVA_LAKE -> lakeTouchesIce(region, at)
                    || halo(region, noise, x - 8, y - 4, z - 8, x + 7, y + 3, z + 7);
            case K_SPRING_WATER -> feature instanceof SpringFeature spring
                    && springBlocked(spring, noise, region, at, false);
            case K_SPRING_LAVA -> feature instanceof SpringFeature spring
                    && springBlocked(spring, noise, region, at, true);
            case K_GLOW_LICHEN -> glowLichenBlocked(region, noise, at);
            case K_ORE_CLAY -> oreClayInGardenHall(region, noise, at);
            default -> false;
        };
    }

    private static boolean oreClayInGardenHall(WorldGenRegion region, NoiseBasedChunkGenerator noise, BlockPos at) {
        var state = region.getLevel().getChunkSource().randomState();
        if (!FreshWorldSettings.of(state).isDecorEnabled("minecraft:lush_caves",
                dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.CAVE_DECOR)) return false;
        var halls = CaveHallDensity.model(state, noise.generatorSettings().value());
        return halls != null && CaveGardenDecor.nearGardenHall(halls, at.getX(), at.getY(), at.getZ());
    }

    /** Deep ice cathedrals stay dark except for rare ice_crystal floes; glow_lichen also keeps >= 6 blocks from
     * existing icicles (including across biome/chunk borders) so multiface spread never melts icicles (light 7 > 4). */
    private static boolean glowLichenBlocked(WorldGenRegion region, NoiseBasedChunkGenerator noise, BlockPos at) {
        int x = at.getX(), y = at.getY(), z = at.getZ();
        var biome = region.getBiome(x, y, z);
        boolean inIce = ice(biome);
        var settings = noise.generatorSettings().value();
        var state = region.getLevel().getChunkSource().randomState();
        var halls = CaveHallDensity.model(state, settings);
        if (halls != null && (inIce || (y >= -70 && y <= 10))) {
            for (var h : halls.all(x, z, 12)) {
                if (h.kind == CaveHalls.Kind.DEEP_ICE && y >= h.floor0 - 10 && y <= h.top + 8 && h.outline(x, z) < 1.18)
                    return true;
            }
        }
        return glowLichenNearIcicle(region, at, inIce);
    }

    /** Blocks glow_lichen within 6 Manhattan blocks of existing icicles, including across ice_caves biome borders. */
    static boolean glowLichenNearIcicle(WorldGenLevel region, BlockPos at, boolean inIce) {
        int x = at.getX(), y = at.getY(), z = at.getZ();
        if (!inIce && !nearbySectionHasIce(region, x, y, z, 6)) return false;
        // Keep glow_lichen away from already-placed icicles within multiface growth + light reach (radius 6).
        var p = new BlockPos.MutableBlockPos();
        for (int dy = -6; dy <= 6; dy++) {
            int yy = y + dy;
            if (yy < region.getMinY() || yy > region.getMaxY()) continue;
            for (int dz = -6; dz <= 6; dz++) for (int dx = -6; dx <= 6; dx++) {
                if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 6) continue;
                p.set(x + dx, yy, z + dz);
                if (!dev.freshgenerator.tree.DynamicTreeWorldgen.canReadTerrain(region, p)) continue;
                if (region.getBlockState(p).is(Blocks.ICICLE)) return true;
            }
        }
        return false;
    }

    /** Only a grid candidate within writing distance pays for climate and terrain sampling. */
    private static boolean halo(WorldGenRegion region, NoiseBasedChunkGenerator noise,
                                int x0, int y0, int z0, int x1, int y1, int z1) {
        if (!IceLavaCraters.possibleThermal(region.getSeed(), x0, y0, z0, x1, y1, z1)) return false;
        var settings = noise.generatorSettings().value();
        var state = region.getLevel().getChunkSource().randomState();
        return IceLavaCraters.intersects(state, noise, HydrologyDensity.field(state, settings),
                LandformDensity.world(state, settings), new BoundingBox(x0, y0, z0, x1, y1, z1));
    }

    /** Native lakes address a 16 x 8 x 16 box. A 26.4 upscaled boundary can be narrower than a quart cell. */
    static boolean lakeTouchesIce(WorldGenLevel region, BlockPos at) {
        int x0 = at.getX() - 8, z0 = at.getZ() - 8, x1 = x0 + 15, z1 = z0 + 15;
        int y0 = Math.max(at.getY() - 4, region.getMinY()), y1 = Math.min(at.getY() + 3, region.getMaxY());
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
            if (!dev.freshgenerator.tree.DynamicTreeWorldgen.canReadTerrain(region, cx, cz)) continue;
            var chunk = region.getChunk(cx, cz);
            for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
                var section = chunk.getSection(chunk.getSectionIndex(sy << 4));
                if (!section.getBiomes().maybeHas(IceSprings::ice)) continue;
                for (int x = Math.max(x0, cx << 4); x <= Math.min(x1, (cx << 4) + 15); x++)
                    for (int z = Math.max(z0, cz << 4); z <= Math.min(z1, (cz << 4) + 15); z++)
                        for (int y = Math.max(y0, sy << 4); y <= Math.min(y1, (sy << 4) + 15); y++)
                            if (ice(section.getBiome(x & 15, y & 15, z & 15))) return true;
            }
        }
        return false;
    }

    private static boolean nearbySectionHasIce(WorldGenLevel region, int x, int y, int z, int reach) {
        int minY = region.getMinY(), maxY = region.getMaxY();
        int y0 = Math.max(minY, y - reach), y1 = Math.min(maxY, y + reach);
        for (int cx = (x - reach) >> 4; cx <= (x + reach) >> 4; cx++)
            for (int cz = (z - reach) >> 4; cz <= (z + reach) >> 4; cz++) {
                if (!dev.freshgenerator.tree.DynamicTreeWorldgen.canReadTerrain(region, cx, cz)) continue;
                var chunk = region.getChunk(cx, cz);
                for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
                    if (chunk.getSection(chunk.getSectionIndex(sy << 4)).getBiomes().maybeHas(IceSprings::ice)) return true;
                }
            }
        return false;
    }

    private static boolean springBlocked(SpringFeature spring, NoiseBasedChunkGenerator noise, WorldGenRegion region,
                                         BlockPos at, boolean lava) {
        int x = at.getX(), y = at.getY(), z = at.getZ();
        var biome = region.getBiome(x, y, z);
        if (biome.is(CaveBiomes.UPPER_ICE_CAVES)) return true;
        int reach = lava ? 0 : 8;
        if (halo(region, noise, x - reach, y - reach, z - reach, x + reach, y + reach, z + reach)) return true;
        boolean inIce = biome.is(CaveBiomes.ICE_CAVES);
        if (!inIce) {
            // A lava spring just outside ICE_CAVES can still cast light 15 up to 10 blocks into ice/icicles across the border.
            if (!lava || !nearbySectionHasIce(region, x, y, z, 12)) return false;
            if (!canPlaceSpring(spring, region, at)) return false;
            BlockPos.MutableBlockPos scan = new BlockPos.MutableBlockPos();
            for (int dz = -11; dz <= 11; dz++) for (int dx = -11; dx <= 11; dx++) {
                int h2 = dx * dx + dz * dz;
                if (h2 > 121) continue;
                for (int dy = -11; dy <= 11; dy++) {
                    if (h2 + dy * dy > 121) continue;
                    scan.set(x + dx, y + dy, z + dz);
                    if (!dev.freshgenerator.tree.DynamicTreeWorldgen.canReadTerrain(region, scan)) continue;
                    if (frozen(region.getBlockState(scan))) return true;
                }
            }
            return false;
        }
        if (!canPlaceSpring(spring, region, at)) return true;
        if (lava) {
            var settings = noise.generatorSettings().value();
            var state = region.getLevel().getChunkSource().randomState();
            var halls = CaveHallDensity.model(state, settings);
            var band = halls == null ? UnderLayers.IceBand.NONE : halls.frostBand(x, z);
            if (!band.present() || y > band.bottom() + 12) return true;
        }
        int radius = lava ? 13 : 8;
        BlockPos.MutableBlockPos scan = new BlockPos.MutableBlockPos();
        for (int dz = -radius; dz <= radius; dz++) for (int dx = -radius; dx <= radius; dx++) {
            int horizontal = dx * dx + dz * dz;
            if (horizontal > radius * radius) continue;
            for (int dy = -radius; dy <= radius; dy++) {
                int distance = horizontal + dy * dy;
                if (distance > radius * radius) continue;
                scan.set(x + dx, y + dy, z + dz);
                if (!dev.freshgenerator.tree.DynamicTreeWorldgen.canReadTerrain(region, scan)) continue;
                BlockState block = region.getBlockState(scan);
                if (lava && (frozen(block) || block.getFluidState().is(FluidTags.WATER))) return true;
                if (!lava && (block.getFluidState().is(FluidTags.LAVA) || distance <= 16 && dy <= 0
                        && (block.is(Blocks.BRITTLE_ICE) || block.is(Blocks.POWDER_SNOW)))) return true;
            }
        }
        return false;
    }

    /** Same six neighbours and five outlet positions as SpringFeature.place. No random draws. */
    static boolean canPlaceSpring(SpringFeature spring, WorldGenLevel level, BlockPos at) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        var hosts = spring.validBlocks();
        if (!level.getBlockState(pos.setWithOffset(at, Direction.UP)).is(hosts)) return false;
        var center = level.getBlockState(at);
        if (!center.isAir() && !center.is(hosts)) return false;
        int rocks = 0, holes = 0;
        for (Direction side : SPRING_SIDES) {
            var adjacent = level.getBlockState(pos.setWithOffset(at, side));
            boolean rock = adjacent.is(hosts);
            if (side == Direction.DOWN && spring.requiresBlockBelow() && !rock) return false;
            if (rock) rocks++;
            if (adjacent.isAir()) holes++;
        }
        return rocks == spring.rockCount() && holes == spring.holeCount();
    }

    private static boolean ice(Holder<Biome> biome) {
        return biome.is(CaveBiomes.ICE_CAVES) || biome.is(CaveBiomes.UPPER_ICE_CAVES);
    }

    public static boolean frozen(BlockState block) {
        return block.is(Blocks.ICE) || block.is(Blocks.FROSTED_ICE) || block.is(Blocks.PACKED_ICE)
                || block.is(Blocks.BLUE_ICE) || block.is(Blocks.BRITTLE_ICE) || block.is(Blocks.ICICLE)
                || block.is(Blocks.ICE_CRYSTAL) || block.is(Blocks.SNOW) || block.is(Blocks.SNOW_BLOCK)
                || block.is(Blocks.POWDER_SNOW);
    }
}

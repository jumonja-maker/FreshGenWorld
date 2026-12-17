package dev.freshgenerator.underground;

import com.mojang.serialization.MapCodec;
import dev.freshgenerator.core.CoalSeams;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.Kimberlite;
import dev.freshgenerator.landform.LandformDensity;
import dev.freshgenerator.landform.CaveHallDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Ores by geology in the current world (user request 30.11, docs/underworld-ocean-1.0.md, section 2). The native coal,
 * iron, copper, gold and diamond placements of the world are switched off (GeologyOreMixin) and replaced here, once per
 * chunk at the ores step:
 * <ul><li>coal in seams of the sedimentary basins (CoalSeams) and lenses in the foothills, none in volcanic ground;</li>
 * <li>iron everywhere in nests, most in the ancient massifs, moderate in the mountains (no more mountain cores full of
 * iron);</li>
 * <li>copper in lodes of the mountains and in the broad porphyry bodies round the roots of volcanoes;</li>
 * <li>gold in quartz-calcite lodes of the mountains, epithermal veins near volcanoes and a sparse deep background;</li>
 * <li>diamonds only in kimberlite pipes (Kimberlite);</li>
 * <li>emerald as in the game - in the mountain biomes that carry it - but by the biome of the land, not of the cell: the
 * cave biomes under the peaks (ice caves) have no emerald and took a third of it (audit 30.11, seeds 7, 42, 31337).</li></ul>
 * Redstone, lapis, the gold of the badlands and the rock blobs stay native. The native ore shapes are reused
 * (minecraft:ore_* features: the same blocks and host-rock rules); the counts and heights follow the provinces (Geology).
 * A no-op outside the current world. */
public record GeologyOres() implements Feature {
    public static final Identifier ID = Identifier.parse("freshgenerator:geology_ores");
    public static final MapCodec<GeologyOres> CODEC = MapCodec.unit(new GeologyOres());
    /** Native placements this feature replaces in the current world. */
    public static final List<String> REPLACED = List.of("ore_coal_upper", "ore_coal_lower", "ore_iron_upper", "ore_iron_middle",
            "ore_iron_small", "ore_copper", "ore_copper_large", "ore_gold", "ore_gold_lower", "ore_diamond", "ore_diamond_medium",
            "ore_diamond_large", "ore_diamond_buried", "ore_emerald",
            "ice_cave_ore_coal_upper", "ice_cave_ore_coal_lower", "ice_cave_ore_iron_upper", "ice_cave_ore_iron_middle",
            "ice_cave_ore_iron_small", "ice_cave_ore_copper", "ice_cave_ore_gold", "ice_cave_ore_gold_lower",
            "ice_cave_ore_diamond", "ice_cave_ore_diamond_medium", "ice_cave_ore_diamond_large", "ice_cave_ore_diamond_buried");
    private static final long SALT = 0x5A17C0A1D1A3B0F1L;

    @Override public MapCodec<GeologyOres> codec() { return CODEC; }

    @Override public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource ignored, BlockPos origin) {
        if (!FreshWorld.is(generator) || !(generator instanceof NoiseBasedChunkGenerator noise)) return false;
        if (!FreshWorldSettings.of(level).geologyOresEnabled()) return false;
        var state = level.getLevel().getChunkSource().randomState();
        LandformDensity.World landforms = LandformDensity.world(state, noise.generatorSettings().value());
        dev.freshgenerator.core.hydro.HydroField field = dev.freshgenerator.hydrology.HydrologyDensity.field(state, noise.generatorSettings().value());
        FreshWorld.Models models = FreshWorld.models(level.getSeed());
        int x0 = origin.getX() & ~15, z0 = origin.getZ() & ~15;
        Geology.Chunk provinces = Geology.chunk(level, landforms, models.craton(), field, x0, z0);
        // The pattern of a chunk depends on the world seed and the chunk only, never on the order of generation: every
        // attempt draws from a source of its own (source), so a native shape that returns early above the ground or a lode
        // that meets a block of a decorated neighbour changes nothing in the next attempts.
        long chunk = GradientNoise.mix(level.getSeed() ^ SALT ^ GradientNoise.mix(x0 * 0x9E3779B97F4A7C15L + z0 * 0xC2B2AE3D27D4EB4FL));
        Ores ores = Ores.of(level.registryAccess());
        seams(level, field, models.seams(), provinces, x0, z0);
        pipes(level, models.pipes(), x0, z0);
        // Read the maximum ice-tier enrichment directly from the chunk's stored biome palettes (O(1), no resolver
        // allocation): extraOre() filters each added attempt against its exact block biome.
        double iceBoost = chunkIceBoost(level, x0, z0);
        nests(level, generator, chunk, ores, provinces.mean, x0, z0, iceBoost);
        emerald(level, generator, chunk, ores, field, x0, z0);
        return true;
    }

    /** A random source of its own for each attempt (group, attempt; attempt -1: the count of the group) of a chunk. With one
     * source for the chunk the native shape (OreFeature reads the OCEAN_FLOOR_WG heightmap and returns early above the
     * ground) and the lodes (they drew only where the block was stone) used up a number of values that depended on the
     * decorated neighbours: the ore of every later attempt depended on the order of generation (code review 30.11). */
    static RandomSource source(long chunk, int group, int attempt) {
        return RandomSource.create(GradientNoise.mix(chunk ^ GradientNoise.mix(group * 0x632BE59BD9B4E019L + (attempt + 1) * 0x9E3779B97F4A7C15L + 0x2545F4914F6CDD1DL)));
    }

    /** Emerald as the native placement lays it (a trapezoid from Y-16 to Y480, each attempt kept where its biome carries
     * emerald), but each attempt asks the biome of the land over its column, not of its cell: the cave biomes under the
     * peaks no longer swallow it, and a chunk half under snowy plains keeps half of it (one test at the chunk centre gave
     * a whole chunk's emerald to the plains beside a peak: +59% in a window of seed 55555). The native 100 attempts lose
     * about a third to the cave cells under the mountains, so 70 here keep the native amount (100 gave 2.1 times the
     * old world's emerald under the jagged peaks of seed 42). */
    static final int EMERALD_ATTEMPTS = 70;
    private static void emerald(WorldGenLevel level, ChunkGenerator generator, long chunk, Ores ores, dev.freshgenerator.core.hydro.HydroField field, int x0, int z0) {
        if (ores.emerald == null || ores.emeraldPlaced == null) return;
        dev.freshgenerator.core.hydro.HydroField.Column c = new dev.freshgenerator.core.hydro.HydroField.Column();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < EMERALD_ATTEMPTS; i++) {
            RandomSource r = source(chunk, EMERALD_GROUP, i);
            int x = x0 + r.nextInt(16), z = z0 + r.nextInt(16), y = -16 + (int) Math.round((r.nextDouble() + r.nextDouble()) * 0.5 * 496);
            int ground = Geology.ground(level, field, c, x, z);
            if (y > ground) continue;
            var biome = level.getBiome(x, ground + 1, z);
            if (biome.value().getGenerationSettings().hasFeature(ores.emeraldPlaced)) ores.emerald.place(level, generator, r, p.set(x, y, z).immutable());
        }
    }

    // ---- coal seams ---------------------------------------------------------------------------------------------------

    /** Lowest seam height: coal measures lie in the upper crust, not in the deep basement. */
    static final int SEAM_FLOOR = -40, SEAM_ROOF = 4;

    private static void seams(WorldGenLevel level, dev.freshgenerator.core.hydro.HydroField field, CoalSeams seams, Geology.Chunk provinces, int x0, int z0) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        dev.freshgenerator.core.hydro.HydroField.Column c = new dev.freshgenerator.core.hydro.HydroField.Column();
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            double sed = provinces.at(dx, dz).sedimentary();
            if (sed <= 0.12) continue;
            int x = x0 + dx, z = z0 + dz;
            // Seams stay under the soil and the weathered top: no coal on the open surface (the ground of the model, not the
            // heightmap: trees of decorated neighbours stand in it).
            int top = Geology.ground(level, field, c, x, z) - SEAM_ROOF;
            for (int k = 0; k < CoalSeams.SEAMS; k++) {
                int t = seams.thickness(k, x, z, sed);
                if (t == 0) continue;
                int b = seams.bottom(k, x, z);
                for (int y = b; y < b + t; y++) {
                    if (y >= top || y < SEAM_FLOOR) continue;
                    p.set(x, y, z);
                    BlockState s = level.getBlockState(p);
                    if (s.is(BlockTags.BASE_STONE_OVERWORLD)) level.setBlock(p, ore(s, y, Blocks.COAL_ORE.defaultBlockState(), Blocks.DEEPSLATE_COAL_ORE.defaultBlockState()), 2);
                }
            }
        }
    }

    // ---- kimberlite pipes ---------------------------------------------------------------------------------------------

    private static void pipes(WorldGenLevel level, Kimberlite model, int x0, int z0) {
        List<Kimberlite.Pipe> near = model.near(x0, z0, x0 + 15, z0 + 15);
        if (near.isEmpty()) return;
        BlockState tuff = Blocks.TUFF.defaultBlockState(), diamond = Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (Kimberlite.Pipe pipe : near) {
            int top = (int) Math.ceil(pipe.top());
            for (int y = Kimberlite.BOTTOM; y <= top; y++) {
                double ax = pipe.axisX(y + 0.5), az = pipe.axisZ(y + 0.5);
                int lx = Math.max(x0, (int) Math.floor(ax - Kimberlite.MAX_RADIUS)), hx = Math.min(x0 + 15, (int) Math.ceil(ax + Kimberlite.MAX_RADIUS));
                int lz = Math.max(z0, (int) Math.floor(az - Kimberlite.MAX_RADIUS)), hz = Math.min(z0 + 15, (int) Math.ceil(az + Kimberlite.MAX_RADIUS));
                for (int z = lz; z <= hz; z++) for (int x = lx; x <= hx; x++) {
                    if (!pipe.inside(x + 0.5, y + 0.5, z + 0.5)) continue;
                    p.set(x, y, z);
                    BlockState s = level.getBlockState(p);
                    // Only solid rock becomes kimberlite: the caves crossing a pipe and the deep lava stay.
                    if (!s.is(BlockTags.BASE_STONE_OVERWORLD) && !isOre(s)
                            && !((s.is(Blocks.CALCITE) || s.is(Blocks.PACKED_ICE)) && iceTierBoost(level, x, y, z) > 0)) continue;
                    int m = Kimberlite.material(pipe, x, y, z);
                    if (m == 2) level.setBlock(p, diamond, 2);
                    else if (m == 0) level.setBlock(p, tuff, 2);
                    else if (!s.is(Blocks.DEEPSLATE)) level.setBlock(p, Blocks.DEEPSLATE.defaultBlockState(), 2);
                }
            }
        }
    }

    // ---- nests and lodes ----------------------------------------------------------------------------------------------

    private static double chunkIceBoost(WorldGenLevel level, int x0, int z0) {
        // All bonus origins are inside this chunk. Its stored section palettes give the exact upper bound at O(sections).
        double boost = 0;
        for (var section : level.getChunk(x0 >> 4, z0 >> 4).getSections()) {
            var biomes = section.getBiomes();
            if (biomes.maybeHas(b -> b.is(CaveBiomes.ICE_CAVES))) return 0.25;
            if (boost == 0 && biomes.maybeHas(b -> b.is(CaveBiomes.UPPER_ICE_CAVES))) boost = 0.15;
        }
        return boost;
    }

    private static final int EMERALD_GROUP = 99;

    private static void nests(WorldGenLevel level, ChunkGenerator generator, long chunk, Ores ores, Geology.Weights w, int x0, int z0, double iceBoost) {
        // The sedimentary weight feeds only the seams; the nests follow the other provinces.
        double m = w.mountain(), v = w.volcanic(), a = w.massif(), marine = w.marine();
        int ground = (int) Math.round(w.ground());
        // Coal lenses of the foothills (the edge of a basin against a mountain front) and rare nests in mountain cores.
        double foothill = 4 * m * (1 - m);
        place(level, generator, chunk, 0, ores.coal, (2.6 * foothill + 3.4 * m) * (1 - v), x0, z0, 24, Math.max(40, Math.min(ground - 6, 150)), false, 0);
        // Iron: everywhere, richest in the ancient massifs, moderate in the mountains.
        double iron = Math.max(0.15, (0.85 + 0.75 * a - 0.35 * m - 0.15 * v) * (1 - 0.45 * marine));
        place(level, generator, chunk, 1, ores.iron, 10 * iron, x0, z0, -24, 56, true, iceBoost);
        place(level, generator, chunk, 2, ores.ironSmall, 9 * iron, x0, z0, -104, 72, false, iceBoost);
        place(level, generator, chunk, 3, ores.iron, 2.5 * m, x0, z0, 80, Math.max(96, ground - 4), true, 0);
        // Copper and gold of the mountains give way to those of a volcano standing in them: an arc volcano in a range is one
        // ore province, not two laid on each other (both weights 1 gave 454 copper and 94 gold a chunk, 3.7 times the
        // native mountain, seed 123456789 X816 Z432).
        double mv = m * (1 - 0.7 * v);
        // Copper: a thin background, lodes in the mountains, porphyry bodies round the roots of volcanoes.
        place(level, generator, chunk, 4, ores.copper, 4.5 + 8.5 * mv, x0, z0, -16, 112, true, iceBoost);
        place(level, generator, chunk, 5, ores.copper, 24 * v, x0, z0, -48, 48, true, 0);
        place(level, generator, chunk, 6, ores.copperLarge, 2.2 * v, x0, z0, -40, 40, true, 0);
        lodes(level, chunk, 7, 1.6 * mv, x0, z0, -24, Math.max(40, Math.min(ground - 8, 160)), false, iceBoost);
        // Gold: a sparse deep background, nests and quartz lodes in the mountains, shallow epithermal veins near volcanoes.
        place(level, generator, chunk, 8, ores.gold, 1.5, x0, z0, -96, 32, true, iceBoost);
        place(level, generator, chunk, 9, ores.gold, 3.6 * mv, x0, z0, -32, 96, true, iceBoost);
        lodes(level, chunk, 10, 1.6 * mv, x0, z0, -40, Math.max(32, Math.min(ground - 10, 140)), true, iceBoost);
        place(level, generator, chunk, 11, ores.gold, 3.5 * v, x0, z0, Math.max(-40, ground - 70), Math.max(-30, ground - 12), false, 0);
        lodes(level, chunk, 12, 0.8 * v, x0, z0, Math.max(-40, ground - 60), Math.max(-30, ground - 14), true, 0);
    }

    /** Places a native ore shape count times (fractional counts by chance) at heights lo..hi (triangular or uniform). */
    private static void place(WorldGenLevel level, ChunkGenerator generator, long chunk, int group, Feature ore, double count,
                              int x0, int z0, int lo, int hi, boolean triangular, double iceBoost) {
        if (ore == null || hi <= lo) return;
        int regular = count(source(chunk, group, -1), count);
        int n = iceBoost > 0 ? count(source(chunk, group, -1), count * (1 + iceBoost)) : regular;
        for (int i = 0; i < n; i++) {
            RandomSource r = source(chunk, group, i);
            int y = triangular ? lo + (int) Math.round((r.nextDouble() + r.nextDouble()) * 0.5 * (hi - lo)) : lo + r.nextInt(hi - lo + 1);
            int x = x0 + r.nextInt(16), z = z0 + r.nextInt(16);
            if (i < regular || extraOre(level, chunk, group, i, iceBoost, x, y, z))
                ore.place(level, generator, r, new BlockPos(x, y, z));
        }
    }

    /** count lodes of a group (fractional by chance), each from a source of its own. */
    private static void lodes(WorldGenLevel level, long chunk, int group, double count, int x0, int z0, int lo, int hi, boolean gold, double iceBoost) {
        if (hi <= lo) return;
        int regular = count(source(chunk, group, -1), count);
        int n = iceBoost > 0 ? count(source(chunk, group, -1), count * (1 + iceBoost)) : regular;
        for (int i = 0; i < n; i++) {
            RandomSource r = source(chunk, group, i);
            double sx = x0 + 2 + 12 * r.nextDouble(), sz = z0 + 2 + 12 * r.nextDouble(), sy = lo + (hi - lo) * r.nextDouble();
            if (i < regular || extraOre(level, chunk, group, i, iceBoost, (int) Math.floor(sx), (int) Math.floor(sy), (int) Math.floor(sz)))
                lode(level, r, x0, z0, sx, sy, sz, gold);
        }
    }

    /** The extra attempts preserve the original streams. Only the added candidates are filtered by
     * their actual quart biome: a frozen mountain still has ordinary rock below the frost line. */
    private static boolean extraOre(WorldGenLevel level, long chunk, int group, int attempt, double maximum, int x, int y, int z) {
        double boost = iceTierBoost(level, x, y, z);
        return boost > 0 && (boost >= maximum || source(chunk, group + 128, attempt).nextDouble() < boost / maximum);
    }

    private static double iceTierBoost(WorldGenLevel level, int x, int y, int z) {
        var biome = level.getBiome(x, y, z);
        if (biome.is(CaveBiomes.UPPER_ICE_CAVES)) return 0.15;
        return biome.is(CaveBiomes.ICE_CAVES) ? 0.25 : 0;
    }

    private static int count(RandomSource r, double expected) {
        if (expected <= 0) return 0;
        int n = (int) Math.floor(expected);
        return n + (r.nextDouble() < expected - n ? 1 : 0);
    }

    /** A lode: a thin tabular vein dipping steeply into the rock - a quartz-calcite vein with gold, or a copper vein in
     * its own host rock. Strike, dip, length and depth extent are its own. */
    private static void lode(WorldGenLevel level, RandomSource r, int x0, int z0, double sx, double sy, double sz, boolean gold) {
        double strike = 2 * Math.PI * r.nextDouble(), dip = Math.toRadians(45 + 40 * r.nextDouble());
        double ux = Math.cos(strike), uz = Math.sin(strike);
        double vx = -uz * Math.cos(dip), vy = -Math.sin(dip), vz = ux * Math.cos(dip);
        double length = 9 + 12 * r.nextDouble(), depth = 4 + 4 * r.nextDouble();
        long id = r.nextLong();
        BlockState calcite = Blocks.CALCITE.defaultBlockState();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (double u = 0; u < length; u += 0.7) for (double w = 0; w < depth; w += 0.7) {
            // The vein thins toward its ends.
            double edge = Math.min(Math.min(u, length - u) / 3, Math.min(w, depth - w) / 1.5);
            if (edge < 0.35 && r.nextDouble() > edge / 0.35) continue;
            int x = (int) Math.floor(sx + u * ux + w * vx), y = (int) Math.floor(sy + w * vy), z = (int) Math.floor(sz + u * uz + w * vz);
            // Only within the chunks the decoration may touch (the chunk and its eight neighbours): beyond them the read is
            // logged as unsafe and the write refused (code review 30.11).
            if (x < x0 - 16 || x > x0 + 31 || z < z0 - 16 || z > z0 + 31 || level.isOutsideBuildHeight(y)) continue;
            p.set(x, y, z);
            BlockState s = level.getBlockState(p);
            if (!s.is(BlockTags.BASE_STONE_OVERWORLD) && !(s.is(Blocks.CALCITE) && iceTierBoost(level, x, y, z) > 0)) continue;
            // Ore or gangue by the position, not by the source: what the decorated neighbours left does not shift it.
            double roll = (GradientNoise.mix(id ^ GradientNoise.mix(x * 0x9E3779B97F4A7C15L + y * 0xC2B2AE3D27D4EB4FL + z * 0x165667B19E3779F9L)) >>> 11) * 0x1.0p-53;
            if (gold) {
                level.setBlock(p, roll < 0.2 ? ore(s, y, Blocks.GOLD_ORE.defaultBlockState(), Blocks.DEEPSLATE_GOLD_ORE.defaultBlockState()) : calcite, 2);
            } else if (roll < 0.42) {
                level.setBlock(p, ore(s, y, Blocks.COPPER_ORE.defaultBlockState(), Blocks.DEEPSLATE_COPPER_ORE.defaultBlockState()), 2);
            }
        }
    }

    /** The ore of a host block: the deepslate variant in deepslate and, below Y0, in tuff or calcite. */
    static BlockState ore(BlockState host, int y, BlockState stone, BlockState deep) {
        return host.is(Blocks.DEEPSLATE) || (host.is(Blocks.TUFF) || host.is(Blocks.CALCITE)) && y < 0 ? deep : stone;
    }

    private static boolean isOre(BlockState s) {
        return s.is(BlockTags.ORES);
    }

    // ---- native shapes and the switched-off placements ----------------------------------------------------------------

    /** The native ore shapes of a registry. Anchored by WeakHashMap<RegistryAccess, Ores> so minor GC never
     * wipes the cache during active worldgen, while closed worlds are collected automatically. */
    record Ores(Feature coal, Feature iron, Feature ironSmall, Feature copper, Feature copperLarge, Feature gold,
                Feature emerald, PlacedFeature emeraldPlaced) {
        private static final Map<RegistryAccess, Ores> CACHE = new WeakHashMap<>();
        private record Slot(java.lang.ref.WeakReference<RegistryAccess> access, java.lang.ref.WeakReference<Ores> ores) { }
        private static volatile Slot last;
        static Ores of(RegistryAccess access) {
            Slot s = last;
            if (s != null && s.access.get() == access) {
                Ores o = s.ores.get();
                if (o != null) return o;
            }
            Ores o;
            synchronized (CACHE) {
                o = CACHE.get(access);
                if (o == null) {
                    Registry<Feature> f = access.lookupOrThrow(Registries.FEATURE);
                    o = new Ores(get(f, "ore_coal"), get(f, "ore_iron"), get(f, "ore_iron_small"), get(f, "ore_copper_small"),
                            get(f, "ore_copper_large"), get(f, "ore_gold"), get(f, "ore_emerald"),
                            access.lookupOrThrow(Registries.PLACED_FEATURE).getOptional(Identifier.withDefaultNamespace("ore_emerald")).orElse(null));
                    CACHE.put(access, o);
                }
            }
            last = new Slot(new java.lang.ref.WeakReference<>(access), new java.lang.ref.WeakReference<>(o));
            return o;
        }
        private static Feature get(Registry<Feature> f, String name) { return f.getOptional(Identifier.withDefaultNamespace(name)).orElse(null); }
    }

    private static final Map<RegistryAccess, Set<PlacedFeature>> REPLACED_CACHE = new WeakHashMap<>();
    private record ReplacedSlot(java.lang.ref.WeakReference<RegistryAccess> access, java.lang.ref.WeakReference<Set<PlacedFeature>> set) { }
    private static volatile ReplacedSlot replaced;
    public static void clearLast() { Ores.last = null; replaced = null; }

    /** Whether a native placement is one this feature replaces and is being decorated into the current world. */
    public static boolean replacedHere(WorldGenLevel level, ChunkGenerator generator, PlacedFeature placed) {
        if (!(level instanceof WorldGenRegion) || !FreshWorld.is(generator)) return false;
        if (!FreshWorldSettings.of(level).geologyOresEnabled()) return false;
        RegistryAccess access = level.registryAccess();
        ReplacedSlot r = replaced;
        Set<PlacedFeature> set = (r != null && r.access.get() == access) ? r.set.get() : null;
        if (set == null) {
            synchronized (REPLACED_CACHE) {
                set = REPLACED_CACHE.get(access);
                if (set == null) {
                    set = Collections.newSetFromMap(new IdentityHashMap<>());
                    Registry<PlacedFeature> reg = access.lookupOrThrow(Registries.PLACED_FEATURE);
                    for (String n : REPLACED) reg.getOptional(Identifier.withDefaultNamespace(n)).ifPresent(set::add);
                    REPLACED_CACHE.put(access, set);
                }
            }
            replaced = new ReplacedSlot(new java.lang.ref.WeakReference<>(access), new java.lang.ref.WeakReference<>(set));
        }
        return set.contains(placed);
    }
}

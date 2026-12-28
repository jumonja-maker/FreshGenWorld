package dev.freshgenerator.road;

import dev.freshgenerator.core.Diagnostics;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.road.Bridge;
import dev.freshgenerator.core.road.RoadGraph;
import dev.freshgenerator.core.road.RoadLine;
import dev.freshgenerator.core.road.RoadRouter;
import dev.freshgenerator.core.road.VillageRegion;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** The roads of one world (user request 24.11): which villages exist, which pairs a road joins, and each road's plan.
 * Everything is a pure function of the world seed and the terrain, memoized once per world and computed by whichever
 * generation thread asks first - a road crossing a chunk is the same whatever the order of chunks. Holds no world, random
 * state or drainage field (the callers pass them): a closed world is not kept alive by its roads. */
public final class RoadNetwork {
    public static final Identifier VILLAGES = Identifier.parse("freshgenerator:villages");
    private static final Map<RandomState, RoadNetwork> NETWORKS = new WeakHashMap<>();
    private record LastNetwork(java.lang.ref.WeakReference<RandomState> state, java.lang.ref.WeakReference<RoadNetwork> network, boolean absent) { }
    private static volatile LastNetwork lastNetwork;
    private static final RoadNetwork ABSENT = new RoadNetwork();
    /** True while the calling thread is inside RoadNetwork.plan()'s Structure.generate(), so VillageWaterMixin does not
     * re-entrantly offer the same village plan back into plans.offer() on the same thread. */
    private static final ThreadLocal<Boolean> PLANNING = new ThreadLocal<>();
    public static boolean isPlanning() { return PLANNING.get() != null; }
    private volatile boolean stopped;
    public static void clearOnStop() {
        lastNetwork = null;
        synchronized (NETWORKS) {
            for (RoadNetwork n : NETWORKS.values()) if (n != null && n != ABSENT) {
                n.stopped = true;
                n.chunkRoads.clear();
                synchronized (n.structureResolvers) { n.structureResolvers.clear(); }
            }
            NETWORKS.clear();
        }
        AHEAD.getQueue().clear();
    }

    /** A road and the two villages it joins, with the materials of its bridges. */
    public record Road(RoadLine line, VillagePlan a, VillagePlan b, RoadPainter.Materials[] materials) {
        boolean inVillage(int x, int z) { return a.inside(x, z) || b.inside(x, z); }
    }
    /** A pair of cells (lower first); a mixed hash (code audit 01.12 M-10: the packed keys hashed to i ^ j). */
    private record Edge(long a, long b) {
        @Override public int hashCode() { return (int) dev.freshgenerator.core.road.RoadHash.mix(a * 0x9E3779B97F4A7C15L + b); }
    }
    /** A placement cell (packed i, j) with a mixed hash. */
    private record Cell(long v) {
        @Override public int hashCode() { return (int) dev.freshgenerator.core.road.RoadHash.mix(v); }
    }
    /** A chunk road query (chunkX, chunkZ, blockMargin) with a mixed hash. */
    private record ChunkQuery(int cx, int cz, int margin) {
        @Override public int hashCode() {
            return (int) dev.freshgenerator.core.road.RoadHash.mix(
                    ((long) cx << 32) ^ (cz & 0xffffffffL) ^ (margin * 0x9E3779B97F4A7C15L));
        }
    }

    private final RegistryAccess registries;
    private final NoiseBasedChunkGenerator generator;
    private final StructureTemplateManager templates;
    private final ResourceKey<Level> dimension;
    private final LevelHeightAccessor height;
    private final Holder<StructureSet> villages;
    private final RandomSpreadStructurePlacement placement;
    private final long seed;
    private final int spacing, reachCells;
    private final double reach;
    /** Memos of pure values, bounded (code audit 25.11 K3: they grew without limit on long explorations; a dropped
     * value is computed again, the same). */
    private final Memo<Cell, RoadGraph.Site> sites = new Memo<>(1 << 17, "site");
    /** A plan known again after its computation failed RETRIES times (the "none" left by the failures may have been
     * evicted meanwhile) changes the decisions already taken on the pairs: they are taken again (audit 27bd45ad
     * CODE-R27-EDGE: after 8192 other plans the evicted "none" came back as a first entry, and the pair kept its answer). */
    private final Memo<Cell, VillagePlan> plans = new Memo<>(1 << 13, "village plan", () -> {
        this.edges.clear();
        this.roads.clear();
        this.chunkRoads.clear();
    });
    private final Memo<Edge, Boolean> edges = new Memo<>(1 << 16, "road pair");
    /** Roads, 2048 at most (code audit 01.12 M-8: about 25 KB each; a road is asked for by the chunks along it, which
     * are generated close together - a dropped one is planned again, the same). */
    private final Memo<Edge, Road> roads = new Memo<>(1 << 11, "road");
    /** Cached per-(chunkX, chunkZ, margin) road lists: tree placement, debris, lanterns and surface passes query the
     * same chunk dozens of times, so caching the pure immutable result avoids repeated grid scans and allocations. */
    private final Memo<ChunkQuery, List<Road>> chunkRoads = new Memo<>(1 << 13, "chunk roads");
    /** Village starts the planner built, waiting for the world's structure stage: {structure, start} by start chunk. A
     * village is generated once - by the planner or by the world, whichever comes first (Structure.generate costs
     * ~0.7 s per village in this world: a height query per jigsaw connection). */
    private final ConcurrentHashMap<Long, Object[]> pending = new ConcurrentHashMap<>();
    /** Order of the waiting starts: past PENDING_LIMIT the oldest go (a start the world never asks for - the area is
     * never visited - must not stop the hand-over for the rest). */
    private final java.util.concurrent.ConcurrentLinkedQueue<Long> pendingOrder = new java.util.concurrent.ConcurrentLinkedQueue<>();
    static final int PENDING_LIMIT = 512;

    private RoadNetwork() {
        registries = null; generator = null; templates = null; dimension = null; height = null; villages = null; placement = null;
        seed = 0; spacing = 1; reachCells = 0; reach = 0; structureState = new java.lang.ref.WeakReference<>(null);
    }
    private RoadNetwork(ServerLevel level, NoiseBasedChunkGenerator generator, Holder<StructureSet> villages, RandomSpreadStructurePlacement placement) {
        this.registries = level.registryAccess();
        this.generator = generator;
        this.templates = level.getStructureTemplateManager();
        this.dimension = level.dimension();
        this.height = LevelHeightAccessor.create(level.getMinY(), level.getHeight());
        this.villages = villages;
        this.placement = placement;
        this.seed = level.getSeed();
        this.spacing = placement.spacing();
        this.reach = RoadGraph.FACTOR * RoadGraph.MAX_SPAN + 2 * RoadGraph.REACH + 16;
        this.reachCells = (int) Math.ceil(reach / (spacing * 16.0)) + 1;
        this.structureState = new java.lang.ref.WeakReference<>(level.getChunkSource().getGeneratorState());
        for (int i = 0; i < recentAhead.length(); i++) recentAhead.set(i, Long.MIN_VALUE);
    }

    /** The world's structure placement state, held weakly (it holds the random state the network is keyed by). */
    private final java.lang.ref.WeakReference<net.minecraft.world.level.chunk.ChunkGeneratorStructureState> structureState;
    /** Surface structures of other sets a road walks round, by set and start chunk: their box or null. */
    private final Memo<Spot, int[]> foreignStarts = new Memo<>(1 << 14, "structure beside a road");
    private record Spot(int set, long chunk) { }
    /** Structures a road keeps off (code audit 25.11 Fable M-04: a path ran through ruined portals with lava and magma -
     * seed 314159265 X-379 Z1389). Mansions are left out: rare in a corridor, costly to lay out. */
    private static boolean surfaceStructure(String id) {
        return id.equals("minecraft:pillager_outpost") || id.equals("minecraft:igloo") || id.equals("minecraft:desert_pyramid")
                || id.equals("minecraft:jungle_pyramid") || id.equals("minecraft:swamp_hut")
                || id.startsWith("minecraft:abandoned_camp")
                || (id.startsWith("minecraft:ruined_portal") && !id.endsWith("_ocean") && !id.endsWith("_nether"));
    }
    /** Boxes {minX, minZ, maxX, maxZ} of the surface structures of other sets that reach into a road's corridor. */
    private List<int[]> foreign(RandomState state, HydroField field, RoadGraph.Site a, RoadGraph.Site b) {
        var structures = structureState.get();
        if (structures == null) return List.of();
        double r = RoadGraph.corridor(a, b) / 2 + 96, mx = (a.x() + b.x()) / 2, mz = (a.z() + b.z()) / 2;
        int minCX = (int) Math.floor((mx - r) / 16), maxCX = (int) Math.floor((mx + r) / 16);
        int minCZ = (int) Math.floor((mz - r) / 16), maxCZ = (int) Math.floor((mz + r) / 16);
        List<int[]> out = new ArrayList<>();
        var sets = structures.possibleStructureSets();
        for (int si = 0; si < sets.size(); si++) {
            Holder<StructureSet> set = sets.get(si);
            if (set.value() == villages.value() || !(set.value().placement() instanceof RandomSpreadStructurePlacement spread)) continue;
            boolean surface = false;
            for (var e : set.value().structures()) surface |= surfaceStructure(e.structure().unwrapKey().map(k -> k.identifier().toString()).orElse(""));
            if (!surface) continue;
            int sp = spread.spacing();
            for (int j = Math.floorDiv(minCZ, sp); j <= Math.floorDiv(maxCZ, sp); j++)
                for (int i = Math.floorDiv(minCX, sp); i <= Math.floorDiv(maxCX, sp); i++) {
                    ChunkPos pos = spread.getPotentialStructureChunk(seed, i * sp, j * sp);
                    if (!RoadGraph.covers(a, b, pos.getMiddleBlockX(), pos.getMiddleBlockZ(), 96)) continue;
                    int[] box = foreignStarts.get(new Spot(si, pos.pack()), () -> {
                        if (!spread.isStructureChunk(structures, pos.x(), pos.z())) return null;
                        String id = selected(state, field, set, pos);
                        if (id == null) return null;
                        // A conservative box round the start chunk instead of the start itself: building the start ran
                        // findValidGenerationPoint, a new NoiseChunk and aquifer per corner, on the road planner a chunk
                        // decoration waits for - 2/3 of the slowdown of a range window (audit 03.12: x1.5-1.65). A ruined
                        // portal spreads netherrack and magma far beyond its template (seed 314159265 X-318 Z5139: box 6x6,
                        // netherrack over 23x18): the road keeps 12 blocks more off it, 3 off the others.
                        int margin = FOREIGN_REACH + (id.startsWith("minecraft:ruined_portal") ? 12 : 3), cx = pos.getMiddleBlockX(), cz = pos.getMiddleBlockZ();
                        return new int[]{cx - margin, cz - margin, cx + margin, cz + margin};
                    });
                    if (box != null) out.add(box);
                }
        }
        return out;
    }
    /** Half-size of the box a surface structure of another set is taken to cover round its start chunk (the temples, huts,
     * igloos and portals are 7-21 blocks across, set at the chunk; an outpost's tower 15). */
    static final int FOREIGN_REACH = 24;
    /** The structure the native selection of ChunkGenerator.createStructures picks at a chunk by the biome check alone
     * (weighted choice, the next one when its biomes do not hold the chunk's middle at the ground of the drainage field),
     * or null. The terrain checks of the structure itself are left out: a road may keep off a start that does not come. */
    private final Map<Thread, NoiseBiomeResolver> structureResolvers = new WeakHashMap<>();

    private NoiseBiomeResolver structureBiomes(RandomState state) {
        Thread worker = Thread.currentThread();
        synchronized (structureResolvers) {
            NoiseBiomeResolver cached = structureResolvers.get(worker);
            if (cached != null) return cached;
        }
        NoiseBiomeResolver raw = generator.getBiomeSource().createCachingResolver(state);
        NoiseBiomeResolver layered = dev.freshgenerator.underground.CaveBiomes.structureResolver(raw, generator, generator.getBiomeSource(), state);
        NoiseBiomeResolver res = layered != null ? layered : raw;
        synchronized (structureResolvers) {
            if (!stopped) structureResolvers.put(worker, res);
        }
        return res;
    }

    private String selected(RandomState state, HydroField field, Holder<StructureSet> set, ChunkPos pos) {
        var list = set.value().structures();
        int x = pos.getMiddleBlockX(), z = pos.getMiddleBlockZ();
        int y = (int) Math.floor(field.model().terrain().at(x, z));
        Holder<Biome> here = structureBiomes(state).getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z));
        List<StructureSet.StructureSelectionEntry> entries = new ArrayList<>(list);
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
        random.setLargeFeatureSeed(seed, pos.x(), pos.z());
        int total = 0;
        for (var e : entries) total += e.weight();
        while (!entries.isEmpty()) {
            int index = 0;
            if (list.size() > 1) {
                int pick = random.nextInt(total);
                for (var e : entries) { pick -= e.weight(); if (pick < 0) break; index++; }
            }
            var chosen = entries.get(index);
            if (chosen.structure().value().biomes().contains(here))
                return chosen.structure().unwrapKey().map(k -> k.identifier().toString()).orElse("");
            if (list.size() == 1) break;
            entries.remove(index);
            total -= chosen.weight();
        }
        return null;
    }

    /** The network of a world with the adapted village set, or null. */
    public static RoadNetwork of(ServerLevel level, NoiseBasedChunkGenerator generator, RandomState state) {
        LastNetwork l = lastNetwork;
        if (l != null && l.state.get() == state) {
            if (l.absent) return null;
            RoadNetwork n = l.network.get();
            if (n != null) return n;
        }
        RoadNetwork n;
        synchronized (NETWORKS) {
            n = NETWORKS.get(state);
            if (n == null) {
                n = create(level, generator);
                NETWORKS.put(state, n);
            }
        }
        boolean absent = n == ABSENT;
        lastNetwork = new LastNetwork(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(absent ? null : n), absent);
        return absent ? null : n;
    }
    private static RoadNetwork create(ServerLevel level, NoiseBasedChunkGenerator generator) {
        var cfg = dev.freshgenerator.underground.FreshWorldSettings.of(level);
        if (!cfg.villageGridEnabled()) return ABSENT;
        Holder<StructureSet> activeSet = null;
        for (Holder<StructureSet> candidate : level.getChunkSource().getGeneratorState().possibleStructureSets()) {
            if (dev.freshgenerator.hydrology.StructureSets.isVillageSet(candidate)) {
                activeSet = candidate;
                break;
            }
        }
        if (activeSet == null && cfg.yieldStructureSets()) return ABSENT;
        if (activeSet == null) {
            var fallback = level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET)
                    .get(ResourceKey.create(Registries.STRUCTURE_SET, VILLAGES));
            if (fallback.isPresent()) activeSet = fallback.get();
        }
        if (activeSet == null || !(activeSet.value().placement() instanceof RandomSpreadStructurePlacement spread)) {
            Diagnostics.warnOnce("road-set", "FreshGenerator: no adapted village set " + VILLAGES + "; village roads are off");
            return ABSENT;
        }
        return new RoadNetwork(level, generator, activeSet, spread);
    }

    /** The network of a world, if one was created (no creation: structure generation calls this). */
    public static RoadNetwork existing(RandomState state) {
        LastNetwork l = lastNetwork;
        if (l != null && l.state.get() == state) {
            if (l.absent) return null;
            RoadNetwork n = l.network.get();
            if (n != null) return n;
        }
        synchronized (NETWORKS) {
            RoadNetwork n = NETWORKS.get(state);
            return n == ABSENT ? null : n;
        }
    }
    /** The start the planner already built for this structure at this chunk, handed over once; null if none. */
    public StructureStart takePending(Holder<net.minecraft.world.level.levelgen.structure.Structure> structure, ChunkPos pos) {
        long key = pos.pack();
        Object[] p = pending.get(key);
        if (p == null || p[0] != structure.value()) return null;
        // The order queue lets go of it too (code audits 25.11 OpenAI 3, Opus KO-05: handed-over keys stayed in it), under the
        // lock of the publication: a start taken between its put and the add of its key left the key in the queue for good,
        // and it evicted a later start of the same chunk (audit 03.12, DEEP-ROAD-HANDOFF).
        synchronized (pendingOrder) {
            if (!pending.remove(key, p)) return null;
            pendingOrder.remove(key);
        }
        return (StructureStart) p[1];
    }
    /** A village start the world built: the planner reads it instead of building it again. */
    public void record(Holder<net.minecraft.world.level.levelgen.structure.Structure> structure, ChunkPos pos, StructureStart start) {
        if (start.getPieces().isEmpty() || !placement.getPotentialStructureChunk(seed, pos.x(), pos.z()).equals(pos)) return;
        Cell key = new Cell(cell(Math.floorDiv(pos.x(), spacing), Math.floorDiv(pos.z(), spacing)));
        if (plans.holds(key)) return;
        String id = structure.unwrapKey().map(k -> k.identifier().getPath()).orElse("village_plains");
        // A plan that replaces an absent one (its computation failed RETRIES times) changes the decisions already taken on the
        // pairs - the village may be an end of a pair or stand between two (audit 03.12, DEEP-ROAD-EDGE): they are taken again.
        if (plans.offer(key, VillagePlan.of(start, id))) {
            edges.clear();
            roads.clear();
            chunkRoads.clear();
        }
    }

    private static long cell(int i, int j) { return ((long) i << 32) ^ (j & 0xffffffffL); }

    // Only the base validity check is nested. It cannot ask for a rank, a final plan or a road.
    // In particular a pair evaluated by two planner workers cannot wait for each other's final plans.
    private static final ThreadLocal<Boolean> CHECKING = new ThreadLocal<>();
    public static boolean checkingBase() { return CHECKING.get() != null; }
    private final Memo<Cell, Boolean> viable = new Memo<>(8192, "village viability");
    private final Memo<Cell, Integer> ranks = new Memo<>(16384, "village neighbourhood");
    private final Memo<Cell, Integer> winners = new Memo<>(8192, "regional centre");

    private List<RoadGraph.Site> around(RandomState state, HydroField field, RoadGraph.Site a, int radius) {
        int cs = spacing * 16;
        List<RoadGraph.Site> near = new ArrayList<>();
        for (int i = Math.floorDiv((int)a.x()-radius,cs); i <= Math.floorDiv((int)a.x()+radius,cs); i++)
            for (int j = Math.floorDiv((int)a.z()-radius,cs); j <= Math.floorDiv((int)a.z()+radius,cs); j++) {
                if (cell(i, j) == a.cell()) continue;
                ChunkPos cand = placement.getPotentialStructureChunk(seed, i * spacing, j * spacing);
                if (Math.hypot(a.x() - cand.getMinBlockX(), a.z() - cand.getMinBlockZ()) > radius) continue;
                RoadGraph.Site b = site(state,field,i,j);
                if (b != null && b.cell() != a.cell() && a.distance(b) <= radius) near.add(b);
            }
        return near;
    }

    private int rank(RandomState state, HydroField field, RoadGraph.Site a) {
        Integer r = ranks.get(new Cell(a.cell()), () -> VillageRegion.tier(a,around(state,field,a,VillageRegion.RADIUS)));
        return r == null ? 0 : r;
    }

    // This inexpensive election may veto a promotion but can never create a settlement.
    // A candidate must still prove that enough neighbours survive native placement and terrain checks.
    int winner(RandomState state, HydroField field, RoadGraph.Site a) {
        Integer result = winners.get(new Cell(a.cell()), () -> {
            int t = rank(state,field,a);
            if (t == 0) return 0;
            int radius = t == VillageRegion.LARGE ? VillageRegion.LARGE_SPACING : VillageRegion.RADIUS;
            for (RoadGraph.Site b : around(state,field,a,radius)) {
                if (!VillageRegion.wins(seed,a,t,b,rank(state,field,b))) return 0;
            }
            return t;
        });
        return result == null ? 0 : result;
    }

    public int villageTier(RandomState state, HydroField field, ChunkPos pos) {
        if (stopped) return 0;
        int i = Math.floorDiv(pos.x(),spacing), j = Math.floorDiv(pos.z(),spacing);
        RoadGraph.Site a = site(state,field,i,j);
        if (a == null || pos.getMinBlockX() != a.x() || pos.getMinBlockZ() != a.z()) return 0;
        viable.offer(new Cell(a.cell()), Boolean.TRUE);
        int t = winner(state,field,a);
        if (t == 0) return 0;
        List<RoadGraph.Site> confirmed = new ArrayList<>();
        for (RoadGraph.Site b : around(state,field,a,VillageRegion.RADIUS)) {
            if (stopped) return 0;
            if (!VillageRegion.close(a,b)) continue;
            Cell bCell = new Cell(b.cell());
            if (Boolean.TRUE.equals(viable.get(bCell, () -> {
                var existing = plans.map.get(bCell);
                if (existing != null && existing.isDone()) return existing.getNow(null) != null;
                // Ordinary tier-0 neighbours are never expanded, so computing plan(state, b) once caches
                // their final VillagePlan + pending StructureStart and avoids regenerating them twice.
                if (winner(state, field, b) == 0) return plan(state, b) != null;
                CHECKING.set(Boolean.TRUE);
                try { return generatePlan(state,b) != null; }
                finally { CHECKING.remove(); }
            }))) confirmed.add(b);
        }
        return Math.min(t,VillageRegion.tier(a,confirmed));
    }

    // Only relax the random roll on a spoke. Blockers, bridge and gradient rules remain mandatory.
    boolean considered(RandomState state, HydroField field, RoadGraph.Site a, RoadGraph.Site b) {
        return RoadGraph.rolled(seed,a,b) || (VillageRegion.close(a,b)
                && (winner(state,field,a) != 0 || winner(state,field,b) != 0));
    }

    /** The roads that may cover a chunk. */
    public List<Road> roadsAt(RandomState state, HydroField field, int chunkX, int chunkZ) {
        return roadsNear(state, field, chunkX, chunkZ, 0);
    }

    /** Non-blocking lookup of already-planned roads for a chunk (returns empty on cache miss instead of
     * launching synchronous village/road planning on the live server tick thread). */
    public List<Road> cachedRoadsAt(RandomState state, int chunkX, int chunkZ) {
        if (stopped || !dev.freshgenerator.underground.FreshWorldSettings.of(state).villageRoadsEnabled()) return List.of();
        var cached = chunkRoads.map.get(new ChunkQuery(chunkX, chunkZ, 0));
        if (cached == null || !cached.isDone() || cached.isCompletedExceptionally()) return List.of();
        List<Road> result = cached.getNow(null);
        return result == null ? List.of() : result;
    }

    /** The roads that may cover a chunk expanded by blockMargin blocks on each side. */
    public List<Road> roadsNear(RandomState state, HydroField field, int chunkX, int chunkZ, int blockMargin) {
        if (stopped || !dev.freshgenerator.underground.FreshWorldSettings.of(state).villageRoadsEnabled()) return List.of();
        int margin = Math.max(0, blockMargin);
        ChunkQuery query = new ChunkQuery(chunkX, chunkZ, margin);
        var cached = chunkRoads.map.get(query);
        if (cached != null) return Memo.await(cached);
        List<Road> result = chunkRoads.get(query, () -> computeRoadsNear(state, field, chunkX, chunkZ, margin));
        return result == null ? List.of() : result;
    }

    private List<Road> computeRoadsNear(RandomState state, HydroField field, int chunkX, int chunkZ, int margin) {
        if (stopped) return List.of();
        int x0 = chunkX << 4, z0 = chunkZ << 4;
        double px = x0 + 8, pz = z0 + 8;
        int ci = Math.floorDiv(chunkX, spacing), cj = Math.floorDiv(chunkZ, spacing);
        // Any pair (sa, sb) with dist(sa, sb) <= MAX_SPAN and covers(sa, sb, px, pz, 24 + margin) obeys
        // dist(p, sa) <= 0.5 * (1 + FACTOR) * MAX_SPAN + REACH + 24 + margin by the triangle inequality.
        double maxReach = Math.min(reach + margin,
                0.5 * (1.0 + RoadGraph.FACTOR) * RoadGraph.MAX_SPAN + RoadGraph.REACH + 24.0 + margin + 1.0);
        int cellReach = (int) Math.ceil(maxReach / (spacing * 16.0)) + 1;
        List<RoadGraph.Site> near = null;
        for (int dj = -cellReach; dj <= cellReach; dj++) for (int di = -cellReach; di <= cellReach; di++) {
            int si = ci + di, sj = cj + dj;
            ChunkPos cand = placement.getPotentialStructureChunk(seed, si * spacing, sj * spacing);
            if (Math.hypot(cand.getMinBlockX() - px, cand.getMinBlockZ() - pz) > maxReach) continue;
            RoadGraph.Site s = site(state, field, si, sj);
            if (s != null && Math.hypot(s.x() - px, s.z() - pz) <= maxReach) {
                if (near == null) near = new ArrayList<>();
                near.add(s);
            }
        }
        if (near == null || near.size() < 2) return List.of();
        record Candidate(RoadGraph.Site a, RoadGraph.Site b, Edge key, List<RoadGraph.Site> blockers) { }
        List<Candidate> pairs = null;
        java.util.LinkedHashSet<RoadGraph.Site> needed = null;
        for (int a = 0; a < near.size(); a++) for (int b = a + 1; b < near.size(); b++) {
            RoadGraph.Site sa = near.get(a), sb = near.get(b);
            if (sa.cell() > sb.cell()) { RoadGraph.Site t = sa; sa = sb; sb = t; }
            // The road is routed inside the same ellipse (foci at the sites): a chunk it touches always asks for it
            // (code audit 25.11 N-7: the corridor used the village centres, the chunk filter the sites).
            if (sa.distance(sb) > RoadGraph.MAX_SPAN || !RoadGraph.covers(sa, sb, px, pz, 24 + margin) || !considered(state, field, sa, sb)) continue;
            if (pairs == null) pairs = new ArrayList<>();
            Edge key = new Edge(sa.cell(), sb.cell());
            List<RoadGraph.Site> checked = null;
            if (!edges.map.containsKey(key)) {
                if (needed == null) needed = new java.util.LinkedHashSet<>();
                needed.add(sa); needed.add(sb);
                checked = blockers(state, field, sa, sb);
                needed.addAll(checked);
            }
            pairs.add(new Candidate(sa, sb, key, checked));
        }
        if (pairs == null) return List.of();
        if (needed != null) prefetch(state, needed);
        List<Road> out = null;
        for (Candidate p : pairs) {
            if (stopped) return List.of();
            if (!edge(state, field, p.a(), p.b(), p.key(), p.blockers())) continue;
            Road r = road(state, field, p.a(), p.b());
            if (r != null && r.line().touches(x0 - margin, z0 - margin, x0 + 15 + margin, z0 + 15 + margin)) {
                if (out == null) out = new ArrayList<>();
                out.add(r);
            }
        }
        return out == null ? List.of() : List.copyOf(out);
    }

    /** Builds the plans of several villages side by side and returns when all are known (code audit 25.11 Opus KO-10:
     * built one after another by the first thread that asked, they held the other generation threads waiting on the
     * road; the generation around a new village took up to twice as long). Pure values: the same in any order. */
    private void prefetch(RandomState state, java.util.Collection<RoadGraph.Site> sites) {
        if (stopped) return;
        List<RoadGraph.Site> todo = new ArrayList<>();
        for (RoadGraph.Site s : sites) if (!plans.map.containsKey(new Cell(s.cell()))) todo.add(s);
        if (todo.size() <= 1) return;
        List<CompletableFuture<?>> running = new ArrayList<>(todo.size());
        for (RoadGraph.Site s : todo) {
            if (stopped) break;
            running.add(CompletableFuture.runAsync(() -> { if (!stopped) plan(state, s); }, PLANNER));
        }
        for (CompletableFuture<?> f : running) {
            if (stopped) break;
            Memo.await(f);
        }
    }
    private final java.util.concurrent.atomic.AtomicLongArray recentAhead = new java.util.concurrent.atomic.AtomicLongArray(256);

    /** Roads planned ahead (code audit 01.12 V-3: a new pair of villages - their plans, the route, the drainage tiles of
     * its ellipse - was planned by the decoration of the first chunk on the way, a synchronous stage: the whole server
     * waited 0.1-1.5 s). A chunk that gets its structure starts asks for the roads that may cover it on a background
     * thread; its decoration, several stages later, finds them planned or waits for the same computation (each memo key
     * is computed once). Pure values: the same roads in any order. Deduplicated per 2x2 chunk block with a short queue so
     * long teleports drop stale pre-teleport jobs immediately instead of starving the destination chunk. */
    public void ahead(RandomState state, HydroField field, int chunkX, int chunkZ) {
        if (stopped || !dev.freshgenerator.underground.FreshWorldSettings.of(state).villageRoadsEnabled()) return;
        int mx = chunkX >> 1, mz = chunkZ >> 1;
        long key = ((long) mx << 32) | (mz & 0xffffffffL);
        int slot = ((mx * 31) ^ (mz * 17)) & 255;
        if (recentAhead.getAndSet(slot, key) == key) return;
        int baseX = mx << 1, baseZ = mz << 1;
        AHEAD.execute(() -> {
            if (stopped) return;
            try {
                roadsNear(state, field, baseX, baseZ, 16);
            } catch (RuntimeException | StackOverflowError e) {
                Diagnostics.warnOnce("road-ahead", "FreshGenerator: roads planned ahead of a chunk failed and are planned with it instead (" + e + ")");
            }
        });
    }
    private static final java.util.concurrent.ThreadPoolExecutor AHEAD = new java.util.concurrent.ThreadPoolExecutor(1, 1, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(64), runnable -> {
                Thread t = new Thread(runnable, "FreshGenerator road planner");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    static { AHEAD.allowCoreThreadTimeOut(true); }
    /** Dedicated ForkJoinPool so {@link dev.freshgenerator.core.Waits#await} uses ForkJoinPool.managedBlock compensation
     * without oversubscribing CPU cores alongside C2ME workers and HydroParallel during teleports. */
    private static final java.util.concurrent.ForkJoinPool PLANNER = new java.util.concurrent.ForkJoinPool(
            Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 3)), pool -> {
                var t = java.util.concurrent.ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool);
                t.setName("FreshGenerator village planner-" + t.getPoolIndex());
                t.setDaemon(true);
                return t;
            }, null, true);
    /** The sites closer to both ends of a pair than the ends to each other: the villages that may take the road. */
    private List<RoadGraph.Site> blockers(RandomState state, HydroField field, RoadGraph.Site a, RoadGraph.Site b) {
        List<RoadGraph.Site> out = new ArrayList<>();
        double d = a.distance(b), mx = (a.x() + b.x()) / 2, mz = (a.z() + b.z()) / 2;
        int cs = spacing * 16;
        int i0 = Math.floorDiv((int) Math.floor(mx - d), cs) - 1, i1 = Math.floorDiv((int) Math.ceil(mx + d), cs) + 1;
        int j0 = Math.floorDiv((int) Math.floor(mz - d), cs) - 1, j1 = Math.floorDiv((int) Math.ceil(mz + d), cs) + 1;
        for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
            long k = cell(i, j);
            if (k == a.cell() || k == b.cell()) continue;
            ChunkPos cand = placement.getPotentialStructureChunk(seed, i * spacing, j * spacing);
            int cx = cand.getMinBlockX(), cz = cand.getMinBlockZ();
            if (Math.hypot(a.x() - cx, a.z() - cz) >= d || Math.hypot(b.x() - cx, b.z() - cz) >= d) continue;
            RoadGraph.Site s = site(state, field, i, j);
            if (s != null && !RoadGraph.neighbours(a, b, List.of(s))) out.add(s);
        }
        return out;
    }

    /** The approximate village of a placement cell, or null: a village biome at the corner of its start chunk (where
     * the start piece is placed) or at four points around it - the meeting point of a rotated town centre lies within
     * about ten blocks (code audit 25.11: the chunk's middle alone missed a real snowy village). */
    RoadGraph.Site site(RandomState state, HydroField field, int i, int j) {
        long key = cell(i, j);
        // The same placement cell is probed from many neighbouring chunks. Avoid building
        // a capturing supplier on a hit. A pending future must still use the managed wait.
        Cell cell = new Cell(key);
        var cached = sites.map.get(cell);
        if (cached != null) return Memo.await(cached);
        return sites.get(cell, () -> {
            ChunkPos pos = placement.getPotentialStructureChunk(seed, i * spacing, j * spacing);
            // The cell's chance of a village (the set's frequency, user request 25.11): an empty cell is no site.
            var structures = structureState.get();
            if (structures == null || !placement.isStructureChunk(structures, pos.x(), pos.z())) return null;
            int x0 = pos.getMinBlockX(), z0 = pos.getMinBlockZ();
            NoiseBiomeResolver biomes = structureBiomes(state);
            for (int[] p : SITE_PROBES) {
                int x = x0 + p[0], z = z0 + p[1];
                double y = field.model().groundAt(x, z);
                Holder<Biome> b = biomes.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock((int) Math.floor(y)), QuartPos.fromBlock(z));
                for (var entry : villages.value().structures())
                    if (entry.structure().value().biomes().contains(b)) return new RoadGraph.Site(key, x0, z0, field.model().groundAt(x0, z0));
            }
            return null;
        });
    }
    private static final int[][] SITE_PROBES = {{0, 0}, {-10, -10}, {10, -10}, {-10, 10}, {10, 10}};

    /** Relative-neighbourhood test of a pair over the villages around it. A site that would take the road is checked
     * against the real village of its cell: about one site in eight is no village (a biome edge, a meeting point on the
     * water), and it must not keep two real neighbours apart (seed 31337: 8 of 18 drawn pairs lost). */
    boolean edge(RandomState state, HydroField field, RoadGraph.Site a, RoadGraph.Site b) {
        return edge(state, field, a, b, new Edge(a.cell(), b.cell()), null);
    }

    private boolean edge(RandomState state, HydroField field, RoadGraph.Site a, RoadGraph.Site b,
                         Edge key, List<RoadGraph.Site> checked) {
        var cached = edges.map.get(key);
        if (cached != null) return Boolean.TRUE.equals(Memo.await(cached));
        return Boolean.TRUE.equals(edges.get(key, () -> {
            // Both ends must be real villages (code audit 26.11 KO-04: 5 of 9 drawn pairs had an empty site at one end -
            // two villages built for nothing each time). Their plans are prefetched with the blockers.
            VillagePlan pa = plan(state, a), pb = plan(state, b);
            if (pa == null || pb == null) return false;
            if (!RoadGraph.rolled(seed,a,b) && (!VillageRegion.close(a,b) || (pa.tier() == 0 && pb.tier() == 0))) return false;
            // Only reuse this query's immutable site values, never the outcome of a village plan.
            // Recheck after a site failure or a cache hit evicted between prefetch and this lookup.
            var candidates = checked != null && sites.failures.get() == 0 ? checked : blockers(state, field, a, b);
            for (RoadGraph.Site s : candidates) if (plan(state, s) != null) return false;
            return true;
        }));
    }

    /** The real village of a cell (the native structure selection with Structure.generate), or null. */
    VillagePlan plan(RandomState state, RoadGraph.Site s) {
        Cell key = new Cell(s.cell());
        var cached = plans.map.get(key);
        if (cached != null) return Memo.await(cached);
        return plans.get(key, () -> generatePlan(state, s));
    }

    private VillagePlan generatePlan(RandomState state, RoadGraph.Site s) {
        int i = (int) (s.cell() >> 32), j = (int) s.cell();
        ChunkPos pos = placement.getPotentialStructureChunk(seed, i * spacing, j * spacing);
        var list = villages.value().structures();
        var climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
        List<StructureSet.StructureSelectionEntry> entries = new ArrayList<>(list);
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
        random.setLargeFeatureSeed(seed, pos.x(), pos.z());
        int total = 0;
        for (var e : entries) total += e.weight();
        while (!entries.isEmpty()) {
            StructureSet.StructureSelectionEntry chosen;
            int index = 0;
            if (list.size() == 1) chosen = entries.get(0);
            else {
                int pick = random.nextInt(total);
                for (var e : entries) { pick -= e.weight(); if (pick < 0) break; index++; }
                chosen = entries.get(index);
            }
            var structure = chosen.structure();
            HolderSet<Biome> biomes = structure.value().biomes();
            StructureStart start;
            boolean alreadyPlanning = PLANNING.get() != null;
            if (!alreadyPlanning) PLANNING.set(Boolean.TRUE);
            try {
                start = structure.value().generate(structure, dimension, registries, generator, generator.getBiomeSource(), climate,
                        state, templates, seed, pos, height, biomes::contains);
            } finally {
                if (!alreadyPlanning) PLANNING.remove();
            }
            if (start != null && !start.getPieces().isEmpty()) {
                if (!checkingBase()) synchronized (pendingOrder) {
                    if (pending.put(pos.pack(), new Object[]{structure.value(), start}) == null) pendingOrder.add(pos.pack());
                    while (pending.size() > PENDING_LIMIT) {
                        Long old = pendingOrder.poll();
                        if (old == null) break;
                        pending.remove(old);
                    }
                }
                return VillagePlan.of(start, structure.unwrapKey().map(k -> k.identifier().getPath()).orElse("village_plains"));
            }
            if (list.size() == 1) break;
            entries.remove(index);
            total -= chosen.weight();
        }
        return null;
    }

    /** Blocks a road keeps off the pieces of a third village near its corridor (and off the inside of its area). */
    static final int OTHER_VILLAGE = 8;

    Road road(RandomState state, HydroField field, RoadGraph.Site a, RoadGraph.Site b) {
        Edge key = new Edge(a.cell(), b.cell());
        var cached = roads.map.get(key);
        if (cached != null) return Memo.await(cached);
        return roads.get(key, () -> {
            VillagePlan pa = plan(state, a), pb = plan(state, b);
            if (pa == null || pb == null || pa.exits().isEmpty() || pb.exits().isEmpty()) return null;
            // Other villages near the corridor: the road keeps off them (it joins its two villages only). Only real ones:
            // an approximate site without a village made the road bend round empty land (code audit 25.11 OpenAI 5). Their
            // area as built - the box of their pieces and a margin round every piece (code audit 01.12 M-4: a square of
            // 72 blocks round the start chunk missed the outer houses, up to 90 blocks out, and kept the road off empty
            // land on the other side).
            List<VillagePlan> others = new ArrayList<>();
            List<RoadGraph.Site> corridor = new ArrayList<>();
            int cs = spacing * 16;
            double minX = Math.min(pa.x(), pb.x()) - reach / 2, maxX = Math.max(pa.x(), pb.x()) + reach / 2;
            double minZ = Math.min(pa.z(), pb.z()) - reach / 2, maxZ = Math.max(pa.z(), pb.z()) + reach / 2;
            for (int j = Math.floorDiv((int) Math.floor(minZ), cs) - 1; j <= Math.floorDiv((int) Math.ceil(maxZ), cs) + 1; j++)
                for (int i = Math.floorDiv((int) Math.floor(minX), cs) - 1; i <= Math.floorDiv((int) Math.ceil(maxX), cs) + 1; i++) {
                    long k = cell(i, j);
                    if (k == a.cell() || k == b.cell()) continue;
                    ChunkPos cand = placement.getPotentialStructureChunk(seed, i * spacing, j * spacing);
                    if (!RoadGraph.covers(a, b, cand.getMinBlockX(), cand.getMinBlockZ(), 148)) continue;
                    RoadGraph.Site s = site(state, field, i, j);
                    if (s != null && s.cell() != a.cell() && s.cell() != b.cell() && RoadGraph.covers(a, b, s.x(), s.z(), 148)) corridor.add(s);
                }
            prefetch(state, corridor);
            for (RoadGraph.Site s : corridor) { VillagePlan o = plan(state, s); if (o != null) others.add(o); }
            List<int[]> structures = foreign(state, field, a, b);
            RoadRouter.Blocked blocked = (x, z) -> {
                if (pa.building(x, z, 1) || pb.building(x, z, 1)) return true;
                for (VillagePlan o : others) if (o.keepsOff(x, z, OTHER_VILLAGE)) return true;
                for (int[] o : structures) if (x >= o[0] && x <= o[2] && z >= o[1] && z <= o[3]) return true;
                return false;
            };
            var settings = generator.generatorSettings().value();
            RoadHoles holes = new RoadHoles(dev.freshgenerator.landform.LandformDensity.world(state, settings),
                    dev.freshgenerator.landform.CaveHallDensity.model(state, settings),
                    dev.freshgenerator.landform.CaveRoomDensity.model(state, settings, registries), field.model().terrain());
            RoadRouter router = new RoadRouter(new FieldTerrain(field), blocked, (x, z) -> pa.inside(x, z) || pb.inside(x, z),
                    (x, z) -> pa.near(x, z, 16) || pb.near(x, z, 16), holes);
            long id = dev.freshgenerator.core.road.RoadHash.of(seed, a.cell(), b.cell());
            RoadLine line = router.plan(id, seed, pa.exits(), pb.exits(), a.x(), a.z(), b.x(), b.z(), RoadGraph.corridor(a, b));
            if (line == null) { unbuilt(pa, pb, router.outcome); return null; }
            // Paint intentional ruins and incomplete approaches, but never count
            // those pairs as having an uninterrupted through route.
            if (!line.continuous) unbuilt(pa, pb, line.bridges.stream()
                    .anyMatch(bridge -> bridge.state == Bridge.State.RUINED) ? "ruined crossing" : router.outcome);
            NoiseBiomeResolver biomes = structureBiomes(state);
            RoadPainter.Materials[] materials = new RoadPainter.Materials[line.bridges.size()];
            HydroField.Column column = new HydroField.Column();
            for (int k = 0; k < materials.length; k++) {
                Bridge br = line.bridges.get(k);
                int bx = br.alongX ? (br.lo + br.hi) / 2 : br.centre, bz = br.alongX ? br.centre : (br.lo + br.hi) / 2;
                // The biome of the valley the bridge stands in, read at the ground before the river cut it (code audit
                // 01.12 M-3: at the water of a deep valley the source answers with the underground - an oak or cobblestone
                // bridge in a spruce or acacia land; HydroBiomes stores the surface biome there as well).
                field.column(bx, bz, column);
                int y = Math.max(br.deck, (int) Math.floor(column.base));
                materials[k] = RoadPainter.Materials.of(biomes.getNoiseBiome(QuartPos.fromBlock(bx), QuartPos.fromBlock(y), QuartPos.fromBlock(bz)), br.seed);
            }
            return new Road(line, pa, pb, materials);
        });
    }
    private final java.util.concurrent.atomic.AtomicInteger unbuilt = new java.util.concurrent.atomic.AtomicInteger();
    /** Why a pair of villages got no road, in the log: the first eight of a world, then the 16th, 32nd... (code audit
     * 01.12 M-12: the reason was known to the router and lost). */
    private void unbuilt(VillagePlan pa, VillagePlan pb, String outcome) {
        int n = unbuilt.incrementAndGet();
        if (n <= 8 || Integer.bitCount(n) == 1)
            Diagnostics.sink.accept("FreshGenerator: no through road between the " + pa.type() + " village at " + pa.x() + "," + pa.z() + " and the "
                    + pb.type() + " village at " + pb.x() + "," + pb.z() + ": " + outcome + " (" + n + (n == 1 ? " pair" : " pairs") + " in this world so far)");
    }

    /** Planned roads so far (audits). */
    public List<Road> known() {
        List<Road> out = new ArrayList<>();
        for (var f : roads.map.values()) { Road r = f.getNow(null); if (r != null) out.add(r); }
        return out;
    }
    public int sitesKnown() { return sites.map.size(); }

    /** Once-per-key computation shared by the generation threads (the others wait for the first). A failure (an
     * exception) is computed again at once, up to RETRIES times, and then kept as "none" (code audit 01.12 V-1: a failed
     * village plan was retried only by the next request, while the pair and the road computed from it in the same request
     * kept "no road" for the whole session - and after a restart the new chunks drew the road the old ones lacked); a value
     * offered meanwhile wins. Past the limit the oldest finished entries are dropped and computed again. */
    static final class Memo<K, V> {
        final ConcurrentHashMap<K, CompletableFuture<V>> map = new ConcurrentHashMap<>();
        /** Keys in the order they came: past the limit the oldest finished quarter goes (code audits 25.11 Fable K-09,
         * Opus KO-05: dropping every finished entry at once made each village near the player plan again in a row). */
        final java.util.concurrent.ConcurrentLinkedQueue<K> order = new java.util.concurrent.ConcurrentLinkedQueue<>();
        private final java.util.concurrent.atomic.AtomicInteger failures = new java.util.concurrent.atomic.AtomicInteger();
        /** Computations of a key that fail in a row before "none" is kept (code audits 26.11 OpenAI FG94-02, FG094-02: a
         * failure is no fact about the world). */
        static final int RETRIES = 3;
        private final int limit;
        private final String what;
        /** Keys whose computation failed RETRIES times and holds "none" (or held it before an eviction); bounded, failures
         * are rare. */
        private final java.util.Set<K> failed = ConcurrentHashMap.newKeySet();
        /** Run when a key of {@code failed} gets a value (computed again after an eviction, or offered). */
        private final Runnable recovered;
        Memo(int limit, String what) { this(limit, what, null); }
        Memo(int limit, String what, Runnable recovered) { this.limit = limit; this.what = what; this.recovered = recovered; }
        private void recovered(K key) {
            if (failed.remove(key) && recovered != null) recovered.run();
        }
        V get(K key, Supplier<V> compute) {
            CompletableFuture<V> f = map.get(key);
            if (f != null) return await(f);
            if (map.size() > limit) trim();
            CompletableFuture<V> mine = new CompletableFuture<>();
            f = map.putIfAbsent(key, mine);
            if (f != null) return await(f);
            V v = null;
            boolean gaveUp = false;
            for (int attempt = 1; ; attempt++) {
                try {
                    v = compute.get();
                    break;
                } catch (RuntimeException e) {
                    report(e);
                    // A value offered meanwhile (a village the world built) completed this very future and wins (code audits
                    // 27.11 K-10, 28.11); otherwise the key is computed again at once, and after RETRIES failures it holds "none".
                    if (mine.isDone() || attempt >= RETRIES) { v = null; gaveUp = !mine.isDone(); break; }
                } catch (Error e) {
                    dropUnlessOffered(key, mine);
                    mine.completeExceptionally(e);
                    throw e;
                }
            }
            // A key enters the eviction order once it stays (code audit 27.11 OpenAI K-11).
            if (map.get(key) == mine) order.add(key);
            if (mine.complete(v)) {
                if (gaveUp) {
                    if (failed.size() >= limit) failed.clear();
                    failed.add(key);
                } else if (v != null) recovered(key);
            }
            return mine.join();
        }
        /** The value of a computation another thread runs, waited for without running other tasks meanwhile: a join in a
         * worker of the game's pool helps with unrelated chunk tasks, which may wait in turn for a drainage tile or a plan
         * the waiting thread holds - a ring of waits (01.12, the server stopped at "Selecting global world spawn"). The
         * road planner ahead (RoadNetwork.ahead) runs keys the decoration then waits for. */
        static <V> V await(CompletableFuture<V> f) {
            // A managed block (the pool may start a spare worker meanwhile), shared with the drainage tiles.
            return dev.freshgenerator.core.Waits.await(f);
        }
        /** Reported at the 1st, 2nd, 4th, 8th... failure of this world (code audits 25.11 Fable K-10, Opus KO-12), with the
         * top frames of the stack (audit 30.11, seed 4242: a ConcurrentModificationException without them). */
        private void report(RuntimeException e) {
            int n = failures.incrementAndGet();
            if (Integer.bitCount(n) != 1) return;
            StringBuilder at = new StringBuilder();
            StackTraceElement[] st = e.getStackTrace();
            for (int k = 0; k < Math.min(6, st.length); k++) at.append(k == 0 ? " at " : " < ").append(st[k]);
            Diagnostics.sink.accept("FreshGenerator: a " + what + " for village roads failed (" + n + (n == 1 ? " failure" : " failures")
                    + " in this world so far; computed again up to " + RETRIES + " times): " + e + at);
        }
        /** Removes a computation's own entry unless an offered value completed it (atomic with offer). If an offered
         * value kept mine in the map, record key in order so it stays evictable by trim(). */
        private void dropUnlessOffered(K key, CompletableFuture<V> mine) {
            boolean[] kept = {false};
            map.compute(key, (k, f) -> {
                if (f == mine && !mine.isDone()) return null;
                if (f == mine && mine.isDone()) kept[0] = true;
                return f;
            });
            if (kept[0]) order.add(key);
        }
        /** A value known from elsewhere (a village the world built): it replaces an absent or failed entry, never a
         * value. The limit holds here as well (code audit 26.11 OpenAI FG094-03: 10 000 offers past a limit of 4). */
        /** Returns whether the value replaced an entry already decided as absent (or failed). */
        boolean offer(K key, V value) {
            if (value == null) return false;
            if (map.size() > limit) trim();
            boolean[] added = {false}, replaced = {false};
            map.compute(key, (k, f) -> {
                if (f == null) { added[0] = true; return CompletableFuture.completedFuture(value); }
                if (!f.isDone() && f.complete(value)) return f; // a computation in flight: the known value wins
                if (f.isDone() && (f.isCompletedExceptionally() || f.getNow(null) == null)) { replaced[0] = true; return CompletableFuture.completedFuture(value); }
                return f;
            });
            if (added[0]) order.add(key);
            // An entry added where a failed "none" was evicted is a replacement as well (audit 27bd45ad CODE-R27-EDGE).
            if (added[0] && failed.contains(key)) replaced[0] = true;
            if (replaced[0]) failed.remove(key);
            return replaced[0];
        }
        /** Forgets every entry (decisions that depended on what changed are taken again). */
        synchronized void clear() { map.clear(); order.clear(); failed.clear(); }
        /** Whether a key holds a value (not an absent, failed or unfinished entry). */
        boolean holds(K key) {
            CompletableFuture<V> f = map.get(key);
            return f != null && f.isDone() && !f.isCompletedExceptionally() && f.getNow(null) != null;
        }
        private synchronized void trim() {
            int target = limit / 4 * 3;
            for (int guard = map.size() + 1; map.size() > target && guard > 0; guard--) {
                K old = order.poll();
                if (old == null) break;
                CompletableFuture<V> f = map.get(old);
                if (f != null && !f.isDone()) { order.add(old); continue; } // still computed by another thread
                map.remove(old);
            }
        }
    }
}

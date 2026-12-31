package dev.freshgenerator.core.hydro;

import dev.freshgenerator.core.GradientNoise;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;

/** Per-column result of the hydrology: final ground height (base terrain with carved valleys, channels and
 * plunge pools) and the water level there. Reaches and lakes are indexed per 128-block query tile. */
public final class HydroField {
    public static final int QUERY = 128;
    /** Column kinds. */
    public static final int NONE = 0, RIVER = 1, LAKE = 2, DRY = 3, POOL = 4;
    private static final int MARGIN = 8;
    /** The drainage model. Replaced by a fresh one (same inputs and seed) when it grows past MAX_MODEL_TILES: its
     * values are pure functions of the seed only as a whole - forgetting part of the derived state left a depression
     * half registered, and the next query described the same land as two basins with contradicting routes (a flow
     * cycle, five times the catchment, a stream moved over 800 blocks: code audit 24.11 F-1, seed 20261124). The query
     * tiles go with it: their values would stay valid, but a tile of the old model counted as ready while the fresh model
     * held none of its nodes, and the server thread built the model behind every ready check (audit 01.12 B-2); the old
     * tiles also held the whole old model in memory. */
    private volatile Epoch current;
    private static final int RECENT_BITS = 5, RECENT_MASK = (1 << RECENT_BITS) - 1;
    private record TileSlot(int qx, int qz, Tile tile) { }

    /** Publish the model and its caches as one unit. An old builder or waiter can finish after renew, but has
     * no reference to the new maps or front cache. Checking a generation then writing a shared cache would race. */
    private static final class Epoch {
        final HydroModel model;
        final ConcurrentHashMap<Long, Tile> tiles = new ConcurrentHashMap<>();
        // 32 x 32 query tiles = 4096 x 4096 blocks conflict-free, with no boxing on a front-cache hit.
        final java.util.concurrent.atomic.AtomicReferenceArray<TileSlot> recentTiles =
                new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * RECENT_BITS));
        final ConcurrentHashMap<Long, java.util.concurrent.CompletableFuture<Tile>> building = new ConcurrentHashMap<>();
        final java.util.concurrent.atomic.AtomicInteger builds = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();

        Epoch(HydroModel model) { this.model = model; }

        Tile readyTile(int qx, int qz, boolean promote) {
            int slot = (qx & RECENT_MASK) | ((qz & RECENT_MASK) << RECENT_BITS);
            TileSlot s = recentTiles.getAcquire(slot);
            if (s != null && s.qx == qx && s.qz == qz) return s.tile;
            Tile t = tiles.get(HydroModel.hashed(HydroModel.node(qx, qz)));
            if (promote && t != null) recentTiles.setRelease(slot, new TileSlot(qx, qz, t));
            return t;
        }
    }

    /** A single catchment can exceed MAX_MODEL_TILES on its own (2499 tiles on a synthetic endless slope).
     * Wait for this many query tiles before renewing, to avoid recomputing the whole catchment on every miss. */
    static final int MIN_BUILDS = 1024;

    private static final java.util.concurrent.atomic.AtomicLong NEXT_ID = new java.util.concurrent.atomic.AtomicLong(1);
    private final long id = NEXT_ID.getAndIncrement();
    private final boolean dryOnly;
    private final Tile emptyTile;
    private final WetlandRelief marsh;
    private final CoastalBanks banks;
    private final GradientNoise lakeFloor;
    public HydroField(HydroModel model) {
        this(model, false);
    }
    /** When {@code dryOnly} is true, no drainage tiles, rivers, inland lakes, or river valleys are computed or carved,
     * while base terrain heights and {@link #model()} remain available for biomes, caves, soils, and landforms. */
    public HydroField(HydroModel model, boolean dryOnly) {
        HydroModel bound = dryOnly ? model.asDryOnly() : model;
        this.dryOnly = dryOnly;
        this.marsh = (!dryOnly && bound.inputs.wetlandRelief()) ? new WetlandRelief(bound.inputs, bound.seed) : null;
        this.banks = new CoastalBanks(bound.terrain, bound.seed);
        this.lakeFloor = new GradientNoise(bound.seed ^ 0x4C414B45464CL);
        this.current = new Epoch(bound);
        this.emptyTile = dryOnly
                ? new Tile(new HydroReach[0], new HydroModel.Group[0], new HydroModel.Group[0],
                        new HydroOutlet[0], new HydroMouth[0], bound)
                : null;
        this.grottoes = new SeaGrottoes(this, bound.seed);
    }
    public boolean isDryOnly() { return dryOnly; }
    /** Node-exact landscape climate setting at block column (x, z) — zero full drainage tiles in dryOnly mode. */
    public HydroClimate.Setting settingAt(int x, int z) {
        return current.model.setting(HydroModel.nodeAt(x, z));
    }
    /** Sea caves at the foot of the cliffs of the coast (cut by the noise fill). */
    private final SeaGrottoes grottoes;
    public SeaGrottoes grottoes() { return grottoes; }
    public HydroModel model() { return current.model; }
    /** Whether the query tile of a column is built by the current model (a read that does not compute the model): then
     * the model tiles round it are built too, and the column itself computes nothing new - but its neighbours across the
     * tile's edge and the sea floor of an open-sea column (canyons, guyots: seaColumn) may. After a renewal the query tiles
     * of the old model stay valid for the columns, but the fresh model holds none of their nodes: a tile of the old model
     * counted as ready made the server thread build the model (HydroIce, CaveBiomes, the spare resolver - audit 01.12 B-2). */
    public boolean ready(int x, int z) {
        if (dryOnly) return true;
        Epoch e = current;
        return e.readyTile(x >> 7, z >> 7, true) != null && current == e;
    }

    static final class Tile {
        volatile long used;
        final HydroReach[] reaches;
        final HydroModel.Group[] lakes;
        /** Dry basins of the arid climates whose floor is a salt flat (HydroModel.playa). */
        final HydroModel.Group[] pans;
        final HydroOutlet[] outlets;
        /** Deltas and estuaries at the river mouths reaching the tile (HydroMouth). */
        final HydroMouth[] mouths;
        /** HydroModel and generation that built this tile (paired so evaluate() never mixes generations across renew()). */
        final HydroModel model;
        final int generation;
        Tile(HydroReach[] reaches, HydroModel.Group[] lakes, HydroModel.Group[] pans, HydroOutlet[] outlets, HydroMouth[] mouths, HydroModel model) {
            this.reaches = reaches; this.lakes = lakes; this.pans = pans; this.outlets = outlets; this.mouths = mouths;
            this.model = model; this.generation = model == null ? 0 : model.generation;
        }
    }

    /** Mutable column result. */
    public static final class Column {
        public double base, terrain;
        public int water = HydroModel.NO_WATER, kind = NONE;
        /** Distance to the nearest channel centreline (blocks), or +inf. */
        public double channelDistance = Double.POSITIVE_INFINITY;
        /** Distance to the nearest wet channel edge or lake (blocks, 0 inside, capped), for dry-bank masks. */
        public double wetDistance = Double.POSITIVE_INFINITY;
        /** Channel width of the river owning the column (0 elsewhere). */
        public double width;
        /** Highest water within 8 blocks upstream of a wet channel column (its water elsewhere, NO_WATER when dry): above
         * the water in a riffle zone, where the flowing water of a step spreads one block above the lower water. */
        public int hold = HydroModel.NO_WATER;
        boolean springMargin, cascade;
        /** Top water block of the water that sets wetDistance (the nearest river, pool or lake), or NO_WATER: the forest
         * counts its low-bank terms from it (code audit 24.11 F1: eight rays missed the water between them and took the
         * sea level beside a stream at Y75). */
        public int nearWater = HydroModel.NO_WATER;
        /** Ground below the sea level here holds no sea water (HydroInputs.seaFree): rifts and closed crater bowls. */
        public boolean seaFree;
        /** Flood level of the salt flat whose floor this dry column is (the lowest flat of a dry basin of an arid climate,
         * HydroModel.playa), or NO_WATER. */
        public int playa = HydroModel.NO_WATER;
        /** 0 next to water, 1 from 28 blocks away (cave entrances keep clear of rivers and lakes). */
        public double dryBanks() { return HydroClimate.smooth(12, 28, wetDistance); }
        double dryBankHeight() {
            return water + (!cascade && hold > water
                    ? Math.min(2, hold - water) + RIFFLE_BANK - 1 : 1.0);
        }
        public boolean wet() { return water != HydroModel.NO_WATER && terrain <= water; }

        /** A steep reach is supplied from above. Intermediate ledges must not
         * become horizontal rows of self-replenishing water sources. */
        public boolean fallingRun() {
            return cascade && kind == RIVER && wet() && hold > water + 1;
        }
        /** On a falling reach the first lateral flow leaves the bed, not
         * the notional river stage several blocks above the rock. Keep the
         * upstream curtain separate from the lip it lands on. */
        public int spillLip() {
            return fallingRun() ? (int) Math.ceil(terrain) : water;
        }
        public int effectiveLip() {
            return fallingRun() ? spillLip() : effectiveWater();
        }
        /** Top water block including the native sea fill (every column below Y63 holds sea water in game, except
         * where the fill is off: seaFree). */
        public int effectiveWater() {
            int sea = !seaFree && terrain < HydroModel.SEA_LEVEL ? HydroModel.SEA_WATER : HydroModel.NO_WATER;
            return wet() ? Math.max(water, sea) : sea;
        }
        public boolean wetIncludingSea() { return effectiveWater() != HydroModel.NO_WATER && terrain <= effectiveWater(); }
    }

    Tile tile(int x, int z) {
        if (dryOnly) return emptyTile;
        int qx = x >> 7, qz = z >> 7;
        for (;;) {
            Epoch e = current;
            Tile t = e.readyTile(qx, qz, true);
            if (current != e) continue;
            if (t == null) {
                if (e.model.tilesCached() > MAX_MODEL_TILES && e.builds.get() >= MIN_BUILDS) {
                    renew(e.model);
                    continue;
                }
                t = buildOnce(e, HydroModel.hashed(HydroModel.node(qx, qz)), qx, qz);
                // Both the owner and all threads awaiting its future must retry after a model replacement.
                if (current != e) continue;
                int slot = (qx & RECENT_MASK) | ((qz & RECENT_MASK) << RECENT_BITS);
                e.recentTiles.setRelease(slot, new TileSlot(qx, qz, t));
            }
            long now = e.clock.get();
            if (t.used != now) t.used = now;
            return t;
        }
    }

    private static Tile buildOnce(Epoch epoch, long key, int qx, int qz) {
        java.util.concurrent.CompletableFuture<Tile> mine = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<Tile> other = epoch.building.putIfAbsent(key, mine);
        if (other != null) {
            // Without helping (core.Waits): a join here ran other chunks' tasks on this thread, and a task needing what this
            // thread computes further down its stack (a road plan, a lake) waited for it - a ring of waits.
            try { return dev.freshgenerator.core.Waits.await(other); }
            catch (java.util.concurrent.CompletionException e) {
                if (e.getCause() instanceof RuntimeException r) throw r;
                if (e.getCause() instanceof Error r) throw r;
                throw e;
            }
        }
        try {
            Tile t = epoch.tiles.get(key);
            if (t == null) {
                t = build(epoch.model, qx, qz);
                epoch.builds.incrementAndGet();
                if (epoch.tiles.size() > MAX_TILES) trimOldestHalf(epoch.tiles, MAX_TILES);
                epoch.tiles.put(key, t);
                epoch.clock.incrementAndGet();
            }
            mine.complete(t);
            return t;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            epoch.building.remove(key, mine);
        }
    }

    /** Query tiles kept (128-block tiles: ~1070 km²) and model tiles kept (1 km² each) before the least recently
     * used half is forgotten (audit 23.11 R-1: no more trimming around the last query). */
    static final int MAX_TILES = 1 << 16, MAX_MODEL_TILES = 2048;
    /** Forgets the least recently used half of the tiles once there are more than max (package-private: the test runs it
     * with a small limit while other threads stamp the tiles). */
    static void trimOldestHalf(ConcurrentHashMap<Long, Tile> tiles, int max) {
        synchronized (tiles) {
            if (tiles.size() <= max) return;
            // The oldest half by count: with equal stamps a cut "older than the median" removed nothing (code audit
            // 24.11 HY-03). Whole query tiles are independent and rebuilt identically.
            // The stamps are read once (code review 29.11 #1): other threads keep writing Tile.used while this sorts,
            // and a key that changes between comparisons breaks the sort contract (TimSort may throw and fail the
            // chunk on a long pre-generation).
            var entries = new ArrayList<Stamp>(tiles.size());
            for (var e : tiles.entrySet()) entries.add(new Stamp(e.getKey(), e.getValue(), e.getValue().used));
            entries.sort(java.util.Comparator.comparingLong(Stamp::used));
            for (int i = 0; i < entries.size() / 2; i++) tiles.remove(entries.get(i).key(), entries.get(i).tile());
        }
    }
    private record Stamp(Long key, Tile tile, long used) { }

    private static Tile build(HydroModel model, int qx, int qz) {
        int bx0 = qx * QUERY, bz0 = qz * QUERY, bx1 = bx0 + QUERY - 1, bz1 = bz0 + QUERY - 1;
        int i0 = Math.floorDiv(bx0, HydroModel.SPACING) - MARGIN, i1 = Math.floorDiv(bx1, HydroModel.SPACING) + MARGIN;
        int j0 = Math.floorDiv(bz0, HydroModel.SPACING) - MARGIN, j1 = Math.floorDiv(bz1, HydroModel.SPACING) + MARGIN;
        ArrayList<HydroReach> list = new ArrayList<>();
        ArrayList<HydroMouth> mouths = new ArrayList<>();
        for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
            long n = HydroModel.node(i, j);
            if (model.channel(n) == 0) continue;
            HydroReach r = model.reach(n);
            if (r == null) continue;
            // The mouth of a river reaches farther than the influence of its last reach (a delta's distributaries).
            if (r.wet && r.end == HydroReach.INTO_SEA) {
                HydroMouth mo = r.mouth(model);
                if (mo != null && mo.intersects(bx0, bz0, bx1, bz1)) mouths.add(mo);
            }
            if (r.maxX < bx0 || r.minX > bx1 || r.maxZ < bz0 || r.minZ > bz1) continue;
            list.add(r);
        }
        ArrayList<HydroModel.Group> lakes = new ArrayList<>();
        ArrayList<HydroModel.Group> pans = new ArrayList<>();
        ArrayList<HydroOutlet> outlets = new ArrayList<>();
        int d = HydroLakes.DIST_CAP + 1;
        for (HydroModel.Group g : model.basinsNear(i0 + MARGIN / 2, j0 + MARGIN / 2, i1 - MARGIN / 2, j1 - MARGIN / 2)) {
            model.decided(g);
            if (g.pan && model.playa(g) != null && g.playa.intersects(bx0 - d, bz0 - d, bx1 + d, bz1 + d)) pans.add(g);
            if (model.water(g) != HydroModel.NO_WATER) {
                // The shore distance reaches DIST_CAP beyond the mask: a lake just outside the tile still guards its bank
                // inside it (audit 23.11: seed 8675309 X1569 Z-4225 saw no lake 19 blocks away - cave mouths allowed).
                // A lake's shore cut (HydroShore) may reach farther than its water.
                if (g.mask != null && (g.mask.intersects(bx0 - d, bz0 - d, bx1 + d, bz1 + d)
                        || (g.mask.shore != null && g.mask.shore.intersects(bx0, bz0, bx1, bz1)))) lakes.add(g);
                // A tributary may end several lattice cells short of the real lake shore.
                // Index the entire extension from the basin, even on tiles beyond the original reach.
                for (HydroOutlet inlet : model.inlets(g))
                    if (inlet.intersects(bx0, bz0, bx1, bz1)) outlets.add(inlet);
                HydroOutlet o = model.outlet(g);
                if (o != null && o.intersects(bx0, bz0, bx1, bz1)) outlets.add(o);
            }
        }
        return new Tile(list.toArray(new HydroReach[0]), lakes.toArray(new HydroModel.Group[0]), pans.toArray(new HydroModel.Group[0]),
                outlets.toArray(new HydroOutlet[0]), mouths.toArray(new HydroMouth[0]), model);
    }
    /** Replaces a full model by a fresh one (once, whichever thread sees it first) and forgets the query tiles of the old
     * one: the worker threads build them again from the fresh model, the server thread sees them as not ready. */
    HydroModel renew(HydroModel full) {
        synchronized (this) {
            if (current.model == full) current = new Epoch(full.fresh());
            return current.model;
        }
    }

    /** The lake whose block-scale water covers a column, or null. */
    public HydroModel.Group lakeAt(int x, int z) {
        if (dryOnly) return null;
        for (HydroModel.Group g : tile(x, z).lakes) if (g.mask.contains(x, z)) return g;
        return null;
    }

    /** A column of a wide river (wet channel at least minWidth wide, over ground not below the sea) whose channel
     * centre lies within radius blocks of (x, z): {x, z, water}, or null. For the biome search, whose probes are
     * farther apart than a river is wide. */
    public double[] wideRiverNear(int x, int z, double radius, double minWidth) {
        if (dryOnly) return null;
        double[] pr = new double[2], best = null;
        double bestD = Double.POSITIVE_INFINITY;
        Column c = new Column();
        // The nearest such river, not the first in the tile list (code audit 24.11 K-13); pools of a river count too.
        for (HydroReach r : tile(x, z).reaches) {
            if (!r.wet || r.maxWidth() < minWidth) continue;
            if (x < r.minX + r.influence - radius - r.maxWidth() || x > r.maxX - r.influence + radius + r.maxWidth()
                    || z < r.minZ + r.influence - radius - r.maxWidth() || z > r.maxZ - r.influence + radius + r.maxWidth()) continue;
            r.project(x, z, pr);
            if (pr[0] > radius || pr[0] >= bestD || r.width(pr[1]) < minWidth) continue;
            double[] p = r.pointAt(pr[1]);
            int px = (int) Math.floor(p[0]), pz = (int) Math.floor(p[1]);
            column(px, pz, c);
            if ((c.kind == RIVER || c.kind == POOL) && c.wet() && c.width >= minWidth && c.base >= HydroModel.SEA_LEVEL) {
                bestD = pr[0];
                best = new double[]{px, pz, c.water};
            }
        }
        return best;
    }

    /** The mouth of a ponor's swallow hole (Landforms.Ponor with its bottom at px, pz) as the drainage model sees it:
     * {x, z, width of the stream there (0: a dry doline)}, or null when the model has no ponor there - the lattice node on
     * the bottom is no pit (a doline on a valley floor steeper than its depth), or the pit lies in a bigger basin. A hole
     * cut regardless let a river that runs on through the doline drain into the karst for ever (code review 30.11). The
     * mouth lies where the stream ends (the meanders of its channel move the end a few blocks off the node). */
    public double[] ponorHole(int px, int pz) {
        if (dryOnly) return null;
        HydroModel model = current.model;
        long node = HydroModel.nodeAt(px, pz), pit = model.terminal(node);
        if (pit != node || model.x(pit) != px || model.z(pit) != pz) return null;
        HydroModel.Group g = model.group(pit);
        if (!g.ponor || g.deepest != pit) return null;
        double best = PONOR_REACH, bx = px + 0.5, bz = pz + 0.5, width = 0;
        for (HydroReach r : reachesIn(px - 48, pz - 48, px + 48, pz + 48)) {
            if (!r.wet || r.to != pit) continue;
            double[] e = r.pointAt(r.length);
            double d = Math.hypot(e[0] - (px + 0.5), e[1] - (pz + 0.5));
            if (d < best) { best = d; bx = e[0]; bz = e[1]; width = r.width(r.length); }
        }
        return new double[]{bx, bz, width};
    }
    /** Whether (x, z) is open sea (an ocean node of the lattice, sea floor deep enough for the canyons and guyots, no dry
     * bowl): told without evaluating the column, whose sea floor builds the canyons of the area. The ground's tile must be
     * built (ready). */
    public boolean seaColumn(int x, int z) {
        if (dryOnly) return false;
        HydroModel model = current.model;
        return model.ocean(HydroModel.nodeAt(x, z)) && model.terrain.at(x, z) < HydroModel.SEA_LEVEL - SeaCanyons.FADE_NONE && !model.inputs.seaFree(x, z);
    }
    /** Farthest a stream's end may lie from a ponor's bottom node and still pour into its swallow hole. */
    public static final double PONOR_REACH = 8;
    /** The spring pools round a chunk (springsIn over the chunk and 24 blocks round it: their flooded passages reach that
     * far), memoized by chunk in a direct-mapped table: every noise fill of the chunk asks, and so does every height query
     * of a column there (structure starts, /locate - code review 30.11). A pure memo. */
    public java.util.List<double[]> springsNearChunk(int cx0, int cz0) {
        if (dryOnly) return java.util.List.of();
        int slot = ((cx0 >> 4) & 31) | ((cz0 >> 4) & 31) << 5;
        ChunkSprings e = chunkSprings.getAcquire(slot);
        if (e != null && e.cx == cx0 && e.cz == cz0) return e.list;
        java.util.List<double[]> list = java.util.List.copyOf(springsIn(cx0 - 24, cz0 - 24, cx0 + 39, cz0 + 39));
        chunkSprings.setRelease(slot, new ChunkSprings(cx0, cz0, list));
        return list;
    }
    private record ChunkSprings(int cx, int cz, java.util.List<double[]> list) { }
    private final java.util.concurrent.atomic.AtomicReferenceArray<ChunkSprings> chunkSprings = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << 10);
    /** Karst springs whose pools lie within the box: {centre x, centre z, radius, water level, direction x, z} each. */
    public java.util.List<double[]> springsIn(int x0, int z0, int x1, int z1) {
        if (dryOnly) return java.util.List.of();
        java.util.List<double[]> out = new java.util.ArrayList<>();
        forEachReach(x0 - 8, z0 - 8, x1 + 8, z1 + 8, (r, model) -> {
            double[] sp = r.resurgence(model);
            if (sp != null && sp[0] + sp[2] >= x0 && sp[0] - sp[2] <= x1 && sp[1] + sp[2] >= z0 && sp[1] - sp[2] <= z1) out.add(sp);
        });
        return out;
    }
    /** The delta whose plain holds (x, z) - inside the box of its distributaries - or null (the dressing of the delta plain:
     * mud, clay and reeds; user request 08.12). */
    public HydroMouth deltaAt(int x, int z) {
        for (HydroMouth m : tile(x, z).mouths) if (m.delta && m.inBox(x, z)) return m;
        return null;
    }
    /** Whether (x, z) lies in the water of an oxbow lake (the dressing: lily pads and reeds). */
    public boolean oxbowAt(int x, int z) {
        Tile t = tile(x, z);
        for (HydroReach r : t.reaches) {
            if (!r.inBox(x, z)) continue;
            double[] ox = r.oxbow(t.model);
            if (ox != null && HydroReach.oxbowEdge(ox, x + 0.5, z + 0.5, null) < 0) return true;
        }
        return false;
    }
    /** Whether any salt flat (playa) lies within 6 blocks of chunk (x0, z0) - fast chunk gate for capillary-rim dressing. */
    public boolean playaNearChunk(int x0, int z0) {
        for (HydroModel.Group g : tile(x0 + 8, z0 + 8).pans)
            if (g.playa != null && g.playa.intersects(x0 - 6, z0 - 6, x0 + 21, z0 + 21)) return true;
        return false;
    }
    /** Exact distance (blocks) from (x, z) to the nearest salt flat playa mask, or +inf if none lies near this tile. */
    public double playaDistance(int x, int z) {
        double best = Double.POSITIVE_INFINITY;
        for (HydroModel.Group g : tile(x, z).pans) {
            HydroLakes.Mask p = g.playa;
            if (p != null) {
                double d = p.distance(x, z);
                if (d < best) best = d;
            }
        }
        return best;
    }

    /** Flood level of the salt flat (playa) containing (x, z), or NO_WATER if none covers this point. */
    public int playaAt(int x, int z) {
        if (dryOnly) return HydroModel.NO_WATER;
        int qx = x >> 7, qz = z >> 7;
        Epoch e = current;
        Tile ready = e.readyTile(qx, qz, true);
        if (ready != null && current == e) {
            for (HydroModel.Group g : ready.pans) {
                HydroLakes.Mask p = g.playa;
                if (p != null && p.contains(x, z)) return p.level;
            }
            return HydroModel.NO_WATER;
        }
        // Cold tile: avoid building a full query tile (reaches, rivers, mouths, lakes) for distant structure/road probes.
        int bx0 = qx * QUERY, bz0 = qz * QUERY, bx1 = bx0 + QUERY - 1, bz1 = bz0 + QUERY - 1;
        int i0 = Math.floorDiv(bx0, HydroModel.SPACING) - MARGIN / 2;
        int i1 = Math.floorDiv(bx1, HydroModel.SPACING) + MARGIN / 2;
        int j0 = Math.floorDiv(bz0, HydroModel.SPACING) - MARGIN / 2;
        int j1 = Math.floorDiv(bz1, HydroModel.SPACING) + MARGIN / 2;
        return e.model.playaAtCold(x, z, i0, j0, i1, j1);
    }
    /** Non-karst wet headwater spring points within 8 blocks of chunk (x0, z0):
     * {x, z, water level, uphill dir x, uphill dir z, slope}. Own tile only. */
    public java.util.List<double[]> headwatersNearChunk(int x0, int z0) {
        Tile t = tile(x0 + 8, z0 + 8);
        java.util.List<double[]> out = null;
        for (HydroReach r : t.reaches) {
            if (!r.wet || r.headRun <= 0) continue;
            double[] hw = r.headwater(t.model);
            if (hw == null) continue;
            if (hw[0] + 6 >= x0 && hw[0] - 6 <= x0 + 15 && hw[1] + 6 >= z0 && hw[1] - 6 <= z0 + 15) {
                if (out == null) out = new ArrayList<>(2);
                out.add(hw);
            }
        }
        return out == null ? java.util.List.of() : out;
    }
    /** Waterfall plunge pools whose mist margin touches chunk (x0, z0):
     * {centre x, centre z, radius, pool water level, lip water level}. Own tile only. */
    public java.util.List<double[]> plungePoolsNearChunk(int x0, int z0) {
        Tile t = tile(x0 + 8, z0 + 8);
        java.util.List<double[]> out = null;
        for (HydroReach r : t.reaches) {
            if (!r.wet) continue;
            if (out == null) out = new ArrayList<>(2);
            r.addPlungePools(t.model, x0, z0, x0 + 15, z0 + 15, out);
        }
        return out == null || out.isEmpty() ? java.util.List.of() : out;
    }

    /** Whether an oxbow lake may reach the chunk at (x0, z0): the reaches of its own query tile only (a loop lies within the
     * influence of its reach) - no tile is built for it on the decoration step (audit K19). */
    public boolean oxbowNearChunk(int x0, int z0) {
        Tile t = tile(x0 + 8, z0 + 8);
        for (HydroReach r : t.reaches) {
            double[] ox = r.oxbow(t.model);
            if (ox == null) continue;
            double e = ox[2] * 1.3 + ox[3] + 4;
            if (ox[0] + e >= x0 && ox[0] - e <= x0 + 15 && ox[1] + e >= z0 && ox[1] - e <= z0 + 15) return true;
        }
        return false;
    }
    /** Oxbow lakes {centre x, z, radius, half width, level, ...} of the reaches meeting a block box (audits). */
    public java.util.List<double[]> oxbowsIn(int x0, int z0, int x1, int z1) {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        forEachReach(x0, z0, x1, z1, (r, model) -> {
            double[] ox = r.oxbow(model);
            if (ox != null && ox[0] >= x0 && ox[0] <= x1 && ox[1] >= z0 && ox[1] <= z1) out.add(ox);
        });
        return out;
    }
    /** Reaches whose influence box meets a block box (debug and audits). */
    public java.util.List<HydroReach> reachesIn(int x0, int z0, int x1, int z1) {
        ArrayList<HydroReach> out = new ArrayList<>();
        forEachReach(x0, z0, x1, z1, (r, model) -> out.add(r));
        return out;
    }

    /** A scan may cross a renewal. Resolve each reach with the model of its tile, in first-visit order. */
    private void forEachReach(int x0, int z0, int x1, int z1, java.util.function.BiConsumer<HydroReach, HydroModel> visit) {
        var seen = new java.util.HashSet<HydroReach>();
        for (int qz = Math.floorDiv(z0, QUERY); qz <= Math.floorDiv(z1, QUERY); qz++)
            for (int qx = Math.floorDiv(x0, QUERY); qx <= Math.floorDiv(x1, QUERY); qx++) {
                Tile t = tile(qx * QUERY, qz * QUERY);
                for (HydroReach r : t.reaches) if (seen.add(r)) visit.accept(r, t.model);
            }
    }

    /** Per-thread work arrays of evaluate (not reentrant: evaluating a column never asks the field again). */
    private static final class Scratch {
        final double[] tmp = new double[64 * 6], pr = new double[3], ev = new double[5];
        final HydroReach[] found = new HydroReach[64];
    }

    /** Per-thread memo of evaluated columns (results are immutable; several terrain consumers and the aquifer
     * ask for the same columns within a chunk). */
    private static final int MEMO = 1 << 12;
    private static final class Memo {
        final long[] key = new long[MEMO];
        final Column[] value = new Column[MEMO];
        Memo() { java.util.Arrays.fill(key, Long.MIN_VALUE); for (int i = 0; i < MEMO; i++) value[i] = new Column(); }
        void clear() { java.util.Arrays.fill(key, Long.MIN_VALUE); }
    }
    /** Everything a thread keeps for column evaluation, shared as one static ThreadLocal tagged with ownerId (bounded to
     * ~850 KB per thread across all worlds instead of leaking ~25 MB per closed world on long-lived worker pools). */
    private static final class Local {
        long ownerId;
        final Memo memo = new Memo(), raw = new Memo();
        final Column neighbour = new Column(), result = new Column();
        final Scratch scratch = new Scratch();
        final DrySlope slope = new DrySlope();
    }
    // Long-lived worker threads retain only a small slot after shutdown. Never
    // mutate a scratch buffer while a worker may still be evaluating a column.
    private static final class Slot { volatile Local value; }
    private static final java.util.Set<Slot> SLOTS =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final ThreadLocal<Slot> LOCAL = ThreadLocal.withInitial(() -> {
        Slot slot = new Slot();
        synchronized (SLOTS) { SLOTS.add(slot); }
        return slot;
    });

    public static void clearOnStop() {
        synchronized (SLOTS) {
            for (Slot slot : SLOTS) slot.value = null;
        }
        HydroLakes.clearOnStop();
    }

    private Local local() {
        Slot slot = LOCAL.get();
        Local l = slot.value;
        if (l == null) slot.value = l = new Local();
        if (l.ownerId != id) {
            l.memo.clear();
            l.raw.clear();
            l.slope.clear();
            l.ownerId = id;
        }
        return l;
    }
    private static final int[] NX = {1, -1, 0, 0}, NZ = {0, 0, 1, -1};
    /** Natural bank over river and lake water: blocks above the natural ground, plus per block of local slope. */
    static final double LEVEE = 1.25, LEVEE_SLOPE = 2.0, LEVEE_MAX = 4.0;
    /** Upper bound on any positive change to natural terrain, including alluvium along a backed-up river. */
    public static final int MAX_BANK_RISE = 5;
    private static final double SHOULDER = 1.5, BANK_FALL = 0.4;

    /** A stream crossing a shallow breached depression can be held several blocks above its banks by the next
     * lake (6393229714630212995, -2910 29767: water 98, forest floor 94). A one-column wall here would leave
     * the stream on a pedestal. Build a low alluvial ridge with a shelf at the waterline, grading back out into
     * the floodplain. The height cap tapers too, so even very low terrain has no step at the outer limit. */
    static double backwaterBank(double base, int level, double edgeDistance) {
        double fall = BANK_FALL * Math.max(0, edgeDistance - SHOULDER);
        return Math.min(level + 0.4, base + MAX_BANK_RISE) - fall;
    }
    /** Depth below the sea surface over which a river's channel fades out on the sea floor. */
    static final double MOUTH_FADE = 4;
    /** Bank above the water in a riffle zone: just over a block, so the bank's top block is one above the water. */
    static final double RIFFLE_BANK = 1.01;

    /** Strict upper bound on {@code terrain(sx, sz)} over every 4-block grid corner in
     * {@code [(minX & ~3) .. (maxX & ~3)] x [(minZ & ~3) .. (maxZ & ~3)]} for columns at or above sea level
     * (used by sky-air bounds and lazy {@code iterateNoiseColumn} to prove {@code NoiseBasedAquifer} returns AIR).
     * Never builds any new query tile. */
    public double maxTerrainBoundBox(int minX, int minZ, int maxX, int maxZ) {
        Epoch e = current;
        BaseTerrain bt = e.model.terrain;
        int gx0 = minX & ~3, gx1 = maxX & ~3;
        int gz0 = minZ & ~3, gz1 = maxZ & ~3;
        double maxBase = Double.NEGATIVE_INFINITY;
        for (int gz = gz0; gz <= gz1; gz += BaseTerrain.CELL) {
            for (int gx = gx0; gx <= gx1; gx += BaseTerrain.CELL) {
                double h = bt.corner(gx, gz);
                if (h > maxBase) maxBase = h;
            }
        }
        if (dryOnly) return maxBase;
        // Peat islands can emerge on the shallow shelf even outside a reach's influence.
        double plainBound = marsh != null && maxBase > WetlandRelief.LOW
                ? Math.max(maxBase, Math.min(WetlandRelief.CREST,maxBase+4)) : maxBase;
        // Only a levee beside a wet reach/lake/outlet/mouth can raise terrain above base. A reach's influence
        // box includes the entire backwater shoulder (at most 14 blocks from its edge).
        // If every query tile overlapping [gx0-1..gx1+1] x [gz0-1..gz1+1] is already built and has no wet feature box
        // intersecting it, the wetland bound suffices without an additional levee margin.
        int bx0 = gx0 - 1, bx1 = gx1 + 1, bz0 = gz0 - 1, bz1 = gz1 + 1;
        int qx0 = bx0 >> 7, qx1 = bx1 >> 7, qz0 = bz0 >> 7, qz1 = bz1 >> 7;
        for (int qz = qz0; qz <= qz1; qz++) for (int qx = qx0; qx <= qx1; qx++) {
            Tile t = e.readyTile(qx, qz, false);
            if (t == null) return maxBase + MAX_BANK_RISE;
            for (HydroReach r : t.reaches) if (r.wet && r.maxX >= bx0 && r.minX <= bx1 && r.maxZ >= bz0 && r.minZ <= bz1) return maxBase + MAX_BANK_RISE;
            for (HydroModel.Group g : t.lakes) if (g.mask != null && g.mask.intersects(bx0, bz0, bx1, bz1)) return maxBase + MAX_BANK_RISE;
            for (HydroOutlet o : t.outlets) if (o.intersects(bx0, bz0, bx1, bz1)) return maxBase + MAX_BANK_RISE;
            for (HydroMouth m : t.mouths) if (m.intersects(bx0, bz0, bx1, bz1)) return maxBase + MAX_BANK_RISE;
        }
        return plainBound;
    }

    /** Strict upper bound on {@code terrain(sx & ~3, sz & ~3)} over {@code [x - 8, x + 8] x [z - 8, z + 8]}. */
    public double maxTerrainBound8(int x, int z) {
        return maxTerrainBoundBox(x - 8, z - 8, x + 8, z + 8);
    }

    /** column(x, z).terrain and column(x, z).dryBanks() read from this thread's memo: one thread-local lookup and no
     * copy of the column (the density samplers read one value per point and paid two lookups and a copy: about 1% of
     * the samples of a chunk, bench 29.11). The same values. */
    public double terrainAt(int x, int z) {
        return dryOnly ? current.model.terrain.at(x, z) : memoized(x, z).terrain;
    }
    public double dryBanksAt(int x, int z) {
        return dryOnly ? 1.0 : memoized(x, z).dryBanks();
    }
    /** The memo entry of a column, evaluated into the memo first if needed; read before this thread asks again. */
    private Column memoized(int x, int z) {
        long k = ((long) x << 32) ^ (z & 0xffffffffL);
        int slot = (int) ((k * 0x9E3779B97F4A7C15L) >>> 52) & (MEMO - 1);
        Local l = local();
        Memo m = l.memo;
        if (m.key[slot] != k) column(x, z, l.result, l, k, slot);
        return m.value[slot];
    }

    /** Evaluate one column (final: carved ground, water, and the containment rule). */
    public void column(int x, int z, Column out) {
        if (dryOnly) {
            HydroModel model = current.model;
            double h0 = model.terrain.at(x, z);
            out.springMargin = out.cascade = false; out.base = h0;
            out.terrain = h0;
            out.water = HydroModel.NO_WATER;
            out.kind = NONE;
            out.channelDistance = Double.POSITIVE_INFINITY;
            out.wetDistance = Double.POSITIVE_INFINITY;
            out.width = 0;
            out.hold = HydroModel.NO_WATER;
            out.nearWater = HydroModel.NO_WATER;
            out.seaFree = model.inputs.seaFree(x, z);
            out.playa = HydroModel.NO_WATER;
            return;
        }
        long k = ((long) x << 32) ^ (z & 0xffffffffL);
        int slot = (int) ((k * 0x9E3779B97F4A7C15L) >>> 52) & (MEMO - 1);
        Local l = local();
        Memo m = l.memo;
        if (m.key[slot] == k) { copy(m.value[slot], out); return; }
        column(x, z, out, l, k, slot);
    }
    /** The column on a memo miss: evaluated into out and stored in the memo slot. */
    private void column(int x, int z, Column out, Local l, long k, int slot) {
        Memo m = l.memo;
        raw(x, z, out, l);
        // A one-cell-deep riffle descending one level would touch the next
        // water volume only along an edge. Cut one cell into its upstream
        // bed. Never raise the tailwater or add a source over a dry bank.
        if (out.kind == RIVER && out.wet() && out.terrain > out.water - 1
                && out.effectiveWater() == out.water && !out.seaFree) {
            Column neighbour = l.neighbour;
            for (int d = 0; d < 4; d++) {
                raw(x + NX[d], z + NZ[d], neighbour, l);
                if (neighbour.wetIncludingSea() && neighbour.effectiveWater() == out.water - 1) {
                    out.terrain = out.water - 1;
                    break;
                }
            }
        }
        // On a steep falling run inside a rift/sink, do not leave a 1x1 closed floor pit surrounded on all
        // four faces by higher rock: vanilla water pours into the dead-end pocket and starves the lower cascade.
        if (out.fallingRun() && out.seaFree) {
            Column neighbour = l.neighbour;
            double minFloor = Double.POSITIVE_INFINITY;
            for (int d = 0; d < 4; d++) {
                raw(x + NX[d], z + NZ[d], neighbour, l);
                minFloor = Math.min(minFloor, neighbour.terrain);
            }
            if (minFloor > out.terrain + 0.5 && Math.ceil(minFloor) > Math.ceil(out.terrain)) {
                out.terrain = Math.min(out.water, minFloor);
            }
        }
        if (!out.wetIncludingSea()) {
            // Containment after the broad backwater shoulders (evaluate): undo carving at a dry water's edge.
            // Beside river and lake water (not the sea: the coast stays native) a natural bank rises above the water:
            // a levee of at most LEVEE blocks over the natural ground on flat land, more on a steep slope where the
            // bank is a rock step anyway (audit 23.11: a stream level 91 beside forest ground 90.26 spilled 193
            // blocks over the bank, seed 120327 X147 Z-1597). One column wide - never a plate.
            Column n = l.neighbour;
            int high = HydroModel.NO_WATER;
            double slope = 0, bank = Double.NEGATIVE_INFINITY;
            boolean seep = false, channel = false;
            int riffleFaces = 0;
            double fixedBank = Double.NEGATIVE_INFINITY;
            double supported = Double.NEGATIVE_INFINITY, second = supported, adjacentCut = 0;
            for (int d = 0; d < 4; d++) {
                raw(x + NX[d], z + NZ[d], n, l);
                slope = Math.max(slope, Math.abs(n.base - out.base));
                second = Math.max(second, Math.min(supported, n.terrain));
                supported = Math.max(supported, n.terrain);
                adjacentCut = Math.max(adjacentCut, n.base - n.terrain);
                if (n.wetIncludingSea()) high = Math.max(high, n.effectiveWater());
                if (n.wet()) {
                    if (n.springMargin && n.hold == n.water) seep = true;
                    else channel = true;
                }
                // Bank top over river and lake water: level with the water (a shelf), but a block above it in a riffle
                // zone - the flowing water of a step spreads one block above the lower water for up to 8 blocks and
                // ran over shelf-level banks and down the slope beyond (audit 24.11 V-2: seed 42 X250 Z-1560, 358
                // blocks of water left the channels in 15 s; 274 from a step 161 -> 160 over a channel edge at 160).
                // Below a cascade of steps of two blocks and more the spread of the step above lands two blocks over the
                // water: the bank there stands two blocks above it.
                // A cascade does not need a retaining wall up to the elevation
                // of a lip several blocks upstream. Protect the local stage.
                if (n.wet()) {
                    double rim = n.dryBankHeight();
                    bank = Math.max(bank, rim);
                    if (n.kind == RIVER && !n.springMargin && !n.seaFree && !n.cascade
                            && n.width > 0 && n.width <= HydroReach.POOL_FULL_WIDTH && n.hold >= n.water + 2)
                        riffleFaces |= 1 << d;
                    else fixedBank = Math.max(fixedBank, rim);
                }
            }
            // A shallow spring margins into the native slope. Keep both
            // containment passes on riffles and mixed shores.
            // Where a deep valley meets the lateral reach boundary, a single
            // untouched lattice sample can stand above all four eroded faces.
            // A continuous crest or a rock pillar outside the cut is retained.
            if (high == HydroModel.NO_WATER && adjacentCut > 2 && out.terrain > second + 2) {
                double erosion = HydroClimate.smooth(2, 5, adjacentCut);
                // One adjacent tooth does not anchor a cap. Keep ridges
                // supported on two sides, and taper through the shoulder.
                double cap = Math.min(supported + 2, second + 2.5);
                out.terrain -= Math.max(0, out.terrain - cap) * erosion;
            }
            if (seep && !channel) {
                double margin = high + Math.clamp(0.28 + slope + 0.17 * (out.base - high), .25, 1.0);
                bank = Math.min(bank, margin);
                out.terrain = Math.max(out.terrain, Math.min(out.base, margin));
            } else if (high != HydroModel.NO_WATER) out.terrain = Math.max(out.terrain, Math.min(out.base, high + 1.0));
            if (bank > Double.NEGATIVE_INFINITY)
                out.terrain = Math.max(out.terrain, Math.min(bank, out.base + Math.min(LEVEE_MAX, LEVEE + LEVEE_SLOPE * slope)));
            // The upstream hold spans eight blocks, sometimes across several lower
            // steps. At a narrow confluence this can leave a free-standing two-block
            // rib even after the flow has dropped. Keep cliffs and other shores intact.
            if (riffleFaces != 0 && out.kind == NONE && !out.seaFree && out.water == HydroModel.NO_WATER
                    && high > HydroModel.SEA_WATER + 8 && bank > high + 2
                    && out.terrain > high + 2 && out.terrain <= high + 3)
                out.terrain = riffleShoulder(x, z, out, high, riffleFaces, fixedBank, l);
            // Dress only final, unoccupied dry land. The drainage model, all
            // neighbours used for containment and the water table stay unmodified.
            if (high == HydroModel.NO_WATER) l.slope.apply(current.model.terrain, x, z, out);
        }
        copy(out, m.value[slot]);
        m.key[slot] = k;
    }
    /** Read only the original cross sections, including across chunk boundaries.
     * The two steps around each wet face include diagonal arrivals at a bend.
     * A waterfall, pool or second high channel wins over any bank erosion. */
    private double riffleShoulder(int x, int z, Column out, int high, int faces, double fixed, Local l) {
        int arriving = high;
        double back = Double.NEGATIVE_INFINITY;
        Column n = l.neighbour;
        for (int d = 0; d < 4; d++) {
            if ((faces & (1 << d)) == 0) continue;
            raw(x - NX[d], z - NZ[d], n, l);
            back = Math.max(back, n.terrain);
            int wx = x + NX[d], wz = z + NZ[d];
            for (int dz = -2; dz <= 2; dz++) {
                int span = 2 - Math.abs(dz);
                for (int dx = -span; dx <= span; dx++) {
                    raw(wx + dx, wz + dz, n, l);
                    if (!n.wetIncludingSea()) continue;
                    if (n.kind != RIVER || n.cascade || n.seaFree || n.water >= high + 2) return out.terrain;
                    arriving = Math.max(arriving, n.water);
                }
            }
        }
        return Math.max(Math.min(fixed, out.terrain), riffleBank(out.terrain, out.base, back, high, arriving));
    }

    static double riffleBank(double rim, double base, double back, int stage, int arriving) {
        // Blend towards the native hillside. Limit the step behind the lip so
        // the cut does not simply move the wall one column inland. Only a low
        // divide beside locally level water can descend to a waterline shelf.
        double shoulder = Math.max((base + stage + .5) * .5, back - 1.25);
        double floor = back > stage + 1 ? stage + RIFFLE_BANK : stage + 1.;
        return Math.min(rim, Math.max(shoulder, Math.max(floor, arriving + .5)));
    }

    /** Column before the containment rule (memoized separately). */
    private void raw(int x, int z, Column out, Local l) {
        long k = ((long) x << 32) ^ (z & 0xffffffffL);
        int slot = (int) ((k * 0x9E3779B97F4A7C15L) >>> 52) & (MEMO - 1);
        Memo m = l.raw;
        if (m.key[slot] == k) { copy(m.value[slot], out); return; }
        evaluate(x, z, out, l.scratch);
        copy(out, m.value[slot]);
        m.key[slot] = k;
    }
    private static void copy(Column a, Column b) {
        b.springMargin = a.springMargin; b.cascade = a.cascade;
        b.base = a.base; b.terrain = a.terrain; b.water = a.water; b.kind = a.kind; b.channelDistance = a.channelDistance; b.wetDistance = a.wetDistance; b.width = a.width;
        b.hold = a.hold; b.nearWater = a.nearWater; b.seaFree = a.seaFree; b.playa = a.playa;
    }

    private void evaluate(int x, int z, Column out, Scratch scratch) {
        Tile t = tile(x, z);
        HydroModel model = t.model;
        double h0 = model.terrain.at(x, z);
        out.springMargin = out.cascade = false; out.base = h0; out.terrain = h0; out.water = HydroModel.NO_WATER; out.kind = NONE; out.channelDistance = Double.POSITIVE_INFINITY;
        out.wetDistance = Double.POSITIVE_INFINITY; out.width = 0; out.nearWater = HydroModel.NO_WATER; out.playa = HydroModel.NO_WATER;
        out.seaFree = model.inputs.seaFree(x, z);
        double[] tmp = scratch.tmp, pr = scratch.pr, ev = scratch.ev;
        int count = 0;
        HydroReach[] found = scratch.found;
        // A column outside the sinks of the landforms (rifts, lava craters) sees each reach only up to the sink's edge.
        boolean sunk = model.inputs.sink(x, z);
        for (HydroReach r : t.reaches) {
            if (!r.inBox(x, z)) continue;
            r.project(x, z, pr);
            if (pr[0] > r.influence) continue;
            if (!sunk) {
                // Outside: not the sink's own drainage, and the reaches running into it only up to its edge.
                if (r.fromSink(model)) continue;
                double sa = r.sinkArc(model);
                if (pr[1] >= sa) {
                    if (sa <= 0) continue;
                    double[] q = r.pointAt(sa);
                    pr[0] = Math.hypot(x - q[0], z - q[1]); pr[1] = sa; pr[2] = Math.min(pr[2], sa);
                    if (pr[0] > r.influence) continue;
                } else if (pr[2] > sa) pr[2] = sa;
            } else if (!r.fromSink(model)) continue; // inside: only the sink's own reaches (the others end at its wall)
            int slot = count;
            if (count == found.length) {
                // Full (dense confluences): keep the nearest candidates, never drop a near reach for a far one.
                slot = 0;
                for (int q = 1; q < count; q++) if (tmp[q * 2] > tmp[slot * 2]) slot = q;
                if (tmp[slot * 2] <= pr[0]) continue;
            } else count++;
            found[slot] = r; tmp[slot * 2] = pr[0]; tmp[slot * 2 + 1] = pr[1]; tmp[SIDE + slot] = pr[2];
        }
        // nearest first
        for (int a = 1; a < count; a++) for (int b = a; b > 0 && tmp[b * 2] < tmp[(b - 1) * 2]; b--) {
            HydroReach r = found[b]; found[b] = found[b - 1]; found[b - 1] = r;
            double d = tmp[b * 2], s = tmp[b * 2 + 1], sa = tmp[SIDE + b];
            tmp[b * 2] = tmp[(b - 1) * 2]; tmp[b * 2 + 1] = tmp[(b - 1) * 2 + 1]; tmp[SIDE + b] = tmp[SIDE + b - 1];
            tmp[(b - 1) * 2] = d; tmp[(b - 1) * 2 + 1] = s; tmp[SIDE + b - 1] = sa;
        }
        double carve = Double.POSITIVE_INFINITY, ownerCarve = Double.POSITIVE_INFINITY;
        double alluvium = Double.NEGATIVE_INFINITY;
        int water = HydroModel.NO_WATER, kind = NONE, hold = HydroModel.NO_WATER;
        // A karst tower (HydroInputs.formRise) stands on the ground its valleys cut: they cut the natural ground under it
        // (hn), and the tower rises on that. The valley profile faded toward the column's ground with the tower on it took
        // a cut that grew with the tower's height (a sea tower beside a river mouth lost 15 of its 56 blocks, seed 42
        // X6593 Z5751); without the rise at all, a tower of 27 was cut to a stump of 6 (seed 8675309 X-5510 Z3558).
        double form = count > 0 || t.outlets.length > 0 || t.mouths.length > 0 ? model.inputs.formRise(x, z) : 0, hn = h0 - form;
        // Owner of the column: the channel whose water (or dry bed) it shows. A wet channel always wins over a dry
        // one crossing it (a dry wash cannot remove a river's water); among equals the deeper bed wins.
        boolean owned = false, ownerWet = false;
        double tidalClearance = Double.POSITIVE_INFINITY;
        double plainClearance = Double.POSITIVE_INFINITY;
        double rockDistance = Double.POSITIVE_INFINITY;
        int ownerRank = -1, ownerReach = -1;
        for (int q = 0; q < count; q++) {
            HydroReach r = found[q];
            double d = tmp[q * 2], arc = tmp[q * 2 + 1];
            r.evaluate(model, x, z, d, arc, tmp[SIDE + q], ev, r.wet && barsAllowed(found, tmp, count, q), h0);
            double ew = edgeWeight(r, d), zr = edgeFade(ev[0], hn, ew);
            tmp[EW + q] = ew;
            if (r.wet) {
                if (form > 0) rockDistance = Math.min(rockDistance, d);
                double wd = Math.max(0, d - r.width(arc) / 2);
                // The tidal plain can also meet a bend or a tributary outside its own stem.
                // Keep the banks that contain that channel and the runout of its last riffle.
                if (t.mouths.length > 0 && ev[4] > HydroModel.SEA_WATER)
                    tidalClearance = Math.min(tidalClearance, wd);
                if (t.mouths.length > 0 && ev[4] > HydroModel.SEA_WATER + 1)
                    plainClearance = Math.min(plainClearance, wd);
                if (wd < out.wetDistance) { out.wetDistance = wd; out.nearWater = r.waterLevel(model, arc); }
                // Only a lake-held reach with a low bank. Never prop up sea mouths, rift falls or ordinary steps.
                if (wd <= SHOULDER + MAX_BANK_RISE / BANK_FALL && h0 < ev[4] + 0.4 && !sunk && !out.seaFree) {
                    int level = r.waterLevel(model, arc);
                    if (level > HydroModel.SEA_WATER && level > r.bankCeiling() + 1 + LEVEE
                            && h0 < level + 0.4 && level == model.receivingLevel(r.from))
                        alluvium = Math.max(alluvium, backwaterBank(h0, level, wd));
                }
            }
            // A wide scour pool can still touch a tower even if the stream
            // passes between the rocks. Keep the rock as a bank where its
            // foot stands above the bed. The continuous throat always wins.
            boolean inChannel = ev[2] > 0 && (!r.wet || !towerBank(form, d, zr, ev[1]));
            if (inChannel) out.channelDistance = Math.min(out.channelDistance, d);
            // The carve never stands above the natural ground: far out, a V-valley profile lies hundreds of blocks above
            // it, and the ridge toward a separate valley (combine) rose by that height over 12 blocks - a dry wall of 18
            // blocks between two columns 90 blocks from the river (unit test valleyCarveEndsWithoutWalls).
            tmp[CARVES + q] = Math.min(zr, hn); tmp[FLAGS + q] = inChannel ? 1 : 0;
            // Rank: a wet channel whose water covers this column, then a wet channel (its very edge), then a dry wash.
            int rank = r.wet ? (zr <= ev[1] ? 2 : 1) : 0;
            if (inChannel && (!owned || rank > ownerRank || (rank == ownerRank && zr < ownerCarve))) {
                owned = true; ownerWet = r.wet; ownerRank = rank;
                ownerCarve = zr;
                ownerReach = q;
                water = (int) ev[1];
                hold = r.wet ? (int) ev[4] : HydroModel.NO_WATER;
                out.width = r.width(arc);
                out.cascade = r.wet && sunk && r.fromSink(model) && hold > water + 1;
                kind = r.wet ? (ev[3] > 0 ? POOL : RIVER) : DRY;
                if (!r.wet) water = HydroModel.NO_WATER;
            }
        }
        if (count > 0) {
            // The valleys of the nearest reach and the reaches joined to it carve; a separate river keeps a ridge between
            // the valleys. Within one river strand the choice of the nearest reach blends over SWAP_BLEND blocks
            // (strandCarve). Between the nearest strand and the nearest separate one the blend weighs each by how far
            // it stands from its own influence edge: a separate valley may not carve inside the nearest strand's
            // domain, and that domain ended at the influence radius - a step where the next column no longer saw the
            // reach (unit test valleyCarveEndsWithoutWalls). As the nearest strand fades, the separate valley takes
            // over whatever its distance; at equal distance both weigh the same.
            long own = strand(found, count, 0);
            carve = strandCarve(found, tmp, count, 0, own);
            int m = -1;
            for (int i = 1; i < count && m < 0; i++) if ((own >>> i & 1) == 0) m = i;
            if (m > 0) {
                long other = strand(found, count, m);
                double s0 = groupWeight(found, tmp, count, own), sm = groupWeight(found, tmp, count, other);
                double wm = sm * Math.max(1 - HydroClimate.smooth(0, SWAP_BLEND, tmp[m * 2] - tmp[0]), 1 - s0);
                if (wm > 0 && s0 + wm > 1e-9) carve = (carve * s0 + strandCarve(found, tmp, count, m, other) * wm) / (s0 + wm);
            }
        }
        // Lake inlets and outlets share carving, bank protection and column ownership.
        int nearestEnd = HydroModel.NO_WATER;
        for (HydroOutlet o : t.outlets) {
            if (!o.inBox(x, z)) continue;
            o.evaluate(x, z, ev);
            if (Double.isInfinite(ev[0])) continue;
            // The notch sides end at the outlet's carving reach: fade the cut over the last blocks (no wall there).
            double xb = ev[3] - o.half, zo = ev[0];
            if (zo < hn) zo = hn - (hn - zo) * HydroClimate.smooth(HydroOutlet.INFLUENCE, HydroOutlet.INFLUENCE - OUTLET_FADE, xb);
            carve = Math.min(carve, zo);
            double wd = Math.max(0, ev[3] - o.half);
            if (form > 0) rockDistance = Math.min(rockDistance, ev[3]);
            if (ev[4] > HydroModel.SEA_WATER) tidalClearance = Math.min(tidalClearance, wd);
            if (ev[4] > HydroModel.SEA_WATER + 1) plainClearance = Math.min(plainClearance, wd);
            if (wd < out.wetDistance) {
                out.wetDistance = wd; out.nearWater = (int) ev[4];
                nearestEnd = o.water[o.water.length - 1];
            }
            if (ev[2] > 0 && !towerBank(form, ev[3], zo, ev[1])) {
                out.channelDistance = Math.min(out.channelDistance, ev[3]);
                int rank = ev[0] <= ev[1] ? 2 : 1;
                if (!owned || rank > ownerRank || (rank == ownerRank && ev[0] < ownerCarve)) {
                    owned = true; ownerWet = true; ownerRank = rank;
                    ownerCarve = ev[0]; water = (int) ev[1]; hold = water; out.width = 2 * o.half; kind = RIVER;
                }
            }
        }
        // A wet channel keeps its own bed: the ridge kept between separate valleys (or a dry wash) never raises the
        // ground inside it above the water (audit 22.11 N-02/H03).
        if (owned && ownerWet) carve = Math.min(carve, ownerCarve);
        // If even the narrow throat crosses rock, open a short gorge up
        // from the stream. Preserve the rest of the natural tower profile.
        double rise = form > 0 ? Math.min(form, 5 * Math.max(0, rockDistance - 1)) : 0;
        double terrain = owned && ownerWet ? Math.min(h0, carve)
                : carve >= hn && rise == form ? h0 : Math.min(h0, Math.min(hn, carve) + rise);
        // Inside a sink the valleys of its own reaches cut into the rift wall right at its edge, where the column outside
        // saw none of them: a step of 78 blocks between two dry columns (audit 28.11: seed -869037079925913110 X4822/4823
        // Z1752, ground 147 beside 69; the base wall there falls 11 blocks). The cut grows with the distance from the edge
        // of the walls: the wall keeps its natural top and steepens below it.
        if (sunk && terrain < h0) {
            // A distant, lower reach can cut through both sides of a higher
            // channel before the bank pass. Keep the local cross-section.
            if (owned && ownerWet && ownerCarve < water + .5) {
                terrain = Math.max(terrain, Math.min(h0, Math.min(water, ownerCarve)));
            } else if (!ownerWet && out.nearWater != HydroModel.NO_WATER && out.wetDistance < 18) {
                double keep = 1 - HydroClimate.smooth(2, 18, out.wetDistance);
                double shore = out.nearWater + .45 + Math.min(2., out.wetDistance * .55);
                terrain += keep * Math.max(0., Math.min(h0, shore) - terrain);
            }
            // The analytic edge distance can jump at the end of a strand.
            // A distant valley flank cannot excavate a dry, unrelated ledge
            // merely because that column has entered the sink mask.
            if (!owned && out.wetDistance > 3) {
                double far = HydroClimate.smooth(3, 14, out.wetDistance);
                terrain += far * Math.max(0, h0 - 1.5 - terrain);
            }
            double inside = model.inputs.sinkInside(x, z);
            if (inside < Double.POSITIVE_INFINITY) {
                double limit = h0 - SINK_EDGE_CUT * inside;
                if (owned && ownerWet && kind == RIVER && ownerCarve < water && !out.cascade)
                    limit = riverEdgeFloor(limit, water, out.channelDistance);
                terrain = Math.max(terrain, limit);
            }
        }
        // A river mouth fades out on the sea floor: the last reach runs on to its lattice node in the sea, and its bed
        // cut a straight trench across the shallows (seed 42 X2900 Z2482). The cut shrinks to nothing over the first
        // MOUTH_FADE blocks below the sea surface: a submerged mouth bar instead of a canal.
        // Never apply this fade inside a dry sink/rift (where the gorge floor itself lies below sea level).
        if (owned && ownerWet && !sunk && !out.seaFree && water != HydroModel.NO_WATER && water <= HydroModel.SEA_WATER && h0 < HydroModel.SEA_LEVEL && terrain < h0)
            terrain = h0 - (h0 - terrain) * HydroClimate.smooth(HydroModel.SEA_LEVEL - MOUTH_FADE, HydroModel.SEA_LEVEL, h0);
        // Lake shores drawn into the valleys of their slopes (HydroShore): the lake's water was filled over this cut ground,
        // so every column of the shore is lowered by the same cut - the water stands on it, the dry slopes beside the coves
        // come down to it. HydroShore excludes ordinary rivers from that cut, but deliberately lets it
        // cross final reaches. Skipping those channels left a raised strip through the drowned valley.
        boolean channel = owned && ownerWet;
        if (!channel || !sunk && kind == RIVER && hold == water) for (HydroModel.Group g : t.lakes) {
            HydroShore sh = g.mask.shore;
            if (sh == null || channel && water != g.mask.level) continue;
            double cut = sh.incision(x, z, h0, pr);
            if (cut <= 0) continue;
            double shore = h0 - cut;
            if (!channel && !sunk && !out.seaFree && nearestEnd == g.mask.level)
                shore = inletBank(out, g.mask.level, shore);
            terrain = channel ? inletFloor(g.mask, x, z, out.width, terrain, shore) : Math.min(terrain, shore);
        }
        // Closed pockets below a held channel's water are ponds at that level (HydroReach.pocketLevel).
        if (!owned) for (int q = 0; q < count; q++) {
            int level = found[q].pocketLevel(model, x, z);
            if (level != HydroModel.NO_WATER && terrain <= level) { water = level; hold = level; kind = POOL; out.wetDistance = 0; out.nearWater = level; break; }
        }
        for (HydroModel.Group g : t.lakes) {
            if (g.mask.contains(x, z)) {
                if (water == HydroModel.NO_WATER || g.mask.level >= water) {
                    water = g.mask.level; hold = water; kind = LAKE;
                    if (!owned && !sunk && out.wetDistance > 3)
                        terrain = shallowLakeFloor(g.mask, lakeFloor, x, z, terrain);
                }
                out.wetDistance = 0; out.nearWater = g.mask.level;
                break;
            }
        }
        // Plunge pools under the waterfalls rivers pour into a sink (a rift): a bowl in its floor at the foot of the wall,
        // filled to a block under the lowest floor round it. Merge seamlessly with any gorge-floor river passing under the fall
        // so the waterfall drops vertically into standing water with no dry sloping cliff ledges beneath the lip.
        if (sunk && (water == HydroModel.NO_WATER || kind == RIVER)) {
            int spillLevel = HydroModel.NO_WATER, approachLevel = HydroModel.NO_WATER, jetHold = HydroModel.NO_WATER;
            double spillBed = Double.POSITIVE_INFINITY, spillWidth = 0;
            boolean fallingJet = false;
            for (HydroReach r : t.reaches) {
                if (!r.wet || !r.inBox(x, z) || !r.intoSink(model)) continue;
                HydroReach.Spill spill = r.spill(model);
                if (spill == null) continue;
                r.project(x, z, pr);
                double scour = spill.depth(x, z);
                int brink = r.waterLevel(model, spill.start());
                double fall = spill.impact(brink, h0);
                double half = spill.halfWidth() + fall * 1.25;
                boolean jet = pr[1] >= spill.start() - 1 && pr[0] <= half;
                if (!jet && scour <= 0) continue;
                int level = jet ? spill.level(pr[1]) : spill.stage();
                double bed = h0 - scour;
                if (jet) {
                    // Let water fall down the wall instead of raising it. Do not
                    // excavate a cylindrical socket in an intervening ridge.
                    level = Math.min(level, (int) Math.floor(h0));
                    double f = pr[0] / half;
                    double core = 1 - f * f;
                    double groove = fall * core * core;
                    bed = Math.min(bed, Math.max(h0 - 5 - 3 * groove,
                            Math.min(h0 - 3.5 * groove, level - .15 - core)));
                    // A diagonal step can stand above the centreline. Carry
                    // moving water at the eroded rock face instead of skipping
                    // the cell and leaving the next landing isolated.
                    if (fall > 0 && bed > level && bed <= brink - 2 && bed > spill.stage() + 1)
                        level = (int) Math.ceil(bed);
                }
                if (bed > level) {
                    terrain = Math.min(terrain, bed);
                    continue;
                }
                // On the first step of a spill, the incoming sheet may renew
                // sources a block above the lower pool. Keep the upstream
                // elevation for its dry shoulder, never for the water itself.
                if (jet && pr[1] <= r.sinkArc(model))
                    approachLevel = Math.max(approachLevel, brink);
                // Falling jet cells perched high on a vertical rift cliff above the plunge pool must stay
                // falling/flowing (never static water:0 sources that pour sideways over dry ledges).
                if (jet && level > spill.stage() + 1 && brink > level + 1) {
                    fallingJet = true;
                    jetHold = Math.max(jetHold, brink);
                }
                spillLevel = spillLevel == HydroModel.NO_WATER ? level : Math.min(level, spillLevel);
                spillBed = Math.min(spillBed, bed);
                spillWidth = Math.max(spillWidth, 2 * spill.halfWidth());
            }
            if (spillLevel != HydroModel.NO_WATER) {
                if (water == HydroModel.NO_WATER) {
                    terrain = spillBed;
                    water = spillLevel;
                    if (fallingJet && jetHold > water + 1) {
                        hold = Math.max(water, jetHold);
                        kind = RIVER;
                        out.cascade = true;
                    } else {
                        hold = Math.max(water, approachLevel);
                        kind = POOL;
                    }
                } else {
                    terrain = Math.min(terrain, spillBed);
                }
                out.wetDistance = 0;
                out.nearWater = water;
                out.width = Math.max(out.width, spillWidth);
            }
        }

        if (!owned && water == HydroModel.NO_WATER) {
            double[] bed = scratch.pr;
            for (int q = 0; q < count; q++) {
                double[] ox = found[q].oxbow(model);
                if (ox == null) continue;
                double d = HydroReach.oxbowEdge(ox, x + 0.5, z + 0.5, bed);
                if (d < 0) {
                    terrain = Math.min(terrain, bed[0]);
                    water = (int) ox[4]; hold = water; kind = POOL;
                    out.wetDistance = 0; out.nearWater = water; out.width = 2 * ox[3];
                    break;
                }
                if (d < out.wetDistance) { out.wetDistance = d; out.nearWater = (int) ox[4]; }
            }
        }
        // Deltas and estuaries (HydroMouth): the channels of a delta at the river's level, the widening funnel of an estuary
        // and its gentle banks. Never over a lake or a pool; a river's own channel keeps its water.
        if (t.mouths.length > 0 && !sunk && !out.seaFree && plainClearance > 2
                && (water == HydroModel.NO_WATER || owned && ownerWet && kind == RIVER)) {
            double[] mev = scratch.ev, tmp3 = scratch.pr;
            for (HydroMouth mo : t.mouths) {
                if (!mo.inBox(x, z)) continue;
                mo.evaluate(x + 0.5, z + 0.5, mev, tmp3);
                int mouthWater = (int) mev[4];
                if (owned && ownerWet && water != mouthWater) continue;
                double room = mouthWater == HydroModel.SEA_WATER ? tidalClearance : plainClearance;
                if (room <= 2) continue;
                double cut = mev[3] * HydroClimate.smooth(2, 8, room);
                if (!Double.isNaN(mev[0])) {
                    // Grow the tidal scour out of the existing bed. New shoals start just
                    // below the waterline and deepen as the river opens into the sea.
                    double rim = Math.min(terrain, mouthWater);
                    terrain = rim - Math.max(0, rim - mev[0]) * cut;
                    // On land the channel holds the river's water; out at sea the native sea does.
                    if (h0 >= HydroModel.SEA_LEVEL && !(owned && ownerWet)) {
                        water = mouthWater; hold = water; kind = RIVER; owned = true; ownerWet = true;
                        out.width = Math.max(out.width, 4);
                    }
                    out.wetDistance = 0; out.nearWater = mouthWater;
                } else {
                    // The gentle banks lower the natural ground; a karst tower stands on them (a sea tower beside an
                    // estuary lost 15 of its 56 blocks to the bank slope, seed 42 X6593 Z5751).
                    if (mev[2] + form < terrain && mev[2] >= mo.level + 1)
                        terrain -= (terrain - (mev[2] + form)) * cut;
                    if (mev[1] < out.wetDistance) { out.wetDistance = mev[1]; out.nearWater = mouthWater; }
                }
            }
        }
        // Karst springs (HydroReach.resurgence): the head of a stream in the karst rises from a deep round pool at the
        // stream's own level; the flooded passage at its bottom is cut by the noise fill (HydroAquifer).
        for (int q = 0; q < count; q++) {
            double[] sp = found[q].resurgence(model);
            if (sp == null) continue;
            double d = Math.hypot(x + 0.5 - sp[0], z + 0.5 - sp[1]);
            if (d >= sp[2]) continue;
            double u = d / sp[2], bed = sp[3] - HydroReach.SPRING_RIM - (HydroReach.SPRING_CENTRE - HydroReach.SPRING_RIM) * (1 - u * u);
            terrain = Math.min(terrain, bed);
            // A dry hollow running into the spring pool is under its water: a pool column, not a dry bed with water in it
            // (audit 01.12 M-2).
            if (water == HydroModel.NO_WATER || water < sp[3]) { water = (int) sp[3]; hold = water; kind = owned && ownerWet ? kind : POOL; }
            out.wetDistance = 0; out.nearWater = (int) sp[3];
            break;
        }
        // Ordinary lowland springs. Test the same integer sample positions as reach.project.
        // A dry donor may enter the bowl, but existing lakes, other channels and falls keep their levels.
        if (!sunk && (water == HydroModel.NO_WATER || kind == RIVER)) for (int q = 0; q < count; q++) {
            HydroReach head = found[q];
            if (head.headRun <= 0 || tmp[2 * q] > 14) continue;
            if (water == HydroModel.NO_WATER && tmp[2 * q + 1] < 2) {
                HydroReach.Swale swale = head.approach(model);
                if (swale != null && swale.stage() >= HydroModel.SEA_WATER) {
                    // A dry donor may have a deeper synthetic bed than its
                    // perennial continuation. Regrade that approach within the
                    // original ground, before solving the neighbouring banks.
                    double influence = 1 - HydroClimate.smooth(4, 13, tmp[2 * q]);
                    double sill = swale.stage() + 1.05;
                    terrain += influence * Math.max(0, Math.min(h0, sill) - terrain);
                    terrain = swale.erode(x, z, terrain);
                }
            }
            HydroReach.Seep pool = head.seep(model);
            if (pool == null || water != HydroModel.NO_WATER && water != pool.water()) continue;
            double r2 = pool.radiusSquared(x, z);
            if (r2 > 1) {
                if (water == HydroModel.NO_WATER) {
                    double distance = (Math.sqrt(r2) - 1) * pool.across();
                    // Blend to the regular reach distance before the local search ends.
                    distance = Math.max(distance, tmp[2 * q] * HydroClimate.smooth(9, 14, tmp[2 * q]));
                    if (distance < out.wetDistance) { out.wetDistance = distance; out.nearWater = pool.water(); }
                }
                continue;
            }
            terrain = Math.min(terrain, pool.water() - .22 - .95 * (1 - r2));
            out.springMargin = true;
            if (water == HydroModel.NO_WATER) {
                water = hold = pool.water();
                kind = POOL;
            }
            out.wetDistance = 0; out.nearWater = water;
            break;
        }
        // Exact (chamfer) distance to every nearby lake: no shore shape slips between probes.
        if (out.wetDistance > 0) for (HydroModel.Group g : t.lakes) {
            double dd = g.mask.distance(x, z);
            if (dd < out.wetDistance) { out.wetDistance = dd; out.nearWater = g.mask.level; }
        }
        // Near a rift a river valley carved below the sea level stood as native sea water against the dry band of the
        // rift (seed 248163264 X2880 Z-8365: ground 68 carved to 58.5 twenty blocks from a river, a wall of water over
        // the rift). The rift keeps away from low ground (Landforms.rift), so only the carving gets there: dry ground
        // near a rift stops at the sea level - a shelf level with the river mouth beside it.
        if (water == HydroModel.NO_WATER && terrain < HydroModel.SEA_LEVEL && h0 >= HydroModel.SEA_LEVEL && !out.seaFree
                && model.inputs.riftShore(x, z)) terrain = HydroModel.SEA_LEVEL;
        // So is a river below the sea level there (a reach into the tip of a rift kept the level of the low floor round
        // it, Y54): the native fill raised it to Y62 and it ran over its banks into the rift (77 blocks in 15 s at
        // X2826 Z-8328). Its own level stands.
        if (!out.seaFree && water != HydroModel.NO_WATER && water < HydroModel.SEA_WATER && model.inputs.riftShore(x, z)) out.seaFree = true;
        // Submarine canyons cut the edge of the shelf and the continental slope (SeaCanyons), guyots rise from the abyssal
        // plain (SeaGuyots): the sea floor only (HydroModel.seaFloor). A canyon lowers the column, a guyot raises it: a min
        // over both dropped every guyot from the world while the monuments still read the floor with them and stood on a
        // pedestal over the real floor (audit 01.12 K-1, seed 2882621773566059 X-4782 Z-3424: plateau Y24, field Y-31).
        if (h0 < HydroModel.SEA_LEVEL - SeaCanyons.FADE_NONE && !out.seaFree) {
            double floor = model.seaFloor(x, z, h0);
            terrain = floor > h0 ? floor : Math.min(terrain, floor);
        }
        // Apply only after resolving ownership: water, including adjacent lower channels and pockets, always wins.
        if (water == HydroModel.NO_WATER && h0 >= HydroModel.SEA_LEVEL && alluvium > h0)
            terrain = Math.max(terrain, alluvium);
        // Only the winning stream knows the downstream stage. A neighbouring
        // valley can cut the actual floor lower than its own cross section.
        if (ownerReach >= 0 && kind == RIVER && !sunk && !out.seaFree && !out.springMargin
                && water > HydroModel.SEA_WATER + 8 && hold >= water + 2 && terrain <= water) {
            HydroReach r = found[ownerReach];
            double arc = tmp[ownerReach * 2 + 1];
            if (r.maxWidth() <= HydroReach.POOL_FULL_WIDTH && !r.fromSink(model)
                    && water == r.waterLevel(model, arc)) {
                water = r.sourceLevel(model, arc, water, terrain);
                terrain = Math.min(terrain, water);
            }
        }
        out.terrain = terrain;
        out.water = water;
        out.kind = kind;
        out.hold = hold;
        // At a bend or confluence several reaches may tie at zero distance. The
        // winning wet bed sets the local waterline, even on the first step down.
        if (kind == RIVER && out.wet() && out.wetDistance == 0) out.nearWater = water;
        // The salt flat of a dry basin: its floor up to the flood level, where no river, pool or sea holds water (iter53 R3-4).
        if (water == HydroModel.NO_WATER && (terrain >= HydroModel.SEA_LEVEL || out.seaFree)) for (HydroModel.Group g : t.pans) {
            HydroLakes.Mask p = g.playa;
            if (p != null && p.contains(x, z)) { out.playa = p.level; break; }
        }
        if (marsh != null && !sunk) marsh.apply(x,z,out);
        // Small backshore lifts above sea level stay inside the wetland height bound.
        if (marsh != null && !sunk) banks.backshore(x, z, out);
        if (!sunk && h0 > HydroModel.SEA_LEVEL && h0 < CoastalBanks.TOP) banks.apply(x, z, out);
        if (!sunk && h0 < HydroModel.SEA_LEVEL && h0 > CoastalBanks.SHELF_BOTTOM)
            banks.shallows(x, z, out);
        for (int q = 0; q < count; q++) found[q] = null;
    }


    // Soft depressions inside an already filled shallow basin. Leave the first
    // submerged step and the edge of every excluded channel at their old height.
    static double shallowLakeFloor(HydroLakes.Mask lake, GradientNoise noise, int x, int z, double bed) {
        double depth = lake.level - bed;
        if (lake.count <= 800 || lake.depthMean >= 3.25 || depth <= .75 || depth >= 3.5
                || bed <= HydroModel.SEA_LEVEL) return bed;
        double patch = noise.value(x / 23., z / 23.);
        if (patch <= .02 || !lake.contains(x - 1,z) || !lake.contains(x + 1,z)
                || !lake.contains(x,z - 1) || !lake.contains(x,z + 1)) return bed;
        double weight = HydroClimate.smooth(800, 2800, lake.count)
                * (1 - HydroClimate.smooth(2, 3.25, lake.depthMean))
                * HydroClimate.smooth(.75, 1.35, depth) * (1 - HydroClimate.smooth(2.5, 3.5, depth));
        return Math.max(HydroModel.SEA_LEVEL, bed - .9 * weight * HydroClimate.smooth(.02, .44, patch));
    }

    // At a bend the wall limit can round the only face-connected bed cell up
    // to dry ground. The bank pass then seals it permanently. Allow one voxel
    // of incision only where the wet centreline can intersect this cell
    // (half its diagonal). Keep the original bed and water level as bounds.
    static double riverEdgeFloor(double limit, int water, double distance) {
        if (distance * distance > .5 || limit <= water || limit >= water + 1.) return limit;
        return Math.max(water - .125, limit - 1.);
    }

    static boolean towerBank(double rise, double distance, double bed, double water) {
        return rise > 0 && distance > 1.25 && rise > Math.max(1, water - bed + .5);
    }

    /** Scratch layout of evaluate: distance and arc per candidate at 2q, 2q + 1; carve, in-channel flag, side arc
     * (HydroReach.project) and edge weight at these offsets + q. */
    static final int CARVES = 128, FLAGS = 192, SIDE = 256, EW = 320;
    static final double SWAP_BLEND = 6, OUTLET_FADE = 16;

    /** A descending inlet is traced after the lake cut. An incised dry cove beside it
     * can leave only the single containment column at stream height. Limit that cut
     * on a graded shoulder, retaining the original slope and all submerged ground. */
    static double inletBank(Column c, int lake, double shore) {
        if (c.nearWater <= lake || shore <= lake) return shore;
        double fall = BANK_FALL * Math.max(0, c.wetDistance - SHOULDER);
        return Math.max(shore, Math.min(c.base, c.nearWater + .4) - fall);
    }

    /** Same-level lake mouth. The flood mask intentionally omits river cells, so its edge may lie
     * half a channel away from the thalweg. Follow the submerged valley across that gap, fading out
     * upstream. Only an edge sharing a face with the actual lake can become newly wet. The normal
     * containment pass still protects the dry neighbours of that edge. */
    static double inletFloor(HydroLakes.Mask lake, int x, int z, double width, double bed, double shore) {
        if (shore >= bed || shore > lake.level) return bed;
        double distance = lake.distance(x, z);
        if (distance <= 1) return shore;
        if (bed > lake.level) return bed;
        double full = Math.min(HydroLakes.DIST_CAP - 5, 1 + width * 0.5);
        if (distance <= full) return shore;
        if (distance >= full + 4) return bed;
        return shore + (bed - shore) * HydroClimate.smooth(full, full + 4, distance);
    }

    /** Deepest carving of a sink column per block of its distance from the outer edge of the rift walls. */
    static final double SINK_EDGE_CUT = 4;

    /** A reach's carve faded out toward its influence radius. The reach takes part only within that radius, and its
     * valley profile there can still lie tens of blocks below a hill: the cut ended in a vertical wall exactly at the
     * radius - amphitheatres around reach ends, straight cuts along a reach (audit 24.11 G-1: seed 31337 X-3226 Z2416,
     * 25 blocks between two columns 2 blocks apart). The cut shrinks to nothing over the outer 40% of the carving
     * reach: the valley side steepens into a shoulder that meets the natural slope. */
    static double edgeFade(double zr, double h0, double edgeWeight) {
        return zr >= h0 ? zr : h0 - (h0 - zr) * edgeWeight;
    }
    /** 1 within a reach's carving reach, falling smoothly to 0 over its outer EDGE_FADE share (at the influence
     * radius, where the reach stops being a candidate). */
    static double edgeWeight(HydroReach r, double d) {
        double reach = r.influence - r.maxWidth() / 2 - r.fp, start = r.influence - EDGE_FADE * reach;
        return d <= start ? 1 : HydroClimate.smooth(r.influence, start, d);
    }
    static final double EDGE_FADE = 0.4;
    /** Candidates on the river strand of candidate n (joined through main-stem continuations, HydroReach.sameRiver): one
     * valley. A bit set over the candidate indices (at most 64). */
    private static long strand(HydroReach[] found, int count, int n) {
        long in = 1L << n, frontier = in;
        while (frontier != 0) {
            int j = Long.numberOfTrailingZeros(frontier);
            frontier &= frontier - 1;
            for (int i = 0; i < count; i++)
                if ((in >>> i & 1) == 0 && found[i].sameRiver(found[j])) { in |= 1L << i; frontier |= 1L << i; }
        }
        return in;
    }
    /** Blend every close section of a meandering river. Keeping only the runner-up caused a cliff where
     * the second and third sections exchanged places, even with an unchanged nearest section (seed
     * 725596045044877832, X1049 Z2950, a 17-block step on ground changing by 0.02). */
    static double strandCarve(HydroReach[] found, double[] tmp, int count, int n, long strand) {
        double c = combine(found, tmp, count, n);
        double nearest = 0, extra = 0;
        for (int k = n + 1; k < count; k++) {
            double gap = tmp[k * 2] - tmp[n * 2];
            if (gap >= SWAP_BLEND) break;
            if ((strand >>> k & 1) == 0) continue;
            double w = 0.5 + 0.5 * HydroClimate.smooth(0, SWAP_BLEND, gap);
            double side = combine(found, tmp, count, k);
            if (nearest == 0) {
                // Preserve the two-section calculation, including its rounding.
                nearest = w;
                c = side * (1 - w) + c * w;
            } else {
                // Each additional section has the same weight ratio to the nearest as in its own pair.
                double weight = nearest * (1 - w) / w;
                extra += weight;
                c += side * weight;
            }
        }
        return extra == 0 ? c : c / (1 + extra);
    }
    /** Strongest edge weight among the candidates of a strand. */
    private static double groupWeight(HydroReach[] found, double[] tmp, int count, long strand) {
        double w = 0;
        for (int i = 0; i < count; i++) if ((strand >>> i & 1) != 0) w = Math.max(w, tmp[EW + i]);
        return w;
    }

    /** Carve of the column with candidate n as the nearest reach: the minimum over n, the channels containing the
     * column and the reaches joined to n; then a ridge toward separate reaches about as near as n (full at equal
     * distance, none 12 blocks farther, none at that reach's influence edge). Order-independent among the other
     * reaches. */
    private static double combine(HydroReach[] found, double[] tmp, int count, int n) {
        HydroReach near = found[n];
        double c = tmp[CARVES + n];
        for (int i = 0; i < count; i++) {
            if (i == n) continue;
            if (tmp[FLAGS + i] > 0 || found[i].connected(near)) c = Math.min(c, tmp[CARVES + i]);
        }
        double raise = 0;
        for (int i = 0; i < count; i++) {
            if (i == n || tmp[FLAGS + i] > 0 || found[i].connected(near)) continue;
            double diff = tmp[CARVES + i] - c;
            if (diff <= 0) continue;
            // Scale the inter-valley ridge blend width with elevation difference (iter53 A-5): a fixed 12-block span
            // (6 blocks on the ground) forced a 60-block vertical cliff where a high mountain stream ran near a deep gorge.
            double span = Math.max(12, Math.min(36, diff * 0.6));
            double t = Math.max(0, Math.min(1, (tmp[i * 2] - tmp[n * 2]) / span));
            raise = Math.max(raise, diff * (1 - t) * tmp[EW + i]);
        }
        return c + raise;
    }

    /** Point bars of a reach only where no other channel's water is within BAR_CLEAR blocks of its edge: a tributary's
     * riffles and a sibling's water stand at other levels than the bar. The same river's next and previous reaches
     * share its water profile and do not count. */
    private static boolean barsAllowed(HydroReach[] found, double[] tmp, int count, int q) {
        HydroReach r = found[q];
        for (int o = 0; o < count; o++) {
            if (o == q) continue;
            HydroReach other = found[o];
            if (!other.wet || r.sameRiver(other)) continue;
            if (tmp[o * 2] <= other.maxWidth() / 2 + BAR_CLEAR) return false;
        }
        return true;
    }
    static final double BAR_CLEAR = HydroReach.REF_BACK + 2;

    /** Smooth minimum (polynomial, k = blend width). */
    static double smin(double a, double b, double k) {
        double h = Math.max(k - Math.abs(a - b), 0) / k;
        return Math.min(a, b) - h * h * k * 0.25;
    }
}

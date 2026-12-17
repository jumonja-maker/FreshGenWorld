package dev.freshgenerator.village;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.hydrology.VillageWater;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pools.EmptyPoolElement;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Supplier;

/** Densify an already valid village with the same meeting point, template pools, rotation, native jigsaw
 * connections and 80-block radius. Never allocate an extra start or turn a poor site into a settlement.
 * Bounded retries change only local plot and street preferences. */
public final class VillageExpansion {
    private VillageExpansion() { }

    private record Limits(int depth, int targetHomes, int plots, int streets, int attempt,
                          boolean large, HydroField field, boolean districts) {}
    private static final ThreadLocal<Limits> ACTIVE = new ThreadLocal<>();

    public static StructureStart expand(StructureStart base, int tier, HydroField field, Supplier<StructureStart> generate) {
        if (tier < 1 || tier > 3 || base == null || base.getPieces().isEmpty() || ACTIVE.get() != null) return base;
        var first = base.getPieces().getFirst();
        String centre = path(first);
        if (!centre.contains("/town_centers/") || centre.contains("/zombie/")) return base;
        return chooseLayout(base, () -> fit(base, tier, field, generate, false),
                () -> fit(base, tier, field, generate, true));
    }

    // The original housing-first fit decides whether the settlement qualifies for expansion.
    // District preferences may replace a valid layout, but cannot promote or demote the start.
    // A failed fit returns the very same base object, as required by VillageWaterMixin.
    static <T> T chooseLayout(T base, Supplier<T> capacity, Supplier<T> districts) {
        T fallback = capacity.get();
        if (fallback == base) return base;
        T preferred = districts.get();
        return preferred == base ? fallback : preferred;
    }

    private static StructureStart fit(StructureStart base, int tier, HydroField field,
                                      Supplier<StructureStart> generate, boolean districts) {
        var first = base.getPieces().getFirst();
        String centre = path(first);
        int before = homes(base), people = villagers(base), plots = count(base.getPieces(), "/houses/");
        int streets = count(base.getPieces(), "/streets/");
        boolean metro = tier == 3;
        boolean large = tier >= 2;
        int more = metro ? Math.max(8, (before * 3) / 4)
                : large ? Math.max(5, (before + 1) / 2)
                : Math.max(2, (before + 3) / 4);
        StructureStart best = base;
        int bestScore = -1;
        for (int attempt = 0; attempt < 3; attempt++) {
            // Keep the modest upgrade modest even when vanilla happens to produce a very large layout.
            int addDepth = (metro ? 4 : large ? 3 : 1) + attempt;
            int maxPlots = plots + (metro ? Math.max(15, (plots * 3) / 4) : large ? Math.max(10, plots / 2) : Math.max(4, plots / 4));
            int maxStreets = streets + (metro ? 14 : large ? 9 : 4);
            ACTIVE.set(new Limits(addDepth, before + more, maxPlots, maxStreets, attempt, large, field, districts));
            StructureStart raw;
            try {
                raw = generate.get();
            } finally {
                ACTIVE.remove();
            }
            if (raw == null || raw.getPieces().isEmpty() || !base.getChunkPos().equals(raw.getChunkPos())) continue;
            StructureStart expanded = VillageWater.filter(raw, field);
            if (expanded == null || expanded.getPieces().isEmpty()) continue;
            var anchor = expanded.getPieces().getFirst();
            if (!centre.equals(path(anchor)) || !first.getBoundingBox().equals(anchor.getBoundingBox())) continue;
            if (homes(expanded) < before + (large ? 4 : 1) || villagers(expanded) < people + (large ? 3 : 1)
                    || count(expanded.getPieces(), "/houses/") < plots + (large ? 5 : 1)
                    || count(expanded.getPieces(), "/common/iron_golem") > 1 || !inBounds(expanded)) continue;
            if (!districts) return expanded;
            int score = variety(expanded);
            if (score > bestScore) {
                bestScore = score;
                best = expanded;
            }
            if (score >= (large ? 3 : 2)) break;
        }
        return best;
    }

    // Inspect what actually survived fitting and the water filter. A small settlement
    // can gather around a single prominent home. Large ones benefit from a public
    // building and a separate craft yard too. Poor geometry never forces a building.
    private static int variety(StructureStart start) {
        var centre = start.getPieces().getFirst().getBoundingBox().getCenter();
        int civic = 0, house = 0, craft = 0;
        for (var p : start.getPieces()) {
            String name = path(p);
            if (!name.contains("/houses/")) continue;
            var mid = p.getBoundingBox().getCenter();
            double d = Math.hypot(mid.getX() - centre.getX(), mid.getZ() - centre.getZ());
            switch (VillageDistrict.role(name)) {
                case "temple", "library" -> { if (d <= 35) civic = 1; }
                case "house" -> { if (d <= 35) house = 1; }
                case "smith", "fletcher", "mason", "cartographer", "butcher", "shepherd", "tannery", "fisher" -> craft = 1;
            }
        }
        return civic + house + craft;
    }

    /** VillageTerrainPlan ignores an entire start if a single part exceeds this metadata horizon. */
    private static boolean inBounds(StructureStart start) {
        int x = start.getChunkPos().getMinBlockX(), z = start.getChunkPos().getMinBlockZ();
        for (StructurePiece p : start.getPieces()) {
            BoundingBox b = p.getBoundingBox();
            if (b.minX() < x - 96 || b.maxX() > x + 96 || b.minZ() < z - 96 || b.maxZ() > z + 96) return false;
        }
        return true;
    }

    public static int depth(int vanilla) {
        Limits limits = ACTIVE.get();
        return limits == null ? vanilla : Math.max(vanilla, Math.min(12, vanilla + limits.depth));
    }

    private static String path(StructurePoolElement element) {
        if (element instanceof SinglePoolElement single) {
            try {
                var id = single.getTemplateLocation();
                if (id.getNamespace().equals("minecraft")) return id.getPath();
            } catch (RuntimeException ignored) { /* inline template (Either.orThrow) */ }
        }
        return "";
    }

    static String path(Object piece) {
        return piece instanceof PoolElementStructurePiece p ? path(p.getElement()) : "";
    }

    private static int count(List<?> pieces, String token) {
        int n = 0;
        for (Object p : pieces) if (path(p).contains(token)) n++;
        return n;
    }

    /** These are the vanilla 26.4 inhabited templates with beds and villager jigsaw sockets in all five families. */
    static boolean dwelling(String name) {
        return name.contains("/houses/") && (name.contains("_small_house_")
                || name.contains("_medium_house_") || name.contains("_big_house_"));
    }

    private static int homes(List<?> pieces) {
        int n = 0;
        for (Object p : pieces) if (dwelling(path(p))) n++;
        return n;
    }
    public static int homes(StructureStart start) { return homes(start.getPieces()); }
    public static int villagers(StructureStart start) { return count(start.getPieces(), "/villagers/"); }

    /** Only change the first, non-fallback choice at a village street/plot socket during a proposal.
     * Vanilla checks each candidate for orientation, clearance and fit. Its terminators close unused exits. */
    public static List<StructurePoolElement> prefer(List<StructurePoolElement> options, List<?> pieces,
                                                     BlockPos socket, Direction facing, StructurePoolElement parent) {
        Limits limits = ACTIVE.get();
        if (limits == null) return options;
        boolean housing = false;
        for (var element : options) {
            String name = path(element);
            if (name.contains("/streets/")) {
                if (count(pieces, "/streets/") >= limits.streets) return List.of();
                // One last way round a poor street layout, using the same shuffled native choices.
                return limits.attempt == 2 ? options.reversed() : options;
            }
            if (name.contains("/houses/")) { housing = true; break; }
        }
        if (!housing) return options;
        int occupied = count(pieces, "/houses/");
        if (occupied >= limits.plots) return List.of(EmptyPoolElement.INSTANCE);
        int missing = limits.targetHomes - homes(pieces);
        boolean residential = missing > 0 && (limits.plots - occupied <= missing + 2
                || (limits.attempt == 0 ? occupied % 3 == 1 : occupied % 2 == 0));
        if (!limits.districts) return capacityOrder(options, residential, missing);
        String street = path(parent);
        boolean junction = street.contains("crossroad") || street.contains("split_") || street.contains("town_centers/");
        // Use a point inside the unrotated plot direction. The final bounding box is only
        // known during fitting. The jigsaw solver still owns orientation and all collisions.
        var district = new VillageDistrict(pieces, socket.relative(facing, 4), limits.large, junction, limits.field);
        var rank = new IdentityHashMap<StructurePoolElement, Double>();
        List<StructurePoolElement> order = new ArrayList<>(options.size());
        for (int index = 0; index < options.size(); index++) {
            var e = options.get(index);
            if (e == EmptyPoolElement.INSTANCE) continue;
            String name = path(e);
            boolean home = dwelling(name);
            if (missing < 0 && home) continue;
            // Weighted duplicates retain their native chances to appear early. Never consume
            // another random number, or let a failed fit eliminate the next candidate.
            if (!district.allows(name)) continue;
            double score = district.score(name);
            if (residential && home) score += 100;
            // Deduplicate weighted pool copies once ranked so a failed collision check is not re-tested 4x per copy.
            if (rank.putIfAbsent(e, score - 0.62 * index) == null) order.add(e);
        }
        order.sort(Comparator.comparingDouble((StructurePoolElement e) -> rank.get(e)).reversed());
        // The native empty entry remains the last alternative, never before a house that would fit.
        if (options.contains(EmptyPoolElement.INSTANCE)) order.add(EmptyPoolElement.INSTANCE);
        return order;
    }

    // Preserve the iteration 70 fit, including shuffled weights and the one-home slack at zero,
    // deduplicating repeated element references so failed jigsaw checks are not re-run per weight copy.
    private static List<StructurePoolElement> capacityOrder(List<StructurePoolElement> options,
                                                             boolean residential, int missing) {
        var seen = java.util.Collections.newSetFromMap(new IdentityHashMap<StructurePoolElement, Boolean>());
        List<StructurePoolElement> order = new ArrayList<>(options.size());
        if (residential) {
            for (var e : options) if (dwelling(path(e)) && seen.add(e)) order.add(e);
        }
        for (var e : options) {
            if (e == EmptyPoolElement.INSTANCE || ((residential || missing < 0) && dwelling(path(e)))) continue;
            if (seen.add(e)) order.add(e);
        }
        if (options.contains(EmptyPoolElement.INSTANCE)) order.add(EmptyPoolElement.INSTANCE);
        return order;
    }

    public static String specialty(String name) {
        if (!name.contains("/houses/")) return null;
        if (name.contains("smith") || name.contains("armorer")) return "smith";
        if (name.contains("butcher")) return "butcher";
        if (name.contains("fisher")) return "fisher";
        if (name.contains("shepherd")) return "shepherd";
        if (name.contains("mason")) return "mason";
        if (name.contains("temple")) return "temple";
        if (name.contains("fletcher")) return "fletcher";
        if (name.contains("tannery")) return "tannery";
        if (name.contains("library")) return "library";
        if (name.contains("cartographer")) return "cartographer";
        return null;
    }

    /** A second workshop serves an outer district. Group all three kinds of forge together. */
    static boolean separate(int x1, int z1, int x2, int z2, int cx, int cz) {
        double a = Math.hypot(x1 - cx, z1 - cz), b = Math.hypot(x2 - cx, z2 - cz);
        return Math.min(a, b) <= 35 && Math.max(a, b) >= 40
                && Math.abs(a - b) >= 15 && Math.hypot(x1 - x2, z1 - z2) >= 30;
    }

    /** Reject during fitting so another template may use the socket. Never delete a placed workshop and
     * accidentally leave behind its children, junctions or approaches. */
    public static boolean conflicts(StructurePoolElement element, BoundingBox box, List<?> pieces) {
        Limits limits = ACTIVE.get();
        if (limits == null || pieces.isEmpty()) return false;
        String job = specialty(path(element));
        if (job == null || !(pieces.getFirst() instanceof StructurePiece first)) return false;
        var centre = first.getBoundingBox().getCenter();
        var here = box.getCenter();
        boolean repeated = false;
        for (var other : pieces) {
            if (!(other instanceof StructurePiece piece) || !job.equals(specialty(path(piece)))) continue;
            var there = piece.getBoundingBox().getCenter();
            if (limits.districts && (job.equals("temple") || job.equals("library"))) return true;
            if (repeated || !separate(here.getX(), here.getZ(), there.getX(), there.getZ(),
                    centre.getX(), centre.getZ())) return true;
            repeated = true;
        }
        return false;
    }
}

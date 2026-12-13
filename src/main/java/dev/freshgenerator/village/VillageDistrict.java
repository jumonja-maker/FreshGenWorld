package dev.freshgenerator.village;

import dev.freshgenerator.core.hydro.HydroField;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.StructurePiece;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Score the site of a real street socket, before vanilla tries rotations and collisions.
 * A role can lose its preference without making a socket unusable. */
final class VillageDistrict {
    private final Map<String, Integer> count = new HashMap<>();
    private final Map<String, Double> nearest = new HashMap<>();
    private final double radius;
    private final boolean large, junction, flat, shore;

    VillageDistrict(List<?> pieces, BlockPos site, boolean large, boolean junction, HydroField field) {
        this.large = large;
        this.junction = junction;
        BlockPos square = ((StructurePiece) pieces.getFirst()).getBoundingBox().getCenter();
        radius = distance(square, site);
        for (Object piece : pieces) {
            String name = VillageExpansion.path(piece);
            if (!name.contains("/houses/")) continue;
            String role = role(name);
            double d = distance(((StructurePiece) piece).getBoundingBox().getCenter(), site);
            count.merge(role, 1, Integer::sum);
            nearest.merge(role, d, Math::min);
            nearest.merge(name, d, Math::min);
        }
        var col = new HydroField.Column();
        field.column(site.getX(), site.getZ(), col);
        double lo = col.terrain, hi = lo;
        boolean bank = col.wetDistance <= 24 && Math.abs(col.terrain - col.nearWater) <= 7;
        for (int dx : new int[]{-5, 5}) for (int dz : new int[]{-5, 5}) {
            double y = field.terrainAt(site.getX() + dx, site.getZ() + dz);
            lo = Math.min(lo, y);
            hi = Math.max(hi, y);
        }
        flat = hi - lo <= 3;
        // wetDistance is capped and excludes the open sea. Only count shorelines at a
        // usable elevation. The ordinary water filter still protects the whole footprint.
        if (!bank && lo <= 71) {
            for (int i = 0; i < 8 && !bank; i++) {
                int dx = (int) Math.round(18 * Math.cos(i * Math.PI / 4));
                int dz = (int) Math.round(18 * Math.sin(i * Math.PI / 4));
                field.column(site.getX() + dx, site.getZ() + dz, col);
                bank = col.wetIncludingSea() && Math.abs(hi - col.effectiveWater()) <= 8;
            }
        }
        shore = bank;
    }

    private static double distance(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    static String role(String name) {
        if (VillageExpansion.dwelling(name)) return name.contains("_small_house_") ? "cottage" : "house";
        if (name.contains("_farm_")) return "farm";
        if (name.contains("_animal_pen_") || name.contains("_stable_")) return "pen";
        String job = VillageExpansion.specialty(name);
        return job == null ? "other" : job;
    }

    static double suitability(String role, double radius, boolean large, boolean junction,
                              boolean flat, boolean shore) {
        // Gradual transitions and a tighter core in smaller settlements.
        double outward = Math.clamp((radius - (large ? 17 : 12)) / (large ? 37 : 32), 0, 1);
        double centre = 1 - outward;
        double middle = 1 - Math.abs(2 * outward - 1);
        return switch (role) {
            case "temple", "library" -> 22 * centre - 9 * outward + (large ? 2 : -2) + (junction ? 3 : 0);
            case "house" -> 15 * centre - 4 * outward + (flat ? 2 : -3);
            case "cottage" -> 4 + 5 * middle + (flat ? 0 : 3);
            case "cartographer", "fletcher" -> 7 * centre + 6 * middle + (junction ? 5 : 0);
            case "smith", "mason" -> 14 * middle + 8 * outward - 4 * centre + (junction ? 5 : 0);
            case "farm" -> 18 * outward - 10 * centre + (flat ? 2 : -16);
            case "pen" -> 15 * outward - 7 * centre + (flat ? 1 : -3);
            case "shepherd", "butcher" -> 9 * outward + 5 * middle - 3 * centre;
            case "tannery" -> 8 * outward - 8 * centre;
            case "fisher" -> shore ? 22 : -40;
            default -> 0;
        };
    }

    private boolean near(String role, double distance) {
        return nearest.getOrDefault(role, Double.POSITIVE_INFINITY) < distance;
    }

    // A compact holding can include several fields. Keep the native mix of jobs even
    // when only the smallest pen fits at the last few sockets on a street.
    boolean allows(String name) {
        String role = role(name);
        if (role.equals("fisher")) return shore;
        if (role.equals("farm") || role.equals("pen")) {
            if (count.getOrDefault(role, 0) >= (large ? 3 : 2)) return false;
            return radius >= 16 && count.getOrDefault("farm", 0) + count.getOrDefault("pen", 0) < (large ? 5 : 3);
        }
        return true;
    }

    double score(String name) {
        String job = role(name);
        double value = suitability(job, radius, large, junction, flat, shore);
        int prior = count.getOrDefault(job, 0);
        if (job.equals("temple") || job.equals("library")) {
            if (prior > 0) value -= 35;
            if (near("smith", 17) || near("pen", 17)) value -= 18;
        } else if (job.equals("house") || job.equals("cottage")) {
            if (job.equals("house")) {
                if (prior >= (large ? 4 : 2)) value -= 8;
                if (prior == 0 && radius <= 34) value += 17;
            }
        } else {
            if (prior > 0) value -= 9 * prior;
            if (job.equals("smith") && prior == 0 && radius >= 20 && radius <= 49) value += 6;
            if (job.equals("butcher") || job.equals("shepherd")) {
                if (near("pen", 23) || near("farm", 19)) value += 9;
            }
            if (job.equals("farm") || job.equals("pen")) {
                if (near("shepherd", 23) || near("butcher", 23)) value += 7;
            }
            if (job.equals("smith") || job.equals("pen") || job.equals("tannery")) {
                if (near("temple", 17) || near("library", 17)) value -= 18;
            }
        }
        if (near(name, 22)) value -= 15;
        return value;
    }
}

package dev.freshgenerator.underground;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;

import java.util.List;

/** Organic, asymmetric volcanic collapse at the base of deep ice caves. Each chunk deterministically builds its own
 * slice of the slumped basin, jagged dome, and thermal transition ring. Every lava block stays strictly inside rPool
 * (>= 13.5 blocks from every ice/snow/icicle block), and clearBowl only checks pre-step-7 structure/dungeon blocks so
 * step-7 features (sculk, amethyst, moss) can NEVER guillotine a crater across a chunk border! */
final class IceCraterDecor {
    private IceCraterDecor() { }

    static boolean thermal(List<IceLavaCraters.Crater> craters, int x, int y, int z) {
        for (int i = 0, n = craters.size(); i < n; i++) {
            if (craters.get(i).containsThermal(x, y, z)) return true;
        }
        return false;
    }

    /** A source can feed the halo from the adjoining biome. Include eight blocks of reach on each axis. */
    static boolean springNear(List<IceLavaCraters.Crater> craters, int x, int y, int z) {
        for (var c : craters) {
            if (c.containsThermal(Math.clamp(c.x(), x - 8, x + 8), Math.clamp(c.y(), y - 8, y + 8),
                    Math.clamp(c.z(), z - 8, z + 8))) return true;
        }
        return false;
    }

    private static boolean nearPiece(IceLavaCraters.Crater c, List<BoundingBox> boxes) {
        for (var b : boxes) {
            int dx = Math.max(0, Math.max(b.minX() - c.x(), c.x() - b.maxX()));
            int dz = Math.max(0, Math.max(b.minZ() - c.z(), c.z() - b.maxZ()));
            double r = c.rThermal() + CaveWater.LAKE_CLEAR;
            if (dx * dx + dz * dz <= r * r && b.maxY() >= c.y() - 19 && b.minY() <= c.y() + 17) return true;
        }
        return false;
    }

    static void dress(WorldGenLevel level, int x0, int z0, long seed, List<IceLavaCraters.Crater> craters, List<BoundingBox> boxes) {
        int worldMinY = level.getMinY() + 1, worldMaxY = level.getMinY() + level.getHeight() - 2;
        for (var c : craters) {
            if (nearPiece(c, boxes)) continue;
            double near = Math.hypot(Math.max(0, Math.max(x0 - c.x(), c.x() - x0 - 15)),
                    Math.max(0, Math.max(z0 - c.z(), c.z() - z0 - 15)));
            if (near > c.rThermal()) continue;
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            // Reject ONLY if an unregistered pre-step-7 dungeon/structure overlaps the lava bowl (NEVER step-7 sculk/amethyst).
            if (near <= c.rPool() + 1 && !clearBowl(level, c, p)) continue;
            // Per-crater seeded asymmetry: elongation, orientation, angular phase, and jagged roof profile.
            double rot = 2 * Math.PI * CaveDecor.unit(seed ^ 0x51A7L, c.x(), c.y(), c.z());
            double cosR = Math.cos(rot), sinR = Math.sin(rot);
            double ecc = 0.14 + 0.18 * CaveDecor.unit(seed ^ 0x51A8L, c.x(), c.y(), c.z());
            double phase = 2 * Math.PI * CaveDecor.unit(seed ^ 0x51A9L, c.x(), c.y(), c.z());
            double domePeak = 6.5 + 4.0 * CaveDecor.unit(seed ^ 0x51AAL, c.x(), c.y(), c.z());
            int yLo = Math.max(worldMinY, c.y() - 17), yHi = Math.min(worldMaxY, c.y() + 15);
            for (int z = z0; z < z0 + 16; z++) for (int x = x0; x < x0 + 16; x++) {
                double dx = x - c.x(), dz = z - c.z();
                double r = Math.hypot(dx, dz);
                if (r > c.rThermal()) continue;
                // Anisotropic warped distance: organic volcanic fissure/slump instead of a symmetrical circular jacuzzi.
                double ux = dx * cosR + dz * sinR, uz = -dx * sinR + dz * cosR;
                double ellR = Math.hypot(ux / (1.0 + ecc), uz / (1.0 - ecc * 0.65));
                double theta = Math.atan2(uz, ux);
                double warp = 1.0 + 0.15 * CaveDecor.noise(seed, 121, x, z, 9)
                        + 0.08 * Math.sin(3 * theta + phase) + 0.04 * Math.sin(5 * theta - 2 * phase);
                double wPool = ellR * warp;
                // Strictly bounded inside true Euclidean r < rPool so every lava block is >= 13.5 blocks from ice!
                boolean inPool = r < c.rPool() && wPool < c.rPool() * 0.96;
                double wDeform = r * (0.94 + 0.14 * CaveDecor.noise(seed, 122, x, z, 11));
                double relief = CaveDecor.noise(seed, 123, x, z, 6);
                int bottom = c.y() - 3 - (int) Math.round(2.4 * Math.max(0, 1 - wPool / c.rPool()) + 0.8 * relief);
                double wallFrac = Math.clamp((wDeform - c.rPool() * 0.92) / 6.5, 0, 1);
                // Natural low notched saddles along the collapsed rim so adjacent cave floors step smoothly into view.
                double notch = Math.max(0, Math.cos(theta - phase) - 0.55) * 2.2;
                int lip = c.y() + 1 + (int) Math.round(Math.max(0, 2.8 * wallFrac + 1.1 * relief - notch));
                double frac = Math.min(1.0, wDeform / c.rDeform());
                int roof = c.y() + (int) Math.round(1.5 + Math.pow(Math.max(0, 1 - frac * frac), 0.72) * (domePeak + 2.2 * relief));
                roof = Math.min(roof, c.y() + 13);
                for (int y = yLo; y <= yHi; y++) {
                    double dLava = c.lavaDistance(x, y, z);
                    double haloLimit = Math.max(13.5, 13.5 + 1.8 * CaveDecor.noise(seed, 128, x + 0.5 * y, z - 0.5 * y, 7));
                    if (dLava > haloLimit) continue;
                    var old = level.getBlockState(p.set(x, y, z));
                    var next = old;
                    if (wDeform <= c.rDeform() && y >= bottom && y <= Math.max(lip, roof) && natural(old)) {
                        if (inPool && y > bottom && y <= c.y()) {
                            next = Blocks.LAVA.defaultBlockState();
                        } else if ((inPool && y > c.y()) || (!inPool && y > lip && y <= roof)) {
                            // Carve jagged volcanic collapse cavity; never flatten above roof!
                            double ceilJagged = y < roof - 1 ? 1.0 : CaveDecor.noise(seed, 124, x + 0.5 * y, z - 0.5 * y, 4) + 0.25;
                            next = ceilJagged > 0 ? Blocks.CAVE_AIR.defaultBlockState() : basalt(seed, x, y, z);
                        } else {
                            // Slumped volcanic floor & rim (with occasional magma crust on rim ledges touching lava).
                            boolean rimEdge = !inPool && y == c.y() && r <= c.rPool() + 1.8 && relief > 0.28;
                            next = rimEdge ? Blocks.MAGMA_BLOCK.defaultBlockState() : basalt(seed, x, y, z);
                        }
                    } else if (cold(old) || old.is(Blocks.WATER)) {
                        // Organic 3D rounded thermal dome: guaranteed >= 13.8 blocks from lava with wavy 3D fringe
                        // fading smoothly from volcanic basalt -> fractured tuff/deepslate/calcite -> packed_ice!
                        if (old.is(Blocks.ICICLE) || old.is(Blocks.ICE_CRYSTAL) || old.is(Blocks.SNOW) || old.is(Blocks.POWDER_SNOW)) {
                            next = Blocks.CAVE_AIR.defaultBlockState();
                        } else if (dLava < 8.5 + 1.6 * relief) {
                            next = basalt(seed, x, y, z);
                        } else {
                            double n = CaveDecor.noise(seed, 127, x + y * 0.45, z - y * 0.35, 6);
                            next = (n > 0.12 ? Blocks.CALCITE : n < -0.35 ? Blocks.TUFF : Blocks.DEEPSLATE).defaultBlockState();
                        }
                    } else if (old.hasProperty(BlockStateProperties.WATERLOGGED) && old.getValue(BlockStateProperties.WATERLOGGED)) {
                        next = old.setValue(BlockStateProperties.WATERLOGGED, false);
                    }
                    if (next == old || structureNear(level, x, y, z, p)) continue;
                    level.setBlock(p.set(x, y, z), next, 2);
                }
            }
        }
    }

    /** Checks ONLY pre-step-7 structure/dungeon blocks — NEVER natural step-7 features like sculk or amethyst —
     * so chunk-generation order can never abort half of a crater at a chunk border. */
    private static boolean clearBowl(WorldGenLevel level, IceLavaCraters.Crater c, BlockPos.MutableBlockPos p) {
        int bound = (int) Math.floor(c.rPool() + 1);
        int y0 = Math.max(level.getMinY() + 1, c.y() - 5), y1 = Math.min(level.getMinY() + level.getHeight() - 2, c.y() + 1);
        for (int dz = -bound; dz <= bound; dz++) for (int dx = -bound; dx <= bound; dx++) {
            if (Math.hypot(dx, dz) > c.rPool() + 1) continue;
            for (int y = y0; y <= y1; y++) {
                int x = c.x() + dx, z = c.z() + dz;
                var s = level.getBlockState(p.set(x, y, z));
                if (structureBlock(s) || structureNear(level, x, y, z, p)) return false;
            }
        }
        return true;
    }

    private static boolean structureBlock(BlockState s) {
        if (s.is(Blocks.SCULK_CATALYST) || s.is(Blocks.SCULK_SENSOR) || s.is(Blocks.SCULK_SHRIEKER)
                || s.is(Blocks.CALIBRATED_SCULK_SENSOR)) return false;
        return IceDecor.artificial(s) || s.is(Blocks.TORCH) || s.is(Blocks.WALL_TORCH) || s.is(Blocks.LANTERN)
                || s.is(Blocks.SOUL_LANTERN) || s.is(Blocks.BARREL) || s.is(Blocks.BOOKSHELF);
    }

    private static boolean structureNear(WorldGenLevel level, int x, int y, int z, BlockPos.MutableBlockPos p) {
        for (int[] d : CaveGardenDecor.FACES)
            if (structureBlock(level.getBlockState(p.set(x + d[0], y + d[1], z + d[2])))) return true;
        return false;
    }

    private static boolean cold(BlockState s) {
        return IceDecor.nativeIceFeature(s) || s.is(Blocks.ICE) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)
                || s.is(Blocks.SNOW) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.FROSTED_ICE);
    }

    /** Accepts all natural underground rock, cold, sculk, geode, and cave vegetation blocks (never artificial structures). */
    private static boolean natural(BlockState s) {
        if (structureBlock(s)) return false;
        return s.isAir() || IceDecor.rock(s) || cold(s) || s.is(Blocks.STONE) || s.is(Blocks.DEEPSLATE)
                || s.is(Blocks.TUFF) || s.is(Blocks.BLACKSTONE) || s.is(Blocks.SMOOTH_BASALT) || s.is(Blocks.BASALT)
                || s.is(Blocks.COBBLED_DEEPSLATE) || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.OBSIDIAN)
                || s.is(Blocks.GRAVEL) || s.is(Blocks.CLAY) || s.is(Blocks.DIRT) || s.is(Blocks.MUD)
                || s.is(Blocks.GLOW_LICHEN) || s.is(Blocks.DRIPSTONE_BLOCK) || s.is(Blocks.POINTED_DRIPSTONE)
                || s.is(Blocks.SCULK) || s.is(Blocks.SCULK_VEIN) || s.is(Blocks.SCULK_CATALYST)
                || s.is(Blocks.SCULK_SENSOR) || s.is(Blocks.SCULK_SHRIEKER)
                || s.is(Blocks.AMETHYST_BLOCK) || s.is(Blocks.BUDDING_AMETHYST) || s.is(Blocks.AMETHYST_CLUSTER)
                || s.is(Blocks.LARGE_AMETHYST_BUD) || s.is(Blocks.MEDIUM_AMETHYST_BUD) || s.is(Blocks.SMALL_AMETHYST_BUD)
                || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.CAVE_VINES) || s.is(Blocks.CAVE_VINES_PLANT)
                || s.is(BlockTags.ORES) || s.is(Blocks.WATER) || s.getFluidState().is(Fluids.LAVA);
    }

    private static BlockState basalt(long seed, int x, int y, int z) {
        double n = CaveDecor.noise(seed, 125, x + 0.6 * y, z - 0.4 * y, 5);
        return (n < -0.28 ? Blocks.TUFF : n < -0.06 ? Blocks.COBBLED_DEEPSLATE : n < 0.15 ? Blocks.SMOOTH_BASALT
                : n < 0.35 ? Blocks.BASALT : Blocks.BLACKSTONE).defaultBlockState();
    }
}

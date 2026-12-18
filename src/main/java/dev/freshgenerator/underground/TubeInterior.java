package dev.freshgenerator.underground;

import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.hydro.HydroClimate.Setting;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import static dev.freshgenerator.underground.CaveDecor.noise;
import static dev.freshgenerator.underground.CaveDecor.unit;

/** Deposits from the last flow and plants colonising a fallen roof. The tube model, not a
 * guessed light level during FEATURES, identifies where a shaft actually opens to the sky. */
final class TubeInterior {
    private final WorldGenLevel level;
    private ChunkAccess chunk;
    private final long seed;
    private final int x0, z0;
    private final List<BoundingBox> boxes;
    private final dev.freshgenerator.core.tree.FreshWorldConfig filterCfg;
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
    private static final Direction[] SIDES = {Direction.EAST, Direction.WEST, Direction.NORTH, Direction.SOUTH};

    TubeInterior(WorldGenLevel level, long seed, int x0, int z0, List<BoundingBox> boxes) {
        this(level, seed, x0, z0, boxes, null);
    }

    TubeInterior(WorldGenLevel level, long seed, int x0, int z0, List<BoundingBox> boxes,
                 dev.freshgenerator.core.tree.FreshWorldConfig filterCfg) {
        this.level = level;
        this.seed = seed;
        this.x0 = x0;
        this.z0 = z0;
        this.boxes = boxes;
        this.filterCfg = (filterCfg != null && !filterCfg.disabledDecorByBiome().isEmpty()) ? filterCfg : null;
    }

    private boolean decorAllowed(int x, int y, int z) {
        if (filterCfg == null) return true;
        var holder = chunk != null && inside(x, z) && y >= chunk.getMinY() && y < chunk.getMinY() + chunk.getHeight()
                ? chunk.getBiome(x, y, z)
                : level.getBiome(at.set(x, y, z));
        String bid = holder.unwrapKey().map(k -> k.identifier().toString()).orElse("");
        return filterCfg.isDecorEnabled(bid, dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.CAVE_DECOR);
    }

    private boolean decorAllowedRange(int x, int yLo, int yHi, int z) {
        if (filterCfg == null) return true;
        for (int y = yLo; y <= yHi; y++) {
            if (!decorAllowed(x, y, z)) return false;
        }
        return true;
    }

    private boolean inside(int x, int z) { return ((x - x0) | (z - z0)) >>> 4 == 0; }
    private BlockState get(int x, int y, int z) {
        if (chunk != null && inside(x, z)) {
            int minY = chunk.getMinY();
            if (y < minY || y >= minY + chunk.getHeight()) return Blocks.AIR.defaultBlockState();
            return chunk.getSection(chunk.getSectionIndex(y)).getBlockState(x & 15, y & 15, z & 15);
        }
        return level.getBlockState(at.set(x, y, z));
    }
    private boolean put(int x, int y, int z, BlockState state) {
        at.set(x, y, z);
        return state.canSurvive(level, at) && level.setBlock(at, state, 2);
    }

    private static boolean basalt(BlockState s) {
        return s.is(Blocks.BASALT) || s.is(Blocks.SMOOTH_BASALT) || s.is(Blocks.BLACKSTONE) || s.is(Blocks.TUFF);
    }

    void dress(ChunkAccess chunk, double[][] spans, int[] surface, int[] ground, Setting[] climate) {
        this.chunk = chunk;
        for (int c = 0; c < 256; c++) {
            int dx = c & 15, dz = c >> 4, i = (dz + 1) * 18 + dx + 1;
            double[] t = spans[i];
            if (t == null) continue;
            int x = x0 + dx, z = z0 + dz;
            int floor = (int) Math.ceil(t[0] + t[3]) - 1;
            int top = t[2] > 0 ? floor + 9 : (int) t[1];
            if (!boxes.isEmpty() && CaveWater.nearPiece(boxes, x, floor, top + 1, z)) continue;
            if (t[2] > 0) {
                // A blocked shaft or a flow buried by later terrain cannot support a garden.
                if (surface[c] != floor + 1 || !basalt(get(x, floor, z))) continue;
                if (!decorAllowedRange(x, floor, floor + 2, z)) continue;
                String id = chunk.getBiome(x, ground[c], z)
                        .unwrapKey().map(k -> k.identifier().toString()).orElse("");
                if (climate[c] == Setting.ARCTIC || id.equals(LandBiomeRules.TUNDRA)
                        || id.equals(LandBiomeRules.SALT_FLAT) || id.contains("frozen") || id.contains("snowy")) continue;
                boolean dry = climate[c].arid || LandBiomeRules.saltFlatHost(id);
                oasis(x, floor, z, dry);
                if (!dry) trailingVines(x, floor, z, spans, i);
                continue;
            }
            if (top < floor + 2 || top >= surface[c] - 1) continue;
            if (!decorAllowedRange(x, floor, top, z)) continue;
            boolean rim = nextToWindow(spans, i);
            boolean humid = !climate[c].arid && climate[c] != Setting.ARCTIC && climate[c] != Setting.ALPINE;
            column(x, floor, top, z, surface[c], humid, rim);
        }
    }

    private static boolean nextToWindow(double[][] spans, int i) {
        return window(spans[i + 1]) || window(spans[i - 1]) || window(spans[i + 18]) || window(spans[i - 18]);
    }
    private static boolean window(double[] s) { return s != null && s[2] > 0; }

    // Fractures in the flanks. The shorter scale breaks up long continuous veins.
    static BlockState stain(long seed, int x, int y, int z, int depth, Setting climate, BlockState rock) {
        double v = noise(seed, 32, x + 1.7 * y, z - 1.3 * y, 28)
                + 0.65 * noise(seed, 33, x - y, z + y, 5);
        boolean warm = depth >= 10 || climate == Setting.TROPICAL || climate.arid || climate.semiArid;
        if (warm && v > 0.45) return Blocks.SULFUR.defaultBlockState();
        if (v < -0.45) return Blocks.CALCITE.defaultBlockState();
        return rock;
    }

    void column(int x, int floor, int top, int z, int surface, boolean humid, boolean rim) {
        boolean wall = wallBeside(x, floor + 1, z);
        int clearance = 3;
        double u = unit(seed ^ 0xB1AC, x, floor, z);
        if (basalt(get(x, floor, z)) && get(x, floor + 1, z).isAir()) {
            if (wall && top - floor >= 3 && get(x, floor + 2, z).isAir() && get(x, floor + 3, z).isAir()
                    && noise(seed, 34, x, z, 10) > 0.13 && banks(x, floor, z)) {
                // A low curb only on a bank with two clear columns towards the bore.
                if (put(x, floor + 1, z, (u < 0.66 ? Blocks.BLACKSTONE_SLAB : Blocks.TUFF_SLAB).defaultBlockState()))
                    clearance++;
            } else if (!wall && u < 0.32 && noise(seed, 35, x, z, 14) > 0.33) {
                put(x, floor, z, (u < 0.12 ? Blocks.OBSIDIAN : Blocks.BLACKSTONE).defaultBlockState());
            }
        }
        BlockState vault = get(x, top + 1, z);
        if (!basalt(vault) || !get(x, top, z).isAir()) return;
        int room = top - floor - clearance;
        if (room <= 0) return;
        int free = 0;
        while (free < room && free < 5 && get(x, top - free, z).isAir()) free++;
        if (free == 0) return;
        double v = unit(seed ^ 0xB04E, x, top, z);
        if (humid && rim && free >= 2 && v < 0.42) {
            int n = Math.min(free, 2 + (int) (u * 4));
            for (int j = 0; j < n; j++) {
                BlockState b = j == n - 1 ? Blocks.CAVE_VINES.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE, 25)
                        : Blocks.CAVE_VINES_PLANT.defaultBlockState();
                if (!put(x, top - j, z, b)) break;
            }
        } else if (humid && rim && v > 0.83) {
            put(x, top, z, Blocks.SPORE_BLOSSOM.defaultBlockState());
        } else if (v < 0.36 && noise(seed, 36, x, z, 16) > 0.20) {
            int n = Math.min(free, u < 0.70 ? 1 : u < 0.96 ? 2 : 3);
            for (int j = 0; j < n; j++) {
                BlockState tip = j == n - 1 && v < 0.08
                        ? Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION, Direction.DOWN)
                        : Blocks.BASALT.defaultBlockState();
                if (!put(x, top - j, z, tip)) break;
            }
        } else if (wall && v < 0.10 && proximityToSulfur(x, top, z)) {
            put(x, top, z, Blocks.SULFUR_SPIKE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION, Direction.DOWN));
        } else if (humid && v > 0.92 && surface - top < 10 && get(x, surface - 1, z).is(BlockTags.DIRT)) {
            put(x, top, z, Blocks.HANGING_ROOTS.defaultBlockState());
        } else if (humid && v > 0.82 && noise(seed, 37, x, z, 11) > 0.10) {
            put(x, top, z, Blocks.GLOW_LICHEN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(Direction.UP), true));
        }
    }

    private boolean proximityToSulfur(int x, int y, int z) {
        for (Direction d : SIDES) {
            int bx = x + d.getStepX(), bz = z + d.getStepZ();
            if (inside(bx, bz) && get(bx, y, bz).is(Blocks.SULFUR)) return true;
        }
        return false;
    }

    private boolean wallBeside(int x, int y, int z) {
        for (Direction d : SIDES) {
            int bx = x + d.getStepX(), bz = z + d.getStepZ();
            if (inside(bx, bz) && wall(get(bx, y, bz))) return true;
        }
        return false;
    }
    private static boolean wall(BlockState s) {
        return basalt(s) || s.is(Blocks.CALCITE) || s.is(Blocks.SULFUR);
    }

    private boolean banks(int x, int y, int z) {
        for (Direction d : SIDES) {
            int dx = d.getStepX(), dz = d.getStepZ();
            if (!inside(x - dx, z - dz) || !wall(get(x - dx, y + 1, z - dz)) || !inside(x + 2 * dx, z + 2 * dz)) continue;
            boolean wide = true;
            for (int i = 1; i <= 2; i++) for (int j = 1; j <= 3; j++)
                if (!get(x + i * dx, y + j, z + i * dz).isAir()) wide = false;
            if (wide) return true;
        }
        return false;
    }

    void oasis(int x, int floor, int z, boolean dry) {
        if (!get(x, floor + 1, z).isAir() || !basalt(get(x, floor, z))
                || IceDecor.artificialNear(level, x, floor, z, at)) return;
        BlockState under = get(x, floor - 1, z);
        if ((!basalt(under) && !under.is(BlockTags.BASE_STONE_OVERWORLD))
                || !under.isFaceSturdy(level, at, Direction.UP)) return;
        double u = unit(seed ^ 0x0A515, x, floor, z);
        if (dry) {
            if (u < 0.33) {
                if (put(x, floor, z, (u < 0.22 ? Blocks.SAND : Blocks.GRAVEL).defaultBlockState()) && u < 0.05)
                    put(x, floor + 1, z, Blocks.DEAD_BUSH.defaultBlockState());
            }
            return;
        }
        if (u > 0.70 || !put(x, floor, z, (u < 0.52 ? Blocks.MOSS_BLOCK : Blocks.DIRT).defaultBlockState())) return;
        double leaf = unit(seed ^ 0x0A516, x, floor, z);
        if (leaf >= 0.54 && leaf < 0.62 && get(x, floor + 2, z).isAir()) {
            BlockState fern = Blocks.LARGE_FERN.defaultBlockState();
            if (put(x, floor + 1, z, fern.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER))
                    && !put(x, floor + 2, z, fern.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)))
                put(x, floor + 1, z, Blocks.FERN.defaultBlockState());
        } else if (leaf < 0.54)
            put(x, floor + 1, z, (leaf < 0.20 ? Blocks.MOSS_CARPET : leaf < 0.39 ? Blocks.FERN
                    : Blocks.SHORT_GRASS).defaultBlockState());
    }

    private void trailingVines(int x, int floor, int z, double[][] spans, int i) {
        double u = unit(seed ^ 0xCA713, x, floor, z);
        if (u >= 0.44) return;
        for (Direction d : SIDES) {
            int bx = x + d.getStepX(), bz = z + d.getStepZ();
            double[] neighbor = spans[i + d.getStepX() + d.getStepZ() * 18];
            if (!inside(bx, bz) || window(neighbor)) continue;
            int base = neighbor == null ? floor + 4 : Math.max(floor + 4, (int) neighbor[1] + 1);
            int length = 2 + (int) (u * 9);
            int n = 0;
            while (n < length && base + n <= floor + 9 && get(x, base + n, z).isAir()
                    && wall(get(bx, base + n, bz))) n++;
            if (n < 2 || !decorAllowedRange(x, base, base + n - 1, z)) continue;
            BlockState vine = Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(d), true);
            for (int j = n - 1; j >= 0; j--) if (!put(x, base + j, z, vine)) break;
            return;
        }
    }
}

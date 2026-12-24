package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** Bit-exact 12-cell uniform-slab fast path for {@link Aquifer.NoiseBasedAquifer#computeSubstance}.
 * <p>When all 12 Voronoi candidate cells {@code (gx..gx+1, gy-1..gy+1, gz..gz+1)} for a {@code 16x12x16} grid slab
 * share the exact same {@link Aquifer.FluidStatus} {@code S}, {@code calculatePressure(S, S)} is always {@code 0.0}
 * (no barrier) and {@code first.equals(second/third/fourth)} is always {@code true} (no fluid update, except the
 * 1-block {@code WATER} directly above global {@code LAVA} layer). Caching slab uniformity lazily per chunk skips
 * the 12-cell Voronoi search across every uniform ocean water slab and uniform underground slab while remaining
 * 100% bit-exact (including {@code shouldScheduleFluidUpdate}). */
@Mixin(value = Aquifer.NoiseBasedAquifer.class, priority = 1100)
abstract class NoiseBasedAquiferMixin {
    @Shadow @Final private PositionalRandomFactory positionalRandomFactory;
    @Shadow @Final private Aquifer.FluidStatus[] aquiferCache;
    @Shadow @Final private long[] aquiferLocationCache;
    @Shadow @Final private Aquifer.FluidPicker globalFluidPicker;
    @Shadow private boolean shouldScheduleFluidUpdate;
    @Shadow @Final private int skipSamplingAboveY;
    @Shadow @Final private int minGridX;
    @Shadow @Final private int minGridY;
    @Shadow @Final private int minGridZ;
    @Shadow @Final private int gridSizeX;
    @Shadow @Final private int gridSizeZ;

    @Shadow protected abstract int getIndex(int x, int y, int z);
    @Shadow protected abstract Aquifer.FluidStatus getAquiferStatus(int idx);

    @Unique private byte[] freshgenerator$slabState;
    @Unique private Aquifer.FluidStatus[] freshgenerator$slabStatus;
    @Unique private int freshgenerator$slabXSize = -1;
    @Unique private int freshgenerator$slabYSize;
    @Unique private int freshgenerator$slabZSize;

    // Keep the wrapper small. Only the fallback needs to package the primitive
    // arguments for Operation.call. It also owns the fluid-update flag.
    @WrapMethod(method = "computeSubstance", require = 1)
    private BlockState freshgenerator$fastUniformSlab(int x, int y, int z, double density, Operation<BlockState> original) {
        if (density > 0.0) {
            this.shouldScheduleFluidUpdate = false;
            return null;
        }
        BlockState result = freshgenerator$uniformFluid(x, y, z);
        if (result == null) return original.call(x, y, z, density);
        this.shouldScheduleFluidUpdate = false;
        return result;
    }

    /** Called only for a non-solid sample. Null here delegates the pressure calculation to vanilla. */
    @Unique
    private BlockState freshgenerator$uniformFluid(int x, int y, int z) {
        Aquifer.FluidStatus global = this.globalFluidPicker.computeFluid(x, y, z);
        if (y > this.skipSamplingAboveY) return global.at(y);
        if (global.at(y).is(Blocks.LAVA)) {
            return SharedConstants.DEBUG_DISABLE_FLUID_GENERATION
                    ? Blocks.AIR.defaultBlockState()
                    : Blocks.LAVA.defaultBlockState();
        }
        int sx = this.freshgenerator$slabXSize;
        if (sx < 0) {
            int xz = this.gridSizeX * this.gridSizeZ;
            int gridSizeY = xz > 0 ? this.aquiferCache.length / xz : 0;
            sx = this.gridSizeX - 1;
            int sy = gridSizeY - 2;
            int sz = this.gridSizeZ - 1;
            if (sx <= 0 || sy <= 0 || sz <= 0) {
                this.freshgenerator$slabXSize = 0;
                return null;
            }
            int total = sx * sy * sz;
            this.freshgenerator$slabState = new byte[total];
            this.freshgenerator$slabStatus = new Aquifer.FluidStatus[total];
            this.freshgenerator$slabXSize = sx;
            this.freshgenerator$slabYSize = sy;
            this.freshgenerator$slabZSize = sz;
        }
        if (sx == 0) return null;

        int gx = (x - 5) >> 4;
        int gy = Math.floorDiv(y + 1, 12);
        int gz = (z - 5) >> 4;
        int rx = gx - this.minGridX;
        int ry = gy - this.minGridY - 1;
        int rz = gz - this.minGridZ;
        if (rx < 0 || rx >= sx || ry < 0 || ry >= this.freshgenerator$slabYSize || rz < 0 || rz >= this.freshgenerator$slabZSize) {
            return null;
        }
        int slabIdx = (ry * this.freshgenerator$slabZSize + rz) * sx + rx;
        byte state = this.freshgenerator$slabState[slabIdx];
        if (state == 2) return null;

        Aquifer.FluidStatus uniform;
        if (state == 1) {
            uniform = this.freshgenerator$slabStatus[slabIdx];
        } else {
            uniform = null;
            boolean allSame = true;
            outer:
            for (int dx = 0; dx <= 1; dx++) {
                int cx = gx + dx;
                for (int dy = -1; dy <= 1; dy++) {
                    int cy = gy + dy;
                    for (int dz = 0; dz <= 1; dz++) {
                        int cz = gz + dz;
                        int idx = this.getIndex(cx, cy, cz);
                        long loc = this.aquiferLocationCache[idx];
                        if (loc == Long.MAX_VALUE) {
                            RandomSource rng = this.positionalRandomFactory.at(cx, cy, cz);
                            loc = BlockPos.asLong(
                                    (cx << 4) + rng.nextInt(10),
                                    cy * 12 + rng.nextInt(9),
                                    (cz << 4) + rng.nextInt(10));
                            this.aquiferLocationCache[idx] = loc;
                        }
                        Aquifer.FluidStatus cell = this.getAquiferStatus(idx);
                        if (uniform == null) {
                            uniform = cell;
                        } else if (!uniform.equals(cell)) {
                            allSame = false;
                            break outer;
                        }
                    }
                }
            }
            if (!allSame || uniform == null) {
                this.freshgenerator$slabState[slabIdx] = 2;
                return null;
            }
            this.freshgenerator$slabStatus[slabIdx] = uniform;
            this.freshgenerator$slabState[slabIdx] = 1;
        }

        BlockState blockState = uniform.at(y);
        if (blockState.is(Blocks.WATER)
                && this.globalFluidPicker.computeFluid(x, y - 1, z).at(y - 1).is(Blocks.LAVA)) {
            return null; // vanilla computes similarity for shouldScheduleFluidUpdate at water over lava
        }
        return SharedConstants.DEBUG_DISABLE_FLUID_GENERATION
                ? Blocks.AIR.defaultBlockState()
                : blockState;
    }
}

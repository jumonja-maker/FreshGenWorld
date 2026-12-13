package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.hydrology.FastChunkFill;
import dev.freshgenerator.hydrology.HydrologyDensity;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;

import java.util.OptionalInt;
import java.util.function.Predicate;

/** Cached and lazy-banded height queries ({@code getFirstFreeHeight}) for FreshGenerator worlds. */
@Mixin(ChunkGenerator.class)
abstract class NoiseBasedChunkGeneratorMixin {
    private static final Predicate<BlockState> SURFACE_PRED = bs -> !bs.isAir();
    private static final Predicate<BlockState> SOLID_PRED = bs -> bs.is(Blocks.STONE);

    @WrapMethod(method = "getFirstFreeHeight")
    private int freshgenerator$cacheBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level,
                                               RandomState state, Operation<Integer> original) {
        if (!((Object) this instanceof NoiseBasedChunkGenerator noise)) return original.call(x, z, type, level, state);
        NoiseGeneratorSettings s = noise.generatorSettings().value();
        HydroField field = HydrologyDensity.field(state, s);
        if (field == null) return original.call(x, z, type, level, state);
        FastChunkFill.HeightCache cache = FastChunkFill.heightCache(state, s);
        if (cache == null) return original.call(x, z, type, level, state);
        int typeOrd = type.ordinal(), minY = level.getMinY(), height = level.getHeight();
        int hit = cache.get(x, z, typeOrd, minY, height);
        if (hit != Integer.MIN_VALUE) return hit;
        int computed;
        Aquifer.FluidPicker picker = (Object) noise instanceof FastChunkFill.FluidPickerAccess acc ? acc.freshgenerator$fluidPicker() : null;
        if (picker != null) {
            NoiseSettings ns = s.noiseSettings().clampToHeightAccessor(level);
            int nMinY = ns.minY();
            if (ns.height() <= 0) {
                computed = nMinY;
            } else {
                boolean surface = type == Heightmap.Types.WORLD_SURFACE || type == Heightmap.Types.WORLD_SURFACE_WG;
                OptionalInt fast = FastChunkFill.tryLazyBandedHeight(state, s, field, picker, x, z, nMinY, nMinY + ns.height(),
                        surface ? SURFACE_PRED : SOLID_PRED);
                computed = fast != null ? fast.orElse(nMinY) : original.call(x, z, type, level, state);
            }
        } else {
            computed = original.call(x, z, type, level, state);
        }
        cache.put(x, z, typeOrd, minY, height, computed);
        return computed;
    }
}

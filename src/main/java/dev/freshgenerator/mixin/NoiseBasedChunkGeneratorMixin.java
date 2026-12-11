package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.hydrology.FastChunkFill;
import dev.freshgenerator.hydrology.HydrologyDensity;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;

/** Cached height queries ({@code getFirstFreeHeight}) for FreshGenerator worlds. */
@Mixin(ChunkGenerator.class)
abstract class NoiseBasedChunkGeneratorMixin {
    @WrapMethod(method = "getFirstFreeHeight")
    private int freshgenerator$cacheBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level,
                                               RandomState state, Operation<Integer> original) {
        if (!((Object) this instanceof NoiseBasedChunkGenerator noise)) return original.call(x, z, type, level, state);
        NoiseGeneratorSettings s = noise.generatorSettings().value();
        if (HydrologyDensity.field(state, s) == null) return original.call(x, z, type, level, state);
        FastChunkFill.HeightCache cache = FastChunkFill.heightCache(state, s);
        if (cache == null) return original.call(x, z, type, level, state);
        int typeOrd = type.ordinal(), minY = level.getMinY(), height = level.getHeight();
        int hit = cache.get(x, z, typeOrd, minY, height);
        if (hit != Integer.MIN_VALUE) return hit;
        int computed = original.call(x, z, type, level, state);
        cache.put(x, z, typeOrd, minY, height, computed);
        return computed;
    }
}

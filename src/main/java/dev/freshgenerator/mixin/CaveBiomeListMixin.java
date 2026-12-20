package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.datafixers.util.Pair;
import dev.freshgenerator.underground.CaveBiomes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** The cave and land biomes of the mod belong to the overworld parameter list at points no climate reaches (CaveBiomes.unreachable):
 * the native table never chooses them, but the biome source counts them among its possible biomes, so their features are
 * sorted and placed and the overworld biome rules apply to them. The current world places them by the logic of the place
 * (CaveBiomes); other worlds never see them. */
@Mixin(targets = "net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList$Preset")
abstract class CaveBiomeListMixin {
    @ModifyReturnValue(method = "generateOverworldBiomes", at = @At("RETURN"), require = 1)
    private static Climate.ParameterList<Object> freshgenerator$caveBiomes(Climate.ParameterList<Object> list,
                                                                          @Local(argsOnly = true) Function<ResourceKey<Biome>, Object> lookup) {
        // RegistrySetBuilder constructs the *vanilla* lookup before any packs can be read.
        // Even a "get" creates an unbound reference there, and its missing-key exception only
        // arrives when the entire builder finishes. Skip this bootstrap only. A real pack-load
        // also uses unbound references, so testing isBound alone would silently lose all 16 IDs.
        boolean registry = !list.values().isEmpty() && list.values().getFirst().getSecond() instanceof net.minecraft.core.Holder<?>;
        if (registry && StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames ->
                frames.anyMatch(frame -> frame.getDeclaringClass() ==
                        net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists.class))) return list;
        List<Pair<Climate.ParameterPoint, Object>> values = new ArrayList<>(list.values());
        // The land biomes of the mod (LandBiomeRules, user request 03.12) follow the cave biomes, on points of their own.
        List<ResourceKey<Biome>> keys = new ArrayList<>(CaveBiomes.MOD_BIOMES);
        for (String id : dev.freshgenerator.core.LandBiomeRules.BIOMES)
            keys.add(ResourceKey.create(net.minecraft.core.registries.Registries.BIOME, net.minecraft.resources.Identifier.parse(id)));
        for (int i = 0; i < keys.size(); i++) {
            // Diagnostic ID-only queries can intentionally use a partial catalogue.
            // A real registry must not accept an incomplete pack.
            Object biome;
            try { biome = lookup.apply(keys.get(i)); }
            catch (RuntimeException missing) {
                if (registry) throw missing;
                continue;
            }
            if (registry && biome == null) throw new IllegalStateException("Missing biome " + keys.get(i));
            if (biome != null) values.add(Pair.of(CaveBiomes.unreachable(i), biome));
        }
        return new Climate.ParameterList<>(values);
    }
}

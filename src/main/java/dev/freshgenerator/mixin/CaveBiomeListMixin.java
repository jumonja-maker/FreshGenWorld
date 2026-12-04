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
        List<Pair<Climate.ParameterPoint, Object>> values = new ArrayList<>(list.values());
        // The land biomes of the mod (LandBiomeRules, user request 03.12) follow the cave biomes, on points of their own.
        List<ResourceKey<Biome>> keys = new ArrayList<>(CaveBiomes.MOD_BIOMES);
        for (String id : dev.freshgenerator.core.LandBiomeRules.BIOMES)
            keys.add(ResourceKey.create(net.minecraft.core.registries.Registries.BIOME, net.minecraft.resources.Identifier.parse(id)));
        for (int i = 0; i < keys.size(); i++) {
            // A world whose data lacks the biomes of the mod (its data pack left out) keeps the native list: the lookup
            // throws for a missing biome, and the world would not load (code review 01.12).
            Object biome;
            try { biome = lookup.apply(keys.get(i)); } catch (RuntimeException missing) { continue; }
            if (biome != null) values.add(Pair.of(CaveBiomes.unreachable(i), biome));
        }
        return new Climate.ParameterList<>(values);
    }
}

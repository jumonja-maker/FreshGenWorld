package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.compat.CliffTemplateCache;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Enabled only for the affected pair of mod versions by FreshMixinPlugin. */
@Mixin(StructureTemplateManager.class)
abstract class CliffTemplateCacheMixin {
    @WrapOperation(method = "get", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;"))
    private Object freshgenerator$loadOutsideReservation(Map<Object, Object> cache, Object key,
                                                        Function<Object, Object> load, Operation<Object> original) {
        if (cache instanceof ConcurrentHashMap<Object, Object> concurrent) {
            return CliffTemplateCache.getOrLoad(concurrent, key, load);
        }
        return original.call(cache, key, load);
    }
}

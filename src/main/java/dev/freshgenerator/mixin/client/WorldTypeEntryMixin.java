package dev.freshgenerator.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Displays "Тип мира: FreshGenWorld" ("World Type: FreshGenWorld") instead of "По умолчанию" / "Default"
 * when {@link WorldPresets#NORMAL} is selected on the world creation screen.
 */
@Mixin(WorldCreationUiState.WorldTypeEntry.class)
public abstract class WorldTypeEntryMixin {
    @Shadow @Final private Holder<WorldPreset> preset;

    @ModifyReturnValue(method = "describePreset", at = @At("RETURN"))
    private Component freshgenerator$describeNormalAsFreshGenWorld(Component original) {
        if (this.preset != null && this.preset.is(WorldPresets.NORMAL)) {
            return Component.translatable("generator.freshgenerator.worldgen");
        }
        return original;
    }
}

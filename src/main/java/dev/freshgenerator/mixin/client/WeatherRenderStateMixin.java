package dev.freshgenerator.mixin.client;

import dev.freshgenerator.client.FreshWeatherState;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stores physical rain quad count and partialTick on WeatherRenderState without allocations. */
@Mixin(WeatherRenderState.class)
public final class WeatherRenderStateMixin implements FreshWeatherState {
    @Unique private int freshgenerator$rainQuads;
    @Unique private float freshgenerator$partialTick;

    @Override public int freshgenerator$rainQuads() { return freshgenerator$rainQuads; }
    @Override public void freshgenerator$setRainQuads(int count) { freshgenerator$rainQuads = count; }
    @Override public float freshgenerator$partialTick() { return freshgenerator$partialTick; }
    @Override public void freshgenerator$setPartialTick(float partialTick) { freshgenerator$partialTick = partialTick; }

    @Inject(method = "reset", at = @At("TAIL"))
    private void freshgenerator$reset(CallbackInfo ci) {
        freshgenerator$rainQuads = 0;
        freshgenerator$partialTick = 0f;
    }
}

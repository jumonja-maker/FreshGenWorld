package dev.freshgenerator.client;

import net.minecraft.client.renderer.state.level.WeatherRenderState;

/** Duck interface on {@link WeatherRenderState} carrying physical rain quad count and partialTick with zero allocations. */
public interface FreshWeatherState {
    int freshgenerator$rainQuads();
    void freshgenerator$setRainQuads(int count);
    float freshgenerator$partialTick();
    void freshgenerator$setPartialTick(float partialTick);

    static int rainQuads(WeatherRenderState state) {
        return ((FreshWeatherState) (Object) state).freshgenerator$rainQuads();
    }

    static void setRainQuads(WeatherRenderState state, int count) {
        ((FreshWeatherState) (Object) state).freshgenerator$setRainQuads(count);
    }

    static float partialTick(WeatherRenderState state) {
        return ((FreshWeatherState) (Object) state).freshgenerator$partialTick();
    }

    static void setPartialTick(WeatherRenderState state, float partialTick) {
        ((FreshWeatherState) (Object) state).freshgenerator$setPartialTick(partialTick);
    }
}

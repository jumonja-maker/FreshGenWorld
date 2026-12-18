package dev.freshgenerator.client;

import dev.freshgenerator.climate.SnowCover;
import dev.freshgenerator.climate.SnowLinePayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** The client side of the snow line (user request 05.12) and wind-driven leaf fall. */
public final class FreshGeneratorClient implements ClientModInitializer {
    @Override public void onInitializeClient() {
        dev.freshgenerator.client.tree.TreeColors.register();
        SnowCover.client = ClientSnow::of;
        ClientWindState.register();
        ClientPlayNetworking.registerGlobalReceiver(SnowLinePayload.TYPE, (payload, context) -> {
            ClientSnow snow = ClientSnow.of(context.client().level);
            if (snow != null) {
                snow.put(payload);
                ClientWindState.onSnowLineUpdated(context.client().level, payload.cx(), payload.cz());
            }
        });
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            ClientSnow snow = ClientSnow.of(level);
            if (snow != null) snow.remove(chunk.getPos());
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientSnow.clearAll());
    }
}

package dev.freshgenerator.climate;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;

/** The zone temperature at the four corners of a chunk, sent with the chunk (PlayerChunkSenderMixin): the client draws
 * rain or snow by the same snow line as the server (SnowCover). A client without the mod gets nothing and draws the
 * native weather. */
public record SnowLinePayload(int cx, int cz, float t00, float t10, float t01, float t11) implements CustomPacketPayload {
    public static final Type<SnowLinePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("freshgenerator", "snow_line"));
    public static final StreamCodec<FriendlyByteBuf, SnowLinePayload> CODEC = CustomPacketPayload.codec(SnowLinePayload::write, SnowLinePayload::read);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    private void write(FriendlyByteBuf buf) {
        buf.writeVarInt(cx); buf.writeVarInt(cz);
        buf.writeFloat(t00); buf.writeFloat(t10); buf.writeFloat(t01); buf.writeFloat(t11);
    }
    private static SnowLinePayload read(FriendlyByteBuf buf) {
        return new SnowLinePayload(buf.readVarInt(), buf.readVarInt(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat());
    }

    /** After a chunk went to a player: its snow line corners, where the world has the zone climate and the player the mod. */
    public static void send(ServerGamePacketListenerImpl listener, ServerLevel level, LevelChunk chunk) {
        SnowCover.ServerField field = SnowCover.of(level);
        if (field == null || !ServerPlayNetworking.canSend(listener, TYPE)) return;
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        ServerPlayNetworking.send(listener.player, new SnowLinePayload(cx, cz,
                field.corner(cx, cz), field.corner(cx + 1, cz), field.corner(cx, cz + 1), field.corner(cx + 1, cz + 1)));
    }
}

package dev.freshgenerator.climate;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;

/** The zone temperature at the four corners of a chunk + world snow-curve overrides, sent with the chunk. */
public record SnowLinePayload(int cx, int cz, float t00, float t10, float t01, float t11,
                              int coolingPercent, int snowOffsetBlocks) implements CustomPacketPayload {
    public static final Type<SnowLinePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("freshgenerator", "snow_line"));
    public static final StreamCodec<FriendlyByteBuf, SnowLinePayload> CODEC = CustomPacketPayload.codec(SnowLinePayload::write, SnowLinePayload::read);

    public SnowLinePayload(int cx, int cz, float t00, float t10, float t01, float t11) {
        this(cx, cz, t00, t10, t01, t11, 100, 0);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    private void write(FriendlyByteBuf buf) {
        buf.writeVarInt(cx); buf.writeVarInt(cz);
        buf.writeFloat(t00); buf.writeFloat(t10); buf.writeFloat(t01); buf.writeFloat(t11);
        buf.writeVarInt(coolingPercent);
        buf.writeVarInt(snowOffsetBlocks);
    }
    private static SnowLinePayload read(FriendlyByteBuf buf) {
        int cx = buf.readVarInt(), cz = buf.readVarInt();
        float t00 = buf.readFloat(), t10 = buf.readFloat(), t01 = buf.readFloat(), t11 = buf.readFloat();
        int cooling = buf.readableBytes() > 0 ? buf.readVarInt() : 100;
        int offset = buf.readableBytes() > 0 ? buf.readVarInt() : 0;
        return new SnowLinePayload(cx, cz, t00, t10, t01, t11, cooling, offset);
    }

    /** After a chunk went to a player: its snow line corners, where the world has the zone climate and the player the mod. */
    public static void send(ServerGamePacketListenerImpl listener, ServerLevel level, LevelChunk chunk) {
        SnowCover.ServerField field = SnowCover.of(level);
        if (field == null || !ServerPlayNetworking.canSend(listener, TYPE)) return;
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        ServerPlayNetworking.send(listener.player, new SnowLinePayload(cx, cz,
                field.corner(cx, cz), field.corner(cx + 1, cz), field.corner(cx, cz + 1), field.corner(cx + 1, cz + 1),
                field.coolingPercent(), field.snowOffsetBlocks()));
    }
}

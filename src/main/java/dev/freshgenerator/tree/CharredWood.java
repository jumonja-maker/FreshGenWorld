package dev.freshgenerator.tree;

import com.mojang.serialization.Codec;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/** Dark bark represents scorching only. Persist the original timber before a cut,
 * including when an explosion removes the first block before dropping anything. */
public final class CharredWood {
    private CharredWood() {}

    private static final class Data {
        static final AttachmentType<Map<String,String>> ORIGINAL = AttachmentRegistry.createPersistent(
                Identifier.parse("freshgenerator:charred_wood"), Codec.unboundedMap(Codec.STRING, Codec.STRING));
    }

    public static void initialize() { Data.ORIGINAL.identifier(); }

    static WoodFamily timber(ServerLevel level, BlockPos p, WoodFamily bark) {
        if (bark != WoodFamily.DARK_OAK || !level.getServer().isSameThread()) return bark;
        var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
        if (chunk == null) return bark;
        var stored = ((AttachmentTarget)(Object)chunk).getAttached(Data.ORIGINAL);
        if (stored != null) {
            var id = stored.get(Long.toString(p.asLong()));
            if (id != null) for (var f : WoodFamily.values()) if (f.id().equals(id)) return f;
        }
        return bark;
    }

    static void scorch(ServerLevel level, BlockPos p, BlockState dark, int flags) {
        if (!(level.getBlockState(p).getBlock() instanceof DynamicBranchBlock b)) return;
        var original = timber(level, p, b.family());
        var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
        if (chunk == null || !level.setBlock(p, dark, flags) || level.getBlockState(p) != dark) return;
        if (original != WoodFamily.DARK_OAK) update(chunk, p, original);
    }

    public static void replaced(LevelChunk chunk, BlockPos p, BlockState old, BlockState next) {
        if (old.getBlock() instanceof DynamicBranchBlock b && b.family() == WoodFamily.DARK_OAK
                && (next.getBlock() != old.getBlock() || DynamicBranchBlock.radius(next) != DynamicBranchBlock.radius(old)))
            update(chunk, p, null);
    }

    private static void update(LevelChunk chunk, BlockPos p, WoodFamily family) {
        var target = (AttachmentTarget)(Object)chunk;
        var old = target.getAttached(Data.ORIGINAL);
        if (family == null && old == null) return;
        String key = Long.toString(p.asLong());
        if (family == null && !old.containsKey(key)) return;
        var copy = old == null ? new HashMap<String,String>() : new HashMap<>(old);
        if (family == null) copy.remove(key);
        else copy.put(key, family.id());
        if (copy.isEmpty()) target.removeAttached(Data.ORIGINAL);
        else target.setAttached(Data.ORIGINAL, Map.copyOf(copy));
    }
}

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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/** Dark bark represents scorching only. Persist the original timber before a cut,
 * including when an explosion removes the first block before dropping anything. */
public final class CharredWood {
    private CharredWood() {}

    private static final class Data {
        static final AttachmentType<Map<String,String>> ORIGINAL = AttachmentRegistry.createPersistent(
                Identifier.parse("freshgenerator:charred_wood"), Codec.unboundedMap(Codec.STRING, Codec.STRING));
    }

    public static void initialize() { Data.ORIGINAL.identifier(); }

    /** An unmarked dark node is real dark oak. Do not carry over the identity of an
     * earlier scorched tree even if a new stump happens to have the same block state. */
    record Origins(ServerLevel level) implements TreeWrites.Origins {
        public WoodFamily read(BlockPos pos) {
            return timber(level, pos, WoodFamily.DARK_OAK);
        }
        public boolean write(BlockPos pos, WoodFamily timber) {
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) return false;
            update(chunk, pos, timber == WoodFamily.DARK_OAK ? null : timber);
            return true;
        }
    }

    static boolean hasOverride(ServerLevel level, BlockPos p) {
        if (!level.getServer().isSameThread()) return false;
        var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
        if (chunk == null) return false;
        var stored = ((AttachmentTarget)(Object)chunk).getAttached(Data.ORIGINAL);
        return stored != null && stored.containsKey(Long.toString(p.asLong()));
    }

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

    /** Unified rootstock-to-stem ownership match supporting both uncharred feet and legacy charred DARK_OAK feet. */
    static boolean matchesRoot(BlockGetter level, BlockPos branchPos, WoodFamily branchFamily, BlockState rootSoil) {
        if (!(rootSoil.getBlock() instanceof DynamicRootySoilBlock)) return false;
        WoodFamily expected = WoodFamily.of(DynamicRootySoilBlock.species(rootSoil));
        if (branchFamily == expected) return true;
        return branchFamily == WoodFamily.DARK_OAK
                && level instanceof ServerLevel server
                && timber(server, branchPos, branchFamily) == expected;
    }

    static void scorch(ServerLevel level, BlockPos p, BlockState dark, int flags) {
        if (!(level.getBlockState(p).getBlock() instanceof DynamicBranchBlock b)) return;
        var original = timber(level, p, b.family());
        var chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
        if (chunk == null || !level.setBlock(p, dark, flags) || level.getBlockState(p) != dark) return;
        if (original != WoodFamily.DARK_OAK) update(chunk, p, original);
    }

    /** A deadwood weathering step changes radius, which normally clears provenance. */
    static boolean resize(ServerLevel level, BlockPos p, BlockState thinner, int flags) {
        var bark = ((DynamicBranchBlock)thinner.getBlock()).family();
        var original = timber(level, p, bark);
        if (!level.setBlock(p, thinner, flags) || level.getBlockState(p) != thinner) return false;
        if (original != bark) new Origins(level).write(p, original);
        return true;
    }

    public static void replaced(ChunkAccess chunk, BlockPos p, BlockState old, BlockState next) {
        if (old.getBlock() instanceof DynamicBranchBlock b && b.family() == WoodFamily.DARK_OAK
                && (next.getBlock() != old.getBlock() || DynamicBranchBlock.radius(next) != DynamicBranchBlock.radius(old)))
            update(chunk, p, null);
    }

    static void update(ChunkAccess chunk, BlockPos p, WoodFamily family) {
        var target = (AttachmentTarget)(Object)chunk;
        String key = Long.toString(p.asLong());
        // Adjacent 3x3 WorldGenRegions can concurrently mutate attachments on a shared ProtoChunk under C2ME.
        synchronized (target) {
            var old = target.getAttached(Data.ORIGINAL);
            if (family == null) {
                if (old == null || !old.containsKey(key)) return;
            } else if (old != null && family.id().equals(old.get(key))) {
                return;
            }
            var copy = old == null ? new HashMap<String,String>() : new HashMap<>(old);
            if (family == null) copy.remove(key);
            else copy.put(key, family.id());
            if (copy.isEmpty()) target.removeAttached(Data.ORIGINAL);
            else target.setAttached(Data.ORIGINAL, Map.copyOf(copy));
        }
    }
}

package dev.freshgenerator.tree;

import com.mojang.serialization.Codec;
import dev.freshgenerator.core.tree.TreeVitalityModel.State;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Sparse, server-only damage records. Publish immutable replacements so a concurrent chunk save sees a snapshot. */
public final class TreeVitality {
    private TreeVitality() {}

    private static final AttachmentType<Map<Integer, Integer>> VITALITY = AttachmentRegistry.createPersistent(
            Identifier.fromNamespaceAndPath("freshgenerator", "tree_vitality"),
            Codec.INT.listOf().xmap(TreeVitality::decode, TreeVitality::encode));

    public static void initialize() { /* Load the persistent codec before any chunk reads. */ }

    private static List<Integer> encode(Map<Integer, Integer> records) {
        var pairs = new ArrayList<Integer>(2 * records.size());
        records.keySet().stream().sorted().forEach(k -> {
            pairs.add(k);
            pairs.add(records.get(k));
        });
        return pairs;
    }

    private static Map<Integer, Integer> decode(List<Integer> pairs) {
        var records = new HashMap<Integer, Integer>();
        for (int i = 0; i + 1 < pairs.size(); i += 2) {
            int slot = pairs.get(i), bits = pairs.get(i + 1);
            if (slot >= 0 && !State.unpack(bits).empty()) records.put(slot, bits);
        }
        return Map.copyOf(records);
    }

    static int key(ServerLevel level, BlockPos p) {
        return ((p.getY() - level.getMinY()) << 8) | ((p.getZ() & 15) << 4) | (p.getX() & 15);
    }

    /** Non-blocking even if the chunk started unloading after an event was enqueued. */
    private static AttachmentTarget chunk(ServerLevel level, BlockPos p) {
        if (!level.hasChunkAt(p)) return null;
        return (AttachmentTarget) (Object) level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
    }

    private static int read(ServerLevel level, BlockPos pos) {
        var chunk = chunk(level, pos);
        if (chunk == null) return 0;
        var records = chunk.getAttached(VITALITY);
        return records == null ? 0 : records.getOrDefault(key(level, pos), 0);
    }

    public static boolean hasRecord(ServerLevel level, BlockPos pos) {
        return read(level, pos) != 0;
    }

    public static State get(ServerLevel level, BlockPos pos) {
        int bits = read(level, pos);
        return bits == 0 ? State.HEALTHY : State.unpack(bits);
    }

    public static void put(ServerLevel level, BlockPos pos, State state) {
        var chunk = chunk(level, pos);
        if (chunk == null) return;
        write(chunk, key(level, pos), state);
    }

    static void write(AttachmentTarget chunk, int k, State state) {
        int bits = state.empty() ? 0 : state.pack();
        var old = chunk.getAttached(VITALITY);
        if ((old == null ? 0 : old.getOrDefault(k, 0)) == bits) return;
        if (bits == 0 && old.size() == 1) {
            chunk.removeAttached(VITALITY);
            return;
        }
        var next = old == null ? new HashMap<Integer, Integer>() : new HashMap<>(old);
        if (bits == 0) next.remove(k);
        else next.put(k, bits);
        chunk.setAttached(VITALITY, Map.copyOf(next));
    }

    public static void remove(ServerLevel level, BlockPos pos) {
        put(level, pos, State.HEALTHY);
    }
}

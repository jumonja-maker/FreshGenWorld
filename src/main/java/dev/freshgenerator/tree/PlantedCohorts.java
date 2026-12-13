package dev.freshgenerator.tree;

import com.mojang.serialization.Codec;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.fabric.api.attachment.v1.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

/** Only a player's giant 2x2 planting requires an extra fact after reload. Empty chunks have no attachment. */
public final class PlantedCohorts {
    private PlantedCohorts() {}
    private static final AttachmentType<Set<Integer>> GIANTS=AttachmentRegistry.createPersistent(
            Identifier.fromNamespaceAndPath("freshgenerator","planted_giants"),
            Codec.INT.listOf().xmap(Set::copyOf, s->s.stream().sorted().toList()));
    public static void initialize() { /* Register the persistent codec before chunks are decoded. */ }
    private static int key(ServerLevel level,BlockPos p) {
        return ((p.getY()-level.getMinY())<<8)|((p.getZ()&15)<<4)|(p.getX()&15);
    }
    private static AttachmentTarget chunk(ServerLevel level,BlockPos p) {
        return (AttachmentTarget)(Object)level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
    }
    public static boolean contains(ServerLevel level, BlockPos p) {
        var c=chunk(level,p);
        if(c==null)return false;
        var entries=c.getAttached(GIANTS);
        return entries!=null&&entries.contains(key(level,p));
    }
    public static void add(ServerLevel level, BlockPos p) {
        var c=chunk(level,p);if(c==null)return;
        var old=c.getAttached(GIANTS);int k=key(level,p);
        if(old!=null && old.contains(k))return;
        var next=old==null?new HashSet<Integer>():new HashSet<>(old);
        next.add(k);c.setAttached(GIANTS,Set.copyOf(next));
    }
    public static void remove(ServerLevel level,BlockPos p) {
        var c=chunk(level,p);if(c==null)return;
        remove(c, key(level,p));
    }
    static void remove(AttachmentTarget c,int k) {
        var old=c.getAttached(GIANTS);
        if(old==null||!old.contains(k))return;
        if(old.size()==1){c.removeAttached(GIANTS);return;}
        var next=new HashSet<>(old);next.remove(k);c.setAttached(GIANTS,Set.copyOf(next));
    }
}

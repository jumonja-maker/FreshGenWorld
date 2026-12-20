package dev.freshgenerator.tree;

import com.mojang.serialization.Codec;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.fabric.api.attachment.v1.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

/** Sparse rootstock flags. Existing soil states (including stage 15) keep their original meaning. */
public final class PlantedCohorts {
    private PlantedCohorts() {}
    private static final AttachmentType<Set<Integer>> GIANTS=AttachmentRegistry.createPersistent(
            Identifier.fromNamespaceAndPath("freshgenerator","planted_giants"),
            Codec.INT.listOf().xmap(Set::copyOf, s->s.stream().sorted().toList()));
    private static final AttachmentType<Set<Integer>> HALF_STEPS=AttachmentRegistry.createPersistent(
            Identifier.fromNamespaceAndPath("freshgenerator","tree_half_steps"),
            Codec.INT.listOf().xmap(Set::copyOf, s->s.stream().sorted().toList()));
    public static void initialize() { /* Register the persistent codecs before chunks are decoded. */ }
    private static int key(ServerLevel level,BlockPos p) {
        return ((p.getY()-level.getMinY())<<8)|((p.getZ()&15)<<4)|(p.getX()&15);
    }
    private static AttachmentTarget chunk(ServerLevel level,BlockPos p) {
        return (AttachmentTarget)(Object)level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
    }
    public static boolean contains(ServerLevel level, BlockPos p) {
        return has(level,p,GIANTS);
    }
    static boolean halfStep(ServerLevel level,BlockPos p) {
        return has(level,p,HALF_STEPS);
    }
    private static boolean has(ServerLevel level,BlockPos p,AttachmentType<Set<Integer>> flag) {
        var c=chunk(level,p);
        if(c==null)return false;
        var entries=c.getAttached(flag);
        return entries!=null&&entries.contains(key(level,p));
    }
    public static void add(ServerLevel level, BlockPos p) {
        set(level,p,GIANTS,true);
    }
    static void setHalfStep(ServerLevel level,BlockPos p,boolean value) {
        set(level,p,HALF_STEPS,value);
    }
    private static void set(ServerLevel level,BlockPos p,AttachmentType<Set<Integer>> flag,boolean value) {
        var c=chunk(level,p);if(c==null)return;
        int k=key(level,p);
        if(!value){clear(c,k,flag);return;}
        var old=c.getAttached(flag);
        if(old!=null && old.contains(k))return;
        var next=old==null?new HashSet<Integer>():new HashSet<>(old);
        next.add(k);c.setAttached(flag,Set.copyOf(next));
    }
    public static void remove(ServerLevel level,BlockPos p) {
        var c=chunk(level,p);if(c==null)return;
        remove(c, key(level,p));
    }
    static void remove(AttachmentTarget c,int k) {
        clear(c,k,GIANTS);
        clear(c,k,HALF_STEPS);
    }
    private static void clear(AttachmentTarget c,int k,AttachmentType<Set<Integer>> flag) {
        var old=c.getAttached(flag);
        if(old==null||!old.contains(k))return;
        if(old.size()==1){c.removeAttached(flag);return;}
        var next=new HashSet<>(old);next.remove(k);c.setAttached(flag,Set.copyOf(next));
    }
}

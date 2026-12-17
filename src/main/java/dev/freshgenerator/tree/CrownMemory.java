package dev.freshgenerator.tree;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

import java.util.*;

/** Per-rootstock history, never a block entity on a leaf. Keys are absolute to preserve
 * wounds on branches crossing a chunk boundary. Records are immutable between visits. */
public record CrownMemory(long lastTick, int initialHeight, int visits, int shoots, int reserve,
                   Set<BlockPos> scars, Map<BlockPos,Integer> buds) {
    static final CrownMemory EMPTY = new CrownMemory(-24000,0,0,0,0,Set.of(),Map.of());
    private static final class Data {
        static final AttachmentType<Map<Long,CrownMemory>> HISTORIES = AttachmentRegistry.createPersistent(
            Identifier.fromNamespaceAndPath("freshgenerator","crown_history"),
            Codec.LONG.listOf().listOf().xmap(CrownMemory::decode,CrownMemory::encode));

    }
    public static void initialize() { Data.HISTORIES.identifier(); }

    public static void removed(net.minecraft.world.level.chunk.LevelChunk chunk,BlockPos pos) {
        if (chunk.getLevel() instanceof ServerLevel level)
            TreeWrites.afterRemoval(level,pos,p -> clearRemoved(chunk,p));
        else clearRemoved(chunk,pos);
    }

    private static void clearRemoved(net.minecraft.world.level.chunk.LevelChunk chunk,BlockPos pos) {
        var target=(AttachmentTarget)(Object)chunk;
        if(target.hasAttached(Data.HISTORIES))write(target,pos,EMPTY);
        // Use the chunk being edited, including before getChunkNow can see it.
        if (chunk.getLevel() instanceof ServerLevel level) {
            int key=TreeVitality.key(level,pos);
            TreeVitality.write(target,key,dev.freshgenerator.core.tree.TreeVitalityModel.State.HEALTHY);
            PlantedCohorts.remove(target,key);
            if (level.getServer().isSameThread()) TreeDynamicsScheduler.forget(level,pos);
        }
    }

    static List<List<Long>> encode(Map<Long,CrownMemory> histories) {
        List<List<Long>> result=new ArrayList<>();
        histories.keySet().stream().sorted().forEach(key -> {
            var h=histories.get(key);
            var row=new ArrayList<>(List.of(key,h.lastTick,(long)h.initialHeight,(long)h.visits,
                    (long)h.shoots,(long)h.reserve,(long)h.scars.size()));
            h.scars.stream().sorted().forEach(p -> row.add(p.asLong()));
            h.buds.keySet().stream().sorted().forEach(p -> {
                row.add(p.asLong());
                row.add((long)h.buds.get(p));
            });
            result.add(row);
        });
        return result;
    }

    static Map<Long,CrownMemory> decode(List<List<Long>> rows) {
        var result=new HashMap<Long,CrownMemory>();
        for(var row:rows) {
            if(row.size()<7 || row.get(6)<0 || row.get(6)>row.size()-7) continue;
            int end=7+row.get(6).intValue();
            if((row.size()-end)%2!=0) continue;
            var scars=new HashSet<BlockPos>();
            for(int i=7;i<end;i++) scars.add(BlockPos.of(row.get(i)));
            var buds=new HashMap<BlockPos,Integer>();
            for(int i=end;i<row.size();i+=2) buds.put(BlockPos.of(row.get(i)),row.get(i+1).intValue());
            result.put(row.get(0),new CrownMemory(row.get(1),row.get(2).intValue(),row.get(3).intValue(),
                    row.get(4).intValue(),row.get(5).intValue(),Set.copyOf(scars),Map.copyOf(buds)));
        }
        return Map.copyOf(result);
    }

    static CrownMemory get(ServerLevel level,BlockPos soil) {
        var chunk=level.getChunkSource().getChunkNow(soil.getX()>>4,soil.getZ()>>4);
        if(chunk==null)return EMPTY;
        var records=((AttachmentTarget)(Object)chunk).getAttached(Data.HISTORIES);
        return records==null?EMPTY:records.getOrDefault(soil.asLong(),EMPTY);
    }

    static void save(ServerLevel level,BlockPos soil,CrownMemory next) {
        var chunk=(AttachmentTarget)(Object)level.getChunkSource().getChunkNow(soil.getX()>>4,soil.getZ()>>4);
        if(chunk==null)return;
        write(chunk,soil,next);
    }
    private static void write(AttachmentTarget chunk,BlockPos soil,CrownMemory next) {
        var old=chunk.getAttached(Data.HISTORIES);
        if(next==EMPTY && (old==null || !old.containsKey(soil.asLong())))return;
        var copy=old==null?new HashMap<Long,CrownMemory>():new HashMap<>(old);
        if(next==EMPTY)copy.remove(soil.asLong());
        else copy.put(soil.asLong(),next);
        if(copy.isEmpty())chunk.removeAttached(Data.HISTORIES);
        else chunk.setAttached(Data.HISTORIES,Map.copyOf(copy));
    }

    static void cut(ServerLevel level,BlockPos soil,BlockPos cut) {
        if(soil==null)return;
        if(soil.above().equals(cut)) {
            save(level,soil,EMPTY);
            return;
        }
        var h=get(level,soil);
        var scars=new HashSet<>(h.scars);
        scars.add(cut.immutable());
        save(level,soil,new CrownMemory(h.lastTick,h.initialHeight,h.visits,h.shoots,h.reserve,
                Set.copyOf(scars),h.buds));
    }
}

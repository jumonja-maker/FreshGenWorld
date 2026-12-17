package dev.freshgenerator.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.freshgenerator.core.tree.TreeSpecies;
import java.util.*;

/** Additive tags only. Family tags support leaf decay and the natural creaking heart in MC 26.4. */
public final class TreePackCompiler {
    public static final List<String> FAMILIES = Arrays.stream(TreeSpecies.values()).map(TreeSpecies::family).distinct().sorted().toList();
    public static final List<String> BLOCKS;
    public static final Set<String> FILES;
    private static final String TAG = "data/minecraft/tags/block/";
    static {
        var blocks=new TreeSet<String>(); blocks.add("rooty_soil");
        var tags=new TreeSet<String>(List.of("logs","logs_that_burn","mineable/axe","mineable/shovel"));
        for(String wood:FAMILIES){
            blocks.addAll(woodBlocks(wood));tags.add(textureWood(wood)+"_logs");
        }
        BLOCKS=List.copyOf(blocks);
        var files=new TreeSet<String>(); for(String t:tags) files.add(TAG+t+".json");
        FILES=Collections.unmodifiableSet(files);
    }
    private TreePackCompiler() {}
    static String textureWood(String wood) {return wood.equals("azalea")?"oak":wood;}
    static List<String> woodBlocks(String wood){return List.of(wood+"_branch","stripped_"+wood+"_branch",wood+"_root");}

    public static void apply(Map<String,JsonElement> out) {
        var byTag=new TreeMap<String,SortedSet<String>>();
        for(String wood:FAMILIES){
            for(String block:woodBlocks(wood)) for(String tag:List.of(textureWood(wood)+"_logs","logs","logs_that_burn","mineable/axe"))
                byTag.computeIfAbsent(tag,k->new TreeSet<>()).add("freshgenerator:"+block);
        }
        byTag.computeIfAbsent("mineable/shovel",k->new TreeSet<>()).add("freshgenerator:rooty_soil");
        byTag.forEach((tag,ids)->{
            JsonObject json = new JsonObject(); json.addProperty("replace",false);
            var values=new JsonArray();ids.forEach(values::add);json.add("values",values);
            if(out.putIfAbsent(TAG+tag+".json",json)!=null)throw new IllegalStateException("Duplicate tree tag "+tag);
        });
    }
}


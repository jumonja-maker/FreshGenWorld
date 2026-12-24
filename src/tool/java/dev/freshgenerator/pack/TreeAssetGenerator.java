package dev.freshgenerator.pack;

import com.google.gson.*;
import java.util.*;

/** Vanilla multipart JSON. No custom leaf models, image files, renderer or item models. */
public final class TreeAssetGenerator {
    private static final String BASE="assets/freshgenerator/", MODEL="freshgenerator:block/tree/";
    private static final List<String> FACES=List.of("north","east","south","west","up","down");
    private static final Map<String,String> GROUND=Map.ofEntries(
            Map.entry("dirt","dirt"), Map.entry("grass","grass_block"), Map.entry("snowy_grass","grass_block_snow"),
            Map.entry("podzol","podzol"), Map.entry("coarse_dirt","coarse_dirt"), Map.entry("rooted_dirt","rooted_dirt"),
            Map.entry("mud","mud"), Map.entry("muddy_mangrove","muddy_mangrove_roots"), Map.entry("moss","moss_block"),
            Map.entry("pale_moss","pale_moss_block"), Map.entry("mycelium","mycelium"), Map.entry("sand_soil","sand"));
    private TreeAssetGenerator() {}

    public static Map<String,JsonElement> compile() {
        var out=new TreeMap<String,JsonElement>();
        var skins=new TreeSet<String>();
        for(String wood:TreePackCompiler.FAMILIES){
            String skin=TreePackCompiler.textureWood(wood);
            for(boolean stripped:new boolean[]{false,true}){
                String prefix=stripped?"stripped_":"";
                out.put(BASE+"blockstates/"+prefix+wood+"_branch.json",state(prefix+skin,false));
                skins.add(prefix+skin);
            }
            out.put(BASE+"blockstates/"+wood+"_root.json",state(skin,true));
        }
        var parts=new JsonArray();
        new TreeMap<>(GROUND).forEach((soil,nativeModel)->parts.add(obj("when",obj("substrate",soil),
                "apply",obj("model","minecraft:block/"+nativeModel))));
        out.put(BASE+"blockstates/rooty_soil.json",obj("multipart",parts));
        for(String part:List.of("core","sleeve","cut")) {
            int first=part.equals("cut")?3:1, last=part.equals("sleeve")?7:8;
            for(int r=first;r<=last;r++){
                String tail="_"+part+"_r"+r;
                out.put(modelFile("template"+tail),geometry(part,r));
                for(String skin:skins) out.put(modelFile(skin+tail),obj("parent",MODEL+"template"+tail,
                        "textures",obj("side","minecraft:block/"+skin+"_log","end","minecraft:block/"+skin+"_log_top")));
            }
        }
        // Ground-hugging 3D root templates (Y = 0 .. min(16, 2*r+1)) for non-mangrove unstripped bark skins:
        // surface roots rest flush on grass/earth with zero hovering gap, while aerial mangrove stilts and
        // vertical/cave-ceiling limbs stay centered 3D cylinders with zero seam shear.
        for(String part:List.of("root_core","root_sleeve")) {
            for(int r=1;r<=6;r++){
                String tail="_"+part+"_r"+r;
                out.put(modelFile("template"+tail),rootGeometry(part,r));
                for(String skin:skins) {
                    if(skin.startsWith("stripped_") || skin.equals("mangrove")) continue;
                    out.put(modelFile(skin+tail),obj("parent",MODEL+"template"+tail,
                            "textures",obj("side","minecraft:block/"+skin+"_log","end","minecraft:block/"+skin+"_log_top")));
                }
            }
        }
        return Collections.unmodifiableMap(out);
    }

    private static String modelFile(String id){return BASE+"models/block/tree/"+id+".json";}

    private static JsonObject state(String skin,boolean root) {
        var parts=new JsonArray();
        if(root) {
            if(skin.equals("mangrove")) {
                // Mangrove stilt roots are curved aerial prop arches above mud/water: keep full centered 3D geometry.
                for(int r=1;r<=6;r++){
                    String rs=String.valueOf(r);
                    parts.add(obj("when",obj("radius",rs),"apply",apply(skin,"core",r,"north")));
                    for(String face:FACES)
                        parts.add(obj("when",obj("radius",rs,face,"true"),"apply",apply(skin,"sleeve",r,face)));
                }
                return obj("multipart",parts);
            }
            List<String> horizontal=List.of("north","east","south","west");
            for(int r=1;r<=6;r++){
                String rs=String.valueOf(r);
                // Ground-hugging runner (down=true, up=false): flush with earth Y=0..2r+1 (zero hovering stool legs).
                parts.add(obj("when",obj("radius",rs,"down","true","up","false"),"apply",apply(skin,"root_core",r,"north")));
                for(String face:horizontal)
                    parts.add(obj("when",obj("radius",rs,"down","true","up","false",face,"true"),"apply",apply(skin,"root_sleeve",r,face)));
                // Aerial, cave-ceiling hanging, or vertical buttress pillar (down=false OR up=true): centered 3D limb.
                var centeredCore=new JsonArray();
                centeredCore.add(obj("radius",rs,"down","false"));
                centeredCore.add(obj("radius",rs,"up","true"));
                parts.add(obj("when",obj("OR",centeredCore),"apply",apply(skin,"core",r,"north")));
                for(String face:horizontal) {
                    var centeredArm=new JsonArray();
                    centeredArm.add(obj("radius",rs,"down","false",face,"true"));
                    centeredArm.add(obj("radius",rs,"up","true",face,"true"));
                    parts.add(obj("when",obj("OR",centeredArm),"apply",apply(skin,"sleeve",r,face)));
                }
                parts.add(obj("when",obj("radius",rs,"up","true"),"apply",apply(skin,"sleeve",r,"up")));
                parts.add(obj("when",obj("radius",rs,"up","true","down","true"),"apply",apply(skin,"sleeve",r,"down")));
            }
            return obj("multipart",parts);
        }
        for(int r=1;r<=8;r++){
            JsonObject radius=obj("radius",String.valueOf(r));
            if(r<3) parts.add(obj("when",radius,"apply",apply(skin,"core",r,"north")));
            else {
                // The joint is all bark. Only a thick terminal with a single connection has a cross-grain
                // free end. Using end grain on a connected sleeve exposes a sawn ring at each radius change.
                var ordinary=new JsonArray(); ordinary.add(terminal(r,""));
                for(int a=0;a<FACES.size();a++) for(int b=a+1;b<FACES.size();b++)
                    ordinary.add(obj("radius",String.valueOf(r),FACES.get(a),"true",FACES.get(b),"true"));
                parts.add(obj("when",obj("OR",ordinary),"apply",apply(skin,"core",r,"north")));
                for(String connection:FACES) parts.add(obj("when",terminal(r,connection),
                        "apply",apply(skin,"cut",r,opposite(connection))));
            }
            if(r<8) for(String face:FACES)
                parts.add(obj("when",obj("radius",String.valueOf(r),face,"true"),"apply",apply(skin,"sleeve",r,face)));
        }
        return obj("multipart",parts);
    }

    private static JsonObject terminal(int r,String single){
        JsonObject condition=obj("radius",String.valueOf(r));
        for(String face:FACES) condition.addProperty(face,Boolean.toString(face.equals(single)));
        return condition;
    }
    private static String opposite(String face){
        return switch(face){case "north"->"south";case "south"->"north";case "east"->"west";case "west"->"east";case "up"->"down";case "down"->"up";default->throw new AssertionError(face);};
    }
    private static JsonObject apply(String skin,String type,int r,String face){
        JsonObject model=obj("model",MODEL+skin+"_"+type+"_r"+r);
        switch(face){
            case "east"->model.addProperty("y",90);case "south"->model.addProperty("y",180);
            case "west"->model.addProperty("y",270);case "down"->model.addProperty("x",90);
            case "up"->model.addProperty("x",270);default->{}
        }
        return model; // Vanilla's default uvlock=false rotates the grain with the limb.
    }

    private static JsonObject geometry(String part,int r){
        int lo=8-r,hi=8+r;boolean sleeve=part.equals("sleeve");
        JsonObject faces=new JsonObject();
        for(String side:FACES){
            // The proximal face of a sleeve lies inside its core and is never drawn.
            if(sleeve && side.equals("south")) continue;
            JsonObject face=obj("texture",part.equals("cut") && side.equals("north")?"#end":"#side");
            if(sleeve) {
                if(side.equals("east") || side.equals("west")) {
                    face.add("uv",array(lo,0,hi,lo));
                    face.addProperty("rotation",90);
                } else if(side.equals("up") || side.equals("down")) {
                    face.add("uv",array(lo,0,hi,lo));
                } else {
                    face.add("uv",array(lo,lo,hi,hi));
                }
            } else {
                face.add("uv",array(lo,lo,hi,hi));
            }
            if(sleeve && side.equals("north")) face.addProperty("cullface","north");
            faces.add(side,face);
        }
        JsonObject element=obj("from",array(lo,lo,sleeve?0:lo),"to",array(hi,hi,sleeve?lo:hi),"faces",faces);
        JsonArray elements=new JsonArray();elements.add(element);
        return obj("parent","minecraft:block/block","textures",obj("particle","#side"),"elements",elements);
    }

    /** Ground-hugging surface root geometry resting flush on y=0 (height = min(16, 2*r+1) pixels). */
    private static JsonObject rootGeometry(String part,int r){
        int lo=8-r,hi=8+r,top=Math.min(16,2*r+1);
        JsonObject faces=new JsonObject();
        boolean sleeve=part.equals("root_sleeve");
        for(String side:FACES){
            if(sleeve && side.equals("south")) continue;
            JsonObject face=obj("texture","#side");
            if(sleeve) {
                if(side.equals("east") || side.equals("west")) {
                    face.add("uv",array(16-top,0,16,lo));
                    face.addProperty("rotation",90);
                } else if(side.equals("up") || side.equals("down")) {
                    face.add("uv",array(lo,0,hi,lo));
                } else {
                    face.add("uv",array(lo,16-top,hi,16));
                }
            } else if(side.equals("up") || side.equals("down")) {
                face.add("uv",array(lo,lo,hi,hi));
            } else {
                face.add("uv",array(lo,16-top,hi,16));
            }
            if(sleeve && side.equals("north")) face.addProperty("cullface","north");
            if(side.equals("down")) face.addProperty("cullface","down");
            faces.add(side,face);
        }
        int z0=sleeve?0:lo, z1=sleeve?lo:hi;
        JsonObject element=obj("from",array(lo,0,z0),"to",array(hi,top,z1),"faces",faces);
        JsonArray elements=new JsonArray();elements.add(element);
        return obj("parent","minecraft:block/block","textures",obj("particle","#side"),"elements",elements);
    }

    private static JsonObject obj(Object... members) {
        JsonObject result=new JsonObject();
        for(int i=0;i<members.length;i+=2) {
            String k=(String)members[i];Object v=members[i+1];
            if(v instanceof JsonElement j)result.add(k,j);
            else if(v instanceof String str)result.addProperty(k,str);
            else throw new IllegalArgumentException(k);
        }
        return result;
    }
    private static JsonArray array(int... values){JsonArray a=new JsonArray();for(int v:values)a.add(v);return a;}
}


package dev.freshgenerator.tree;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.Heightmap;

/** Four open biomes have no native tree feature. Offer at most one position per chosen
 * chunk; the forest's water table, substrate, exposure and snow rules may reject it. */
public final class OpenBiomeRecruitment {
    private OpenBiomeRecruitment() {}
    static int slot(long seed,int chunkX,int chunkZ) {
        long bits=GradientNoise.mix(seed ^ 0x50f2384b21e9f7a1L
                ^ GradientNoise.mix(((long)chunkX<<32) | (chunkZ&0xffffffffL)));
        return (bits&3L)==0 ? (int)((bits>>>8)&255) : -1;
    }
    static TreeSpecies proposal(String biome) {
        return switch(biome) {
            case "cold_steppe" -> TreeSpecies.BIRCH;
            case "paramo" -> TreeSpecies.OAK;
            case "semi_desert", "arid_highlands" -> TreeSpecies.ACACIA;
            default -> null;
        };
    }
    public static boolean decorate(WorldGenLevel world,int x0,int z0) {
        if(!(world instanceof WorldGenRegion))return false;
        var cfg=dev.freshgenerator.underground.FreshWorldSettings.of(world);
        if(!cfg.dynamicTreesEnabled())return false;
        long seed=world.getSeed();
        int cx=x0>>4, cz=z0>>4;
        int i=slot(seed,cx,cz);
        boolean ok=false;
        if(i>=0)ok=tryOpenSlot(world,x0,z0,i);
        // Optional >100% population boost for open-biome species (second independent slot roll)
        if(cfg.hasAnySpeciesPopulationOverride()) {
            long bits2=GradientNoise.mix(seed ^ 0x7A13_99C5_41E2_88D3L ^ GradientNoise.mix(((long)cx<<32)|(cz&0xffffffffL)));
            int i2=(bits2&3L)==0 ? (int)((bits2>>>8)&255) : -1;
            if(i2>=0 && i2!=i) {
                int x=x0+(i2&15), z=z0+(i2>>>4);
                int y=world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
                var at=new BlockPos(x,y,z);
                var b=world.getBiome(at).unwrapKey();
                if(b.isPresent() && b.get().identifier().getNamespace().equals("freshgenerator")) {
                    TreeSpecies sp=proposal(b.get().identifier().getPath());
                    int pop=sp==null ? 100 : cfg.speciesPopulationPercent(sp);
                    if(pop>100 && GradientNoise.unit(seed^0x50EC_B005L,x,z)<(pop-100)/100.0) {
                        ok|=DynamicTreeWorldgen.placeSpecies(world,at,sp,false);
                    }
                }
            }
        }
        return ok;
    }
    private static boolean tryOpenSlot(WorldGenLevel world,int x0,int z0,int i) {
        int x=x0+(i&15), z=z0+(i>>>4);
        int y=world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
        var at=new BlockPos(x,y,z);
        var biome=world.getBiome(at).unwrapKey();
        if(biome.isEmpty())return false;
        Identifier id=biome.get().identifier();
        if(!id.getNamespace().equals("freshgenerator"))return false;
        TreeSpecies seed=proposal(id.getPath());
        return seed!=null && DynamicTreeWorldgen.placeSpecies(world,at,seed,false);
    }
}

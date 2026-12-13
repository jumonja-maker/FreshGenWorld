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
        int i=slot(world.getSeed(),x0>>4,z0>>4);
        if(i<0)return false;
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

package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class CherryRenewalTest {
    private final BlockPos soil = new BlockPos(-17,90,15);

    @Test void outwardPruningReleasesOnlyTheAdjacentBudEvenAfterReload() {
        for (var direction : Direction.Plane.HORIZONTAL) {
            var tip = soil.above(6).relative(direction,5);
            var scar = tip.relative(direction);
            var memory = new CrownMemory(24000,12,2,0,74,Set.of(scar),Map.of());
            var restored = CrownMemory.decode(CrownMemory.encode(Map.of(soil.asLong(),memory))).get(soil.asLong());
            assertTrue(LivingCrown.cherryRenewal(TreeSpecies.CHERRY,soil,tip,restored.scars()));
            assertFalse(LivingCrown.cherryRenewal(TreeSpecies.CHERRY,soil,tip.above(),restored.scars()));
            assertFalse(LivingCrown.cherryRenewal(TreeSpecies.CHERRY,soil,tip.relative(direction.getOpposite()),restored.scars()));
            for (var species : TreeSpecies.values()) if (species != TreeSpecies.CHERRY)
                assertFalse(LivingCrown.cherryRenewal(species,soil,tip,restored.scars()));
        }
    }

    @Test void noSpecialRenewalOnTrunkLowWoodOrToppedLimb() {
        var tip = soil.above(7).east(4);
        for (var p : Set.of(soil.above(5),soil.above(5).east(2),soil.above(2).east(4)))
            assertFalse(LivingCrown.cherryRenewal(TreeSpecies.CHERRY,soil,p,Set.of(p.east())));
        assertFalse(LivingCrown.cherryRenewal(TreeSpecies.CHERRY,soil,tip,Set.of()));
        assertFalse(LivingCrown.cherryRenewal(TreeSpecies.CHERRY,soil,tip,Set.of(tip.west())));
        assertFalse(LivingCrown.cherryRenewal(TreeSpecies.CHERRY,soil,tip,Set.of(tip.above())));
        assertFalse(LivingCrown.cherryRenewal(TreeSpecies.CHERRY,soil,tip,Set.of(tip.east(),tip.above())));
        assertFalse(LivingCrown.cherryRenewal(TreeSpecies.CHERRY,soil,tip,Set.of(tip.east(),tip)));
    }
}

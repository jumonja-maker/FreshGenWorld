package dev.freshgenerator.underground;

import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static net.minecraft.world.level.block.state.properties.SpeleothemThickness.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The cave dressing places speleothems with the thickness the game itself gives them (PointedDripstoneBlock): a block
 * whose state the game would recompute on the first neighbour update changes shape in front of the player. */
class CaveDressingTest {
    private static List<SpeleothemThickness> column(int len, boolean merge) {
        List<SpeleothemThickness> out = new ArrayList<>();
        for (int i = 0; i < len; i++) out.add(CaveDressing.thickness(i, len, merge));
        return out;
    }

    @Test void speleothemsTaperFromTheRootToTheTip() {
        assertEquals(List.of(TIP), column(1, false));
        assertEquals(List.of(FRUSTUM, TIP), column(2, false));
        assertEquals(List.of(BASE, FRUSTUM, TIP), column(3, false));
        assertEquals(List.of(BASE, MIDDLE, FRUSTUM, TIP), column(4, false));
        assertEquals(List.of(BASE, MIDDLE, MIDDLE, FRUSTUM, TIP), column(5, false));
    }

    @Test void aColumnMeetsTipToTip() {
        assertEquals(List.of(TIP_MERGE), column(1, true));
        assertEquals(List.of(BASE, FRUSTUM, TIP_MERGE), column(3, true));
    }
}

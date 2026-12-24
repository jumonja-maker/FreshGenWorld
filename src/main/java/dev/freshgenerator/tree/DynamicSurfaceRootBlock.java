package dev.freshgenerator.tree;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Surface & cave-ceiling root anchor. When resting flush on ground (down=true, up=false, non-mangrove),
 * geometry hugs y=0..2r+1 with zero hovering stool gap. When aerial, vertical, mangrove stilt, or
 * cave-ceiling hanging (down=false or up=true), geometry uses the centered 3D cylindrical profile. */
public final class DynamicSurfaceRootBlock extends DynamicBranchBlock {
    public static final IntegerProperty ROOT_RADIUS = IntegerProperty.create("radius", 1, 6);
    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
    private static final VoxelShape[] GROUNDED_CORES = new VoxelShape[7];
    private static final VoxelShape[][][] GROUNDED_SLEEVES = new VoxelShape[7][7][6];
    private static final VoxelShape[][] GROUNDED_UNIFORM = new VoxelShape[7][16];
    static {
        for (int r = 1; r <= 6; r++) {
            int top = Math.min(16, 2 * r + 1);
            GROUNDED_CORES[r] = box(8 - r, 0, 8 - r, 8 + r, top, 8 + r);
            for (int sr = 1; sr <= r; sr++) {
                int a = 8 - sr, b = 8 + sr, n = 8 - r, p = 8 + r;
                int sTop = Math.min(16, 2 * sr + 1);
                GROUNDED_SLEEVES[r][sr][Direction.NORTH.ordinal()] = box(a, 0, 0, b, sTop, n);
                GROUNDED_SLEEVES[r][sr][Direction.SOUTH.ordinal()] = box(a, 0, p, b, sTop, 16);
                GROUNDED_SLEEVES[r][sr][Direction.WEST.ordinal()] = box(0, 0, a, n, sTop, b);
                GROUNDED_SLEEVES[r][sr][Direction.EAST.ordinal()] = box(p, 0, a, 16, sTop, b);
            }
            for (int hm = 0; hm < 16; hm++) {
                if (hm == 0) {
                    GROUNDED_UNIFORM[r][0] = GROUNDED_CORES[r];
                } else {
                    VoxelShape s = GROUNDED_CORES[r];
                    for (int i = 0; i < 4; i++) {
                        if ((hm & (1 << i)) != 0) s = Shapes.joinUnoptimized(s, GROUNDED_SLEEVES[r][r][HORIZONTAL[i].ordinal()], BooleanOp.OR);
                    }
                    GROUNDED_UNIFORM[r][hm] = s.optimize();
                }
            }
        }
    }

    public DynamicSurfaceRootBlock(WoodFamily family, Properties properties) {
        super(family, false, properties);
    }

    public static VoxelShape groundedCoreShape(int r) { return GROUNDED_CORES[r]; }

    private static final ShapeCache TAPERED = new ShapeCache(512);
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        if (family() == WoodFamily.MANGROVE
                || !state.getValue(connection(Direction.DOWN))
                || state.getValue(connection(Direction.UP))) {
            return super.getShape(state, level, pos, ctx);
        }
        int r = radius(state);
        int hm = 0;
        for (int i = 0; i < 4; i++) if (state.getValue(connection(HORIZONTAL[i]))) hm |= 1 << i;
        if (hm == 0 || r == 1 || !(level instanceof Level)) return GROUNDED_UNIFORM[r][hm];
        return TAPERED.shape(level,pos,r,hm,GROUNDED_CORES,GROUNDED_SLEEVES,null,GROUNDED_UNIFORM,HORIZONTAL);
    }
}

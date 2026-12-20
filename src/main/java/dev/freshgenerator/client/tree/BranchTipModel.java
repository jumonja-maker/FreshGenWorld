package dev.freshgenerator.client.tree;

import dev.freshgenerator.tree.DynamicBranchBlock;
import dev.freshgenerator.tree.DynamicSurfaceRootBlock;
import dev.freshgenerator.tree.WoodFamily;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadTransform;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** A thin terminal with a leaf directly on top. The leaf is not a wood edge.
 * Read it from this mesh's section snapshot, not from the live client level. */
final class BranchTipModel extends WrapperBlockStateModel {
    private final WoodFamily family;
    private static final QuadTransform TIP = quad -> {
        Direction face = quad.nominalFace();
        float topY = face == Direction.UP ? 0.999f : 1f;
        boolean horizontal = face != null && face.getAxis().isHorizontal();
        for (int i = 0; i < 4; i++) {
            if (quad.y(i) == 9f / 16f) {
                if (horizontal) {
                    float xi = quad.x(i), zi = quad.z(i);
                    for (int j = 0; j < 4; j++) {
                        if (j != i && quad.y(j) == 7f / 16f && quad.x(j) == xi && quad.z(j) == zi) {
                            float vLow = quad.v(j);
                            float vHigh = quad.v(i);
                            quad.uv(i, quad.u(i), vLow + (vHigh - vLow) * 4.45f);
                            break;
                        }
                    }
                }
                quad.pos(i, quad.x(i), topY, quad.z(i));
            }
        }
        return true;
    };
    private record Key(Object geometry,boolean leaf) {}

    private BranchTipModel(BlockStateModel model,WoodFamily family) {
        super(model);
        this.family=family;
    }

    static void register() {
        ModelLoadingPlugin.register(context -> context.modifyBlockModelAfterBake().register((model,ctx) -> {
            BlockState s=ctx.state();
            if(model==null || !(s.getBlock() instanceof DynamicBranchBlock b)
                    || b instanceof DynamicSurfaceRootBlock
                    || DynamicBranchBlock.radius(s)!=1)return model;
            for(Direction d:Direction.values())
                if(s.getValue(DynamicBranchBlock.connection(d))!=(d==Direction.DOWN))return model;
            return new BranchTipModel(model,b.family());
        }));
    }

    private boolean hasLeaf(BlockAndTintGetter level,BlockPos pos) {
        BlockPos top=pos.above();
        BlockState leaf=level.getBlockState(top);
        boolean matching=leaf.is(family.leaves()) || family==WoodFamily.AZALEA && leaf.is(Blocks.FLOWERING_AZALEA_LEAVES)
                || family==WoodFamily.POPLAR && (leaf.is(Blocks.ORANGE_POPLAR_LEAVES) || leaf.is(Blocks.RED_POPLAR_LEAVES));
        if(!matching || leaf.getValue(LeavesBlock.PERSISTENT) || leaf.getValue(LeavesBlock.DISTANCE)!=1)return false;
        // A shared leaf on a neighbouring stem is not an unambiguous continuation.
        // Stay inside the section snapshot's one-cell halo, also at vertical seams.
        for(Direction side:Direction.Plane.HORIZONTAL){
            BlockState support=level.getBlockState(top.relative(side));
            if(support.getBlock() instanceof DynamicBranchBlock || support.is(BlockTags.PREVENTS_NEARBY_LEAF_DECAY))
                return false;
        }
        return true;
    }

    @Override public Object createGeometryKey(BlockAndTintGetter level,BlockPos pos,BlockState s,RandomSource random) {
        Object base=super.createGeometryKey(level,pos,s,random);
        return base==null ? null : new Key(base,hasLeaf(level,pos));
    }

    @Override public void emitQuads(QuadEmitter out,BlockAndTintGetter level,BlockPos pos,BlockState s,
                                    RandomSource random,Predicate<Direction> cull) {
        if(!hasLeaf(level,pos)) {
            super.emitQuads(out,level,pos,s,random,cull);
            return;
        }
        out.pushTransform(TIP);
        try {
            super.emitQuads(out,level,pos,s,random,cull);
        } finally {
            out.popTransform();
        }
    }
}

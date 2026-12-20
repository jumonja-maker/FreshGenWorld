package dev.freshgenerator.village;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** FG-07. Placement and final conversion see different columns. Only the final
 * pass may decline a pending spawn, and it must never inspect a neighbour. */
class VillageResidentsTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    private static CompoundTag guard() {
        var tag = new CompoundTag();
        tag.putString("id", "minecraft:iron_golem");
        var pos = new ListTag();
        for (double v : new double[]{2.5, 65, 2.5}) pos.add(DoubleTag.valueOf(v));
        tag.put("Pos", pos);
        return tag;
    }

    // A solid wall everywhere except for one optional 2 x 2 x 3 recess.
    private static BlockGetter room(int corner) {
        return (BlockGetter) Proxy.newProxyInstance(BlockGetter.class.getClassLoader(), new Class<?>[]{BlockGetter.class},
                (proxy, method, args) -> {
                    if (!method.getName().equals("getBlockState")) throw new AssertionError(method.getName());
                    BlockPos p = (BlockPos) args[0];
                    assertEquals(0, p.getX() >> 4);
                    assertEquals(0, p.getZ() >> 4);
                    boolean open = p.getX() >= corner && p.getX() < corner + 2 && p.getZ() >= corner
                            && p.getZ() < corner + 2 && p.getY() >= 64 && p.getY() <= 66;
                    return (open ? Blocks.AIR : Blocks.STONE).defaultBlockState();
                });
    }

    @Test void blockedSpawnDeclinedOnlyAtFinalPassAndOnlyForPendingTags() {
        var chunk = new ChunkPos(0, 0);
        var untouched = guard();
        var tags = new ArrayList<>(List.of(untouched, guard(), guard()));
        VillageResidents.seat(room(32), chunk, tags, 1, false);
        assertEquals(3, tags.size());
        VillageResidents.seat(room(32), chunk, tags, 0, true);
        assertEquals(1, tags.size());
        assertSame(untouched, tags.getFirst());
        assertEquals(guard(), untouched);
    }

    @Test void finalPassTriesTheFarCornerBeforeDecliningAVillager() {
        var chunk = new ChunkPos(0, 0);
        var resident = guard();
        resident.putString("id", "minecraft:villager");
        var tags = new ArrayList<>(List.of(resident));
        VillageResidents.seat(room(2), chunk, tags, 0, false);
        VillageResidents.seat(room(14), chunk, tags, 0, true);
        assertSame(resident, tags.getFirst());
        var pos = resident.getListOrEmpty("Pos");
        assertEquals(14.5, pos.getDoubleOr(0, -1));
        assertEquals(64.0, pos.getDoubleOr(1, -1));
        assertEquals(14.5, pos.getDoubleOr(2, -1));
    }

    @Test void laterObstructionMovesOneGuardToOnlyFreeFootprintInChunk() {
        var chunk = new ChunkPos(0, 0);
        var tags = new ArrayList<>(List.of(guard(), guard()));
        VillageResidents.seat(room(2), chunk, tags, 0, false);
        assertEquals(3.0, tags.getFirst().getListOrEmpty("Pos").getDoubleOr(0, -1));
        VillageResidents.seat(room(14), chunk, tags, 0, true);
        assertEquals(1, tags.size());
        var pos = tags.getFirst().getListOrEmpty("Pos");
        assertEquals(15.0, pos.getDoubleOr(0, -1));
        assertEquals(64.0, pos.getDoubleOr(1, -1));
        assertEquals(15.0, pos.getDoubleOr(2, -1));
        VillageResidents.seat(room(32), chunk, tags, 0, true);
        assertEquals(1, tags.size(), "the consumed marker cannot trigger a second placement");
    }
}

package dev.freshgenerator.underground;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrackingIceBlock;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IceDecorTest {
    static PalettedContainerFactory factory;
    static net.minecraft.core.Holder<Biome> nativeIce, plain;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var vanilla = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.BIOME);
        plain = biomes.register(Biomes.PLAINS, vanilla.getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        nativeIce = biomes.register(CaveBiomes.ICE_CAVES, vanilla.getOrThrow(CaveBiomes.ICE_CAVES).value(), RegistrationInfo.BUILT_IN);
        biomes.freeze();
        factory = PalettedContainerFactory.create(biomes);
    }

    @Test void singleDeepBlockBetweenQuartSamplesStillReceivesIceDecoration() {
        var chunk = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, LevelHeightAccessor.create(0, 16), factory, null);
        chunk.getSection(0).fillBiome((x,y,z) -> x == 3 && y == 7 && z == 11 ? nativeIce : plain, 0, 0, 0);
        var sections = IceDecor.iceSections(chunk);
        assertNotNull(sections, "native deep tier must activate decoration without an upper tier or any icy quart corner");
        var ice = new IceDecor(null, chunk, 0, 0, List.of(), List.of(), 42, sections);
        assertEquals(CaveDecor.ICE, ice.kind(3, 7, 11));
        assertEquals(CaveDecor.NONE, ice.kind(2, 7, 11));
        assertEquals(8, ice.splitAboveDeep(3, 11));
        assertTrue(ice.splitAboveDeep(2, 11) < 0);
    }

    @Test void denseOreSupportsFaultWallsAndOnlyTheRimCanOpenOntoAFlatLedge() {
        var world = new CaveWaterLakesTest.World();
        var level = world.level();
        assertTrue(IceDecor.faultSide(level, BlockPos.ZERO, Blocks.GOLD_ORE.defaultBlockState(), false));
        assertTrue(IceDecor.faultSide(level, BlockPos.ZERO, Blocks.AIR.defaultBlockState(), true));
        assertFalse(IceDecor.faultSide(level, BlockPos.ZERO, Blocks.AIR.defaultBlockState(), false));
        assertFalse(IceDecor.faultSide(level, BlockPos.ZERO, Blocks.WATER.defaultBlockState(), true));
        assertFalse(IceDecor.faultSide(level, BlockPos.ZERO, Blocks.GRAVEL.defaultBlockState(), false));
    }

    @Test void attachedRootAndThicknessForEveryLength() {
        for (int len = 1; len <= 5; len++) for (int i = 0; i < len; i++) {
            BlockState s = IceDecor.icicleState(i, len);
            assertEquals(i == 0, s.getValue(BlockStateProperties.ATTACHED));
            assertEquals(Direction.DOWN, s.getValue(SpeleothemBlock.TIP_DIRECTION));
            assertFalse(s.getValue(SpeleothemBlock.WATERLOGGED));
            assertEquals(i == len - 1 ? SpeleothemThickness.TIP : i == len - 2 ? SpeleothemThickness.FRUSTUM
                    : i == 0 ? SpeleothemThickness.BASE : SpeleothemThickness.MIDDLE, s.getValue(SpeleothemBlock.THICKNESS));
        }
    }

    @Test void waterBelowTheNativeCrevasseStaysLiquidAtDistancesOneThroughEight() {
        var world = new CaveWaterLakesTest.World();
        var level = world.level();
        var p = new BlockPos.MutableBlockPos();
        world.extra.put(new BlockPos(1, 12, 4), IceDecor.bridge());
        for (int y = 4; y < 12; y++) assertTrue(IceDecor.brittleAbove(level, 1, y, 4, p));
        assertFalse(IceDecor.brittleAbove(level, 1, 3, 4, p));
        assertFalse(IceDecor.brittleAbove(level, 2, 8, 4, p));
    }

    /** Two storeys, with a solid two-block diaphragm at Y19..20 and a lower landing at Y2. A single chunk of
     * real palettes repeats in the surrounding test region; an out-of-chunk write always fails. */
    @Test void bridgesHaveARealDropAndAnExposedCrustOverASnowCushion() {
        checkDiaphragm(true);
    }

    @Test void iceAddedByALakeCannotBeDrilledThroughIntoItsOriginalFloor() {
        checkDiaphragm(false);
    }

    private static void checkDiaphragm(boolean originalLid) {
        int minY = -16, height = 64;
        var chunk = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, LevelHeightAccessor.create(minY, height), factory, null);
        var p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < chunk.getSectionsCount(); i++)
            chunk.getSection(i).fillBiome((x,y,z) -> nativeIce, 0, minY + 16 * i, 0);
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) for (int y = minY; y < minY + height; y++)
            if (y <= 2 || y == 19 || originalLid && y == 20 || y >= 33)
                chunk.setBlockState(p.set(x, y, z), Blocks.PACKED_ICE.defaultBlockState(), 2);
        var original = CaveVoids.snap(chunk);
        // Same final materials in both runs. Only the original air/rock geometry differs.
        for (int z=0; z<16; z++) for (int x=0; x<16; x++)
            chunk.setBlockState(p.set(x,20,z),Blocks.ICE.defaultBlockState(),2);
        WorldGenLevel level = level(chunk);
        int[] surface = new int[256];
        Arrays.fill(surface, 45);
        var ice = new IceDecor(level, chunk, 0, 0, List.of(), List.of(), 42, IceDecor.iceSections(chunk));
        ice.galleries(surface, null, original);
        int bridges = 0;
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            var crust = chunk.getBlockState(p.set(x, 20, z));
            if (!originalLid) {
                assertFalse(crust.isAir() || crust.is(Blocks.BRITTLE_ICE));
                assertFalse(chunk.getBlockState(p.set(x,19,z)).isAir());
                continue;
            }
            if (!crust.is(Blocks.BRITTLE_ICE)) continue;
            bridges++;
            assertEquals(0, crust.getValue(CrackingIceBlock.AGE));
            assertTrue(chunk.getBlockState(p.set(x, 21, z)).isAir());
            assertTrue(chunk.getBlockState(p.set(x, 19, z)).isAir());
            assertTrue(chunk.getBlockState(p.set(x, 3, z)).is(Blocks.SNOW_BLOCK));
            assertTrue(chunk.getBlockState(p.set(x, 4, z)).is(Blocks.POWDER_SNOW));
        }
        if (originalLid) assertTrue(bridges >= 2);
    }

    private static WorldGenLevel level(ProtoChunk chunk) {
        return (WorldGenLevel) Proxy.newProxyInstance(IceDecorTest.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMinY" -> chunk.getMinY();
                    case "getHeight" -> chunk.getHeight();
                    case "getChunk" -> chunk;
                    case "getBlockState" -> chunk.getBlockState((BlockPos) args[0]);
                    case "getBrightness" -> 0;
                    case "setBlock" -> {
                        var pos = (BlockPos) args[0];
                        assertTrue(pos.getX() >= 0 && pos.getX() < 16 && pos.getZ() >= 0 && pos.getZ() < 16);
                        chunk.setBlockState(pos, (BlockState) args[1], 2);
                        yield true;
                    }
                    default -> throw new AssertionError(method.getName());
                });
    }

    @Test void cathedralFloeHasAnAnchoredRibAndCrystalsOnMultipleFaces() {
        var chunk = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, LevelHeightAccessor.create(-16, 32), factory, null);
        for (int i = 0; i < chunk.getSectionsCount(); i++)
            chunk.getSection(i).fillBiome((x,y,z) -> nativeIce, 0, 16 * i - 16, 0);
        BlockPos root = new BlockPos(8, -6, 8);
        chunk.setBlockState(root.below(), Blocks.BLUE_ICE.defaultBlockState(), 2);
        var level = level(chunk);
        var ice = new IceDecor(level, chunk, 0, 0, List.of(), List.of(), 42, IceDecor.iceSections(chunk));
        ice.crystal(root.getX(), root.getY(), root.getZ(), true);
        assertTrue(chunk.getBlockState(root).is(Blocks.BLUE_ICE));
        var faces = java.util.EnumSet.noneOf(Direction.class);
        int rib = 0;
        for (var pos : BlockPos.betweenClosed(root.offset(-3, 0, -3), root.offset(3, 5, 3))) {
            var state = chunk.getBlockState(pos);
            if (state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE)) rib++;
            if (!state.is(Blocks.ICE_CRYSTAL)) continue;
            var face = state.getValue(BlockStateProperties.FACING);
            faces.add(face);
            var support = pos.relative(face.getOpposite());
            assertTrue(chunk.getBlockState(support).isFaceSturdy(level, support, face));
            assertFalse(state.getValue(BlockStateProperties.WATERLOGGED));
        }
        assertTrue(rib >= 4);
        assertTrue(faces.size() >= 2);
    }

    @Test void sourceFromAnAdjacentBiomeCannotFlowIntoTheThermalHalo() {
        var crater = new IceLavaCraters.Crater(-17510, -56, -414, 6.0);
        // Seed 42. On the previous candidate a spring in alpine heath fed 19 water blocks into the halo.
        assertFalse(crater.containsThermal(-17525, -46, -434));
        assertTrue(IceCraterDecor.springNear(List.of(crater), -17525, -46, -434));
        assertFalse(IceCraterDecor.springNear(List.of(crater), -17555, -46, -434));
        assertFalse(IceCraterDecor.springNear(List.of(crater), -17525, -16, -434));
    }

    @Test void craterIsSealedAcrossFourChunksInBothOrdersAndAvoidsStructures() {
        var c = new IceLavaCraters.Crater(15, -43, -1, 5.8);
        var a = new CaveWaterLakesTest.World();
        var b = new CaveWaterLakesTest.World();
        for (int z = -16; z < 16; z++) for (int x = 0; x < 32; x++) {
            var cold = new BlockPos(x, c.y() + 1, z);
            a.extra.put(cold, Blocks.PACKED_ICE.defaultBlockState());
            b.extra.put(cold, Blocks.PACKED_ICE.defaultBlockState());
        }
        int[][] order = {{0,-16},{16,-16},{0,0},{16,0}};
        for (int i = 0; i < order.length; i++) {
            IceCraterDecor.dress(a.level(), order[i][0], order[i][1], 51, List.of(c), List.of());
            int[] back = order[order.length - i - 1];
            IceCraterDecor.dress(b.level(), back[0], back[1], 51, List.of(c), List.of());
        }
        assertEquals(a.changed, b.changed);
        int lava = 0;
        for (var e : a.changed.entrySet()) if (e.getValue().is(Blocks.LAVA)) {
            lava++;
            for (Direction side : Direction.values()) if (side != Direction.UP) {
                var adjacent = a.get(e.getKey().relative(side));
                assertTrue(adjacent.is(Blocks.LAVA) || adjacent.isSolid(), "unsealed at " + e.getKey() + " " + side);
            }
        }
        assertTrue(lava > 100);
        for (var p : a.extra.keySet()) if (c.containsThermal(p.getX(), p.getY(), p.getZ()))
            assertFalse(a.get(p).is(Blocks.PACKED_ICE), () -> "ice in halo " + p);
        var shaft = List.of(new BoundingBox(18, -48, -6, 21, -36, -2));
        var protectedWorld = new CaveWaterLakesTest.World();
        for (int[] q : order) IceCraterDecor.dress(protectedWorld.level(), q[0], q[1], 51, List.of(c), shaft);
        assertTrue(protectedWorld.changed.isEmpty());
    }

    /** Regression test for seed -849201753 (-1922, -55, 5898): step-7 sculk or amethyst placed in chunk B
     * after chunk A runs must NEVER cause clearBowl to abort chunk B and leave lava touching packed_ice! */
    @Test void step7SculkAndAmethystAcrossChunkBorderNeverGuillotineCrater() {
        var c = new IceLavaCraters.Crater(15, -43, 4, 5.8);
        var w = new CaveWaterLakesTest.World();
        for (int z = -16; z < 16; z++) for (int x = 0; x < 32; x++) {
            w.extra.put(new BlockPos(x, c.y(), z), Blocks.PACKED_ICE.defaultBlockState());
            w.extra.put(new BlockPos(x, c.y() + 1, z), Blocks.PACKED_ICE.defaultBlockState());
        }
        // Chunk A runs first (x=0..15).
        IceCraterDecor.dress(w.level(), 0, 0, 77, List.of(c), List.of());
        // Step-7 deep_dark sculk_patch & amethyst geode run in Chunk B (x=16..31) right on the border!
        w.extra.put(new BlockPos(16, c.y(), 4), Blocks.SCULK.defaultBlockState());
        w.extra.put(new BlockPos(16, c.y() - 1, 5), Blocks.SCULK_CATALYST.defaultBlockState());
        w.extra.put(new BlockPos(17, c.y(), 3), Blocks.AMETHYST_BLOCK.defaultBlockState());
        // Chunk B runs second.
        IceCraterDecor.dress(w.level(), 16, 0, 77, List.of(c), List.of());
        IceCraterDecor.dress(w.level(), 0, -16, 77, List.of(c), List.of());
        IceCraterDecor.dress(w.level(), 16, -16, 77, List.of(c), List.of());
        // Every lava block in BOTH chunks must be sealed and >= 13 blocks away from every packed_ice block!
        int lava = 0;
        for (var e : w.changed.entrySet()) if (e.getValue().is(Blocks.LAVA)) {
            lava++;
            for (Direction d : Direction.values()) if (d != Direction.UP) {
                var adj = w.get(e.getKey().relative(d));
                assertFalse(adj.is(Blocks.PACKED_ICE), "lava touches packed_ice at " + e.getKey());
                assertTrue(adj.is(Blocks.LAVA) || adj.isSolid(), "unsealed lava at " + e.getKey());
            }
        }
        assertTrue(lava > 100);
        for (var pos : w.extra.keySet()) if (c.containsThermal(pos.getX(), pos.getY(), pos.getZ()))
            assertFalse(w.get(pos).is(Blocks.PACKED_ICE), "unmelted packed_ice inside thermal halo at " + pos);
    }
}

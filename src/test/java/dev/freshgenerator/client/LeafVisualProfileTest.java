package dev.freshgenerator.client;

import dev.freshgenerator.core.climate.LeafAerodynamics;
import net.minecraft.SharedConstants;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;

import javax.imageio.ImageIO;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

class LeafVisualProfileTest {
    @BeforeAll static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void fourteenNaturalLeafTypesUseNativeTintsOrTheirOwnPalette() {
        var colors = BlockColors.createDefault();
        var rng = new SplittableRandom(2345234);
        var blocks = new HashSet<>();
        var holder = new Scene(Blocks.AIR.defaultBlockState());
        for (var p : LeafVisualProfile.values()) {
            var state = p.block.defaultBlockState();
            assertTrue(blocks.add(p.block));
            assertSame(p, LeafVisualProfile.natural(state));
            assertNull(LeafVisualProfile.natural(state.setValue(LeavesBlock.PERSISTENT, true)));
            assertNull(LeafVisualProfile.natural(state.setValue(LeavesBlock.WATERLOGGED, true)));
            Set<Integer> observed = new HashSet<>();
            for (int i = 0; i < 150; i++) {
                int tint = p.tint(colors, holder, state, BlockPos.ZERO, p.shape(rng.nextDouble()), true, rng, true);
                assertEquals(255, tint >>> 24);
                observed.add(tint & 0xffffff);
            }
            switch (p) {
                case BIRCH -> assertEquals(Set.of(0x80a755), observed);
                case SPRUCE -> {
                    assertEquals(Set.of(0x619961, 0x7d834e), observed);
                    assertEquals(LeafVisualProfile.Shape.NEEDLE, p.shape(0));
                    assertEquals(LeafAerodynamics.Profile.CONIFER_NEEDLE, p.physics);
                }
                case FLOWERING_AZALEA -> assertEquals(Set.of(0xd978c6, 0x70922d), observed);
                case AZALEA -> assertEquals(Set.of(0x70922d), observed);
                case CHERRY -> assertTrue(observed.contains(0xf7b9dc));
                case PALE_OAK -> assertTrue(observed.contains(0x626660));
                case RED_POPLAR -> assertTrue(observed.contains(0xd43c2f));
                case ORANGE_POPLAR -> assertTrue(observed.contains(0xed7d1a));
                case YELLOW_POPLAR -> assertTrue(observed.contains(0xffc424));
                default -> assertEquals(Set.of(0x335522), observed);
            }
        }
        assertEquals(14, blocks.size());
        assertNull(LeafVisualProfile.of(Blocks.DIRT));
    }

    @Test void textureMasksAreValidAndNeedleIsSingleAndThin() throws Exception {
        for (var shape : LeafVisualProfile.Shape.values()) {
            var file = Path.of("src/main/resources/assets/freshgenerator/textures/particle", shape.id.getPath() + ".png");
            var image = ImageIO.read(file.toFile());
            assertEquals(16, image.getWidth());
            assertEquals(16, image.getHeight());
            int opaque = 0;
            for (int y = 0; y < 16; y++) {
                int pixels = 0;
                for (int x = 0; x < 16; x++) if (image.getRGB(x, y) < 0) pixels++;
                opaque += pixels;
                if (shape == LeafVisualProfile.Shape.NEEDLE) assertTrue(pixels <= 2);
            }
            assertTrue(opaque >= 14 && opaque < 128);
        }
    }

    @Test void oneQuadTurnedToTheCameraFromEitherSide() {
        var random = new SplittableRandom(233809);
        var camera = new Vector3f(0, 0, 1);
        for (int i = 0; i < 500; i++) {
            var q = new Quaternionf().rotationXYZ(6 * random.nextFloat(), 6 * random.nextFloat(), 6 * random.nextFloat());
            var right = q.transform(new Vector3f(1, 0, 0));
            boolean back = AerodynamicLeafParticle.faceCamera(q, 0, 0, -1);
            assertTrue(q.transform(new Vector3f(0, 0, 1)).dot(camera) >= -1e-5f);
            assertEquals(back ? -1 : 1, right.dot(q.transform(new Vector3f(1, 0, 0))), 1e-5);
        }
    }

    @Test void waterloggedSlabsAndStepsRespectTheirActualSupport() {
        var slab = Blocks.STONE_SLAB.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true);
        assertFalse(landsInWater(slab.setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP), .5));
        assertTrue(landsInWater(slab.setValue(BlockStateProperties.SLAB_TYPE, SlabType.BOTTOM), .5));
        var stairs = Blocks.STONE_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(BlockStateProperties.WATERLOGGED, true);
        assertFalse(landsInWater(stairs, .25));
        assertTrue(landsInWater(stairs, .75));
        assertTrue(landsInWater(Blocks.WATER.defaultBlockState(), .5));
        assertFalse(landsInWater(Blocks.DIRT.defaultBlockState(), .5));
    }

    private static boolean landsInWater(BlockState state, double z) {
        var scene = new Scene(state);
        var hit = RainTrace.clip(scene, new Vec3(.5, 1.1, z), new Vec3(.5, .01, z));
        assertEquals(HitResult.Type.BLOCK, hit.getType());
        return AerodynamicLeafParticle.waterSurface(scene, hit);
    }

    private record Scene(BlockState block) implements BlockAndTintGetter {
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public BlockState getBlockState(BlockPos pos) {
            return pos.equals(BlockPos.ZERO) ? block : Blocks.AIR.defaultBlockState();
        }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getMinY() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public int getBlockTint(BlockPos pos, ColorResolver resolver) { return 0x335522; }
        @Override public CardinalLighting cardinalLighting() { throw new UnsupportedOperationException(); }
        @Override public LevelLightEngine getLightEngine() { throw new UnsupportedOperationException(); }
    }

    @Test void refreshBudgetChangesOnlySamplingLatency() {
        assertEquals(6000, LeafFallEngine.limit(ParticleStatus.ALL));
        assertEquals(2000, LeafFallEngine.limit(ParticleStatus.DECREASED));
        assertEquals(0, LeafFallEngine.limit(ParticleStatus.MINIMAL));
        for (int center : new int[]{-20004, -1, 0, 100, 20_000_001}) {
            assertEquals(experiment(55, center), experiment(72, center));
        }
    }

    @Test void longRangeCanopyMemoryRetains1000BlockUpwindForestsAndPrunesBeyond1600() {
        var mem = new LongRangeCanopyMemory();
        mem.record(0, 0, LeafVisualProfile.CHERRY, 0xfff7b9dc, LeafVisualProfile.BIRCH, 0xff80a755, 0.75f, 0.65f, 96);
        mem.record(62, 0, LeafVisualProfile.RED_POPLAR, 0xffd43c2f, null, 0, 1.0f, 0.55f, 88); // 992 blocks away!
        var found = mem.lookupNear(992, 0);
        assertNotNull(found);
        assertEquals(LeafVisualProfile.RED_POPLAR, found.primary());
        assertEquals(0xffd43c2f, found.primaryTint());
        assertEquals(88, found.meanTopY());
        // Survives pruning around player at (0, 0) since 992 < 1,664 blocks
        mem.pruneFar(0, 0);
        assertNotNull(mem.lookupNear(992, 0));
    }

    private static int experiment(int probes, int center) {
        double[] rates = new double[LeafFallEngine.AREA];
        var random = new SplittableRandom(810571);
        var profiles = LeafAerodynamics.Profile.values();
        int slot = 0, emitted = 0;
        for (int tick = 0; tick < 500; tick++) {
            for (int n = 0; n < probes; n++) {
                slot = LeafFallEngine.nextSlot(slot);
                int x = LeafFallEngine.coordinate(center, slot % LeafFallEngine.WIDTH);
                assertTrue(Math.abs(center - x) <= LeafFallEngine.RADIUS);
                rates[slot] = profiles[Math.floorMod(x, profiles.length)].rate(4, .2, 0, 1);
            }
            if (tick < 24) continue;
            double total = 0;
            for (double rate : rates) {
                assertTrue(rate > 0);
                total += rate;
            }
            emitted += LeafAerodynamics.arrivals(total / 20, random);
        }
        assertTrue(emitted > 50);
        return emitted;
    }

    @Test void particleAtlasKeyAndNullTintGuard() throws Exception {
        // Guard against AtlasIds.PARTICLES vs TextureAtlas.LOCATION_PARTICLES crash (C1).
        var shapeFields = referencedFields(LeafVisualProfile.Shape.class, "sprite");
        assertTrue(shapeFields.contains("net/minecraft/data/AtlasIds.PARTICLES"),
                "LeafVisualProfile.Shape.sprite must look up AtlasIds.PARTICLES, found: " + shapeFields);
        assertFalse(shapeFields.contains("net/minecraft/client/renderer/texture/TextureAtlas.LOCATION_PARTICLES"),
                "TextureAtlas.LOCATION_PARTICLES throws IllegalArgumentException in AtlasManager.getAtlasOrThrow");

        // Empty BlockColors has no tint source registered; tint() must fall back cleanly instead of throwing NPE.
        int fallback = LeafVisualProfile.OAK.tint(new BlockColors(), new Scene(Blocks.AIR.defaultBlockState()),
                Blocks.OAK_LEAVES.defaultBlockState(), BlockPos.ZERO, LeafVisualProfile.Shape.BROAD,
                false, new SplittableRandom(7), true);
        assertEquals(0xff48b518, fallback);

        // AerodynamicLeafParticle must override getLightCoords so 120 FPS extraction reads cached tick light.
        var lightMethod = AerodynamicLeafParticle.class.getDeclaredMethod("getLightCoords", float.class);
        assertEquals(AerodynamicLeafParticle.class, lightMethod.getDeclaringClass());
    }

    private static Set<String> referencedFields(Class<?> cls, String methodName) throws Exception {
        var node = new ClassNode();
        String path = "/" + cls.getName().replace('.', '/') + ".class";
        try (var stream = cls.getResourceAsStream(path)) {
            assertNotNull(stream, "Missing class resource " + path);
            new ClassReader(stream).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        Set<String> refs = new HashSet<>();
        for (var m : node.methods) {
            if (!m.name.equals(methodName)) continue;
            for (var insn : m.instructions) {
                if (insn instanceof FieldInsnNode f) refs.add(f.owner + "." + f.name);
            }
        }
        return refs;
    }
}

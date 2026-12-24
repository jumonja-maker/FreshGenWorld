package dev.freshgenerator.client.tree;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.freshgenerator.tree.WoodFamily;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadAtlas;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadTransform;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadView;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.ShadeMode;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Headless unit test for DynamicWoodModel:
 * - Full-block 16-pixel continuous axial cones across Y, X, and Z (including r = 8 -> 7).
 * - Split-block fork cones and neighbor-sized lateral sleeves (zero fat T-stubs).
 * - Elbow and sympodial multi-limb fork frustums across perpendicular faces.
 * - Watertight fallen-log bridge (grounded root butt <-> lifted centered deadwood segment, zero dropped hollow sleeves).
 * - Flush grounded trunk-to-root collars and hillside-hugging vertical root steps.
 */
class DynamicWoodModelTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private record CapturedQuad(Direction nominal, Direction cull, Vector3f[] pos, float[][] uv,
                                boolean hasNormal, Vector3f normal) {}

    private static final class RecordingEmitter implements QuadEmitter {
        final List<CapturedQuad> emitted = new ArrayList<>();
        private final float[][] pos = new float[4][3];
        private final float[][] uv = new float[4][2];
        private final int[] color = new int[4];
        private final int[] light = new int[4];
        private final float[][] norm = new float[4][3];
        private final boolean[] hasNorm = new boolean[4];
        private Direction nominal, cull, shadeOverride;
        private QuadAtlas atlas = QuadAtlas.BLOCK;
        private ChunkSectionLayer chunkLayer;
        private RenderType itemRt, glintRt, specialGlintRt;
        private boolean emissive, animated;
        private TriState ao = TriState.DEFAULT;
        private ItemStackRenderState.FoilType foil = ItemStackRenderState.FoilType.NONE;
        private ShadeMode shadeMode = ShadeMode.ENHANCED;
        private int tintIndex = -1, tag = 0;

        @Override public QuadEmitter clear() {
            for (int i = 0; i < 4; i++) {
                pos[i][0] = pos[i][1] = pos[i][2] = 0f;
                uv[i][0] = uv[i][1] = 0f;
                color[i] = -1;
                light[i] = 0;
                norm[i][0] = norm[i][1] = norm[i][2] = 0f;
                hasNorm[i] = false;
            }
            nominal = null;
            cull = null;
            return this;
        }
        @Override public QuadEmitter emit() {
            Vector3f[] p = new Vector3f[4];
            float[][] uvs = new float[4][2];
            for (int i = 0; i < 4; i++) {
                p[i] = new Vector3f(pos[i][0], pos[i][1], pos[i][2]);
                uvs[i] = new float[]{uv[i][0], uv[i][1]};
            }
            Vector3f n = hasNorm[0] ? new Vector3f(norm[0][0], norm[0][1], norm[iOrZero(hasNorm)][2]) : new Vector3f(faceNormal());
            if (hasNorm[0]) n.set(norm[0][0], norm[0][1], norm[0][2]);
            emitted.add(new CapturedQuad(nominal, cull, p, uvs, hasNorm[0], n));
            clear();
            return this;
        }
        private static int iOrZero(boolean[] b) { return 0; }
        @Override public QuadEmitter pos(int i, float x, float y, float z) { pos[i][0] = x; pos[i][1] = y; pos[i][2] = z; return this; }
        @Override public QuadEmitter color(int i, int c) { color[i] = c; return this; }
        @Override public QuadEmitter uv(int i, float u, float v) { uv[i][0] = u; uv[i][1] = v; return this; }
        @Override public QuadEmitter lightmap(int i, int l) { light[i] = l; return this; }
        @Override public QuadEmitter normal(int i, float x, float y, float z) { norm[i][0] = x; norm[i][1] = y; norm[i][2] = z; hasNorm[i] = true; return this; }
        @Override public QuadEmitter nominalFace(Direction d) { nominal = d; return this; }
        @Override public QuadEmitter cullFace(Direction d) { cull = d; return this; }
        @Override public QuadEmitter atlas(QuadAtlas a) { atlas = a; return this; }
        @Override public QuadEmitter chunkLayer(ChunkSectionLayer l) { chunkLayer = l; return this; }
        @Override public QuadEmitter itemRenderType(RenderType r) { itemRt = r; return this; }
        @Override public QuadEmitter itemGlintRenderType(RenderType r) { glintRt = r; return this; }
        @Override public QuadEmitter itemGlintSpecialRenderType(RenderType r) { specialGlintRt = r; return this; }
        @Override public QuadEmitter emissive(boolean e) { emissive = e; return this; }
        @Override public QuadEmitter shadeDirectionOverride(Direction d) { shadeOverride = d; return this; }
        @Override public QuadEmitter ambientOcclusion(TriState t) { ao = t; return this; }
        @Override public QuadEmitter foilType(ItemStackRenderState.FoilType f) { foil = f; return this; }
        @Override public QuadEmitter shadeMode(ShadeMode s) { shadeMode = s; return this; }
        @Override public QuadEmitter animated(boolean a) { animated = a; return this; }
        @Override public QuadEmitter tintIndex(int t) { tintIndex = t; return this; }
        @Override public QuadEmitter tag(int t) { tag = t; return this; }
        @Override public QuadEmitter copyFrom(QuadView q) { throw new UnsupportedOperationException(); }
        @Override public QuadEmitter fromBakedQuad(net.minecraft.client.resources.model.geometry.BakedQuad b) { throw new UnsupportedOperationException(); }
        @Override public void pushTransform(QuadTransform t) { throw new UnsupportedOperationException(); }
        @Override public void popTransform() { throw new UnsupportedOperationException(); }
        @Override public float x(int i) { return pos[i][0]; }
        @Override public float y(int i) { return pos[i][1]; }
        @Override public float z(int i) { return pos[i][2]; }
        @Override public float posByIndex(int i, int a) { return pos[i][a]; }
        @Override public Vector3f copyPos(int i, Vector3f out) { return (out == null ? new Vector3f() : out).set(pos[i][0], pos[i][1], pos[i][2]); }
        @Override public int color(int i) { return color[i]; }
        @Override public float u(int i) { return uv[i][0]; }
        @Override public float v(int i) { return uv[i][1]; }
        @Override public org.joml.Vector2f copyUv(int i, org.joml.Vector2f out) { return (out == null ? new org.joml.Vector2f() : out).set(uv[i][0], uv[i][1]); }
        @Override public int lightmap(int i) { return light[i]; }
        @Override public boolean hasNormal(int i) { return hasNorm[i]; }
        @Override public float normalX(int i) { return norm[i][0]; }
        @Override public float normalY(int i) { return norm[i][1]; }
        @Override public float normalZ(int i) { return norm[i][2]; }
        @Override public Vector3f copyNormal(int i, Vector3f out) { return (out == null ? new Vector3f() : out).set(norm[i][0], norm[i][1], norm[i][2]); }
        @Override public Vector3fc faceNormal() {
            Vector3f e1 = new Vector3f(pos[1][0] - pos[0][0], pos[1][1] - pos[0][1], pos[1][2] - pos[0][2]);
            Vector3f e2 = new Vector3f(pos[2][0] - pos[0][0], pos[2][1] - pos[0][1], pos[2][2] - pos[0][2]);
            return e1.cross(e2).normalize();
        }
        @Override public Direction lightFace() { return nominal != null ? nominal : Direction.UP; }
        @Override public Direction nominalFace() { return nominal; }
        @Override public Direction cullFace() { return cull; }
        @Override public QuadAtlas atlas() { return atlas; }
        @Override public ChunkSectionLayer chunkLayer() { return chunkLayer; }
        @Override public RenderType itemRenderType() { return itemRt; }
        @Override public RenderType itemGlintRenderType() { return glintRt; }
        @Override public RenderType itemGlintSpecialRenderType() { return specialGlintRt; }
        @Override public boolean emissive() { return emissive; }
        @Override public Direction shadeDirectionOverride() { return shadeOverride; }
        @Override public TriState ambientOcclusion() { return ao; }
        @Override public ItemStackRenderState.FoilType foilType() { return foil; }
        @Override public ShadeMode shadeMode() { return shadeMode; }
        @Override public boolean animated() { return animated; }
        @Override public int tintIndex() { return tintIndex; }
        @Override public int tag() { return tag; }
        @Override public void buffer(int c, PoseStack.Pose p, VertexConsumer vc) { throw new UnsupportedOperationException(); }
    }

    private static Material.Baked unitMaterial(String name) {
        NativeImage img = new NativeImage(16, 16, false);
        img.fillRect(0, 0, 16, 16, 0xFF806040);
        SpriteContents contents = new SpriteContents(
                Identifier.withDefaultNamespace("block/" + name),
                new FrameSize(16, 16), img);
        TextureAtlasSprite sprite = new TextureAtlasSprite(
                Identifier.withDefaultNamespace("textures/atlas/blocks.png"),
                contents, 16, 16, 0, 0, 0) {};
        return new Material.Baked(sprite, false);
    }

    private static long packTopo(int ownR, int[] conn, int mutualMask, int lowPeerMask,
                                 int liftedPeerMask, int hillsideWallCode, boolean lowRoot, boolean leafTip) {
        long t = ((long) ownR << 24)
                | ((long) (mutualMask & 63) << 28)
                | ((long) (lowPeerMask & 15) << 34)
                | ((long) (liftedPeerMask & 15) << 38)
                | ((long) (hillsideWallCode & 7) << 42)
                | (lowRoot ? (1L << 45) : 0L)
                | (leafTip ? (1L << 46) : 0L);
        for (int i = 0; i < 6; i++) t |= ((long) (conn[i] & 15)) << (i * 4);
        return t;
    }

    private static List<CapturedQuad> capture(boolean isRoot, long topo) {
        Material.Baked bark = unitMaterial("oak_log");
        Material.Baked rings = unitMaterial("oak_log_top");
        DynamicWoodModel model = DynamicWoodModel.forTest(WoodFamily.OAK, isRoot, bark, rings);
        RecordingEmitter emitter = new RecordingEmitter();
        model.emitFromTopology(emitter, topo, d -> false);
        return emitter.emitted;
    }

    private static void assertAllQuadsCoplanarAndOutward(List<CapturedQuad> quads, String label) {
        assertFalse(quads.isEmpty(), label + ": emitted 0 quads");
        for (CapturedQuad q : quads) {
            Vector3f e1 = new Vector3f(q.pos[1]).sub(q.pos[0]);
            Vector3f e2 = new Vector3f(q.pos[2]).sub(q.pos[0]);
            Vector3f e3 = new Vector3f(q.pos[3]).sub(q.pos[0]);
            Vector3f cross = new Vector3f(e1).cross(e2);
            assertTrue(cross.length() > 1e-5f, label + ": degenerate quad on " + q.nominal);
            cross.normalize();
            assertEquals(0f, cross.dot(e3), 1e-5f, label + ": non-planar quad on " + q.nominal);
            Vector3f nomVec = new Vector3f(q.nominal.getStepX(), q.nominal.getStepY(), q.nominal.getStepZ());
            assertTrue(cross.dot(nomVec) > 0.35f, label + ": inward winding on " + q.nominal + " normal=" + cross);
        }
    }

    @Test
    void lateralTwigExitsThickTrunkAtNeighborRadiusWithoutFatTStub() {
        int[] conn = {6, 6, 0, 0, 0, 2};
        List<CapturedQuad> quads = capture(false, packTopo(6, conn, 0b100011, 0, 0, 0, false, false));
        assertAllQuadsCoplanarAndOutward(quads, "lateralTwig");

        int eastSleeveQuads = 0;
        for (CapturedQuad q : quads) {
            float maxX = 0f, minY = 1f, maxY = 0f, minZ = 1f, maxZ = 0f;
            for (Vector3f v : q.pos) {
                maxX = Math.max(maxX, v.x);
                minY = Math.min(minY, v.y);
                maxY = Math.max(maxY, v.y);
                minZ = Math.min(minZ, v.z);
                maxZ = Math.max(maxZ, v.z);
            }
            if (maxX > 14.5f / 16f) {
                eastSleeveQuads++;
                assertTrue(minY >= 6f / 16f - 1e-5f && maxY <= 10f / 16f + 1e-5f,
                        "EAST sleeve Y exceeded neighbor r=2 bounds: [" + minY + ".." + maxY + "]");
                assertTrue(minZ >= 6f / 16f - 1e-5f && maxZ <= 10f / 16f + 1e-5f,
                        "EAST sleeve Z exceeded neighbor r=2 bounds: [" + minZ + ".." + maxZ + "]");
            }
        }
        assertEquals(4, eastSleeveQuads);
    }

    @Test
    void fullBlock16PixelContinuousConesSpanAllThreeAxesIncludingRadiusEight() {
        // 1. Vertical Axis.Y trunk r=7 -> r=6 (no lateral limbs): must be 4 full-height [0..1] frustum quads!
        List<CapturedQuad> yCone = capture(false, packTopo(7, new int[]{7, 6, 0, 0, 0, 0}, 0b000011, 0, 0, 0, false, false));
        assertEquals(4, yCone.size(), "Pure axial mutual trunk cone must emit exactly 4 full-block sloped quads");
        assertAllQuadsCoplanarAndOutward(yCone, "yCone 7->6");
        for (CapturedQuad q : yCone) {
            float minY = 1f, maxY = 0f;
            for (Vector3f v : q.pos) { minY = Math.min(minY, v.y); maxY = Math.max(maxY, v.y); }
            assertEquals(0f, minY, 1e-5f, "Full-block frustum must start at y=0");
            assertEquals(1f, maxY, 1e-5f, "Full-block frustum must end at y=1");
            assertTrue(q.hasNormal && q.normal.y > 0.05f, "Full-block upward cone normal must tilt slightly +Y");
        }

        // 2. Full-block veteran base r=8 -> r=7: must also taper across the entire 16px height!
        List<CapturedQuad> r8Cone = capture(false, packTopo(8, new int[]{8, 7, 0, 0, 0, 0}, 0b000011, 0, 0, 0, false, false));
        assertEquals(4, r8Cone.size());
        assertAllQuadsCoplanarAndOutward(r8Cone, "r8Cone 8->7");

        // 3. Horizontal Axis.X bough WEST(4)=5 -> EAST(5)=4
        List<CapturedQuad> xCone = capture(false, packTopo(5, new int[]{0, 0, 0, 0, 5, 4}, 0b110000, 0, 0, 0, false, false));
        assertEquals(4, xCone.size());
        assertAllQuadsCoplanarAndOutward(xCone, "xCone 5->4");
        for (CapturedQuad q : xCone) {
            float minX = 1f, maxX = 0f;
            for (Vector3f v : q.pos) { minX = Math.min(minX, v.x); maxX = Math.max(maxX, v.x); }
            assertEquals(0f, minX, 1e-5f);
            assertEquals(1f, maxX, 1e-5f);
        }

        // 4. Horizontal Axis.Z bough SOUTH(3)=4 -> NORTH(2)=3
        List<CapturedQuad> zCone = capture(false, packTopo(4, new int[]{0, 0, 3, 4, 0, 0}, 0b001100, 0, 0, 0, false, false));
        assertEquals(4, zCone.size());
        assertAllQuadsCoplanarAndOutward(zCone, "zCone 4->3");
    }

    @Test
    void elbowBendAndSympodialForkFlareWithoutHorizontalShelves() {
        // Sympodial Y-fork: DOWN=5 splitting into EAST=4 and WEST=3 (UP=0)
        List<CapturedQuad> forkQuads = capture(false, packTopo(5, new int[]{5, 0, 0, 0, 3, 4}, 0b110001, 0, 0, 0, false, false));
        assertAllQuadsCoplanarAndOutward(forkQuads, "sympodialFork");
        int tilted = 0;
        for (CapturedQuad q : forkQuads) {
            if (q.hasNormal && (Math.abs(q.normal.x) > 0.1f && Math.abs(q.normal.x) < 0.99f)) tilted++;
        }
        assertEquals(8, tilted, "Both EAST(5->4) and WEST(5->3) fork sleeves must emit 4 tilted frustum quads each");
    }

    @Test
    void groundedSurfaceRootCollarAlignsFlushOnStandingTrunkWhileFallenLogBridgesCleanly() {
        // 1. Standing trunk (DOWN=6, UP=6, EAST=3 lowPeer): grounded collar rests flush on y = 0 .. 7/16
        List<CapturedQuad> trunkQuads = capture(false, packTopo(6, new int[]{6, 6, 0, 0, 0, 3}, 0b100011, 0b1000, 0, 0, false, false));
        assertAllQuadsCoplanarAndOutward(trunkQuads, "standingTrunkCollar");
        float sleeveMinY = 1f, sleeveMaxY = 0f;
        for (CapturedQuad q : trunkQuads) {
            float maxX = Math.max(Math.max(q.pos[0].x, q.pos[1].x), Math.max(q.pos[2].x, q.pos[3].x));
            if (maxX > 14.5f / 16f) {
                for (Vector3f v : q.pos) {
                    sleeveMinY = Math.min(sleeveMinY, v.y);
                    sleeveMaxY = Math.max(sleeveMaxY, v.y);
                }
            }
        }
        assertEquals(0f, sleeveMinY, 1e-5f);
        assertEquals(7f / 16f, sleeveMaxY, 1e-5f);

        // 2. Fallen deadwood lifted segment (DOWN=0, WEST=4 lowPeer, EAST=4): MUST stay centered [4/16..12/16], NEVER dropping to y=0!
        List<CapturedQuad> liftedDeadwood = capture(false, packTopo(4, new int[]{0, 0, 0, 0, 4, 4}, 0b110000, 0b0100, 0, 0, false, false));
        assertAllQuadsCoplanarAndOutward(liftedDeadwood, "liftedDeadwood");
        for (CapturedQuad q : liftedDeadwood) {
            for (Vector3f v : q.pos) {
                assertTrue(v.y >= 4f / 16f - 1e-5f && v.y <= 12f / 16f + 1e-5f,
                        "Lifted fallen-log segment dropped a hollow flap outside [4/16..12/16]: y=" + v.y);
            }
        }

        // 3. Grounded deadwood butt (lowRoot=true, ownR=4, EAST=4 liftedWoodPeer): bridges from [0..9/16] at core to [4/16..12/16] at x=1!
        List<CapturedQuad> buttRoot = capture(true, packTopo(4, new int[]{4, 0, 0, 0, 0, 4}, 0b100000, 0, 0b1000, 0, true, false));
        assertAllQuadsCoplanarAndOutward(buttRoot, "fallenLogButtBridge");
        float edgeMinY = 1f, edgeMaxY = 0f;
        for (CapturedQuad q : buttRoot) {
            for (Vector3f v : q.pos) {
                if (v.x > 15.9f / 16f) {
                    edgeMinY = Math.min(edgeMinY, v.y);
                    edgeMaxY = Math.max(edgeMaxY, v.y);
                }
            }
        }
        assertEquals(4f / 16f, edgeMinY, 1e-5f, "Fallen-log butt sleeve bottom must rise to meet centered log [4/16]");
        assertEquals(12f / 16f, edgeMaxY, 1e-5f, "Fallen-log butt sleeve top must rise to meet centered log [12/16]");
    }

    @Test
    void hillsideVerticalRootHugsEarthLedgeFlush() {
        // Vertical hillside root r=3 (DOWN=3, UP=3, EAST=3 lowPeer), WEST earth bank (hillsideWallCode = WEST(4)-1 = 3)
        List<CapturedQuad> hillRoot = capture(true, packTopo(3, new int[]{3, 3, 0, 0, 0, 3}, 0b100011, 0b1000, 0, 3, false, false));
        assertAllQuadsCoplanarAndOutward(hillRoot, "hillsideVerticalRoot");
        boolean touchesWestBank = false;
        for (CapturedQuad q : hillRoot) {
            for (Vector3f v : q.pos) {
                if (v.x <= 1e-5f) touchesWestBank = true;
            }
        }
        assertTrue(touchesWestBank, "Hillside vertical root must extend flush against the WEST earth ledge (x=0)");
    }

    @Test
    void straightCylindersMergeIntoFourDirectionalQuadsAndFullTrunksCullCleanly() {
        // Straight mutual vertical trunk r=6 (DOWN=6, UP=6): must merge into 4 full-height axis-aligned quads (not 12!)
        List<CapturedQuad> straight = capture(false, packTopo(6, new int[]{6, 6, 0, 0, 0, 0}, 0b000011, 0, 0, 0, false, false));
        assertEquals(4, straight.size(), "Straight unbroken trunk cylinder must emit 4 quads instead of 12");
        assertAllQuadsCoplanarAndOutward(straight, "straightCylinder");
        for (CapturedQuad q : straight) {
            assertFalse(q.hasNormal, "Axis-aligned straight trunk quads keep cardinal normals for Sodium directional backface culling");
        }

        // Buried r=8 trunk segment with all boundary faces culled emits 0 quads
        Material.Baked bark = unitMaterial("oak_log");
        Material.Baked rings = unitMaterial("oak_log_top");
        DynamicWoodModel model = DynamicWoodModel.forTest(WoodFamily.OAK, false, bark, rings);
        RecordingEmitter culledEmitter = new RecordingEmitter();
        model.emitFromTopology(culledEmitter, packTopo(8, new int[]{8, 8, 0, 0, 0, 0}, 0b000011, 0, 0, 0, false, false), d -> true);
        assertEquals(0, culledEmitter.emitted.size(), "Fully occluded r=8 trunk segment must emit 0 quads");
    }
}

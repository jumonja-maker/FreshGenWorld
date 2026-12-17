package dev.freshgenerator.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.freshgenerator.core.climate.RainSpectrum;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Emits velocity-aligned 3D axial droplet & storm-spray quads directly into Minecraft 26.4's
 * {@code WeatherEffectRenderer} vertex buffer ({@code DefaultVertexFormat.PARTICLE}).
 *
 * <p>Single GPU draw call for all 4 droplet classes, compatible with Sodium, Vanilla RenderPearl,
 * and Iris/Photon {@code gbuffers_weather} without any custom GLSL shaders.
 */
public final class PhysicalRainRenderer {
    public static final Identifier RAINDROPS_TEXTURE = Identifier.fromNamespaceAndPath("freshgenerator", "textures/weather/raindrops.png");
    private static final float UV_INSET = 0.008f;

    private PhysicalRainRenderer() {}

    /**
     * Emits exactly {@code quadCount} quads matching {@link PhysicalRainEngine}'s live SoA pool.
     * If fewer drops are active than {@code quadCount} (e.g. concurrent reset), pads degenerate quads
     * so the exact pre-sized vertex buffer contract is always respected.
     */
    public static void emitQuads(VertexConsumer out, Vec3 cameraPos, int quadCount, float partialTick) {
        ClientLevel level = Minecraft.getInstance().level;
        PhysicalRainEngine engine = PhysicalRainEngine.instance(level);
        int count = engine == null ? 0 : Math.min(quadCount, engine.activeCount);

        double camX = cameraPos.x, camY = cameraPos.y, camZ = cameraPos.z;
        float maxRange = Math.max(12.0f, FreshParticleSettings.get().rainRenderDistance());

        for (int i = 0; i < count; i++) {
            float px = (float) (Mth.lerp(partialTick, engine.xo[i], engine.x[i]) - camX);
            float py = (float) (Mth.lerp(partialTick, engine.yo[i], engine.y[i]) - camY);
            float pz = (float) (Mth.lerp(partialTick, engine.zo[i], engine.z[i]) - camZ);

            float vdx = engine.vx[i], vdy = engine.vy[i], vdz = engine.vz[i];
            float speed = Mth.sqrt(vdx * vdx + vdy * vdy + vdz * vdz);
            if (speed < 0.05f) {
                emitDegenerate(out);
                continue;
            }
            float invSpeed = 1.0f / speed;
            float ax = vdx * invSpeed, ay = vdy * invSpeed, az = vdz * invSpeed;

            int k = engine.kind[i];
            float halfL = 0.5f * (float) RainSpectrum.streakLength(k, speed, engine.sizeJitter[i]);
            float halfW = engine.halfWidth[i];

            // Axial billboard side vector: cross(viewRay, streakAxis)
            float sx = py * az - pz * ay;
            float sy = pz * ax - px * az;
            float sz = px * ay - py * ax;
            float sLen = Mth.sqrt(sx * sx + sy * sy + sz * sz);
            float dist = Mth.sqrt(px * px + py * py + pz * pz);

            if (sLen < 1e-4f * Math.max(1.0f, dist)) {
                // Looking directly along the rain vector: construct an orthogonal basis so drop remains a crisp bead
                if (Math.abs(ay) < 0.9f) {
                    sx = az;
                    sy = 0.0f;
                    sz = -ax;
                } else {
                    sx = 1.0f;
                    sy = 0.0f;
                    sz = 0.0f;
                }
                sLen = Mth.sqrt(sx * sx + sy * sy + sz * sz);
                halfL = Math.max(halfW * 1.45f, halfL * 0.25f);
            }
            float invS = halfW / sLen;
            sx *= invS;
            sy *= invS;
            sz *= invS;

            // Gentle optical floor so distant fine drops don't alias out completely
            if (dist > 14.0f) {
                float distW = Math.clamp(1.0f + (dist - 14.0f) * 0.035f, 1.0f, 1.65f);
                sx *= distW;
                sy *= distW;
                sz *= distW;
            }

            float lx = ax * halfL, ly = ay * halfL, lz = az * halfL;
            // Tail = -axis (v0), Head = +axis (v1) matching raindrops.png droplet head at bottom of each quadrant
            float tx = px - lx, ty = py - ly, tz = pz - lz;
            float hx = px + lx, hy = py + ly, hz = pz + lz;

            // Smooth birth/death & distance fade
            float ageF = engine.age[i] + partialTick;
            float remF = engine.maxAge[i] - ageF;
            float lifeFade = Math.clamp(Math.min(ageF * 0.35f, remF * 0.22f), 0.0f, 1.0f);
            float distFade = 1.0f - Math.clamp((dist - 10.0f) / (maxRange - 10.0f), 0.0f, 1.0f) * 0.65f;
            float nearFade = Math.clamp((dist - 0.35f) / 0.85f, 0.0f, 1.0f);
            float alpha = Math.clamp(engine.baseAlpha[i] * lifeFade * distFade * nearFade, 0.0f, 0.92f);

            int aByte = Math.clamp((int) (alpha * 255.0f + 0.5f), 0, 255);
            int color = switch (k) {
                case RainSpectrum.LARGE_DROP -> ARGB.color(aByte, 232, 242, 255);
                case RainSpectrum.MEDIUM_DROP -> ARGB.color(aByte, 218, 232, 250);
                case RainSpectrum.DRIZZLE_DROP -> ARGB.color(aByte, 214, 228, 246);
                default -> ARGB.color(aByte, 220, 232, 244); // STORM_SPRAY
            };

            float u0 = ((k & 1) == 0 ? 0.0f : 0.5f) + UV_INSET;
            float u1 = ((k & 1) == 0 ? 0.5f : 1.0f) - UV_INSET;
            float v0 = ((k & 2) == 0 ? 0.0f : 0.5f) + UV_INSET;
            float v1 = ((k & 2) == 0 ? 0.5f : 1.0f) - UV_INSET;
            int light = engine.lightCoords[i];

            out.addVertex(tx - sx, ty - sy, tz - sz).setUv(u0, v0).setColor(color).setLight(light);
            out.addVertex(tx + sx, ty + sy, tz + sz).setUv(u1, v0).setColor(color).setLight(light);
            out.addVertex(hx + sx, hy + sy, hz + sz).setUv(u1, v1).setColor(color).setLight(light);
            out.addVertex(hx - sx, hy - sy, hz - sz).setUv(u0, v1).setColor(color).setLight(light);
        }

        for (int i = count; i < quadCount; i++) {
            emitDegenerate(out);
        }
    }

    private static void emitDegenerate(VertexConsumer out) {
        for (int v = 0; v < 4; v++) {
            out.addVertex(0f, 0f, 0f).setUv(0f, 0f).setColor(0).setLight(0);
        }
    }
}

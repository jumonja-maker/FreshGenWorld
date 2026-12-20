package dev.freshgenerator.client;

import dev.freshgenerator.core.tree.AzaleaNocturnalCycle;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Custom fullbright bioluminescent firefly orbiting a natural azalea crown.
 *
 * <p>Lives persistently through the entire night (and continuously in dark underground lush caves),
 * gliding along smooth 3D Lissajous paths around its home crown with gentle wind-shelter reaction
 * from {@link ClientWindState}. At dawn, it drifts upward and dissolves smoothly over 3-6 seconds.
 */
final class AzaleaFireflyParticle extends SingleQuadParticle implements FreshManagedParticle {
    @Override
    public void freshgenerator$markRejected() {
        this.remove();
    }
    private static final int FULL_BRIGHT = 0x00F000F0;
    private static final int MAX_LIFETIME = 20 * 60 * 60;
    private static final double MAX_CAMERA_DIST_SQ = 92.0 * 92.0;
    private static final int FADE_IN_TICKS = 24;

    private final double homeX, homeY, homeZ;
    private final int anchorX, anchorY, anchorZ;
    private final boolean surfaceCrown;
    private final double radX, radY, radZ;
    private final double freqX, freqY, freqZ;
    private final double phaseX, phaseY, phaseZ, pulsePhase;
    private final float baseSize, baseAlpha;
    private final int fadeDuration;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final double[] windBuf = new double[5];

    private double vx, vy, vz;
    private double wx, wy, wz, windSpeed;
    private double elapsedSeconds;
    private double dawnRise;
    private int aliveTicks;
    private int fadeOutTicks;
    private boolean fading;
    private float visualSize;

    AzaleaFireflyParticle(ClientLevel level,
                          double homeX, double homeY, double homeZ,
                          int anchorX, int anchorY, int anchorZ,
                          boolean surfaceCrown, boolean warmBlossomTint,
                          double crownRadius,
                          TextureAtlasSprite sprite) {
        super(level,
                homeX + (level.getRandom().nextDouble() - 0.5) * 3.0,
                homeY + (level.getRandom().nextDouble() - 0.5) * 1.8,
                homeZ + (level.getRandom().nextDouble() - 0.5) * 3.0,
                sprite);
        this.homeX = homeX;
        this.homeY = homeY;
        this.homeZ = homeZ;
        this.anchorX = anchorX;
        this.anchorY = anchorY;
        this.anchorZ = anchorZ;
        this.surfaceCrown = surfaceCrown;

        double span = Math.clamp(crownRadius, 1.1, 3.6);
        this.radX = span * (0.70 + random.nextDouble() * 0.55);
        this.radY = Math.min(2.1, span * 0.45) * (0.65 + random.nextDouble() * 0.60);
        this.radZ = span * (0.70 + random.nextDouble() * 0.55);
        this.freqX = (random.nextBoolean() ? 1.0 : -1.0) * (0.28 + random.nextDouble() * 0.24);
        this.freqY = 0.42 + random.nextDouble() * 0.34;
        this.freqZ = (random.nextBoolean() ? 1.0 : -1.0) * (0.31 + random.nextDouble() * 0.26);
        this.phaseX = random.nextDouble() * Math.TAU;
        this.phaseY = random.nextDouble() * Math.TAU;
        this.phaseZ = random.nextDouble() * Math.TAU;
        this.pulsePhase = random.nextDouble() * Math.TAU;

        this.baseSize = 0.062f + random.nextFloat() * 0.030f;
        this.baseAlpha = 0.78f + random.nextFloat() * 0.20f;
        this.fadeDuration = 60 + random.nextInt(61); // 3.0..6.0 seconds smooth dawn fade
        this.visualSize = this.baseSize;
        this.quadSize = this.baseSize;
        this.alpha = 0.0f;
        this.lifetime = MAX_LIFETIME;
        setSize(0.02f, 0.02f);

        // Soft organic warm golden-lime tint with occasional warm honey-gold shimmer on flowering crowns
        if (warmBlossomTint && random.nextFloat() < 0.28f) {
            setColor(1.0f, 0.91f + random.nextFloat() * 0.06f, 0.68f + random.nextFloat() * 0.14f);
        } else {
            float g = 0.94f + random.nextFloat() * 0.06f;
            float r = 0.86f + random.nextFloat() * 0.14f;
            float b = 0.56f + random.nextFloat() * 0.18f;
            setColor(r, g, b);
        }
    }

    boolean isFading() {
        return fading;
    }

    void beginFadeOut() {
        fading = true;
    }

    @Override
    protected int getLightCoords(float partial) {
        return FULL_BRIGHT;
    }

    @Override
    protected Layer getLayer() {
        return Layer.TRANSLUCENT;
    }

    @Override
    public void tick() {
        if (removed || !ClientWindState.active(level)) {
            remove();
            return;
        }
        int bx = Mth.floor(x), bz = Mth.floor(z);
        if (!RainTrace.loaded(level, bx, bz)) {
            remove();
            return;
        }

        Vec3 cam = Minecraft.getInstance().gameRenderer.mainCamera().position();
        double cdx = x - cam.x, cdy = y - cam.y, cdz = z - cam.z;
        double maxDist = FreshParticleSettings.get().fireflyRenderDistance() + 8.0;
        if (cdx * cdx + cdy * cdy + cdz * cdz > maxDist * maxDist) {
            remove();
            return;
        }

        xo = x;
        yo = y;
        zo = z;
        aliveTicks++;
        elapsedSeconds += 0.05;
        // Keep persistent fireflies alive indefinitely across long nights or cave visits until dawn/departure
        if (age > 20 * 60 * 30 && !fading) {
            age = 20 * 60 * 10;
        } else {
            age++;
        }

        // Check dawn transition on surface crowns (cave fireflies persist in dark underground halls)
        if (!fading && surfaceCrown) {
            if (!AzaleaNocturnalCycle.isFireflyNight(
                    level.getOverworldClockTime(), level.dimensionType().hasFixedTime())) {
                fading = true;
            }
        }

        // Periodically confirm the host azalea crown still exists (handles chopped trees gracefully)
        if (!fading && (aliveTicks & 63) == 31 && !crownStillAlive()) {
            fading = true;
        }

        if (fading) {
            fadeOutTicks++;
            if (fadeOutTicks >= fadeDuration) {
                remove();
                return;
            }
            dawnRise += 0.032 + 0.025 * (fadeOutTicks / (double) fadeDuration);
        }

        // Sample 3D local wind every 4 ticks (zero-alloc) for organic breeze sway and gust shelter tuck
        if ((aliveTicks + (int) (pulsePhase * 3)) % 4 == 0) {
            if (ClientWindState.sampleInto(level, x, y, z, windBuf)) {
                wx = windBuf[0];
                wy = windBuf[1];
                wz = windBuf[2];
                windSpeed = windBuf[3];
            } else {
                wx = wy = wz = windSpeed = 0.0;
            }
        }

        // Smooth 3D Lissajous orbit around home crown + gentle wind sway + shelter tuck in gusts
        double t = elapsedSeconds;
        double orbitX = Math.sin(t * freqX + phaseX) * radX
                + 0.42 * Math.cos(t * (freqZ * 1.63) + phaseY);
        double orbitY = Math.sin(t * freqY + phaseY) * radY
                + 0.25 * Math.sin(t * (freqY * 2.11) + phaseZ);
        double orbitZ = Math.cos(t * freqZ + phaseZ) * radZ
                + 0.42 * Math.sin(t * (freqX * 1.47) + phaseX);

        double gustTuck = windSpeed > 2.6 ? Math.min(1.45, (windSpeed - 2.6) * 0.24) : 0.0;
        double windDriftX = Math.clamp(wx * 0.30, -2.4, 2.4);
        double windDriftZ = Math.clamp(wz * 0.30, -2.4, 2.4);
        double windDriftY = Math.clamp(wy * 0.16, -0.7, 0.7) - gustTuck;

        double targetX = homeX + orbitX + windDriftX;
        double targetY = homeY + orbitY + windDriftY + dawnRise;
        double targetZ = homeZ + orbitZ + windDriftZ;

        // Critically-damped spring steering with subtle insect micro-wander
        double k = 0.011;
        double drag = 0.87;
        vx = (vx + (targetX - x) * k) * drag;
        vy = (vy + (targetY - y) * k) * drag;
        vz = (vz + (targetZ - z) * k) * drag;

        // Clamp max speed so gusts never fling fireflies harshly
        double speedSq = vx * vx + vy * vy + vz * vz;
        double maxSpeed = 0.14;
        if (speedSq > maxSpeed * maxSpeed) {
            double inv = maxSpeed / Math.sqrt(speedSq);
            vx *= inv;
            vy *= inv;
            vz *= inv;
        }

        double nx = x + vx;
        double ny = y + vy;
        double nz = z + vz;
        int nbx = Mth.floor(nx), nby = Mth.floor(ny), nbz = Mth.floor(nz);
        if (RainTrace.loaded(level, nbx, nbz)) {
            BlockState dest = level.getBlockState(cursor.set(nbx, nby, nbz));
            if (dest.isCollisionShapeFullBlock(level, cursor) && !(dest.getBlock() instanceof LeavesBlock)) {
                // Softly slide along or step back from solid trunks, stone walls, or ground
                vx = -vx * 0.45;
                vz = -vz * 0.45;
                vy = Math.max(vy, 0.025);
                nx = x + vx;
                ny = y + vy;
                nz = z + vz;
            }
        }
        setPos(nx, ny, nz);

        // Smooth bioluminescent breathing pulse + fade-in / dawn fade-out envelope
        float pulse = AzaleaNocturnalCycle.fireflyPulse(elapsedSeconds, pulsePhase);
        float fadeIn = Math.min(1.0f, aliveTicks / (float) FADE_IN_TICKS);
        float fadeOut = fading ? Math.max(0.0f, 1.0f - (fadeOutTicks / (float) fadeDuration)) : 1.0f;
        float envelope = fadeIn * fadeOut * fadeOut;
        this.alpha = baseAlpha * pulse * envelope;
        this.visualSize = baseSize * (0.80f + 0.28f * pulse) * (0.72f + 0.28f * fadeOut);
        this.quadSize = this.visualSize;
    }

    private boolean crownStillAlive() {
        if (!RainTrace.loaded(level, anchorX, anchorZ)) return false;
        BlockState center = level.getBlockState(cursor.set(anchorX, anchorY, anchorZ));
        if (isNaturalAzaleaLeaves(center)) return true;
        // Check immediate +/-2 neighborhood in case one leaf block was pruned
        for (int dy = -2; dy <= 2; dy += 2) {
            for (int dx = -2; dx <= 2; dx += 2) {
                for (int dz = -2; dz <= 2; dz += 2) {
                    if (isNaturalAzaleaLeaves(level.getBlockState(cursor.set(anchorX + dx, anchorY + dy, anchorZ + dz)))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static boolean isNaturalAzaleaLeaves(BlockState state) {
        if (!state.is(Blocks.AZALEA_LEAVES) && !state.is(Blocks.FLOWERING_AZALEA_LEAVES)) return false;
        return !state.getValue(LeavesBlock.PERSISTENT);
    }

    // Spawn range and the visible horizon must use the same setting. The extra eight
    // blocks in tick() are only hysteresis to keep orbits alive at the range boundary.
    static float distanceFade(float distance, int range) {
        float remaining = Math.clamp((range - distance) / Math.min(12f, range * 0.2f), 0f, 1f);
        return remaining * remaining * (3f - 2f * remaining);
    }

    @Override
    public void extract(QuadParticleRenderState state, Camera camera, float partial) {
        if (removed || alpha <= 0.004f) return;
        Vec3 eye = camera.position();
        double px = Mth.lerp(partial, xo, x) - eye.x;
        double py = Mth.lerp(partial, yo, y) - eye.y;
        double pz = Mth.lerp(partial, zo, z) - eye.z;
        float dist = (float) Math.sqrt(px * px + py * py + pz * pz);

        float opacity = alpha * distanceFade(dist, FreshParticleSettings.get().fireflyRenderDistance());
        if (opacity <= 0.004f) return;
        float savedSize = this.quadSize;
        float savedAlpha = this.alpha;
        if (dist > 32.0f) {
            float scale = Math.clamp(1.0f + (dist - 32.0f) * 0.010f, 1.0f, 1.45f);
            this.quadSize = visualSize * scale;
        } else {
            this.quadSize = visualSize;
        }
        this.alpha = opacity;
        super.extract(state, camera, partial);
        this.quadSize = savedSize;
        this.alpha = savedAlpha;
    }
}

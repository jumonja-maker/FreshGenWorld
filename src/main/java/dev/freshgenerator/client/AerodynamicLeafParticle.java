package dev.freshgenerator.client;

import dev.freshgenerator.core.climate.LeafAerodynamics.SpeciesPhysics;
import dev.freshgenerator.core.climate.ObstacleDeflection;
import dev.freshgenerator.core.climate.WindField;
import dev.freshgenerator.tree.DynamicBranchBlock;
import dev.freshgenerator.tree.DynamicSurfaceRootBlock;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import static dev.freshgenerator.core.climate.LeafAerodynamics.TICK;

/**
 * Full 6-DOF species-differentiated aerodynamic & hydrodynamic leaf/petal/needle particle.
 *
 * <p>Features:
 * <ul>
 *   <li>Per-species mass, inertia, glide ratio, pendulum rocking, tumbling, and gust-soaring lift.</li>
 *   <li>Full water-surface hydrodynamics: river/stream flow, lake wind drift, waterfall cascades,
 *       tangential bank/rock sliding, ripple bobbing, eddy yaw rotation, gradual waterlogging, and gale rip-off.</li>
 *   <li>Dry ground skittering (saltation) and repeated multi-hop gust re-lofting across 1,000+ blocks.</li>
 *   <li>Dynamic wetness evolution in rain, dry wind, and water; unloaded-chunk glide survival.</li>
 * </ul>
 */
final class AerodynamicLeafParticle extends SingleQuadParticle implements FreshManagedParticle {
    @Override
    public void freshgenerator$markRejected() {
        this.remove();
    }
    private static final int MAX_AIR_AGE = 20 * 300;   // 5 full minutes for 1,000+ block multi-hop journeys
    private static final int MAX_TOTAL_AGE = 20 * 540; // up to 9 minutes when floating down long rivers
    private static final float HALF_PI = (float) (Math.PI * 0.5);
    private static final double FAR_LOD_SQ = 220.0 * 220.0;

    private static final int STATE_AIRBORNE = 0;
    private static final int STATE_RESTING = 1;
    private static final int STATE_PINNED = 2;
    private static final int STATE_SNAGGED = 3;
    private static final int STATE_FLOATING = 4;

    private final Quaternionf previous = new Quaternionf(), pose = new Quaternionf(), render = new Quaternionf();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final double[] windBuf = new double[6];
    private final double[] dynBuf = new double[5];
    private final double[] velBuf = new double[2];
    private final SpeciesPhysics species;
    private final double phase, sizeFrac, pickupVariance;
    private final float baseRadius;

    private int state = STATE_AIRBORNE;
    private int stateStart, stateEnd;
    private int repinCooldown, reloftCooldown, snagCooldown;
    private long lastUnpinPos = Long.MIN_VALUE;
    private Direction pinFace = Direction.NORTH;

    private int lightX = Integer.MIN_VALUE, lightY, lightZ, cachedLight, lightTick = -100;
    private long supportPos;
    private BlockState supportState;
    private double surfaceGrip = 1.0;

    // Dynamic physical state (2-regime flutter / autorotation tumble)
    private double wetness;
    private double terminal;
    private double vx, vy, vz;
    private double wx, wy, wz, wSpeed, wGust;
    private double rockPhase, pitchAngle, pitchVel, tumbleSpin, floatYaw, flowYawRate;
    private boolean tumbling;
    private double lastKnownGroundY;
    private double sinkDepth;
    private boolean inWaterfall;
    private boolean farLod;

    AerodynamicLeafParticle(ClientLevel level, double x, double y, double z, TextureAtlasSprite sprite, int argb,
                            SpeciesPhysics species, float radius, double initialWetness,
                            double wx, double wy, double wz, double wSpeed, double wGust,
                            boolean alreadyInFlight) {
        super(level, x, y, z, sprite);
        this.species = species;
        this.wetness = Math.clamp(initialWetness, 0.0, 1.0);
        this.sizeFrac = random.nextDouble();
        this.baseRadius = radius * (0.85f + (float) sizeFrac * 0.30f);
        this.wx = wx;
        this.wy = wy;
        this.wz = wz;
        this.wSpeed = wSpeed;
        this.wGust = wGust;
        this.phase = random.nextDouble() * Math.TAU;
        this.rockPhase = this.phase;
        this.floatYaw = this.phase;
        this.terminal = species.terminalSpeed(sizeFrac, this.wetness);
        this.pickupVariance = 0.80 + random.nextDouble() * 0.48;
        this.lastKnownGroundY = Math.max(level.getMinY() + 1.0, y - 16.0);

        if (alreadyInFlight) {
            // Long-range upwind traveler arriving already aloft at full wind momentum
            this.vx = wx * (0.90 + random.nextDouble() * 0.16);
            this.vz = wz * (0.90 + random.nextDouble() * 0.16);
            this.vy = Math.clamp(wy * 0.70 - terminal * 0.55, -terminal * 1.4, 3.5);
            this.tumbling = !species.needle() && wGust > 0.45;
        } else {
            // Detached freshly from canopy: starts in flutter regime (tumbling == false)
            double carry = 0.35 + 0.35 * (1.0 - species.mass());
            this.vx = wx * carry;
            this.vz = wz * carry;
            this.vy = wy * 0.35 - terminal * 0.28;
            this.tumbling = false;
        }

        this.lifetime = MAX_AIR_AGE;
        this.alpha = 0;
        this.quadSize = baseRadius;
        setSize(0.025f, 0.025f);
        setColor(((argb >>> 16) & 255) / 255f, ((argb >>> 8) & 255) / 255f, (argb & 255) / 255f);
        rotate();
        previous.set(pose);
        refreshLight(Mth.floor(x), Mth.floor(y), Mth.floor(z));
    }

    private void refreshLight(int bx, int by, int bz) {
        if (bx != lightX || by != lightY || bz != lightZ || age - lightTick >= 6) {
            lightX = bx;
            lightY = by;
            lightZ = bz;
            lightTick = age;
            if (RainTrace.loaded(level, bx, bz)) {
                cachedLight = super.getLightCoords(0f);
            }
        }
    }

    @Override protected int getLightCoords(float partial) {
        return cachedLight;
    }

    /** Bit-exact mirror of {@code getBoundingBox().minX} without dereferencing {@code AABB}. */
    double boxMinX() {
        return this.x - (double) (this.bbWidth / 2.0F);
    }

    /** Bit-exact mirror of {@code getBoundingBox().minZ} without dereferencing {@code AABB}. */
    double boxMinZ() {
        return this.z - (double) (this.bbWidth / 2.0F);
    }

    @Override public void tick() {
        int bx = Mth.floor(x), by = Mth.floor(y), bz = Mth.floor(z);
        if (++age >= lifetime || removed || !ClientWindState.active(level) || y < level.getMinY() - 8) {
            remove();
            return;
        }
        xo = x;
        yo = y;
        zo = z;
        previous.set(pose);

        boolean loaded = RainTrace.loaded(level, bx, bz);
        if (!loaded) {
            if (state == STATE_RESTING || state == STATE_PINNED || state == STATE_SNAGGED) {
                remove();
                return;
            }
            if (state == STATE_FLOATING) {
                // Smooth damped drift fade on unloaded river border without reading unloaded blocks/fluids
                if (stateEnd > age + 40) stateEnd = age + 40;
                if (age >= stateEnd) {
                    remove();
                    return;
                }
                vx *= 0.90;
                vz *= 0.90;
                setPos(x + vx * TICK, y, z + vz * TICK);
                rotate();
                updateAlpha();
                return;
            }
        }

        double camX, camY, camZ;
        if (ClientWindState.hasCameraSnapshot(level)) {
            camX = ClientWindState.camX();
            camY = ClientWindState.camY();
            camZ = ClientWindState.camZ();
        } else {
            Vec3 camPos = Minecraft.getInstance().gameRenderer.mainCamera().position();
            camX = camPos.x;
            camY = camPos.y;
            camZ = camPos.z;
        }
        double cdx = x - camX, cdy = y - camY, cdz = z - camZ;
        double camDistSq = cdx * cdx + cdy * cdy + cdz * cdz;
        farLod = camDistSq > FAR_LOD_SQ;

        double dt = TICK;

        // Refresh 3D local wind: preserve real shelter on ALL loaded distances, smoothly fade only micro trunk deflection (110..150b)
        boolean needsWind = state != STATE_RESTING || wetness < 0.72;
        int windPeriod = !loaded ? 4 : (state == STATE_AIRBORNE
                ? (camDistSq < 9216.0 ? 1 : (camDistSq <= 48400.0 ? 2 : 3))
                : (state == STATE_FLOATING ? 2 : 3));
        if (needsWind && (age + (int) (phase * 5)) % windPeriod == 0) {
            boolean ok;
            if (!loaded) {
                ok = ClientWindState.sampleAmbientUnloadedInto(level, x, y, z, lastKnownGroundY, windBuf);
            } else {
                double deflectWeight;
                if (camDistSq <= 12100.0) deflectWeight = 1.0;
                else if (camDistSq >= 22500.0) deflectWeight = 0.0;
                else deflectWeight = 1.0 - WindField.smooth(110.0, 150.0, Math.sqrt(camDistSq));
                ok = ClientWindState.sampleWithShelterInto(level, x, y, z, deflectWeight, windBuf);
            }
            if (!ok) {
                remove();
                return;
            }
            wx = windBuf[0];
            wy = windBuf[1];
            wz = windBuf[2];
            wSpeed = windBuf[3];
            wGust = windBuf[4];
        }

        // Dynamic wetness update (soaking in rain or water, evaporating in dry wind)
        if ((age & 3) == 0) {
            boolean onWater = (state == STATE_FLOATING);
            boolean inRain = !onWater && loaded && ClientWindState.rainingAt(level, bx, by, bz, cursor)
                    && level.canSeeSky(cursor.set(bx, by, bz));
            double rainLevel = inRain ? level.getRainLevel(1f) : 0.0;
            double nextWet = species.updateWetness(wetness, inRain, rainLevel, onWater, wSpeed, TICK * 4.0);
            if (Math.abs(nextWet - wetness) > 1e-4) {
                wetness = nextWet;
                terminal = species.terminalSpeed(sizeFrac, wetness);
            }
        }

        switch (state) {
            case STATE_AIRBORNE -> fly(bx, by, bz, loaded, dt);
            case STATE_RESTING -> tickResting();
            case STATE_PINNED -> tickPinned();
            case STATE_SNAGGED -> tickSnagged();
            case STATE_FLOATING -> tickFloating();
        }

        rotate();
        refreshLight(Mth.floor(x), Mth.floor(y), Mth.floor(z));
        updateAlpha();
    }

    private void updateAlpha() {
        int endLimit = (state == STATE_RESTING || state == STATE_FLOATING) ? Math.min(lifetime, stateEnd) : lifetime;
        int remaining = endLimit - age;
        float fadeOut = state == STATE_FLOATING ? remaining / 36f : remaining / 16f;
        alpha = Math.clamp(Math.min(age / 6f, fadeOut), 0f, 1f);
    }

    private void tickResting() {
        if (age >= stateEnd) {
            remove();
            return;
        }
        // Repeated gust re-lofting from ground, branches, roots, or roofs (scaled by surfaceGrip)
        if (age >= reloftCooldown && age - stateStart > 5
                && species.canLiftFromRest(wSpeed, wy, wGust, wetness, pickupVariance, surfaceGrip)
                && random.nextFloat() < (0.12f + 0.16f * (float) (1.0 - species.mass()))) {
            state = STATE_AIRBORNE;
            supportState = null;
            reloftCooldown = age + 16;
            tumbling = !species.needle() && wGust > 0.45;
            double liftBoost = (1.35 + (1.0 - species.mass()) * 1.45) + Math.max(0.0, wy) * 0.70 + Math.max(0.0, wGust) * 2.25;
            vx = wx * (0.55 + 0.25 * (1.0 - species.mass()));
            vz = wz * (0.55 + 0.25 * (1.0 - species.mass()));
            vy = Math.clamp(liftBoost, 1.4, 6.2);
            fly(Mth.floor(x), Mth.floor(y), Mth.floor(z), true, TICK);
            return;
        }

        // Dry ground skittering / sliding under moderate wind before full takeoff (inversely damped by surfaceGrip)
        if (species.canSkitterOnGround(wSpeed, wetness, surfaceGrip)) {
            double slip = ((0.14 + 0.22 * (1.0 - species.mass())) * (1.0 - 0.65 * wetness)) / Math.max(0.5, surfaceGrip);
            double sx = wx * slip * TICK;
            double sz = wz * slip * TICK;
            if (sx * sx + sz * sz > 1e-6) {
                // Exact zero-allocation interior skitter fast-path when staying strictly inside one dry air block
                // on top of an unchanged dry full-cube block (preserves exact RNG, position, ledge drop & water entry!)
                int curBx = Mth.floor(x), curBy = Mth.floor(y + 0.02), curBz = Mth.floor(z);
                double nx = x + sx, nz = z + sz;
                if (Mth.floor(nx) == curBx && Mth.floor(nz) == curBz
                        && supportState != null
                        && supportPos == BlockPos.asLong(curBx, curBy - 1, curBz)
                        && Math.abs(y - (curBy + 0.010)) < 1e-4
                        && RainTrace.loaded(level, curBx, curBz)) {
                    BlockState airSt = level.getBlockState(cursor.set(curBx, curBy, curBz));
                    if (airSt.isAir() && airSt.getFluidState().isEmpty()) {
                        BlockState supNow = level.getBlockState(cursor.set(curBx, curBy - 1, curBz));
                        if (supNow == supportState && supNow.getFluidState().isEmpty()
                                && (supNow.getBlock() instanceof DynamicBranchBlock
                                        ? DynamicBranchBlock.radius(supNow) == 8
                                        : supNow.isCollisionShapeFullBlock(level, cursor))) {
                            floatYaw += (random.nextDouble() - 0.5) * 0.28 * slip;
                            setPos(nx, curBy + 0.010, nz);
                            return;
                        }
                    }
                }
                Vec3 from = new Vec3(x, y + 0.02, z);
                Vec3 to = new Vec3(nx, y + 0.02, nz);
                if (RainTrace.loaded(level, from, to) && RainTrace.clip(level, from, to).getType() == HitResult.Type.MISS) {
                    BlockHitResult groundCheck = RainTrace.clip(level, to, to.add(0, -0.14, 0));
                    if (groundCheck.getType() == HitResult.Type.MISS) {
                        // Skittered off a ledge, cliff, or roof edge -> airborne again!
                        state = STATE_AIRBORNE;
                        supportState = null;
                        tumbling = false;
                        vx = wx * 0.45;
                        vz = wz * 0.45;
                        vy = -0.25;
                        setPos(to.x, y, to.z);
                        return;
                    } else if (waterSurface(level, groundCheck)) {
                        // Blown off the bank right onto the water surface!
                        enterFloating(groundCheck, wx * 0.35, wz * 0.35);
                        return;
                    } else {
                        floatYaw += (random.nextDouble() - 0.5) * 0.28 * slip;
                        supportPos = groundCheck.getBlockPos().asLong();
                        supportState = level.getBlockState(groundCheck.getBlockPos());
                        surfaceGrip = surfaceGrip(supportState);
                        setPos(to.x, groundCheck.getLocation().y + 0.010, to.z);
                        return;
                    }
                }
            }
        }

        if ((age & 7) == 0) {
            if (supportState == null || level.getBlockState(cursor.set(supportPos)) != supportState) {
                var support = RainTrace.clip(level, new Vec3(x, y + 0.02, z), new Vec3(x, y - 0.07, z));
                if (support.getType() == HitResult.Type.MISS) {
                    state = STATE_AIRBORNE;
                    supportState = null;
                } else if (waterSurface(level, support)) {
                    enterFloating(support, 0.0, 0.0);
                } else {
                    supportPos = support.getBlockPos().asLong();
                    supportState = level.getBlockState(support.getBlockPos());
                    surfaceGrip = surfaceGrip(supportState);
                }
            }
        }
    }

    private void tickFloating() {
        if (age >= stateEnd) {
            remove();
            return;
        }

        // Fierce gale gust can skim-lift a freshly landed dry/waxy leaf back off water (spindrift)
        if (age >= reloftCooldown && !inWaterfall
                && species.canRipOffWater(wSpeed, wy, wGust, wetness)
                && random.nextFloat() < 0.09f) {
            state = STATE_AIRBORNE;
            reloftCooldown = age + 30;
            tumbling = !species.needle() && wGust > 0.45;
            sinkDepth = 0.0;
            vx = wx * 0.65;
            vz = wz * 0.65;
            vy = Math.max(1.8, 1.5 + wy * 0.6 + wGust * 1.9);
            fly(Mth.floor(x), Mth.floor(y), Mth.floor(z), true, TICK);
            return;
        }

        // Sample water flow vector with gentle spatial smoothing across block boundaries
        int bx = Mth.floor(x), by = Mth.floor(y - 0.04), bz = Mth.floor(z);
        FluidState centerFluid = level.getFluidState(cursor.set(bx, by, bz));
        if (!centerFluid.is(FluidTags.WATER)) {
            // Check 1 block below in case of waterfall crest or shallow step
            centerFluid = level.getFluidState(cursor.set(bx, by - 1, bz));
            if (centerFluid.is(FluidTags.WATER)) by--;
        }
        if (!centerFluid.is(FluidTags.WATER)) {
            state = STATE_AIRBORNE;
            inWaterfall = false;
            return;
        }

        boolean fallingWater = isFallingWater(centerFluid);
        Vec3 flow = centerFluid.getFlow(level, cursor.set(bx, by, bz));

        // Sample connected water neighbors only (never pulls a floating leaf toward a drain behind a solid wall!)
        double flowX = flow.x, flowZ = flow.z;
        double flowCurl = 0.0;
        if (!farLod) {
            Vec3 fE = connectedNeighborWaterFlow(bx, by, bz, 1, 0);
            Vec3 fW = connectedNeighborWaterFlow(bx, by, bz, -1, 0);
            Vec3 fS = connectedNeighborWaterFlow(bx, by, bz, 0, 1);
            Vec3 fN = connectedNeighborWaterFlow(bx, by, bz, 0, -1);
            double wSum = 0.60;
            double sxFlow = flow.x * 0.60, szFlow = flow.z * 0.60;
            if (fE != null) { sxFlow += fE.x * 0.10; szFlow += fE.z * 0.10; wSum += 0.10; }
            if (fW != null) { sxFlow += fW.x * 0.10; szFlow += fW.z * 0.10; wSum += 0.10; }
            if (fS != null) { sxFlow += fS.x * 0.10; szFlow += fS.z * 0.10; wSum += 0.10; }
            if (fN != null) { sxFlow += fN.x * 0.10; szFlow += fN.z * 0.10; wSum += 0.10; }
            flowX = sxFlow / wSum;
            flowZ = szFlow / wSum;
            double eZ = fE != null ? fE.z : flow.z;
            double wZ = fW != null ? fW.z : flow.z;
            double sX = fS != null ? fS.x : flow.x;
            double nX = fN != null ? fN.x : flow.x;
            flowCurl = ((eZ - wZ) - (sX - nX)) * 0.5;
        }

        // Waterfall plunge physics: ride falling water rapidly down cascades into plunge pools!
        if (fallingWater) {
            inWaterfall = true;
            wetness = Math.min(1.0, wetness + 0.018);
            terminal = species.terminalSpeed(sizeFrac, wetness);
            vx = vx * 0.85 + (flowX * 1.4 + wx * 0.12) * 0.15;
            vz = vz * 0.85 + (flowZ * 1.4 + wz * 0.12) * 0.15;
            vy = Math.max(-5.8, vy - 0.55);
            double nx = x + vx * TICK, ny = y + vy * TICK, nz = z + vz * TICK;
            if (!RainTrace.loaded(level, Mth.floor(nx), Mth.floor(nz))) {
                state = STATE_AIRBORNE;
                inWaterfall = false;
                return;
            }
            // Check if plunge pool reached below
            FluidState nextFluid = level.getFluidState(cursor.set(Mth.floor(nx), Mth.floor(ny - 0.1), Mth.floor(nz)));
            boolean stillFalling = isFallingWater(nextFluid);
            if (!stillFalling && nextFluid.is(FluidTags.WATER)) {
                // Reached plunge pool! Radial splash outflow + resurface
                inWaterfall = false;
                double splashAng = random.nextDouble() * Math.TAU;
                double splashSpd = 0.9 + random.nextDouble() * 1.1;
                vx = flowX * 1.8 + Math.cos(splashAng) * splashSpd;
                vz = flowZ * 1.8 + Math.sin(splashAng) * splashSpd;
                vy = 0.0;
                double surfY = Mth.floor(ny) + nextFluid.getHeight(level, cursor.set(Mth.floor(nx), Mth.floor(ny), Mth.floor(nz)));
                setPos(nx, surfY + 0.018, nz);
                return;
            }
            setPos(nx, ny, nz);
            return;
        }
        inWaterfall = false;

        // Water-surface hydrodynamic step (river current + wind surface drag + inertia)
        species.stepWaterFloat(vx, vz, flowX, flowZ, wx, wz, wetness, TICK, velBuf);
        vx = velBuf[0];
        vz = velBuf[1];
        vy = 0.0;

        // Rotate smoothly with eddy vorticity + gentle wind torque
        double targetYawRate = flowCurl * 0.95 + Math.sin(age * 0.04 + phase) * (0.04 + 0.025 * Math.min(wSpeed, 12.0));
        flowYawRate += (targetYawRate - flowYawRate) * 0.18;
        floatYaw += flowYawRate * TICK;

        double stepX = vx * TICK, stepZ = vz * TICK;
        Vec3 from = new Vec3(x, y + 0.03, z);
        Vec3 to = new Vec3(x + stepX, y + 0.03, z + stepZ);
        if (!RainTrace.loaded(level, from, to)) {
            // Reached loaded border while floating on a river -> keep drifting if still inside keepRadius
            setPos(to.x, y, to.z);
            return;
        }

        // Tangential bank/boulder/lily-pad sliding using solid-only clip (never jams on flowing water level steps!)
        BlockHitResult horizHit = RainTrace.clipSolid(level, from, to);
        if (horizHit.getType() != HitResult.Type.MISS) {
            Vec3 slideX = new Vec3(x + stepX, y + 0.03, z);
            Vec3 slideZ = new Vec3(x, y + 0.03, z + stepZ);
            boolean xFree = Math.abs(stepX) > 1e-5 && RainTrace.clipSolid(level, from, slideX).getType() == HitResult.Type.MISS;
            boolean zFree = Math.abs(stepZ) > 1e-5 && RainTrace.clipSolid(level, from, slideZ).getType() == HitResult.Type.MISS;
            if (xFree && (!zFree || Math.abs(stepX) >= Math.abs(stepZ))) {
                to = slideX;
                vz *= -0.15;
            } else if (zFree) {
                to = slideZ;
                vx *= -0.15;
            } else {
                // Gently stranded/bobbing against a riverbank pocket
                to = from;
                vx *= 0.25;
                vz *= 0.25;
            }
        }

        // Track exact water surface height (handles sloped streams, gentle cascades, waves, and shore beaching)
        BlockHitResult surface = RainTrace.clip(level, to.add(0, 0.22, 0), to.add(0, -0.85, 0));
        if (surface.getType() == HitResult.Type.MISS) {
            // Rode right off the lip of a waterfall into open air!
            state = STATE_AIRBORNE;
            vx = vx * 1.15;
            vz = vz * 1.15;
            vy = -0.85;
            setPos(to.x, y - 0.04, to.z);
            return;
        }

        if (!waterSurface(level, surface)) {
            // Beached onto a sandbar, shoreline, lily pad, or river log!
            land(surface);
            return;
        }

        // Waterlogging: near end of water float life, gently sink a few cm while fading out
        double lifeFrac = (double) (age - stateStart) / Math.max(1, stateEnd - stateStart);
        if (lifeFrac > 0.88) {
            sinkDepth = Math.min(0.055, (lifeFrac - 0.88) / 0.12 * 0.055);
        } else {
            sinkDepth = 0.0;
        }
        double rippleBob = Math.sin(age * 0.19 + phase + x * 0.9 + z * 0.7) * (0.004 + 0.004 * Math.min(wSpeed / 10.0, 1.0));
        setPos(to.x, surface.getLocation().y + 0.017 + rippleBob - sinkDepth, to.z);
    }

    private void tickPinned() {
        double nx = pinFace.getStepX(), nz = pinFace.getStepZ();
        double pushSpeed = -(wx * nx + wz * nz);
        double releaseThreshold = species.needle() ? 1.85 : (1.05 + 0.45 * species.mass());

        if (age >= stateEnd || pushSpeed < releaseThreshold) {
            releaseFromPin(nx, nz, false);
            return;
        }

        // Tangential creep along bark / branch / wall surface toward the open lateral edge
        double tanX = wx + pushSpeed * nx;
        double tanZ = wz + pushSpeed * nz;
        double creepX = tanX * 0.25 * TICK;
        double creepZ = tanZ * 0.25 * TICK;
        double creepY = (wy * 0.20 - 0.16 * terminal) * TICK;

        double nxPos = x + creepX, nyPos = y + creepY, nzPos = z + creepZ;
        Vec3 probeFrom = new Vec3(nxPos + nx * 0.015, nyPos, nzPos + nz * 0.015);
        Vec3 probeInto = new Vec3(nxPos - nx * 0.085, nyPos, nzPos - nz * 0.085);
        if (!RainTrace.loaded(level, probeFrom, probeInto)) {
            state = STATE_AIRBORNE;
            return;
        }
        BlockHitResult stillPinned = RainTrace.clip(level, probeFrom, probeInto);
        if (stillPinned.getType() == HitResult.Type.MISS) {
            // Reached the edge of the trunk or branch! Peel off into separated shear layer
            setPos(nxPos, nyPos, nzPos);
            releaseFromPin(nx, nz, true);
            return;
        }
        Vec3 hitLoc = stillPinned.getLocation();
        setPos(hitLoc.x + nx * 0.012, nyPos, hitLoc.z + nz * 0.012);
    }

    private void releaseFromPin(double nx, double nz, boolean edgePeel) {
        state = STATE_AIRBORNE;
        lastUnpinPos = supportPos;
        repinCooldown = age + 24;
        supportState = null;
        double push = -(wx * nx + wz * nz);
        double tanX = wx + Math.max(0.0, push) * nx;
        double tanZ = wz + Math.max(0.0, push) * nz;
        if (edgePeel) {
            vx = tanX * 1.28 + nx * 0.25;
            vz = tanZ * 1.28 + nz * 0.25;
            vy = Math.max(-terminal, wy * 0.65 + 0.40);
        } else {
            vx = tanX * 0.78 + nx * 0.42;
            vz = tanZ * 0.78 + nz * 0.42;
            vy = wy * 0.35 - terminal * 0.50;
        }
    }

    private void tickSnagged() {
        // Verify the actual foliage/branch support block still exists (ignoring LeavesBlock.DISTANCE changes!)
        BlockState curSupport = level.getBlockState(cursor.set(supportPos));
        boolean supportGone = !curSupport.is(BlockTags.LEAVES) && !(curSupport.getBlock() instanceof DynamicBranchBlock);
        double shakeThreshold = 4.5 + 4.5 * species.mass();
        if (supportGone || age >= stateEnd || wSpeed > shakeThreshold || wGust > 0.55) {
            state = STATE_AIRBORNE;
            snagCooldown = age + 14;
            tumbling = false;
            vx = wx * 0.60;
            vz = wz * 0.60;
            vy = wy * 0.35 - terminal * 0.70;
        }
    }

    private void fly(int bx, int by, int bz, boolean loaded, double dt) {
        // Advance species-specific pendulum rocking phase
        rockPhase += (0.11 + 0.075 * terminal) * species.rockFreq() * (dt / TICK);

        tumbling = species.stepAirborneDynamic(vx, vy, vz, pitchAngle, pitchVel, tumbling,
                wx, wy, wz, wSpeed, wGust, terminal, rockPhase, wetness, dt, dynBuf);
        vx = dynBuf[0];
        vy = dynBuf[1];
        vz = dynBuf[2];
        pitchAngle = dynBuf[3];
        pitchVel = dynBuf[4];

        double nx = x + vx * dt, ny = y + vy * dt, nz = z + vz * dt;
        int tx = Mth.floor(nx), ty = Mth.floor(ny), tz = Mth.floor(nz);

        // Long-range glide across unloaded chunks: ends cleanly at lastKnownGroundY (no artificial +2 trampoline bounce!)
        boolean targetLoaded = loaded && ((tx >> 4) == (bx >> 4) && (tz >> 4) == (bz >> 4)
                || RainTrace.loaded(level, tx, tz));
        if (!targetLoaded) {
            if (ny <= lastKnownGroundY) {
                remove();
                return;
            }
            setPos(nx, ny, nz);
            return;
        }

        // Fast convex-hull air path when strictly inside 1–2 face-adjacent air blocks
        int manhattan = Math.abs(tx - bx) + Math.abs(ty - by) + Math.abs(tz - bz);
        if (manhattan == 0) {
            if (level.getBlockState(cursor.set(bx, by, bz)).isAir()) {
                setPos(nx, ny, nz);
                return;
            }
        } else if (manhattan == 1) {
            if (level.getBlockState(cursor.set(bx, by, bz)).isAir()
                    && level.getBlockState(cursor.set(tx, ty, tz)).isAir()) {
                setPos(nx, ny, nz);
                return;
            }
        }

        Vec3 here = new Vec3(x, y, z), to = new Vec3(nx, ny, nz);
        if (!RainTrace.loaded(level, here, to)) {
            setPos(nx, ny, nz);
            return;
        }
        BlockHitResult hit = RainTrace.clip(level, here, to);
        if (hit.getType() == HitResult.Type.MISS) {
            setPos(nx, ny, nz);
            return;
        }

        BlockPos hitPos = hit.getBlockPos();
        BlockState hitState = level.getBlockState(hitPos);
        Vec3 point = hit.getLocation();
        Direction side = hit.getDirection();

        // Porous canopy interaction: LeavesBlock is a porous medium, never a rigid concrete block
        if (hitState.is(BlockTags.LEAVES)) {
            handleLeavesContact(hit, point, side, nx, ny, nz);
            return;
        }

        if (side == Direction.UP) {
            lastKnownGroundY = point.y;
            land(hit);
            return;
        }
        if (side == Direction.DOWN) {
            // Bumped underside of an overhang / branch: slide horizontally underneath
            vy = Math.min(vy, -0.35);
            setPos(point.x, point.y - 0.015, point.z);
            return;
        }

        // Vertical face contact (tree trunk, DynamicBranchBlock, wall, cliff, fence)
        double fnx = side.getStepX(), fnz = side.getStepZ();
        double pushSpeed = -(wx * fnx + wz * fnz);
        double tanX = wx + pushSpeed * fnx;
        double tanZ = wz + pushSpeed * fnz;
        double tanSpeed = Math.hypot(tanX, tanZ);
        long posKey = hitPos.asLong();

        if ((age >= repinCooldown || posKey != lastUnpinPos)
                && ObstacleDeflection.shouldPin(pushSpeed, tanSpeed, wetness, species.needle())) {
            state = STATE_PINNED;
            stateStart = age;
            stateEnd = age + ObstacleDeflection.maxPinTicks(species.needle(), wetness, random.nextDouble());
            pinFace = side;
            supportPos = posKey;
            supportState = hitState;
            setPos(point.x + fnx * 0.012, point.y, point.z + fnz * 0.012);
            vx = vy = vz = 0;
            return;
        }

        // Glancing deflection / skimming around trunk or wall
        if (side.getAxis() == Direction.Axis.X) {
            vx = fnx * 0.28;
            vz = vz * 0.90 + (Math.abs(tanZ) > 0.1 ? Math.signum(tanZ) * 0.50 : (random.nextBoolean() ? 0.38 : -0.38));
        } else {
            vz = fnz * 0.28;
            vx = vx * 0.90 + (Math.abs(tanX) > 0.1 ? Math.signum(tanX) * 0.50 : (random.nextBoolean() ? 0.38 : -0.38));
        }
        Vec3 start = point.add(fnx * 0.018, 0.0, fnz * 0.018);
        setPos(start.x, start.y, start.z);
    }

    private void handleLeavesContact(BlockHitResult hit, Vec3 point, Direction side, double nx, double ny, double nz) {
        if (age < snagCooldown) {
            vx *= 0.82;
            vy *= 0.82;
            vz *= 0.82;
            setPos(nx, ny, nz);
            return;
        }
        double speedMag = Math.sqrt(vx * vx + vy * vy + vz * vz);
        double incCos = speedMag > 1e-4
                ? (vx * side.getStepX() + vy * side.getStepY() + vz * side.getStepZ()) / speedMag
                : -1.0;
        int mode = ObstacleDeflection.classifyCrownContact(incCos, species.needle(), random.nextDouble());

        if (mode == ObstacleDeflection.CROWN_BRUSH) {
            double fnx = side.getStepX(), fny = side.getStepY(), fnz = side.getStepZ();
            double vn = vx * fnx + vy * fny + vz * fnz;
            if (vn < 0) {
                vx -= vn * fnx * 1.12;
                vy -= vn * fny * 1.12;
                vz -= vn * fnz * 1.12;
            }
            if (side == Direction.UP && Math.hypot(vx, vz) < 0.8) {
                double a = random.nextDouble() * Math.TAU;
                vx += Math.cos(a) * 0.95;
                vz += Math.sin(a) * 0.95;
            }
            setPos(point.x + fnx * 0.025, point.y + fny * 0.025, point.z + fnz * 0.025);
        } else if (mode == ObstacleDeflection.CROWN_SNAG) {
            state = STATE_SNAGGED;
            stateStart = age;
            stateEnd = age + ObstacleDeflection.snagTicks(species.needle(), random.nextDouble());
            supportPos = hit.getBlockPos().asLong();
            supportState = level.getBlockState(hit.getBlockPos());
            setPos(point.x + side.getStepX() * 0.015, point.y + side.getStepY() * 0.015, point.z + side.getStepZ() * 0.015);
            vx = vy = vz = 0;
        } else {
            snagCooldown = age + 10;
            vx = vx * 0.48 + (random.nextDouble() - 0.5) * 0.55;
            vy = Math.min(vy * 0.48, -terminal * 0.55);
            vz = vz * 0.48 + (random.nextDouble() - 0.5) * 0.55;
            setPos(nx, ny, nz);
        }
    }

    private void land(BlockHitResult hit) {
        BlockPos p = hit.getBlockPos();
        if (level.getFluidState(p).is(FluidTags.LAVA)) {
            remove();
            return;
        }
        if (waterSurface(level, hit)) {
            enterFloating(hit, vx * 0.32, vz * 0.32);
            return;
        }
        Vec3 point = hit.getLocation();
        supportPos = p.asLong();
        supportState = level.getBlockState(p);
        surfaceGrip = surfaceGrip(supportState);
        state = STATE_RESTING;
        stateStart = age;
        stateEnd = age + species.groundRestTicks(random.nextDouble());
        floatYaw = phase + (float) (tumbleSpin * 0.4);
        setPos(point.x, point.y + 0.010, point.z);
        vx = vy = vz = 0;
    }

    /** Surface grip multiplier scaling ground lift-off & skitter friction (ice 0.55 .. mud/roots 1.85). */
    static double surfaceGrip(BlockState state) {
        if (state == null) return 1.0;
        if (state.is(BlockTags.ICE) || state.is(Blocks.ICE) || state.is(Blocks.PACKED_ICE)
                || state.is(Blocks.BLUE_ICE) || state.is(Blocks.FROSTED_ICE)) {
            return 0.55;
        }
        if (state.is(Blocks.MUD) || state.is(Blocks.MUDDY_MANGROVE_ROOTS) || state.is(Blocks.ROOTED_DIRT)
                || state.is(Blocks.SOUL_SAND) || state.getBlock() instanceof DynamicSurfaceRootBlock) {
            return 1.85;
        }
        if (state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.PALE_MOSS_BLOCK) || state.is(Blocks.PODZOL)
                || state.is(BlockTags.LEAVES) || state.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock
                || state.is(BlockTags.SNOW) || state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK)
                || state.is(BlockTags.WOOL)) {
            return 1.40;
        }
        if (state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.STONE_BRICKS)
                || state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE) || state.is(Blocks.GRANITE)
                || state.is(Blocks.DIORITE) || state.is(Blocks.ANDESITE) || state.is(Blocks.TUFF)
                || state.is(Blocks.COBBLESTONE) || state.is(Blocks.SMOOTH_STONE) || state.is(Blocks.POLISHED_ANDESITE)
                || state.is(Blocks.POLISHED_DIORITE) || state.is(Blocks.POLISHED_GRANITE) || state.is(Blocks.GLASS)) {
            return 0.80;
        }
        return 1.00;
    }

    /** Returns neighbor water flow only if the neighbor is water AND unobstructed by a solid wall between the two cells. */
    private Vec3 connectedNeighborWaterFlow(int bx, int by, int bz, int dx, int dz) {
        int nx = bx + dx, nz = bz + dz;
        if (!RainTrace.loaded(level, nx, nz)) return null;
        FluidState nf = level.getFluidState(cursor.set(nx, by, nz));
        if (!nf.is(FluidTags.WATER)) return null;
        BlockState curSt = level.getBlockState(cursor.set(bx, by, bz));
        BlockState nbSt = level.getBlockState(cursor.set(nx, by, nz));
        if (!curSt.getCollisionShape(level, cursor.set(bx, by, bz)).isEmpty()
                || !nbSt.getCollisionShape(level, cursor.set(nx, by, nz)).isEmpty()) {
            Vec3 from = new Vec3(bx + 0.5, by + 0.5, bz + 0.5);
            Vec3 to = new Vec3(nx + 0.5, by + 0.5, nz + 0.5);
            if (RainTrace.clipSolid(level, from, to).getType() != HitResult.Type.MISS) {
                return null;
            }
        }
        return nf.getFlow(level, cursor.set(nx, by, nz));
    }

    private void enterFloating(BlockHitResult hit, double entryVx, double entryVz) {
        Vec3 point = hit.getLocation();
        supportPos = hit.getBlockPos().asLong();
        supportState = null;
        state = STATE_FLOATING;
        stateStart = age;
        int floatDuration = species.waterFloatTicks(random.nextDouble());
        stateEnd = age + floatDuration;
        // Extend total lifetime when landing in water so leaves can drift hundreds of blocks down rivers!
        if (lifetime < Math.min(MAX_TOTAL_AGE, stateEnd + 40)) {
            lifetime = Math.min(MAX_TOTAL_AGE, stateEnd + 40);
        }
        sinkDepth = 0.0;
        inWaterfall = false;
        floatYaw = phase + (tumbleSpin * 0.4);
        vx = entryVx;
        vz = entryVz;
        vy = 0.0;
        // Gentle splash wetness boost on water entry (less for waxy Mangrove/Jungle/Spruce)
        wetness = Math.min(1.0, wetness + 0.14 * (1.0 - 0.65 * species.waxyCoat()));
        terminal = species.terminalSpeed(sizeFrac, wetness);
        setPos(point.x, point.y + 0.017, point.z);
    }

    /** Vertically falling waterfall column: non-source water at full amount 8. */
    private static boolean isFallingWater(FluidState fluid) {
        return fluid.is(FluidTags.WATER) && !fluid.isSource() && fluid.getAmount() >= 8;
    }

    /** VoxelShape.max for the Y axis takes Z first, X second. A waterlogged top slab is a solid landing. */
    static boolean waterSurface(BlockGetter level, BlockHitResult hit) {
        BlockPos p = hit.getBlockPos();
        FluidState fluid = level.getFluidState(p);
        if (!fluid.is(Fluids.WATER) && !fluid.is(FluidTags.WATER)) return false;
        Vec3 point = hit.getLocation();
        double solid = level.getBlockState(p).getCollisionShape(level, p)
                .max(Direction.Axis.Y, point.z - p.getZ(), point.x - p.getX());
        return point.y - p.getY() > solid + 1e-5;
    }

    private void rotate() {
        if (state == STATE_FLOATING) {
            if (inWaterfall) {
                tumbleSpin += 0.35;
                pose.rotationYXZ((float) floatYaw, (float) tumbleSpin, (float) (phase + tumbleSpin * 0.5));
                return;
            }
            // Flat on water surface with gentle wind-ripple pitch/roll + current-vorticity yaw rotation
            double flowSpd = Math.hypot(vx, vz);
            double ripple = 0.04 + 0.09 * Math.min(1.0, (wSpeed * 0.06 + flowSpd * 0.25));
            float pitchRip = (float) (Math.sin(age * 0.23 + phase) * ripple);
            float rollRip = (float) (Math.cos(age * 0.19 + phase * 1.3) * ripple);
            pose.rotationX(-HALF_PI + pitchRip).rotateY(rollRip).rotateZ((float) floatYaw);
            return;
        }
        if (state == STATE_RESTING) {
            // Subtle edge tremor when wind is nearly strong enough to lift the leaf off the ground!
            float shiver = species.canSkitterOnGround(wSpeed, wetness, surfaceGrip)
                    ? (float) (Math.sin(age * 1.15 + phase) * 0.14 * (1.0 - 0.5 * species.mass()))
                    : 0f;
            pose.rotationX(-HALF_PI + shiver).rotateZ((float) floatYaw);
            return;
        }
        if (state == STATE_PINNED) {
            float faceYaw = switch (pinFace) {
                case SOUTH -> 0f;
                case NORTH -> (float) Math.PI;
                case EAST -> HALF_PI;
                case WEST -> -HALF_PI;
                default -> 0f;
            };
            float tremor = (float) (Math.sin(age * 1.35 + phase) * 0.14);
            pose.rotationYXZ(faceYaw + tremor, tremor * 0.5f, (float) (phase + tremor * 0.4));
            return;
        }
        if (state == STATE_SNAGGED) {
            float wiggle = (float) (Math.sin(age * 0.85 + phase) * 0.25);
            pose.rotationYXZ((float) phase, -0.5f + wiggle, wiggle);
            return;
        }

        // Airborne 6-DOF species-differentiated orientation
        double speedH = Math.hypot(vx, vz);
        double yaw = speedH > 0.15 ? Math.atan2(vx, vz) : Math.atan2(wx, wz);

        if (species.needle()) {
            // Spruce needles: aerodynamic dart alignment along trajectory with crisp axial twist spin
            double pitch = Math.atan2(-vy, Math.max(0.25, speedH)) - 0.5 * Math.PI;
            double lean = Math.clamp(pitch, -1.32, 1.32) + 0.06 * Math.sin(rockPhase);
            pose.rotationYXZ((float) yaw, (float) lean, 0f).rotateY((float) (phase + 0.28 * age));
            return;
        }

        // Dynamic 2-regime flutter / autorotating tumble driven directly by stepAirborneDynamic
        double dryFactor = 1.0 - 0.68 * wetness;
        if (tumbling) {
            tumbleSpin += pitchVel * TICK;
        }
        double climbTilt = Math.clamp(vy * (0.16 + 0.10 * species.glideRatio()), -0.68, 0.68);
        double bankRoll = Math.cos(rockPhase) * (0.48 + 0.35 * species.glideRatio()) * dryFactor;
        double baseFlat = species == SpeciesPhysics.JUNGLE ? -1.18
                : (species == SpeciesPhysics.CHERRY_PETAL || species == SpeciesPhysics.AZALEA_PETAL ? -1.25 : -0.98);
        double dynPitch = tumbling ? tumbleSpin : Math.clamp(pitchAngle, -1.15, 1.15);

        pose.rotationYXZ(
                (float) (yaw + 0.38 * species.flutterAmp() * Math.cos(rockPhase)),
                (float) (baseFlat + climbTilt + dynPitch),
                (float) (phase + bankRoll));
    }

    @Override public void extract(QuadParticleRenderState state, Camera camera, float partial) {
        if (removed) return;
        Vec3 eye = camera.position();
        float px = (float) (Mth.lerp(partial, xo, x) - eye.x);
        float py = (float) (Mth.lerp(partial, yo, y) - eye.y);
        float pz = (float) (Mth.lerp(partial, zo, z) - eye.z);

        // Gentle optical scale starting at 56 blocks, strictly capped at <= 2.15x (Plan 2.1 § 7.3)
        float dist = Mth.sqrt(px * px + py * py + pz * pz);
        float savedAlpha = alpha;
        if (dist > 56f) {
            float scale = Math.clamp(1.0f + (dist - 56f) * 0.0052f, 1.0f, 2.15f);
            quadSize = baseRadius * scale;
            float farFade = dist > 360f ? Math.clamp(1.0f - (dist - 360f) / 360f, 0.15f, 1.0f) : 1.0f;
            alpha = savedAlpha * (float) Math.pow(1.0 / scale, 0.52) * farFade;
        } else {
            quadSize = baseRadius;
        }

        render.set(previous).nlerp(pose, partial).normalize();
        uvFlip = faceCamera(render, px, py, pz) ? UvFlip.HORIZONTAL : UvFlip.NONE;
        extractRotatedQuad(state, render, px, py, pz, partial);
        alpha = savedAlpha;
    }

    /** The vanilla quad has a +Z normal. Invert its winding and U together when seen from behind. */
    static boolean faceCamera(Quaternionf q, float x, float y, float z) {
        float dot = 2 * (q.x * q.z + q.w * q.y) * x + 2 * (q.y * q.z - q.w * q.x) * y
                + (1 - 2 * (q.x * q.x + q.y * q.y)) * z;
        if (dot <= 0) return false;
        q.rotateY((float) Math.PI);
        return true;
    }

    @Override protected Layer getLayer() { return Layer.TRANSLUCENT; }
}

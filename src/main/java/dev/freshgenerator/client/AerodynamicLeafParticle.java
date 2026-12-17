package dev.freshgenerator.client;

import dev.freshgenerator.core.climate.LeafAerodynamics.Profile;
import dev.freshgenerator.core.climate.ObstacleDeflection;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import static dev.freshgenerator.core.climate.LeafAerodynamics.TICK;

/**
 * Full 6-DOF aerodynamic leaf & conifer needle particle in world space.
 *
 * <p>Supports upward flight on windward slopes and gust fronts, potential-flow curving around trunks
 * and walls, wind-pinning against vertical bark/branches with tangential slip-and-peel escape,
 * porous crown brushing/percolation through {@code LeavesBlock}, repeated gust re-lofting from rest,
 * far-distance LOD physics stepping, and sub-pixel readability conservation at 50-250 blocks.
 */
final class AerodynamicLeafParticle extends SingleQuadParticle {
    private static final int MAX_AGE = 20 * 75;
    private static final float HALF_PI = (float) (Math.PI * 0.5);
    private static final double FAR_LOD_SQ = 72.0 * 72.0;

    private static final int STATE_AIRBORNE = 0;
    private static final int STATE_RESTING = 1;
    private static final int STATE_PINNED = 2;
    private static final int STATE_SNAGGED = 3;

    private final Quaternionf previous = new Quaternionf(), pose = new Quaternionf(), render = new Quaternionf();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final double[] windBuf = new double[5];
    private final Profile profile;
    private final double phase, terminal, wetness, pickupSpeed;
    private final float baseRadius;

    private int state = STATE_AIRBORNE;
    private int stateStart, stateEnd;
    private int repinCooldown, reloftCooldown, snagCooldown;
    private long lastUnpinPos = Long.MIN_VALUE;
    private Direction pinFace = Direction.NORTH;

    private int lightX = Integer.MIN_VALUE, lightY, lightZ, cachedLight, lightTick = -100;
    private long supportPos;
    private BlockState supportState;
    private boolean water;

    // Full 3D velocity in blocks/s (vy > 0 means rising upward!)
    private double vx, vy, vz, spin;
    private double wx, wy, wz, wSpeed, wGust;
    private double simX, simY, simZ;
    private boolean farLod;

    AerodynamicLeafParticle(ClientLevel level, double x, double y, double z, TextureAtlasSprite sprite, int argb,
                            Profile profile, float radius, double wetness,
                            double wx, double wy, double wz, double wSpeed, double wGust) {
        super(level, x, y, z, sprite);
        this.profile = profile;
        this.wetness = wetness;
        this.baseRadius = radius * (0.87f + random.nextFloat() * 0.26f);
        this.wx = wx;
        this.wy = wy;
        this.wz = wz;
        this.wSpeed = wSpeed;
        this.wGust = wGust;
        this.phase = random.nextDouble() * Math.TAU;
        this.terminal = profile.terminalSpeed(random.nextDouble(), wetness);
        this.pickupSpeed = 4.2 + random.nextDouble() * 3.2;
        // Start with partial ambient wind momentum so detached leaves arc smoothly off crowns
        this.vx = wx * 0.45;
        this.vz = wz * 0.45;
        this.vy = wy * 0.35 - terminal * 0.30;
        this.simX = x;
        this.simY = y;
        this.simZ = z;
        this.lifetime = MAX_AGE;
        this.alpha = 0;
        this.quadSize = baseRadius;
        setSize(0.025f, 0.025f);
        setColor(((argb >>> 16) & 255) / 255f, ((argb >>> 8) & 255) / 255f, (argb & 255) / 255f);
        rotate();
        previous.set(pose);
        refreshLight(Mth.floor(x), Mth.floor(y), Mth.floor(z));
    }

    private void refreshLight(int bx, int by, int bz) {
        if (bx != lightX || by != lightY || bz != lightZ || age - lightTick >= 8) {
            lightX = bx;
            lightY = by;
            lightZ = bz;
            lightTick = age;
            cachedLight = super.getLightCoords(0f);
        }
    }

    @Override protected int getLightCoords(float partial) {
        return cachedLight;
    }

    @Override public void tick() {
        int bx = Mth.floor(x), by = Mth.floor(y), bz = Mth.floor(z);
        if (++age >= lifetime || removed || !RainTrace.loaded(level, bx, bz) || !ClientWindState.active(level)) {
            remove();
            return;
        }
        xo = x;
        yo = y;
        zo = z;
        previous.set(pose);

        // Determine distance to camera for far-LOD 2-tick stepping (smoothly interpolated every frame)
        Vec3 camPos = Minecraft.getInstance().gameRenderer.mainCamera().position();
        double cdx = x - camPos.x, cdy = y - camPos.y, cdz = z - camPos.z;
        farLod = (cdx * cdx + cdy * cdy + cdz * cdz) > FAR_LOD_SQ;

        if (farLod && state == STATE_AIRBORNE && ((age + (int) (phase * 7)) & 1) == 1) {
            // Half-step smooth kinematic carry between 2-tick physics samples
            setPos(x + vx * TICK, y + vy * TICK, z + vz * TICK);
            rotate();
            updateAlpha();
            return;
        }
        double dt = (farLod && state == STATE_AIRBORNE) ? (TICK * 2.0) : TICK;

        // Refresh 3D local wind + obstacle deflection field
        boolean needsWind = state != STATE_RESTING || water || wetness < 0.62;
        int windPeriod = state == STATE_AIRBORNE ? (farLod ? 4 : 2) : 5;
        if (needsWind && (age + (int) (phase * 4)) % windPeriod == 0) {
            boolean ok = farLod
                    ? ClientWindState.sampleAmbientInto(level, x, y, z, windBuf)
                    : ClientWindState.sampleInto(level, x, y, z, windBuf);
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

        switch (state) {
            case STATE_AIRBORNE -> fly(bx, by, bz, dt);
            case STATE_RESTING -> tickResting();
            case STATE_PINNED -> tickPinned();
            case STATE_SNAGGED -> tickSnagged();
        }

        rotate();
        refreshLight(Mth.floor(x), Mth.floor(y), Mth.floor(z));
        updateAlpha();
    }

    private void updateAlpha() {
        int endLimit = (state == STATE_RESTING) ? Math.min(lifetime, stateEnd) : lifetime;
        int remaining = endLimit - age;
        alpha = Math.clamp(Math.min(age / 4f, remaining / 12f), 0f, 1f);
    }

    private void tickResting() {
        if (age >= stateEnd) {
            remove();
            return;
        }
        if (water) {
            drift();
            return;
        }
        // Repeated gust re-lofting from ground, branches, roots, or roofs
        if (age >= reloftCooldown && age - stateStart > 6
                && profile.canLiftFromRest(wSpeed, wy, wGust, wetness, pickupSpeed)
                && random.nextFloat() < 0.14f) {
            state = STATE_AIRBORNE;
            supportState = null;
            reloftCooldown = age + 18;
            vx = wx * 0.55;
            vz = wz * 0.55;
            vy = Math.max(1.8, 1.4 + wy * 0.6 + wGust * 2.1);
            fly(Mth.floor(x), Mth.floor(y), Mth.floor(z), TICK);
            return;
        }
        if ((age & 7) == 0) {
            if (supportState == null || level.getBlockState(cursor.set(supportPos)) != supportState) {
                var support = RainTrace.clip(level, new Vec3(x, y, z), new Vec3(x, y - 0.055, z));
                if (support.getType() == HitResult.Type.MISS) {
                    state = STATE_AIRBORNE;
                    supportState = null;
                } else {
                    supportPos = support.getBlockPos().asLong();
                    supportState = level.getBlockState(support.getBlockPos());
                }
            }
        }
    }

    private void tickPinned() {
        double nx = pinFace.getStepX(), nz = pinFace.getStepZ();
        double pushSpeed = -(wx * nx + wz * nz);
        double releaseThreshold = profile.needle() ? 1.8 : 1.15;

        if (age >= stateEnd || pushSpeed < releaseThreshold) {
            releaseFromPin(nx, nz, false);
            return;
        }

        // Tangential creep along the bark / branch / wall surface toward the open lateral edge
        double tanX = wx + pushSpeed * nx;
        double tanZ = wz + pushSpeed * nz;
        double creepX = tanX * 0.24 * TICK;
        double creepZ = tanZ * 0.24 * TICK;
        double creepY = (wy * 0.18 - 0.16 * terminal) * TICK;

        double nxPos = x + creepX, nyPos = y + creepY, nzPos = z + creepZ;
        // Check if the trunk / branch / wall is still behind the leaf after creeping
        Vec3 probeFrom = new Vec3(nxPos + nx * 0.015, nyPos, nzPos + nz * 0.015);
        Vec3 probeInto = new Vec3(nxPos - nx * 0.085, nyPos, nzPos - nz * 0.085);
        if (!RainTrace.loaded(level, probeFrom, probeInto)) {
            remove();
            return;
        }
        BlockHitResult stillPinned = RainTrace.clip(level, probeFrom, probeInto);
        if (stillPinned.getType() == HitResult.Type.MISS) {
            // Reached the edge of the trunk or branch! Peel off into the separated shear layer to fly around it.
            setPos(nxPos, nyPos, nzPos);
            releaseFromPin(nx, nz, true);
            return;
        }
        // Keep glued just outside the exact voxel face (follows cylindrical DynamicBranchBlock radii smoothly)
        Vec3 hitLoc = stillPinned.getLocation();
        setPos(hitLoc.x + nx * 0.012, nyPos, hitLoc.z + nz * 0.012);
    }

    private void releaseFromPin(double nx, double nz, boolean edgePeel) {
        state = STATE_AIRBORNE;
        lastUnpinPos = supportPos;
        repinCooldown = age + 25;
        supportState = null;
        double push = -(wx * nx + wz * nz);
        double tanX = wx + Math.max(0.0, push) * nx;
        double tanZ = wz + Math.max(0.0, push) * nz;
        if (edgePeel) {
            // Vortex-shedding acceleration around the branch/trunk edge
            vx = tanX * 1.25 + nx * 0.25;
            vz = tanZ * 1.25 + nz * 0.25;
            vy = Math.max(-terminal, wy * 0.6 + 0.35);
        } else {
            vx = tanX * 0.75 + nx * 0.40;
            vz = tanZ * 0.75 + nz * 0.40;
            vy = wy * 0.35 - terminal * 0.5;
        }
    }

    private void tickSnagged() {
        if (age >= stateEnd || wSpeed > 7.5) {
            state = STATE_AIRBORNE;
            snagCooldown = age + 14;
            vx = wx * 0.55;
            vz = wz * 0.55;
            vy = wy * 0.30 - terminal * 0.75;
        }
    }

    private void fly(int bx, int by, int bz, double dt) {
        double flutterPhase = phase + age * 0.16;
        double sway = profile.flutter(flutterPhase, wetness);
        double targetVx = wx - sway * wz;
        double targetVz = wz + sway * wx;
        double horizRel = Math.hypot(wx - vx, wz - vz);

        vx = profile.approach(vx, targetVx, dt);
        vz = profile.approach(vz, targetVz, dt);
        vy = profile.stepVertical(vy, wy, horizRel, wSpeed, wGust, terminal, flutterPhase, wetness, dt);

        double nx = x + vx * dt, ny = y + vy * dt, nz = z + vz * dt;
        int tx = Mth.floor(nx), ty = Mth.floor(ny), tz = Mth.floor(nz);
        if ((tx >> 4) != (bx >> 4) || (tz >> 4) != (bz >> 4)) {
            if (!RainTrace.loaded(level, tx, tz)) {
                remove();
                return;
            }
        }

        // Fast convex-hull air path: skip raycast if segment stays inside 1 or 2 face-adjacent air blocks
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
            remove();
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

        // Porous canopy interaction: LeavesBlock is a porous medium, never a rigid concrete cube
        if (hitState.is(BlockTags.LEAVES)) {
            handleLeavesContact(hit, point, side, nx, ny, nz);
            return;
        }

        if (side == Direction.UP) {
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
                && ObstacleDeflection.shouldPin(pushSpeed, tanSpeed, wetness, profile.needle())) {
            // Pin flat against the bark / branch / wall ("упереться")
            state = STATE_PINNED;
            stateStart = age;
            stateEnd = age + ObstacleDeflection.maxPinTicks(profile.needle(), wetness, random.nextDouble());
            pinFace = side;
            supportPos = posKey;
            supportState = hitState;
            setPos(point.x + fnx * 0.012, point.y, point.z + fnz * 0.012);
            vx = vy = vz = 0;
            return;
        }

        // Glancing deflection / skimming around the trunk or wall
        if (side.getAxis() == Direction.Axis.X) {
            vx = fnx * 0.25;
            vz = vz * 0.90 + (Math.abs(tanZ) > 0.1 ? Math.signum(tanZ) * 0.45 : (random.nextBoolean() ? 0.35 : -0.35));
        } else {
            vz = fnz * 0.25;
            vx = vx * 0.90 + (Math.abs(tanX) > 0.1 ? Math.signum(tanX) * 0.45 : (random.nextBoolean() ? 0.35 : -0.35));
        }
        Vec3 start = point.add(fnx * 0.018, 0.0, fnz * 0.018);
        setPos(start.x, start.y, start.z);
    }

    private void handleLeavesContact(BlockHitResult hit, Vec3 point, Direction side, double nx, double ny, double nz) {
        if (age < snagCooldown) {
            // Already percolating through foliage: pass cleanly with damped drag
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
        int mode = ObstacleDeflection.classifyCrownContact(incCos, profile.needle(), random.nextDouble());

        if (mode == ObstacleDeflection.CROWN_BRUSH) {
            // Deflect and cascade around the outer foliage crown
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
            // Brief twig catch before gust / gravity shakes it loose
            state = STATE_SNAGGED;
            stateStart = age;
            stateEnd = age + ObstacleDeflection.snagTicks(profile.needle(), random.nextDouble());
            setPos(point.x + side.getStepX() * 0.015, point.y + side.getStepY() * 0.015, point.z + side.getStepZ() * 0.015);
            vx = vy = vz = 0;
        } else {
            // Porous percolation through foliage with drag & tumble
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
        Vec3 point = hit.getLocation();
        water = waterSurface(level, hit);
        supportPos = p.asLong();
        supportState = water ? null : level.getBlockState(p);
        state = STATE_RESTING;
        stateStart = age;
        stateEnd = age + profile.restTicks(water, random.nextDouble());
        setPos(point.x, point.y + (water ? 0.02 : 0.009), point.z);
        vx = vy = vz = 0;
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

    private void drift() {
        BlockPos below = BlockPos.containing(x, y - 0.04, z);
        Vec3 flow = level.getFluidState(below).getFlow(level, below);
        Vec3 from = new Vec3(x, y, z);
        Vec3 to = from.add((flow.x * 0.88 + wx * 0.032) * TICK, 0, (flow.z * 0.88 + wz * 0.032) * TICK);
        if (!RainTrace.loaded(level, from, to)) {
            remove();
            return;
        }
        if (RainTrace.clip(level, from, to).getType() != HitResult.Type.MISS) to = from;
        BlockHitResult surface = RainTrace.clip(level, to, to.add(0, -0.18, 0));
        if (surface.getType() == HitResult.Type.MISS) {
            state = STATE_AIRBORNE;
            water = false;
            setPos(to.x, to.y, to.z);
        } else if (!waterSurface(level, surface)) {
            land(surface);
        } else {
            setPos(to.x, surface.getLocation().y + 0.02, to.z);
        }
    }

    private void rotate() {
        if (state == STATE_RESTING) {
            pose.rotationX(-HALF_PI).rotateZ((float) phase);
            return;
        }
        if (state == STATE_PINNED) {
            // Lie flat against the vertical bark / branch / wall face with high-frequency wind tremor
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

        double speedH = Math.hypot(vx, vz);
        double flutter = phase + age * (0.12 + 0.08 * terminal);
        double yaw = speedH > 0.15 ? Math.atan2(vx, vz) : Math.atan2(wx, wz);
        if (profile.needle()) {
            double pitch = Math.atan2(-vy, Math.max(0.25, speedH)) - 0.5 * Math.PI;
            double lean = Math.clamp(pitch, -1.25, 1.25) + 0.08 * Math.sin(flutter);
            pose.rotationYXZ((float) yaw, (float) lean, 0).rotateY((float) (phase + 0.21 * age));
        } else {
            spin += Math.max(0.0, wSpeed - 3.6) * 0.048 * (1.0 - 0.72 * wetness);
            double climbTilt = Math.clamp(vy * 0.18, -0.55, 0.55);
            double flutterAngle = Math.sin(flutter) * (0.85 - 0.52 * wetness);
            pose.rotationYXZ((float) (yaw + 0.42 * Math.cos(flutter)),
                    (float) (-0.95 + climbTilt + flutterAngle + spin),
                    (float) (phase + 0.65 * Math.cos(flutter * 0.63)));
        }
    }

    @Override public void extract(QuadParticleRenderState state, Camera camera, float partial) {
        if (removed) return;
        Vec3 eye = camera.position();
        float px = (float) (Mth.lerp(partial, xo, x) - eye.x);
        float py = (float) (Mth.lerp(partial, yo, y) - eye.y);
        float pz = (float) (Mth.lerp(partial, zo, z) - eye.z);

        // Optical sub-pixel readability conservation at 44..256 blocks without making distant leaves look chunky
        float dist = Mth.sqrt(px * px + py * py + pz * pz);
        float savedAlpha = alpha;
        if (dist > 44f) {
            float scale = Math.clamp(1.0f + (dist - 44f) * 0.0095f, 1.0f, 2.25f);
            quadSize = baseRadius * scale;
            alpha = savedAlpha * (float) Math.pow(1.0 / scale, 0.58);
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

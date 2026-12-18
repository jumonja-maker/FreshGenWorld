package dev.freshgenerator.core.climate;

import dev.freshgenerator.core.climate.CrownSheddingModel.ChannelState;
import dev.freshgenerator.core.climate.CrownSheddingModel.SpeciesWearProfile;
import dev.freshgenerator.core.climate.LeafAerodynamics.SpeciesPhysics;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exhaustive numerical verification of Plan 2.1 (Steps 1, 2, and 3b):
 * C1 canopy smoothness, coastal sea-breeze scale, 8-way trunk deflection symmetry,
 * precipitation hysteresis/sleep/roof-wetness, 12-species calibrated aerodynamics,
 * 3D Galilean invariance, tumbling hysteresis, and 12-species crown wear conservation.
 */
class Plan21WindAndAerodynamicsTest {

    @Test void windFieldLocal3DIntoIsBitExactWithLocal3D() {
        WindField f = WindField.fromWorldSeed(7997996893261635396L);
        SplittableRandom rng = new SplittableRandom(0x51A1E5L);
        double[] out5 = new double[5];
        for (int i = 0; i < 1000; i++) {
            long tick = rng.nextLong(0L, 2_000_000L);
            WindField.Phase p = f.phaseAt(tick);
            double x = rng.nextDouble(-200_000.0, 200_000.0);
            double y = rng.nextDouble(40.0, 220.0);
            double z = rng.nextDouble(-200_000.0, 200_000.0);
            double groundY = rng.nextDouble(50.0, 140.0);
            double meanGroundY = groundY + rng.nextDouble(-30.0, 30.0);
            double gradX = rng.nextDouble(-1.2, 1.2);
            double gradZ = rng.nextDouble(-1.2, 1.2);
            double canopyTopY = groundY + (rng.nextBoolean() ? rng.nextDouble(0.0, 22.0) : 0.0);
            double wgX = rng.nextDouble(-0.5, 0.5);
            double wgZ = rng.nextDouble(-0.5, 0.5);
            double openWater = rng.nextDouble(0.0, 1.0);
            double temp = rng.nextDouble(-0.4, 1.8);
            long tod = rng.nextLong(0L, 24_000L);
            double rain = rng.nextBoolean() ? rng.nextDouble(0.0, 1.0) : 0.0;
            double thunder = rain > 0.0 ? rng.nextDouble(0.0, 1.0) : 0.0;
            double squall = rain > 0.0 ? rng.nextDouble(0.0, 1.0) : 0.0;
            double shelter = (i % 17 == 0) ? 0.0 : rng.nextDouble(0.0, 1.0);

            WindField.Wind ref = f.local3D(p, x, y, z, groundY, meanGroundY, gradX, gradZ,
                    canopyTopY, wgX, wgZ, openWater, temp, tod, rain, thunder, squall, shelter);
            f.local3DInto(p, x, y, z, groundY, meanGroundY, gradX, gradZ,
                    canopyTopY, wgX, wgZ, openWater, temp, tod, rain, thunder, squall, shelter, out5);

            assertEquals(Double.doubleToLongBits(ref.x()), Double.doubleToLongBits(out5[0]), "ux mismatch at " + i);
            assertEquals(Double.doubleToLongBits(ref.y()), Double.doubleToLongBits(out5[1]), "uy mismatch at " + i);
            assertEquals(Double.doubleToLongBits(ref.z()), Double.doubleToLongBits(out5[2]), "uz mismatch at " + i);
            assertEquals(Double.doubleToLongBits(ref.speed()), Double.doubleToLongBits(out5[3]), "speed mismatch at " + i);
            assertEquals(Double.doubleToLongBits(ref.gust()), Double.doubleToLongBits(out5[4]), "gust mismatch at " + i);

            // Also verify local3DIntoPrecomputed with TickParams and reused gustAt(p, x, z) is bit-exact!
            WindField.TickParams tp = f.tickParams(p.tick(), tod);
            double preGust = rain > 0.005 ? f.gustAt(p, x, z) : Double.NaN;
            double[] outPre = new double[5];
            f.local3DIntoPrecomputed(p, tp.synopticAngle(), tp.synopticSpeed(), tp.daySine(), tp.diurnal(),
                    x, y, z, groundY, meanGroundY, gradX, gradZ,
                    canopyTopY, wgX, wgZ, openWater, temp, rain, thunder, squall, shelter, preGust, outPre);
            assertEquals(Double.doubleToLongBits(ref.x()), Double.doubleToLongBits(outPre[0]), "pre ux mismatch at " + i);
            assertEquals(Double.doubleToLongBits(ref.y()), Double.doubleToLongBits(outPre[1]), "pre uy mismatch at " + i);
            assertEquals(Double.doubleToLongBits(ref.z()), Double.doubleToLongBits(outPre[2]), "pre uz mismatch at " + i);
            assertEquals(Double.doubleToLongBits(ref.speed()), Double.doubleToLongBits(outPre[3]), "pre speed mismatch at " + i);
            assertEquals(Double.doubleToLongBits(ref.gust()), Double.doubleToLongBits(outPre[4]), "pre gust mismatch at " + i);
        }
    }

    @Test void canopyBoundaryLayerIsC1SmoothAtAllJunctions() {
        WindField f = new WindField(42L, 0.25);
        WindField.Phase p = f.phaseAt(6000L);
        double eps = 1e-5;

        // 1. Check y = canopyTopY (82.0) and y = canopyTopY + 4 (86.0) with H = 18.0
        for (double yJoint : new double[]{82.0, 86.0}) {
            double hMid = evalHoriz(f, p, yJoint, 64.0, 82.0);
            double hLeft = evalHoriz(f, p, yJoint - eps, 64.0, 82.0);
            double hRight = evalHoriz(f, p, yJoint + eps, 64.0, 82.0);
            double dLeft = (hMid - hLeft) / eps;
            double dRight = (hRight - hMid) / eps;
            assertEquals(dLeft, dRight, 5e-4, "C1 derivative mismatch at y=" + yJoint + ": " + dLeft + " vs " + dRight);
        }

        // 2. Check H = 1.5 and H = 4.5 thickness blend junctions
        for (double hJoint : new double[]{1.5, 4.5}) {
            double y = 64.0 + hJoint + 1.0;
            double vMid = evalHoriz(f, p, y, 64.0, 64.0 + hJoint);
            double vLeft = evalHoriz(f, p, y, 64.0, 64.0 + hJoint - eps);
            double vRight = evalHoriz(f, p, y, 64.0, 64.0 + hJoint + eps);
            double dLeft = (vMid - vLeft) / eps;
            double dRight = (vRight - vMid) / eps;
            assertEquals(dLeft, dRight, 5e-4, "C1 derivative mismatch at H=" + hJoint + ": " + dLeft + " vs " + dRight);
        }
    }

    private static double evalHoriz(WindField f, WindField.Phase p, double y, double groundY, double canopyTopY) {
        return f.local3D(p, 0, y, 0, groundY, groundY, 0, 0, canopyTopY,
                0, 0, 0, 0.4, 6000L, 0, 0, 0, 1.0).horizontalSpeed();
    }

    @Test void coastalSeaBreezePreservesFullScaleAndReversesDayNight() {
        WindField f = new WindField(42L, 0.0);
        WindField.Phase p = f.phaseAt(6000L);
        // Daytime (clock 6000 -> daySine = +1): water on +X (waterGradX = +0.5) pulls air onto land (-X)
        WindField.Wind dayFlat = f.local3D(p, 0, 64, 0, 64, 64, 0, 0, 64, 0.0, 0.0, 0.0, 0.4, 6000L, 0, 0, 0, 1.0);
        WindField.Wind dayCoast = f.local3D(p, 0, 64, 0, 64, 64, 0, 0, 64, 0.5, 0.0, 0.0, 0.4, 6000L, 0, 0, 0, 1.0);
        double dayDelta = dayCoast.x() - dayFlat.x();
        assertTrue(dayDelta < -0.9, "Daytime sea breeze must pull strongly onshore (-X), got delta=" + dayDelta);

        // Nighttime (clock 18000 -> daySine = -1): reverses offshore (+X)
        WindField.Wind nightFlat = f.local3D(p, 0, 64, 0, 64, 64, 0, 0, 64, 0.0, 0.0, 0.0, 0.4, 18000L, 0, 0, 0, 1.0);
        WindField.Wind nightCoast = f.local3D(p, 0, 64, 0, 64, 64, 0, 0, 64, 0.5, 0.0, 0.0, 0.4, 18000L, 0, 0, 0, 1.0);
        double nightDelta = nightCoast.x() - nightFlat.x();
        assertTrue(nightDelta > 0.9, "Nighttime land breeze must push offshore (+X), got delta=" + nightDelta);
    }

    @Test void valleyChannelingHasNo180DegreeFlipAndLeewardDownwashIsSmooth() {
        WindField f = new WindField(0x1337BEEFL, 0.0);
        WindField.Phase p = f.phaseAt(6000L);
        WindField.Wind flat = f.local3D(p, 0, 75, 0, 64, 64, 0, 0, 64, 0, 0, 0, 0.4, 6000L, 0, 0, 0, 1.0);
        double baseAng = Math.atan2(flat.z(), flat.x());

        // Sweep valley wall normal smoothly across dead-on angle -> velocity must vary continuously with zero 180-deg jump
        WindField.Wind prev = null;
        for (int i = -10; i <= 10; i++) {
            double ang = baseAng + i * 0.01;
            WindField.Wind w = f.local3D(p, 0, 70, 0, 65, 90, Math.cos(ang) * 0.65, Math.sin(ang) * 0.65, 65,
                    0, 0, 0, 0.4, 6000L, 0, 0, 0, 1.0);
            if (prev != null) {
                double jump = Math.hypot(w.x() - prev.x(), w.z() - prev.z());
                assertTrue(jump < 0.35, "Discontinuous valley flip detected at step " + i + ": jump=" + jump);
            }
            prev = w;
        }

        // Moderate leeward slope produces smooth attached downwash without needing steep cliff threshold
        double ux = flat.x() / flat.horizontalSpeed(), uz = flat.z() / flat.horizontalSpeed();
        WindField.Wind leeMod = f.local3D(p, 0, 68, 0, 66, 66, -ux * 0.28, -uz * 0.28, 66,
                0, 0, 0, 0.4, 6000L, 0, 0, 0, 1.0);
        WindField.Wind flatLow = f.local3D(p, 0, 68, 0, 66, 66, 0, 0, 66,
                0, 0, 0, 0.4, 6000L, 0, 0, 0, 1.0);
        assertTrue(leeMod.y() < flatLow.y() - 0.3, "Moderate leeward slope must add attached downwash");
    }

    @Test void obstacleDeflectionIsMirrorSymmetricInAll8DirectionsAndSmoothAcrossAxisAndAsymmetry() {
        double[] outA = new double[3], outB = new double[3];
        // 8 wind directions around a symmetric trunk
        for (int k = 0; k < 8; k++) {
            double ang = k * (Math.PI / 4.0);
            double dirX = Math.cos(ang), dirZ = Math.sin(ang);
            double leftX = -dirZ, leftZ = dirX;
            double speed = 8.0;
            double ux = dirX * speed, uz = dirZ * speed;
            double d = 0.85, lat = 0.22;
            // Particle A on +left side, Particle B on -left side
            double toAx = d * dirX - lat * leftX, toAz = d * dirZ - lat * leftZ;
            double toBx = d * dirX + lat * leftX, toBz = d * dirZ + lat * leftZ;
            double dist = Math.hypot(toAx, toAz);

            ObstacleDeflection.deflect(ux, 0.0, uz, toAx / dist, toAz / dist, 1.0, dist, 0.5, 1.0, 1.0, 0.0, +lat, outA);
            ObstacleDeflection.deflect(ux, 0.0, uz, toBx / dist, toBz / dist, 1.0, dist, 0.5, 1.0, 1.0, 0.0, -lat, outB);

            double alongA = outA[0] * dirX + outA[2] * dirZ;
            double alongB = outB[0] * dirX + outB[2] * dirZ;
            double crossA = outA[0] * leftX + outA[2] * leftZ;
            double crossB = outB[0] * leftX + outB[2] * leftZ;
            assertEquals(alongA, alongB, 1e-9, "Longitudinal mismatch at dir " + k);
            assertEquals(0.0, crossA + crossB, 1e-9, "Transverse symmetry mismatch at dir " + k);
            assertTrue(crossA > 1.0 && crossB < -1.0, "Both sides must split around trunk at dir " + k);
        }

        // Smooth zero crossing at lateralOffset = 0 (no sudden flip on centerline)
        double[] centerOut = new double[3];
        ObstacleDeflection.deflect(8.0, 0.0, 0.0, 1.0, 0.0, 1.0, 0.85, 0.5, 1.0, 1.0, 0.0, 0.0, centerOut);
        assertEquals(0.0, centerOut[2], 1e-12);

        // Smooth C1 transition across |leftOpen - rightOpen| = 0.12 (monotonic, zero discontinuity at 0.12!)
        double prevZ = Double.NaN, prevDz = Double.NaN;
        for (int i = 0; i <= 150; i++) {
            double diff = i * 0.002;
            double leftOpen = 0.5 + diff * 0.5;
            double rightOpen = 0.5 - diff * 0.5;
            ObstacleDeflection.deflect(8.0, 0.0, 0.0, 1.0, 0.0, 1.0, 0.85, 0.5, leftOpen, rightOpen, 0.0, -0.04, outA);
            if (!Double.isNaN(prevZ)) {
                double dz = outA[2] - prevZ;
                assertTrue(Math.abs(dz) < 0.25, "Large jump at diff=" + diff + ": " + prevZ + " -> " + outA[2]);
                if (!Double.isNaN(prevDz)) {
                    assertTrue(Math.abs(dz - prevDz) < 0.03,
                            "Discontinuous slope kink at diff=" + diff + ": dz=" + dz + " vs prevDz=" + prevDz);
                }
                prevDz = dz;
            }
            prevZ = outA[2];
        }
    }

    @Test void worldPrecipitationTrackerHysteresisStartupSleepAndLocalRoofMemory() {
        WorldPrecipitationTracker tracker = new WorldPrecipitationTracker();

        // 1. Joining an already-raining world: no false startup onset impulse
        tracker.step(1L, 0.80, 4.0, 0.5);
        assertTrue(tracker.isRainingNow());
        assertEquals(0.40, tracker.wetness(), 1e-9);
        assertEquals(0.0, tracker.onset(), 1e-9);

        // 2. dt == 0 leaves state strictly unchanged
        double wBefore = tracker.wetness();
        tracker.step(0L, 0.0, 12.0, 1.0);
        assertEquals(wBefore, tracker.wetness(), 1e-12);
        assertTrue(tracker.isRainingNow());

        // 3. Hysteresis band [0.03..0.06] prevents flicker
        tracker.step(1L, 0.045, 4.0, 0.5);
        assertTrue(tracker.isRainingNow());
        tracker.step(1L, 0.02, 4.0, 0.5);
        assertFalse(tracker.isRainingNow());
        tracker.step(1L, 0.045, 4.0, 0.5);
        assertFalse(tracker.isRainingNow());

        // 4. Dry completely via confirmed sleep skip, then start new rain -> onset fires to 1.0
        tracker.onSleepSkip(12_000L, 5.0);
        assertEquals(0.0, tracker.onset(), 1e-9);
        assertTrue(tracker.wetness() < 0.05);
        tracker.step(1L, 0.80, 4.0, 0.5);
        assertTrue(tracker.isRainingNow());
        assertEquals(1.0, tracker.onset(), 1e-9);

        // 5. Local crown wetness: roof over wet tree dries gradually; roof removed after rain stays dry!
        double wetTree = 0.85;
        double roofedTree = WorldPrecipitationTracker.stepLocalCrownWetness(wetTree, 200L, true, true, 1.0, 0.0, 5.0, 0.5);
        assertTrue(roofedTree < wetTree && roofedTree > 0.55, "Roofed wet tree must dry gradually, got " + roofedTree);

        double dryRoofedTree = 0.0;
        double unroofedAfterRain = WorldPrecipitationTracker.stepLocalCrownWetness(dryRoofedTree, 20L, false, true, 0.0, 1.0, 5.0, 0.5);
        assertEquals(0.0, unroofedAfterRain, 1e-12, "Removing roof after rain must not soak dry tree");
    }

    @Test void twelveSpeciesDynamicAerodynamicsMatchTargetsZeroRiseGalileanAndHysteresis() {
        record Target(SpeciesPhysics sp, double dry3m, double dry12m, double wet12m, double exactDryMid, double exactWetMid) {}
        Target[] targets = {
                new Target(SpeciesPhysics.CHERRY_PETAL, 0.56, 0.58, 0.91, 0.59, 0.922288),
                new Target(SpeciesPhysics.AZALEA_PETAL, 0.67, 0.69, 1.06, 0.70, 1.081920),
                new Target(SpeciesPhysics.PALE_OAK,     0.89, 0.93, 1.46, 0.94, 1.485952),
                new Target(SpeciesPhysics.ACACIA,       0.94, 0.98, 1.43, 0.99, 1.447380),
                new Target(SpeciesPhysics.POPLAR,       1.02, 1.07, 1.63, 1.08, 1.659744),
                new Target(SpeciesPhysics.OAK,          1.14, 1.20, 1.78, 1.21, 1.806288),
                new Target(SpeciesPhysics.BIRCH,        1.23, 1.29, 1.96, 1.30, 1.986400),
                new Target(SpeciesPhysics.AZALEA,       1.11, 1.16, 1.66, 1.17, 1.684800),
                new Target(SpeciesPhysics.DARK_OAK,     1.33, 1.40, 2.03, 1.42, 2.057296),
                new Target(SpeciesPhysics.JUNGLE,       1.36, 1.43, 1.93, 1.45, 1.960400),
                new Target(SpeciesPhysics.MANGROVE,     1.40, 1.47, 1.94, 1.49, 1.962032),
                new Target(SpeciesPhysics.SPRUCE_NEEDLE,1.92, 2.03, 2.72, 2.05, 2.753560),
        };
        assertEquals(SpeciesPhysics.values().length, targets.length);

        double[] outA = new double[5], outB = new double[5];
        for (Target tgt : targets) {
            SpeciesPhysics sp = tgt.sp;
            assertEquals(tgt.exactDryMid, sp.terminalSpeed(0.5, 0.0), 1e-9, sp + " dry mid");
            assertEquals(tgt.exactWetMid, sp.terminalSpeed(0.5, 1.0), 1e-6, sp + " wet mid");

            // 512 drops at 3m dry (calm), 12m dry (steady 6 b/s wind), and 12m wet (calm)
            double[] r3 = runDrops(sp, 3.0, 0.0, 0.0, 0.05);
            double[] r12d = runDrops(sp, 12.0, 0.0, 6.0, 0.05);
            double[] r12w = runDrops(sp, 12.0, 1.0, 0.0, 0.05);
            assertEquals(0.0, r3[2] + r12d[2] + r12w[2], 0.0, sp + " rose above start with wy==0!");
            assertTrue(Math.abs(r3[1] - tgt.dry3m) / tgt.dry3m <= 0.10, sp + " 3m med=" + r3[1] + " vs " + tgt.dry3m);
            assertTrue(Math.abs(r3[0] - tgt.dry3m) / tgt.dry3m <= 0.10, sp + " 3m mean=" + r3[0] + " vs " + tgt.dry3m);
            assertTrue(Math.abs(r12d[1] - tgt.dry12m) / tgt.dry12m <= 0.10, sp + " 12m dry=" + r12d[1] + " vs " + tgt.dry12m);
            assertTrue(Math.abs(r12w[1] - tgt.wet12m) / tgt.wet12m <= 0.10, sp + " 12m wet=" + r12w[1] + " vs " + tgt.wet12m);

            // Step-size convergence: dt=0.05 vs dt=0.025 on 3m dry drop within 3%
            double[] r3Half = runDrops(sp, 3.0, 0.0, 0.0, 0.025);
            assertTrue(Math.abs(r3Half[1] - r3[1]) / r3[1] < 0.03, sp + " dt=0.05 vs 0.025 diverged: " + r3[1] + " vs " + r3Half[1]);

            // Full 3D Galilean invariance under uniform (+6.0, 0, -3.5) shift, including near hRel = 0.315
            for (double hRel : new double[]{0.0, 0.05, 0.315, 1.8}) {
                double vx0 = 0.0, vy0 = -0.8, vz0 = 0.0;
                double wx0 = hRel, wy0 = 0.4, wz0 = 0.0;
                double shiftX = 6.0, shiftZ = -3.5;
                boolean tA = sp.stepAirborneDynamic(vx0, vy0, vz0, 0.35, -0.4, false,
                        wx0, wy0, wz0, Math.hypot(wx0, wz0), 0.25, tgt.exactDryMid, 1.7, 0.0, 0.05, outA);
                boolean tB = sp.stepAirborneDynamic(vx0 + shiftX, vy0, vz0 + shiftZ, 0.35, -0.4, false,
                        wx0 + shiftX, wy0, wz0 + shiftZ, Math.hypot(wx0 + shiftX, wz0 + shiftZ), 0.25,
                        tgt.exactDryMid, 1.7, 0.0, 0.05, outB);
                assertEquals(tA, tB, sp + " tumbling broke Galilean invariance at hRel=" + hRel);
                assertEquals(outA[0] - vx0, outB[0] - (vx0 + shiftX), 1e-11, sp + " ax Galilean mismatch");
                assertEquals(outA[1] - vy0, outB[1] - vy0, 1e-11, sp + " ay Galilean mismatch");
                assertEquals(outA[2] - vz0, outB[2] - (vz0 + shiftZ), 1e-11, sp + " az Galilean mismatch");
                assertEquals(outA[3], outB[3], 1e-11, sp + " pitch Galilean mismatch");
                assertEquals(outA[4], outB[4], 1e-11, sp + " pitchVel Galilean mismatch");
            }
        }

        // Restoring torque sign check: positive small angle at zero drive pulls back negatively (-kRestore*sin(2*theta))
        SpeciesPhysics.OAK.stepAirborneDynamic(0, -1.0, 0, 0.40, 0.0, false,
                0, 0, 0, 0, 0, 1.21, 0.0, 0.0, 0.05, outA);
        assertTrue(outA[4] < 0.0, "Restoring torque at pitch=+0.4 must accelerate negatively, got " + outA[4]);

        // Explicit tumbling hysteresis: between tumbleExit (0.72 * 4.4 = 3.168) and tumbleEnter (4.4)
        double midShear = 3.8;
        boolean fromFlutter = SpeciesPhysics.OAK.stepAirborneDynamic(0, -1, 0, 0.1, 0.0, false,
                midShear, 0, 0, midShear, 0.0, 1.21, 0.5, 0.0, 0.05, outA);
        boolean fromTumble = SpeciesPhysics.OAK.stepAirborneDynamic(0, -1, 0, 0.1, 3.0, true,
                midShear, 0, 0, midShear, 0.0, 1.21, 0.5, 0.0, 0.05, outB);
        assertFalse(fromFlutter, "Calm approach into hysteresis band must remain in flutter");
        assertTrue(fromTumble, "Gust approach into hysteresis band must remain in tumble");
    }

    /** Returns [meanSpeed, medianSpeed, riseCount] over 512 random (sizeFrac, phase) drops from rest. */
    private static double[] runDrops(SpeciesPhysics sp, double height, double wet, double wx, double dt) {
        SplittableRandom rng = new SplittableRandom(12345L);
        double[] speeds = new double[512];
        double[] out = new double[5];
        int rose = 0;
        double sum = 0;
        for (int i = 0; i < 512; i++) {
            double sf = rng.nextDouble();
            double rock = rng.nextDouble() * Math.TAU;
            double term = sp.terminalSpeed(sf, wet);
            double y = 0.0, vx = wx, vy = 0.0, vz = 0.0, pa = 0.0, pv = 0.0, t = 0.0;
            boolean tumb = false;
            double maxY = 0.0;
            while (-y < height && t < 60.0) {
                rock += (0.11 + 0.075 * term) * sp.rockFreq() * (dt / 0.05);
                tumb = sp.stepAirborneDynamic(vx, vy, vz, pa, pv, tumb, wx, 0.0, 0.0, Math.abs(wx), 0.0,
                        term, rock, wet, dt, out);
                vx = out[0]; vy = out[1]; vz = out[2]; pa = out[3]; pv = out[4];
                y += vy * dt;
                t += dt;
                if (y > maxY) maxY = y;
            }
            if (maxY > 1e-9) rose++;
            if (-y > height && vy < 0) t -= ((-y) - height) / (-vy);
            double s = height / t;
            speeds[i] = s;
            sum += s;
        }
        Arrays.sort(speeds);
        return new double[]{sum / 512.0, 0.5 * (speeds[255] + speeds[256]), rose};
    }

    @Test void continuous1000BlockFlightWithStepAirborneDynamicAcross5Seeds() {
        long[] seeds = {0xBEEF4242L, 7997996893261635396L, 2908152105476928334L, 123456789L, -987654321L};
        int cherryOver1km = 0;
        for (long seed : seeds) {
            WindField wf = WindField.fromWorldSeed(seed);
            // Multi-hop continuous trajectory in windy conditions: cherry petals cross > 1,000 blocks
            double cherry = simulateContinuousDynamicFlight(wf, SpeciesPhysics.CHERRY_PETAL, 6000, true);
            double spruce = simulateContinuousDynamicFlight(wf, SpeciesPhysics.SPRUCE_NEEDLE, 6000, true);
            if (cherry > 1000.0) cherryOver1km++;
            assertTrue(cherry > spruce * 1.15, "Seed " + seed + ": cherry " + cherry + " must exceed spruce " + spruce);

            // Single uninterrupted airborne glide (no ground hops): cherry glides > 2.2x farther than dense spruce needle
            double singleCherry = simulateContinuousDynamicFlight(wf, SpeciesPhysics.CHERRY_PETAL, 6000, false);
            double singleSpruce = simulateContinuousDynamicFlight(wf, SpeciesPhysics.SPRUCE_NEEDLE, 6000, false);
            assertTrue(singleCherry > singleSpruce * 2.2,
                    "Seed " + seed + ": single-glide cherry " + singleCherry + " must greatly exceed spruce " + singleSpruce);
        }
        assertTrue(cherryOver1km >= 3, "Cherry petals must cross 1,000 blocks continuously across windy seeds, count=" + cherryOver1km);
    }

    private static double simulateContinuousDynamicFlight(WindField wind, SpeciesPhysics sp, int maxTicks, boolean allowHops) {
        double x = 0, y = 110.0, z = 0, groundY = 64.0;
        double vx = 0, vy = 0, vz = 0, pa = 0, pv = 0, rock = 0;
        boolean tumb = false;
        double[] out = new double[5];
        double terminal = sp.terminalSpeed(0.35, 0.0);
        for (int t = 0; t < maxTicks; t++) {
            WindField.Phase p = wind.phaseAt(6000L + t);
            WindField.Wind w = wind.local3D(p, x, y, z, groundY, groundY, 0.0, 0.0, groundY,
                    0, 0, 0, 0.95, 6000L + t, 0.25, 0.35, 0.45, 1.0);
            if (y <= groundY + 0.05) {
                if (!allowHops) break;
                if (sp.canLiftFromRest(w.speed(), w.y(), w.gust(), 0.0, 0.95)) {
                    vy = Math.max(2.0, 1.8 + Math.max(0.0, w.gust()) * 2.4);
                    vx = w.x() * 0.7;
                    vz = w.z() * 0.7;
                    y = groundY + 0.15;
                    tumb = !sp.needle() && w.gust() > 0.45;
                } else {
                    vx = vy = vz = 0;
                    continue;
                }
            }
            rock += (0.11 + 0.075 * terminal) * sp.rockFreq();
            tumb = sp.stepAirborneDynamic(vx, vy, vz, pa, pv, tumb, w.x(), w.y(), w.z(), w.speed(), w.gust(),
                    terminal, rock, 0.0, LeafAerodynamics.TICK, out);
            vx = out[0]; vy = out[1]; vz = out[2]; pa = out[3]; pv = out[4];
            x += vx * LeafAerodynamics.TICK;
            y = Math.max(groundY, y + vy * LeafAerodynamics.TICK);
            z += vz * LeafAerodynamics.TICK;
        }
        return Math.hypot(x, z);
    }

    @Test void crownSheddingModelThreeSquallsConservationShelterAndWindwardSign() {
        // 1. 3 consecutive 90s squalls (uEff=7.0, 60s pauses at uEff=1.0, area=25, readiness=0.5, dry)
        double[] birch = runThreeSqualls(SpeciesWearProfile.BIRCH);
        double[] oak = runThreeSqualls(SpeciesWearProfile.OAK);
        double[] darkOak = runThreeSqualls(SpeciesWearProfile.DARK_OAK);
        double[] spruce = runThreeSqualls(SpeciesWearProfile.SPRUCE_NEEDLE);

        // Birch bursts hard on Wave 1 then drops sharply on Waves 2 & 3
        assertTrue(birch[0] > 45.0 && birch[0] > birch[1] * 2.0 && birch[1] > birch[2],
                "Birch waves expected sharp drop: " + Arrays.toString(birch));
        // Oak sustains 3 consecutive waves without exhausting on Wave 1 (r after W1 > 55%)
        assertTrue(oak[3] > 0.55, "Oak relative pool after Wave 1 must stay >0.55, got " + oak[3]);
        assertTrue(oak[0] > oak[1] && oak[1] > oak[2] && oak[2] > 12.0,
                "Oak must sustain 3 waves: " + Arrays.toString(oak));
        // Dark oak is slower and steadier than oak
        assertTrue(darkOak[0] < oak[0] && darkOak[3] > 0.75);
        // Spruce starts at r=1.0 (never pre-exhausted!) and keeps > 80% relative pool after 3 squalls
        assertTrue(spruce[4] > 0.78 && spruce[0] < 5.0, "Spruce must stay evergreen across 3 squalls: " + Arrays.toString(spruce));

        // 2. Strict conservation on near-empty crown: actual <= available BEFORE stripLoad & visibleRate
        ChannelState emptySt = new ChannelState();
        emptySt.initialized = true;
        emptySt.looseUnits = 0.05;
        emptySt.wear = 0.0;
        double actual = CrownSheddingModel.stepChannel(emptySt, SpeciesWearProfile.OAK, 25, 20L, 0.5,
                18.0, 1.2, 1.0, 7.0, 1.0, 20.0, 1.0, 1.0, 0.0, 6000L, false);
        assertTrue(actual <= 0.05 + 0.30, "Actual detached must never exceed post-recovery available units");
        assertEquals(actual / 1.0, emptySt.visibleRate, 1e-12);
        assertTrue(emptySt.looseUnits >= 0.0);

        // 3. Sealed shelter (shelter == 0) produces strictly 0.0 for all 12 profiles
        for (SpeciesWearProfile prof : SpeciesWearProfile.values()) {
            ChannelState st = new ChannelState();
            st.initEquilibrium(prof, 25, 0.8);
            double det = CrownSheddingModel.stepChannel(st, prof, 25, 20L, 0.8,
                    0.0, 1.2, 0.0, 7.0, 1.0, 24.0, 1.0, 1.0, 0.0, 6000L, false);
            assertEquals(0.0, det, 1e-12, prof + " shed inside sealed shelter!");
            assertEquals(0.0, st.visibleRate, 1e-12);
        }

        // 4. dt == 0 leaves state strictly unchanged
        ChannelState freeze = new ChannelState();
        freeze.initEquilibrium(SpeciesWearProfile.OAK, 20, 0.5);
        double units0 = freeze.looseUnits;
        assertEquals(0.0, CrownSheddingModel.stepChannel(freeze, SpeciesWearProfile.OAK, 20, 0L, 0.5,
                10.0, 1.0, 1.0, 4.0, 1.0, 0.0, 1.0, 1.0, 0.0, 6000L, false));
        assertEquals(units0, freeze.looseUnits, 1e-12);

        // 5. Pure linear capacity merge/split conservation (0.000 error!)
        ChannelState a = new ChannelState(), b = new ChannelState(), merged = new ChannelState(), backA = new ChannelState(), backB = new ChannelState();
        a.initEquilibrium(SpeciesWearProfile.OAK, 10, 0.5);
        b.initEquilibrium(SpeciesWearProfile.OAK, 10, 0.5);
        a.looseUnits *= 0.6;
        b.looseUnits *= 0.4;
        CrownSheddingModel.merge(a, 10, b, 10, merged);
        assertEquals(a.looseUnits + b.looseUnits, merged.looseUnits, 1e-12);
        CrownSheddingModel.split(merged, 20, 10, backA);
        CrownSheddingModel.split(merged, 20, 10, backB);
        assertEquals(merged.looseUnits, backA.looseUnits + backB.looseUnits, 1e-12);

        // 6. Windward exposure sign: +X wind activates West face, calm < 0.05 returns 0
        assertEquals(1.0, CrownSheddingModel.windwardExposure(0, 10, 0, 0, 10, 5.0, 0.0), 1e-12);
        assertEquals(0.0, CrownSheddingModel.windwardExposure(10, 0, 0, 0, 10, 5.0, 0.0), 1e-12);
        assertEquals(0.0, CrownSheddingModel.windwardExposure(10, 10, 10, 10, 10, 0.02, 0.02), 1e-12);
    }

    /** Returns [w1Sum, w2Sum, w3Sum, rAfterW1, rAfterW3]. */
    private static double[] runThreeSqualls(SpeciesWearProfile prof) {
        int area = 25;
        double rd = 0.5;
        ChannelState st = new ChannelState();
        st.initEquilibrium(prof, area, rd);
        double eq = CrownSheddingModel.eqUnits(prof, area, rd);
        assertEquals(1.0, CrownSheddingModel.relativePool(st.looseUnits, eq), 1e-12, prof + " must start at r=1.0");

        double[] sums = new double[3];
        double rW1 = 0;
        for (int w = 0; w < 3; w++) {
            for (int sec = 0; sec < 90; sec++) {
                sums[w] += CrownSheddingModel.stepChannel(st, prof, area, 20L, rd,
                        7.0, 0.0, 1.0, 4.0, 0.5, 0.0, 1.0, 0.0, 0.0, 6000L, false);
            }
            if (w == 0) rW1 = CrownSheddingModel.relativePool(st.looseUnits, eq);
            if (w < 2) {
                for (int sec = 0; sec < 60; sec++) {
                    CrownSheddingModel.stepChannel(st, prof, area, 20L, rd,
                            1.0, 0.0, 1.0, 4.0, 0.5, 0.0, 1.0, 0.0, 0.0, 6000L, false);
                }
            }
        }
        double rW3 = CrownSheddingModel.relativePool(st.looseUnits, eq);
        return new double[]{sums[0], sums[1], sums[2], rW1, rW3};
    }
}

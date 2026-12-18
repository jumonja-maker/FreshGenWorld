package dev.freshgenerator.core.climate;

import dev.freshgenerator.core.climate.LeafAerodynamics.Profile;
import dev.freshgenerator.core.climate.LeafAerodynamics.SpeciesPhysics;
import dev.freshgenerator.core.climate.RainSpectrum.Regime;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

class WorldWindAndRainTest {
    @Test void analyticalPhaseIsExactO1AcrossHugeTimeAndCoordinates() {
        WindField f1 = WindField.fromWorldSeed(7997996893261635396L);
        WindField f2 = WindField.fromWorldSeed(123456L);
        assertNotEquals(f1.baseAngle(), f2.baseAngle());

        WindField.Phase pA = f1.phaseAt(240_000_000L); // 10,000 Minecraft days
        WindField.Phase pB = f1.advance(f1.phaseAt(100_000_000L), 140_000_000L);
        assertEquals(pA, pB);

        // Zero secular shear or NaN even at +-29,000,000 world border
        WindField.Wind borderWind = f1.local3D(pA, 29_000_000.5, 110.0, -29_000_000.5,
                95, 92, 0.2, -0.1, 108, 0.0, 0.0, 0.0, 0.6, 6000L, 0.4, 0.0, 0.2, 1.0);
        assertTrue(Double.isFinite(borderWind.x()) && Double.isFinite(borderWind.y()) && Double.isFinite(borderWind.z()));
        assertTrue(borderWind.speed() > 0.1 && borderWind.speed() < 25.0);
    }

    @Test void windwardSlopesLiftUpwardAndValleysChannelAndCanopiesDamp() {
        WindField f = new WindField(0x1337BEEFL, 0.0); // base flow roughly +X
        WindField.Phase p = f.phaseAt(6000L);

        // Find actual horizontal direction at origin
        WindField.Wind flat = f.local3D(p, 0, 75, 0, 64, 64, 0, 0, 64, 0, 0, 0, 0.5, 6000L, 0.2, 0, 0, 1.0);
        double hMag = flat.horizontalSpeed();
        assertTrue(hMag > 1.0);
        double ux = flat.x() / hMag, uz = flat.z() / hMag;

        // Windward steep slope (+grad aligned with wind) creates genuine upward velocity wy > 1.5
        WindField.Wind windward = f.local3D(p, 0, 75, 0, 72, 64, ux * 0.65, uz * 0.65, 72,
                0, 0, 0, 0.5, 6000L, 0.2, 0, 0, 1.0);
        assertTrue(windward.y() > 1.5, "Windward slope must lift upward, got wy=" + windward.y());

        // Deep incised oblique valley (wall ~70 deg across wind) channels flow smoothly along the valley axis
        double vgx = (ux * 0.94 - uz * 0.34);
        double vgz = (uz * 0.94 + ux * 0.34);
        WindField.Wind valley = f.local3D(p, 0, 70, 0, 65, 90, vgx, vgz, 65,
                0, 0, 0, 0.5, 6000L, 0.0, 0, 0, 1.0);
        double alignFlat = Math.abs(flat.x() * ux + flat.z() * uz) / flat.horizontalSpeed();
        double alignValley = Math.abs(valley.x() * ux + valley.z() * uz) / Math.max(1e-6, valley.horizontalSpeed());
        assertTrue(alignValley < alignFlat - 0.15, "Valley should deflect oblique cross-wall flow along valley axis");

        // Sub-canopy interior is calmer than canopy-top shear layer
        WindField.Wind underCrown = f.local3D(p, 0, 67, 0, 64, 64, 0, 0, 82, 0, 0, 0, 0.5, 6000L, 0, 0, 0, 1.0);
        WindField.Wind aboveCrown = f.local3D(p, 0, 83, 0, 64, 64, 0, 0, 82, 0, 0, 0, 0.5, 6000L, 0, 0, 0, 1.0);
        assertTrue(aboveCrown.horizontalSpeed() > underCrown.horizontalSpeed() * 1.4,
                "Canopy top " + aboveCrown.horizontalSpeed() + " must exceed sub-canopy " + underCrown.horizontalSpeed());
    }

    @Test void obstacleDeflectionCurvesAroundTrunksAndBranchesAndPreventsTraps() {
        // DynamicBranchBlock radius 1..8 monotonically decreases permeability down to 0
        double prev = 1.0;
        for (int r = 1; r <= 8; r++) {
            double perm = ObstacleDeflection.permeabilityForBranchRadius(r);
            assertTrue(perm < prev && perm >= 0.0);
            prev = perm;
        }
        assertEquals(0.0, ObstacleDeflection.permeabilityForBranchRadius(8));

        // Potential flow around a solid trunk ahead along +X splits cleanly left or right by lateralOffsetSign
        double[] leftOut = new double[3], rightOut = new double[3];
        ObstacleDeflection.deflect(8.0, 0.0, 0.0, 1.0, 0.0, 1.0, 0.85, 0.5, 1.0, 1.0, 0.0, +0.15, leftOut);
        ObstacleDeflection.deflect(8.0, 0.0, 0.0, 1.0, 0.0, 1.0, 0.85, 0.5, 1.0, 1.0, 0.0, -0.15, rightOut);
        assertTrue(leftOut[0] < 8.0, "Normal speed into trunk must decelerate");
        assertTrue(leftOut[2] > 1.5, "Positive offset must deflect +Z around trunk, got " + leftOut[2]);
        assertTrue(rightOut[2] < -1.5, "Negative offset must deflect -Z around trunk, got " + rightOut[2]);

        // Pinning vs glancing & strictly bounded corner escape
        assertTrue(ObstacleDeflection.shouldPin(4.5, 1.0, 0.0, false));
        assertFalse(ObstacleDeflection.shouldPin(1.0, 4.0, 0.0, false));
        assertFalse(ObstacleDeflection.shouldPin(2.2, 0.5, 0.0, true)); // needles need stronger push to pin
        for (int i = 0; i < 100; i++) {
            int ticks = ObstacleDeflection.maxPinTicks(i % 2 == 0, 1.0, i / 100.0);
            assertTrue(ticks >= 22 && ticks <= 85, "Bounded pin duration: " + ticks);
        }
    }

    @Test void leavesSoarUpwardOnGustsAndSlopesAndReLoftFromRest() {
        double vy = -0.9;
        for (int t = 0; t < 40; t++) {
            vy = Profile.LIGHT.stepVertical(vy, 2.4, 4.0, 9.0, 0.75, 0.78, t * 0.2, 0.0, LeafAerodynamics.TICK);
        }
        assertTrue(vy > 1.5, "Light leaf on windward gust should rise strongly upward, got vy=" + vy);

        // Calm air converges strictly to -terminal
        double calmVy = 0.0;
        for (int t = 0; t < 160; t++) {
            calmVy = Profile.BROAD.stepVertical(calmVy, 0.0, 0.0, 0.0, 0.0, 0.95, t * 0.2, 0.0, LeafAerodynamics.TICK);
        }
        assertEquals(-0.95, calmVy, 1e-3);

        // Repeated gust lift-off works for dry leaves, blocked for soaked leaves
        assertTrue(Profile.BROAD.canLiftFromRest(7.5, 0.4, 0.45, 0.1, 5.0));
        assertFalse(Profile.BROAD.canLiftFromRest(10.0, 0.4, 0.85, 0.85, 5.0));
    }

    @Test void rainSpectrumMixesSmoothlyFromDrizzleToStormWithSpindriftSpray() {
        WindField wind = WindField.fromWorldSeed(424242L);
        RainSpectrum spectrum = new RainSpectrum(wind.seed());
        SplittableRandom rng = new SplittableRandom(9911);

        // Dry weather returns DRY
        assertEquals(Regime.DRY, spectrum.evaluate(wind.phaseAt(1000L), 0, 0, 0.0, 0.0, 0.5, 0.0));

        // Light drizzle / sun-shower: dominated by DRIZZLE_DROP, virtually no STORM_SPRAY
        Regime drizzle = spectrum.evaluate(wind.phaseAt(1000L), 0, 0, 0.22, 0.0, 0.3, -0.1);
        assertTrue(drizzle.drizzleShare() > 0.55, "Drizzle share expected >0.55, got " + drizzle.drizzleShare());
        assertTrue(drizzle.sprayShare() < 0.05, "Drizzle spray expected <0.05, got " + drizzle.sprayShare());

        // Storm squall: strong mix of LARGE_DROP + abundant fine STORM_SPRAY + windBoost
        Regime storm = spectrum.evaluate(wind.phaseAt(1000L), 0, 0, 1.0, 1.0, 0.9, 0.85);
        assertTrue(storm.largeShare() > 0.25, "Storm large share expected >0.25, got " + storm.largeShare());
        assertTrue(storm.sprayShare() > 0.18, "Storm fine spray share expected >0.18, got " + storm.sprayShare());
        assertTrue(storm.windBoost() > 0.45, "Storm must boost wind synchronously, got " + storm.windBoost());

        // Shares sum to 1.0 across 2,000 random states
        for (int i = 0; i < 2000; i++) {
            Regime r = spectrum.evaluate(wind.phaseAt(rng.nextLong(0, 10_000_000L)),
                    rng.nextDouble(-100_000, 100_000), rng.nextDouble(-100_000, 100_000),
                    rng.nextDouble(0.02, 1.0), rng.nextDouble(0.0, 1.0),
                    rng.nextDouble(0.0, 1.0), rng.nextDouble(-0.3, 0.9));
            double sum = r.largeShare() + r.mediumShare() + r.drizzleShare() + r.sprayShare();
            assertEquals(1.0, sum, 1e-9);
            int k = RainSpectrum.pickKind(r, rng.nextDouble());
            assertTrue(k >= 0 && k <= 3);
        }

        // Physical fall speed & inertia hierarchy: LARGE > MEDIUM > DRIZZLE > STORM_SPRAY
        assertTrue(RainSpectrum.fallSpeed(RainSpectrum.LARGE_DROP, 0.5) > RainSpectrum.fallSpeed(RainSpectrum.MEDIUM_DROP, 0.5));
        assertTrue(RainSpectrum.fallSpeed(RainSpectrum.MEDIUM_DROP, 0.5) > RainSpectrum.fallSpeed(RainSpectrum.DRIZZLE_DROP, 0.5));
        assertTrue(RainSpectrum.fallSpeed(RainSpectrum.DRIZZLE_DROP, 0.5) > RainSpectrum.fallSpeed(RainSpectrum.STORM_SPRAY, 0.5));
        assertTrue(RainSpectrum.relaxationTime(RainSpectrum.LARGE_DROP) > RainSpectrum.relaxationTime(RainSpectrum.MEDIUM_DROP));
        assertTrue(RainSpectrum.relaxationTime(RainSpectrum.MEDIUM_DROP) > RainSpectrum.relaxationTime(RainSpectrum.DRIZZLE_DROP));
        assertTrue(RainSpectrum.relaxationTime(RainSpectrum.DRIZZLE_DROP) > RainSpectrum.relaxationTime(RainSpectrum.STORM_SPRAY));
    }

    @Test void variableGustSpectrumUpperAirJetAndUpwindStreamlineTrace() {
        WindField wind = WindField.fromWorldSeed(987654321L);
        double minSpd = Double.POSITIVE_INFINITY, maxSpd = 0.0;
        double minGust = Double.POSITIVE_INFINITY, maxGust = Double.NEGATIVE_INFINITY;
        // Sample across space and time to verify genuine multi-speed gusts (calm lulls to sharp squall bursts)
        for (int t = 0; t < 24_000; t += 120) {
            WindField.Phase p = wind.phaseAt(t);
            for (int x = -400; x <= 400; x += 40) {
                WindField.Wind w = wind.local3D(p, x, 76, x * 0.5, 68, 68, 0, 0, 68,
                        0, 0, 0, 0.7, t, 0.0, 0.0, 0.0, 1.0);
                minSpd = Math.min(minSpd, w.horizontalSpeed());
                maxSpd = Math.max(maxSpd, w.horizontalSpeed());
                minGust = Math.min(minGust, w.gust());
                maxGust = Math.max(maxGust, w.gust());
            }
        }
        assertTrue(minSpd < 2.5, "Wind must include calm lull spells, got min=" + minSpd);
        assertTrue(maxSpd > 11.0, "Wind must produce sharp high-speed gusts even without rain, got max=" + maxSpd);
        assertTrue(maxGust - minGust > 1.0, "Gust index must span wide dynamic range, got [" + minGust + ", " + maxGust + "]");

        // Upper-air wind jet: wind at 85 blocks AGL blows noticeably faster than near surface (6 blocks AGL)
        WindField.Phase p = wind.phaseAt(6000L);
        WindField.Wind low = wind.local3D(p, 100, 70, 100, 64, 64, 0, 0, 64, 0, 0, 0, 0.6, 6000L, 0, 0, 0, 1.0);
        WindField.Wind aloft = wind.local3D(p, 100, 150, 100, 64, 64, 0, 0, 64, 0, 0, 0, 0.6, 6000L, 0, 0, 0, 1.0);
        assertTrue(aloft.horizontalSpeed() > low.horizontalSpeed() * 1.35,
                "Upper-air jet " + aloft.horizontalSpeed() + " should exceed surface " + low.horizontalSpeed());

        // Curved 1,000-block upwind streamline trace returns valid origin ~1,000 blocks away
        double[] out = new double[4];
        wind.traceUpwind(p, 500.0, -300.0, 1000.0, 0.0, 0.0, out);
        double dist = Math.hypot(out[0] - 500.0, out[1] + 300.0);
        assertTrue(dist > 850.0 && dist <= 1005.0, "1000-block curved upwind trace distance=" + dist);
        assertTrue(out[2] > 1.0, "Mean corridor wind speed must be positive");
    }

    @Test void distinctSpeciesPhysicsHierarchyWaterFloatAnd1000BlockFlight() {
        // 1. Mass, fall speed, lift, ground pickup, and water-float hierarchy across species
        assertTrue(SpeciesPhysics.CHERRY_PETAL.mass() < SpeciesPhysics.BIRCH.mass());
        assertTrue(SpeciesPhysics.BIRCH.mass() < SpeciesPhysics.OAK.mass());
        assertTrue(SpeciesPhysics.OAK.mass() < SpeciesPhysics.DARK_OAK.mass());
        assertTrue(SpeciesPhysics.DARK_OAK.mass() < SpeciesPhysics.JUNGLE.mass());

        assertTrue(SpeciesPhysics.CHERRY_PETAL.terminalSpeed(0.5, 0.0) < SpeciesPhysics.OAK.terminalSpeed(0.5, 0.0));
        assertTrue(SpeciesPhysics.OAK.terminalSpeed(0.5, 0.0) < SpeciesPhysics.DARK_OAK.terminalSpeed(0.5, 0.0));
        assertTrue(SpeciesPhysics.DARK_OAK.terminalSpeed(0.5, 0.0) < SpeciesPhysics.SPRUCE_NEEDLE.terminalSpeed(0.5, 0.0));

        assertTrue(SpeciesPhysics.CHERRY_PETAL.liftGain() > SpeciesPhysics.OAK.liftGain());
        assertTrue(SpeciesPhysics.OAK.liftGain() > SpeciesPhysics.DARK_OAK.liftGain());
        assertTrue(SpeciesPhysics.DARK_OAK.liftGain() > SpeciesPhysics.SPRUCE_NEEDLE.liftGain());

        // Light leaves lift off the ground in gentle/moderate wind; heavy oak/jungle/needles require strong gusts
        assertTrue(SpeciesPhysics.CHERRY_PETAL.canLiftFromRest(3.2, 0.1, 0.20, 0.0, 1.0));
        assertFalse(SpeciesPhysics.JUNGLE.canLiftFromRest(3.2, 0.1, 0.20, 0.0, 1.0));
        assertFalse(SpeciesPhysics.SPRUCE_NEEDLE.canLiftFromRest(4.5, 0.1, 0.30, 0.0, 1.0));
        assertTrue(SpeciesPhysics.JUNGLE.canLiftFromRest(8.5, 0.4, 0.45, 0.0, 1.0));

        // 2. Water hydrodynamics: river current + wind surface drag + long float duration (2..8 minutes!)
        assertTrue(SpeciesPhysics.MANGROVE.waterFloatTicks(0.5) > SpeciesPhysics.CHERRY_PETAL.waterFloatTicks(0.5));
        assertTrue(SpeciesPhysics.MANGROVE.waterFloatTicks(0.5) >= 6400); // > 5 minutes on water
        double[] waterVel = new double[2];
        double vx = 0, vz = 0;
        for (int t = 0; t < 40; t++) {
            SpeciesPhysics.OAK.stepWaterFloat(vx, vz, 0.85, 0.0, 6.0, 0.0, 0.1, LeafAerodynamics.TICK, waterVel);
            vx = waterVel[0];
            vz = waterVel[1];
        }
        assertTrue(vx > 2.5, "Floating leaf must travel briskly with river current + wind, got vx=" + vx);

        // Dynamic wetness: soaking in rain/water vs drying in dry wind
        double soaked = SpeciesPhysics.PALE_OAK.updateWetness(0.0, true, 1.0, false, 4.0, 5.0);
        double waxySoaked = SpeciesPhysics.MANGROVE.updateWetness(0.0, true, 1.0, false, 4.0, 5.0);
        assertTrue(soaked > waxySoaked * 1.6, "Papery Pale Oak must soak much faster than waxy Mangrove");
        double dried = SpeciesPhysics.OAK.updateWetness(0.5, false, 0.0, false, 8.0, 10.0);
        assertTrue(dried < 0.5, "Dry wind must gradually evaporate wetness");

        // 3. Real 1,000-block journey test: cherry petal & poplar leaf physically cross > 1,000 blocks in gusty wind!
        WindField wind = new WindField(0xBEEF4242L, 0.0);
        double cherryDist = simulateAirborneFlight(wind, SpeciesPhysics.CHERRY_PETAL, 6000, 110.0, 64.0, 0.25, 0.3);
        double spruceDist = simulateAirborneFlight(wind, SpeciesPhysics.SPRUCE_NEEDLE, 6000, 110.0, 64.0, 0.25, 0.3);
        assertTrue(cherryDist > 1000.0, "Cherry petal must physically travel >1,000 blocks in windy flight, got " + cherryDist);
        assertTrue(cherryDist > spruceDist * 1.4, "Featherlight cherry must travel much farther than dense spruce needle");

        // Long-range reach factor differentiates light vs heavy species at 1,000 blocks
        double cherryReach1km = SpeciesPhysics.CHERRY_PETAL.longRangeReachFactor(1000.0, 9.5, 0.65, 0.7);
        double darkOakReach1km = SpeciesPhysics.DARK_OAK.longRangeReachFactor(1000.0, 9.5, 0.65, 0.7);
        assertTrue(cherryReach1km > 0.35, "Cherry should have strong 1km reach in brisk wind, got " + cherryReach1km);
        assertTrue(cherryReach1km > darkOakReach1km * 2.5, "Cherry must reach 1km much more readily than heavy Dark Oak");
    }

    private static double simulateAirborneFlight(WindField wind, SpeciesPhysics sp, int maxTicks,
                                                 double startY, double groundY, double rain, double thunder) {
        double x = 0, y = startY, z = 0;
        double vx = 0, vy = 0, vz = 0;
        double rock = 0.0;
        double[] out = new double[3];
        double terminal = sp.terminalSpeed(0.35, 0.0);
        for (int t = 0; t < maxTicks; t++) {
            WindField.Phase p = wind.phaseAt(6000L + t);
            WindField.Wind w = wind.local3D(p, x, y, z, groundY, groundY, 0.0, 0.0, groundY,
                    0, 0, 0, 0.95, 6000L + t, rain, thunder, 0.35, 1.0);
            if (y <= groundY + 0.05) {
                // Multi-hop saltation: re-loft on strong wind/gust!
                if (sp.canLiftFromRest(w.speed(), w.y(), w.gust(), 0.0, 0.95)) {
                    vy = Math.max(2.0, 1.8 + Math.max(0.0, w.gust()) * 2.4);
                    vx = w.x() * 0.7;
                    vz = w.z() * 0.7;
                    y = groundY + 0.15;
                } else {
                    vx = vy = vz = 0;
                    continue;
                }
            }
            rock += (0.11 + 0.075 * terminal) * sp.rockFreq();
            sp.stepAirborne(vx, vy, vz, w.x(), w.y(), w.z(), w.speed(), w.gust(), terminal, rock, 0.0, LeafAerodynamics.TICK, out);
            vx = out[0];
            vy = out[1];
            vz = out[2];
            x += vx * LeafAerodynamics.TICK;
            y = Math.max(groundY, y + vy * LeafAerodynamics.TICK);
            z += vz * LeafAerodynamics.TICK;
        }
        return Math.hypot(x, z);
    }
}

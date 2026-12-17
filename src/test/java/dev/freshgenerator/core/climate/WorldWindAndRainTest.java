package dev.freshgenerator.core.climate;

import dev.freshgenerator.core.climate.LeafAerodynamics.Profile;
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

        // Deep incised valley channels flow perpendicular to valley wall gradient
        WindField.Wind valley = f.local3D(p, 0, 70, 0, 65, 90, ux * 0.70, uz * 0.70, 65,
                0, 0, 0, 0.5, 6000L, 0.0, 0, 0, 1.0);
        double alignFlat = Math.abs(flat.x() * ux + flat.z() * uz) / flat.horizontalSpeed();
        double alignValley = Math.abs(valley.x() * ux + valley.z() * uz) / Math.max(1e-6, valley.horizontalSpeed());
        assertTrue(alignValley < alignFlat - 0.15, "Valley should deflect cross-wall flow along valley axis");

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
}

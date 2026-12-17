package dev.freshgenerator.core.climate;

import dev.freshgenerator.core.climate.LeafAerodynamics.Profile;
import dev.freshgenerator.core.climate.LeafAerodynamics.WetCrown;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LeafAerodynamicsTest {
    @Test void rateAndDragAreNormalized() {
        for (Profile p : Profile.values()) {
            assertEquals(1, p.multiplier(0, 0));
            assertEquals(1, p.multiplier(0, -.3));
            assertEquals(p.terminalSpeed(.7, 0) * (p.needle() ? 1.35 : 1.45), p.terminalSpeed(.7, 1), 1e-12);
            assertTrue(p.approach(0, 1) > 0 && p.approach(0, 1) < 1);
            assertTrue(p.restTicks(false, .999) <= (p.needle() ? 70 : 100));
            assertTrue(p.restTicks(true, .999) <= (p.needle() ? 60 : 140));
        }
        Profile needle = Profile.CONIFER_NEEDLE;
        assertEquals(.2, needle.rate(0, 0, 0, 1) * 100, 1e-12);
        assertEquals(7.5, needle.multiplier(8, .85), 1e-12);
        assertEquals(1.35, needle.rate(8, .85, 1, 1) / needle.rate(8, .85, 0, 1), 1e-12);
        assertEquals(1.35, needle.terminalSpeed(0, 0));
        assertEquals(1.95, needle.terminalSpeed(1, 0));
    }

    @Test void integratedPathsStayWithinTheWindConeAtAnyFrameRate() {
        for (Profile p : Profile.values()) {
            double expected = integrate(p, 30);
            assertTrue(expected > 8_000 && expected < 10_000);
            assertEquals(expected, integrate(p, 60));
            assertEquals(expected, integrate(p, 144));
        }
    }

    private static double integrate(Profile p, int fps) {
        double along = 0, lateral = 0, total = 0;
        for (int t = 0; t < 24_000; t++) {
            double speed = 7.5 + 3 * Math.sin(t / 250.);
            along = p.approach(along, speed);
            lateral = p.approach(lateral, speed * p.flutter(.13 * t, t > 600 ? 1 : 0));
            assertTrue(2 * (5 + Math.toDegrees(Math.atan2(Math.abs(lateral), along))) <= 15 + 1e-9);
            double next = total + along * LeafAerodynamics.TICK;
            for (int f = (t * fps + 19) / 20; f < (t + 1) * fps / 20.; f++) {
                double visible = total + (next - total) * (f * 20. / fps - t);
                assertTrue(visible >= total && visible <= next);
            }
            total = next;
        }
        return total;
    }

    @Test void broadLeafAndNeedleShareTheSameWindDuringAdvectionAndAfterSleep() {
        var random = new SplittableRandom(0x51b34ced8318L);
        for (int trial = 0; trial < 5; trial++) {
            long seed = random.nextLong();
            double base = random.nextDouble() * Math.TAU;
            var field = new WindField(seed, base);
            var phase = field.advance(WindField.Phase.ZERO, 24_000L * trial);
            var initial = phase;
            double x = random.nextInt(-20_000_000, 20_000_000), z = random.nextInt(-20_000_000, 20_000_000);
            double[] xs = {x - 8, x + 8}, zs = {z, z}, vx = {0, 0}, vz = {0, 0};
            var winds = new WindField.Wind[2];
            for (int t = 0; t < 24_000; t++) {
                for (int i = 0; i < 2; i++) {
                    if (t == 0 || (t + i) % 3 == 0) {
                        winds[i] = field.local(phase, xs[i], 92, zs[i], 85, 83, phase.tick(), 0.25, 0.0, .7 + .3 * i);
                    }
                    var wind = winds[i];
                    var p = i == 0 ? Profile.BROAD : Profile.CONIFER_NEEDLE;
                    double lateral = p.flutter(.15 * t + Math.PI * i, 0);
                    vx[i] = p.approach(vx[i], wind.x() - lateral * wind.z());
                    vz[i] = p.approach(vz[i], wind.z() + lateral * wind.x());
                    xs[i] += vx[i] * LeafAerodynamics.TICK;
                    zs[i] += vz[i] * LeafAerodynamics.TICK;
                }
                double dot = vx[0] * vx[1] + vz[0] * vz[1];
                double cross = vx[0] * vz[1] - vz[0] * vx[1];
                assertTrue(Math.abs(Math.atan2(cross, dot)) <= Math.PI / 12);
                phase = field.advance(phase, 1);
            }
            assertEquals(phase, field.advance(initial, 24_000));
            // Exposed windy peaks must blow stronger than sheltered valleys under identical synoptic flow.
            var peakWind = field.local(phase, x, 230, z, 220, 180, 6000L, 0.0, 0.0, 1.0);
            var valleyWind = field.local(phase, x, 75, z, 70, 100, 6000L, 0.0, 0.0, 1.0);
            assertTrue(peakWind.speed() > valleyWind.speed() * 1.5,
                    "Peak wind " + peakWind.speed() + " should exceed valley wind " + valleyWind.speed());
            var stormWind = field.local(phase, x, 92, z, 85, 83, 6000L, 1.0, 1.0, 1.0);
            var calmWind = field.local(phase, x, 92, z, 85, 83, 6000L, 0.0, 0.0, 1.0);
            assertTrue(stormWind.speed() > calmWind.speed() * 1.4,
                    "Storm wind " + stormWind.speed() + " should exceed calm wind " + calmWind.speed());
            assertEquals(WindField.Wind.CALM, field.local(phase, x, 92, z, 85, 83, 6000L, 1.0, 1.0, 0.0));
        }
    }

    @Test void exposureAndWettingKeepIndependentTimers() {
        WetCrown c = new WetCrown();
        assertEquals(0, c.drip(0));
        for (int t = 0; t <= 600; t += 10) {
            c.observe(101, t, true, 500);
            assertEquals(t >= 600 ? 1 : 0, c.saturation(t));
            if (t == 0) assertEquals(1, c.onset(t));
        }
        assertEquals(0, c.onset(600));
        c.observe(101, 610, false, 500);
        assertEquals(.5, c.drip(850));
        assertEquals(.5, c.saturation(850));
        assertEquals(0, c.drip(1100));
        c.observe(101, 1150, true, 500);
        assertEquals(0, c.saturation(1150));
        c.observe(102, 1151, false, 500);
        assertEquals(0, c.drip(1151));
        c.observe(102, 1160, true, 500);
        c.clear();
        assertEquals(0, c.drip(1160));
    }

    @Test void poissonAllowsMultipleEventsAndScalesByArea() {
        var random = new SplittableRandom(61818843);
        assertEquals(0, LeafAerodynamics.arrivals(0, random));
        assertThrows(IllegalArgumentException.class, () -> LeafAerodynamics.arrivals(Double.NaN, random));
        for (double mean : new double[]{.02, .4, 1., 18.5}) {
            int count = 0, k = 100_000;
            for (int i = 0; i < k; i++) count += LeafAerodynamics.arrivals(mean, random);
            assertEquals(mean * k, count, 5 * Math.sqrt(mean * k));
        }
    }

    @Test void guardsNegativeSpeedAndNonPositiveDripLifetime() {
        for (Profile p : Profile.values()) {
            double m = p.multiplier(-2.5, -1.0);
            assertTrue(Double.isFinite(m) && m >= 1.0);
        }
        WetCrown c = new WetCrown();
        c.observe(55L, 10, true, 0);
        assertEquals(0.0, c.drip(10));
        c.observe(55L, 10, true, -5);
        assertEquals(0.0, c.drip(10));
    }
}

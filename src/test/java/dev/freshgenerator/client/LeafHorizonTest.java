package dev.freshgenerator.client;

import dev.freshgenerator.core.climate.LeafAerodynamics;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

class LeafHorizonTest {
    @Test void renderDistanceChangesTheHorizonWithoutDoubleCountingNearLeaves() {
        for (int chunks : new int[]{2, 4, 6, 8, 12, 18, 32, 64}) {
            var rng = new SplittableRandom(1771);
            int radius = LeafHorizon.radius(chunks);
            assertEquals(chunks * 16, radius);
            double farthest = 0;
            for (int i = 0; i < 1000; i++) {
                for (int k = 0; k < LeafHorizon.PROBES; k++) {
                    var pick = LeafHorizon.pick(k, radius, i * .05, rng);
                    if (pick == null) continue;
                    assertTrue(Math.max(Math.abs(pick.dx()), Math.abs(pick.dz())) > LeafFallEngine.RADIUS);
                    assertTrue(pick.weight() > 0);
                    farthest = Math.max(farthest, Math.hypot(pick.dx(), pick.dz()));
                }
            }
            assertTrue(farthest <= radius && farthest >= radius * .99, "radius " + radius);
        }
    }

    @Test void runningUnderDryCrownsSeesFallingLeavesAheadOfThePlayer() {
        for (var profile : LeafAerodynamics.Profile.values()) {
            var rng = new SplittableRandom(2180);
            double rate = profile.rate(0, 0, 0, 1);
            int ahead = 0, lowered = 0;
            // Synthetic continuous canopy. The player runs south at 5.6 blocks/sec.
            // A leaf must descend three blocks while still at least five blocks in front.
            for (int tick = 0; tick < 20 * 60; tick++) {
                for (int k = 0; k < LeafHorizon.PROBES; k++) {
                    var pick = LeafHorizon.pick(k, 288, 0, rng);
                    if (pick == null || !LeafHorizon.emit(rate, pick.weight(), .05, rng)) continue;
                    if (pick.dz() <= 12 || pick.dz() > 64 || Math.abs(pick.dx()) > pick.dz()) continue;
                    ahead++;
                    double target = profile.terminalSpeed(rng.nextDouble(), 0);
                    double speed = .3 * target, down = 0;
                    for (double z = pick.dz(); z > 5; z -= 5.6 / 20) {
                        speed = profile.approach(speed, target);
                        down += speed / 20;
                    }
                    if (down >= 3) lowered++;
                }
            }
            assertTrue(ahead >= 10 && lowered >= 8, profile + " " + ahead + " " + lowered);
        }
    }
}

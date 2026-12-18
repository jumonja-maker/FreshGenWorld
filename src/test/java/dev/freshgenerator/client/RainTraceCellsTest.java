package dev.freshgenerator.client;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

final class RainTraceCellsTest {
    private final RainTrace.Cells cells = new RainTrace.Cells();

    private List<String> walk(double x, double y, double z, double ex, double ey, double ez) {
        cells.start(x, y, z, ex, ey, ez);
        var path = new ArrayList<String>();
        double previous = 0;
        do {
            assertTrue(cells.entry >= previous && cells.entry <= 1);
            previous = cells.entry;
            path.add(cells.x + "/" + cells.y + "/" + cells.z);
            assertTrue(path.size() <= 64);
        } while (cells.advance());
        return path;
    }

    @Test void roofIsVisitedEvenWhenDropStartsInItsUpperFraction() {
        assertEquals(List.of("8/111/8", "8/110/8"), walk(8.5, 111.99, 8.5, 8.5, 110.9, 8.5));
        assertEquals(List.of("8/112/8", "8/111/8", "8/110/8"),
                walk(8.2, 112.1, 8.2, 8.3, 110.7, 8.2));
    }

    @Test void grazingWallIsCheckedInBothDirectionsAtAChunkEdge() {
        // This wall occupies only 1/100 of the segment. Uniform samples can jump over it.
        assertEquals(List.of("15/4/0", "16/4/0", "16/3/0"),
                walk(15.51, 4.5, .2, 16.51, 3.5, .2));
        assertEquals(List.of("16/3/0", "16/4/0", "15/4/0"),
                walk(16.51, 3.5, .2, 15.51, 4.5, .2));
    }

    @Test void boundariesAndNegativeCoordinatesDoNotExtendPastTheTarget() {
        assertEquals(List.of("-16/-3/0", "-17/-3/0"), walk(-16, -3, 0, -17, -3, 0));
        assertEquals(List.of("0/0/0", "1/1/1", "2/2/2"), walk(0, 0, 0, 2, 2, 2));
        assertEquals(List.of("-1/4/0"), walk(-.25, 4, .25, -.25, 4, .25));
    }

    @Test void windAndUpwindTracesCrossTheSameCells() {
        var random = new SplittableRandom(2641);
        for (int i = 0; i < 2048; i++) {
            double x = random.nextDouble(-1000, 1000), y = random.nextDouble(-112, 320), z = random.nextDouble(-1000, 1000);
            double ex = x + random.nextDouble(-14, 14), ey = y - random.nextDouble(14), ez = z + random.nextDouble(-14, 14);
            var path = walk(x, y, z, ex, ey, ez);
            int steps = (int) (Math.abs(Math.floor(x) - Math.floor(ex)) + Math.abs(Math.floor(y) - Math.floor(ey))
                    + Math.abs(Math.floor(z) - Math.floor(ez)));
            assertEquals(steps + 1, path.size());
            assertEquals(path.reversed(), walk(ex, ey, ez, x, y, z));
        }
    }
}

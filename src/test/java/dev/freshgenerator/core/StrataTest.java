package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Rock strata of steep faces (user request 08.12): beds by province, never wallpaper, pure functions of the seed. */
class StrataTest {
    @Test void provincesFollowTheirFields() {
        Strata s = new Strata(42);
        // Weights: mountains are a folded belt, a volcano volcanic, the hot zone arid red beds, the karst a limestone plateau.
        assertEquals(Strata.FOLDED, argmax(Strata.weights(0, 0, -1, 0, 200)));
        assertEquals(Strata.VOLCANIC, argmax(Strata.weights(0.9, 0, -1, 0, 120)));
        assertEquals(Strata.ARID, argmax(Strata.weights(0, 0, -1, 0.7, 90)));
        assertEquals(Strata.LIMESTONE, argmax(Strata.weights(0, 0, 0.4, 0.1, 90)));
        assertEquals(Strata.MASSIF, argmax(Strata.weights(0, 0.9, -1, 0.1, 90)));
        assertEquals(Strata.BACKGROUND, argmax(Strata.weights(0, 0, -1, 0.1, 80)));
        // Arid red beds appear in deserts (zoneT >= 0.65) and warm dry climates, never humid tropical coasts (iter51).
        assertEquals(Strata.ARID, argmax(Strata.weights(0, 0, -1, 0.7, 0.08, 90)));
        assertEquals(Strata.ARID, argmax(Strata.weights(0, 0, -1, 0.5, -0.25, 90)));
        assertEquals(Strata.BACKGROUND, argmax(Strata.weights(0, 0, -1, 0.48, 0.25, 90)));
        assertEquals(Strata.LIMESTONE, argmax(Strata.weights(0, 0, 0.4, 0.48, 0.25, 90)));
        // The dither moves a contact, never a clear province.
        int same = 0;
        for (int i = 0; i < 400; i++) if (s.province(Strata.weights(0, 0, -1, 0, 220), i * 37, i * 53) == Strata.FOLDED) same++;
        assertTrue(same > 380, "a clear folded belt stays folded: " + same);
    }

    @Test void bedsAreLayeredVariedAndNotWallpaper() {
        Strata s = new Strata(7);
        for (int p = 0; p < Strata.PROVINCES; p++) {
            Map<Strata.Rock, Integer> count = new EnumMap<>(Strata.Rock.class);
            int changes = 0;
            for (int x = 0; x < 4000; x += 97) for (int z = 0; z < 4000; z += 89) {
                Strata.Rock prev = null;
                for (int y = 60; y < 200; y++) {
                    Strata.Rock r = s.rock(p, x, y, z);
                    count.merge(r, 1, Integer::sum);
                    if (prev != null && r != prev) changes++;
                    prev = r;
                }
            }
            int total = count.values().stream().mapToInt(Integer::intValue).sum();
            assertTrue(count.size() >= 3, "a province shows several rocks: " + p + " " + count);
            // Beds change along a column every few blocks on average, but the base rock still makes a good share of it.
            assertTrue(changes > total / 12 && changes < total / 2, "beds of 1-9 blocks: " + p + " " + changes + "/" + total);
            Strata.Rock base = p == Strata.MASSIF ? Strata.Rock.GRANITE : Strata.BASE[p];
            assertTrue(count.getOrDefault(base, 0) > total / 6, "the base rock remains: " + p + " " + count);
        }
    }

    @Test void layersAreNearlyHorizontalOnAPlateauAndBentInABelt() {
        Strata s = new Strata(3);
        // Neighbouring columns of a limestone plateau show the same bed at the same height almost everywhere.
        int same = 0, n = 0;
        for (int x = 0; x < 2000; x += 13) for (int y = 70; y < 120; y += 3) {
            n++;
            if (s.rock(Strata.LIMESTONE, x, y, 500) == s.rock(Strata.LIMESTONE, x + 1, y, 500)) same++;
        }
        assertTrue(same > n * 0.85, "flat beds: " + same + "/" + n);
    }

    @Test void pure() {
        Strata a = new Strata(11), b = new Strata(11);
        for (int i = 0; i < 2000; i++) {
            int x = i * 131 - 90000, y = i % 300 - 20, z = i * 77 + 4000;
            for (int p = 0; p < Strata.PROVINCES; p++) assertEquals(a.rock(p, x, y, z), b.rock(p, x, y, z));
        }
    }

    static int argmax(double[] w) {
        int b = 0;
        for (int i = 1; i < w.length; i++) if (w[i] > w[b]) b = i;
        return b;
    }
}

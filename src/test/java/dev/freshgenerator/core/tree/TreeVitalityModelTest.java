package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.tree.TreeVitalityModel.Action;
import dev.freshgenerator.core.tree.TreeVitalityModel.SiteSnapshot;
import dev.freshgenerator.core.tree.TreeVitalityModel.Stage;
import dev.freshgenerator.core.tree.TreeVitalityModel.State;
import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.tree.TreeSpecies.*;
import static dev.freshgenerator.core.tree.TreeVitalityModel.*;
import static org.junit.jupiter.api.Assertions.*;

class TreeVitalityModelTest {
    private static SiteSnapshot site(int sky, boolean wet, boolean undercut, boolean roof, boolean house,
                                     boolean storm, int day) {
        return new SiteSnapshot(sky, roof, 1, wet, undercut ? 1 : wet ? 4 : 0, undercut, undercut ? 5 : 0,
                .2, .7, 0, storm, house, 30, 10, 5, 123, day, day);
    }

    @Test void fullLightAndIntactRootsNeverDieInStorms() {
        for (var species : TreeSpecies.values()) {
            State state = State.HEALTHY;
            for (int day = 0; day < 100; day++) {
                var d = step(species, state, site(15, false, false, false, false, true, day));
                assertEquals(Action.NONE, d.action());
                assertEquals(State.HEALTHY, d.state());
                assertTrue(d.state().empty());
                state = d.state();
            }
        }
    }

    @Test void birchLosesFoliageThenTwigsThenConvertsOnceAndFallsOnlyInStorm() {
        State state = State.HEALTHY;
        Action[] expected = {Action.NONE, Action.SHED_SHADED_LEAVES, Action.SHED_SHADED_LEAVES,
                Action.PRUNE_DEAD_TWIGS, Action.PRUNE_DEAD_TWIGS, Action.CONVERT_TO_SNAG, Action.NONE};
        Stage[] stage = {Stage.HEALTHY, Stage.STRESSED, Stage.STRESSED, Stage.DECLINING, Stage.DECLINING,
                Stage.SNAG, Stage.SNAG};
        for (int day = 0; day < expected.length; day++) {
            var d = step(BIRCH, state, site(3, false, false, false, false, false, day));
            assertEquals(expected[day], d.action());
            assertEquals(stage[day], d.state().stage());
            assertEquals(SHADE, d.state().causeMask());
            state = d.state();
        }
        int storms = 0;
        for (int day = 7; day < 1031; day++) {
            var clear = step(BIRCH, state, site(15, false, false, false, false, false, day));
            assertEquals(Action.NONE, clear.action());
            assertEquals(Stage.SNAG, clear.state().stage());
            assertEquals(SHADE, clear.state().causeMask());
            var weather = site(15, false, false, false, false, true, day);
            var d = step(BIRCH, state, weather);
            assertEquals(d, step(BIRCH, state, weather));
            if (d.action() == Action.FALL) storms++;
            assertFalse(shouldFall(BIRCH, state, site(15, false, false, false, true, true, day)));
        }
        assertTrue(storms > 0 && storms < 200, "only a few storm windows exceed the trunk resistance");
    }

    @Test void shadeTolerantTreesSurviveDimLightAndBuildingsAreNeverCompetitors() {
        for (int sky : new int[]{0, 3, 6}) for (int day = 0; day < 100; day++) {
            assertTrue(step(BIRCH, State.HEALTHY, site(sky, false, false, true, false, true, day)).state().empty());
            assertTrue(step(BIRCH, State.HEALTHY, site(sky, false, false, false, true, true, day)).state().empty());
            assertTrue(step(SPRUCE, State.HEALTHY, site(6, false, false, false, false, false, day)).state().empty());
            assertTrue(step(AZALEA, State.HEALTHY, site(6, false, false, false, false, false, day)).state().empty());
        }
    }

    @Test void drainageAndRemovingTheCompetitorReverseDeclineWithoutFurtherPruning() {
        for (boolean wet : new boolean[]{false, true}) {
            State state = State.HEALTHY;
            for (int day = 0; day < 4; day++)
                state = step(BIRCH, state, site(wet ? 15 : 3, wet, false, false, false, false, day)).state();
            assertEquals(Stage.DECLINING, state.stage());
            assertEquals(wet ? WATER : SHADE, state.causeMask());
            for (int day = 4; day < 8; day++) {
                var d = step(BIRCH, state, site(15, false, false, false, false, false, day));
                assertEquals(Action.NONE, d.action());
                state = d.state();
            }
            assertEquals(State.HEALTHY, state);
        }
    }

    @Test void floodingIsSpeciesSpecificAndOneWetBankIsSafe() {
        for (var species : new TreeSpecies[]{ACACIA, PINE, MANGROVE}) {
            var state = State.HEALTHY;
            for (int day = 0; day < 4; day++) {
                state = step(species, state, site(15, true, false, false, false, false, day)).state();
                if (species == MANGROVE) assertEquals(0, state.waterStress());
                else if (day == 2) assertEquals(Stage.DECLINING, state.stage());
            }
            assertEquals(species == MANGROVE ? Stage.HEALTHY : Stage.SNAG, state.stage());
            var bank = new SiteSnapshot(15, false, 1, false, 1, false, 1, .8, 2, 0,
                    false, false, 20, 9, 5, 1, 2, 3);
            assertTrue(step(species, State.HEALTHY, bank).state().empty());
        }
    }

    @Test void criticalUndercutNeedsActualLossNoHouseAndAnAdultTree() {
        var state = State.HEALTHY;
        var undercut = site(15, false, true, false, false, false, 0);
        for (int day = 0; day < 2; day++) {
            var d = step(OAK, state, undercut);
            assertNotEquals(Action.FALL, d.action());
            state = d.state();
        }
        var d = step(OAK, state, undercut);
        assertEquals(15, d.state().rootLoss());
        assertEquals(ROOT_LOSS, d.state().causeMask());
        assertEquals(Action.FALL, d.action());
        assertFalse(shouldFall(OAK, d.state(), site(15, false, true, false, true, true, 1)));
        assertFalse(shouldFall(OAK, d.state(), site(15, false, false, false, false, false, 1)));
        for (int[] small : new int[][]{{4, 8}, {20, 3}}) {
            var sapling = new SiteSnapshot(15, false, 1, false, 0, true, 5, 1, 2, 0,
                    true, false, small[0], small[1], 2, 0, 0, 0);
            assertFalse(shouldFall(BIRCH, d.state(), sapling));
        }
        State repaired = step(OAK, State.HEALTHY, undercut).state();
        for (int i = 0; i < 3; i++)
            repaired = step(OAK, repaired, site(15, false, false, false, false, false, i)).state();
        assertTrue(repaired.empty());
    }

    @Test void combinedStressCountsTheSecondLargestAndFireCannotRepeatOtherObservations() {
        var previous = new State(3, 4, 5, 0, Stage.STRESSED, SHADE | WATER | ROOT_LOSS, 15);
        var d = impulse(previous, 6, 16);
        assertEquals(new State(3, 4, 5, 6, Stage.DECLINING, 15, 16), d.state());
        assertEquals(Action.PRUNE_DEAD_TWIGS, d.action());
        var hit = impulse(State.HEALTHY, 10, 3);
        assertEquals(Action.CONVERT_TO_SNAG, hit.action());
        assertEquals(FIRE_LIGHTNING, hit.state().causeMask());
        assertEquals(Stage.SNAG, hit.state().stage());
        assertEquals(Action.NONE, impulse(hit.state(), 10, 3).action());
        var scar = impulse(State.HEALTHY, 4, 3).state();
        assertEquals(4, step(PINE, scar, site(15, false, false, false, false, false, 15)).state().fireTrauma());
        assertEquals(3, step(PINE, scar, site(15, false, false, false, false, false, 16)).state().fireTrauma());
    }

    @Test void sparseCrownAcceleratesIrreversibleDeclineOnlyIfAlreadyStressed() {
        var sparse = new SiteSnapshot(3, false, .07, false, 0, false, 0, 0, 0, 0,
                false, false, 9, 6, 4, 0, 0, 0);
        assertEquals(Stage.HEALTHY, step(OAK, State.HEALTHY, sparse).state().stage());
        var stressed = new State(7, 0, 0, 0, Stage.STRESSED, SHADE, 0);
        assertEquals(Stage.SNAG, step(OAK, stressed, sparse).state().stage());
    }

    @Test void packedStateRoundTripsAllCountersAndLayoutBoundaries() {
        for (int bits = 0; bits <= 0xffff; bits++) assertEquals(bits, State.unpack(bits).pack());
        for (int mask = 0; mask <= 15; mask++) for (int day = 0; day <= 255; day++)
            for (Stage stage : Stage.values()) for (int high = 0; high < 16; high++) {
                var state = new State((high & 1) * 15, ((high >> 1) & 1) * 15, ((high >> 2) & 1) * 15,
                        ((high >> 3) & 1) * 15, stage, mask, day);
                assertEquals(state, State.unpack(state.pack()));
                assertEquals(0, state.pack() >>> 30);
            }
        assertEquals(0x3fff_ffff, new State(15, 15, 15, 15, Stage.SNAG, 15, 255).pack());
        assertEquals(0, new State(0, 0, 0, 0, Stage.HEALTHY, 0, 256).lastEvalDay());
    }

    @Test void nearPlayerBuildProtectsWaterAndUndercutWhileArtificialShadeDoesNotBlockStormFall() {
        // Near a player build (house=true), decorative pond or basement undercut must not stress or kill the tree.
        State waterProtected = State.HEALTHY;
        State undercutProtected = State.HEALTHY;
        for (int day = 0; day < 10; day++) {
            waterProtected = step(ACACIA, waterProtected, site(15, true, false, false, true, false, day)).state();
            undercutProtected = step(OAK, undercutProtected, site(15, false, true, false, true, false, day)).state();
        }
        assertTrue(waterProtected.empty(), "nearPlayerBuild must suppress waterStress");
        assertTrue(undercutProtected.empty(), "nearPlayerBuild must suppress rootLoss");
        // Conversely, roof shade alone (roof=true, house=false) only suppresses shadeStress, not fire snag storm fall.
        State fireSnag = impulse(State.HEALTHY, 10, 0).state();
        assertEquals(Stage.SNAG, fireSnag.stage());
        boolean fellUnderRoof = false;
        for (int day = 1; day < 1031; day++) {
            if (shouldFall(BIRCH, fireSnag, site(3, false, false, true, false, true, day))) {
                fellUnderRoof = true;
                break;
            }
        }
        assertTrue(fellUnderRoof, "shadedByArtificial alone must not block shouldFall when nearPlayerBuild is false");
    }
}

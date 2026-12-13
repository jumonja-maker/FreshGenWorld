package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WetlandReliefTest {
    private record Plane(double heat, double e, boolean shore) implements HydroInputs {
        @Override public double height(int x,int z) { return 65; }
        @Override public double temperature(int x,int z) { return heat; }
        @Override public double moisture(int x,int z) { return -.3; }
        @Override public double continents(int x,int z) { return .3; }
        @Override public double erosion(int x,int z) { return e; }
        @Override public boolean seaNear(int x,int z) { return shore; }
    }

    private static HydroField.Column base(double h) {
        var c = new HydroField.Column();
        c.base = c.terrain = h;
        return c;
    }

    @Test void lowlandMosaicHasStableBanksPoolsAndDeepThreads() {
        for (double t : new double[]{-.13,.47}) {
            var a = new WetlandRelief(new Plane(t,.68,true),7837);
            var b = new WetlandRelief(new Plane(t,.68,true),7837);
            int wet=0,deep=0;
            for(int x=-128;x<128;x++) for(int z=-128;z<128;z++) {
                var c=base(65); a.apply(x,z,c);
                var r=base(65); b.apply(x,z,r);
                assertEquals(c.terrain,r.terrain);
                assertTrue(c.terrain>=56 && c.terrain<=WetlandRelief.CREST);
                if (c.wetIncludingSea()) {
                    wet++;
                    assertEquals(62,c.effectiveWater());
                    assertEquals(0,c.dryBanks());
                }
                if (c.terrain<59) deep++;
                var shelf=base(60); a.apply(x,z,shelf);
                assertTrue(shelf.terrain<=64);
            }
            assertTrue(wet>16000 && wet<51000, "wet="+wet);
            assertTrue(deep>40 && deep<12000, "deep="+deep);
        }
    }

    @Test void tinyPriorLakeCarveCannotDisableWetlandAndFormVerticalWalls() {
        var m=new WetlandRelief(new Plane(.3,.65,true),-937687072);
        var a=base(66.3); var b=base(66.3);
        b.terrain-=.001;
        m.apply(-8469,11712,a);
        m.apply(-8469,11712,b);
        assertEquals(a.terrain,b.terrain,.002);
    }

    @Test void protectDryInlandWarmLandColdZonesRiversLakesAndSinks() {
        for (Plane p : new Plane[]{new Plane(.45,.74,false),new Plane(-.49,.7,true),new Plane(.31,.4,true)}) {
            var c=base(65);new WetlandRelief(p,12).apply(2,3,c);
            assertEquals(65,c.terrain);
        }
        var m=new WetlandRelief(new Plane(.42,.78,true),6);
        for (int i=0;i<7;i++) {
            var c=base(65);
            switch(i) {
                case 0 -> c.seaFree=true;
                case 1 -> c.kind=HydroField.RIVER;
                case 2 -> c.kind=HydroField.LAKE;
                case 3 -> c.playa=67;
                case 4 -> c.wetDistance=5;
                case 5 -> c.water=67;
                case 6 -> c.kind=HydroField.POOL;
            }
            m.apply(-449,123,c);
            assertEquals(65,c.terrain);
        }
    }
}

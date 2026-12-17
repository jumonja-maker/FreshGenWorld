package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BiomeBeltTest {
    @Test void quartUpliftMatchesLocalTerrainOnEitherSideOfMaskSeams() {
        var in = CoastFormsTest.world(.36, .25, .5, 52);
        var forms = new CoastForms(11, in);
        int lifted = 0, seam = 0;
        for (int x = -256; x <= 1536; x += 4) for (int z = -1024; z <= 1024; z += 4) {
            if ((x & 255) != 252 && (z & 255) != 252 && (x & 31) != 0) continue;
            double total = 0;
            for (int u=x; u<=x+4; u+=4) for (int v=z; v<=z+4; v+=4) {
                double h = forms.fjords.apply(u,v,in.ground(u,v),in);
                total += forms.towers.apply(u,v,h,in) - h;
            }
            assertEquals(total/4, forms.towerUpliftQuart(x,z), 1e-9);
            if (total > 0) { lifted++; if ((x & 255)==252 || (z & 255)==252) seam++; }
        }
        assertTrue(lifted > 0 && seam > 0);
    }

    @Test void biomeEdgeIsSmoothWhileSnowDriftsStillVary() {
        assertFalse(SnowLine.biomeCold(Double.NaN,0,100,0));
        int blockChanges=0, biomeChanges=0;
        for (int x=-1500; x<1500; x++) {
            int y=125;
            double t=SnowLine.threshold(0,y)-SnowLine.effective(0,y);
            if (SnowLine.cold(t,x,y,0)!=SnowLine.cold(t,x+1,y,0)) blockChanges++;
            if (SnowLine.biomeCold(t,x,y,0)!=SnowLine.biomeCold(t,x+1,y,0)) biomeChanges++;
        }
        assertTrue(biomeChanges>0 && biomeChanges<blockChanges);
    }
}

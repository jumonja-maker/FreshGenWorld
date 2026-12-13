package dev.freshgenerator.core.hydro;

import dev.freshgenerator.core.GradientNoise;
import java.util.concurrent.atomic.AtomicReferenceArray;
import static dev.freshgenerator.core.hydro.HydroClimate.smooth;

/** Fine relief on the swamp part of the floodplain. Works after drainage, before containment.
 * Use the pre-drainage climate and SeaReach only: resolving biomes here would recurse into terrain.
 * The native sea fills hollows. Never assign independent, potentially perched water levels. */
final class WetlandRelief {
    static final double LOW = 57, CREST = 64.8;
    private final HydroInputs in;
    private final GradientNoise creek, peat, ridge;
    private record Cell(int x, int z, double strength) {}
    private final AtomicReferenceArray<Cell> grid = new AtomicReferenceArray<>(4096);

    WetlandRelief(HydroInputs in, long seed) {
        this.in = in;
        creek = new GradientNoise(seed ^ 0x4d41525348L);
        peat = new GradientNoise(seed ^ 0x5345444745L);
        ridge = new GradientNoise(seed ^ 0x42414e4b53L);
    }

    private double climate(int x, int z) {
        double e = in.erosion(x,z);
        if (e <= .545) return 0;
        double t = in.temperature(x,z);
        if (t < -.30 || t >= .20 && !in.seaNear(x,z)) return 0;
        return smooth(.545,.582,e) * smooth(-.315,-.27,t) * smooth(-.15,-.08,in.continents(x,z));
    }

    private double sample(int x, int z) {
        int i = (x * 0x9E3779B9 + z * 0x7F4A7C15) >>> 20;
        Cell cell = grid.get(i);
        if (cell != null && cell.x == x && cell.z == z) return cell.strength;
        double weight = climate(x,z);
        grid.set(i,new Cell(x,z,weight));
        return weight;
    }

    private double mask(int x, int z) {
        int a = x & ~15, b = z & ~15;
        double u = (x-a)/16., v = (z-b)/16.;
        return (1-v)*((1-u)*sample(a,b)+u*sample(a+16,b))
                + v*((1-u)*sample(a,b+16)+u*sample(a+16,b+16));
    }

    void apply(int x, int z, HydroField.Column c) {
        double h = c.base;
        if (h <= LOW || h >= 70 || c.seaFree || c.kind != HydroField.NONE || c.water != HydroModel.NO_WATER
                || c.playa != HydroModel.NO_WATER || c.wetDistance <= 6) return;
        // A valley shoulder can cut as little as 0.001 block even 30 blocks from a lake.
        // A binary carve gate left a five-block vertical rim there (-937687072, -8469 11712).
        double strength = mask(x,z) * (1 - smooth(.02,1.6,Math.abs(c.terrain-h)));
        if (strength <= 0 || in.riftShore(x,z) || in.formRise(x,z) > 0 || in.infiltration(x,z) > 0) return;
        strength *= smooth(LOW,60.8,h) * (1-smooth(66,70,h)) * smooth(6,17,c.wetDistance);
        // Irregular low ridges, broken by pools and winding creeks. Shoulders are broad and
        // shallow. Only occasional thalwegs cut deeply. Avoid a grid of circular pits.
        double bank = ridge.fractal(x,z,54,2);
        double tussock = peat.fractal(x,z,16,2);
        double bend = creek.fractal(x+13*bank,z+9*tussock,83,2);
        double channel = 1-smooth(.012,.16,Math.abs(bend));
        double scour = smooth(.06,.51,peat.fractal(x+97,z-83,91,2));
        double target = 62.54 + 3.15*bank + 2.45*tussock + .14*(h-63)
                - channel*(1.65 + 2.75*scour);
        target = Math.clamp(target, Math.max(56.5,h-9), Math.min(CREST,h+4));
        c.terrain += strength*(target-c.terrain);
        // Bank moisture and the entrance guard use the same sea datum as the aquifer.
        // Only a channel actually below the waterline gets zero distance.
        double distance = Math.max(0,c.terrain-HydroModel.SEA_WATER)*3 + 28*(1-strength);
        if (c.terrain <= HydroModel.SEA_WATER) distance = 0;
        if (distance < c.wetDistance) {
            c.wetDistance = distance;
            c.nearWater = HydroModel.SEA_WATER;
        }
    }
}

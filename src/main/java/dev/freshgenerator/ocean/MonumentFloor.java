package dev.freshgenerator.ocean;

import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;

import java.util.Arrays;

/** Ocean monuments stand on the sea floor of the current world. The native monument is built at a fixed height (its base
 * at Y39, the top at Y61) and fills prismarine columns from its base down to the floor: on the native deep floor (Y30-38)
 * a plinth of a few blocks. The deep ocean of the current world (29.11, floor about Y-25) would have put every monument
 * on a prismarine tower of 60+ blocks, so here the whole building (shell and rooms) is lowered onto the floor under it;
 * its water box, wings, elder guardians and the guardians' spawning follow the pieces. Other worlds keep the native
 * height; a loaded monument keeps the height it was generated at (OceanMonumentStructure rebuilds its pieces on load). */
public final class MonumentFloor {
    private MonumentFloor() { }
    /** Native base of the monument building and its footprint. */
    public static final int NATIVE_BASE = 39, SIZE = 58, OFFSET = 29;
    /** Native height of the building's water box above its base (Y39 to Y64): the box clears every block of the
     * footprint up to the sea, so a lowered building would cut a square shaft through the floor above it. */
    public static final int NATIVE_WATER_BOX = 64 - NATIVE_BASE;
    /** Deepest cut into the highest sampled floor: the building's water box clears the footprint above its base, and a
     * base at the median of a sloping floor cut walls of 10-20 blocks into the upper side (code review 29.11 #3). */
    static final int MAX_CUT = 4;
    private static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.levelgen.NoiseGeneratorSettings> WORLD =
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.NOISE_SETTINGS,
                    net.minecraft.resources.Identifier.parse("freshgenerator:highlands_v2"));

    /** Vertical offset (zero or negative) that puts the building of the start chunk on its floor. */
    public static int offset(Structure.GenerationContext context) {
        if (!(context.chunkGenerator() instanceof NoiseBasedChunkGenerator noise)
                || !noise.generatorSettings().is(WORLD))
            return 0;
        // The sea floor of the drainage model's ground (cached corners): nine full noise columns per start held a worker
        // for 60 ms and built the drainage tiles round it while the other workers waited on its structure start.
        var field = dev.freshgenerator.hydrology.HydrologyDensity.field(context.randomState(), noise.generatorSettings().value());
        if (field == null) return 0;
        var model = field.model();
        var ground = model.terrain();
        int x0 = context.chunkPos().getMinBlockX() - OFFSET, z0 = context.chunkPos().getMinBlockZ() - OFFSET;
        int[] floor = new int[9];
        int n = 0;
        // With the canyons and guyots of the sea floor (HydroModel.seaFloor, as the noise fill builds it): a monument on a
        // guyot's province stood at the plain under the plateau, inside the edifice (code review 30.11).
        for (int j = 0; j < 3; j++) for (int i = 0; i < 3; i++) {
            int x = x0 + 4 + i * (SIZE - 9) / 2, z = z0 + 4 + j * (SIZE - 9) / 2;
            double h = ground.at(x, z);
            if (h < dev.freshgenerator.core.hydro.HydroModel.SEA_LEVEL - dev.freshgenerator.core.hydro.SeaCanyons.FADE_NONE) h = model.seaFloor(x, z, h);
            floor[n++] = (int) Math.floor(h) + 1;
        }
        return offset(floor, context.heightAccessor().getMinY());
    }

    /** Offset for floor heights (first free block above the ground) under the footprint: the base one block into the
     * median floor, but at most MAX_CUT blocks below the highest floor - the lower parts get the native prismarine fill
     * (a plinth, as on an uneven native floor), the higher parts are cut a few blocks at most. Never raised. */
    static int offset(int[] floor, int minY) {
        int[] s = floor.clone();
        Arrays.sort(s);
        int base = Math.max(Math.max(s[s.length / 2] - 1, s[s.length - 1] - 1 - MAX_CUT), minY + 16);
        return Math.min(0, base - NATIVE_BASE);
    }
}

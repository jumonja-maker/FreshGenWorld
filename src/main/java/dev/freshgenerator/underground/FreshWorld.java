package dev.freshgenerator.underground;

import dev.freshgenerator.core.CoalSeams;
import dev.freshgenerator.core.Craton;
import dev.freshgenerator.core.Kimberlite;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

/** The current world of the mod and the seeded models of its underground (docs/underworld-ocean-1.0.md). Every
 * underground rule of the mod asks here first: native worlds and other world types stay untouched. */
public final class FreshWorld {
    public static final ResourceKey<NoiseGeneratorSettings> SETTINGS =
            ResourceKey.create(Registries.NOISE_SETTINGS, Identifier.parse("freshgenerator:highlands_v2"));
    private FreshWorld() { }

    /** Whether a generator is the current world of the mod (supports both keyed presets and Holder.Direct inlined settings). */
    public static boolean is(ChunkGenerator generator) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return false;
        return matches(noise.generatorSettings());
    }

    /** Keys are authoritative. Only unkeyed inline settings may use the structural fallback. */
    public static boolean matches(net.minecraft.core.Holder<NoiseGeneratorSettings> holder) {
        if (holder.is(SETTINGS)) return true;
        return holder.unwrapKey().isEmpty()
                && dev.freshgenerator.hydrology.FastChunkFill.preliminaryMatches(holder.value());
    }

    /** Seeded pure models of the underground of a world. */
    public record Models(long seed, Craton craton, Kimberlite pipes, CoalSeams seams) { }
    private static volatile Models last;
    public static void clearLast() { last = null; }

    /** The models of the world with this seed (cheap to build; the last world's are kept). */
    public static Models models(long seed) {
        Models m = last;
        if (m != null && m.seed == seed) return m;
        Craton craton = new Craton(seed);
        m = new Models(seed, craton, new Kimberlite(seed, craton), new CoalSeams(seed));
        last = m;
        return m;
    }
}

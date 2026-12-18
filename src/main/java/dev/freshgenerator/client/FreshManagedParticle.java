package dev.freshgenerator.client;

/**
 * Public marker interface for client-only FreshGenerator particles tracked in external ticket
 * budgets ({@link LeafFallEngine}, {@link AzaleaFireflyEngine}), allowing {@code ParticleEngine}
 * mixins to mark engine-rejected instances removed without package-visibility reflection.
 */
public interface FreshManagedParticle {
    /** Called strictly when {@code ParticleGroup.add(Particle)} rejects this particle. */
    void freshgenerator$markRejected();
}

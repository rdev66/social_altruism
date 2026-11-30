package dev.freireservices.social_altruism.trust;

/** Stable, canonically ordered identifier for an agent in the trust network. */
public record AgenteId(int id) implements Comparable<AgenteId> {

    public AgenteId {
        if (id < 0) {
            throw new IllegalArgumentException("AgenteId must be >= 0: " + id);
        }
    }

    @Override
    public int compareTo(AgenteId other) {
        return Integer.compare(this.id, other.id);
    }
}

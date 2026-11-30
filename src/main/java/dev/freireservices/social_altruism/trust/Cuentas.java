package dev.freireservices.social_altruism.trust;

/**
 * Monotonic G-Counter reputation entry authored by one observer about one observed agent.
 *
 * <p>Counts never decrement; conflict-free merge takes the component-wise maximum of all fields.
 */
public record Cuentas(long buenas, long malas, long ultimaRonda) {

    public static final Cuentas CERO = new Cuentas(0L, 0L, 0L);

    public Cuentas {
        if (buenas < 0 || malas < 0 || ultimaRonda < 0) {
            throw new IllegalArgumentException(
                    "Cuentas fields must be >= 0: buenas="
                            + buenas
                            + ", malas="
                            + malas
                            + ", ultimaRonda="
                            + ultimaRonda);
        }
    }

    /** Commutative, associative, idempotent G-Counter join. */
    public static Cuentas merge(Cuentas a, Cuentas b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return new Cuentas(
                Math.max(a.buenas(), b.buenas()),
                Math.max(a.malas(), b.malas()),
                Math.max(a.ultimaRonda(), b.ultimaRonda()));
    }

    public Cuentas registrarBuena(long ronda) {
        if (ronda < 0) {
            throw new IllegalArgumentException("ronda must be >= 0: " + ronda);
        }
        return new Cuentas(buenas + 1L, malas, Math.max(ultimaRonda, ronda));
    }

    public Cuentas registrarMala(long ronda) {
        if (ronda < 0) {
            throw new IllegalArgumentException("ronda must be >= 0: " + ronda);
        }
        return new Cuentas(buenas, malas + 1L, Math.max(ultimaRonda, ronda));
    }
}

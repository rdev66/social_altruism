package dev.freireservices.social_altruism.trust;

import java.util.Arrays;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Stateless, read-only trust evaluation with exponential decay and optional read-time distortion.
 *
 * <p>Decay and read-time perturbation ({@code etaLectura}) are applied strictly on read and never
 * mutate the underlying CRDT {@link TablaReputacion}. Indirect gossip reports are weighted
 * exclusively by the observer's direct trust ({@code conf_dir(yo -> o)}), or by {@code
 * pesoDesconocido} when no direct observation of the reporter exists, avoiding recursion.
 */
public final class Confianza {

    private Confianza() {}

    /** Decayed good and bad counts computed on read without mutating {@code c}. */
    public record Decaidas(double g, double m) {}

    public static Decaidas decaer(Cuentas c, long rondaActual, double lambda) {
        if (c == null) {
            return new Decaidas(0.0, 0.0);
        }
        if (lambda < 0.0 || Double.isNaN(lambda)) {
            throw new IllegalArgumentException("lambda must be >= 0: " + lambda);
        }
        long dt = Math.max(0L, rondaActual - c.ultimaRonda());
        double w = lambda == 0.0 ? 1.0 : Math.exp(-lambda * dt);
        return new Decaidas(c.buenas() * w, c.malas() * w);
    }

    /** Direct trust (Beta posterior mean with uniform Beta(1,1) prior). */
    public static double directa(
            TablaReputacion tabla, AgenteId objetivo, long rondaActual, double lambda) {
        return directaDesdeCuentas(tabla.directa(objetivo), rondaActual, lambda);
    }

    private static double directaDesdeCuentas(Cuentas directa, long rondaActual, double lambda) {
        Decaidas d = decaer(directa, rondaActual, lambda);
        return (d.g() + 1.0) / (d.g() + d.m() + 2.0);
    }

    /**
     * Combined direct + indirect trust {@code conf(yo -> x)} with default {@code etaLectura = 0},
     * {@code pesoDesconocido = 0.5}, and {@code seedConfig = 0}.
     */
    public static double evaluar(
            TablaReputacion tabla,
            AgenteId objetivo,
            long rondaActual,
            double lambda,
            double alpha) {
        return evaluar(
                tabla,
                objetivo,
                rondaActual,
                lambda,
                alpha,
                0.0,
                RedConfianzaConfig.DEFAULT_PESO_DESCONOCIDO,
                0L);
    }

    /**
     * Combined direct + indirect trust {@code conf(yo -> x)} with read-time distortion {@code
     * etaLectura} and unknown-reporter weight {@code pesoDesconocido}.
     *
     * <p>{@code conf(yo -> x) = (g_dir + alpha * g_ind + 1) / (g_dir + m_dir + alpha * (g_ind +
     * m_ind) + 2)}, where each indirect report {@code (g_o, m_o)} is optionally perturbed on read
     * by independent multiplicative factors {@code (1 + ug)} and {@code (1 + um)} with {@code ug,
     * um ∈ [-etaLectura, +etaLectura]} derived deterministically from {@code (propietario,
     * observador, objetivo, rondaActual, seedConfig)}, and weighted by direct trust in {@code
     * observador} (or {@code pesoDesconocido} if {@code tabla.directa(observador) == null}).
     */
    public static double evaluar(
            TablaReputacion tabla,
            AgenteId objetivo,
            long rondaActual,
            double lambda,
            double alpha,
            double etaLectura,
            double pesoDesconocido,
            long seedConfig) {
        if (alpha < 0.0 || alpha > 1.0 || Double.isNaN(alpha)) {
            throw new IllegalArgumentException("alpha must be in [0, 1]: " + alpha);
        }
        if (etaLectura < 0.0 || etaLectura > 1.0 || Double.isNaN(etaLectura)) {
            throw new IllegalArgumentException("etaLectura must be in [0, 1]: " + etaLectura);
        }
        if (pesoDesconocido < 0.0 || pesoDesconocido > 1.0 || Double.isNaN(pesoDesconocido)) {
            throw new IllegalArgumentException(
                    "pesoDesconocido must be in [0, 1]: " + pesoDesconocido);
        }

        Decaidas dir = decaer(tabla.directa(objetivo), rondaActual, lambda);
        if (alpha == 0.0) {
            return (dir.g() + 1.0) / (dir.g() + dir.m() + 2.0);
        }

        AgenteId yo = tabla.propietario();
        Map<AgenteId, Cuentas> reportes = tabla.reportesSobre(objetivo);
        if (reportes.isEmpty()) {
            return (dir.g() + 1.0) / (dir.g() + dir.m() + 2.0);
        }

        // Canonical observer order ensures deterministic floating-point summation across runs.
        AgenteId[] observadores = reportes.keySet().toArray(new AgenteId[0]);
        if (observadores.length > 1) {
            Arrays.sort(observadores);
        }
        double gInd = 0.0;
        double mInd = 0.0;
        for (AgenteId observador : observadores) {
            if (observador.equals(yo) || observador.equals(objetivo)) {
                continue;
            }
            Cuentas directaObs = tabla.directa(observador);
            double pesoReportero =
                    directaObs == null
                            ? pesoDesconocido
                            : directaDesdeCuentas(directaObs, rondaActual, lambda);
            if (pesoReportero == 0.0) {
                continue;
            }
            Decaidas dRep = decaer(reportes.get(observador), rondaActual, lambda);
            double gRep = dRep.g();
            double mRep = dRep.m();
            if (etaLectura > 0.0) {
                long hash =
                        hashLectura(yo.id(), observador.id(), objetivo.id(), rondaActual, seedConfig);
                SplittableRandom r = new SplittableRandom(hash);
                double ug = (r.nextDouble() * 2.0 - 1.0) * etaLectura;
                double um = (r.nextDouble() * 2.0 - 1.0) * etaLectura;
                gRep *= (1.0 + ug);
                mRep *= (1.0 + um);
            }
            gInd += pesoReportero * gRep;
            mInd += pesoReportero * mRep;
        }

        double num = dir.g() + alpha * gInd + 1.0;
        double den = dir.g() + dir.m() + alpha * (gInd + mInd) + 2.0;
        return num / den;
    }

    static long hashLectura(
            int propietario, int observador, int objetivo, long rondaActual, long seedConfig) {
        long h = mix64(seedConfig ^ 0x9E3779B97F4A7C15L);
        h = mix64(h ^ propietario);
        h = mix64(h ^ observador);
        h = mix64(h ^ objetivo);
        h = mix64(h ^ rondaActual);
        return h;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}

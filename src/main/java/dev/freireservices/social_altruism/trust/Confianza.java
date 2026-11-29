package dev.freireservices.social_altruism.trust;

import java.util.Arrays;
import java.util.Map;

/**
 * Stateless, read-only trust evaluation with exponential decay.
 *
 * <p>Decay is applied strictly on read and never mutates the underlying CRDT {@link
 * TablaReputacion}. Indirect gossip reports are weighted exclusively by the observer's direct trust
 * ({@code conf_dir(yo -> o)}), avoiding recursion.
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
        Decaidas d = decaer(tabla.directa(objetivo), rondaActual, lambda);
        return (d.g() + 1.0) / (d.g() + d.m() + 2.0);
    }

    /**
     * Combined direct + indirect trust {@code conf(yo -> x)}.
     *
     * <p>{@code conf(yo -> x) = (g_dir + alpha * g_ind + 1) / (g_dir + m_dir + alpha * (g_ind +
     * m_ind) + 2)}, where {@code g_ind = sum_{o != yo} conf_dir(yo -> o) * g_o(x)} and {@code
     * m_ind = sum_{o != yo} conf_dir(yo -> o) * m_o(x)}.
     */
    public static double evaluar(
            TablaReputacion tabla,
            AgenteId objetivo,
            long rondaActual,
            double lambda,
            double alpha) {
        if (alpha < 0.0 || alpha > 1.0 || Double.isNaN(alpha)) {
            throw new IllegalArgumentException("alpha must be in [0, 1]: " + alpha);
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
            double pesoReportero = directa(tabla, observador, rondaActual, lambda);
            Decaidas dRep = decaer(reportes.get(observador), rondaActual, lambda);
            gInd += pesoReportero * dRep.g();
            mInd += pesoReportero * dRep.m();
        }

        double num = dir.g() + alpha * gInd + 1.0;
        double den = dir.g() + dir.m() + alpha * (gInd + mInd) + 2.0;
        return num / den;
    }
}

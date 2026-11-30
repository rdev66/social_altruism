package dev.freireservices.social_altruism.trust;

/**
 * Configuration for the reputation and gossip trust network simulation.
 *
 * <p>Reuses v2 contractor-trust payoff defaults ({@link TrustConfig#DEFAULT_HONEST_MULT}, {@link
 * TrustConfig#DEFAULT_PICARO_MULT}, {@link TrustConfig#DEFAULT_FIXED_PAY}) so v2 and the network
 * model share a consistent economic baseline.
 */
public record RedConfianzaConfig(
        int n,
        int k,
        double pRewire,
        int rondas,
        int t0,
        int ventanaCeseW,
        int rondasBloqueoR,
        int fanoutF,
        double etaOmision,
        double etaLectura,
        double lambda,
        double alpha,
        double pesoDesconocido,
        double firmezaRecienLlegado,
        double firmezaFondo,
        double umbralPropio,
        double theta,
        double priorFirmeza,
        double pctTanteador,
        double pctFofoqueiro,
        double pctPicaro,
        double pctSanto,
        int tamanoFragmento,
        double stake,
        double honestMultiplier,
        double picaroMultiplier) {

    public static final int DEFAULT_N = 100;
    public static final int DEFAULT_K = 8;
    public static final double DEFAULT_P_REWIRE = 0.10;
    public static final int DEFAULT_RONDAS = 200;
    public static final int DEFAULT_T0 = 20;
    public static final int DEFAULT_VENTANA_W = 20;
    public static final int DEFAULT_BLOQUEO_R = 5;
    public static final double DEFAULT_LAMBDA = 0.02;
    public static final double DEFAULT_PESO_DESCONOCIDO = 0.50;
    public static final double DEFAULT_FIRMEZA_FONDO = 0.85;
    public static final double DEFAULT_UMBRAL = 0.45;
    public static final double DEFAULT_THETA = 0.50;
    public static final double DEFAULT_PRIOR_FIRMEZA = 0.25;
    public static final double DEFAULT_PCT_PICARO = 0.0;
    public static final double DEFAULT_PCT_SANTO = 0.10;
    public static final int DEFAULT_TAMANO_FRAGMENTO = 12;

    public RedConfianzaConfig {
        if (n < 4) {
            throw new IllegalArgumentException("n must be >= 4: " + n);
        }
        if (k < 0 || k >= n || (k % 2 != 0)) {
            throw new IllegalArgumentException("k must be even and in [0, n-1]: " + k);
        }
        if (pRewire < 0.0 || pRewire > 1.0) {
            throw new IllegalArgumentException("pRewire must be in [0, 1]: " + pRewire);
        }
        if (rondas <= 0) {
            throw new IllegalArgumentException("rondas must be > 0: " + rondas);
        }
        if (t0 < 0 || t0 >= rondas) {
            throw new IllegalArgumentException("t0 must be in [0, rondas-1]: " + t0);
        }
        if (ventanaCeseW <= 0) {
            throw new IllegalArgumentException("ventanaCeseW must be > 0: " + ventanaCeseW);
        }
        if (rondasBloqueoR < 0) {
            throw new IllegalArgumentException("rondasBloqueoR must be >= 0: " + rondasBloqueoR);
        }
        if (fanoutF < 0) {
            throw new IllegalArgumentException("fanoutF must be >= 0: " + fanoutF);
        }
        if (etaOmision < 0.0 || etaOmision > 1.0) {
            throw new IllegalArgumentException("etaOmision must be in [0, 1]: " + etaOmision);
        }
        if (etaLectura < 0.0 || etaLectura > 1.0) {
            throw new IllegalArgumentException("etaLectura must be in [0, 1]: " + etaLectura);
        }
        if (lambda < 0.0) {
            throw new IllegalArgumentException("lambda must be >= 0: " + lambda);
        }
        if (alpha < 0.0 || alpha > 1.0) {
            throw new IllegalArgumentException("alpha must be in [0, 1]: " + alpha);
        }
        if (pesoDesconocido < 0.0 || pesoDesconocido > 1.0) {
            throw new IllegalArgumentException(
                    "pesoDesconocido must be in [0, 1]: " + pesoDesconocido);
        }
        if (firmezaRecienLlegado < 0.0 || firmezaRecienLlegado > 1.0) {
            throw new IllegalArgumentException(
                    "firmezaRecienLlegado must be in [0, 1]: " + firmezaRecienLlegado);
        }
        if (firmezaFondo < 0.0 || firmezaFondo > 1.0) {
            throw new IllegalArgumentException("firmezaFondo must be in [0, 1]: " + firmezaFondo);
        }
        if (umbralPropio < 0.0 || umbralPropio > 1.0) {
            throw new IllegalArgumentException("umbralPropio must be in [0, 1]: " + umbralPropio);
        }
        if (theta < 0.0 || theta > 1.0) {
            throw new IllegalArgumentException("theta must be in [0, 1]: " + theta);
        }
        if (priorFirmeza < 0.0 || priorFirmeza > 1.0) {
            throw new IllegalArgumentException("priorFirmeza must be in [0, 1]: " + priorFirmeza);
        }
        if (pctTanteador < 0.0
                || pctFofoqueiro < 0.0
                || pctPicaro < 0.0
                || pctSanto < 0.0
                || pctTanteador + pctFofoqueiro + pctPicaro + pctSanto > 1.0 + 1e-9) {
            throw new IllegalArgumentException("Agent type fractions must be >= 0 and sum <= 1");
        }
        if (stake <= 0.0) {
            throw new IllegalArgumentException("stake must be > 0: " + stake);
        }
    }

    /** Standard configuration for the {@code RecienLlegado} experiment cell. */
    public static RedConfianzaConfig defaults(
            int fanoutF,
            double etaOmision,
            double etaLectura,
            double firmezaRecienLlegado,
            double pctTanteador,
            double pctFofoqueiro,
            double alpha,
            double pesoDesconocido) {
        return new RedConfianzaConfig(
                DEFAULT_N,
                DEFAULT_K,
                DEFAULT_P_REWIRE,
                DEFAULT_RONDAS,
                DEFAULT_T0,
                DEFAULT_VENTANA_W,
                DEFAULT_BLOQUEO_R,
                fanoutF,
                etaOmision,
                etaLectura,
                DEFAULT_LAMBDA,
                alpha,
                pesoDesconocido,
                firmezaRecienLlegado,
                DEFAULT_FIRMEZA_FONDO,
                DEFAULT_UMBRAL,
                DEFAULT_THETA,
                DEFAULT_PRIOR_FIRMEZA,
                pctTanteador,
                pctFofoqueiro,
                DEFAULT_PCT_PICARO,
                DEFAULT_PCT_SANTO,
                DEFAULT_TAMANO_FRAGMENTO,
                TrustConfig.DEFAULT_FIXED_PAY,
                TrustConfig.DEFAULT_HONEST_MULT,
                TrustConfig.DEFAULT_PICARO_MULT);
    }

    /** Convenience defaults with {@link #DEFAULT_PESO_DESCONOCIDO}. */
    public static RedConfianzaConfig defaults(
            int fanoutF,
            double etaOmision,
            double etaLectura,
            double firmezaRecienLlegado,
            double pctTanteador,
            double pctFofoqueiro,
            double alpha) {
        return defaults(
                fanoutF,
                etaOmision,
                etaLectura,
                firmezaRecienLlegado,
                pctTanteador,
                pctFofoqueiro,
                alpha,
                DEFAULT_PESO_DESCONOCIDO);
    }

    public RedConfianzaConfig withDimensiones(int nuevoN, int nuevoK, int nuevasRondas, int nuevoT0) {
        return new RedConfianzaConfig(
                nuevoN,
                nuevoK,
                pRewire,
                nuevasRondas,
                nuevoT0,
                ventanaCeseW,
                rondasBloqueoR,
                fanoutF,
                etaOmision,
                etaLectura,
                lambda,
                alpha,
                pesoDesconocido,
                firmezaRecienLlegado,
                firmezaFondo,
                umbralPropio,
                theta,
                priorFirmeza,
                pctTanteador,
                pctFofoqueiro,
                pctPicaro,
                pctSanto,
                tamanoFragmento,
                stake,
                honestMultiplier,
                picaroMultiplier);
    }

    public RedConfianzaConfig withFanoutF(int nuevoF) {
        return new RedConfianzaConfig(
                n,
                k,
                pRewire,
                rondas,
                t0,
                ventanaCeseW,
                rondasBloqueoR,
                nuevoF,
                etaOmision,
                etaLectura,
                lambda,
                alpha,
                pesoDesconocido,
                firmezaRecienLlegado,
                firmezaFondo,
                umbralPropio,
                theta,
                priorFirmeza,
                pctTanteador,
                pctFofoqueiro,
                pctPicaro,
                pctSanto,
                tamanoFragmento,
                stake,
                honestMultiplier,
                picaroMultiplier);
    }

    public RedConfianzaConfig withLambda(double nuevoLambda) {
        return new RedConfianzaConfig(
                n,
                k,
                pRewire,
                rondas,
                t0,
                ventanaCeseW,
                rondasBloqueoR,
                fanoutF,
                etaOmision,
                etaLectura,
                nuevoLambda,
                alpha,
                pesoDesconocido,
                firmezaRecienLlegado,
                firmezaFondo,
                umbralPropio,
                theta,
                priorFirmeza,
                pctTanteador,
                pctFofoqueiro,
                pctPicaro,
                pctSanto,
                tamanoFragmento,
                stake,
                honestMultiplier,
                picaroMultiplier);
    }

    public RedConfianzaConfig withPesoDesconocido(double nuevoPeso) {
        return new RedConfianzaConfig(
                n,
                k,
                pRewire,
                rondas,
                t0,
                ventanaCeseW,
                rondasBloqueoR,
                fanoutF,
                etaOmision,
                etaLectura,
                lambda,
                alpha,
                nuevoPeso,
                firmezaRecienLlegado,
                firmezaFondo,
                umbralPropio,
                theta,
                priorFirmeza,
                pctTanteador,
                pctFofoqueiro,
                pctPicaro,
                pctSanto,
                tamanoFragmento,
                stake,
                honestMultiplier,
                picaroMultiplier);
    }

    public RedConfianzaConfig withPctFofoqueiro(double nuevoPctFofoqueiro) {
        return new RedConfianzaConfig(
                n,
                k,
                pRewire,
                rondas,
                t0,
                ventanaCeseW,
                rondasBloqueoR,
                fanoutF,
                etaOmision,
                etaLectura,
                lambda,
                alpha,
                pesoDesconocido,
                firmezaRecienLlegado,
                firmezaFondo,
                umbralPropio,
                theta,
                priorFirmeza,
                pctTanteador,
                nuevoPctFofoqueiro,
                pctPicaro,
                pctSanto,
                tamanoFragmento,
                stake,
                honestMultiplier,
                picaroMultiplier);
    }

    public RedConfianzaConfig withPctSanto(double nuevoPctSanto) {
        return new RedConfianzaConfig(
                n,
                k,
                pRewire,
                rondas,
                t0,
                ventanaCeseW,
                rondasBloqueoR,
                fanoutF,
                etaOmision,
                etaLectura,
                lambda,
                alpha,
                pesoDesconocido,
                firmezaRecienLlegado,
                firmezaFondo,
                umbralPropio,
                theta,
                priorFirmeza,
                pctTanteador,
                pctFofoqueiro,
                pctPicaro,
                nuevoPctSanto,
                tamanoFragmento,
                stake,
                honestMultiplier,
                picaroMultiplier);
    }

    public RedConfianzaConfig withTamanoFragmento(int nuevoTamano) {
        return new RedConfianzaConfig(
                n,
                k,
                pRewire,
                rondas,
                t0,
                ventanaCeseW,
                rondasBloqueoR,
                fanoutF,
                etaOmision,
                etaLectura,
                lambda,
                alpha,
                pesoDesconocido,
                firmezaRecienLlegado,
                firmezaFondo,
                umbralPropio,
                theta,
                priorFirmeza,
                pctTanteador,
                pctFofoqueiro,
                pctPicaro,
                pctSanto,
                nuevoTamano,
                stake,
                honestMultiplier,
                picaroMultiplier);
    }

    /** Net payoff to the trustor when the trustee cooperates honestly. */
    public double gananciaCooperacionTrustor() {
        return (honestMultiplier - 1.0) * stake;
    }

    /** Net payoff to the trustor when the trustee defects / exploits. */
    public double perdidaExplotacionTrustor() {
        return (picaroMultiplier - 1.0) * stake;
    }

    /** Net payoff to the trustee when honoring the trustor's work/loan. */
    public double gananciaCooperacionTrustee() {
        return (honestMultiplier - 1.0) * stake;
    }

    /** Net payoff to the trustee when exploiting the trustor. */
    public double gananciaExplotacionTrustee() {
        return (1.0 - picaroMultiplier) * stake;
    }
}

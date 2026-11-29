package dev.freireservices.social_altruism.trust;

import dev.freireservices.social_altruism.chat.participant.ParticipantType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/**
 * Deterministic round-based engine for the pairwise trust game and anti-entropy gossip network.
 */
public final class MotorRedConfianza {

    public static final AgenteId RECIEN_LLEGADO_ID = new AgenteId(0);

    private MotorRedConfianza() {}

    /** Per-round metrics recorded for the newcomer node ({@link #RECIEN_LLEGADO_ID}). */
    public record MetricaRonda(
            int ronda,
            int explotadoEnRonda,
            int vecesExplotadoAcumulado,
            int propuestasTanteoRecibidas,
            int rechazosPropios,
            double confianzaMediaRecibida,
            double payoffAcumulado) {}

    /** Complete outcome of a single seeded simulation run. */
    public record ResultadoEjecucion(
            RedConfianzaConfig config,
            long seed,
            Red red,
            List<AgenteEstado> agentes,
            List<MetricaRonda> metricas,
            int rondaCeseExplotacion,
            int rondaCeseTanteo,
            long[][] interaccionesReales,
            long[][] difamacionesEmitidas) {

        public int totalExplotacionesRecienLlegado() {
            return metricas.isEmpty()
                    ? 0
                    : metricas.get(metricas.size() - 1).vecesExplotadoAcumulado();
        }

        public int totalPropuestasTanteoRecibidas() {
            int sum = 0;
            for (MetricaRonda m : metricas) {
                sum += m.propuestasTanteoRecibidas();
            }
            return sum;
        }

        public int totalRechazosPropios() {
            int sum = 0;
            for (MetricaRonda m : metricas) {
                sum += m.rechazosPropios();
            }
            return sum;
        }

        public double payoffFinalRecienLlegado() {
            return agentes.get(RECIEN_LLEGADO_ID.id()).payoffAcumulado();
        }

        /** Actual number of completed direct interactions where {@code observador} acted as trustor toward {@code observado}. */
        public long interaccionesReales(AgenteId observador, AgenteId observado) {
            return interaccionesReales[observador.id()][observado.id()];
        }

        /** Number of fabricated bad reports emitted under {@code observador}'s own signature against {@code observado} without interaction. */
        public long difamacionesEmitidas(AgenteId observador, AgenteId observado) {
            return difamacionesEmitidas[observador.id()][observado.id()];
        }

        /** Mean trust toward {@code objetivo} across all other agents at the final round. */
        public double confianzaMediaHacia(AgenteId objetivo) {
            long ultimaRonda = Math.max(0L, config.rondas() - 1L);
            double suma = 0.0;
            int count = 0;
            for (AgenteEstado a : agentes) {
                if (a.id().equals(objetivo)) {
                    continue;
                }
                suma += a.evaluarConfianza(objetivo, ultimaRonda, config, seed);
                count++;
            }
            return count == 0 ? 0.5 : suma / count;
        }
    }

    /** Executes one seeded run of the {@code RecienLlegado} network experiment. */
    public static ResultadoEjecucion ejecutar(RedConfianzaConfig config, long seed) {
        SplittableRandom master = new SplittableRandom(seed);
        long seedRed = master.nextLong();
        long seedPoblacion = master.nextLong();
        long seedSim = master.nextLong();

        Red red = Red.generar(config.n(), config.k(), config.pRewire(), seedRed);
        AgenteEstado[] agentes = construirPoblacion(config, red, seedPoblacion);
        return ejecutarConEstado(config, seed, red, agentes, seedSim);
    }

    /**
     * Executes a simulation on a pre-built graph and population (useful for controlled A/B tests
     * and verifying equivalence with the Pekko Typed actor runner).
     */
    public static ResultadoEjecucion ejecutarConEstado(
            RedConfianzaConfig config,
            long seed,
            Red red,
            AgenteEstado[] agentes,
            long seedSimulacion) {
        SplittableRandom rng = new SplittableRandom(seedSimulacion);
        int n = config.n();
        List<MetricaRonda> metricas = new ArrayList<>(config.rondas());
        long[][] interaccionesReales = new long[n][n];
        long[][] difamacionesEmitidas = new long[n][n];
        int explotacionesAcum = 0;

        for (int r = 0; r < config.rondas(); r++) {
            int explotadoRonda = 0;
            int propuestasTanteoRonda = 0;
            int rechazosPropiosRonda = 0;

            // Phase 1a: pairwise trust game (each active agent initiates one interaction as trustor).
            for (int u = 0; u < n; u++) {
                if (!esActivo(u, r, config.t0())) {
                    continue;
                }
                int[] activos = vecinosActivos(red.vecinos()[u], r, config.t0());
                if (activos.length == 0) {
                    continue;
                }
                int v = activos[rng.nextInt(activos.length)];
                AgenteEstado trustor = agentes[u];
                AgenteEstado trustee = agentes[v];

                boolean bloqueado = trustor.estaBloqueado(trustee.id(), r);
                boolean coopera =
                        !bloqueado
                                && trustor.decideCooperarComoTrustor(
                                        trustee.id(), r, config, seed);
                if (!coopera) {
                    if (!bloqueado && u == RECIEN_LLEGADO_ID.id()) {
                        rechazosPropiosRonda++;
                    }
                    continue;
                }

                if (resolverTrato(trustor, trustee, r, config, rng, interaccionesReales)
                        && u == RECIEN_LLEGADO_ID.id()) {
                    explotadoRonda++;
                }
            }

            // Phase 1b: active probing — each active TANTEADOR makes at most one proposal per round
            // to an active neighbor with firmezaEstimada < theta (prioritizing unprobed neighbors).
            for (int t = 0; t < n; t++) {
                if (!esActivo(t, r, config.t0())
                        || agentes[t].tipo() != ParticipantType.TANTEADOR) {
                    continue;
                }
                int[] activos = vecinosActivos(red.vecinos()[t], r, config.t0());
                AgenteEstado tanteador = agentes[t];
                AgenteId objetivo = tanteador.seleccionarObjetivoTanteo(activos, config, rng);
                if (objetivo == null) {
                    continue;
                }
                int u = objetivo.id();
                if (u == RECIEN_LLEGADO_ID.id()) {
                    propuestasTanteoRonda++;
                }

                AgenteEstado target = agentes[u];
                boolean bloqueado = target.estaBloqueado(tanteador.id(), r);
                boolean coopera =
                        !bloqueado
                                && target.decideCooperarComoTrustor(
                                        tanteador.id(), r, config, seed);
                if (!coopera) {
                    if (!bloqueado && u == RECIEN_LLEGADO_ID.id()) {
                        rechazosPropiosRonda++;
                    }
                    continue;
                }

                if (resolverTrato(target, tanteador, r, config, rng, interaccionesReales)
                        && u == RECIEN_LLEGADO_ID.id()) {
                    explotadoRonda++;
                }
            }

            // Phase 1c: signed slander — each active FOFOQUEIRO fabricates at most one bad report
            // per round under its own signature against an active neighbor without any interaction.
            for (int u = 0; u < n; u++) {
                if (!esActivo(u, r, config.t0())
                        || agentes[u].tipo() != ParticipantType.FOFOQUEIRO) {
                    continue;
                }
                int[] activos = vecinosActivos(red.vecinos()[u], r, config.t0());
                if (activos.length == 0) {
                    continue;
                }
                int objetivo = activos[rng.nextInt(activos.length)];
                agentes[u].tabla().registrarMala(agentes[objetivo].id(), r);
                difamacionesEmitidas[u][objetivo]++;
            }

            // Phase 2: anti-entropy push-pull gossip with f neighbors.
            if (config.fanoutF() > 0) {
                for (int u = 0; u < n; u++) {
                    if (!esActivo(u, r, config.t0())) {
                        continue;
                    }
                    int[] socios = seleccionarSociosGossip(u, agentes[u].tipo(), red, r, config, rng);
                    for (int v : socios) {
                        Map<AgenteId, Map<AgenteId, Cuentas>> fragU =
                                agentes[u].prepararFragmentoGossip(config, rng);
                        Map<AgenteId, Map<AgenteId, Cuentas>> fragV =
                                agentes[v].prepararFragmentoGossip(config, rng);
                        agentes[v].tabla().fusionar(fragU);
                        agentes[u].tabla().fusionar(fragV);
                    }
                }
            }

            // Phase 3: newcomer metrics for round r.
            explotacionesAcum += explotadoRonda;
            double confMedia =
                    calcularConfianzaMediaRecibida(agentes, RECIEN_LLEGADO_ID, r, config, seed);
            double payoff = agentes[RECIEN_LLEGADO_ID.id()].payoffAcumulado();
            metricas.add(
                    new MetricaRonda(
                            r,
                            explotadoRonda,
                            explotacionesAcum,
                            propuestasTanteoRonda,
                            rechazosPropiosRonda,
                            confMedia,
                            payoff));
        }

        int rondaCeseExplotacion =
                calcularRondaCeseExplotacion(
                        metricas, config.t0(), config.ventanaCeseW(), config.rondas());
        int rondaCeseTanteo =
                calcularRondaCeseTanteo(
                        metricas, config.t0(), config.ventanaCeseW(), config.rondas());
        return new ResultadoEjecucion(
                config,
                seed,
                red,
                Collections.unmodifiableList(List.of(agentes)),
                Collections.unmodifiableList(metricas),
                rondaCeseExplotacion,
                rondaCeseTanteo,
                interaccionesReales,
                difamacionesEmitidas);
    }

    /**
     * Resolves an accepted deal between {@code trustor} and {@code trustee}.
     *
     * @return {@code true} iff the trustee defected (exploited the trustor)
     */
    private static boolean resolverTrato(
            AgenteEstado trustor,
            AgenteEstado trustee,
            int ronda,
            RedConfianzaConfig config,
            RandomGenerator rng,
            long[][] interaccionesReales) {
        interaccionesReales[trustor.id().id()][trustee.id().id()]++;
        boolean honra = trustee.decideHonrarComoTrustee(trustor.id(), config);
        if (honra) {
            trustor.sumarPayoff(config.gananciaCooperacionTrustor());
            trustee.sumarPayoff(config.gananciaCooperacionTrustee());
            trustor.procesarResultadoComoTrustor(
                    trustee.id(), true, ronda, config.rondasBloqueoR(), rng);
            return false;
        }
        trustor.sumarPayoff(config.perdidaExplotacionTrustor());
        trustee.sumarPayoff(config.gananciaExplotacionTrustee());
        boolean retaliated =
                trustor.procesarResultadoComoTrustor(
                        trustee.id(), false, ronda, config.rondasBloqueoR(), rng);
        if (trustee.tipo() == ParticipantType.TANTEADOR) {
            trustee.registrarResultadoDefeccion(trustor.id(), retaliated);
        }
        return true;
    }

    /** Deterministically builds the agent population for {@code red} given {@code config}. */
    public static AgenteEstado[] construirPoblacion(
            RedConfianzaConfig config, Red red, long seedPoblacion) {
        int n = config.n();
        AgenteEstado[] agentes = new AgenteEstado[n];
        agentes[RECIEN_LLEGADO_ID.id()] =
                new AgenteEstado(
                        RECIEN_LLEGADO_ID,
                        ParticipantType.JUSTICIERO,
                        config.firmezaRecienLlegado(),
                        config.umbralPropio());

        int fondo = n - 1;
        int[] indices = new int[fondo];
        for (int i = 0; i < fondo; i++) {
            indices[i] = i + 1;
        }
        SplittableRandom rng = new SplittableRandom(seedPoblacion);
        for (int i = fondo - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int tmp = indices[i];
            indices[i] = indices[j];
            indices[j] = tmp;
        }

        int nTanteador = (int) Math.round(config.pctTanteador() * fondo);
        int nFofoqueiro = (int) Math.round(config.pctFofoqueiro() * fondo);
        int nPicaro = (int) Math.round(config.pctPicaro() * fondo);
        int nSanto = (int) Math.round(config.pctSanto() * fondo);

        int cursor = 0;
        for (int i = 0; i < nTanteador && cursor < fondo; i++, cursor++) {
            int id = indices[cursor];
            agentes[id] =
                    new AgenteEstado(
                            new AgenteId(id),
                            ParticipantType.TANTEADOR,
                            config.firmezaFondo(),
                            config.umbralPropio());
        }
        for (int i = 0; i < nFofoqueiro && cursor < fondo; i++, cursor++) {
            int id = indices[cursor];
            agentes[id] =
                    new AgenteEstado(
                            new AgenteId(id),
                            ParticipantType.FOFOQUEIRO,
                            config.firmezaFondo(),
                            config.umbralPropio());
        }
        for (int i = 0; i < nPicaro && cursor < fondo; i++, cursor++) {
            int id = indices[cursor];
            agentes[id] =
                    new AgenteEstado(
                            new AgenteId(id), ParticipantType.PICARO, 0.0, 1.0);
        }
        for (int i = 0; i < nSanto && cursor < fondo; i++, cursor++) {
            int id = indices[cursor];
            agentes[id] =
                    new AgenteEstado(
                            new AgenteId(id), ParticipantType.SANTO, 0.0, 0.0);
        }
        for (; cursor < fondo; cursor++) {
            int id = indices[cursor];
            ParticipantType tipo =
                    red.esPuente()[id] ? ParticipantType.PUENTE : ParticipantType.JUSTICIERO;
            agentes[id] =
                    new AgenteEstado(
                            new AgenteId(id), tipo, config.firmezaFondo(), config.umbralPropio());
        }
        return agentes;
    }

    static boolean esActivo(int nodo, int ronda, int t0) {
        return nodo != RECIEN_LLEGADO_ID.id() || ronda >= t0;
    }

    static int[] vecinosActivos(int[] vecinos, int ronda, int t0) {
        int count = 0;
        for (int v : vecinos) {
            if (esActivo(v, ronda, t0)) {
                count++;
            }
        }
        if (count == vecinos.length) {
            return vecinos;
        }
        int[] out = new int[count];
        int idx = 0;
        for (int v : vecinos) {
            if (esActivo(v, ronda, t0)) {
                out[idx++] = v;
            }
        }
        return out;
    }

    static int[] seleccionarSociosGossip(
            int u,
            ParticipantType tipo,
            Red red,
            int ronda,
            RedConfianzaConfig config,
            RandomGenerator rng) {
        int[] activos = vecinosActivos(red.vecinos()[u], ronda, config.t0());
        int f = Math.min(config.fanoutF(), activos.length);
        if (f <= 0) {
            return new int[0];
        }

        if (tipo == ParticipantType.PUENTE) {
            int miCom = red.comunidad()[u];
            int interCount = 0;
            for (int v : activos) {
                if (red.comunidad()[v] != miCom) {
                    interCount++;
                }
            }
            if (interCount > 0) {
                int[] inter = new int[interCount];
                int[] intra = new int[activos.length - interCount];
                int ii = 0;
                int ia = 0;
                for (int v : activos) {
                    if (red.comunidad()[v] != miCom) {
                        inter[ii++] = v;
                    } else {
                        intra[ia++] = v;
                    }
                }
                int[] elegidos = new int[f];
                int tomarInter = Math.min(f, inter.length);
                muestraSinReemplazo(inter, tomarInter, elegidos, 0, rng);
                if (tomarInter < f) {
                    muestraSinReemplazo(intra, f - tomarInter, elegidos, tomarInter, rng);
                }
                return elegidos;
            }
        }

        int[] copia = activos.clone();
        int[] elegidos = new int[f];
        muestraSinReemplazo(copia, f, elegidos, 0, rng);
        return elegidos;
    }

    private static void muestraSinReemplazo(
            int[] pool, int cantidad, int[] destino, int offset, RandomGenerator rng) {
        int len = pool.length;
        for (int i = 0; i < cantidad; i++) {
            int j = i + rng.nextInt(len - i);
            int tmp = pool[i];
            pool[i] = pool[j];
            pool[j] = tmp;
            destino[offset + i] = pool[i];
        }
    }

    static double calcularConfianzaMediaRecibida(
            AgenteEstado[] agentes,
            AgenteId objetivo,
            int ronda,
            RedConfianzaConfig config,
            long seedConfig) {
        double suma = 0.0;
        int count = 0;
        for (int u = 0; u < agentes.length; u++) {
            if (u == objetivo.id() || !esActivo(u, ronda, config.t0())) {
                continue;
            }
            suma += agentes[u].evaluarConfianza(objetivo, ronda, config, seedConfig);
            count++;
        }
        return count == 0 ? 0.5 : suma / count;
    }

    /**
     * First round {@code r >= t0} starting {@code W} consecutive exploitation-free rounds, or
     * right-censored at {@code totalRondas} if no such window occurs before simulation end.
     */
    public static int calcularRondaCeseExplotacion(
            List<MetricaRonda> metricas, int t0, int ventanaW, int totalRondas) {
        int consecutivas = 0;
        for (int r = t0; r < metricas.size(); r++) {
            if (metricas.get(r).explotadoEnRonda() == 0) {
                consecutivas++;
                if (consecutivas >= ventanaW) {
                    return r - ventanaW + 1;
                }
            } else {
                consecutivas = 0;
            }
        }
        return totalRondas;
    }

    /**
     * First round {@code r >= t0} starting {@code W} consecutive rounds with zero probing
     * proposals received by the newcomer, or right-censored at {@code totalRondas}.
     */
    public static int calcularRondaCeseTanteo(
            List<MetricaRonda> metricas, int t0, int ventanaW, int totalRondas) {
        int consecutivas = 0;
        for (int r = t0; r < metricas.size(); r++) {
            if (metricas.get(r).propuestasTanteoRecibidas() == 0) {
                consecutivas++;
                if (consecutivas >= ventanaW) {
                    return r - ventanaW + 1;
                }
            } else {
                consecutivas = 0;
            }
        }
        return totalRondas;
    }
}

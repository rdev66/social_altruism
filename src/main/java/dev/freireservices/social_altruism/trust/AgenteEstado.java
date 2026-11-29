package dev.freireservices.social_altruism.trust;

import dev.freireservices.social_altruism.chat.participant.ParticipantType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Mutable per-agent state shared identically by the synchronous engine and Pekko Typed actor
 * wrapper.
 */
public final class AgenteEstado {

    private final AgenteId id;
    private final ParticipantType tipo;
    private final double firmeza;
    private final double umbralPropio;
    private final TablaReputacion tabla;
    private final Map<AgenteId, Long> bloqueoHasta = new HashMap<>();
    private final Map<AgenteId, Long> defeccionesContra = new HashMap<>();
    private final Map<AgenteId, Long> represaliasDe = new HashMap<>();
    private final Set<AgenteId> tanteados = new HashSet<>();

    private AgenteId objetivoFofoqueiro;
    private double payoffAcumulado;

    public AgenteEstado(
            AgenteId id, ParticipantType tipo, double firmeza, double umbralPropio) {
        this.id = Objects.requireNonNull(id, "id");
        this.tipo = Objects.requireNonNull(tipo, "tipo");
        this.firmeza = firmeza;
        this.umbralPropio = umbralPropio;
        this.tabla = new TablaReputacion(id);
    }

    public AgenteId id() {
        return id;
    }

    public ParticipantType tipo() {
        return tipo;
    }

    public double firmeza() {
        return firmeza;
    }

    public double umbralPropio() {
        return umbralPropio;
    }

    public TablaReputacion tabla() {
        return tabla;
    }

    public double payoffAcumulado() {
        return payoffAcumulado;
    }

    public void sumarPayoff(double delta) {
        this.payoffAcumulado += delta;
    }

    public boolean estaBloqueado(AgenteId socio, long ronda) {
        Long hasta = bloqueoHasta.get(socio);
        return hasta != null && ronda < hasta;
    }

    public double evaluarConfianza(
            AgenteId objetivo, long ronda, RedConfianzaConfig config, long seedConfig) {
        return Confianza.evaluar(
                tabla,
                objetivo,
                ronda,
                config.lambda(),
                config.alpha(),
                config.etaLectura(),
                config.pesoDesconocido(),
                seedConfig);
    }

    public double evaluarConfianza(AgenteId objetivo, long ronda, RedConfianzaConfig config) {
        return evaluarConfianza(objetivo, ronda, config, 0L);
    }

    /** Decides whether this agent (acting as trustor/client/lender) extends trust to {@code socio}. */
    public boolean decideCooperarComoTrustor(
            AgenteId socio, long ronda, RedConfianzaConfig config, long seedConfig) {
        if (estaBloqueado(socio, ronda)) {
            return false;
        }
        return switch (tipo) {
            case PICARO -> false;
            case SANTO -> true;
            case JUSTICIERO, TANTEADOR, FOFOQUEIRO, PUENTE ->
                    evaluarConfianza(socio, ronda, config, seedConfig) >= umbralPropio;
        };
    }

    public boolean decideCooperarComoTrustor(
            AgenteId socio, long ronda, RedConfianzaConfig config) {
        return decideCooperarComoTrustor(socio, ronda, config, 0L);
    }

    /**
     * Decides whether this agent (acting as trustee/contractor/borrower) honors trust from {@code
     * trustor}.
     */
    public boolean decideHonrarComoTrustee(AgenteId trustor, RedConfianzaConfig config) {
        return switch (tipo) {
            case PICARO -> false;
            case SANTO, JUSTICIERO, FOFOQUEIRO, PUENTE -> true;
            case TANTEADOR -> firmezaEstimada(trustor, config.priorFirmeza()) >= config.theta();
        };
    }

    /** Number of past defections this agent has attempted against {@code objetivo}. */
    public long defeccionesContra(AgenteId objetivo) {
        return defeccionesContra.getOrDefault(objetivo, 0L);
    }

    /**
     * {@code TANTEADOR}'s estimate of {@code objetivo}'s firmness: fraction of past defections
     * against {@code objetivo} that received retaliation response (a), or {@code prior} without
     * history.
     */
    public double firmezaEstimada(AgenteId objetivo, double prior) {
        long defs = defeccionesContra.getOrDefault(objetivo, 0L);
        if (defs == 0L) {
            return prior;
        }
        long reps = represaliasDe.getOrDefault(objetivo, 0L);
        return (double) reps / (double) defs;
    }

    /** Records whether a {@code TANTEADOR}'s defection against {@code trustor} met retaliation (a). */
    public void registrarResultadoDefeccion(AgenteId trustor, boolean recibioRepresalia) {
        tanteados.add(trustor);
        defeccionesContra.merge(trustor, 1L, Long::sum);
        if (recibioRepresalia) {
            represaliasDe.merge(trustor, 1L, Long::sum);
        }
    }

    /**
     * Active-probing target selection for {@link ParticipantType#TANTEADOR}: considers active
     * neighbors with {@code firmezaEstimada < theta}, prioritizing those with no prior probing
     * history ({@code !tanteados.contains(cand) && defeccionesContra == 0}) first so neighbors who
     * already rejected earlier proposals do not starve other soft targets.
     *
     * @return chosen target {@link AgenteId}, or {@code null} if no active neighbor is below {@code
     *     theta}
     */
    public AgenteId seleccionarObjetivoTanteo(
            int[] vecinosActivos, RedConfianzaConfig config, RandomGenerator rng) {
        if (tipo != ParticipantType.TANTEADOR || vecinosActivos.length == 0) {
            return null;
        }
        List<AgenteId> sinHistorial = null;
        List<AgenteId> blandos = null;
        double prior = config.priorFirmeza();
        double theta = config.theta();
        for (int v : vecinosActivos) {
            AgenteId cand = new AgenteId(v);
            if (firmezaEstimada(cand, prior) < theta) {
                if (!tanteados.contains(cand) && defeccionesContra(cand) == 0L) {
                    if (sinHistorial == null) {
                        sinHistorial = new ArrayList<>();
                    }
                    sinHistorial.add(cand);
                } else {
                    if (blandos == null) {
                        blandos = new ArrayList<>();
                    }
                    blandos.add(cand);
                }
            }
        }
        AgenteId elegido = null;
        if (sinHistorial != null) {
            elegido = sinHistorial.get(rng.nextInt(sinHistorial.size()));
        } else if (blandos != null) {
            elegido = blandos.get(rng.nextInt(blandos.size()));
        }
        if (elegido != null) {
            tanteados.add(elegido);
        }
        return elegido;
    }

    /**
     * Handles outcome on the trustor side: honest delivery records {@code buena}; defection triggers
     * operationalized firmness ({@code R}-round refusal + public bad record) with probability
     * {@link #firmeza()}, or yields with probability {@code 1 - firmeza}.
     *
     * @return {@code true} iff retaliation response (a)+(b) fired
     */
    public boolean procesarResultadoComoTrustor(
            AgenteId trustee,
            boolean trusteeHonro,
            long ronda,
            int rondasBloqueoR,
            RandomGenerator rng) {
        if (trusteeHonro) {
            tabla.registrarBuena(trustee, ronda);
            return false;
        }
        boolean retaliate = firmeza >= 1.0 || (firmeza > 0.0 && rng.nextDouble() < firmeza);
        if (retaliate) {
            bloqueoHasta.put(trustee, ronda + rondasBloqueoR);
            tabla.registrarMala(trustee, ronda);
            return true;
        }
        return false;
    }

    /** Direct-state helper used by the Pekko actor path when retaliation has already been drawn. */
    public void aplicarResultadoComoTrustor(
            AgenteId trustee,
            boolean trusteeHonro,
            boolean retaliate,
            long ronda,
            int rondasBloqueoR) {
        if (trusteeHonro) {
            tabla.registrarBuena(trustee, ronda);
        } else if (retaliate) {
            bloqueoHasta.put(trustee, ronda + rondasBloqueoR);
            tabla.registrarMala(trustee, ronda);
        }
    }

    /**
     * Prepares an outgoing gossip fragment. For {@link ParticipantType#FOFOQUEIRO}, selects a
     * target with positive reputation and swaps {@code buenas <-> malas} only in the transmitted
     * fragment (never mutating {@link #tabla()}).
     */
    public Map<AgenteId, Map<AgenteId, Cuentas>> prepararFragmentoGossip(
            RedConfianzaConfig config, RandomGenerator rng) {
        AgenteId objetivo = null;
        if (tipo == ParticipantType.FOFOQUEIRO) {
            objetivo = seleccionarObjetivoFofoca(rng);
        }
        return tabla.prepararFragmento(config.tamanoFragmento(), config.etaOmision(), objetivo, rng);
    }

    /** Optional hook to pin a {@code FOFOQUEIRO}'s smear target deterministically (e.g. in tests). */
    public void fijarObjetivoFofoqueiro(AgenteId objetivo) {
        this.objetivoFofoqueiro = objetivo;
    }

    public AgenteId objetivoFofoqueiroActual() {
        return objetivoFofoqueiro;
    }

    private AgenteId seleccionarObjetivoFofoca(RandomGenerator rng) {
        if (objetivoFofoqueiro != null && !tabla.reportesSobre(objetivoFofoqueiro).isEmpty()) {
            return objetivoFofoqueiro;
        }
        List<AgenteId> positivos = new ArrayList<>();
        List<AgenteId> conBuenas = new ArrayList<>();
        for (AgenteId obs : tabla.observadosConocidos()) {
            if (obs.equals(id)) {
                continue;
            }
            long totalBuenas = 0L;
            long totalMalas = 0L;
            for (Cuentas c : tabla.reportesSobre(obs).values()) {
                totalBuenas += c.buenas();
                totalMalas += c.malas();
            }
            if (totalBuenas > totalMalas) {
                positivos.add(obs);
            }
            if (totalBuenas > 0L) {
                conBuenas.add(obs);
            }
        }
        List<AgenteId> pool = !positivos.isEmpty() ? positivos : conBuenas;
        if (pool.isEmpty()) {
            return null;
        }
        objetivoFofoqueiro = pool.get(rng.nextInt(pool.size()));
        return objetivoFofoqueiro;
    }
}

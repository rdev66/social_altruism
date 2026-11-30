package dev.freireservices.social_altruism.trust;

import dev.freireservices.social_altruism.chat.participant.ParticipantType;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.TreeMap;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class TrustNetworkTests {

    /** Watts–Strogatz graph invariants: determinism, symmetry, no self-loops, exact esPuente. */
    @Test
    public void redWattsStrogatzInvariantsAndDeterminism() {
        Red r1 = Red.generar(100, 8, 0.15, 12345L);
        Red r2 = Red.generar(100, 8, 0.15, 12345L);
        assertTrue("Same seed must generate identical Red", r1.igualA(r2));

        Red r3 = Red.generar(100, 8, 0.15, 54321L);
        assertFalse("Different seeds should diverge", r1.igualA(r3));

        for (int u = 0; u < r1.n(); u++) {
            Set<Integer> seen = new HashSet<>();
            Set<Integer> neighborComms = new HashSet<>();
            for (int v : r1.vecinos()[u]) {
                assertThat("No self-loop", v, not(equalTo(u)));
                assertTrue("No duplicate edge", seen.add(v));
                assertTrue(
                        "Undirected symmetry for (" + u + "," + v + ")",
                        Arrays.binarySearch(r1.vecinos()[v], u) >= 0);
                neighborComms.add(r1.comunidad()[v]);
            }
            assertEquals(
                    "esPuente iff edges to >= 2 distinct communities for node " + u,
                    neighborComms.size() >= 2,
                    r1.esPuente()[u]);
        }

        // p = 0 preserves exact ring lattice degree k for every node.
        Red ring = Red.generar(40, 6, 0.0, 99L);
        for (int u = 0; u < ring.n(); u++) {
            assertEquals(6, ring.vecinos()[u].length);
        }
    }

    /**
     * Test 1 (CRDT): Cuentas.merge and TablaReputacion.mergeTablas are commutative, associative,
     * and idempotent over >= 1000 seeded random pairs/triples.
     */
    @Test
    public void crdtMergeCommutativeAssociativeIdempotent() {
        SplittableRandom rng = new SplittableRandom(20261129L);
        int samples = 1500;
        for (int i = 0; i < samples; i++) {
            Cuentas a = randomCuentas(rng);
            Cuentas b = randomCuentas(rng);
            Cuentas c = randomCuentas(rng);

            assertEquals("Commutative", Cuentas.merge(a, b), Cuentas.merge(b, a));
            assertEquals(
                    "Associative",
                    Cuentas.merge(Cuentas.merge(a, b), c),
                    Cuentas.merge(a, Cuentas.merge(b, c)));
            assertEquals("Idempotent", a, Cuentas.merge(a, a));
        }

        // Also check full table pointwise CRDT merge over 200 seeded triples.
        for (int i = 0; i < 200; i++) {
            Map<AgenteId, Map<AgenteId, Cuentas>> ta = randomTabla(rng, 8);
            Map<AgenteId, Map<AgenteId, Cuentas>> tb = randomTabla(rng, 8);
            Map<AgenteId, Map<AgenteId, Cuentas>> tc = randomTabla(rng, 8);

            assertEquals(
                    "Table commutative",
                    TablaReputacion.mergeTablas(ta, tb),
                    TablaReputacion.mergeTablas(tb, ta));
            assertEquals(
                    "Table associative",
                    TablaReputacion.mergeTablas(TablaReputacion.mergeTablas(ta, tb), tc),
                    TablaReputacion.mergeTablas(ta, TablaReputacion.mergeTablas(tb, tc)));
            assertEquals("Table idempotent", ta, TablaReputacion.mergeTablas(ta, ta));
        }
    }

    /**
     * Test 2 (Authorship invariant): after N rounds, no agent ever wrote or modified an entry whose
     * observer is not itself, and incoming gossip never overwrites an agent's own authored slot.
     */
    @Test
    public void authorshipInvariantHoldsAfterNRounds() {
        RedConfianzaConfig cleanCfg =
                RedConfianzaConfig.defaults(2, 0.10, 0.10, 1.0, 0.3, 0.0, 0.5)
                        .withDimensiones(40, 6, 60, 5);
        MotorRedConfianza.ResultadoEjecucion res = MotorRedConfianza.ejecutar(cleanCfg, 777L);

        List<AgenteEstado> agentes = res.agentes();
        for (AgenteEstado a : agentes) {
            Map<AgenteId, Map<AgenteId, Cuentas>> snap = a.tabla().snapshot();
            for (Map.Entry<AgenteId, Map<AgenteId, Cuentas>> obsEntry : snap.entrySet()) {
                AgenteId observado = obsEntry.getKey();
                for (Map.Entry<AgenteId, Cuentas> repEntry : obsEntry.getValue().entrySet()) {
                    AgenteId observador = repEntry.getKey();
                    Cuentas copia = repEntry.getValue();
                    Cuentas autorOriginal = agentes.get(observador.id()).tabla().directa(observado);
                    assertNotNull(
                            "Entry (" + observado + "," + observador + ") in " + a.id()
                                    + " must originate from author " + observador,
                            autorOriginal);
                    assertThat(
                            "buenas <= author",
                            copia.buenas(),
                            lessThanOrEqualTo(autorOriginal.buenas()));
                    assertThat(
                            "malas <= author",
                            copia.malas(),
                            lessThanOrEqualTo(autorOriginal.malas()));
                    assertThat(
                            "ultimaRonda <= author",
                            copia.ultimaRonda(),
                            lessThanOrEqualTo(autorOriginal.ultimaRonda()));
                }
            }
        }

        // Hostile gossip echoing back an agent's own observer slot must never overwrite it.
        AgenteId yo = new AgenteId(1);
        AgenteId otro = new AgenteId(2);
        TablaReputacion tabla = new TablaReputacion(yo);
        tabla.registrarBuena(otro, 3L);
        Cuentas original = tabla.directa(otro);
        assertEquals(new Cuentas(1L, 0L, 3L), original);

        Map<AgenteId, Map<AgenteId, Cuentas>> ecoFalso =
                Map.of(otro, Map.of(yo, new Cuentas(99L, 88L, 100L)));
        tabla.fusionar(ecoFalso);
        assertEquals(
                "Own authored entry must never be modified by incoming gossip",
                original,
                tabla.directa(otro));
    }

    /**
     * Defect 1.4 + Defect 4c (Strict count conservation): across ALL parameter combinations
     * (including {@code etaOmision > 0}, {@code etaLectura > 0}, {@code f > 0}, {@code
     * pesoDesconocido}, and {@code pctFofoqueiro > 0}), every entry {@code (observado, observador)}
     * in every agent's table satisfies:
     * {@code buenas + malas <= interaccionesReales(observador, observado) +
     * difamacionesEmitidas(observador, observado)}.
     */
    @Test
    public void countConservationInvariantHoldsAcrossNoiseAndFofoqueiro() {
        // {f, etaOmision, etaLectura, firmeza, pctFofoqueiro, pesoDesconocido}
        double[][] combos = {
            {0, 0.0, 0.0, 1.0, 0.0, 0.5},
            {2, 0.1, 0.0, 0.5, 0.0, 0.5},
            {2, 0.3, 0.3, 0.0, 0.0, 0.0},
            {4, 0.3, 0.3, 1.0, 0.0, 1.0},
            {2, 0.1, 0.3, 0.5, 0.15, 0.5},
            {4, 0.3, 0.3, 1.0, 0.20, 1.0},
        };
        long seedBase = 8800L;
        for (int idx = 0; idx < combos.length; idx++) {
            double[] p = combos[idx];
            RedConfianzaConfig cfg =
                    RedConfianzaConfig.defaults(
                                    (int) p[0], p[1], p[2], p[3], 0.30, p[4], 0.50, p[5])
                            .withDimensiones(40, 6, 80, 10);
            MotorRedConfianza.ResultadoEjecucion res =
                    MotorRedConfianza.ejecutar(cfg, seedBase + idx);

            long totalInteracciones = 0L;
            for (long[] row : res.interaccionesReales()) {
                for (long v : row) {
                    totalInteracciones += v;
                }
            }
            assertThat("Simulation must have real interactions", totalInteracciones, greaterThan(0L));

            long totalDifamaciones = 0L;
            for (long[] row : res.difamacionesEmitidas()) {
                for (long v : row) {
                    totalDifamaciones += v;
                }
            }
            if (p[4] == 0.0) {
                assertEquals("No slander without FOFOQUEIROs", 0L, totalDifamaciones);
            } else {
                assertThat("FOFOQUEIROs must emit signed slander", totalDifamaciones, greaterThan(0L));
            }

            List<AgenteEstado> agentes = res.agentes();
            for (AgenteEstado a : agentes) {
                Map<AgenteId, Map<AgenteId, Cuentas>> snap = a.tabla().snapshot();
                for (Map.Entry<AgenteId, Map<AgenteId, Cuentas>> obsEntry : snap.entrySet()) {
                    AgenteId observado = obsEntry.getKey();
                    for (Map.Entry<AgenteId, Cuentas> repEntry : obsEntry.getValue().entrySet()) {
                        AgenteId observador = repEntry.getKey();
                        Cuentas c = repEntry.getValue();
                        long reales = res.interaccionesReales(observador, observado);
                        long difamaciones = res.difamacionesEmitidas(observador, observado);
                        assertThat(
                                "Strict count conservation for combo "
                                        + idx
                                        + " agent="
                                        + a.id()
                                        + " ("
                                        + observado
                                        + ","
                                        + observador
                                        + ")",
                                c.buenas() + c.malas(),
                                lessThanOrEqualTo(reales + difamaciones));

                        // Authorship invariant holds unconditionally even with pctFofoqueiro > 0.
                        Cuentas autorOriginal =
                                agentes.get(observador.id()).tabla().directa(observado);
                        assertNotNull(
                                "Every replicated entry must exist in its author's own table",
                                autorOriginal);
                        assertThat(c.buenas(), lessThanOrEqualTo(autorOriginal.buenas()));
                        assertThat(c.malas(), lessThanOrEqualTo(autorOriginal.malas()));
                        assertThat(c.ultimaRonda(), lessThanOrEqualTo(autorOriginal.ultimaRonda()));
                    }
                }
            }
        }
    }

    /**
     * Test 3 (Decay + read-time distortion on read only): replicated tabla state is identical with
     * and without decayed/distorted reading; read-time distortion is pure, deterministic, stateless,
     * and only affects indirect aggregation.
     */
    @Test
    public void decayOnlyAffectsReadNeverMutatesTabla() {
        AgenteId yo = new AgenteId(0);
        AgenteId reportero = new AgenteId(1);
        AgenteId objetivo = new AgenteId(2);
        AgenteId tercero = new AgenteId(3);

        TablaReputacion tabla = new TablaReputacion(yo);
        for (int i = 0; i < 6; i++) {
            tabla.registrarBuena(objetivo, 5L);
            tabla.registrarBuena(reportero, 5L);
        }
        tabla.fusionar(Map.of(objetivo, Map.of(reportero, new Cuentas(4L, 1L, 5L))));

        Map<AgenteId, Map<AgenteId, Cuentas>> antes = tabla.snapshot();

        double confSinDecaer = Confianza.evaluar(tabla, objetivo, 55L, 0.0, 0.5);
        double confDecaidaLeve = Confianza.evaluar(tabla, objetivo, 55L, 0.05, 0.5);
        double confDecaidaFuerte = Confianza.evaluar(tabla, objetivo, 55L, 0.25, 0.5);

        // Read-time distortion etaLectura is stateless and reproducible for identical inputs,
        // and uses independent perturbations for g and m so indirect trust genuinely changes value.
        double confDist1 = Confianza.evaluar(tabla, objetivo, 55L, 0.02, 0.5, 0.30, 0.5, 4242L);
        double confDist2 = Confianza.evaluar(tabla, objetivo, 55L, 0.02, 0.5, 0.30, 0.5, 4242L);
        double confSinDist = Confianza.evaluar(tabla, objetivo, 55L, 0.02, 0.5, 0.0, 0.5, 4242L);
        assertEquals("Stateless hash-based etaLectura must be deterministic", confDist1, confDist2, 0.0);
        assertNotEquals("etaLectura > 0 should perturb indirect aggregation", confSinDist, confDist1, 1e-12);

        // Defect 5 check: even on a perfectly balanced indirect-only report (g == m), independent
        // ug and um perturb g and m asymmetrically, shifting trust away from 0.5 without mutating tabla.
        TablaReputacion tablaBalanceada = new TablaReputacion(yo);
        tablaBalanceada.fusionar(Map.of(objetivo, Map.of(reportero, new Cuentas(5L, 5L, 5L))));
        Map<AgenteId, Map<AgenteId, Cuentas>> antesBal = tablaBalanceada.snapshot();
        double balSinDist = Confianza.evaluar(tablaBalanceada, objetivo, 5L, 0.0, 1.0, 0.0, 0.5, 4242L);
        double balConDist = Confianza.evaluar(tablaBalanceada, objetivo, 5L, 0.0, 1.0, 0.30, 0.5, 4242L);
        assertEquals("Balanced report with etaLectura=0 evaluates to 0.5", 0.5, balSinDist, 1e-12);
        assertNotEquals(
                "Independent g/m perturbations must shift balanced indirect trust away from 0.5",
                balSinDist,
                balConDist,
                1e-9);
        assertEquals(
                "Reading distorted trust must never mutate balanced tabla",
                antesBal,
                tablaBalanceada.snapshot());

        // etaLectura must NOT affect direct-only evaluation (alpha == 0).
        double dirSinDist = Confianza.evaluar(tabla, objetivo, 55L, 0.02, 0.0, 0.0, 0.5, 4242L);
        double dirConDist = Confianza.evaluar(tabla, objetivo, 55L, 0.02, 0.0, 0.30, 0.5, 4242L);
        assertEquals("etaLectura must not alter direct trust", dirSinDist, dirConDist, 0.0);

        Map<AgenteId, Map<AgenteId, Cuentas>> despues = tabla.snapshot();
        assertEquals("Reading decayed/distorted trust must never mutate tabla", antes, despues);

        // Positive reputation decays smoothly toward uniform prior 0.5 as lambda grows.
        assertThat(confSinDecaer, greaterThan(confDecaidaLeve));
        assertThat(confDecaidaLeve, greaterThan(confDecaidaFuerte));
        assertThat(confDecaidaFuerte, greaterThanOrEqualTo(0.5));

        // Non-recursion check: indirect report ABOUT reportero from tercero must NOT change
        // conf(yo -> objetivo), because conf(yo -> reportero) uses ONLY direct trust.
        double confAntesTercero = Confianza.evaluar(tabla, objetivo, 10L, 0.02, 1.0);
        tabla.fusionar(Map.of(reportero, Map.of(tercero, new Cuentas(0L, 50L, 10L))));
        double confDespuesTercero = Confianza.evaluar(tabla, objetivo, 10L, 0.02, 1.0);
        assertEquals(
                "Indirect trust must weight reporters strictly by direct trust (no recursion)",
                confAntesTercero,
                confDespuesTercero,
                1e-12);
    }

    /**
     * Defect 3: pesoDesconocido controls indirect weighting when the evaluating agent has no direct
     * observation of the reporter, and is ignored once direct history with that reporter exists.
     */
    @Test
    public void unknownReporterWeightControlsIndirectInfluenceWithoutDirectHistory() {
        AgenteId yo = new AgenteId(0);
        AgenteId reportero = new AgenteId(1);
        AgenteId objetivo = new AgenteId(2);

        TablaReputacion tabla = new TablaReputacion(yo);
        tabla.fusionar(Map.of(objetivo, Map.of(reportero, new Cuentas(10L, 0L, 5L))));

        double confPeso0 = Confianza.evaluar(tabla, objetivo, 5L, 0.0, 1.0, 0.0, 0.0, 0L);
        double confPeso05 = Confianza.evaluar(tabla, objetivo, 5L, 0.0, 1.0, 0.0, 0.5, 0L);
        double confPeso10 = Confianza.evaluar(tabla, objetivo, 5L, 0.0, 1.0, 0.0, 1.0, 0L);
        double confLegacy = Confianza.evaluar(tabla, objetivo, 5L, 0.0, 1.0);

        assertEquals("pesoDesconocido=0 ignores unknown reporter (returns uniform prior 0.5)", 0.5, confPeso0, 1e-12);
        assertEquals("pesoDesconocido=0.5 matches legacy 5-arg default", confLegacy, confPeso05, 1e-12);
        assertThat(confPeso05, greaterThan(confPeso0));
        assertThat(confPeso10, greaterThan(confPeso05));

        // Once direct history with reportero exists, pesoDesconocido is no longer used.
        tabla.registrarBuena(reportero, 5L);
        double conDirPeso0 = Confianza.evaluar(tabla, objetivo, 5L, 0.0, 1.0, 0.0, 0.0, 0L);
        double conDirPeso05 = Confianza.evaluar(tabla, objetivo, 5L, 0.0, 1.0, 0.0, 0.5, 0L);
        double conDirPeso10 = Confianza.evaluar(tabla, objetivo, 5L, 0.0, 1.0, 0.0, 1.0, 0L);
        assertEquals(conDirPeso0, conDirPeso05, 1e-12);
        assertEquals(conDirPeso05, conDirPeso10, 1e-12);
    }

    /**
     * Test 4 (Gossip hypothesis): with f=0, a newcomer with partial firmness (0.20) has
     * significantly higher median rondaCeseExplotacion than with f>=2 across the exact same seed
     * set. (With active probing, firmeza=1.0 settles all probing TANTEADOR neighbors on entry
     * round t0 before gossip runs, whereas partial firmness exposes the clear gossip advantage.)
     */
    @Test
    public void gossipHypothesisFirmNewcomerHasLowerMedianRondaCeseWithGossip() {
        int numSeeds = 30;
        RedConfianzaConfig cfgF0 =
                RedConfianzaConfig.defaults(0, 0.0, 0.0, 0.20, 0.30, 0.0, 1.0);
        RedConfianzaConfig cfgF2 =
                RedConfianzaConfig.defaults(2, 0.0, 0.0, 0.20, 0.30, 0.0, 1.0);
        RedConfianzaConfig cfgF4 =
                RedConfianzaConfig.defaults(4, 0.0, 0.0, 0.20, 0.30, 0.0, 1.0);

        int[] ceseF0 =
                java.util.stream.IntStream.range(0, numSeeds)
                        .parallel()
                        .map(s -> MotorRedConfianza.ejecutar(cfgF0, 1000L + s).rondaCeseExplotacion())
                        .toArray();
        int[] ceseF2 =
                java.util.stream.IntStream.range(0, numSeeds)
                        .parallel()
                        .map(s -> MotorRedConfianza.ejecutar(cfgF2, 1000L + s).rondaCeseExplotacion())
                        .toArray();
        int[] ceseF4 =
                java.util.stream.IntStream.range(0, numSeeds)
                        .parallel()
                        .map(s -> MotorRedConfianza.ejecutar(cfgF4, 1000L + s).rondaCeseExplotacion())
                        .toArray();

        double medF0 = mediana(ceseF0);
        double medF2 = mediana(ceseF2);
        double medF4 = mediana(ceseF4);

        assertThat(
                "Median rondaCeseExplotacion with f=0 ("
                        + medF0
                        + ") should significantly exceed f=2 ("
                        + medF2
                        + ")",
                medF0,
                greaterThan(medF2 + 3.0));
        assertThat(
                "Median rondaCeseExplotacion with f=0 ("
                        + medF0
                        + ") should significantly exceed f=4 ("
                        + medF4
                        + ")",
                medF0,
                greaterThan(medF4 + 3.0));
    }

    /**
     * Defect 2c (Options 2A + 3A): separates probing cessation ({@code rondaCeseTanteo}) from
     * exploitation cessation via withdrawal ({@code rondaCeseExplotacion}):
     * <ul>
     *   <li>With gossip ({@code f >= 2, alpha > 0, firmeza = 0}): newcomer withdraws via indirect
     *       reputation ({@code rechazosPropios > 0}, {@code rondaCeseExplotacion < T}), while
     *       {@code TANTEADOR}s keep probing ({@code rondaCeseTanteo == T}).
     *   <li>Without gossip ({@code f = 0, firmeza = 0}): newcomer never withdraws and {@code
     *       TANTEADOR}s never stop probing (both {@code rondaCeseTanteo == T} and {@code
     *       rondaCeseExplotacion == T}).
     *   <li>With firm newcomer ({@code firmeza = 1.0}): retaliation teaches {@code TANTEADOR}s
     *       ({@code firmezaEstimada >= theta}) so probing stops ({@code rondaCeseTanteo < T}).
     * </ul>
     */
    @Test
    public void activeProbingSeparatesTanteoCessationFromExploitationWithdrawal() {
        int horizon = 200;
        int numSeeds = 20;

        RedConfianzaConfig gossipSoftCfg =
                RedConfianzaConfig.defaults(2, 0.0, 0.0, 0.0, 0.30, 0.0, 1.0);
        RedConfianzaConfig noGossipSoftCfg =
                RedConfianzaConfig.defaults(0, 0.0, 0.0, 0.0, 0.30, 0.0, 1.0);
        RedConfianzaConfig firmCfg =
                RedConfianzaConfig.defaults(0, 0.0, 0.0, 1.0, 0.30, 0.0, 1.0);

        int[] ceseExpGossipSoft = new int[numSeeds];
        int[] ceseTanGossipSoft = new int[numSeeds];
        int[] rechazosGossipSoft = new int[numSeeds];

        int[] ceseExpNoGossipSoft = new int[numSeeds];
        int[] ceseTanNoGossipSoft = new int[numSeeds];

        int[] ceseTanFirm = new int[numSeeds];

        for (int s = 0; s < numSeeds; s++) {
            long seed = 3000L + s;
            MotorRedConfianza.ResultadoEjecucion rGossip =
                    MotorRedConfianza.ejecutar(gossipSoftCfg, seed);
            ceseExpGossipSoft[s] = rGossip.rondaCeseExplotacion();
            ceseTanGossipSoft[s] = rGossip.rondaCeseTanteo();
            rechazosGossipSoft[s] = rGossip.totalRechazosPropios();

            MotorRedConfianza.ResultadoEjecucion rNoGossip =
                    MotorRedConfianza.ejecutar(noGossipSoftCfg, seed);
            ceseExpNoGossipSoft[s] = rNoGossip.rondaCeseExplotacion();
            ceseTanNoGossipSoft[s] = rNoGossip.rondaCeseTanteo();

            MotorRedConfianza.ResultadoEjecucion rFirm = MotorRedConfianza.ejecutar(firmCfg, seed);
            ceseTanFirm[s] = rFirm.rondaCeseTanteo();
        }

        // 1) f >= 2, alpha > 0, firmeza = 0 -> withdrawal stops exploitation, probing never stops.
        assertThat(
                "With gossip + firmeza=0, newcomer must reject proposals via threshold",
                mediana(rechazosGossipSoft),
                greaterThan(0.0));
        assertThat(
                "With gossip + firmeza=0, exploitation must cease before horizon T",
                mediana(ceseExpGossipSoft),
                lessThan((double) horizon));
        assertEquals(
                "With gossip + firmeza=0, TANTEADOR probing must remain right-censored at T",
                (double) horizon,
                mediana(ceseTanGossipSoft),
                0.0);

        // 2) f = 0, firmeza = 0 -> neither exploitation nor probing ceases.
        assertEquals(
                "With f=0 + firmeza=0, rondaCeseTanteo must be right-censored at T",
                (double) horizon,
                mediana(ceseTanNoGossipSoft),
                0.0);
        assertEquals(
                "With f=0 + firmeza=0, rondaCeseExplotacion must be right-censored at T",
                (double) horizon,
                mediana(ceseExpNoGossipSoft),
                0.0);

        // 3) firmeza = 1.0 -> retaliation stops TANTEADOR probing well before T.
        assertThat(
                "Firm newcomer (firmeza=1.0) must cause rondaCeseTanteo < T",
                mediana(ceseTanFirm),
                lessThan((double) horizon / 2.0));
    }

    /**
     * Test 5 / Defect 4d (Signed slander + unknown-reporter weight defense):
     * <ol>
     *   <li>With {@code alpha > 0} and {@code pesoDesconocido = 1.0}, signed self-authored slander
     *       from {@code FOFOQUEIRO}s reduces aggregate trust toward {@code SANTO} nodes compared
     *       to the control run.
     *   <li>With the exact same parameters except {@code pesoDesconocido = 0.0} (ignore unknown
     *       reporters), that trust drop is significantly smaller.
     * </ol>
     */
    @Test
    public void fofoqueiroSignedSlanderReducesSantoTrustAndUnknownReporterWeightMitigatesIt() {
        int numSeeds = 15;
        RedConfianzaConfig controlPeso1 =
                RedConfianzaConfig.defaults(2, 0.0, 0.0, 1.0, 0.10, 0.0, 1.0, 1.0)
                        .withPctSanto(0.20)
                        .withDimensiones(60, 8, 120, 10);
        RedConfianzaConfig fofoPeso1 = controlPeso1.withPctFofoqueiro(0.15);

        RedConfianzaConfig controlPeso0 = controlPeso1.withPesoDesconocido(0.0);
        RedConfianzaConfig fofoPeso0 = fofoPeso1.withPesoDesconocido(0.0);

        double sumTrustControlPeso1 = 0.0;
        double sumTrustFofoPeso1 = 0.0;
        double sumTrustControlPeso0 = 0.0;
        double sumTrustFofoPeso0 = 0.0;
        int totalSantos = 0;

        for (int s = 0; s < numSeeds; s++) {
            long seed = 5000L + s;
            SplittableRandom master = new SplittableRandom(seed);
            long seedRed = master.nextLong();
            long seedPop = master.nextLong();
            long seedSim = master.nextLong();

            Red red =
                    Red.generar(
                            controlPeso1.n(), controlPeso1.k(), controlPeso1.pRewire(), seedRed);

            AgenteEstado[] popControl1 =
                    MotorRedConfianza.construirPoblacion(controlPeso1, red, seedPop);
            AgenteEstado[] popFofo1 = clonarConFofoqueiros(popControl1, fofoPeso1);
            AgenteEstado[] popControl0 =
                    MotorRedConfianza.construirPoblacion(controlPeso0, red, seedPop);
            AgenteEstado[] popFofo0 = clonarConFofoqueiros(popControl0, fofoPeso0);

            List<AgenteId> santos = new ArrayList<>();
            for (AgenteEstado a : popControl1) {
                if (a.tipo() == ParticipantType.SANTO) {
                    santos.add(a.id());
                }
            }
            assertFalse("Must have SANTO nodes in test population", santos.isEmpty());

            MotorRedConfianza.ResultadoEjecucion resControl1 =
                    MotorRedConfianza.ejecutarConEstado(
                            controlPeso1, seed, red, popControl1, seedSim);
            MotorRedConfianza.ResultadoEjecucion resFofo1 =
                    MotorRedConfianza.ejecutarConEstado(fofoPeso1, seed, red, popFofo1, seedSim);

            MotorRedConfianza.ResultadoEjecucion resControl0 =
                    MotorRedConfianza.ejecutarConEstado(
                            controlPeso0, seed, red, popControl0, seedSim);
            MotorRedConfianza.ResultadoEjecucion resFofo0 =
                    MotorRedConfianza.ejecutarConEstado(fofoPeso0, seed, red, popFofo0, seedSim);

            for (AgenteId santo : santos) {
                sumTrustControlPeso1 += resControl1.confianzaMediaHacia(santo);
                sumTrustFofoPeso1 += resFofo1.confianzaMediaHacia(santo);
                sumTrustControlPeso0 += resControl0.confianzaMediaHacia(santo);
                sumTrustFofoPeso0 += resFofo0.confianzaMediaHacia(santo);
                totalSantos++;
            }
        }

        double meanControlPeso1 = sumTrustControlPeso1 / totalSantos;
        double meanFofoPeso1 = sumTrustFofoPeso1 / totalSantos;
        double dropPeso1 = meanControlPeso1 - meanFofoPeso1;

        double meanControlPeso0 = sumTrustControlPeso0 / totalSantos;
        double meanFofoPeso0 = sumTrustFofoPeso0 / totalSantos;
        double dropPeso0 = meanControlPeso0 - meanFofoPeso0;

        assertThat(
                String.format(
                        "With pesoDesconocido=1.0, FOFOQUEIRO slander must reduce aggregate trust toward SANTOs (control=%.4f, fofo=%.4f, drop=%.4f)",
                        meanControlPeso1, meanFofoPeso1, dropPeso1),
                dropPeso1,
                greaterThan(0.03));

        assertThat(
                String.format(
                        "With pesoDesconocido=0.0, trust drop (%.4f; control=%.4f, fofo=%.4f) must be significantly smaller than with pesoDesconocido=1.0 (%.4f; control=%.4f, fofo=%.4f)",
                        dropPeso0,
                        meanControlPeso0,
                        meanFofoPeso0,
                        dropPeso1,
                        meanControlPeso1,
                        meanFofoPeso1),
                dropPeso0,
                lessThan(dropPeso1 * 0.5));
    }

    /** Test 6 (Reproducibility): same seed produces byte-for-byte identical CSV. */
    @Test
    public void sameSeedProducesByteForByteIdenticalCsv() throws Exception {
        Path tmpDir = Files.createTempDirectory("trust-repro-test");
        try {
            ExperimentoRecienLlegado.SweepSpec spec =
                    new ExperimentoRecienLlegado.SweepSpec(
                            40,
                            6,
                            0.10,
                            50,
                            10,
                            10,
                            new int[] {0, 2},
                            new double[] {0.0, 0.30},
                            new double[] {0.0, 0.30},
                            new double[] {0.0, 1.0},
                            new double[] {0.30},
                            new double[] {0.0},
                            new double[] {0.50},
                            new double[] {0.0, 0.50},
                            new long[] {42L, 43L, 44L});

            Path csv1 = tmpDir.resolve("run1.csv");
            Path csv2 = tmpDir.resolve("run2.csv");
            long rows1 = ExperimentoRecienLlegado.escribirCsv(csv1, spec.celdas(), spec.seeds());
            long rows2 = ExperimentoRecienLlegado.escribirCsv(csv2, spec.celdas(), spec.seeds());

            assertEquals(rows1, rows2);
            assertArrayEquals(
                    "CSV output must be byte-for-byte identical for identical seeds",
                    Files.readAllBytes(csv1),
                    Files.readAllBytes(csv2));

            Path csvDiff = tmpDir.resolve("run_diff.csv");
            ExperimentoRecienLlegado.escribirCsv(
                    csvDiff, spec.celdas(), new long[] {99L, 100L, 101L});
            assertFalse(
                    "Different seeds should produce different CSV bytes",
                    Arrays.equals(Files.readAllBytes(csv1), Files.readAllBytes(csvDiff)));
        } finally {
            for (Path p : Files.list(tmpDir).toList()) {
                Files.deleteIfExists(p);
            }
            Files.deleteIfExists(tmpDir);
        }
    }

    /**
     * Pekko Typed actor runner must reproduce the exact same metrics, cessation rounds, interaction
     * counters, payoffs, and CRDT tables as the synchronous engine for the same seed.
     */
    @Test
    public void pekkoTypedActorRunnerMatchesDeterministicEngineExactly() {
        RedConfianzaConfig cfg =
                RedConfianzaConfig.defaults(2, 0.15, 0.20, 0.5, 0.30, 0.05, 0.50, 0.25)
                        .withDimensiones(20, 4, 30, 5);
        long seed = 314159L;

        MotorRedConfianza.ResultadoEjecucion syncRes = MotorRedConfianza.ejecutar(cfg, seed);
        RedConfianzaActorRunner.ResultadoActor actorRes =
                RedConfianzaActorRunner.ejecutar(cfg, seed, Duration.ofSeconds(15));

        assertEquals(syncRes.rondaCeseExplotacion(), actorRes.rondaCeseExplotacion());
        assertEquals(syncRes.rondaCeseTanteo(), actorRes.rondaCeseTanteo());
        assertEquals(syncRes.metricas().size(), actorRes.metricas().size());
        for (int r = 0; r < syncRes.metricas().size(); r++) {
            MotorRedConfianza.MetricaRonda ms = syncRes.metricas().get(r);
            MotorRedConfianza.MetricaRonda ma = actorRes.metricas().get(r);
            assertEquals("ronda " + r, ms.explotadoEnRonda(), ma.explotadoEnRonda());
            assertEquals("acum " + r, ms.vecesExplotadoAcumulado(), ma.vecesExplotadoAcumulado());
            assertEquals(
                    "tanteo " + r,
                    ms.propuestasTanteoRecibidas(),
                    ma.propuestasTanteoRecibidas());
            assertEquals("rechazos " + r, ms.rechazosPropios(), ma.rechazosPropios());
            assertEquals(
                    "conf " + r, ms.confianzaMediaRecibida(), ma.confianzaMediaRecibida(), 1e-12);
            assertEquals("payoff " + r, ms.payoffAcumulado(), ma.payoffAcumulado(), 1e-12);
        }

        for (int i = 0; i < cfg.n(); i++) {
            assertArrayEquals(
                    "Interacciones row " + i,
                    syncRes.interaccionesReales()[i],
                    actorRes.interaccionesReales()[i]);
            assertArrayEquals(
                    "Difamaciones row " + i,
                    syncRes.difamacionesEmitidas()[i],
                    actorRes.difamacionesEmitidas()[i]);
            assertEquals(
                    "Payoff for agent " + i,
                    syncRes.agentes().get(i).payoffAcumulado(),
                    actorRes.estadosFinales().get(i).payoffAcumulado(),
                    1e-12);
            assertEquals(
                    "CRDT table for agent " + i,
                    syncRes.agentes().get(i).tabla().snapshot(),
                    actorRes.estadosFinales().get(i).snapshotTabla());
        }
    }

    /** Verifies TANTEADOR firmness estimation, probing target priority, and PUENTE gossip priority. */
    @Test
    public void tanteadorFirmnessLearningAndPuenteGossipPriority() {
        RedConfianzaConfig cfg = RedConfianzaConfig.defaults(2, 0.0, 0.0, 1.0, 0.3, 0.0, 0.5);
        AgenteEstado tanteador =
                new AgenteEstado(new AgenteId(1), ParticipantType.TANTEADOR, 0.8, 0.45);
        AgenteId blanco = new AgenteId(2);
        AgenteId blando = new AgenteId(3);

        // No history -> uses prior (0.25 < theta=0.50) -> defects (honra == false).
        assertEquals(cfg.priorFirmeza(), tanteador.firmezaEstimada(blanco, cfg.priorFirmeza()), 1e-12);
        assertFalse(tanteador.decideHonrarComoTrustee(blanco, cfg));

        // Probing target priority: unprobed neighbor (blanco) beats already-probed soft neighbor (blando).
        tanteador.registrarResultadoDefeccion(blando, false);
        SplittableRandom probeRng = new SplittableRandom(11L);
        assertEquals(
                "Unprobed neighbor must be prioritized over previously probed soft neighbor",
                blanco,
                tanteador.seleccionarObjetivoTanteo(new int[] {2, 3}, cfg, probeRng));

        // After 1 retaliation on blanco -> firmness = 1.0 >= theta -> cooperates and probes blando.
        tanteador.registrarResultadoDefeccion(blanco, true);
        assertEquals(1.0, tanteador.firmezaEstimada(blanco, cfg.priorFirmeza()), 1e-12);
        assertTrue(tanteador.decideHonrarComoTrustee(blanco, cfg));
        assertEquals(
                "Once blanco is firm, TANTEADOR probes remaining soft neighbor blando",
                blando,
                tanteador.seleccionarObjetivoTanteo(new int[] {2, 3}, cfg, probeRng));

        // After 2 yields on blanco -> firmness = 1/3 < 0.50 -> exploits again.
        tanteador.registrarResultadoDefeccion(blanco, false);
        tanteador.registrarResultadoDefeccion(blanco, false);
        assertEquals(1.0 / 3.0, tanteador.firmezaEstimada(blanco, cfg.priorFirmeza()), 1e-12);
        assertFalse(tanteador.decideHonrarComoTrustee(blanco, cfg));

        // PUENTE prioritizes inter-community neighbors over intra-community neighbors.
        Red red = Red.generar(40, 6, 0.2, 42L);
        int puenteNode = -1;
        for (int u = 1; u < red.n(); u++) {
            if (red.esPuente()[u]) {
                int inter = 0;
                int intra = 0;
                for (int v : red.vecinos()[u]) {
                    if (red.comunidad()[v] != red.comunidad()[u]) inter++;
                    else intra++;
                }
                if (inter >= 1 && intra >= 1) {
                    puenteNode = u;
                    break;
                }
            }
        }
        assertThat("Should find a bridge node with both inter and intra edges", puenteNode, greaterThan(0));
        RedConfianzaConfig cfgF1 = cfg.withFanoutF(1);
        SplittableRandom rng = new SplittableRandom(7L);
        for (int trial = 0; trial < 20; trial++) {
            int[] socios =
                    MotorRedConfianza.seleccionarSociosGossip(
                            puenteNode, ParticipantType.PUENTE, red, 25, cfgF1, rng);
            assertEquals(1, socios.length);
            assertThat(
                    "PUENTE with f=1 must always choose an inter-community neighbor",
                    red.comunidad()[socios[0]],
                    not(equalTo(red.comunidad()[puenteNode])));
        }
    }

    private static Cuentas randomCuentas(SplittableRandom rng) {
        return new Cuentas(rng.nextLong(0, 50), rng.nextLong(0, 50), rng.nextLong(0, 200));
    }

    private static Map<AgenteId, Map<AgenteId, Cuentas>> randomTabla(
            SplittableRandom rng, int maxAgents) {
        TreeMap<AgenteId, Map<AgenteId, Cuentas>> t = new TreeMap<>();
        int entries = rng.nextInt(1, 10);
        for (int i = 0; i < entries; i++) {
            AgenteId obs = new AgenteId(rng.nextInt(maxAgents));
            AgenteId rep = new AgenteId(rng.nextInt(maxAgents));
            TreeMap<AgenteId, Cuentas> inner =
                    (TreeMap<AgenteId, Cuentas>) t.computeIfAbsent(obs, k -> new TreeMap<>());
            inner.put(rep, Cuentas.merge(inner.get(rep), randomCuentas(rng)));
        }
        return t;
    }

    private static double mediana(int[] values) {
        int[] copy = values.clone();
        Arrays.sort(copy);
        int n = copy.length;
        return (n % 2 == 1) ? copy[n / 2] : 0.5 * (copy[n / 2 - 1] + copy[n / 2]);
    }

    private static AgenteEstado[] clonarConFofoqueiros(
            AgenteEstado[] base, RedConfianzaConfig fofoCfg) {
        AgenteEstado[] out = new AgenteEstado[base.length];
        int targetFofos = (int) Math.round(fofoCfg.pctFofoqueiro() * (base.length - 1));
        int converted = 0;
        for (int i = 0; i < base.length; i++) {
            AgenteEstado a = base[i];
            ParticipantType tipo = a.tipo();
            if (i != 0
                    && converted < targetFofos
                    && (tipo == ParticipantType.JUSTICIERO || tipo == ParticipantType.PUENTE)) {
                tipo = ParticipantType.FOFOQUEIRO;
                converted++;
            }
            out[i] = new AgenteEstado(a.id(), tipo, a.firmeza(), a.umbralPropio());
        }
        return out;
    }
}

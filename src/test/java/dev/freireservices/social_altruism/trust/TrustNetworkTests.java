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
     * observer is not itself, and even under noise + FOFOQUEIRO no agent's own authored entry is
     * overwritten by incoming gossip.
     */
    @Test
    public void authorshipInvariantHoldsAfterNRounds() {
        // Part A: honest noiseless gossip — every (x, o) in any agent a's table must be
        // component-wise dominated by o's own authored entry (x, o).
        RedConfianzaConfig cleanCfg =
                RedConfianzaConfig.defaults(2, 0.0, 1.0, 0.3, 0.0, 0.5)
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

        // Part B: even when hostile noise/gossip echoes back an agent's own observer slot,
        // TablaReputacion refuses to overwrite its own authored entry.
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
     * Test 3 (Decay on read only): replicated tabla state is identical with and without decayed
     * reading; decay only alters conf, never tabla. Also checks non-recursive indirect weighting.
     */
    @Test
    public void decayOnlyAffectsReadNeverMutatesTabla() {
        AgenteId yo = new AgenteId(0);
        AgenteId reportero = new AgenteId(1);
        AgenteId objetivo = new AgenteId(2);
        AgenteId tercero = new AgenteId(3);

        TablaReputacion tabla = new TablaReputacion(yo);
        // Direct history with objetivo and reportero at round 5
        for (int i = 0; i < 6; i++) {
            tabla.registrarBuena(objetivo, 5L);
            tabla.registrarBuena(reportero, 5L);
        }
        // Indirect report from reportero about objetivo at round 5
        tabla.fusionar(Map.of(objetivo, Map.of(reportero, new Cuentas(4L, 1L, 5L))));

        Map<AgenteId, Map<AgenteId, Cuentas>> antes = tabla.snapshot();

        double confSinDecaer = Confianza.evaluar(tabla, objetivo, 55L, 0.0, 0.5);
        double confDecaidaLeve = Confianza.evaluar(tabla, objetivo, 55L, 0.05, 0.5);
        double confDecaidaFuerte = Confianza.evaluar(tabla, objetivo, 55L, 0.25, 0.5);

        Map<AgenteId, Map<AgenteId, Cuentas>> despues = tabla.snapshot();
        assertEquals("Reading decayed trust must never mutate tabla", antes, despues);

        // Positive reputation decays smoothly toward uniform prior 0.5 as lambda grows.
        assertThat(confSinDecaer, greaterThan(confDecaidaLeve));
        assertThat(confDecaidaLeve, greaterThan(confDecaidaFuerte));
        assertThat(confDecaidaFuerte, greaterThanOrEqualTo(0.5));

        // Non-recursion check: adding a terrible indirect report ABOUT reportero from tercero must
        // NOT change conf(yo -> objetivo), because conf(yo -> reportero) uses ONLY direct trust.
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
     * Test 4 (Gossip hypothesis): with f=0, a firm newcomer (firmeza=1.0) has significantly higher
     * median rondaCese than with f>=2 across the exact same seed set.
     */
    @Test
    public void gossipHypothesisFirmNewcomerHasLowerMedianRondaCeseWithGossip() {
        int numSeeds = 30;
        RedConfianzaConfig cfgF0 =
                RedConfianzaConfig.defaults(0, 0.0, 1.0, 0.30, 0.0, 1.0);
        RedConfianzaConfig cfgF2 =
                RedConfianzaConfig.defaults(2, 0.0, 1.0, 0.30, 0.0, 1.0);
        RedConfianzaConfig cfgF4 =
                RedConfianzaConfig.defaults(4, 0.0, 1.0, 0.30, 0.0, 1.0);

        int[] ceseF0 =
                java.util.stream.IntStream.range(0, numSeeds)
                        .parallel()
                        .map(s -> MotorRedConfianza.ejecutar(cfgF0, 1000L + s).rondaCese())
                        .toArray();
        int[] ceseF2 =
                java.util.stream.IntStream.range(0, numSeeds)
                        .parallel()
                        .map(s -> MotorRedConfianza.ejecutar(cfgF2, 1000L + s).rondaCese())
                        .toArray();
        int[] ceseF4 =
                java.util.stream.IntStream.range(0, numSeeds)
                        .parallel()
                        .map(s -> MotorRedConfianza.ejecutar(cfgF4, 1000L + s).rondaCese())
                        .toArray();

        double medF0 = mediana(ceseF0);
        double medF2 = mediana(ceseF2);
        double medF4 = mediana(ceseF4);

        assertThat(
                "Median rondaCese with f=0 (" + medF0 + ") should significantly exceed f=2 ("
                        + medF2 + ")",
                medF0,
                greaterThan(medF2 + 3.0));
        assertThat(
                "Median rondaCese with f=0 (" + medF0 + ") should significantly exceed f=4 ("
                        + medF4 + ")",
                medF0,
                greaterThan(medF4 + 3.0));
    }

    /**
     * Test 5 (Fofoqueiro): presence of a FOFOQUEIRO reduces aggregate trust toward cooperative
     * SANTO nodes compared to the control run, while never corrupting its own direct observation.
     */
    @Test
    public void fofoqueiroReducesAggregateTrustTowardSantoWithoutCorruptingOwnObservation() {
        int numSeeds = 15;
        RedConfianzaConfig controlCfg =
                RedConfianzaConfig.defaults(2, 0.0, 1.0, 0.10, 0.0, 1.0)
                        .withPctSanto(0.20)
                        .withDimensiones(60, 8, 120, 10);
        RedConfianzaConfig fofoCfg = controlCfg.withPctFofoqueiro(0.15);

        double sumTrustControl = 0.0;
        double sumTrustFofo = 0.0;

        for (int s = 0; s < numSeeds; s++) {
            long seed = 5000L + s;
            SplittableRandom master = new SplittableRandom(seed);
            long seedRed = master.nextLong();
            long seedPop = master.nextLong();
            long seedSim = master.nextLong();

            Red red = Red.generar(controlCfg.n(), controlCfg.k(), controlCfg.pRewire(), seedRed);

            // Build identical population except converting selected JUSTICIERO/PUENTE nodes to
            // FOFOQUEIRO in treatment so the SANTO node set is identical across control & treatment.
            AgenteEstado[] popControl =
                    MotorRedConfianza.construirPoblacion(controlCfg, red, seedPop);
            AgenteEstado[] popFofo = clonarConFofoqueiros(popControl, red, fofoCfg, seedPop);

            List<AgenteId> santos = new ArrayList<>();
            for (AgenteEstado a : popControl) {
                if (a.tipo() == ParticipantType.SANTO) {
                    santos.add(a.id());
                }
            }
            assertFalse("Must have SANTO nodes in test population", santos.isEmpty());

            // Pin each FOFOQUEIRO to smear a SANTO target (or let natural selection choose).
            int idx = 0;
            for (AgenteEstado a : popFofo) {
                if (a.tipo() == ParticipantType.FOFOQUEIRO) {
                    a.fijarObjetivoFofoqueiro(santos.get(idx % santos.size()));
                    idx++;
                }
            }

            MotorRedConfianza.ResultadoEjecucion resControl =
                    MotorRedConfianza.ejecutarConEstado(controlCfg, seed, red, popControl, seedSim);
            MotorRedConfianza.ResultadoEjecucion resFofo =
                    MotorRedConfianza.ejecutarConEstado(fofoCfg, seed, red, popFofo, seedSim);

            for (AgenteId santo : santos) {
                sumTrustControl += resControl.confianzaMediaHacia(santo);
                sumTrustFofo += resFofo.confianzaMediaHacia(santo);
            }

            // Verify every FOFOQUEIRO's own direct observations of SANTOs remain uncorrupted
            // (a SANTO never defects, so malas in FOFOQUEIRO's own direct record must be 0).
            for (AgenteEstado a : resFofo.agentes()) {
                if (a.tipo() == ParticipantType.FOFOQUEIRO) {
                    for (AgenteId santo : santos) {
                        Cuentas directa = a.tabla().directa(santo);
                        if (directa != null) {
                            assertEquals(
                                    "FOFOQUEIRO must never corrupt its own direct observation",
                                    0L,
                                    directa.malas());
                        }
                    }
                }
            }
        }

        assertThat(
                "Aggregate trust toward SANTOs must be lower with FOFOQUEIRO present ("
                        + sumTrustFofo
                        + " vs control "
                        + sumTrustControl
                        + ")",
                sumTrustFofo,
                lessThan(sumTrustControl - 0.5));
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
                            new double[] {0.0, 0.10},
                            new double[] {0.0, 1.0},
                            new double[] {0.3},
                            new double[] {0.0, 0.15},
                            new double[] {0.5},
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

            // Different seed set must diverge.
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
     * Pekko Typed actor runner must reproduce the exact same metrics, rondaCese, payoffs, and CRDT
     * tables as the synchronous engine for the same seed.
     */
    @Test
    public void pekkoTypedActorRunnerMatchesDeterministicEngineExactly() {
        RedConfianzaConfig cfg =
                RedConfianzaConfig.defaults(2, 0.05, 0.5, 0.30, 0.05, 0.5)
                        .withDimensiones(20, 4, 30, 5);
        long seed = 314159L;

        MotorRedConfianza.ResultadoEjecucion syncRes = MotorRedConfianza.ejecutar(cfg, seed);
        RedConfianzaActorRunner.ResultadoActor actorRes =
                RedConfianzaActorRunner.ejecutar(cfg, seed, Duration.ofSeconds(15));

        assertEquals(syncRes.rondaCese(), actorRes.rondaCese());
        assertEquals(syncRes.metricas().size(), actorRes.metricas().size());
        for (int r = 0; r < syncRes.metricas().size(); r++) {
            MotorRedConfianza.MetricaRonda ms = syncRes.metricas().get(r);
            MotorRedConfianza.MetricaRonda ma = actorRes.metricas().get(r);
            assertEquals("ronda " + r, ms.explotadoEnRonda(), ma.explotadoEnRonda());
            assertEquals("acum " + r, ms.vecesExplotadoAcumulado(), ma.vecesExplotadoAcumulado());
            assertEquals("conf " + r, ms.confianzaMediaRecibida(), ma.confianzaMediaRecibida(), 1e-12);
            assertEquals("payoff " + r, ms.payoffAcumulado(), ma.payoffAcumulado(), 1e-12);
        }

        for (int i = 0; i < cfg.n(); i++) {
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

    /** Verifies TANTEADOR firmness estimation and PUENTE inter-community gossip priority. */
    @Test
    public void tanteadorFirmnessLearningAndPuenteGossipPriority() {
        RedConfianzaConfig cfg = RedConfianzaConfig.defaults(2, 0.0, 1.0, 0.3, 0.0, 0.5);
        AgenteEstado tanteador =
                new AgenteEstado(new AgenteId(1), ParticipantType.TANTEADOR, 0.8, 0.45);
        AgenteId blanco = new AgenteId(2);

        // No history -> uses prior (0.25 < theta=0.50) -> defects (honra == false).
        assertEquals(cfg.priorFirmeza(), tanteador.firmezaEstimada(blanco, cfg.priorFirmeza()), 1e-12);
        assertFalse(tanteador.decideHonrarComoTrustee(blanco, cfg));

        // After 1 retaliation -> firmness = 1.0 >= theta -> cooperates.
        tanteador.registrarResultadoDefeccion(blanco, true);
        assertEquals(1.0, tanteador.firmezaEstimada(blanco, cfg.priorFirmeza()), 1e-12);
        assertTrue(tanteador.decideHonrarComoTrustee(blanco, cfg));

        // After 2 yields -> firmness = 1/3 < 0.50 -> exploits again.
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
            AgenteEstado[] base, Red red, RedConfianzaConfig fofoCfg, long seed) {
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

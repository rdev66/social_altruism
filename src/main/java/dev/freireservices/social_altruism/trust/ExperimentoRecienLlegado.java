package dev.freireservices.social_altruism.trust;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code RecienLlegado} experiment runner and configurable Cartesian sweep exporting heatmap-ready
 * CSV ({@code results/trust_<timestamp>.csv}) and run metadata JSON ({@code
 * results/trust_<timestamp>.json}).
 */
public final class ExperimentoRecienLlegado {

    public static final int DEFAULT_SEEDS_PER_CELL = 30;
    public static final int[] DEFAULT_F = {0, 1, 2, 4};
    public static final double[] DEFAULT_ETA_OMISION = {0.0, 0.10, 0.30};
    public static final double[] DEFAULT_ETA_LECTURA = {0.0, 0.10, 0.30};
    public static final double[] DEFAULT_FIRMEZA = {0.0, 0.50, 1.00};
    public static final double[] DEFAULT_PCT_TANTEADOR = {0.10, 0.30, 0.50};
    public static final double[] DEFAULT_PCT_FOFOQUEIRO = {0.0, 0.05, 0.15};
    public static final double[] DEFAULT_ALPHA = {0.0, 0.50, 1.00};
    public static final double[] DEFAULT_PESO_DESCONOCIDO = {0.0, 0.50, 1.00};

    private static final DateTimeFormatter TS_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC);

    public static final String CSV_HEADER =
            "f,eta_omision,eta_lectura,firmeza,pct_tanteador,pct_fofoqueiro,alpha,peso_desconocido,"
                    + "seed,ronda,explotado_ronda,veces_explotado_acum,"
                    + "propuestas_tanteo_recibidas,rechazos_propios,"
                    + "confianza_media_recibida,payoff_acumulado,"
                    + "ronda_cese_explotacion,ronda_cese_tanteo";

    private ExperimentoRecienLlegado() {}

    /** Grid definition for the Cartesian parameter sweep. */
    public record SweepSpec(
            int n,
            int k,
            double pRewire,
            int rondas,
            int t0,
            int ventanaCeseW,
            int[] fs,
            double[] etaOmisiones,
            double[] etaLecturas,
            double[] firmezas,
            double[] pctTanteadores,
            double[] pctFofoqueiros,
            double[] alphas,
            double[] pesosDesconocido,
            long[] seeds) {

        public static SweepSpec fullGrid() {
            return new SweepSpec(
                    RedConfianzaConfig.DEFAULT_N,
                    RedConfianzaConfig.DEFAULT_K,
                    RedConfianzaConfig.DEFAULT_P_REWIRE,
                    RedConfianzaConfig.DEFAULT_RONDAS,
                    RedConfianzaConfig.DEFAULT_T0,
                    RedConfianzaConfig.DEFAULT_VENTANA_W,
                    DEFAULT_F,
                    DEFAULT_ETA_OMISION,
                    DEFAULT_ETA_LECTURA,
                    DEFAULT_FIRMEZA,
                    DEFAULT_PCT_TANTEADOR,
                    DEFAULT_PCT_FOFOQUEIRO,
                    DEFAULT_ALPHA,
                    DEFAULT_PESO_DESCONOCIDO,
                    secuenciaSemillas(DEFAULT_SEEDS_PER_CELL));
        }

        /** Small preset for fast smoke/sample runs (n=100, 200 rounds, 5 seeds). */
        public static SweepSpec sampleGrid(int n, int rondas, int numSeeds) {
            return new SweepSpec(
                    n,
                    RedConfianzaConfig.DEFAULT_K,
                    RedConfianzaConfig.DEFAULT_P_REWIRE,
                    rondas,
                    Math.min(RedConfianzaConfig.DEFAULT_T0, Math.max(0, rondas / 10)),
                    RedConfianzaConfig.DEFAULT_VENTANA_W,
                    new int[] {0, 2},
                    new double[] {0.0, 0.30},
                    new double[] {0.0, 0.30},
                    new double[] {0.0, 1.0},
                    new double[] {0.30},
                    new double[] {0.0},
                    new double[] {0.50},
                    new double[] {0.0, 0.50},
                    secuenciaSemillas(numSeeds));
        }

        public List<RedConfianzaConfig> celdas() {
            List<RedConfianzaConfig> list = new ArrayList<>();
            for (int f : fs) {
                for (double etaOm : etaOmisiones) {
                    for (double etaLec : etaLecturas) {
                        for (double firm : firmezas) {
                            for (double tant : pctTanteadores) {
                                for (double fofo : pctFofoqueiros) {
                                    for (double alpha : alphas) {
                                        for (double pesoDesc : pesosDesconocido) {
                                            RedConfianzaConfig base =
                                                    RedConfianzaConfig.defaults(
                                                            f,
                                                            etaOm,
                                                            etaLec,
                                                            firm,
                                                            tant,
                                                            fofo,
                                                            alpha,
                                                            pesoDesc);
                                            list.add(
                                                    new RedConfianzaConfig(
                                                            n,
                                                            k,
                                                            pRewire,
                                                            rondas,
                                                            t0,
                                                            ventanaCeseW,
                                                            base.rondasBloqueoR(),
                                                            f,
                                                            etaOm,
                                                            etaLec,
                                                            base.lambda(),
                                                            alpha,
                                                            pesoDesc,
                                                            firm,
                                                            base.firmezaFondo(),
                                                            base.umbralPropio(),
                                                            base.theta(),
                                                            base.priorFirmeza(),
                                                            tant,
                                                            fofo,
                                                            base.pctPicaro(),
                                                            base.pctSanto(),
                                                            base.tamanoFragmento(),
                                                            base.stake(),
                                                            base.honestMultiplier(),
                                                            base.picaroMultiplier()));
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return list;
        }
    }

    public record ArtefactosSweep(Path csvPath, Path jsonPath, int totalCeldas, long totalFilas) {}

    public static long[] secuenciaSemillas(int count) {
        long[] seeds = new long[count];
        for (int i = 0; i < count; i++) {
            seeds[i] = i;
        }
        return seeds;
    }

    /**
     * Runs the sweep in parallel across cells/seeds and writes rows in strict deterministic order
     * so identical inputs always produce byte-for-byte identical CSV output.
     */
    public static ArtefactosSweep ejecutarYExportar(SweepSpec spec, Path outDir, String timestamp)
            throws IOException {
        Files.createDirectories(outDir);
        Path csvPath = outDir.resolve("trust_" + timestamp + ".csv");
        Path jsonPath = outDir.resolve("trust_" + timestamp + ".json");

        List<RedConfianzaConfig> celdas = spec.celdas();
        long totalFilas = escribirCsv(csvPath, celdas, spec.seeds());
        escribirJson(
                jsonPath,
                spec,
                celdas.size(),
                totalFilas,
                csvPath.getFileName().toString(),
                timestamp);
        return new ArtefactosSweep(csvPath, jsonPath, celdas.size(), totalFilas);
    }

    /** Writes only the deterministic CSV for the given cells and seeds; returns row count. */
    public static long escribirCsv(
            Path csvPath, List<RedConfianzaConfig> celdas, long[] seeds) throws IOException {
        record Tarea(int celdaIdx, int seedIdx, RedConfianzaConfig config, long seed) {}
        List<Tarea> tareas = new ArrayList<>(celdas.size() * seeds.length);
        for (int ci = 0; ci < celdas.size(); ci++) {
            RedConfianzaConfig c = celdas.get(ci);
            for (int si = 0; si < seeds.length; si++) {
                tareas.add(new Tarea(ci, si, c, seeds[si]));
            }
        }

        // Execute deterministically per (cell, seed) task; parallel stream preserves encounter order
        // when collected via toList().
        List<MotorRedConfianza.ResultadoEjecucion> resultados =
                tareas.parallelStream()
                        .map(t -> MotorRedConfianza.ejecutar(t.config(), t.seed()))
                        .toList();

        long filas = 0L;
        try (BufferedWriter bw = Files.newBufferedWriter(csvPath, StandardCharsets.UTF_8);
                PrintWriter pw = new PrintWriter(bw)) {
            pw.print(CSV_HEADER);
            pw.print('\n');
            for (MotorRedConfianza.ResultadoEjecucion res : resultados) {
                RedConfianzaConfig c = res.config();
                String prefijo =
                        String.format(
                                Locale.ROOT,
                                "%d,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%d,",
                                c.fanoutF(),
                                c.etaOmision(),
                                c.etaLectura(),
                                c.firmezaRecienLlegado(),
                                c.pctTanteador(),
                                c.pctFofoqueiro(),
                                c.alpha(),
                                c.pesoDesconocido(),
                                res.seed());
                int rondaCeseExp = res.rondaCeseExplotacion();
                int rondaCeseTan = res.rondaCeseTanteo();
                for (MotorRedConfianza.MetricaRonda m : res.metricas()) {
                    pw.print(prefijo);
                    pw.printf(
                            Locale.ROOT,
                            "%d,%d,%d,%d,%d,%.6f,%.4f,%d,%d\n",
                            m.ronda(),
                            m.explotadoEnRonda(),
                            m.vecesExplotadoAcumulado(),
                            m.propuestasTanteoRecibidas(),
                            m.rechazosPropios(),
                            m.confianzaMediaRecibida(),
                            m.payoffAcumulado(),
                            rondaCeseExp,
                            rondaCeseTan);
                    filas++;
                }
            }
        }
        return filas;
    }

    private static void escribirJson(
            Path jsonPath,
            SweepSpec spec,
            int totalCeldas,
            long totalFilas,
            String csvFileName,
            String timestamp)
            throws IOException {
        RedConfianzaConfig ref =
                RedConfianzaConfig.defaults(
                        spec.fs()[0],
                        spec.etaOmisiones()[0],
                        spec.etaLecturas()[0],
                        spec.firmezas()[0],
                        spec.pctTanteadores()[0],
                        spec.pctFofoqueiros()[0],
                        spec.alphas()[0],
                        spec.pesosDesconocido()[0]);
        String gitCommit = leerGit("rev-parse", "HEAD");
        String gitBranch = leerGit("rev-parse", "--abbrev-ref", "HEAD");

        StringBuilder sb = new StringBuilder(2048);
        sb.append("{\n");
        sb.append("  \"timestamp\": \"").append(timestamp).append("\",\n");
        sb.append("  \"generatedAtUtc\": \"").append(Instant.now()).append("\",\n");
        sb.append("  \"gitCommit\": \"").append(escaparJson(gitCommit)).append("\",\n");
        sb.append("  \"gitBranch\": \"").append(escaparJson(gitBranch)).append("\",\n");
        sb.append("  \"csvFile\": \"").append(escaparJson(csvFileName)).append("\",\n");
        sb.append("  \"totalCells\": ").append(totalCeldas).append(",\n");
        sb.append("  \"seedsPerCell\": ").append(spec.seeds().length).append(",\n");
        sb.append("  \"totalRuns\": ").append((long) totalCeldas * spec.seeds().length).append(",\n");
        sb.append("  \"totalRows\": ").append(totalFilas).append(",\n");
        sb.append("  \"model\": {\n");
        sb.append("    \"n\": ").append(spec.n()).append(",\n");
        sb.append("    \"k\": ").append(spec.k()).append(",\n");
        sb.append("    \"pRewire\": ").append(spec.pRewire()).append(",\n");
        sb.append("    \"rondas\": ").append(spec.rondas()).append(",\n");
        sb.append("    \"t0\": ").append(spec.t0()).append(",\n");
        sb.append("    \"ventanaCeseW\": ").append(spec.ventanaCeseW()).append(",\n");
        sb.append("    \"rondasBloqueoR\": ").append(ref.rondasBloqueoR()).append(",\n");
        sb.append("    \"lambda\": ").append(ref.lambda()).append(",\n");
        sb.append("    \"firmezaFondo\": ").append(ref.firmezaFondo()).append(",\n");
        sb.append("    \"umbralPropio\": ").append(ref.umbralPropio()).append(",\n");
        sb.append("    \"theta\": ").append(ref.theta()).append(",\n");
        sb.append("    \"priorFirmeza\": ").append(ref.priorFirmeza()).append(",\n");
        sb.append("    \"pctPicaro\": ").append(ref.pctPicaro()).append(",\n");
        sb.append("    \"pctSanto\": ").append(ref.pctSanto()).append(",\n");
        sb.append("    \"tamanoFragmento\": ").append(ref.tamanoFragmento()).append(",\n");
        sb.append("    \"stake\": ").append(ref.stake()).append(",\n");
        sb.append("    \"honestMultiplier\": ").append(ref.honestMultiplier()).append(",\n");
        sb.append("    \"picaroMultiplier\": ").append(ref.picaroMultiplier()).append("\n");
        sb.append("  },\n");
        sb.append("  \"metrics\": [\n");
        sb.append("    \"explotado_ronda\",\n");
        sb.append("    \"veces_explotado_acum\",\n");
        sb.append("    \"propuestas_tanteo_recibidas\",\n");
        sb.append("    \"rechazos_propios\",\n");
        sb.append("    \"confianza_media_recibida\",\n");
        sb.append("    \"payoff_acumulado\",\n");
        sb.append("    \"ronda_cese_explotacion\",\n");
        sb.append("    \"ronda_cese_tanteo\"\n");
        sb.append("  ],\n");
        sb.append("  \"grid\": {\n");
        sb.append("    \"f\": ").append(intArrayJson(spec.fs())).append(",\n");
        sb.append("    \"etaOmision\": ").append(doubleArrayJson(spec.etaOmisiones())).append(",\n");
        sb.append("    \"etaLectura\": ").append(doubleArrayJson(spec.etaLecturas())).append(",\n");
        sb.append("    \"firmeza\": ").append(doubleArrayJson(spec.firmezas())).append(",\n");
        sb.append("    \"pctTanteador\": ").append(doubleArrayJson(spec.pctTanteadores())).append(",\n");
        sb.append("    \"pctFofoqueiro\": ").append(doubleArrayJson(spec.pctFofoqueiros())).append(",\n");
        sb.append("    \"alpha\": ").append(doubleArrayJson(spec.alphas())).append(",\n");
        sb.append("    \"pesoDesconocido\": ").append(doubleArrayJson(spec.pesosDesconocido())).append("\n");
        sb.append("  },\n");
        sb.append("  \"seeds\": ").append(longArrayJson(spec.seeds())).append("\n");
        sb.append("}\n");

        Files.writeString(jsonPath, sb.toString(), StandardCharsets.UTF_8);
    }

    private static String intArrayJson(int[] xs) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < xs.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(xs[i]);
        }
        return sb.append(']').toString();
    }

    private static String longArrayJson(long[] xs) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < xs.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(xs[i]);
        }
        return sb.append(']').toString();
    }

    private static String doubleArrayJson(double[] xs) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < xs.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(String.format(Locale.ROOT, "%.2f", xs[i]));
        }
        return sb.append(']').toString();
    }

    private static String escaparJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String leerGit(String... args) {
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add("git");
            cmd.addAll(List.of(args));
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader br =
                    new BufferedReader(
                            new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line = br.readLine();
                int code = p.waitFor();
                return (code == 0 && line != null && !line.isBlank()) ? line.trim() : "unknown";
            }
        } catch (Exception e) {
            return "unknown";
        }
    }

    /**
     * CLI entrypoint.
     *
     * <p>Usage:
     * <ul>
     *   <li>No args: full Cartesian grid (8,748 cells × 30 seeds) → {@code
     *       results/trust_<timestamp>.csv} + {@code .json}
     *   <li>{@code --sample} (optional {@code --n=100 --rondas=200 --seeds=5 --out=results}):
     *       smaller grid exercising all axes for quick inspection.
     *   <li>{@code --single} (optional {@code --f=2 --eta-omision=0.1 --eta-lectura=0.1
     *       --firmeza=1.0 --tanteador=0.3 --fofoqueiro=0.05 --alpha=0.5
     *       --peso-desconocido=0.5 --n=100 --rondas=200 --seeds=5}): single cell run.
     * </ul>
     */
    public static void main(String[] args) throws Exception {
        boolean sample = false;
        boolean single = false;
        int n = RedConfianzaConfig.DEFAULT_N;
        int rondas = RedConfianzaConfig.DEFAULT_RONDAS;
        int seeds = DEFAULT_SEEDS_PER_CELL;
        int singleF = 2;
        double singleEtaOmision = 0.10;
        double singleEtaLectura = 0.10;
        double singleFirmeza = 1.0;
        double singleTanteador = 0.30;
        double singleFofoqueiro = 0.05;
        double singleAlpha = 0.50;
        double singlePesoDesconocido = RedConfianzaConfig.DEFAULT_PESO_DESCONOCIDO;
        Path outDir = Path.of("results");

        for (String arg : args) {
            if ("--sample".equals(arg)) {
                sample = true;
                if (seeds == DEFAULT_SEEDS_PER_CELL) {
                    seeds = 5;
                }
            } else if ("--single".equals(arg)) {
                single = true;
                if (seeds == DEFAULT_SEEDS_PER_CELL) {
                    seeds = 5;
                }
            } else if (arg.startsWith("--n=")) {
                n = Integer.parseInt(arg.substring(4));
            } else if (arg.startsWith("--rondas=")) {
                rondas = Integer.parseInt(arg.substring(9));
            } else if (arg.startsWith("--seeds=")) {
                seeds = Integer.parseInt(arg.substring(8));
            } else if (arg.startsWith("--f=")) {
                singleF = Integer.parseInt(arg.substring(4));
            } else if (arg.startsWith("--eta-omision=")) {
                singleEtaOmision = Double.parseDouble(arg.substring(14));
            } else if (arg.startsWith("--eta-lectura=")) {
                singleEtaLectura = Double.parseDouble(arg.substring(14));
            } else if (arg.startsWith("--firmeza=")) {
                singleFirmeza = Double.parseDouble(arg.substring(10));
            } else if (arg.startsWith("--tanteador=")) {
                singleTanteador = Double.parseDouble(arg.substring(12));
            } else if (arg.startsWith("--fofoqueiro=")) {
                singleFofoqueiro = Double.parseDouble(arg.substring(13));
            } else if (arg.startsWith("--alpha=")) {
                singleAlpha = Double.parseDouble(arg.substring(8));
            } else if (arg.startsWith("--peso-desconocido=")) {
                singlePesoDesconocido = Double.parseDouble(arg.substring(19));
            } else if (arg.startsWith("--out=")) {
                outDir = Path.of(arg.substring(6));
            }
        }

        SweepSpec spec;
        if (single) {
            spec =
                    new SweepSpec(
                            n,
                            RedConfianzaConfig.DEFAULT_K,
                            RedConfianzaConfig.DEFAULT_P_REWIRE,
                            rondas,
                            Math.min(RedConfianzaConfig.DEFAULT_T0, Math.max(0, rondas / 10)),
                            RedConfianzaConfig.DEFAULT_VENTANA_W,
                            new int[] {singleF},
                            new double[] {singleEtaOmision},
                            new double[] {singleEtaLectura},
                            new double[] {singleFirmeza},
                            new double[] {singleTanteador},
                            new double[] {singleFofoqueiro},
                            new double[] {singleAlpha},
                            new double[] {singlePesoDesconocido},
                            secuenciaSemillas(seeds));
        } else if (sample) {
            spec = SweepSpec.sampleGrid(n, rondas, seeds);
        } else {
            spec =
                    new SweepSpec(
                            n,
                            RedConfianzaConfig.DEFAULT_K,
                            RedConfianzaConfig.DEFAULT_P_REWIRE,
                            rondas,
                            RedConfianzaConfig.DEFAULT_T0,
                            RedConfianzaConfig.DEFAULT_VENTANA_W,
                            DEFAULT_F,
                            DEFAULT_ETA_OMISION,
                            DEFAULT_ETA_LECTURA,
                            DEFAULT_FIRMEZA,
                            DEFAULT_PCT_TANTEADOR,
                            DEFAULT_PCT_FOFOQUEIRO,
                            DEFAULT_ALPHA,
                            DEFAULT_PESO_DESCONOCIDO,
                            secuenciaSemillas(seeds));
        }

        long t0Ms = System.nanoTime();
        String ts = TS_FMT.format(Instant.now());
        ArtefactosSweep out = ejecutarYExportar(spec, outDir, ts);
        long elapsedMs = (System.nanoTime() - t0Ms) / 1_000_000L;

        System.out.printf(
                Locale.ROOT,
                "ExperimentoRecienLlegado: cells=%d seeds=%d rows=%d elapsed=%d ms%n",
                out.totalCeldas(),
                spec.seeds().length,
                out.totalFilas(),
                elapsedMs);
        System.out.println("CSV:  " + out.csvPath().toAbsolutePath());
        System.out.println("JSON: " + out.jsonPath().toAbsolutePath());
    }
}

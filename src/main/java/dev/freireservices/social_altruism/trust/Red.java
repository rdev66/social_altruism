package dev.freireservices.social_altruism.trust;

import java.util.Arrays;
import java.util.BitSet;
import java.util.SplittableRandom;

/**
 * Undirected Watts–Strogatz small-world graph with deterministic community labels and bridge flags.
 *
 * <p>A node {@code u} has {@code esPuente[u] == true} iff it has edges to at least 2 distinct
 * communities.
 */
public record Red(int n, int[][] vecinos, int[] comunidad, boolean[] esPuente) {

    public Red {
        if (n <= 0) {
            throw new IllegalArgumentException("n must be > 0: " + n);
        }
        if (vecinos == null || vecinos.length != n) {
            throw new IllegalArgumentException("vecinos length must equal n");
        }
        if (comunidad == null || comunidad.length != n) {
            throw new IllegalArgumentException("comunidad length must equal n");
        }
        if (esPuente == null || esPuente.length != n) {
            throw new IllegalArgumentException("esPuente length must equal n");
        }
    }

    /**
     * Generates a reproducible Watts–Strogatz graph of {@code n} nodes, initial ring degree {@code
     * k} (even, {@code 0 <= k < n}), rewiring probability {@code p} in {@code [0, 1]}, and explicit
     * {@code seed}.
     */
    public static Red generar(int n, int k, double p, long seed) {
        if (n <= 0) {
            throw new IllegalArgumentException("n must be > 0: " + n);
        }
        if (k < 0 || k >= n || (k % 2 != 0)) {
            throw new IllegalArgumentException("k must be even and in [0, n-1]: k=" + k + ", n=" + n);
        }
        if (p < 0.0 || p > 1.0 || Double.isNaN(p)) {
            throw new IllegalArgumentException("p must be in [0, 1]: " + p);
        }

        SplittableRandom rng = new SplittableRandom(seed);
        BitSet[] adj = new BitSet[n];
        for (int i = 0; i < n; i++) {
            adj[i] = new BitSet(n);
        }

        int halfK = k / 2;
        for (int u = 0; u < n; u++) {
            for (int j = 1; j <= halfK; j++) {
                int v = (u + j) % n;
                adj[u].set(v);
                adj[v].set(u);
            }
        }

        if (p > 0.0 && halfK > 0) {
            for (int j = 1; j <= halfK; j++) {
                for (int u = 0; u < n; u++) {
                    int v = (u + j) % n;
                    if (!adj[u].get(v)) {
                        continue;
                    }
                    if (rng.nextDouble() >= p) {
                        continue;
                    }
                    // Cannot rewire if u is already connected to every other node.
                    if (adj[u].cardinality() >= n - 1) {
                        continue;
                    }
                    int w = pickNonNeighbor(u, n, adj[u], rng);
                    if (w < 0) {
                        continue;
                    }
                    adj[u].clear(v);
                    adj[v].clear(u);
                    adj[u].set(w);
                    adj[w].set(u);
                }
            }
        }

        int[][] vecinos = new int[n][];
        for (int u = 0; u < n; u++) {
            int deg = adj[u].cardinality();
            int[] nbrs = new int[deg];
            int idx = 0;
            for (int v = adj[u].nextSetBit(0); v >= 0; v = adj[u].nextSetBit(v + 1)) {
                nbrs[idx++] = v;
            }
            vecinos[u] = nbrs;
        }

        int[] comunidad = asignarComunidades(n, rng);
        boolean[] esPuente = calcularPuentes(n, vecinos, comunidad);
        return new Red(n, vecinos, comunidad, esPuente);
    }

    private static int pickNonNeighbor(int u, int n, BitSet neighbors, SplittableRandom rng) {
        int available = (n - 1) - neighbors.cardinality();
        if (available <= 0) {
            return -1;
        }
        int targetIdx = rng.nextInt(available);
        int seen = 0;
        for (int candidate = 0; candidate < n; candidate++) {
            if (candidate == u || neighbors.get(candidate)) {
                continue;
            }
            if (seen == targetIdx) {
                return candidate;
            }
            seen++;
        }
        return -1;
    }

    private static int[] asignarComunidades(int n, SplittableRandom rng) {
        int[] comunidad = new int[n];
        if (n == 1) {
            return comunidad;
        }
        int numComunidades = Math.max(2, Math.min(n / 2, (int) Math.round(Math.sqrt(n))));
        int offset = rng.nextInt(n);
        for (int u = 0; u < n; u++) {
            int pos = (u + offset) % n;
            comunidad[u] = (int) (((long) pos * numComunidades) / n);
        }
        return comunidad;
    }

    private static boolean[] calcularPuentes(int n, int[][] vecinos, int[] comunidad) {
        boolean[] esPuente = new boolean[n];
        for (int u = 0; u < n; u++) {
            int[] nbrs = vecinos[u];
            if (nbrs.length < 2) {
                esPuente[u] = false;
                continue;
            }
            int firstComm = comunidad[nbrs[0]];
            boolean bridge = false;
            for (int i = 1; i < nbrs.length; i++) {
                if (comunidad[nbrs[i]] != firstComm) {
                    bridge = true;
                    break;
                }
            }
            esPuente[u] = bridge;
        }
        return esPuente;
    }

    /** Deep-value equality helper for tests (since Java records use reference equality for arrays). */
    public boolean igualA(Red otra) {
        if (otra == null || this.n != otra.n) {
            return false;
        }
        return Arrays.deepEquals(this.vecinos, otra.vecinos)
                && Arrays.equals(this.comunidad, otra.comunidad)
                && Arrays.equals(this.esPuente, otra.esPuente);
    }
}

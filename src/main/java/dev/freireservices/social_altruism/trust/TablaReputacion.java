package dev.freireservices.social_altruism.trust;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.random.RandomGenerator;

/**
 * Per-agent G-Counter CRDT reputation table: {@code observado -> (observador -> Cuentas)}.
 *
 * <p>Enforces the authorship invariant: direct observation writes only mutate the {@code
 * propietario} observer slot, and incoming gossip merges never overwrite {@code propietario}'s own
 * authored entries.
 */
public final class TablaReputacion {

    private final AgenteId propietario;
    private final Map<AgenteId, Map<AgenteId, Cuentas>> tabla;
    private final List<AgenteId> observadosOrdenados;
    private long[] maxRondas;
    private final Map<AgenteId, Integer> indiceObservado;

    public TablaReputacion(AgenteId propietario) {
        this.propietario = Objects.requireNonNull(propietario, "propietario");
        this.tabla = new HashMap<>();
        this.observadosOrdenados = new ArrayList<>();
        this.maxRondas = new long[16];
        this.indiceObservado = new HashMap<>();
    }

    public AgenteId propietario() {
        return propietario;
    }

    /** Records a direct good observation authored strictly by {@link #propietario()}. */
    public void registrarBuena(AgenteId observado, long ronda) {
        Objects.requireNonNull(observado, "observado");
        if (observado.equals(propietario)) {
            throw new IllegalArgumentException("Agent cannot directly observe itself: " + observado);
        }
        Map<AgenteId, Cuentas> porObservador = obtenerOCrear(observado);
        Cuentas actual = porObservador.getOrDefault(propietario, Cuentas.CERO);
        Cuentas nueva = actual.registrarBuena(ronda);
        porObservador.put(propietario, nueva);
        actualizarMaxRonda(observado, nueva.ultimaRonda());
    }

    /** Records a direct bad observation authored strictly by {@link #propietario()}. */
    public void registrarMala(AgenteId observado, long ronda) {
        Objects.requireNonNull(observado, "observado");
        if (observado.equals(propietario)) {
            throw new IllegalArgumentException("Agent cannot directly observe itself: " + observado);
        }
        Map<AgenteId, Cuentas> porObservador = obtenerOCrear(observado);
        Cuentas actual = porObservador.getOrDefault(propietario, Cuentas.CERO);
        Cuentas nueva = actual.registrarMala(ronda);
        porObservador.put(propietario, nueva);
        actualizarMaxRonda(observado, nueva.ultimaRonda());
    }

    /**
     * Merges an incoming gossip fragment point-wise with {@link Cuentas#merge(Cuentas, Cuentas)}.
     *
     * <p>Entries whose observer equals {@link #propietario()} are ignored so external noise or
     * slander can never overwrite this agent's own authoritative observations.
     */
    public void fusionar(Map<AgenteId, Map<AgenteId, Cuentas>> entrante) {
        if (entrante == null || entrante.isEmpty()) {
            return;
        }
        for (Map.Entry<AgenteId, Map<AgenteId, Cuentas>> obsEntry : entrante.entrySet()) {
            AgenteId observado = obsEntry.getKey();
            Map<AgenteId, Cuentas> reportes = obsEntry.getValue();
            if (observado == null || reportes == null || reportes.isEmpty()) {
                continue;
            }
            Map<AgenteId, Cuentas> localObs = null;
            long maxRonda = -1L;
            for (Map.Entry<AgenteId, Cuentas> rep : reportes.entrySet()) {
                AgenteId observador = rep.getKey();
                Cuentas recibidas = rep.getValue();
                if (observador == null || recibidas == null || observador.equals(propietario)) {
                    continue;
                }
                if (localObs == null) {
                    localObs = obtenerOCrear(observado);
                    maxRonda = maxRondas[indiceObservado.get(observado)];
                }
                Cuentas previo = localObs.get(observador);
                Cuentas merged = Cuentas.merge(previo, recibidas);
                if (!merged.equals(previo)) {
                    localObs.put(observador, merged);
                    if (merged.ultimaRonda() > maxRonda) {
                        maxRonda = merged.ultimaRonda();
                    }
                }
            }
            if (localObs != null) {
                maxRondas[indiceObservado.get(observado)] = maxRonda;
            }
        }
    }

    private Map<AgenteId, Cuentas> obtenerOCrear(AgenteId observado) {
        Map<AgenteId, Cuentas> existing = tabla.get(observado);
        if (existing != null) {
            return existing;
        }
        Map<AgenteId, Cuentas> created = new HashMap<>(8);
        tabla.put(observado, created);
        int pos = Collections.binarySearch(observadosOrdenados, observado);
        int insertAt = pos >= 0 ? pos : -(pos + 1);
        int oldSize = observadosOrdenados.size();
        observadosOrdenados.add(insertAt, observado);
        if (oldSize + 1 > maxRondas.length) {
            maxRondas = Arrays.copyOf(maxRondas, maxRondas.length * 2);
        }
        if (insertAt < oldSize) {
            System.arraycopy(maxRondas, insertAt, maxRondas, insertAt + 1, oldSize - insertAt);
        }
        maxRondas[insertAt] = 0L;
        for (int i = insertAt; i <= oldSize; i++) {
            indiceObservado.put(observadosOrdenados.get(i), i);
        }
        return created;
    }

    private void actualizarMaxRonda(AgenteId observado, long ronda) {
        int idx = indiceObservado.get(observado);
        if (ronda > maxRondas[idx]) {
            maxRondas[idx] = ronda;
        }
    }

    /** Direct count authored by {@link #propietario()} about {@code observado}, or null if none. */
    public Cuentas directa(AgenteId observado) {
        Map<AgenteId, Cuentas> porObservador = tabla.get(observado);
        return porObservador == null ? null : porObservador.get(propietario);
    }

    /** Unmodifiable view of all observer reports for {@code observado}. */
    public Map<AgenteId, Cuentas> reportesSobre(AgenteId observado) {
        Map<AgenteId, Cuentas> porObservador = tabla.get(observado);
        if (porObservador == null) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(porObservador);
    }

    /** Returns an unmodifiable deep snapshot of {@code observado -> (observador -> Cuentas)}. */
    public Map<AgenteId, Map<AgenteId, Cuentas>> snapshot() {
        TreeMap<AgenteId, Map<AgenteId, Cuentas>> copy = new TreeMap<>();
        for (AgenteId obs : observadosOrdenados) {
            copy.put(obs, Collections.unmodifiableMap(new TreeMap<>(tabla.get(obs))));
        }
        return Collections.unmodifiableMap(copy);
    }

    /** Read-only canonically-sorted list of observed agents currently known in this table. */
    public List<AgenteId> observadosConocidos() {
        return Collections.unmodifiableList(observadosOrdenados);
    }

    public int cantidadObservados() {
        return tabla.size();
    }

    /**
     * Builds an immutable outgoing gossip fragment without mutating this table.
     *
     * @param tamanoFragmento max number of observed agents to include ({@code <= 0} sends all)
     * @param eta per-report transmission noise probability ({@code ±1} clamped {@code >= 0})
     * @param objetivoFofoqueiro optional target whose {@code buenas <-> malas} are swapped in
     *     transit (never in local state)
     * @param rng seeded RNG
     */
    public Map<AgenteId, Map<AgenteId, Cuentas>> prepararFragmento(
            int tamanoFragmento,
            double eta,
            AgenteId objetivoFofoqueiro,
            RandomGenerator rng) {
        if (tabla.isEmpty()) {
            return Collections.emptyMap();
        }
        List<AgenteId> seleccionados =
                seleccionarObservados(tamanoFragmento, objetivoFofoqueiro, rng);
        Map<AgenteId, Map<AgenteId, Cuentas>> fragmento =
                new HashMap<>(seleccionados.size() * 2);
        for (AgenteId obs : seleccionados) {
            Map<AgenteId, Cuentas> orig = tabla.get(obs);
            if (orig == null || orig.isEmpty()) {
                continue;
            }
            boolean swapFofoca = objetivoFofoqueiro != null && objetivoFofoqueiro.equals(obs);
            if (!swapFofoca && eta == 0.0) {
                fragmento.put(obs, new HashMap<>(orig));
            } else if (eta == 0.0) {
                Map<AgenteId, Cuentas> out = new HashMap<>(orig.size() * 2);
                for (Map.Entry<AgenteId, Cuentas> e : orig.entrySet()) {
                    Cuentas c = e.getValue();
                    out.put(e.getKey(), new Cuentas(c.malas(), c.buenas(), c.ultimaRonda()));
                }
                fragmento.put(obs, out);
            } else {
                // Canonical key order so noise RNG draws are 100% deterministic across runs.
                AgenteId[] keys = orig.keySet().toArray(new AgenteId[0]);
                Arrays.sort(keys);
                Map<AgenteId, Cuentas> out = new HashMap<>(keys.length * 2);
                for (AgenteId k : keys) {
                    Cuentas c = orig.get(k);
                    if (swapFofoca) {
                        c = new Cuentas(c.malas(), c.buenas(), c.ultimaRonda());
                    }
                    if (rng.nextDouble() < eta) {
                        c = aplicarRuido(c, rng);
                    }
                    out.put(k, c);
                }
                fragmento.put(obs, out);
            }
        }
        return fragmento;
    }

    private List<AgenteId> seleccionarObservados(
            int tamanoFragmento, AgenteId obligatorio, RandomGenerator rng) {
        int total = observadosOrdenados.size();
        if (tamanoFragmento <= 0 || total <= tamanoFragmento) {
            return observadosOrdenados;
        }

        List<AgenteId> elegidos = new ArrayList<>(tamanoFragmento);
        boolean[] usado = new boolean[total];

        if (obligatorio != null) {
            Integer pos = indiceObservado.get(obligatorio);
            if (pos != null) {
                usado[pos] = true;
                elegidos.add(obligatorio);
            }
        }

        int restantesCupo = tamanoFragmento - elegidos.size();
        int cupoRecientes = Math.max(1, restantesCupo / 2);

        for (int pick = 0; pick < cupoRecientes; pick++) {
            int bestIdx = -1;
            long bestRonda = -1L;
            for (int i = 0; i < total; i++) {
                if (!usado[i] && maxRondas[i] > bestRonda) {
                    bestRonda = maxRondas[i];
                    bestIdx = i;
                }
            }
            if (bestIdx < 0) {
                break;
            }
            usado[bestIdx] = true;
            elegidos.add(observadosOrdenados.get(bestIdx));
        }

        int cupoAleatorios = tamanoFragmento - elegidos.size();
        if (cupoAleatorios > 0) {
            int[] resto = new int[total - elegidos.size()];
            int rCount = 0;
            for (int i = 0; i < total; i++) {
                if (!usado[i]) {
                    resto[rCount++] = i;
                }
            }
            int k = Math.min(cupoAleatorios, rCount);
            for (int i = 0; i < k; i++) {
                int j = i + rng.nextInt(rCount - i);
                int tmp = resto[i];
                resto[i] = resto[j];
                resto[j] = tmp;
                elegidos.add(observadosOrdenados.get(resto[i]));
            }
        }

        Collections.sort(elegidos);
        return elegidos;
    }

    static Cuentas aplicarRuido(Cuentas c, RandomGenerator rng) {
        boolean perturbarBuenas = rng.nextBoolean();
        long delta = rng.nextBoolean() ? 1L : -1L;
        if (perturbarBuenas) {
            return new Cuentas(Math.max(0L, c.buenas() + delta), c.malas(), c.ultimaRonda());
        } else {
            return new Cuentas(c.buenas(), Math.max(0L, c.malas() + delta), c.ultimaRonda());
        }
    }

    /** Pure CRDT point-wise join of two reputation tables (commutative, associative, idempotent). */
    public static Map<AgenteId, Map<AgenteId, Cuentas>> mergeTablas(
            Map<AgenteId, Map<AgenteId, Cuentas>> a,
            Map<AgenteId, Map<AgenteId, Cuentas>> b) {
        TreeMap<AgenteId, TreeMap<AgenteId, Cuentas>> merged = new TreeMap<>();
        mergeInto(merged, a);
        mergeInto(merged, b);
        TreeMap<AgenteId, Map<AgenteId, Cuentas>> out = new TreeMap<>();
        for (Map.Entry<AgenteId, TreeMap<AgenteId, Cuentas>> e : merged.entrySet()) {
            out.put(e.getKey(), Collections.unmodifiableMap(e.getValue()));
        }
        return Collections.unmodifiableMap(out);
    }

    private static void mergeInto(
            TreeMap<AgenteId, TreeMap<AgenteId, Cuentas>> target,
            Map<AgenteId, Map<AgenteId, Cuentas>> src) {
        if (src == null) {
            return;
        }
        for (Map.Entry<AgenteId, Map<AgenteId, Cuentas>> obsEntry : src.entrySet()) {
            AgenteId obs = obsEntry.getKey();
            Map<AgenteId, Cuentas> reps = obsEntry.getValue();
            if (obs == null || reps == null) {
                continue;
            }
            TreeMap<AgenteId, Cuentas> dest = target.computeIfAbsent(obs, k -> new TreeMap<>());
            for (Map.Entry<AgenteId, Cuentas> r : reps.entrySet()) {
                if (r.getKey() != null && r.getValue() != null) {
                    dest.put(r.getKey(), Cuentas.merge(dest.get(r.getKey()), r.getValue()));
                }
            }
        }
    }
}

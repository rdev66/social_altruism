package dev.freireservices.social_altruism.trust;

import dev.freireservices.social_altruism.chat.participant.ParticipantType;
import dev.freireservices.social_altruism.trust.RedConfianzaProtocol.*;
import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.ActorSystem;
import org.apache.pekko.actor.typed.Behavior;
import org.apache.pekko.actor.typed.javadsl.AskPattern;
import org.apache.pekko.actor.typed.javadsl.Behaviors;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;

/**
 * Pekko Typed runner that spawns one {@link AgenteRedActor} per node in {@link Red} and executes
 * rounds in deterministic barrier-synchronized order, matching {@link MotorRedConfianza} exactly.
 */
public final class RedConfianzaActorRunner {

    private RedConfianzaActorRunner() {}

    public record ResultadoActor(
            RedConfianzaConfig config,
            long seed,
            Red red,
            List<EstadoCapturado> estadosFinales,
            List<MotorRedConfianza.MetricaRonda> metricas,
            int rondaCeseExplotacion,
            int rondaCeseTanteo,
            long[][] interaccionesReales,
            long[][] difamacionesEmitidas) {}

    private sealed interface GuardianMsg permits SpawnAll {}

    private record SpawnAll(
            RedConfianzaConfig config,
            long seedConfig,
            AgenteEstado[] agentes,
            ActorRef<List<ActorRef<AgenteMensaje>>> replyTo)
            implements GuardianMsg {}

    private static Behavior<GuardianMsg> createGuardian() {
        return Behaviors.setup(
                ctx ->
                        Behaviors.receive(GuardianMsg.class)
                                .onMessage(
                                        SpawnAll.class,
                                        msg -> {
                                            List<ActorRef<AgenteMensaje>> refs =
                                                    new ArrayList<>(msg.agentes().length);
                                            for (AgenteEstado estado : msg.agentes()) {
                                                refs.add(
                                                        ctx.spawn(
                                                                AgenteRedActor.create(
                                                                        estado,
                                                                        msg.config(),
                                                                        msg.seedConfig()),
                                                                "agente-" + estado.id().id()));
                                            }
                                            msg.replyTo().tell(refs);
                                            return Behaviors.same();
                                        })
                                .build());
    }

    public static ResultadoActor ejecutar(
            RedConfianzaConfig config, long seed, Duration timeout) {
        SplittableRandom master = new SplittableRandom(seed);
        long seedRed = master.nextLong();
        long seedPoblacion = master.nextLong();
        long seedSim = master.nextLong();

        Red red = Red.generar(config.n(), config.k(), config.pRewire(), seedRed);
        AgenteEstado[] estados = MotorRedConfianza.construirPoblacion(config, red, seedPoblacion);

        ActorSystem<GuardianMsg> system =
                ActorSystem.create(
                        createGuardian(), "trust-network-" + seed + "-" + System.nanoTime());
        try {
            List<ActorRef<AgenteMensaje>> actores =
                    askSync(
                            system,
                            replyTo -> new SpawnAll(config, seed, estados, replyTo),
                            system,
                            timeout);

            SplittableRandom rng = new SplittableRandom(seedSim);
            int n = config.n();
            List<MotorRedConfianza.MetricaRonda> metricas = new ArrayList<>(config.rondas());
            long[][] interaccionesReales = new long[n][n];
            long[][] difamacionesEmitidas = new long[n][n];
            int explotacionesAcum = 0;

            for (int r = 0; r < config.rondas(); r++) {
                int explotadoRonda = 0;
                int propuestasTanteoRonda = 0;
                int rechazosPropiosRonda = 0;
                final int rondaActual = r;

                // Phase 1a: pairwise trust game via actor messages.
                for (int u = 0; u < n; u++) {
                    if (!MotorRedConfianza.esActivo(u, r, config.t0())) {
                        continue;
                    }
                    int[] activos =
                            MotorRedConfianza.vecinosActivos(red.vecinos()[u], r, config.t0());
                    if (activos.length == 0) {
                        continue;
                    }
                    int v = activos[rng.nextInt(activos.length)];
                    final AgenteId idU = estados[u].id();
                    final AgenteId idV = estados[v].id();

                    DecisionTrustor decTrustor =
                            askSync(
                                    actores.get(u),
                                    replyTo -> new DecidirTrustor(idV, rondaActual, replyTo),
                                    system,
                                    timeout);
                    if (!decTrustor.coopera()) {
                        if (!decTrustor.bloqueado()
                                && u == MotorRedConfianza.RECIEN_LLEGADO_ID.id()) {
                            rechazosPropiosRonda++;
                        }
                        continue;
                    }

                    if (resolverTratoActor(
                                    u,
                                    v,
                                    rondaActual,
                                    estados,
                                    actores,
                                    config,
                                    rng,
                                    interaccionesReales,
                                    system,
                                    timeout)
                            && u == MotorRedConfianza.RECIEN_LLEGADO_ID.id()) {
                        explotadoRonda++;
                    }
                }

                // Phase 1b: active probing by TANTEADOR via actor messages.
                for (int t = 0; t < n; t++) {
                    if (!MotorRedConfianza.esActivo(t, r, config.t0())
                            || estados[t].tipo() != ParticipantType.TANTEADOR) {
                        continue;
                    }
                    int[] activos =
                            MotorRedConfianza.vecinosActivos(red.vecinos()[t], r, config.t0());
                    ObjetivoTanteo sel =
                            askSync(
                                    actores.get(t),
                                    replyTo -> new SeleccionarObjetivoTanteo(activos, rng, replyTo),
                                    system,
                                    timeout);
                    if (sel.objetivo() == null) {
                        continue;
                    }
                    int u = sel.objetivo().id();
                    if (u == MotorRedConfianza.RECIEN_LLEGADO_ID.id()) {
                        propuestasTanteoRonda++;
                    }
                    final AgenteId idT = estados[t].id();
                    DecisionTrustor decTrustor =
                            askSync(
                                    actores.get(u),
                                    replyTo -> new DecidirTrustor(idT, rondaActual, replyTo),
                                    system,
                                    timeout);
                    if (!decTrustor.coopera()) {
                        if (!decTrustor.bloqueado()
                                && u == MotorRedConfianza.RECIEN_LLEGADO_ID.id()) {
                            rechazosPropiosRonda++;
                        }
                        continue;
                    }

                    if (resolverTratoActor(
                                    u,
                                    t,
                                    rondaActual,
                                    estados,
                                    actores,
                                    config,
                                    rng,
                                    interaccionesReales,
                                    system,
                                    timeout)
                            && u == MotorRedConfianza.RECIEN_LLEGADO_ID.id()) {
                        explotadoRonda++;
                    }
                }

                // Phase 1c: signed slander by FOFOQUEIRO via actor messages.
                for (int u = 0; u < n; u++) {
                    if (!MotorRedConfianza.esActivo(u, r, config.t0())
                            || estados[u].tipo() != ParticipantType.FOFOQUEIRO) {
                        continue;
                    }
                    int[] activos =
                            MotorRedConfianza.vecinosActivos(red.vecinos()[u], r, config.t0());
                    if (activos.length == 0) {
                        continue;
                    }
                    int objetivo = activos[rng.nextInt(activos.length)];
                    final AgenteId idObjetivo = estados[objetivo].id();
                    askAck(
                            actores.get(u),
                            replyTo -> new EmitirDifamacion(idObjetivo, rondaActual, replyTo),
                            system,
                            timeout);
                    difamacionesEmitidas[u][objetivo]++;
                }

                // Phase 2: push-pull gossip via actor messages.
                if (config.fanoutF() > 0) {
                    for (int u = 0; u < n; u++) {
                        if (!MotorRedConfianza.esActivo(u, r, config.t0())) {
                            continue;
                        }
                        int[] socios =
                                MotorRedConfianza.seleccionarSociosGossip(
                                        u, estados[u].tipo(), red, r, config, rng);
                        for (int v : socios) {
                            FragmentoGossip fragU =
                                    askSync(
                                            actores.get(u),
                                            replyTo -> new PrepararFragmentoGossip(rng, replyTo),
                                            system,
                                            timeout);
                            FragmentoGossip fragV =
                                    askSync(
                                            actores.get(v),
                                            replyTo -> new PrepararFragmentoGossip(rng, replyTo),
                                            system,
                                            timeout);
                            askAck(
                                    actores.get(v),
                                    replyTo ->
                                            new FusionarFragmentoGossip(
                                                    fragU.fragmento(), replyTo),
                                    system,
                                    timeout);
                            askAck(
                                    actores.get(u),
                                    replyTo ->
                                            new FusionarFragmentoGossip(
                                                    fragV.fragmento(), replyTo),
                                    system,
                                    timeout);
                        }
                    }
                }

                // Phase 3: round metrics for newcomer.
                explotacionesAcum += explotadoRonda;
                double sumaConf = 0.0;
                int count = 0;
                for (int u = 0; u < n; u++) {
                    if (u == MotorRedConfianza.RECIEN_LLEGADO_ID.id()
                            || !MotorRedConfianza.esActivo(u, r, config.t0())) {
                        continue;
                    }
                    ConfianzaEvaluada ce =
                            askSync(
                                    actores.get(u),
                                    replyTo ->
                                            new EvaluarConfianza(
                                                    MotorRedConfianza.RECIEN_LLEGADO_ID,
                                                    rondaActual,
                                                    replyTo),
                                    system,
                                    timeout);
                    sumaConf += ce.confianza();
                    count++;
                }
                double confMedia = count == 0 ? 0.5 : sumaConf / count;
                EstadoCapturado estadoNewcomer =
                        askSync(
                                actores.get(MotorRedConfianza.RECIEN_LLEGADO_ID.id()),
                                ConsultarEstado::new,
                                system,
                                timeout);
                metricas.add(
                        new MotorRedConfianza.MetricaRonda(
                                r,
                                explotadoRonda,
                                explotacionesAcum,
                                propuestasTanteoRonda,
                                rechazosPropiosRonda,
                                confMedia,
                                estadoNewcomer.payoffAcumulado()));
            }

            List<EstadoCapturado> finales = new ArrayList<>(n);
            for (int u = 0; u < n; u++) {
                finales.add(askSync(actores.get(u), ConsultarEstado::new, system, timeout));
            }
            int rondaCeseExplotacion =
                    MotorRedConfianza.calcularRondaCeseExplotacion(
                            metricas, config.t0(), config.ventanaCeseW(), config.rondas());
            int rondaCeseTanteo =
                    MotorRedConfianza.calcularRondaCeseTanteo(
                            metricas, config.t0(), config.ventanaCeseW(), config.rondas());
            return new ResultadoActor(
                    config,
                    seed,
                    red,
                    Collections.unmodifiableList(finales),
                    Collections.unmodifiableList(metricas),
                    rondaCeseExplotacion,
                    rondaCeseTanteo,
                    interaccionesReales,
                    difamacionesEmitidas);
        } finally {
            system.terminate();
        }
    }

    private static boolean resolverTratoActor(
            int u,
            int v,
            int rondaActual,
            AgenteEstado[] estados,
            List<ActorRef<AgenteMensaje>> actores,
            RedConfianzaConfig config,
            SplittableRandom rng,
            long[][] interaccionesReales,
            ActorSystem<?> system,
            Duration timeout) {
        interaccionesReales[u][v]++;
        final AgenteId idU = estados[u].id();
        final AgenteId idV = estados[v].id();
        DecisionTrustee decTrustee =
                askSync(
                        actores.get(v),
                        replyTo -> new DecidirTrustee(idU, replyTo),
                        system,
                        timeout);
        if (decTrustee.honra()) {
            askAck(
                    actores.get(u),
                    replyTo ->
                            new AplicarResultadoTrustor(
                                    idV,
                                    true,
                                    false,
                                    rondaActual,
                                    config.gananciaCooperacionTrustor(),
                                    replyTo),
                    system,
                    timeout);
            askAck(
                    actores.get(v),
                    replyTo ->
                            new AplicarResultadoTrustee(
                                    idU,
                                    false,
                                    false,
                                    config.gananciaCooperacionTrustee(),
                                    replyTo),
                    system,
                    timeout);
            return false;
        }
        double firm = estados[u].firmeza();
        boolean retaliate = firm >= 1.0 || (firm > 0.0 && rng.nextDouble() < firm);
        askAck(
                actores.get(u),
                replyTo ->
                        new AplicarResultadoTrustor(
                                idV,
                                false,
                                retaliate,
                                rondaActual,
                                config.perdidaExplotacionTrustor(),
                                replyTo),
                system,
                timeout);
        askAck(
                actores.get(v),
                replyTo ->
                        new AplicarResultadoTrustee(
                                idU,
                                true,
                                retaliate,
                                config.gananciaExplotacionTrustee(),
                                replyTo),
                system,
                timeout);
        return true;
    }

    private static <Req> void askAck(
            ActorRef<Req> target,
            org.apache.pekko.japi.function.Function<ActorRef<Ack>, Req> messageFactory,
            ActorSystem<?> system,
            Duration timeout) {
        askSync(target, messageFactory, system, timeout);
    }

    private static <Req, Res> Res askSync(
            ActorRef<Req> target,
            org.apache.pekko.japi.function.Function<ActorRef<Res>, Req> messageFactory,
            ActorSystem<?> system,
            Duration timeout) {
        try {
            return AskPattern.<Req, Res>ask(target, messageFactory, timeout, system.scheduler())
                    .toCompletableFuture()
                    .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            throw new RuntimeException("Pekko actor interaction failed", e);
        }
    }
}

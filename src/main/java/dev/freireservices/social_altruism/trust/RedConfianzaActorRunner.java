package dev.freireservices.social_altruism.trust;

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
            int rondaCese) {}

    private sealed interface GuardianMsg permits SpawnAll {}

    private record SpawnAll(
            RedConfianzaConfig config,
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
                                                                        estado, msg.config()),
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
                ActorSystem.create(createGuardian(), "trust-network-" + seed + "-" + System.nanoTime());
        try {
            List<ActorRef<AgenteMensaje>> actores =
                    askSync(
                            system,
                            replyTo -> new SpawnAll(config, estados, replyTo),
                            system,
                            timeout);

            SplittableRandom rng = new SplittableRandom(seedSim);
            int n = config.n();
            List<MotorRedConfianza.MetricaRonda> metricas = new ArrayList<>(config.rondas());
            int explotacionesAcum = 0;

            for (int r = 0; r < config.rondas(); r++) {
                int explotadoRonda = 0;

                // Phase 1: pairwise trust game via actor messages.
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
                    final int rondaActual = r;
                    final AgenteId idU = estados[u].id();
                    final AgenteId idV = estados[v].id();

                    DecisionTrustor decTrustor =
                            askSync(
                                    actores.get(u),
                                    replyTo -> new DecidirTrustor(idV, rondaActual, replyTo),
                                    system,
                                    timeout);
                    if (!decTrustor.coopera()) {
                        continue;
                    }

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
                    } else {
                        if (u == MotorRedConfianza.RECIEN_LLEGADO_ID.id()) {
                            explotadoRonda++;
                        }
                        double firm = estados[u].firmeza();
                        boolean retaliate =
                                firm >= 1.0 || (firm > 0.0 && rng.nextDouble() < firm);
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
                    }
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
                final int rondaActual = r;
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
                                confMedia,
                                estadoNewcomer.payoffAcumulado()));
            }

            List<EstadoCapturado> finales = new ArrayList<>(n);
            for (int u = 0; u < n; u++) {
                finales.add(askSync(actores.get(u), ConsultarEstado::new, system, timeout));
            }
            int rondaCese =
                    MotorRedConfianza.calcularRondaCese(
                            metricas, config.t0(), config.ventanaCeseW(), config.rondas());
            return new ResultadoActor(
                    config,
                    seed,
                    red,
                    Collections.unmodifiableList(finales),
                    Collections.unmodifiableList(metricas),
                    rondaCese);
        } finally {
            system.terminate();
        }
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

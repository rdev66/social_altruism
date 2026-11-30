package dev.freireservices.social_altruism.trust;

import dev.freireservices.social_altruism.chat.participant.ParticipantType;
import dev.freireservices.social_altruism.trust.RedConfianzaProtocol.*;
import org.apache.pekko.actor.typed.Behavior;
import org.apache.pekko.actor.typed.javadsl.Behaviors;

import java.util.Map;

/**
 * Pekko Typed actor encapsulating one network agent's {@link AgenteEstado} and CRDT {@link
 * TablaReputacion}.
 */
public final class AgenteRedActor {

    private AgenteRedActor() {}

    public static Behavior<AgenteMensaje> create(
            AgenteEstado estado, RedConfianzaConfig config, long seedConfig) {
        return Behaviors.receive(AgenteMensaje.class)
                .onMessage(
                        DecidirTrustor.class,
                        msg -> {
                            boolean bloqueado = estado.estaBloqueado(msg.socio(), msg.ronda());
                            boolean coopera =
                                    !bloqueado
                                            && estado.decideCooperarComoTrustor(
                                                    msg.socio(), msg.ronda(), config, seedConfig);
                            msg.replyTo().tell(new DecisionTrustor(coopera, bloqueado));
                            return Behaviors.same();
                        })
                .onMessage(
                        DecidirTrustee.class,
                        msg -> {
                            boolean honra =
                                    estado.decideHonrarComoTrustee(msg.trustor(), config);
                            msg.replyTo().tell(new DecisionTrustee(honra));
                            return Behaviors.same();
                        })
                .onMessage(
                        SeleccionarObjetivoTanteo.class,
                        msg -> {
                            AgenteId objetivo =
                                    estado.seleccionarObjetivoTanteo(
                                            msg.vecinosActivos(), config, msg.rng());
                            msg.replyTo().tell(new ObjetivoTanteo(objetivo));
                            return Behaviors.same();
                        })
                .onMessage(
                        AplicarResultadoTrustor.class,
                        msg -> {
                            estado.sumarPayoff(msg.deltaPayoff());
                            estado.aplicarResultadoComoTrustor(
                                    msg.trustee(),
                                    msg.trusteeHonro(),
                                    msg.retaliate(),
                                    msg.ronda(),
                                    config.rondasBloqueoR());
                            msg.replyTo().tell(new Ack());
                            return Behaviors.same();
                        })
                .onMessage(
                        AplicarResultadoTrustee.class,
                        msg -> {
                            estado.sumarPayoff(msg.deltaPayoff());
                            if (msg.defeccione()
                                    && estado.tipo() == ParticipantType.TANTEADOR) {
                                estado.registrarResultadoDefeccion(
                                        msg.trustor(), msg.recibioRepresalia());
                            }
                            msg.replyTo().tell(new Ack());
                            return Behaviors.same();
                        })
                .onMessage(
                        EmitirDifamacion.class,
                        msg -> {
                            estado.tabla().registrarMala(msg.objetivo(), msg.ronda());
                            msg.replyTo().tell(new Ack());
                            return Behaviors.same();
                        })
                .onMessage(
                        PrepararFragmentoGossip.class,
                        msg -> {
                            Map<AgenteId, Map<AgenteId, Cuentas>> frag =
                                    estado.prepararFragmentoGossip(config, msg.rng());
                            msg.replyTo().tell(new FragmentoGossip(frag));
                            return Behaviors.same();
                        })
                .onMessage(
                        FusionarFragmentoGossip.class,
                        msg -> {
                            estado.tabla().fusionar(msg.fragmento());
                            msg.replyTo().tell(new Ack());
                            return Behaviors.same();
                        })
                .onMessage(
                        EvaluarConfianza.class,
                        msg -> {
                            double conf =
                                    estado.evaluarConfianza(
                                            msg.objetivo(), msg.ronda(), config, seedConfig);
                            msg.replyTo().tell(new ConfianzaEvaluada(conf));
                            return Behaviors.same();
                        })
                .onMessage(
                        ConsultarEstado.class,
                        msg -> {
                            msg.replyTo()
                                    .tell(
                                            new EstadoCapturado(
                                                    estado.id(),
                                                    estado.payoffAcumulado(),
                                                    estado.tabla().snapshot()));
                            return Behaviors.same();
                        })
                .build();
    }
}

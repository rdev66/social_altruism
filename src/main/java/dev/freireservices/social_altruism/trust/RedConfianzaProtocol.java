package dev.freireservices.social_altruism.trust;

import org.apache.pekko.actor.typed.ActorRef;

import java.util.Map;

/** Pekko Typed message protocol for {@link AgenteRedActor}. */
public final class RedConfianzaProtocol {

    private RedConfianzaProtocol() {}

    public interface AgenteMensaje {}

    public record Ack() {}

    public record DecidirTrustor(AgenteId socio, long ronda, ActorRef<DecisionTrustor> replyTo)
            implements AgenteMensaje {}

    public record DecisionTrustor(boolean coopera, boolean bloqueado) {}

    public record DecidirTrustee(AgenteId trustor, ActorRef<DecisionTrustee> replyTo)
            implements AgenteMensaje {}

    public record DecisionTrustee(boolean honra) {}

    public record SeleccionarObjetivoTanteo(
            int[] vecinosActivos,
            java.util.SplittableRandom rng,
            ActorRef<ObjetivoTanteo> replyTo)
            implements AgenteMensaje {}

    public record ObjetivoTanteo(AgenteId objetivo) {}

    public record AplicarResultadoTrustor(
            AgenteId trustee,
            boolean trusteeHonro,
            boolean retaliate,
            long ronda,
            double deltaPayoff,
            ActorRef<Ack> replyTo)
            implements AgenteMensaje {}

    public record AplicarResultadoTrustee(
            AgenteId trustor,
            boolean defeccione,
            boolean recibioRepresalia,
            double deltaPayoff,
            ActorRef<Ack> replyTo)
            implements AgenteMensaje {}

    public record EmitirDifamacion(AgenteId objetivo, long ronda, ActorRef<Ack> replyTo)
            implements AgenteMensaje {}

    public record PrepararFragmentoGossip(
            java.util.SplittableRandom rng, ActorRef<FragmentoGossip> replyTo)
            implements AgenteMensaje {}

    public record FragmentoGossip(Map<AgenteId, Map<AgenteId, Cuentas>> fragmento) {}

    public record FusionarFragmentoGossip(
            Map<AgenteId, Map<AgenteId, Cuentas>> fragmento, ActorRef<Ack> replyTo)
            implements AgenteMensaje {}

    public record EvaluarConfianza(
            AgenteId objetivo, long ronda, ActorRef<ConfianzaEvaluada> replyTo)
            implements AgenteMensaje {}

    public record ConfianzaEvaluada(double confianza) {}

    public record ConsultarEstado(ActorRef<EstadoCapturado> replyTo) implements AgenteMensaje {}

    public record EstadoCapturado(
            AgenteId id,
            double payoffAcumulado,
            Map<AgenteId, Map<AgenteId, Cuentas>> snapshotTabla) {}
}

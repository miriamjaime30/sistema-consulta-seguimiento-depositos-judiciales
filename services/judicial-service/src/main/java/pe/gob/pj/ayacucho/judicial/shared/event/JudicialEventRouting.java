package pe.gob.pj.ayacucho.judicial.shared.event;

/**
 * Constantes y mapeo explícito de routing keys para la topología de RabbitMQ.
 * Segrega el dominio de depósitos del dominio de solicitudes.
 */
public final class JudicialEventRouting {

    private JudicialEventRouting() {
    }

    // Exchange principal de eventos judiciales (Topic)
    public static final String EXCHANGE_JUDICIAL_EVENTS = "scs.judicial.events";

    // ── Topología de Depósitos ────────────────────────────────────────────────
    public static final String ROUTING_KEY_DEPOSITOS_PATTERN = "judicial.deposito.#";
    public static final String ROUTING_KEY_DEPOSITO_REGISTRADO = "judicial.deposito.registrado";
    public static final String ROUTING_KEY_DEPOSITO_VERSIONADO = "judicial.deposito.versionado";

    public static final String QUEUE_DEPOSITOS = "scs.judicial.deposito-eventos.queue";
    public static final String DLX_DEPOSITOS = "scs.judicial.deposito.dlx";
    public static final String ROUTING_KEY_DEPOSITOS_DLQ = "judicial.deposito.dlq";
    public static final String DLQ_DEPOSITOS = "scs.judicial.deposito-eventos.dlq";

    // ── Topología de Solicitudes ──────────────────────────────────────────────
    public static final String ROUTING_KEY_SOLICITUDES_PATTERN = "judicial.solicitud.#";
    public static final String ROUTING_KEY_SOLICITUD_APROBADA = "judicial.solicitud.aprobada";

    public static final String QUEUE_SOLICITUDES = "scs.judicial.solicitud-eventos.queue";
    public static final String DLX_SOLICITUDES = "scs.judicial.solicitud.dlx";
    public static final String ROUTING_KEY_SOLICITUDES_DLQ = "judicial.solicitud.dlq";
    public static final String DLQ_SOLICITUDES = "scs.judicial.solicitud-eventos.dlq";

    // ── Topología de Expedientes ──────────────────────────────────────────────
    public static final String ROUTING_KEY_EXPEDIENTES_PATTERN = "judicial.expediente.#";
    public static final String ROUTING_KEY_EXPEDIENTE_REGISTRADO = "judicial.expediente.registrado";
    public static final String ROUTING_KEY_EXPEDIENTE_ACTUALIZADO = "judicial.expediente.actualizado";

    public static final String QUEUE_EXPEDIENTES = "scs.judicial.expediente-eventos.queue";
    public static final String DLX_EXPEDIENTES = "scs.judicial.expediente.dlx";
    public static final String ROUTING_KEY_EXPEDIENTES_DLQ = "judicial.expediente.dlq";
    public static final String DLQ_EXPEDIENTES = "scs.judicial.expediente-eventos.dlq";

    /**
     * Mapeo estricto y explícito entre tipo de evento y routing key.
     * Falla de manera inmediata si se intenta publicar un evento no registrado.
     */
    public static String resolveRoutingKey(String tipoEvento) {
        if (tipoEvento == null) {
            throw new IllegalArgumentException("El tipo de evento no puede ser nulo");
        }
        return switch (tipoEvento) {
            case "DEPOSITO_REGISTRADO" -> ROUTING_KEY_DEPOSITO_REGISTRADO;
            case "DEPOSITO_VERSIONADO" -> ROUTING_KEY_DEPOSITO_VERSIONADO;
            case "SOLICITUD_APROBADA" -> ROUTING_KEY_SOLICITUD_APROBADA;
            case "EXPEDIENTE_REGISTRADO" -> ROUTING_KEY_EXPEDIENTE_REGISTRADO;
            case "EXPEDIENTE_ACTUALIZADO" -> ROUTING_KEY_EXPEDIENTE_ACTUALIZADO;
            default -> throw new IllegalArgumentException("Tipo de evento no mapeado a topología RabbitMQ: " + tipoEvento);
        };
    }
}

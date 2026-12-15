package pe.gob.pj.ayacucho.judicial.change_request.dto;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTO de respuesta para una solicitud de cambio.
 * <p>
 * TASK-77G (P1-1): incluye los datos que el validador necesita para decidir sin identificadores técnicos:
 * <ul>
 *   <li>{@code numeroExpediente} y {@code numeroDeposito}: números de negocio de las entidades vinculadas.</li>
 *   <li>{@code datosAnteriores}: instantánea capturada por el servidor al registrar MODIFICACION/ANULACION
 *       (nunca la envía el solicitante), depurada para conservar solo campos de negocio.</li>
 *   <li>{@code versionBaseVigente}: solo en la consulta de revisión de MODIFICACION; indica si la versión
 *       sobre la que se registró la solicitud sigue vigente.</li>
 *   <li>{@code beneficiarioNombre} y {@code beneficiarioDniEnmascarado}: solo en la consulta de revisión;
 *       el DNI se enmascara en el servidor.</li>
 * </ul>
 */
public record SolicitudCambioResponse(
    Long idSolicitudCambio,
    Long idDeposito,
    Long idExpediente,
    Long idRelacion,
    UUID idUsuarioRegistra,
    UUID idUsuarioValida,
    TipoCambio tipoCambio,
    String datosPropuestos,
    EstadoSolicitud estadoSolicitud,
    Instant fechaRegistro,
    Instant fechaValidacion,
    String motivoObservacion,
    UUID idUsuarioObserva,
    Instant fechaObservacion,
    UUID idUsuarioSubsana,
    Instant fechaSubsanacion,
    String respuestaSubsanacion,
    String documentoSubsanacionHashSha256,
    String motivoResolucion,
    Integer rondaRevision,
    List<UUID> validadoresObservadores,
    String numeroExpediente,
    String numeroDeposito,
    String datosAnteriores,
    Boolean versionBaseVigente,
    String beneficiarioNombre,
    String beneficiarioDniEnmascarado
) {
    private static final ObjectMapper SNAPSHOT_MAPPER = new ObjectMapper()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));

    /** Campos de negocio de la instantánea anterior que pueden mostrarse al validador. */
    private static final List<String> CAMPOS_SNAPSHOT_VISIBLES = List.of(
        "numeroDeposito", "depositante", "moneda", "monto", "estadoDeposito",
        "organoJurisdiccional", "secretario", "demandante", "demandado", "motivoDeposito"
    );

    public SolicitudCambioResponse(
            Long idSolicitudCambio, Long idDeposito, Long idExpediente,
            UUID idUsuarioRegistra, UUID idUsuarioValida, TipoCambio tipoCambio,
            String datosPropuestos, EstadoSolicitud estadoSolicitud,
            Instant fechaRegistro, Instant fechaValidacion, String motivoObservacion) {
        this(idSolicitudCambio, idDeposito, idExpediente, null,
             idUsuarioRegistra, idUsuarioValida, tipoCambio,
             datosPropuestos, estadoSolicitud, fechaRegistro, fechaValidacion, motivoObservacion,
             null, null, null, null, null, null, null, 1, List.of());
    }

    public SolicitudCambioResponse(
            Long idSolicitudCambio, Long idDeposito, Long idExpediente, Long idRelacion,
            UUID idUsuarioRegistra, UUID idUsuarioValida, TipoCambio tipoCambio,
            String datosPropuestos, EstadoSolicitud estadoSolicitud,
            Instant fechaRegistro, Instant fechaValidacion, String motivoObservacion) {
        this(idSolicitudCambio, idDeposito, idExpediente, idRelacion,
             idUsuarioRegistra, idUsuarioValida, tipoCambio,
             datosPropuestos, estadoSolicitud, fechaRegistro, fechaValidacion, motivoObservacion,
             null, null, null, null, null, null, null, 1, List.of());
    }

    /** Constructor previo a TASK-77G: sin datos de revisión. */
    public SolicitudCambioResponse(
            Long idSolicitudCambio, Long idDeposito, Long idExpediente, Long idRelacion,
            UUID idUsuarioRegistra, UUID idUsuarioValida, TipoCambio tipoCambio,
            String datosPropuestos, EstadoSolicitud estadoSolicitud,
            Instant fechaRegistro, Instant fechaValidacion, String motivoObservacion,
            UUID idUsuarioObserva, Instant fechaObservacion, UUID idUsuarioSubsana,
            Instant fechaSubsanacion, String respuestaSubsanacion, String documentoSubsanacionHashSha256,
            String motivoResolucion, Integer rondaRevision, List<UUID> validadoresObservadores) {
        this(idSolicitudCambio, idDeposito, idExpediente, idRelacion,
             idUsuarioRegistra, idUsuarioValida, tipoCambio,
             datosPropuestos, estadoSolicitud, fechaRegistro, fechaValidacion, motivoObservacion,
             idUsuarioObserva, fechaObservacion, idUsuarioSubsana, fechaSubsanacion, respuestaSubsanacion,
             documentoSubsanacionHashSha256, motivoResolucion, rondaRevision, validadoresObservadores,
             null, null, null, null, null, null);
    }

    public static SolicitudCambioResponse from(SolicitudCambio s) {
        boolean mutacionDeposito = s.getTipoCambio() == TipoCambio.MODIFICACION_DEPOSITO
                || s.getTipoCambio() == TipoCambio.ANULACION_DEPOSITO;
        return new SolicitudCambioResponse(
            s.getIdSolicitudCambio(),
            s.getDeposito() != null ? s.getDeposito().getIdDeposito() : null,
            s.getExpediente() != null ? s.getExpediente().getIdExpediente() : null,
            s.getBeneficiarioExpediente() != null ? s.getBeneficiarioExpediente().getIdRelacion() : null,
            s.getIdUsuarioRegistra(),
            s.getIdUsuarioValida(),
            s.getTipoCambio(),
            s.getDatosPropuestos(),
            s.getEstadoSolicitud(),
            s.getFechaRegistro(),
            s.getFechaValidacion(),
            s.getMotivoObservacion(),
            s.getIdUsuarioObserva(),
            s.getFechaObservacion(),
            s.getIdUsuarioSubsana(),
            s.getFechaSubsanacion(),
            s.getRespuestaSubsanacion(),
            s.getDocumentoSubsanacionHashSha256(),
            s.getMotivoResolucion(),
            s.getRondaRevision() != null ? s.getRondaRevision() : 1,
            s.obtenerObservadoresUuids(),
            s.getExpediente() != null ? s.getExpediente().getNumeroExpediente() : null,
            s.getDeposito() != null ? s.getDeposito().getNumeroDeposito() : null,
            mutacionDeposito ? depurarSnapshotAnterior(s.getDatosAnteriores()) : null,
            null,
            null,
            null
        );
    }

    /**
     * Copia de la respuesta con los datos de revisión calculados en el servidor (solo lectura).
     */
    public SolicitudCambioResponse conRevision(Boolean versionBaseVigente,
                                               String beneficiarioNombre,
                                               String beneficiarioDniEnmascarado) {
        return new SolicitudCambioResponse(
            idSolicitudCambio, idDeposito, idExpediente, idRelacion,
            idUsuarioRegistra, idUsuarioValida, tipoCambio,
            datosPropuestos, estadoSolicitud, fechaRegistro, fechaValidacion, motivoObservacion,
            idUsuarioObserva, fechaObservacion, idUsuarioSubsana, fechaSubsanacion, respuestaSubsanacion,
            documentoSubsanacionHashSha256, motivoResolucion, rondaRevision, validadoresObservadores,
            numeroExpediente, numeroDeposito, datosAnteriores,
            versionBaseVigente, beneficiarioNombre, beneficiarioDniEnmascarado);
    }

    /**
     * Conserva solo los campos de negocio de la instantánea capturada por el servidor. Omite identificadores
     * internos (idDeposito, idVersionVigente, proveidoArchivoUuid) y el hash del proveído; en su lugar indica
     * con {@code tieneProveido} si la versión tenía un proveído. Devuelve {@code null} si no hay instantánea
     * válida: nunca se reconstruye a partir del estado actual.
     */
    static String depurarSnapshotAnterior(String datosAnteriores) {
        if (datosAnteriores == null || datosAnteriores.isBlank()) {
            return null;
        }
        try {
            JsonNode root = SNAPSHOT_MAPPER.readTree(datosAnteriores);
            if (root == null || !root.isObject()) {
                return null;
            }
            ObjectNode depurado = SNAPSHOT_MAPPER.createObjectNode();
            for (String campo : CAMPOS_SNAPSHOT_VISIBLES) {
                JsonNode valor = root.get(campo);
                if (valor != null && (valor.isNull() || valor.isValueNode())) {
                    depurado.set(campo, valor);
                }
            }
            if (depurado.isEmpty()) {
                return null;
            }
            boolean tieneProveido = noNulo(root.get("proveidoArchivoUuid")) || noNulo(root.get("proveidoHashSha256"));
            depurado.put("tieneProveido", tieneProveido);
            return SNAPSHOT_MAPPER.writeValueAsString(depurado);
        } catch (Exception ex) {
            return null;
        }
    }

    private static boolean noNulo(JsonNode node) {
        return node != null && !node.isNull() && !(node.isTextual() && node.textValue().isBlank());
    }
}

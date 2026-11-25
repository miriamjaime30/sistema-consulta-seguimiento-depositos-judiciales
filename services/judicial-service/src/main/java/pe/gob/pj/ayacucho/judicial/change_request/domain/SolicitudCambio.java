package pe.gob.pj.ayacucho.judicial.change_request.domain;

import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Entidad JPA para la tabla 'solicitud_cambio'.
 * Representa el expediente de solicitud para creación, modificación o anulación de depósitos.
 * Implementa el principio de cuatro ojos (segregación entre quien registra y quien valida).
 */
@Entity
@Table(name = "solicitud_cambio")
public class SolicitudCambio {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_solicitud_cambio", updatable = false, nullable = false)
    private Long idSolicitudCambio;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_deposito")
    private DepositoJudicial deposito;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_expediente")
    private Expediente expediente;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_relacion", updatable = false)
    private BeneficiarioExpediente beneficiarioExpediente;

    @Column(name = "id_usuario_registra", nullable = false, updatable = false)
    private UUID idUsuarioRegistra;

    @Column(name = "id_usuario_valida")
    private UUID idUsuarioValida;

    @Enumerated(EnumType.STRING)
    @Column(name = "tipo_cambio", nullable = false, length = 50, updatable = false)
    private TipoCambio tipoCambio;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "datos_anteriores")
    private String datosAnteriores;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "datos_propuestos", nullable = false, updatable = false)
    private String datosPropuestos;

    @Enumerated(EnumType.STRING)
    @Column(name = "estado_solicitud", nullable = false, length = 30)
    private EstadoSolicitud estadoSolicitud;

    @Column(name = "fecha_registro", nullable = false, updatable = false)
    private Instant fechaRegistro;

    @Column(name = "fecha_validacion")
    private Instant fechaValidacion;

    @Column(name = "motivo_observacion", columnDefinition = "TEXT")
    private String motivoObservacion;

    @Column(name = "documento_sustento_uuid", updatable = false)
    private UUID documentoSustentoUuid;

    @Column(name = "documento_hash_sha256", length = 64, updatable = false)
    private String documentoHashSha256;

    @Column(name = "id_usuario_observa")
    private UUID idUsuarioObserva;

    @Column(name = "fecha_observacion")
    private Instant fechaObservacion;

    @Column(name = "id_usuario_subsana")
    private UUID idUsuarioSubsana;

    @Column(name = "fecha_subsanacion")
    private Instant fechaSubsanacion;

    @Column(name = "respuesta_subsanacion", columnDefinition = "TEXT")
    private String respuestaSubsanacion;

    @Column(name = "documento_subsanacion_hash_sha256", length = 64)
    private String documentoSubsanacionHashSha256;

    @Column(name = "motivo_resolucion", columnDefinition = "TEXT")
    private String motivoResolucion;

    @Column(name = "ronda_revision", nullable = false)
    private Integer rondaRevision = 1;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "validadores_observadores", nullable = false)
    private String validadoresObservadores = "[]";

    private static final Pattern UUID_PATTERN =
        Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    public SolicitudCambio() {
    }

    public SolicitudCambio(Long idSolicitudCambio, DepositoJudicial deposito, Expediente expediente,
                           UUID idUsuarioRegistra, UUID idUsuarioValida, TipoCambio tipoCambio,
                           String datosAnteriores, String datosPropuestos, EstadoSolicitud estadoSolicitud,
                           Instant fechaRegistro, Instant fechaValidacion, String motivoObservacion,
                           UUID documentoSustentoUuid, String documentoHashSha256) {
        this(idSolicitudCambio, deposito, expediente, null, idUsuarioRegistra, idUsuarioValida,
             tipoCambio, datosAnteriores, datosPropuestos, estadoSolicitud, fechaRegistro,
             fechaValidacion, motivoObservacion, documentoSustentoUuid, documentoHashSha256);
    }

    public SolicitudCambio(Long idSolicitudCambio, DepositoJudicial deposito, Expediente expediente,
                           BeneficiarioExpediente beneficiarioExpediente,
                           UUID idUsuarioRegistra, UUID idUsuarioValida, TipoCambio tipoCambio,
                           String datosAnteriores, String datosPropuestos, EstadoSolicitud estadoSolicitud,
                           Instant fechaRegistro, Instant fechaValidacion, String motivoObservacion,
                           UUID documentoSustentoUuid, String documentoHashSha256) {
        this.idSolicitudCambio = idSolicitudCambio;
        this.deposito = deposito;
        this.expediente = expediente;
        this.beneficiarioExpediente = beneficiarioExpediente;
        this.idUsuarioRegistra = idUsuarioRegistra;
        this.idUsuarioValida = idUsuarioValida;
        this.tipoCambio = tipoCambio;
        this.datosAnteriores = datosAnteriores;
        this.datosPropuestos = datosPropuestos;
        this.estadoSolicitud = estadoSolicitud;
        this.fechaRegistro = fechaRegistro;
        this.fechaValidacion = fechaValidacion;
        this.motivoObservacion = motivoObservacion;
        this.documentoSustentoUuid = documentoSustentoUuid;
        this.documentoHashSha256 = documentoHashSha256;
    }

    @PrePersist
    public void prePersist() {
        if (this.fechaRegistro == null) {
            this.fechaRegistro = Instant.now();
        }
        if (this.estadoSolicitud == null) {
            this.estadoSolicitud = EstadoSolicitud.PENDIENTE;
        }
        if (this.rondaRevision == null || this.rondaRevision < 1) {
            this.rondaRevision = 1;
        }
        if (this.validadoresObservadores == null || this.validadoresObservadores.isBlank()) {
            this.validadoresObservadores = "[]";
        }
    }

    /**
     * Aplica una resolución o devolución de validación preservando el historial de observación previa.
     */
    public void resolver(EstadoSolicitud nuevoEstado, UUID idValidador, String observacion) {
        if (!this.estadoSolicitud.puedeTransicionarHacia(nuevoEstado)) {
            throw new IllegalStateException(
                String.format("Transición ilegal de solicitud: no se puede pasar de %s a %s",
                    this.estadoSolicitud, nuevoEstado)
            );
        }
        Instant ahora = Instant.now();
        this.estadoSolicitud = nuevoEstado;
        this.idUsuarioValida = idValidador;
        this.fechaValidacion = ahora;
        if (nuevoEstado == EstadoSolicitud.OBSERVADA) {
            this.idUsuarioObserva = idValidador;
            this.fechaObservacion = ahora;
            this.motivoObservacion = observacion;
            registrarValidadorObservador(idValidador);
        } else if (nuevoEstado == EstadoSolicitud.RECHAZADA) {
            this.motivoResolucion = observacion;
            // Conservar motivoObservacion previo si ya fue observada; mantener compatibilidad en rechazo directo
            if (this.motivoObservacion == null || this.motivoObservacion.isBlank()) {
                this.motivoObservacion = observacion;
            }
        } else if (nuevoEstado == EstadoSolicitud.APROBADA && observacion != null && !observacion.isBlank()) {
            this.motivoResolucion = observacion;
        }
    }

    /**
     * Subsanación explícita de una solicitud OBSERVADA: registra respuesta/documento del solicitante
     * y la devuelve a PENDIENTE incrementando la ronda sin sobrescribir la observación previa.
     */
    public void subsanarYReenviar(UUID idSubsanador, String respuesta, String nuevoDocumentoHashSha256) {
        if (!this.estadoSolicitud.puedeTransicionarHacia(EstadoSolicitud.PENDIENTE)) {
            throw new IllegalStateException(
                String.format("Transición ilegal de subsanación: no se puede pasar de %s a PENDIENTE",
                    this.estadoSolicitud)
            );
        }
        this.estadoSolicitud = EstadoSolicitud.PENDIENTE;
        this.idUsuarioSubsana = idSubsanador;
        this.fechaSubsanacion = Instant.now();
        this.respuestaSubsanacion = respuesta;
        this.documentoSubsanacionHashSha256 = nuevoDocumentoHashSha256 != null
            ? nuevoDocumentoHashSha256.trim().toLowerCase(java.util.Locale.ROOT)
            : null;
        this.rondaRevision = (this.rondaRevision != null && this.rondaRevision >= 1)
            ? this.rondaRevision + 1
            : 2;
    }

    public void registrarValidadorObservador(UUID idValidador) {
        if (idValidador == null) {
            return;
        }
        Set<UUID> existentes = new LinkedHashSet<>(obtenerObservadoresUuids());
        if (existentes.add(idValidador)) {
            this.validadoresObservadores = serializarUuidsJson(existentes);
        }
    }

    public boolean fueObservadaPor(UUID idValidador) {
        if (idValidador == null) {
            return false;
        }
        if (idValidador.equals(this.idUsuarioObserva)) {
            return true;
        }
        return obtenerObservadoresUuids().contains(idValidador);
    }

    public List<UUID> obtenerObservadoresUuids() {
        if (this.validadoresObservadores == null || this.validadoresObservadores.isBlank()) {
            return Collections.emptyList();
        }
        List<UUID> lista = new ArrayList<>();
        Matcher matcher = UUID_PATTERN.matcher(this.validadoresObservadores);
        while (matcher.find()) {
            lista.add(UUID.fromString(matcher.group()));
        }
        return Collections.unmodifiableList(lista);
    }

    private static String serializarUuidsJson(Set<UUID> uuids) {
        if (uuids == null || uuids.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (UUID u : uuids) {
            if (!first) {
                sb.append(',');
            }
            sb.append('"').append(u.toString()).append('"');
            first = false;
        }
        sb.append(']');
        return sb.toString();
    }

    public Long getIdSolicitudCambio() { return idSolicitudCambio; }
    public void setIdSolicitudCambio(Long idSolicitudCambio) { this.idSolicitudCambio = idSolicitudCambio; }
    public DepositoJudicial getDeposito() { return deposito; }
    public void setDeposito(DepositoJudicial deposito) { this.deposito = deposito; }
    public Expediente getExpediente() { return expediente; }
    public void setExpediente(Expediente expediente) { this.expediente = expediente; }
    public BeneficiarioExpediente getBeneficiarioExpediente() { return beneficiarioExpediente; }
    public void setBeneficiarioExpediente(BeneficiarioExpediente beneficiarioExpediente) { this.beneficiarioExpediente = beneficiarioExpediente; }
    public UUID getIdUsuarioRegistra() { return idUsuarioRegistra; }
    public void setIdUsuarioRegistra(UUID idUsuarioRegistra) { this.idUsuarioRegistra = idUsuarioRegistra; }
    public UUID getIdUsuarioValida() { return idUsuarioValida; }
    public void setIdUsuarioValida(UUID idUsuarioValida) { this.idUsuarioValida = idUsuarioValida; }
    public TipoCambio getTipoCambio() { return tipoCambio; }
    public void setTipoCambio(TipoCambio tipoCambio) { this.tipoCambio = tipoCambio; }
    public String getDatosAnteriores() { return datosAnteriores; }
    public void setDatosAnteriores(String datosAnteriores) { this.datosAnteriores = datosAnteriores; }
    public String getDatosPropuestos() { return datosPropuestos; }
    public void setDatosPropuestos(String datosPropuestos) { this.datosPropuestos = datosPropuestos; }
    public EstadoSolicitud getEstadoSolicitud() { return estadoSolicitud; }
    public void setEstadoSolicitud(EstadoSolicitud estadoSolicitud) { this.estadoSolicitud = estadoSolicitud; }
    public Instant getFechaRegistro() { return fechaRegistro; }
    public void setFechaRegistro(Instant fechaRegistro) { this.fechaRegistro = fechaRegistro; }
    public Instant getFechaValidacion() { return fechaValidacion; }
    public void setFechaValidacion(Instant fechaValidacion) { this.fechaValidacion = fechaValidacion; }
    public String getMotivoObservacion() { return motivoObservacion; }
    public void setMotivoObservacion(String motivoObservacion) { this.motivoObservacion = motivoObservacion; }
    public UUID getDocumentoSustentoUuid() { return documentoSustentoUuid; }
    public void setDocumentoSustentoUuid(UUID documentoSustentoUuid) { this.documentoSustentoUuid = documentoSustentoUuid; }
    public String getDocumentoHashSha256() { return documentoHashSha256; }
    public void setDocumentoHashSha256(String documentoHashSha256) { this.documentoHashSha256 = documentoHashSha256; }
    public UUID getIdUsuarioObserva() { return idUsuarioObserva; }
    public void setIdUsuarioObserva(UUID idUsuarioObserva) { this.idUsuarioObserva = idUsuarioObserva; }
    public Instant getFechaObservacion() { return fechaObservacion; }
    public void setFechaObservacion(Instant fechaObservacion) { this.fechaObservacion = fechaObservacion; }
    public UUID getIdUsuarioSubsana() { return idUsuarioSubsana; }
    public void setIdUsuarioSubsana(UUID idUsuarioSubsana) { this.idUsuarioSubsana = idUsuarioSubsana; }
    public Instant getFechaSubsanacion() { return fechaSubsanacion; }
    public void setFechaSubsanacion(Instant fechaSubsanacion) { this.fechaSubsanacion = fechaSubsanacion; }
    public String getRespuestaSubsanacion() { return respuestaSubsanacion; }
    public void setRespuestaSubsanacion(String respuestaSubsanacion) { this.respuestaSubsanacion = respuestaSubsanacion; }
    public String getDocumentoSubsanacionHashSha256() { return documentoSubsanacionHashSha256; }
    public void setDocumentoSubsanacionHashSha256(String documentoSubsanacionHashSha256) { this.documentoSubsanacionHashSha256 = documentoSubsanacionHashSha256; }
    public String getMotivoResolucion() { return motivoResolucion; }
    public void setMotivoResolucion(String motivoResolucion) { this.motivoResolucion = motivoResolucion; }
    public Integer getRondaRevision() { return rondaRevision; }
    public void setRondaRevision(Integer rondaRevision) { this.rondaRevision = rondaRevision; }
    public String getValidadoresObservadores() { return validadoresObservadores; }
    public void setValidadoresObservadores(String validadoresObservadores) {
        this.validadoresObservadores = (validadoresObservadores == null || validadoresObservadores.isBlank())
            ? "[]"
            : validadoresObservadores;
    }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private Long idSolicitudCambio;
        private DepositoJudicial deposito;
        private Expediente expediente;
        private BeneficiarioExpediente beneficiarioExpediente;
        private UUID idUsuarioRegistra;
        private UUID idUsuarioValida;
        private TipoCambio tipoCambio;
        private String datosAnteriores;
        private String datosPropuestos;
        private EstadoSolicitud estadoSolicitud;
        private Instant fechaRegistro;
        private Instant fechaValidacion;
        private String motivoObservacion;
        private UUID documentoSustentoUuid;
        private String documentoHashSha256;
        private UUID idUsuarioObserva;
        private Instant fechaObservacion;
        private UUID idUsuarioSubsana;
        private Instant fechaSubsanacion;
        private String respuestaSubsanacion;
        private String documentoSubsanacionHashSha256;
        private String motivoResolucion;
        private Integer rondaRevision = 1;
        private String validadoresObservadores = "[]";

        public Builder idSolicitudCambio(Long idSolicitudCambio) { this.idSolicitudCambio = idSolicitudCambio; return this; }
        public Builder deposito(DepositoJudicial deposito) { this.deposito = deposito; return this; }
        public Builder expediente(Expediente expediente) { this.expediente = expediente; return this; }
        public Builder beneficiarioExpediente(BeneficiarioExpediente beneficiarioExpediente) { this.beneficiarioExpediente = beneficiarioExpediente; return this; }
        public Builder idUsuarioRegistra(UUID idUsuarioRegistra) { this.idUsuarioRegistra = idUsuarioRegistra; return this; }
        public Builder idUsuarioValida(UUID idUsuarioValida) { this.idUsuarioValida = idUsuarioValida; return this; }
        public Builder tipoCambio(TipoCambio tipoCambio) { this.tipoCambio = tipoCambio; return this; }
        public Builder datosAnteriores(String datosAnteriores) { this.datosAnteriores = datosAnteriores; return this; }
        public Builder datosPropuestos(String datosPropuestos) { this.datosPropuestos = datosPropuestos; return this; }
        public Builder estadoSolicitud(EstadoSolicitud estadoSolicitud) { this.estadoSolicitud = estadoSolicitud; return this; }
        public Builder fechaRegistro(Instant fechaRegistro) { this.fechaRegistro = fechaRegistro; return this; }
        public Builder fechaValidacion(Instant fechaValidacion) { this.fechaValidacion = fechaValidacion; return this; }
        public Builder motivoObservacion(String motivoObservacion) { this.motivoObservacion = motivoObservacion; return this; }
        public Builder documentoSustentoUuid(UUID documentoSustentoUuid) { this.documentoSustentoUuid = documentoSustentoUuid; return this; }
        public Builder documentoHashSha256(String documentoHashSha256) { this.documentoHashSha256 = documentoHashSha256; return this; }
        public Builder idUsuarioObserva(UUID idUsuarioObserva) { this.idUsuarioObserva = idUsuarioObserva; return this; }
        public Builder fechaObservacion(Instant fechaObservacion) { this.fechaObservacion = fechaObservacion; return this; }
        public Builder idUsuarioSubsana(UUID idUsuarioSubsana) { this.idUsuarioSubsana = idUsuarioSubsana; return this; }
        public Builder fechaSubsanacion(Instant fechaSubsanacion) { this.fechaSubsanacion = fechaSubsanacion; return this; }
        public Builder respuestaSubsanacion(String respuestaSubsanacion) { this.respuestaSubsanacion = respuestaSubsanacion; return this; }
        public Builder documentoSubsanacionHashSha256(String documentoSubsanacionHashSha256) { this.documentoSubsanacionHashSha256 = documentoSubsanacionHashSha256; return this; }
        public Builder motivoResolucion(String motivoResolucion) { this.motivoResolucion = motivoResolucion; return this; }
        public Builder rondaRevision(Integer rondaRevision) { this.rondaRevision = rondaRevision; return this; }
        public Builder validadoresObservadores(String validadoresObservadores) { this.validadoresObservadores = validadoresObservadores; return this; }

        public SolicitudCambio build() {
            SolicitudCambio s = new SolicitudCambio(idSolicitudCambio, deposito, expediente, beneficiarioExpediente,
                                       idUsuarioRegistra, idUsuarioValida,
                                       tipoCambio, datosAnteriores, datosPropuestos, estadoSolicitud, fechaRegistro,
                                       fechaValidacion, motivoObservacion, documentoSustentoUuid, documentoHashSha256);
            s.setIdUsuarioObserva(idUsuarioObserva);
            s.setFechaObservacion(fechaObservacion);
            s.setIdUsuarioSubsana(idUsuarioSubsana);
            s.setFechaSubsanacion(fechaSubsanacion);
            s.setRespuestaSubsanacion(respuestaSubsanacion);
            s.setDocumentoSubsanacionHashSha256(documentoSubsanacionHashSha256);
            s.setMotivoResolucion(motivoResolucion);
            s.setRondaRevision(rondaRevision != null ? rondaRevision : 1);
            s.setValidadoresObservadores(validadoresObservadores);
            return s;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        SolicitudCambio that = (SolicitudCambio) o;
        return Objects.equals(idSolicitudCambio, that.idSolicitudCambio);
    }

    @Override
    public int hashCode() {
        return Objects.hash(idSolicitudCambio);
    }
}

package pe.gob.pj.ayacucho.judicial.change_request.domain;

import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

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
    }

    public void resolver(EstadoSolicitud nuevoEstado, UUID idValidador, String observacion) {
        if (!this.estadoSolicitud.puedeTransicionarHacia(nuevoEstado)) {
            throw new IllegalStateException(
                String.format("Transición ilegal de solicitud: no se puede pasar de %s a %s",
                    this.estadoSolicitud, nuevoEstado)
            );
        }
        this.estadoSolicitud = nuevoEstado;
        this.idUsuarioValida = idValidador;
        this.fechaValidacion = Instant.now();
        this.motivoObservacion = observacion;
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

        public SolicitudCambio build() {
            return new SolicitudCambio(idSolicitudCambio, deposito, expediente, beneficiarioExpediente,
                                       idUsuarioRegistra, idUsuarioValida,
                                       tipoCambio, datosAnteriores, datosPropuestos, estadoSolicitud, fechaRegistro,
                                       fechaValidacion, motivoObservacion, documentoSustentoUuid, documentoHashSha256);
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

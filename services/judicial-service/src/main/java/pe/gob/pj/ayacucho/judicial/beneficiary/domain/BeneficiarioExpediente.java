package pe.gob.pj.ayacucho.judicial.beneficiary.domain;

import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA para la tabla 'beneficiario_expediente'.
 * Representa la asociación temporal entre un beneficiario y un expediente judicial.
 * Controla la autorización y vigencia temporal para la consulta de depósitos (DT-11, R11).
 */
@Entity
@Table(
    name = "beneficiario_expediente",
    indexes = {
        @Index(name = "idx_benef_exp_consulta", columnList = "id_expediente, id_beneficiario, autorizado, estado_asociacion"),
        @Index(name = "idx_benef_exp_historial", columnList = "id_beneficiario, id_expediente, fecha_inicio")
    }
)
public class BeneficiarioExpediente {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_relacion", updatable = false, nullable = false)
    private Long idRelacion;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_beneficiario", nullable = false)
    private Beneficiario beneficiario;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_expediente", nullable = false)
    private Expediente expediente;

    @Column(name = "relacion_expediente", nullable = false, length = 50)
    private String relacionExpediente;

    @Column(name = "fecha_asociacion", nullable = false)
    private Instant fechaAsociacion;

    @Column(name = "fecha_inicio", nullable = false)
    private Instant fechaInicio;

    @Column(name = "fecha_fin")
    private Instant fechaFin;

    @Enumerated(EnumType.STRING)
    @Column(name = "estado_asociacion", nullable = false, length = 30)
    private EstadoAsociacion estadoAsociacion;

    @Column(name = "autorizado", nullable = false)
    private boolean autorizado;

    @Column(name = "motivo_desvinculacion", columnDefinition = "TEXT")
    private String motivoDesvinculacion;

    @Column(name = "observacion", columnDefinition = "TEXT")
    private String observacion;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    @Column(name = "id_usuario_registra", updatable = false)
    private UUID idUsuarioRegistra;

    @Column(name = "id_usuario_revoca")
    private UUID idUsuarioRevoca;

    @Column(name = "id_solicitud_revocacion")
    private Long idSolicitudRevocacion;

    public BeneficiarioExpediente() {
    }

    public BeneficiarioExpediente(Long idRelacion, Beneficiario beneficiario, Expediente expediente,
                                  String relacionExpediente, Instant fechaAsociacion, Instant fechaInicio,
                                  Instant fechaFin, EstadoAsociacion estadoAsociacion, boolean autorizado,
                                  String motivoDesvinculacion, String observacion, Instant creadoEn) {
        this(idRelacion, beneficiario, expediente, relacionExpediente, fechaAsociacion, fechaInicio, fechaFin,
             estadoAsociacion, autorizado, motivoDesvinculacion, observacion, creadoEn, null, null, null);
    }

    public BeneficiarioExpediente(Long idRelacion, Beneficiario beneficiario, Expediente expediente,
                                  String relacionExpediente, Instant fechaAsociacion, Instant fechaInicio,
                                  Instant fechaFin, EstadoAsociacion estadoAsociacion, boolean autorizado,
                                  String motivoDesvinculacion, String observacion, Instant creadoEn,
                                  UUID idUsuarioRegistra, UUID idUsuarioRevoca, Long idSolicitudRevocacion) {
        this.idRelacion = idRelacion;
        this.beneficiario = beneficiario;
        this.expediente = expediente;
        this.relacionExpediente = relacionExpediente;
        this.fechaAsociacion = fechaAsociacion;
        this.fechaInicio = fechaInicio;
        this.fechaFin = fechaFin;
        this.estadoAsociacion = estadoAsociacion;
        this.autorizado = autorizado;
        this.motivoDesvinculacion = motivoDesvinculacion;
        this.observacion = observacion;
        this.creadoEn = creadoEn;
        this.idUsuarioRegistra = idUsuarioRegistra;
        this.idUsuarioRevoca = idUsuarioRevoca;
        this.idSolicitudRevocacion = idSolicitudRevocacion;
    }

    @PrePersist
    public void prePersist() {
        if (this.creadoEn == null) {
            this.creadoEn = Instant.now();
        }
        if (this.fechaAsociacion == null) {
            this.fechaAsociacion = Instant.now();
        }
        if (this.fechaInicio == null) {
            this.fechaInicio = Instant.now();
        }
        if (this.estadoAsociacion == null) {
            this.estadoAsociacion = EstadoAsociacion.ACTIVO;
        }
    }

    public boolean isVigenteParaConsulta(Instant ahora) {
        if (!this.autorizado) {
            return false;
        }
        if (this.estadoAsociacion != EstadoAsociacion.ACTIVO) {
            return false;
        }
        if (this.fechaInicio != null && this.fechaInicio.isAfter(ahora)) {
            return false;
        }
        return this.fechaFin == null || this.fechaFin.isAfter(ahora);
    }

    /**
     * Finaliza la asociación temporal por conclusión de mandato o proceso judicial.
     */
    public void desvincular(String motivo, Instant fechaCorte) {
        this.estadoAsociacion = EstadoAsociacion.INACTIVO;
        this.autorizado = false;
        this.fechaFin = fechaCorte != null ? fechaCorte : Instant.now();
        this.motivoDesvinculacion = motivo;
    }

    /**
     * Revoca de forma inmediata la autorización procesal del beneficiario.
     */
    public void revocar(String motivo, Instant fechaCorte) {
        revocar(motivo, fechaCorte, null, null);
    }

    /**
     * Revoca la autorización procesal con trazabilidad completa del flujo cuatro ojos.
     */
    public void revocar(String motivo, Instant fechaCorte, UUID idUsuarioRevoca, Long idSolicitudRevocacion) {
        if (this.estadoAsociacion != null && this.estadoAsociacion != EstadoAsociacion.ACTIVO) {
            throw new IllegalStateException(
                "No se puede revocar una asociación en estado " + this.estadoAsociacion);
        }
        this.estadoAsociacion = EstadoAsociacion.REVOCADO;
        this.autorizado = false;
        this.fechaFin = fechaCorte != null ? fechaCorte : Instant.now();
        this.motivoDesvinculacion = motivo;
        if (idUsuarioRevoca != null) {
            this.idUsuarioRevoca = idUsuarioRevoca;
        }
        if (idSolicitudRevocacion != null) {
            this.idSolicitudRevocacion = idSolicitudRevocacion;
        }
    }

    public Long getIdRelacion() { return idRelacion; }
    public void setIdRelacion(Long idRelacion) { this.idRelacion = idRelacion; }
    public Beneficiario getBeneficiario() { return beneficiario; }
    public void setBeneficiario(Beneficiario beneficiario) { this.beneficiario = beneficiario; }
    public Expediente getExpediente() { return expediente; }
    public void setExpediente(Expediente expediente) { this.expediente = expediente; }
    public String getRelacionExpediente() { return relacionExpediente; }
    public void setRelacionExpediente(String relacionExpediente) { this.relacionExpediente = relacionExpediente; }
    public Instant getFechaAsociacion() { return fechaAsociacion; }
    public void setFechaAsociacion(Instant fechaAsociacion) { this.fechaAsociacion = fechaAsociacion; }
    public Instant getFechaInicio() { return fechaInicio; }
    public void setFechaInicio(Instant fechaInicio) { this.fechaInicio = fechaInicio; }
    public Instant getFechaFin() { return fechaFin; }
    public void setFechaFin(Instant fechaFin) { this.fechaFin = fechaFin; }
    public EstadoAsociacion getEstadoAsociacion() { return estadoAsociacion; }
    public void setEstadoAsociacion(EstadoAsociacion estadoAsociacion) { this.estadoAsociacion = estadoAsociacion; }
    public boolean isAutorizado() { return autorizado; }
    public void setAutorizado(boolean autorizado) { this.autorizado = autorizado; }
    public String getMotivoDesvinculacion() { return motivoDesvinculacion; }
    public void setMotivoDesvinculacion(String motivoDesvinculacion) { this.motivoDesvinculacion = motivoDesvinculacion; }
    public String getObservacion() { return observacion; }
    public void setObservacion(String observacion) { this.observacion = observacion; }
    public Instant getCreadoEn() { return creadoEn; }
    public void setCreadoEn(Instant creadoEn) { this.creadoEn = creadoEn; }
    public UUID getIdUsuarioRegistra() { return idUsuarioRegistra; }
    public void setIdUsuarioRegistra(UUID idUsuarioRegistra) { this.idUsuarioRegistra = idUsuarioRegistra; }
    public UUID getIdUsuarioRevoca() { return idUsuarioRevoca; }
    public void setIdUsuarioRevoca(UUID idUsuarioRevoca) { this.idUsuarioRevoca = idUsuarioRevoca; }
    public Long getIdSolicitudRevocacion() { return idSolicitudRevocacion; }
    public void setIdSolicitudRevocacion(Long idSolicitudRevocacion) { this.idSolicitudRevocacion = idSolicitudRevocacion; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private Long idRelacion;
        private Beneficiario beneficiario;
        private Expediente expediente;
        private String relacionExpediente;
        private Instant fechaAsociacion;
        private Instant fechaInicio;
        private Instant fechaFin;
        private EstadoAsociacion estadoAsociacion;
        private boolean autorizado;
        private String motivoDesvinculacion;
        private String observacion;
        private Instant creadoEn;
        private UUID idUsuarioRegistra;
        private UUID idUsuarioRevoca;
        private Long idSolicitudRevocacion;

        public Builder idRelacion(Long idRelacion) { this.idRelacion = idRelacion; return this; }
        public Builder beneficiario(Beneficiario beneficiario) { this.beneficiario = beneficiario; return this; }
        public Builder expediente(Expediente expediente) { this.expediente = expediente; return this; }
        public Builder relacionExpediente(String relacionExpediente) { this.relacionExpediente = relacionExpediente; return this; }
        public Builder fechaAsociacion(Instant fechaAsociacion) { this.fechaAsociacion = fechaAsociacion; return this; }
        public Builder fechaInicio(Instant fechaInicio) { this.fechaInicio = fechaInicio; return this; }
        public Builder fechaFin(Instant fechaFin) { this.fechaFin = fechaFin; return this; }
        public Builder estadoAsociacion(EstadoAsociacion estadoAsociacion) { this.estadoAsociacion = estadoAsociacion; return this; }
        public Builder autorizado(boolean autorizado) { this.autorizado = autorizado; return this; }
        public Builder motivoDesvinculacion(String motivoDesvinculacion) { this.motivoDesvinculacion = motivoDesvinculacion; return this; }
        public Builder observacion(String observacion) { this.observacion = observacion; return this; }
        public Builder creadoEn(Instant creadoEn) { this.creadoEn = creadoEn; return this; }
        public Builder idUsuarioRegistra(UUID idUsuarioRegistra) { this.idUsuarioRegistra = idUsuarioRegistra; return this; }
        public Builder idUsuarioRevoca(UUID idUsuarioRevoca) { this.idUsuarioRevoca = idUsuarioRevoca; return this; }
        public Builder idSolicitudRevocacion(Long idSolicitudRevocacion) { this.idSolicitudRevocacion = idSolicitudRevocacion; return this; }

        public BeneficiarioExpediente build() {
            return new BeneficiarioExpediente(idRelacion, beneficiario, expediente, relacionExpediente, fechaAsociacion,
                                              fechaInicio, fechaFin, estadoAsociacion, autorizado, motivoDesvinculacion,
                                              observacion, creadoEn, idUsuarioRegistra, idUsuarioRevoca, idSolicitudRevocacion);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        BeneficiarioExpediente that = (BeneficiarioExpediente) o;
        return Objects.equals(beneficiario != null ? beneficiario.getIdBeneficiario() : null,
                              that.beneficiario != null ? that.beneficiario.getIdBeneficiario() : null) &&
               Objects.equals(expediente != null ? expediente.getIdExpediente() : null,
                              that.expediente != null ? that.expediente.getIdExpediente() : null);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            beneficiario != null ? beneficiario.getIdBeneficiario() : null,
            expediente != null ? expediente.getIdExpediente() : null
        );
    }
}

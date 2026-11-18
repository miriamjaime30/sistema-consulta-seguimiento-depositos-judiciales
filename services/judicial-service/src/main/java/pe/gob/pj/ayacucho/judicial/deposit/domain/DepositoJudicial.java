package pe.gob.pj.ayacucho.judicial.deposit.domain;

import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Entidad JPA para la tabla 'deposito_judicial'.
 * Representa el registro mutable y de control en curso de un depósito judicial.
 * Las versiones históricas inmutables y la versión vigente publicada residen en 'deposito_version'.
 * Incorpora control de concurrencia optimista con @Version en 'version_control'.
 */
@Entity
@Table(name = "deposito_judicial")
public class DepositoJudicial {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_deposito", updatable = false, nullable = false)
    private Long idDeposito;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_expediente", nullable = false)
    private Expediente expediente;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_beneficiario")
    private Beneficiario beneficiario;

    @Column(name = "numero_deposito", nullable = false, unique = true, length = 50)
    private String numeroDeposito;

    @Column(name = "depositante", nullable = false, length = 150)
    private String depositante;

    @Column(name = "moneda", nullable = false, length = 10)
    private String moneda;

    @Column(name = "monto", nullable = false, precision = 12, scale = 2)
    private BigDecimal monto;

    @Enumerated(EnumType.STRING)
    @Column(name = "estado_deposito", nullable = false, length = 40)
    private EstadoDeposito estadoDeposito;

    @Column(name = "fecha_emision", nullable = false)
    private Instant fechaEmision;

    @Column(name = "fecha_ultima_verificacion")
    private Instant fechaUltimaVerificacion;

    @Version
    @Column(name = "version_control", nullable = false)
    private Long versionControl;

    @Column(name = "observacion", columnDefinition = "TEXT")
    private String observacion;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    @Column(name = "actualizado_en", nullable = false)
    private Instant actualizadoEn;

    public DepositoJudicial() {
    }

    public DepositoJudicial(Long idDeposito, Expediente expediente, Beneficiario beneficiario, String numeroDeposito,
                            String depositante, String moneda, BigDecimal monto, EstadoDeposito estadoDeposito,
                            Instant fechaEmision, Instant fechaUltimaVerificacion, Long versionControl,
                            String observacion, Instant creadoEn, Instant actualizadoEn) {
        this.idDeposito = idDeposito;
        this.expediente = expediente;
        this.beneficiario = beneficiario;
        this.numeroDeposito = numeroDeposito;
        this.depositante = depositante;
        this.moneda = moneda;
        this.monto = monto;
        this.estadoDeposito = estadoDeposito;
        this.fechaEmision = fechaEmision;
        this.fechaUltimaVerificacion = fechaUltimaVerificacion;
        this.versionControl = versionControl;
        this.observacion = observacion;
        this.creadoEn = creadoEn;
        this.actualizadoEn = actualizadoEn;
    }

    @PrePersist
    public void prePersist() {
        if (this.creadoEn == null) {
            this.creadoEn = Instant.now();
        }
        if (this.actualizadoEn == null) {
            this.actualizadoEn = Instant.now();
        }
        if (this.moneda == null) {
            this.moneda = "PEN";
        }
        if (this.estadoDeposito == null) {
            this.estadoDeposito = EstadoDeposito.PENDIENTE_PROVEIDO;
        }
        if (this.versionControl == null) {
            this.versionControl = 0L;
        }
    }

    @PreUpdate
    public void preUpdate() {
        this.actualizadoEn = Instant.now();
    }

    public void transicionarEstado(EstadoDeposito nuevoEstado) {
        if (this.estadoDeposito == null) {
            this.estadoDeposito = nuevoEstado;
            return;
        }
        if (!this.estadoDeposito.puedeTransicionarHacia(nuevoEstado)) {
            throw new IllegalStateException(
                String.format("Transición ilegal de estado: no se puede pasar de %s a %s",
                    this.estadoDeposito, nuevoEstado)
            );
        }
        this.estadoDeposito = nuevoEstado;
        this.actualizadoEn = Instant.now();
    }

    public Long getIdDeposito() { return idDeposito; }
    public void setIdDeposito(Long idDeposito) { this.idDeposito = idDeposito; }
    public Expediente getExpediente() { return expediente; }
    public void setExpediente(Expediente expediente) { this.expediente = expediente; }
    public Beneficiario getBeneficiario() { return beneficiario; }
    public void setBeneficiario(Beneficiario beneficiario) { this.beneficiario = beneficiario; }
    public String getNumeroDeposito() { return numeroDeposito; }
    public void setNumeroDeposito(String numeroDeposito) { this.numeroDeposito = numeroDeposito; }
    public String getDepositante() { return depositante; }
    public void setDepositante(String depositante) { this.depositante = depositante; }
    public String getMoneda() { return moneda; }
    public void setMoneda(String moneda) { this.moneda = moneda; }
    public BigDecimal getMonto() { return monto; }
    public void setMonto(BigDecimal monto) { this.monto = monto; }
    public EstadoDeposito getEstadoDeposito() { return estadoDeposito; }
    public void setEstadoDeposito(EstadoDeposito estadoDeposito) { this.estadoDeposito = estadoDeposito; }
    public Instant getFechaEmision() { return fechaEmision; }
    public void setFechaEmision(Instant fechaEmision) { this.fechaEmision = fechaEmision; }
    public Instant getFechaUltimaVerificacion() { return fechaUltimaVerificacion; }
    public void setFechaUltimaVerificacion(Instant fechaUltimaVerificacion) { this.fechaUltimaVerificacion = fechaUltimaVerificacion; }
    public Long getVersionControl() { return versionControl; }
    public void setVersionControl(Long versionControl) { this.versionControl = versionControl; }
    public String getObservacion() { return observacion; }
    public void setObservacion(String observacion) { this.observacion = observacion; }
    public Instant getCreadoEn() { return creadoEn; }
    public void setCreadoEn(Instant creadoEn) { this.creadoEn = creadoEn; }
    public Instant getActualizadoEn() { return actualizadoEn; }
    public void setActualizadoEn(Instant actualizadoEn) { this.actualizadoEn = actualizadoEn; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private Long idDeposito;
        private Expediente expediente;
        private Beneficiario beneficiario;
        private String numeroDeposito;
        private String depositante;
        private String moneda;
        private BigDecimal monto;
        private EstadoDeposito estadoDeposito;
        private Instant fechaEmision;
        private Instant fechaUltimaVerificacion;
        private Long versionControl;
        private String observacion;
        private Instant creadoEn;
        private Instant actualizadoEn;

        public Builder idDeposito(Long idDeposito) { this.idDeposito = idDeposito; return this; }
        public Builder expediente(Expediente expediente) { this.expediente = expediente; return this; }
        public Builder beneficiario(Beneficiario beneficiario) { this.beneficiario = beneficiario; return this; }
        public Builder numeroDeposito(String numeroDeposito) { this.numeroDeposito = numeroDeposito; return this; }
        public Builder depositante(String depositante) { this.depositante = depositante; return this; }
        public Builder moneda(String moneda) { this.moneda = moneda; return this; }
        public Builder monto(BigDecimal monto) { this.monto = monto; return this; }
        public Builder estadoDeposito(EstadoDeposito estadoDeposito) { this.estadoDeposito = estadoDeposito; return this; }
        public Builder fechaEmision(Instant fechaEmision) { this.fechaEmision = fechaEmision; return this; }
        public Builder fechaUltimaVerificacion(Instant fechaUltimaVerificacion) { this.fechaUltimaVerificacion = fechaUltimaVerificacion; return this; }
        public Builder versionControl(Long versionControl) { this.versionControl = versionControl; return this; }
        public Builder observacion(String observacion) { this.observacion = observacion; return this; }
        public Builder creadoEn(Instant creadoEn) { this.creadoEn = creadoEn; return this; }
        public Builder actualizadoEn(Instant actualizadoEn) { this.actualizadoEn = actualizadoEn; return this; }

        public DepositoJudicial build() {
            return new DepositoJudicial(idDeposito, expediente, beneficiario, numeroDeposito, depositante, moneda,
                                        monto, estadoDeposito, fechaEmision, fechaUltimaVerificacion, versionControl,
                                        observacion, creadoEn, actualizadoEn);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        DepositoJudicial that = (DepositoJudicial) o;
        return Objects.equals(numeroDeposito, that.numeroDeposito);
    }

    @Override
    public int hashCode() {
        return Objects.hash(numeroDeposito);
    }
}

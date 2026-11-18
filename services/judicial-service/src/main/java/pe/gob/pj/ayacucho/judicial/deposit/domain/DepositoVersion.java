package pe.gob.pj.ayacucho.judicial.deposit.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA para la tabla 'deposito_version'.
 * Representa una instantánea histórica aprobada e inmutable de un depósito judicial.
 * Únicamente el atributo 'esVigente' es mutable para desactivar versiones obsoletas (DT-03, R11).
 */
@Entity
@Table(name = "deposito_version")
public class DepositoVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_version", updatable = false, nullable = false)
    private Long idVersion;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_deposito", nullable = false, updatable = false)
    private DepositoJudicial deposito;

    @Column(name = "numero_deposito", nullable = false, length = 50, updatable = false)
    private String numeroDeposito;

    @Column(name = "depositante", nullable = false, length = 150, updatable = false)
    private String depositante;

    @Column(name = "moneda", nullable = false, length = 10, updatable = false)
    private String moneda;

    @Column(name = "monto", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal monto;

    @Column(name = "organo_jurisdiccional", nullable = false, length = 150, updatable = false)
    private String organoJurisdiccional;

    @Column(name = "secretario", nullable = false, length = 100, updatable = false)
    private String secretario;

    @Column(name = "demandante", nullable = false, length = 150, updatable = false)
    private String demandante;

    @Column(name = "demandado", nullable = false, length = 150, updatable = false)
    private String demandado;

    @Column(name = "motivo_deposito", length = 200, updatable = false)
    private String motivoDeposito;

    @Column(name = "proveido_archivo_uuid", updatable = false)
    private UUID proveidoArchivoUuid;

    @Column(name = "proveido_hash_sha256", length = 64, updatable = false)
    private String proveidoHashSha256;

    @Column(name = "es_vigente", nullable = false)
    private boolean esVigente = true;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    public DepositoVersion() {
    }

    public DepositoVersion(Long idVersion, DepositoJudicial deposito, String numeroDeposito, String depositante,
                           String moneda, BigDecimal monto, String organoJurisdiccional, String secretario,
                           String demandante, String demandado, String motivoDeposito, UUID proveidoArchivoUuid,
                           String proveidoHashSha256, boolean esVigente, Instant creadoEn) {
        this.idVersion = idVersion;
        this.deposito = deposito;
        this.numeroDeposito = numeroDeposito;
        this.depositante = depositante;
        this.moneda = moneda;
        this.monto = monto;
        this.organoJurisdiccional = organoJurisdiccional;
        this.secretario = secretario;
        this.demandante = demandante;
        this.demandado = demandado;
        this.motivoDeposito = motivoDeposito;
        this.proveidoArchivoUuid = proveidoArchivoUuid;
        this.proveidoHashSha256 = proveidoHashSha256;
        this.esVigente = esVigente;
        this.creadoEn = creadoEn;
    }

    @PrePersist
    public void prePersist() {
        if (this.creadoEn == null) {
            this.creadoEn = Instant.now();
        }
    }

    public void desactivarVigencia() {
        this.esVigente = false;
    }

    public Long getIdVersion() { return idVersion; }
    public void setIdVersion(Long idVersion) { this.idVersion = idVersion; }
    public DepositoJudicial getDeposito() { return deposito; }
    public void setDeposito(DepositoJudicial deposito) { this.deposito = deposito; }
    public String getNumeroDeposito() { return numeroDeposito; }
    public void setNumeroDeposito(String numeroDeposito) { this.numeroDeposito = numeroDeposito; }
    public String getDepositante() { return depositante; }
    public void setDepositante(String depositante) { this.depositante = depositante; }
    public String getMoneda() { return moneda; }
    public void setMoneda(String moneda) { this.moneda = moneda; }
    public BigDecimal getMonto() { return monto; }
    public void setMonto(BigDecimal monto) { this.monto = monto; }
    public String getOrganoJurisdiccional() { return organoJurisdiccional; }
    public void setOrganoJurisdiccional(String organoJurisdiccional) { this.organoJurisdiccional = organoJurisdiccional; }
    public String getSecretario() { return secretario; }
    public void setSecretario(String secretario) { this.secretario = secretario; }
    public String getDemandante() { return demandante; }
    public void setDemandante(String demandante) { this.demandante = demandante; }
    public String getDemandado() { return demandado; }
    public void setDemandado(String demandado) { this.demandado = demandado; }
    public String getMotivoDeposito() { return motivoDeposito; }
    public void setMotivoDeposito(String motivoDeposito) { this.motivoDeposito = motivoDeposito; }
    public UUID getProveidoArchivoUuid() { return proveidoArchivoUuid; }
    public void setProveidoArchivoUuid(UUID proveidoArchivoUuid) { this.proveidoArchivoUuid = proveidoArchivoUuid; }
    public String getProveidoHashSha256() { return proveidoHashSha256; }
    public void setProveidoHashSha256(String proveidoHashSha256) { this.proveidoHashSha256 = proveidoHashSha256; }
    public boolean isEsVigente() { return esVigente; }
    public void setEsVigente(boolean esVigente) { this.esVigente = esVigente; }
    public Instant getCreadoEn() { return creadoEn; }
    public void setCreadoEn(Instant creadoEn) { this.creadoEn = creadoEn; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private Long idVersion;
        private DepositoJudicial deposito;
        private String numeroDeposito;
        private String depositante;
        private String moneda;
        private BigDecimal monto;
        private String organoJurisdiccional;
        private String secretario;
        private String demandante;
        private String demandado;
        private String motivoDeposito;
        private UUID proveidoArchivoUuid;
        private String proveidoHashSha256;
        private boolean esVigente = true;
        private Instant creadoEn;

        public Builder idVersion(Long idVersion) { this.idVersion = idVersion; return this; }
        public Builder deposito(DepositoJudicial deposito) { this.deposito = deposito; return this; }
        public Builder numeroDeposito(String numeroDeposito) { this.numeroDeposito = numeroDeposito; return this; }
        public Builder depositante(String depositante) { this.depositante = depositante; return this; }
        public Builder moneda(String moneda) { this.moneda = moneda; return this; }
        public Builder monto(BigDecimal monto) { this.monto = monto; return this; }
        public Builder organoJurisdiccional(String organoJurisdiccional) { this.organoJurisdiccional = organoJurisdiccional; return this; }
        public Builder secretario(String secretario) { this.secretario = secretario; return this; }
        public Builder demandante(String demandante) { this.demandante = demandante; return this; }
        public Builder demandado(String demandado) { this.demandado = demandado; return this; }
        public Builder motivoDeposito(String motivoDeposito) { this.motivoDeposito = motivoDeposito; return this; }
        public Builder proveidoArchivoUuid(UUID proveidoArchivoUuid) { this.proveidoArchivoUuid = proveidoArchivoUuid; return this; }
        public Builder proveidoHashSha256(String proveidoHashSha256) { this.proveidoHashSha256 = proveidoHashSha256; return this; }
        public Builder esVigente(boolean esVigente) { this.esVigente = esVigente; return this; }
        public Builder creadoEn(Instant creadoEn) { this.creadoEn = creadoEn; return this; }

        public DepositoVersion build() {
            return new DepositoVersion(idVersion, deposito, numeroDeposito, depositante, moneda, monto,
                                       organoJurisdiccional, secretario, demandante, demandado, motivoDeposito,
                                       proveidoArchivoUuid, proveidoHashSha256, esVigente, creadoEn);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        DepositoVersion that = (DepositoVersion) o;
        return Objects.equals(idVersion, that.idVersion);
    }

    @Override
    public int hashCode() {
        return Objects.hash(idVersion);
    }
}

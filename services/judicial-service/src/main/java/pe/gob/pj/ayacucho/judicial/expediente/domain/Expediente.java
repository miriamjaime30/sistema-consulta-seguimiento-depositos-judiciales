package pe.gob.pj.ayacucho.judicial.expediente.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;
import java.util.Objects;

/**
 * Entidad JPA para la tabla 'expediente'.
 * Raíz agregada procesal para depósitos y vinculaciones de beneficiarios.
 * El código de distrito judicial es configurable (DT-01).
 */
@Entity
@Table(name = "expediente")
public class Expediente {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_expediente", updatable = false, nullable = false)
    private Long idExpediente;

    @Column(name = "numero_expediente", nullable = false, unique = true, length = 40)
    private String numeroExpediente;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(name = "anio", nullable = false)
    private Integer anio;

    @Column(name = "codigo_distrito_judicial", nullable = false, length = 10)
    private String codigoDistritoJudicial;

    @Column(name = "tipo_organo", nullable = false, length = 5)
    private String tipoOrgano;

    @Column(name = "especialidad", nullable = false, length = 10)
    private String especialidad;

    @Column(name = "numero_juzgado", nullable = false, length = 5)
    private String numeroJuzgado;

    @Column(name = "estado", nullable = false, length = 30)
    private String estado;

    @Column(name = "materia", length = 150)
    private String materia;

    @Column(name = "juez", length = 150)
    private String juez;

    @Column(name = "secretario", length = 150)
    private String secretario;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    @Column(name = "actualizado_en", nullable = false)
    private Instant actualizadoEn;

    public Expediente() {
    }

    public Expediente(Long idExpediente, String numeroExpediente, Integer anio, String codigoDistritoJudicial,
                      String tipoOrgano, String especialidad, String numeroJuzgado, String estado,
                      String materia, String juez, String secretario, Instant creadoEn, Instant actualizadoEn) {
        this.idExpediente = idExpediente;
        this.numeroExpediente = numeroExpediente;
        this.anio = anio;
        this.codigoDistritoJudicial = codigoDistritoJudicial;
        this.tipoOrgano = tipoOrgano;
        this.especialidad = especialidad;
        this.numeroJuzgado = numeroJuzgado;
        this.estado = estado;
        this.materia = materia;
        this.juez = juez;
        this.secretario = secretario;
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
        if (this.estado == null) {
            this.estado = "EN_TRAMITE";
        }
    }

    @PreUpdate
    public void preUpdate() {
        this.actualizadoEn = Instant.now();
    }

    public Long getIdExpediente() { return idExpediente; }
    public void setIdExpediente(Long idExpediente) { this.idExpediente = idExpediente; }
    public String getNumeroExpediente() { return numeroExpediente; }
    public void setNumeroExpediente(String numeroExpediente) { this.numeroExpediente = numeroExpediente; }
    public Integer getAnio() { return anio; }
    public void setAnio(Integer anio) { this.anio = anio; }
    public String getCodigoDistritoJudicial() { return codigoDistritoJudicial; }
    public void setCodigoDistritoJudicial(String codigoDistritoJudicial) { this.codigoDistritoJudicial = codigoDistritoJudicial; }
    public String getTipoOrgano() { return tipoOrgano; }
    public void setTipoOrgano(String tipoOrgano) { this.tipoOrgano = tipoOrgano; }
    public String getEspecialidad() { return especialidad; }
    public void setEspecialidad(String especialidad) { this.especialidad = especialidad; }
    public String getNumeroJuzgado() { return numeroJuzgado; }
    public void setNumeroJuzgado(String numeroJuzgado) { this.numeroJuzgado = numeroJuzgado; }
    public String getEstado() { return estado; }
    public void setEstado(String estado) { this.estado = estado; }
    public String getMateria() { return materia; }
    public void setMateria(String materia) { this.materia = materia; }
    public String getJuez() { return juez; }
    public void setJuez(String juez) { this.juez = juez; }
    public String getSecretario() { return secretario; }
    public void setSecretario(String secretario) { this.secretario = secretario; }
    public Instant getCreadoEn() { return creadoEn; }
    public void setCreadoEn(Instant creadoEn) { this.creadoEn = creadoEn; }
    public Instant getActualizadoEn() { return actualizadoEn; }
    public void setActualizadoEn(Instant actualizadoEn) { this.actualizadoEn = actualizadoEn; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private Long idExpediente;
        private String numeroExpediente;
        private Integer anio;
        private String codigoDistritoJudicial;
        private String tipoOrgano;
        private String especialidad;
        private String numeroJuzgado;
        private String estado;
        private String materia;
        private String juez;
        private String secretario;
        private Instant creadoEn;
        private Instant actualizadoEn;

        public Builder idExpediente(Long idExpediente) { this.idExpediente = idExpediente; return this; }
        public Builder numeroExpediente(String numeroExpediente) { this.numeroExpediente = numeroExpediente; return this; }
        public Builder anio(Integer anio) { this.anio = anio; return this; }
        public Builder codigoDistritoJudicial(String codigoDistritoJudicial) { this.codigoDistritoJudicial = codigoDistritoJudicial; return this; }
        public Builder tipoOrgano(String tipoOrgano) { this.tipoOrgano = tipoOrgano; return this; }
        public Builder especialidad(String especialidad) { this.especialidad = especialidad; return this; }
        public Builder numeroJuzgado(String numeroJuzgado) { this.numeroJuzgado = numeroJuzgado; return this; }
        public Builder estado(String estado) { this.estado = estado; return this; }
        public Builder materia(String materia) { this.materia = materia; return this; }
        public Builder juez(String juez) { this.juez = juez; return this; }
        public Builder secretario(String secretario) { this.secretario = secretario; return this; }
        public Builder creadoEn(Instant creadoEn) { this.creadoEn = creadoEn; return this; }
        public Builder actualizadoEn(Instant actualizadoEn) { this.actualizadoEn = actualizadoEn; return this; }

        public Expediente build() {
            return new Expediente(idExpediente, numeroExpediente, anio, codigoDistritoJudicial, tipoOrgano, especialidad, numeroJuzgado, estado, materia, juez, secretario, creadoEn, actualizadoEn);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Expediente that = (Expediente) o;
        return Objects.equals(numeroExpediente, that.numeroExpediente);
    }

    @Override
    public int hashCode() {
        return Objects.hash(numeroExpediente);
    }
}

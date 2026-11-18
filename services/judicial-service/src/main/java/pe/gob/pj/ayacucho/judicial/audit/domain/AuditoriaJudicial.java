package pe.gob.pj.ayacucho.judicial.audit.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA para la tabla 'auditoria_judicial'.
 * Pista de auditoría legal de operaciones sustantivas y de seguridad en Judicial Service.
 * Totalmente inmutable y append-only (sin permisos de UPDATE ni DELETE para la aplicación).
 */
@Entity
@Table(name = "auditoria_judicial")
public class AuditoriaJudicial {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_auditoria", updatable = false, nullable = false)
    private Long idAuditoria;

    @Column(name = "id_usuario", nullable = false, updatable = false)
    private UUID idUsuario;

    @Column(name = "accion", nullable = false, length = 100, updatable = false)
    private String accion;

    @Column(name = "entidad", nullable = false, length = 60, updatable = false)
    private String entidad;

    @Column(name = "id_entidad", length = 100, updatable = false)
    private String idEntidad;

    @Column(name = "fecha_operacion", nullable = false, updatable = false)
    private Instant fechaOperacion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "detalle", updatable = false)
    private String detalle;

    @Column(name = "direccion_ip", length = 45, updatable = false)
    private String direccionIp;

    public AuditoriaJudicial() {
    }

    public AuditoriaJudicial(Long idAuditoria, UUID idUsuario, String accion, String entidad,
                             String idEntidad, Instant fechaOperacion, String detalle, String direccionIp) {
        this.idAuditoria = idAuditoria;
        this.idUsuario = idUsuario;
        this.accion = accion;
        this.entidad = entidad;
        this.idEntidad = idEntidad;
        this.fechaOperacion = fechaOperacion;
        this.detalle = detalle;
        this.direccionIp = direccionIp;
    }

    @PrePersist
    public void prePersist() {
        if (this.fechaOperacion == null) {
            this.fechaOperacion = Instant.now();
        }
    }

    public Long getIdAuditoria() { return idAuditoria; }
    public void setIdAuditoria(Long idAuditoria) { this.idAuditoria = idAuditoria; }
    public UUID getIdUsuario() { return idUsuario; }
    public void setIdUsuario(UUID idUsuario) { this.idUsuario = idUsuario; }
    public String getAccion() { return accion; }
    public void setAccion(String accion) { this.accion = accion; }
    public String getEntidad() { return entidad; }
    public void setEntidad(String entidad) { this.entidad = entidad; }
    public String getIdEntidad() { return idEntidad; }
    public void setIdEntidad(String idEntidad) { this.idEntidad = idEntidad; }
    public Instant getFechaOperacion() { return fechaOperacion; }
    public void setFechaOperacion(Instant fechaOperacion) { this.fechaOperacion = fechaOperacion; }
    public String getDetalle() { return detalle; }
    public void setDetalle(String detalle) { this.detalle = detalle; }
    public String getDireccionIp() { return direccionIp; }
    public void setDireccionIp(String direccionIp) { this.direccionIp = direccionIp; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private Long idAuditoria;
        private UUID idUsuario;
        private String accion;
        private String entidad;
        private String idEntidad;
        private Instant fechaOperacion;
        private String detalle;
        private String direccionIp;

        public Builder idAuditoria(Long idAuditoria) { this.idAuditoria = idAuditoria; return this; }
        public Builder idUsuario(UUID idUsuario) { this.idUsuario = idUsuario; return this; }
        public Builder accion(String accion) { this.accion = accion; return this; }
        public Builder entidad(String entidad) { this.entidad = entidad; return this; }
        public Builder idEntidad(String idEntidad) { this.idEntidad = idEntidad; return this; }
        public Builder fechaOperacion(Instant fechaOperacion) { this.fechaOperacion = fechaOperacion; return this; }
        public Builder detalle(String detalle) { this.detalle = detalle; return this; }
        public Builder direccionIp(String direccionIp) { this.direccionIp = direccionIp; return this; }

        public AuditoriaJudicial build() {
            return new AuditoriaJudicial(idAuditoria, idUsuario, accion, entidad, idEntidad, fechaOperacion, detalle, direccionIp);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        AuditoriaJudicial that = (AuditoriaJudicial) o;
        return Objects.equals(idAuditoria, that.idAuditoria);
    }

    @Override
    public int hashCode() {
        return Objects.hash(idAuditoria);
    }
}

package pe.gob.pj.ayacucho.identity.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA para la tabla 'auditoria_identity' (Auditoría local protegida por DML).
 * Conforme a AC-01, RNF-SEC-05, RNF-SEC-06, RN-SEC-04 y DDL de V1.
 * <p>
 * Regla de diseño obligatoria:
 * No posee clave foránea física hacia 'usuario' para preservar inmutabilidad y desacoplamiento.
 */
@Entity
@Table(name = "auditoria_identity")
public class AuditoriaIdentity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_auditoria")
    private Long idAuditoria;

    @Column(name = "id_usuario_operacion", updatable = false)
    private UUID idUsuarioOperacion;

    @Column(name = "nombre_usuario_operacion", length = 50, updatable = false)
    private String nombreUsuarioOperacion;

    @Column(name = "operacion", nullable = false, length = 30, updatable = false)
    private String operacion;

    @Column(name = "entidad", nullable = false, length = 60, updatable = false)
    private String entidad;

    @Column(name = "id_entidad", columnDefinition = "text", updatable = false)
    private String idEntidad;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "detalles", updatable = false)
    private String detalles;

    @Column(name = "direccion_ip", length = 45, updatable = false)
    private String direccionIp;

    @Column(name = "fecha_operacion", nullable = false, updatable = false)
    private Instant fechaOperacion;

    protected AuditoriaIdentity() {
    }

    public AuditoriaIdentity(UUID idUsuarioOperacion, String nombreUsuarioOperacion,
                             String operacion, String entidad, String idEntidad,
                             String detalles, String direccionIp) {
        this.idUsuarioOperacion = idUsuarioOperacion;
        this.nombreUsuarioOperacion = nombreUsuarioOperacion;
        this.operacion = operacion;
        this.entidad = entidad;
        this.idEntidad = idEntidad;
        this.detalles = detalles;
        this.direccionIp = direccionIp;
    }

    @PrePersist
    protected void onCreate() {
        if (this.fechaOperacion == null) {
            this.fechaOperacion = Instant.now();
        }
    }

    public Long getIdAuditoria() {
        return idAuditoria;
    }

    protected void setIdAuditoria(Long idAuditoria) {
        this.idAuditoria = idAuditoria;
    }

    public UUID getIdUsuarioOperacion() {
        return idUsuarioOperacion;
    }

    public String getNombreUsuarioOperacion() {
        return nombreUsuarioOperacion;
    }

    public String getOperacion() {
        return operacion;
    }

    public String getEntidad() {
        return entidad;
    }

    public String getIdEntidad() {
        return idEntidad;
    }

    public String getDetalles() {
        return detalles;
    }

    public String getDireccionIp() {
        return direccionIp;
    }

    public Instant getFechaOperacion() {
        return fechaOperacion;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AuditoriaIdentity that)) return false;
        return idAuditoria != null && Objects.equals(idAuditoria, that.idAuditoria);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "AuditoriaIdentity{" +
                "idAuditoria=" + idAuditoria +
                ", operacion='" + operacion + '\'' +
                ", entidad='" + entidad + '\'' +
                ", fechaOperacion=" + fechaOperacion +
                '}';
    }
}

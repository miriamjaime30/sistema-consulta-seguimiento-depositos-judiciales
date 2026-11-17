package pe.gob.pj.ayacucho.identity.domain;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA representativa de la tabla intermedia 'usuario_rol'.
 * Proporciona acceso a los metadatos de asignación (fecha_asignacion, asignado_por).
 */
@Entity
@Table(name = "usuario_rol")
public class UsuarioRol implements Serializable {

    @EmbeddedId
    private UsuarioRolId id = new UsuarioRolId();

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("idUsuario")
    @JoinColumn(name = "id_usuario", nullable = false)
    private Usuario usuario;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("idRol")
    @JoinColumn(name = "id_rol", nullable = false)
    private Rol rol;

    @Column(name = "fecha_asignacion", nullable = false, updatable = false)
    private Instant fechaAsignacion;

    @Column(name = "asignado_por")
    private UUID asignadoPor;

    public UsuarioRol() {
    }

    public UsuarioRol(Usuario usuario, Rol rol, UUID asignadoPor) {
        this.usuario = usuario;
        this.rol = rol;
        this.asignadoPor = asignadoPor;
        this.id = new UsuarioRolId(usuario != null ? usuario.getIdUsuario() : null, rol != null ? rol.getIdRol() : null);
    }

    @PrePersist
    protected void onCreate() {
        if (this.fechaAsignacion == null) {
            this.fechaAsignacion = Instant.now();
        }
    }

    public UsuarioRolId getId() {
        return id;
    }

    public void setId(UsuarioRolId id) {
        this.id = id;
    }

    public Usuario getUsuario() {
        return usuario;
    }

    public void setUsuario(Usuario usuario) {
        this.usuario = usuario;
        if (usuario != null && id != null) {
            this.id.setIdUsuario(usuario.getIdUsuario());
        }
    }

    public Rol getRol() {
        return rol;
    }

    public void setRol(Rol rol) {
        this.rol = rol;
        if (rol != null && id != null) {
            this.id.setIdRol(rol.getIdRol());
        }
    }

    public Instant getFechaAsignacion() {
        return fechaAsignacion;
    }

    public void setFechaAsignacion(Instant fechaAsignacion) {
        this.fechaAsignacion = fechaAsignacion;
    }

    public UUID getAsignadoPor() {
        return asignadoPor;
    }

    public void setAsignadoPor(UUID asignadoPor) {
        this.asignadoPor = asignadoPor;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UsuarioRol that)) return false;
        if (usuario != null && that.usuario != null && rol != null && that.rol != null) {
            return Objects.equals(usuario, that.usuario) && Objects.equals(rol, that.rol);
        }
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        if (usuario != null && rol != null) {
            return Objects.hash(usuario, rol);
        }
        return Objects.hash(id);
    }
}

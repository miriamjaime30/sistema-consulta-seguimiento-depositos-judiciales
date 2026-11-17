package pe.gob.pj.ayacucho.identity.domain;

import jakarta.persistence.*;

import java.io.Serializable;
import java.util.Objects;

/**
 * Entidad JPA representativa de la tabla intermedia 'rol_permiso'.
 */
@Entity
@Table(name = "rol_permiso")
public class RolPermiso implements Serializable {

    @EmbeddedId
    private RolPermisoId id = new RolPermisoId();

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("idRol")
    @JoinColumn(name = "id_rol", nullable = false)
    private Rol rol;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("idPermiso")
    @JoinColumn(name = "id_permiso", nullable = false)
    private Permiso permiso;

    public RolPermiso() {
    }

    public RolPermiso(Rol rol, Permiso permiso) {
        this.rol = rol;
        this.permiso = permiso;
        this.id = new RolPermisoId(rol != null ? rol.getIdRol() : null, permiso != null ? permiso.getIdPermiso() : null);
    }

    public RolPermisoId getId() {
        return id;
    }

    public void setId(RolPermisoId id) {
        this.id = id;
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

    public Permiso getPermiso() {
        return permiso;
    }

    public void setPermiso(Permiso permiso) {
        this.permiso = permiso;
        if (permiso != null && id != null) {
            this.id.setIdPermiso(permiso.getIdPermiso());
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RolPermiso that)) return false;
        if (rol != null && that.rol != null && permiso != null && that.permiso != null) {
            return Objects.equals(rol, that.rol) && Objects.equals(permiso, that.permiso);
        }
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        if (rol != null && permiso != null) {
            return Objects.hash(rol, permiso);
        }
        return Objects.hash(id);
    }
}

package pe.gob.pj.ayacucho.identity.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Entidad JPA para la tabla 'rol' (Catálogo institucional de roles RBAC).
 * Conforme a CA-05.1, DT-13, RF-05 y DDL canónico de V1__init_identity_schema.sql.
 */
@Entity
@Table(name = "rol")
public class Rol {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_rol")
    private Integer idRol;

    @Column(name = "nombre_rol", nullable = false, unique = true, length = 50)
    private String nombreRol;

    @Column(name = "descripcion", length = 255)
    private String descripcion;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    @OneToMany(mappedBy = "rol", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private Set<RolPermiso> rolPermisos = new HashSet<>();

    @OneToMany(mappedBy = "rol", fetch = FetchType.LAZY)
    private Set<UsuarioRol> usuarioRoles = new HashSet<>();

    public Rol() {
    }

    public Rol(String nombreRol, String descripcion) {
        this.nombreRol = nombreRol;
        this.descripcion = descripcion;
    }

    @PrePersist
    protected void onCreate() {
        if (this.creadoEn == null) {
            this.creadoEn = Instant.now();
        }
    }

    public Integer getIdRol() {
        return idRol;
    }

    public void setIdRol(Integer idRol) {
        this.idRol = idRol;
    }

    public String getNombreRol() {
        return nombreRol;
    }

    public void setNombreRol(String nombreRol) {
        this.nombreRol = nombreRol;
    }

    public String getDescripcion() {
        return descripcion;
    }

    public void setDescripcion(String descripcion) {
        this.descripcion = descripcion;
    }

    public Instant getCreadoEn() {
        return creadoEn;
    }

    public void setCreadoEn(Instant creadoEn) {
        this.creadoEn = creadoEn;
    }

    public Set<RolPermiso> getRolPermisos() {
        return rolPermisos;
    }

    public void setRolPermisos(Set<RolPermiso> rolPermisos) {
        this.rolPermisos = rolPermisos;
    }

    public Set<UsuarioRol> getUsuarioRoles() {
        return usuarioRoles;
    }

    public void setUsuarioRoles(Set<UsuarioRol> usuarioRoles) {
        this.usuarioRoles = usuarioRoles;
    }

    public Set<Permiso> getPermisos() {
        return rolPermisos.stream()
                .map(RolPermiso::getPermiso)
                .collect(Collectors.toSet());
    }

    public Set<Usuario> getUsuarios() {
        return usuarioRoles.stream()
                .map(UsuarioRol::getUsuario)
                .collect(Collectors.toSet());
    }

    public void addPermiso(Permiso permiso) {
        RolPermiso rp = new RolPermiso(this, permiso);
        this.rolPermisos.add(rp);
        permiso.getRolPermisos().add(rp);
    }

    public void removePermiso(Permiso permiso) {
        RolPermiso toRemove = null;
        for (RolPermiso rp : this.rolPermisos) {
            if (rp.getPermiso() != null && rp.getPermiso().equals(permiso)) {
                toRemove = rp;
                break;
            }
        }
        if (toRemove != null) {
            this.rolPermisos.remove(toRemove);
            permiso.getRolPermisos().remove(toRemove);
            toRemove.setRol(null);
            toRemove.setPermiso(null);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Rol rol)) return false;
        return Objects.equals(nombreRol, rol.nombreRol);
    }

    @Override
    public int hashCode() {
        return Objects.hash(nombreRol);
    }

    @Override
    public String toString() {
        return "Rol{" +
                "idRol=" + idRol +
                ", nombreRol='" + nombreRol + '\'' +
                ", descripcion='" + descripcion + '\'' +
                '}';
    }
}

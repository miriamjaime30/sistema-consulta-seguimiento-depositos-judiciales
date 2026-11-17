package pe.gob.pj.ayacucho.identity.domain;

import jakarta.persistence.*;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Entidad JPA para la tabla 'permiso' (Catálogo de permisos granulares).
 * Conforme a CA-05.2, RF-05 y DDL canónico de V1__init_identity_schema.sql.
 */
@Entity
@Table(name = "permiso")
public class Permiso {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_permiso")
    private Integer idPermiso;

    @Column(name = "codigo_permiso", nullable = false, unique = true, length = 100)
    private String codigoPermiso;

    @Column(name = "descripcion", length = 255)
    private String descripcion;

    @Column(name = "modulo", nullable = false, length = 50)
    private String modulo;

    @OneToMany(mappedBy = "permiso", fetch = FetchType.LAZY)
    private Set<RolPermiso> rolPermisos = new HashSet<>();

    public Permiso() {
    }

    public Permiso(String codigoPermiso, String descripcion, String modulo) {
        this.codigoPermiso = codigoPermiso;
        this.descripcion = descripcion;
        this.modulo = modulo;
    }

    public Integer getIdPermiso() {
        return idPermiso;
    }

    public void setIdPermiso(Integer idPermiso) {
        this.idPermiso = idPermiso;
    }

    public String getCodigoPermiso() {
        return codigoPermiso;
    }

    public void setCodigoPermiso(String codigoPermiso) {
        this.codigoPermiso = codigoPermiso;
    }

    public String getDescripcion() {
        return descripcion;
    }

    public void setDescripcion(String descripcion) {
        this.descripcion = descripcion;
    }

    public String getModulo() {
        return modulo;
    }

    public void setModulo(String modulo) {
        this.modulo = modulo;
    }

    public Set<RolPermiso> getRolPermisos() {
        return rolPermisos;
    }

    public void setRolPermisos(Set<RolPermiso> rolPermisos) {
        this.rolPermisos = rolPermisos;
    }

    public Set<Rol> getRoles() {
        return rolPermisos.stream()
                .map(RolPermiso::getRol)
                .collect(Collectors.toSet());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Permiso permiso)) return false;
        return Objects.equals(codigoPermiso, permiso.codigoPermiso);
    }

    @Override
    public int hashCode() {
        return Objects.hash(codigoPermiso);
    }

    @Override
    public String toString() {
        return "Permiso{" +
                "idPermiso=" + idPermiso +
                ", codigoPermiso='" + codigoPermiso + '\'' +
                ", modulo='" + modulo + '\'' +
                '}';
    }
}

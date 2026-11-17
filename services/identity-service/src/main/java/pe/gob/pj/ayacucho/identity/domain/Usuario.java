package pe.gob.pj.ayacucho.identity.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Entidad JPA para la tabla 'usuario' (Usuarios internos del sistema judicial).
 * Conforme a CA-04.1, CA-04.2, CA-04.3, DT-04, DT-06, DT-09, DT-13 y DDL de V1.
 * <p>
 * Reglas de diseño aplicadas:
 * - Nombres canónicos: 'nombres' y 'apellidos' separados (sin fusión).
 * - Sin campo DNI (OBS-02).
 * - Sin campo tipo_usuario (DT-13).
 * - Sin campos intentos_fallidos ni bloqueado_hasta (OBS-04).
 */
@Entity
@Table(name = "usuario")
public class Usuario {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id_usuario", updatable = false, nullable = false)
    private UUID idUsuario;

    @Column(name = "nombres", nullable = false, length = 100)
    private String nombres;

    @Column(name = "apellidos", nullable = false, length = 100)
    private String apellidos;

    @Column(name = "username", nullable = false, unique = true, length = 50)
    private String username;

    @Column(name = "correo", nullable = false, unique = true, length = 150)
    private String correo;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(name = "estado", nullable = false)
    private boolean estado = true;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    @Column(name = "actualizado_en", nullable = false)
    private Instant actualizadoEn;

    @OneToMany(mappedBy = "usuario", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private Set<UsuarioRol> usuarioRoles = new HashSet<>();

    @OneToMany(mappedBy = "usuario", cascade = {CascadeType.PERSIST, CascadeType.MERGE}, fetch = FetchType.LAZY)
    private Set<RefreshToken> refreshTokens = new HashSet<>();

    public Usuario() {
    }

    public Usuario(String nombres, String apellidos, String username, String correo, String passwordHash) {
        this.nombres = nombres;
        this.apellidos = apellidos;
        this.username = username;
        this.correo = correo;
        this.passwordHash = passwordHash;
        this.estado = true;
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (this.creadoEn == null) {
            this.creadoEn = now;
        }
        if (this.actualizadoEn == null) {
            this.actualizadoEn = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.actualizadoEn = Instant.now();
    }

    public UUID getIdUsuario() {
        return idUsuario;
    }

    public void setIdUsuario(UUID idUsuario) {
        this.idUsuario = idUsuario;
    }

    public String getNombres() {
        return nombres;
    }

    public void setNombres(String nombres) {
        this.nombres = nombres;
    }

    public String getApellidos() {
        return apellidos;
    }

    public void setApellidos(String apellidos) {
        this.apellidos = apellidos;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getCorreo() {
        return correo;
    }

    public void setCorreo(String correo) {
        this.correo = correo;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public boolean isEstado() {
        return estado;
    }

    public void setEstado(boolean estado) {
        this.estado = estado;
    }

    public Instant getCreadoEn() {
        return creadoEn;
    }

    public void setCreadoEn(Instant creadoEn) {
        this.creadoEn = creadoEn;
    }

    public Instant getActualizadoEn() {
        return actualizadoEn;
    }

    public void setActualizadoEn(Instant actualizadoEn) {
        this.actualizadoEn = actualizadoEn;
    }

    public Set<UsuarioRol> getUsuarioRoles() {
        return usuarioRoles;
    }

    public void setUsuarioRoles(Set<UsuarioRol> usuarioRoles) {
        this.usuarioRoles = usuarioRoles;
    }

    public Set<Rol> getRoles() {
        return usuarioRoles.stream()
                .map(UsuarioRol::getRol)
                .collect(Collectors.toSet());
    }

    public void addRol(Rol rol, UUID asignadoPor) {
        UsuarioRol usuarioRol = new UsuarioRol(this, rol, asignadoPor);
        this.usuarioRoles.add(usuarioRol);
        rol.getUsuarioRoles().add(usuarioRol);
    }

    public void addRol(Rol rol) {
        addRol(rol, null);
    }

    public void removeRol(Rol rol) {
        UsuarioRol toRemove = null;
        for (UsuarioRol ur : this.usuarioRoles) {
            if (ur.getRol() != null && ur.getRol().equals(rol)) {
                toRemove = ur;
                break;
            }
        }
        if (toRemove != null) {
            this.usuarioRoles.remove(toRemove);
            rol.getUsuarioRoles().remove(toRemove);
            toRemove.setUsuario(null);
            toRemove.setRol(null);
        }
    }

    public Set<RefreshToken> getRefreshTokens() {
        return refreshTokens;
    }

    public void setRefreshTokens(Set<RefreshToken> refreshTokens) {
        this.refreshTokens = refreshTokens;
    }

    public void addRefreshToken(RefreshToken token) {
        this.refreshTokens.add(token);
        token.setUsuario(this);
    }

    public void removeRefreshToken(RefreshToken token) {
        this.refreshTokens.remove(token);
        token.setUsuario(null);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Usuario usuario)) return false;
        return Objects.equals(username, usuario.username);
    }

    @Override
    public int hashCode() {
        return Objects.hash(username);
    }

    @Override
    public String toString() {
        return "Usuario{" +
                "idUsuario=" + idUsuario +
                ", username='" + username + '\'' +
                ", correo='" + correo + '\'' +
                ", estado=" + estado +
                '}';
    }
}

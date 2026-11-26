package pe.gob.pj.ayacucho.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Entidad JPA para la tabla {@code password_reset_token} introducida en Flyway V7 (RF-04).
 * <p>
 * Almacena exclusivamente el hash SHA-256 (64 hex chars) de tokens efímeros de un solo uso
 * con expiración acotada, jamás el token en texto plano.
 */
@Entity
@Table(name = "password_reset_token")
public class PasswordResetToken {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id_reset_token", updatable = false, nullable = false)
    private UUID idResetToken;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_usuario", nullable = false)
    private Usuario usuario;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expira_en", nullable = false)
    private Instant expiraEn;

    @Column(name = "usado", nullable = false)
    private boolean usado = false;

    @Column(name = "revocado", nullable = false)
    private boolean revocado = false;

    @Column(name = "ip_solicitud", length = 45)
    private String ipSolicitud;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    @Column(name = "usado_en")
    private Instant usadoEn;

    public PasswordResetToken() {
    }

    public PasswordResetToken(Usuario usuario, String tokenHash, Instant expiraEn, String ipSolicitud) {
        this.usuario = usuario;
        this.tokenHash = tokenHash;
        this.expiraEn = expiraEn;
        this.ipSolicitud = ipSolicitud;
        this.usado = false;
        this.revocado = false;
    }

    @PrePersist
    protected void onCreate() {
        if (this.creadoEn == null) {
            this.creadoEn = Instant.now();
        }
    }

    public UUID getIdResetToken() {
        return idResetToken;
    }

    public Usuario getUsuario() {
        return usuario;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public Instant getExpiraEn() {
        return expiraEn;
    }

    public boolean isUsado() {
        return usado;
    }

    public void setUsado(boolean usado) {
        this.usado = usado;
    }

    public boolean isRevocado() {
        return revocado;
    }

    public void setRevocado(boolean revocado) {
        this.revocado = revocado;
    }

    public String getIpSolicitud() {
        return ipSolicitud;
    }

    public Instant getCreadoEn() {
        return creadoEn;
    }

    public Instant getUsadoEn() {
        return usadoEn;
    }

    public void setUsadoEn(Instant usadoEn) {
        this.usadoEn = usadoEn;
    }
}

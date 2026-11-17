package pe.gob.pj.ayacucho.identity.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA para la tabla 'refresh_token' (Persistencia primaria de sesiones y control de rotación).
 * Conforme a DT-07, RNF-SEC-04 y DDL canónico de V1__init_identity_schema.sql.
 */
@Entity
@Table(name = "refresh_token")
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id_refresh_token", updatable = false, nullable = false)
    private UUID idRefreshToken;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_usuario", nullable = false)
    private Usuario usuario;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expira_en", nullable = false)
    private Instant expiraEn;

    @Column(name = "revocado", nullable = false)
    private boolean revocado = false;

    @Column(name = "reemplazado_por")
    private UUID reemplazadoPor;

    @Column(name = "creado_por_ip", length = 45)
    private String creadoPorIp;

    @Column(name = "user_agent", length = 255)
    private String userAgent;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    public RefreshToken() {
    }

    public RefreshToken(Usuario usuario, String tokenHash, Instant expiraEn, String creadoPorIp, String userAgent) {
        this.usuario = usuario;
        this.tokenHash = tokenHash;
        this.expiraEn = expiraEn;
        this.creadoPorIp = creadoPorIp;
        this.userAgent = userAgent;
        this.revocado = false;
    }

    @PrePersist
    protected void onCreate() {
        if (this.creadoEn == null) {
            this.creadoEn = Instant.now();
        }
    }

    public UUID getIdRefreshToken() {
        return idRefreshToken;
    }

    public void setIdRefreshToken(UUID idRefreshToken) {
        this.idRefreshToken = idRefreshToken;
    }

    public Usuario getUsuario() {
        return usuario;
    }

    public void setUsuario(Usuario usuario) {
        this.usuario = usuario;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public void setTokenHash(String tokenHash) {
        this.tokenHash = tokenHash;
    }

    public Instant getExpiraEn() {
        return expiraEn;
    }

    public void setExpiraEn(Instant expiraEn) {
        this.expiraEn = expiraEn;
    }

    public boolean isRevocado() {
        return revocado;
    }

    public void setRevocado(boolean revocado) {
        this.revocado = revocado;
    }

    public UUID getReemplazadoPor() {
        return reemplazadoPor;
    }

    public void setReemplazadoPor(UUID reemplazadoPor) {
        this.reemplazadoPor = reemplazadoPor;
    }

    public String getCreadoPorIp() {
        return creadoPorIp;
    }

    public void setCreadoPorIp(String creadoPorIp) {
        this.creadoPorIp = creadoPorIp;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public Instant getCreadoEn() {
        return creadoEn;
    }

    public void setCreadoEn(Instant creadoEn) {
        this.creadoEn = creadoEn;
    }

    public boolean isExpirado() {
        return Instant.now().isAfter(this.expiraEn);
    }

    public boolean isActivo() {
        return !this.revocado && !isExpirado();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RefreshToken that)) return false;
        return Objects.equals(tokenHash, that.tokenHash);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tokenHash);
    }

    @Override
    public String toString() {
        return "RefreshToken{" +
                "idRefreshToken=" + idRefreshToken +
                ", tokenHash='" + tokenHash + '\'' +
                ", expiraEn=" + expiraEn +
                ", revocado=" + revocado +
                '}';
    }
}

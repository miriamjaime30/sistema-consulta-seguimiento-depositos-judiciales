package pe.gob.pj.ayacucho.judicial.report.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad inmutable de auditoría para el registro de solicitudes de generación y descarga
 * de reportes informativos PDF.
 */
@Entity
@Table(name = "auditoria_reporte_descarga")
public class AuditoriaReporteDescarga {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "id_usuario", nullable = false)
    private UUID idUsuario;

    @Column(name = "tipo_reporte", nullable = false, length = 60)
    private String tipoReporte;

    @Column(name = "sha256_hash", length = 64)
    private String sha256Hash;

    @Column(name = "resultado", nullable = false, length = 30)
    private String resultado;

    @Column(name = "total_registros", nullable = false)
    private Integer totalRegistros = 0;

    @Column(name = "id_expediente")
    private Long idExpediente;

    @Column(name = "fecha_descarga", nullable = false, updatable = false)
    private Instant fechaDescarga = Instant.now();

    @Column(name = "direccion_ip", length = 45)
    private String direccionIp;

    @Column(name = "user_agent", length = 255)
    private String userAgent;

    public AuditoriaReporteDescarga() {
    }

    public AuditoriaReporteDescarga(UUID idUsuario,
                                   String tipoReporte,
                                   String sha256Hash,
                                   String resultado,
                                   Integer totalRegistros,
                                   Long idExpediente,
                                   String direccionIp,
                                   String userAgent) {
        this.idUsuario = Objects.requireNonNull(idUsuario, "idUsuario no puede ser nulo");
        this.tipoReporte = Objects.requireNonNull(tipoReporte, "tipoReporte no puede ser nulo");
        this.resultado = Objects.requireNonNull(resultado, "resultado no puede ser nulo");
        if (("EXITOSO".equals(resultado) || "SIN_DATOS".equals(resultado)) && sha256Hash == null) {
            throw new IllegalArgumentException("Un PDF completado requiere su hash SHA-256");
        }
        if (sha256Hash != null && !sha256Hash.matches("^[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("El hash del PDF debe ser SHA-256 hexadecimal en minúsculas");
        }
        this.sha256Hash = sha256Hash;
        this.totalRegistros = totalRegistros != null ? totalRegistros : 0;
        this.idExpediente = idExpediente;
        this.fechaDescarga = Instant.now();
        this.direccionIp = direccionIp;
        this.userAgent = userAgent;
    }

    public Long getId() {
        return id;
    }

    public UUID getIdUsuario() {
        return idUsuario;
    }

    public String getTipoReporte() {
        return tipoReporte;
    }

    public String getSha256Hash() {
        return sha256Hash;
    }

    public String getResultado() {
        return resultado;
    }

    public Integer getTotalRegistros() {
        return totalRegistros;
    }

    public Long getIdExpediente() {
        return idExpediente;
    }

    public Instant getFechaDescarga() {
        return fechaDescarga;
    }

    public String getDireccionIp() {
        return direccionIp;
    }

    public String getUserAgent() {
        return userAgent;
    }
}

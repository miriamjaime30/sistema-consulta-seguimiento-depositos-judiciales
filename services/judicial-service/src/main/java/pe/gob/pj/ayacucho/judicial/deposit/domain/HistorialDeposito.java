package pe.gob.pj.ayacucho.judicial.deposit.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA para la tabla 'historial_deposito'.
 * Bitácora inmutable de transiciones de estado de los depósitos judiciales.
 * Todos los registros son append-only y no admiten modificación ni borrado por la aplicación.
 */
@Entity
@Table(name = "historial_deposito")
public class HistorialDeposito {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_historial", updatable = false, nullable = false)
    private Long idHistorial;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_deposito", nullable = false, updatable = false)
    private DepositoJudicial deposito;

    @Column(name = "id_usuario", nullable = false, updatable = false)
    private UUID idUsuario;

    @Column(name = "id_solicitud_cambio", updatable = false)
    private Long idSolicitudCambio;

    @Column(name = "estado_anterior", length = 40, updatable = false)
    private String estadoAnterior;

    @Column(name = "estado_nuevo", nullable = false, length = 40, updatable = false)
    private String estadoNuevo;

    @Column(name = "fecha_cambio", nullable = false, updatable = false)
    private Instant fechaCambio;

    @Column(name = "observacion", columnDefinition = "TEXT", updatable = false)
    private String observacion;

    public HistorialDeposito() {
    }

    public HistorialDeposito(Long idHistorial, DepositoJudicial deposito, UUID idUsuario, Long idSolicitudCambio,
                             String estadoAnterior, String estadoNuevo, Instant fechaCambio, String observacion) {
        this.idHistorial = idHistorial;
        this.deposito = deposito;
        this.idUsuario = idUsuario;
        this.idSolicitudCambio = idSolicitudCambio;
        this.estadoAnterior = estadoAnterior;
        this.estadoNuevo = estadoNuevo;
        this.fechaCambio = fechaCambio;
        this.observacion = observacion;
    }

    @PrePersist
    public void prePersist() {
        if (this.fechaCambio == null) {
            this.fechaCambio = Instant.now();
        }
    }

    public Long getIdHistorial() { return idHistorial; }
    public void setIdHistorial(Long idHistorial) { this.idHistorial = idHistorial; }
    public DepositoJudicial getDeposito() { return deposito; }
    public void setDeposito(DepositoJudicial deposito) { this.deposito = deposito; }
    public UUID getIdUsuario() { return idUsuario; }
    public void setIdUsuario(UUID idUsuario) { this.idUsuario = idUsuario; }
    public Long getIdSolicitudCambio() { return idSolicitudCambio; }
    public void setIdSolicitudCambio(Long idSolicitudCambio) { this.idSolicitudCambio = idSolicitudCambio; }
    public String getEstadoAnterior() { return estadoAnterior; }
    public void setEstadoAnterior(String estadoAnterior) { this.estadoAnterior = estadoAnterior; }
    public String getEstadoNuevo() { return estadoNuevo; }
    public void setEstadoNuevo(String estadoNuevo) { this.estadoNuevo = estadoNuevo; }
    public Instant getFechaCambio() { return fechaCambio; }
    public void setFechaCambio(Instant fechaCambio) { this.fechaCambio = fechaCambio; }
    public String getObservacion() { return observacion; }
    public void setObservacion(String observacion) { this.observacion = observacion; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private Long idHistorial;
        private DepositoJudicial deposito;
        private UUID idUsuario;
        private Long idSolicitudCambio;
        private String estadoAnterior;
        private String estadoNuevo;
        private Instant fechaCambio;
        private String observacion;

        public Builder idHistorial(Long idHistorial) { this.idHistorial = idHistorial; return this; }
        public Builder deposito(DepositoJudicial deposito) { this.deposito = deposito; return this; }
        public Builder idUsuario(UUID idUsuario) { this.idUsuario = idUsuario; return this; }
        public Builder idSolicitudCambio(Long idSolicitudCambio) { this.idSolicitudCambio = idSolicitudCambio; return this; }
        public Builder estadoAnterior(String estadoAnterior) { this.estadoAnterior = estadoAnterior; return this; }
        public Builder estadoNuevo(String estadoNuevo) { this.estadoNuevo = estadoNuevo; return this; }
        public Builder fechaCambio(Instant fechaCambio) { this.fechaCambio = fechaCambio; return this; }
        public Builder observacion(String observacion) { this.observacion = observacion; return this; }

        public HistorialDeposito build() {
            return new HistorialDeposito(idHistorial, deposito, idUsuario, idSolicitudCambio, estadoAnterior, estadoNuevo, fechaCambio, observacion);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        HistorialDeposito that = (HistorialDeposito) o;
        return Objects.equals(idHistorial, that.idHistorial);
    }

    @Override
    public int hashCode() {
        return Objects.hash(idHistorial);
    }
}

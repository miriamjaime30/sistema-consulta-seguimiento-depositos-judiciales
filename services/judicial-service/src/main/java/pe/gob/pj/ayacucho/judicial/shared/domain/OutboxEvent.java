package pe.gob.pj.ayacucho.judicial.shared.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA para la tabla 'outbox_event'.
 * Implementa el patrón Transactional Outbox para publicación asíncrona confiable hacia RabbitMQ.
 * Diseñado con leasing atómico, control de workers zombies mediante fencing tokens y techo de reintentos (R11).
 *
 * <p><b>TASK-JUD-SHARED-01:</b> Incorpora soporte de versionado de contratos ({@code eventVersion})
 * y versionado monotónico de agregados ({@code aggregateVersion}).
 *
 * <p><b>Semántica de compatibilidad histórica:</b>
 * <ul>
 *   <li>Eventos preexistentes: {@code eventVersion = "1.0"}, {@code aggregateVersion = 1} (valor de transición).
 *   <li>Eventos nuevos v2: {@code eventVersion = "2.0"}, {@code aggregateVersion >= 1} (versión real de negocio).
 * </ul>
 * Los consumidores DEBEN discriminar por {@code eventVersion} antes de aplicar guardias monotónicas.
 */
@Entity
@Table(name = "outbox_event")
public class OutboxEvent {

    /** Versión de contrato de eventos v1 históricos (payload mínimo). */
    public static final String EVENT_VERSION_V1 = "1.0";

    /** Versión de contrato de eventos v2 con ECST (estado completo del agregado). */
    public static final String EVENT_VERSION_V2 = "2.0";

    @Id
    @Column(name = "id_evento", updatable = false, nullable = false)
    private UUID idEvento;

    @Column(name = "tipo_evento", nullable = false, length = 100, updatable = false)
    private String tipoEvento;

    @Column(name = "correlation_id", nullable = false, updatable = false)
    private UUID correlationId;

    @Column(name = "agregado_tipo", nullable = false, length = 50, updatable = false)
    private String agregadoTipo;

    @Column(name = "agregado_id", nullable = false, length = 100, updatable = false)
    private String agregadoId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, updatable = false)
    private String payload;

    /**
     * Versión del contrato de payload JSON.
     * <ul>
     *   <li>{@code "1.0"}: Eventos históricos con payload mínimo. No garantiza ECST.
     *   <li>{@code "2.0"}: Eventos con estado consolidado completo del agregado (ECST).
     * </ul>
     * Valor por defecto: {@code "1.0"} para compatibilidad histórica.
     */
    @Column(name = "event_version", nullable = false, length = 10, updatable = false)
    private String eventVersion;

    /**
     * Versión monotónica del agregado de negocio en el momento de la mutación.
     * <p><b>Semántica:</b>
     * <ul>
     *   <li>En eventos con {@code eventVersion = "1.0"}: valor de transición (1 por defecto).
     *       NO representa una versión de ciclo de vida verificada.
     *   <li>En eventos con {@code eventVersion = "2.0"}: versión real e incremental del agregado.
     *       Debe ser mayor o igual a 1 y estrictamente monotónica dentro del mismo {@code agregadoId}.
     * </ul>
     */
    @Column(name = "aggregate_version", nullable = false, updatable = false)
    private long aggregateVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "estado_publicacion", nullable = false, length = 20)
    private EstadoPublicacion estadoPublicacion;

    @Column(name = "reintentos", nullable = false)
    private int reintentos;

    @Column(name = "max_reintentos", nullable = false)
    private int maxReintentos;

    @Column(name = "proximo_intento_en")
    private Instant proximoIntentoEn;

    @Column(name = "bloqueado_hasta")
    private Instant bloqueadoHasta;

    @Column(name = "token_lease")
    private UUID tokenLease;

    @Column(name = "reservado_por", length = 100)
    private String reservadoPor;

    @Column(name = "ultimo_error", columnDefinition = "TEXT")
    private String ultimoError;

    @Column(name = "creado_en", nullable = false, updatable = false)
    private Instant creadoEn;

    @Column(name = "publicado_en")
    private Instant publicadoEn;

    public OutboxEvent() {
    }

    public OutboxEvent(UUID idEvento, String tipoEvento, UUID correlationId, String agregadoTipo, String agregadoId,
                       String payload, String eventVersion, long aggregateVersion,
                       EstadoPublicacion estadoPublicacion, int reintentos, int maxReintentos,
                       Instant proximoIntentoEn, Instant bloqueadoHasta, UUID tokenLease, String reservadoPor,
                       String ultimoError, Instant creadoEn, Instant publicadoEn) {
        this.idEvento = idEvento;
        this.tipoEvento = tipoEvento;
        this.correlationId = correlationId;
        this.agregadoTipo = agregadoTipo;
        this.agregadoId = agregadoId;
        this.payload = payload;
        this.eventVersion = eventVersion;
        this.aggregateVersion = aggregateVersion;
        this.estadoPublicacion = estadoPublicacion;
        this.reintentos = reintentos;
        this.maxReintentos = maxReintentos;
        this.proximoIntentoEn = proximoIntentoEn;
        this.bloqueadoHasta = bloqueadoHasta;
        this.tokenLease = tokenLease;
        this.reservadoPor = reservadoPor;
        this.ultimoError = ultimoError;
        this.creadoEn = creadoEn;
        this.publicadoEn = publicadoEn;
    }

    @PrePersist
    public void prePersist() {
        if (this.idEvento == null) {
            this.idEvento = UUID.randomUUID();
        }
        if (this.correlationId == null) {
            this.correlationId = UUID.randomUUID();
        }
        if (this.creadoEn == null) {
            this.creadoEn = Instant.now();
        }
        if (this.estadoPublicacion == null) {
            this.estadoPublicacion = EstadoPublicacion.PENDIENTE;
        }
        if (this.maxReintentos <= 0) {
            this.maxReintentos = 5;
        }
        if (this.eventVersion == null || this.eventVersion.isBlank()) {
            this.eventVersion = EVENT_VERSION_V1;
        }
        if (this.aggregateVersion <= 0) {
            this.aggregateVersion = 1L;
        }
    }

    /**
     * Valida las invariantes estructurales de la tupla (R11).
     */
    public boolean cumpleInvariantesEstructurales() {
        if (reintentos < 0 || maxReintentos < 1 || reintentos > maxReintentos) {
            return false;
        }
        return switch (estadoPublicacion) {
            case PENDIENTE -> tokenLease == null && reservadoPor == null && bloqueadoHasta == null && proximoIntentoEn != null;
            case EN_PROCESO -> tokenLease != null && reservadoPor != null && bloqueadoHasta != null && proximoIntentoEn == null;
            case PUBLICADO -> tokenLease == null && reservadoPor == null && bloqueadoHasta == null && proximoIntentoEn == null && publicadoEn != null;
            case FALLIDO -> tokenLease == null && reservadoPor == null && bloqueadoHasta == null && proximoIntentoEn == null && ultimoError != null && reintentos >= maxReintentos;
        };
    }

    /**
     * Verifica si este evento utiliza el contrato de versión 2 (ECST completo).
     * Los consumidores deben usar este método para discriminar el tipo de adaptador a aplicar.
     */
    public boolean esEventoV2() {
        return EVENT_VERSION_V2.equals(this.eventVersion);
    }

    public UUID getIdEvento() { return idEvento; }
    public void setIdEvento(UUID idEvento) { this.idEvento = idEvento; }
    public String getTipoEvento() { return tipoEvento; }
    public void setTipoEvento(String tipoEvento) { this.tipoEvento = tipoEvento; }
    public UUID getCorrelationId() { return correlationId; }
    public void setCorrelationId(UUID correlationId) { this.correlationId = correlationId; }
    public String getAgregadoTipo() { return agregadoTipo; }
    public void setAgregadoTipo(String agregadoTipo) { this.agregadoTipo = agregadoTipo; }
    public String getAgregadoId() { return agregadoId; }
    public void setAgregadoId(String agregadoId) { this.agregadoId = agregadoId; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public String getEventVersion() { return eventVersion; }
    public void setEventVersion(String eventVersion) { this.eventVersion = eventVersion; }
    public long getAggregateVersion() { return aggregateVersion; }
    public void setAggregateVersion(long aggregateVersion) { this.aggregateVersion = aggregateVersion; }
    public EstadoPublicacion getEstadoPublicacion() { return estadoPublicacion; }
    public void setEstadoPublicacion(EstadoPublicacion estadoPublicacion) { this.estadoPublicacion = estadoPublicacion; }
    public int getReintentos() { return reintentos; }
    public void setReintentos(int reintentos) { this.reintentos = reintentos; }
    public int getMaxReintentos() { return maxReintentos; }
    public void setMaxReintentos(int maxReintentos) { this.maxReintentos = maxReintentos; }
    public Instant getProximoIntentoEn() { return proximoIntentoEn; }
    public void setProximoIntentoEn(Instant proximoIntentoEn) { this.proximoIntentoEn = proximoIntentoEn; }
    public Instant getBloqueadoHasta() { return bloqueadoHasta; }
    public void setBloqueadoHasta(Instant bloqueadoHasta) { this.bloqueadoHasta = bloqueadoHasta; }
    public UUID getTokenLease() { return tokenLease; }
    public void setTokenLease(UUID tokenLease) { this.tokenLease = tokenLease; }
    public String getReservadoPor() { return reservadoPor; }
    public void setReservadoPor(String reservadoPor) { this.reservadoPor = reservadoPor; }
    public String getUltimoError() { return ultimoError; }
    public void setUltimoError(String ultimoError) { this.ultimoError = ultimoError; }
    public Instant getCreadoEn() { return creadoEn; }
    public void setCreadoEn(Instant creadoEn) { this.creadoEn = creadoEn; }
    public Instant getPublicadoEn() { return publicadoEn; }
    public void setPublicadoEn(Instant publicadoEn) { this.publicadoEn = publicadoEn; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private UUID idEvento;
        private String tipoEvento;
        private UUID correlationId;
        private String agregadoTipo;
        private String agregadoId;
        private String payload;
        private String eventVersion = EVENT_VERSION_V1;
        private long aggregateVersion = 1L;
        private EstadoPublicacion estadoPublicacion;
        private int reintentos;
        private int maxReintentos = 5;
        private Instant proximoIntentoEn;
        private Instant bloqueadoHasta;
        private UUID tokenLease;
        private String reservadoPor;
        private String ultimoError;
        private Instant creadoEn;
        private Instant publicadoEn;

        public Builder idEvento(UUID idEvento) { this.idEvento = idEvento; return this; }
        public Builder tipoEvento(String tipoEvento) { this.tipoEvento = tipoEvento; return this; }
        public Builder correlationId(UUID correlationId) { this.correlationId = correlationId; return this; }
        public Builder agregadoTipo(String agregadoTipo) { this.agregadoTipo = agregadoTipo; return this; }
        public Builder agregadoId(String agregadoId) { this.agregadoId = agregadoId; return this; }
        public Builder payload(String payload) { this.payload = payload; return this; }
        public Builder eventVersion(String eventVersion) { this.eventVersion = eventVersion; return this; }
        public Builder aggregateVersion(long aggregateVersion) { this.aggregateVersion = aggregateVersion; return this; }
        public Builder estadoPublicacion(EstadoPublicacion estadoPublicacion) { this.estadoPublicacion = estadoPublicacion; return this; }
        public Builder reintentos(int reintentos) { this.reintentos = reintentos; return this; }
        public Builder maxReintentos(int maxReintentos) { this.maxReintentos = maxReintentos; return this; }
        public Builder proximoIntentoEn(Instant proximoIntentoEn) { this.proximoIntentoEn = proximoIntentoEn; return this; }
        public Builder bloqueadoHasta(Instant bloqueadoHasta) { this.bloqueadoHasta = bloqueadoHasta; return this; }
        public Builder tokenLease(UUID tokenLease) { this.tokenLease = tokenLease; return this; }
        public Builder reservadoPor(String reservadoPor) { this.reservadoPor = reservadoPor; return this; }
        public Builder ultimoError(String ultimoError) { this.ultimoError = ultimoError; return this; }
        public Builder creadoEn(Instant creadoEn) { this.creadoEn = creadoEn; return this; }
        public Builder publicadoEn(Instant publicadoEn) { this.publicadoEn = publicadoEn; return this; }

        public OutboxEvent build() {
            return new OutboxEvent(idEvento, tipoEvento, correlationId, agregadoTipo, agregadoId, payload,
                                   eventVersion, aggregateVersion, estadoPublicacion, reintentos, maxReintentos,
                                   proximoIntentoEn, bloqueadoHasta, tokenLease, reservadoPor,
                                   ultimoError, creadoEn, publicadoEn);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        OutboxEvent that = (OutboxEvent) o;
        return Objects.equals(idEvento, that.idEvento);
    }

    @Override
    public int hashCode() {
        return Objects.hash(idEvento);
    }
}

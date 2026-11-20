package pe.gob.pj.ayacucho.reports.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import pe.gob.pj.ayacucho.reports.AbstractPostgreSqlIntegrationTest;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseAcquisitionResult;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseFencingRepository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Integración de Leases y Fencing Tokens Monotónicos (PostgreSQL 16)")
class FencingAndLeaseIntegrationTest extends AbstractPostgreSqlIntegrationTest {

    private LeaseFencingRepository createRepositoryAsApp() {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setUrl(postgres.getJdbcUrl());
        ds.setUsername("reports_app");
        ds.setPassword("app_pass");
        return new LeaseFencingRepository(new JdbcTemplate(ds));
    }

    @Test
    @Order(1)
    @DisplayName("1. Adquisición inicial exitosa asigna fence_version=1 e intentos=1")
    void test01_adquisicionInicialExitosa() {
        LeaseFencingRepository repo = createRepositoryAsApp();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        LeaseAcquisitionResult result = repo.adquirirLease(eventId, 1L, now, "a".repeat(64), 60);

        assertThat(result.resultado()).isEqualTo("ADQUIRIDO");
        assertThat(result.fenceVersion()).isEqualTo(1L);
        assertThat(result.intentos()).isEqualTo(1);
        assertThat(result.estadoInbox()).isEqualTo("RESERVADO");
        assertThat(result.leaseToken()).isNotNull();
        assertThat(result.leaseExpiresAt()).isAfter(result.leasedAt());
    }

    @Test
    @Order(2)
    @DisplayName("2. Segunda adquisición de reserva vigente es rechazada (BLOQUEADO_ACTIVO)")
    void test02_segundaAdquisicionVigenteRechazada() {
        LeaseFencingRepository repo = createRepositoryAsApp();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        LeaseAcquisitionResult primerWorker = repo.adquirirLease(eventId, 2L, now, "b".repeat(64), 60);
        assertThat(primerWorker.isAdquirido()).isTrue();

        // Segundo worker intenta adquirir el mismo evento
        LeaseAcquisitionResult segundoWorker = repo.adquirirLease(eventId, 3L, now, "b".repeat(64), 60);
        assertThat(segundoWorker.isBloqueadoActivo()).isTrue();
        assertThat(segundoWorker.leaseToken()).isEqualTo(primerWorker.leaseToken());
        assertThat(segundoWorker.fenceVersion()).isEqualTo(primerWorker.fenceVersion());
    }

    @Test
    @Order(3)
    @DisplayName("3. Recuperación de lease expirado (> 30s tras vencimiento) incrementa fence_version monotónicamente")
    void test03_recuperacionLeaseExpirado() throws Exception {
        LeaseFencingRepository repo = createRepositoryAsApp();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime pastTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(5);

        // Crear una reserva con vencimiento en el pasado (> 30s transcurridos)
        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO reports.inbox_deduplicacion " +
                             "(event_id, id_recepcion, received_at, canonical_hash, estado_inbox, lease_token, fence_version, " +
                             "leased_at, lease_expires_at, intentos, first_received_at) " +
                             "VALUES (?, 10, ?, ?, 'RESERVADO', ?, 1, ?, ?, 1, ?)")) {
            ps.setObject(1, eventId);
            ps.setObject(2, pastTime);
            ps.setString(3, "c".repeat(64));
            ps.setObject(4, UUID.randomUUID());
            ps.setObject(5, pastTime);
            ps.setObject(6, pastTime.plusSeconds(30)); // Expiró hace más de 4 minutos
            ps.setObject(7, pastTime);
            ps.executeUpdate();
        }

        // Nuevo worker adquiere el evento expirado
        LeaseAcquisitionResult recovered = repo.adquirirLease(eventId, 11L, OffsetDateTime.now(ZoneOffset.UTC), "c".repeat(64), 60);

        assertThat(recovered.resultado()).isEqualTo("REANUDADO_RECUPERADO");
        assertThat(recovered.fenceVersion()).isEqualTo(2L); // Monotónico: 1 -> 2
        assertThat(recovered.intentos()).isEqualTo(2);      // Segundo intento
        assertThat(recovered.leaseToken()).isNotNull();
    }

    @Test
    @Order(4)
    @DisplayName("4. Transición con fencing válido actualiza el estado atómicamente")
    void test04_transicionConFencingValido() {
        LeaseFencingRepository repo = createRepositoryAsApp();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        LeaseAcquisitionResult lease = repo.adquirirLease(eventId, 20L, now, "d".repeat(64), 60);

        boolean transitionSuccess = repo.transicionarInbox(
                eventId,
                lease.leaseToken(),
                lease.fenceVersion(),
                "RESERVADO",
                "VALIDADO",
                "d".repeat(64)
        );

        assertThat(transitionSuccess).isTrue();
    }

    @Test
    @Order(5)
    @DisplayName("5. Transición con lease_token o fence_version obsoleto es rechazada (fencing)")
    void test05_transicionConFencingObsoletoRechazada() {
        LeaseFencingRepository repo = createRepositoryAsApp();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        LeaseAcquisitionResult lease = repo.adquirirLease(eventId, 21L, now, "e".repeat(64), 60);

        // Intento con token inventado/obsoleto
        boolean staleTokenSuccess = repo.transicionarInbox(
                eventId,
                UUID.randomUUID(), // Token incorrecto
                lease.fenceVersion(),
                "RESERVADO",
                "VALIDADO",
                "e".repeat(64)
        );
        assertThat(staleTokenSuccess).isFalse();

        // Intento con fence_version obsoleto
        boolean staleFenceSuccess = repo.transicionarInbox(
                eventId,
                lease.leaseToken(),
                lease.fenceVersion() + 10, // Versión no coincidente
                "RESERVADO",
                "VALIDADO",
                "e".repeat(64)
        );
        assertThat(staleFenceSuccess).isFalse();
    }

    @Test
    @Order(6)
    @DisplayName("6. Transición a estado no permitido es rechazada por control de flujo")
    void test06_transicionInvalidaRechazada() {
        LeaseFencingRepository repo = createRepositoryAsApp();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        LeaseAcquisitionResult lease = repo.adquirirLease(eventId, 22L, now, "f".repeat(64), 60);

        // Salto inválido directo de RESERVADO a PROCESADO sin pasar por VALIDADO / EN_PROCESO
        assertThatThrownBy(() -> repo.transicionarInbox(
                eventId,
                lease.leaseToken(),
                lease.fenceVersion(),
                "RESERVADO",
                "PROCESADO",
                "f".repeat(64)
        )).isInstanceOf(Exception.class)
                .hasMessageContaining("Transición inválida");
    }

    @Test
    @Order(7)
    @DisplayName("7. Confirmar evento con token válido marca PROCESADO")
    void test07_confirmarEventoValido() {
        LeaseFencingRepository repo = createRepositoryAsApp();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        LeaseAcquisitionResult lease = repo.adquirirLease(eventId, 23L, now, "0".repeat(64), 60);
        repo.transicionarInbox(eventId, lease.leaseToken(), lease.fenceVersion(), "RESERVADO", "VALIDADO", "0".repeat(64));
        repo.transicionarInbox(eventId, lease.leaseToken(), lease.fenceVersion(), "VALIDADO", "EN_PROCESO", "0".repeat(64));

        boolean confirmed = repo.confirmarEvento(eventId, lease.leaseToken(), lease.fenceVersion());
        assertThat(confirmed).isTrue();

        // Intento duplicado de confirmación debe devolver false
        boolean secondConfirm = repo.confirmarEvento(eventId, lease.leaseToken(), lease.fenceVersion());
        assertThat(secondConfirm).isFalse();
    }

    @Test
    @Order(8)
    @DisplayName("8. Exceso de límite de 5 intentos marca ANOMALO y bloquea reintentos")
    void test08_maxIntentosExcedido() throws Exception {
        LeaseFencingRepository repo = createRepositoryAsApp();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime pastTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(5);

        // Insertar un evento que ya alcanzó los 5 intentos y expiró
        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO reports.inbox_deduplicacion " +
                             "(event_id, id_recepcion, received_at, canonical_hash, estado_inbox, lease_token, fence_version, " +
                             "leased_at, lease_expires_at, intentos, first_received_at) " +
                             "VALUES (?, 30, ?, ?, 'RESERVADO', ?, 5, ?, ?, 5, ?)")) {
            ps.setObject(1, eventId);
            ps.setObject(2, pastTime);
            ps.setString(3, "1".repeat(64));
            ps.setObject(4, UUID.randomUUID());
            ps.setObject(5, pastTime);
            ps.setObject(6, pastTime.plusSeconds(30)); // Expirado hace > 4 min
            ps.setObject(7, pastTime);
            ps.executeUpdate();
        }

        LeaseAcquisitionResult result = repo.adquirirLease(eventId, 31L, OffsetDateTime.now(ZoneOffset.UTC), "1".repeat(64), 60);

        assertThat(result.resultado()).isEqualTo("MAX_INTENTOS_EXCEDIDO");
        assertThat(result.estadoInbox()).isEqualTo("ANOMALO");
    }

    @Test
    @Order(9)
    @DisplayName("9. Renovación de lease extiende la vigencia")
    void test09_renovacionLease() {
        LeaseFencingRepository repo = createRepositoryAsApp();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        LeaseAcquisitionResult lease = repo.adquirirLease(eventId, 40L, now, "2".repeat(64), 30);
        boolean renewed = repo.renovarLease(eventId, lease.leaseToken(), lease.fenceVersion(), 120);

        assertThat(renewed).isTrue();
    }
}

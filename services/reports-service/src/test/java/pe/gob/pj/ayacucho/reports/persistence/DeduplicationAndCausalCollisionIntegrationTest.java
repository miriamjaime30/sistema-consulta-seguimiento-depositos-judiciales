package pe.gob.pj.ayacucho.reports.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import pe.gob.pj.ayacucho.reports.AbstractPostgreSqlIntegrationTest;
import pe.gob.pj.ayacucho.reports.persistence.candidate.CandidateRegistrationResult;
import pe.gob.pj.ayacucho.reports.persistence.candidate.CandidateRepository;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseAcquisitionResult;
import pe.gob.pj.ayacucho.reports.persistence.fencing.LeaseFencingRepository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Deduplicación Global y Colisiones Causales (PostgreSQL 16)")
class DeduplicationAndCausalCollisionIntegrationTest extends AbstractPostgreSqlIntegrationTest {

    private LeaseFencingRepository createLeaseRepository() {
        DriverManagerDataSource ds = new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_app", "app_pass");
        return new LeaseFencingRepository(new JdbcTemplate(ds));
    }

    private CandidateRepository createCandidateRepository() {
        DriverManagerDataSource ds = new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_app", "app_pass");
        return new CandidateRepository(new JdbcTemplate(ds));
    }

    @Test
    @Order(1)
    @DisplayName("1. Caso A: Mismo event_id y mismo contenido es reconocido como DUPLICADO_EXACTO sin efectos colaterales")
    void test01_duplicadoExactoReconocido() {
        LeaseFencingRepository leaseRepo = createLeaseRepository();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String hash = "a".repeat(64);

        // Primer procesamiento completo
        LeaseAcquisitionResult first = leaseRepo.adquirirLease(eventId, 100L, now, hash, 60);
        assertThat(first.isAdquirido()).isTrue();
        leaseRepo.transicionarInbox(eventId, first.leaseToken(), first.fenceVersion(), "RESERVADO", "VALIDADO", hash);
        leaseRepo.transicionarInbox(eventId, first.leaseToken(), first.fenceVersion(), "VALIDADO", "EN_PROCESO", hash);
        leaseRepo.confirmarEvento(eventId, first.leaseToken(), first.fenceVersion());

        // Segunda recepción del mismo evento con el mismo hash
        LeaseAcquisitionResult dupe = leaseRepo.adquirirLease(eventId, 101L, now.plusSeconds(5), hash, 60);

        assertThat(dupe.isDuplicadoExacto()).isTrue();
        assertThat(dupe.fenceVersion()).isEqualTo(first.fenceVersion());
        assertThat(dupe.estadoInbox()).isEqualTo("PROCESADO");
    }

    @Test
    @Order(2)
    @DisplayName("2. Caso B: Mismo event_id con hash canónico divergente detecta COLISION_IDENTIDAD")
    void test02_colisionIdentidadDetectada() {
        LeaseFencingRepository leaseRepo = createLeaseRepository();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String hashOriginal = "b".repeat(64);
        String hashDivergente = "c".repeat(64);

        // Primer procesamiento
        LeaseAcquisitionResult first = leaseRepo.adquirirLease(eventId, 200L, now, hashOriginal, 60);
        assertThat(first.isAdquirido()).isTrue();
        leaseRepo.transicionarInbox(eventId, first.leaseToken(), first.fenceVersion(), "RESERVADO", "VALIDADO", hashOriginal);
        leaseRepo.confirmarEvento(eventId, first.leaseToken(), first.fenceVersion());

        // Recepción con mismo UUID pero payload/hash diferente
        LeaseAcquisitionResult collision = leaseRepo.adquirirLease(eventId, 201L, now.plusSeconds(10), hashDivergente, 60);

        assertThat(collision.isColisionIdentidad()).isTrue();
    }

    @Test
    @Order(3)
    @DisplayName("3. Colisión Causal: Dos eventos disputando (aggregate_type, aggregate_id, aggregate_version) detectan COLISION_CAUSAL")
    void test03_colisionCausalDetectadaSinOnConflictDoNothing() {
        CandidateRepository candRepo = createCandidateRepository();
        UUID event1 = UUID.randomUUID();
        UUID event2 = UUID.randomUUID();
        String aggType = "EXPEDIENTE";
        String aggId = "2026-EXP-CAUSAL-001";
        long version = 1L;

        // Registro del primer evento en la versión 1
        CandidateRegistrationResult res1 = candRepo.registrarCandidato(
                event1,
                aggType,
                aggId,
                version,
                "{\"resolucion\":\"auto_001\"}",
                "d".repeat(64),
                30
        );
        assertThat(res1.isRegistrado()).isTrue();
        assertThat(res1.idCandidato()).isPositive();

        // Intento de registrar un segundo evento diferente en la misma versión
        CandidateRegistrationResult res2 = candRepo.registrarCandidato(
                event2,
                aggType,
                aggId,
                version,
                "{\"resolucion\":\"auto_002_conflicto\"}",
                "e".repeat(64),
                38
        );

        assertThat(res2.isColisionCausal()).isTrue();
        assertThat(res2.idCandidato()).isEqualTo(res1.idCandidato());
    }

    @Test
    @Order(4)
    @DisplayName("4. Ambas recepciones de tramas son preservadas de forma inmutable en inbox_recepcion_amqp")
    void test04_evidenciasDeRecepcionPreservadas() throws Exception {
        LeaseFencingRepository leaseRepo = createLeaseRepository();
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        long idRec1 = leaseRepo.registrarRecepcion(
                now,
                eventId,
                "MENSAJE_TRAMA_ORIGINAL".getBytes(),
                "f".repeat(64),
                "{\"version\":1}",
                "CANONICAL_1".getBytes(),
                "1".repeat(64),
                true
        );

        long idRec2 = leaseRepo.registrarRecepcion(
                now.plusSeconds(2),
                eventId,
                "MENSAJE_TRAMA_COLISION".getBytes(),
                "0".repeat(64),
                "{\"version\":2}",
                "CANONICAL_2".getBytes(),
                "2".repeat(64),
                true
        );

        assertThat(idRec1).isPositive();
        assertThat(idRec2).isPositive();
        assertThat(idRec2).isGreaterThan(idRec1);

        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT count(*) as total FROM reports.inbox_recepcion_amqp WHERE event_id_declarado = ?")) {
            ps.setObject(1, eventId);
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt("total")).isEqualTo(2);
        }
    }
}

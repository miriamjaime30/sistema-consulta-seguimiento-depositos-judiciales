package pe.gob.pj.ayacucho.reports.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.reports.security.OperatorContextHolder;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Integración de EventIngestionService (PostgreSQL 16)")
class EventIngestionServiceIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("reports_test_db")
            .withUsername("postgres")
            .withPassword("postgres_test_pass");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) throws Exception {
        postgres.start();

        // Aprovisionamiento inicial de roles e infraestructura
        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement stmt = conn.createStatement()) {

            stmt.execute("DO $$\n" +
                    "BEGIN\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner') THEN\n" +
                    "        CREATE ROLE reports_owner NOLOGIN;\n" +
                    "    END IF;\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_migrator') THEN\n" +
                    "        CREATE ROLE reports_migrator WITH LOGIN PASSWORD 'migrator_pass' IN ROLE reports_owner;\n" +
                    "    END IF;\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_app') THEN\n" +
                    "        CREATE ROLE reports_app WITH LOGIN PASSWORD 'app_pass' NOCREATEDB;\n" +
                    "    END IF;\n" +
                    "END\n" +
                    "$$;\n" +
                    "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName() + " TO reports_owner;\n" +
                    "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName() + " TO reports_migrator;\n" +
                    "GRANT CONNECT ON DATABASE " + postgres.getDatabaseName() + " TO reports_app;\n" +
                    "CREATE SCHEMA IF NOT EXISTS reports AUTHORIZATION reports_owner;");
        }

        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "reports_app");
        registry.add("spring.datasource.password", () -> "app_pass");

        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.url", postgres::getJdbcUrl);
        registry.add("spring.flyway.user", () -> "reports_migrator");
        registry.add("spring.flyway.password", () -> "migrator_pass");
        registry.add("spring.flyway.schemas", () -> "reports");
    }

    @Autowired
    private EventIngestionService ingestionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        OperatorContextHolder.clear();
    }

    @AfterEach
    void tearDown() {
        OperatorContextHolder.clear();
    }

    @Test
    @Order(1)
    @DisplayName("1. Evento válido es procesado, registrado en candidato y confirmado")
    void test01_eventoValidoEsProcesado() {
        UUID eventId = UUID.randomUUID();
        String json = "{\"expedienteId\":\"EXP-001\",\"monto\":1500.50}";
        byte[] rawBytes = json.getBytes();

        IngestionResult result = ingestionService.ingerirEvento(
                rawBytes,
                eventId,
                "EXPEDIENTE",
                "EXP-001",
                1L,
                json,
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        assertThat(result.status()).isEqualTo("PROCESADO");
        assertThat(result.idRecepcion()).isPositive();
        assertThat(result.idCandidato()).isPositive();
    }

    @Test
    @Order(2)
    @DisplayName("2. Evento duplicado idéntico es reconocido como DUPLICADO_IGNORADO")
    void test02_duplicadoExactoEsIgnorado() {
        UUID eventId = UUID.randomUUID();
        String json = "{\"expedienteId\":\"EXP-DUPE\",\"monto\":200.00}";
        byte[] rawBytes = json.getBytes();

        IngestionResult r1 = ingestionService.ingerirEvento(
                rawBytes,
                eventId,
                "EXPEDIENTE",
                "EXP-DUPE",
                1L,
                json,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        assertThat(r1.status()).isEqualTo("PROCESADO");

        IngestionResult r2 = ingestionService.ingerirEvento(
                rawBytes,
                eventId,
                "EXPEDIENTE",
                "EXP-DUPE",
                1L,
                json,
                OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(2)
        );
        assertThat(r2.status()).isEqualTo("DUPLICADO_IGNORADO");
    }

    @Test
    @Order(3)
    @DisplayName("3. Colisión de identidad (mismo UUID, payload diferente) genera ANOMALIA_REGISTRADA")
    void test03_colisionIdentidadGeneraAnomalia() {
        UUID eventId = UUID.randomUUID();
        String json1 = "{\"data\":\"original\"}";
        String json2 = "{\"data\":\"modificado_colision\"}";

        IngestionResult r1 = ingestionService.ingerirEvento(
                json1.getBytes(),
                eventId,
                "EXPEDIENTE",
                "EXP-COL",
                1L,
                json1,
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        assertThat(r1.status()).isEqualTo("PROCESADO");

        IngestionResult r2 = ingestionService.ingerirEvento(
                json2.getBytes(),
                eventId,
                "EXPEDIENTE",
                "EXP-COL",
                1L,
                json2,
                OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(1)
        );

        assertThat(r2.status()).isEqualTo("ANOMALIA_REGISTRADA");
        assertThat(r2.idAnomalia()).isNotNull();
    }

    @Test
    @Order(4)
    @DisplayName("4. Colisión causal en versión de agregado genera ANOMALIA_REGISTRADA y no sobrescribe candidato")
    void test04_colisionCausalGeneraAnomalia() {
        UUID event1 = UUID.randomUUID();
        UUID event2 = UUID.randomUUID();
        String aggregateId = "EXP-CAUSAL-TEST";

        IngestionResult r1 = ingestionService.ingerirEvento(
                "{}".getBytes(),
                event1,
                "EXPEDIENTE",
                aggregateId,
                5L,
                "{\"n\":1}",
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        assertThat(r1.status()).isEqualTo("PROCESADO");

        IngestionResult r2 = ingestionService.ingerirEvento(
                "{}".getBytes(),
                event2,
                "EXPEDIENTE",
                aggregateId,
                5L, // Misma versión 5 en el mismo expediente
                "{\"n\":2}",
                OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(1)
        );

        assertThat(r2.status()).isEqualTo("ANOMALIA_REGISTRADA");
        assertThat(r2.detalle()).containsIgnoringCase("Colisión causal");
    }

    @Test
    @Order(5)
    @DisplayName("5. Trama sin event_id genera anomalía con event_id NULL y conserva bytes originales")
    void test05_tramaSinEventIdGeneraAnomaliaConBytes() {
        byte[] garbageBytes = "CORRUPT_PAYLOAD_NO_EVENT_ID".getBytes();

        IngestionResult result = ingestionService.ingerirEvento(
                garbageBytes,
                null, // Sin event_id
                null,
                null,
                null,
                null,
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        assertThat(result.status()).isEqualTo("ANOMALIA_REGISTRADA");
        assertThat(result.idAnomalia()).isNotNull();
    }

    @Test
    @Order(6)
    @DisplayName("6. Identidad de operador establecida en OperatorContextHolder se propaga a la anomalía")
    void test06_identidadOperadorSePropaga() throws Exception {
        UUID operatorId = UUID.randomUUID();
        OperatorContextHolder.setOperator(operatorId);

        byte[] badBytes = "OPERATOR_TEST_BAD".getBytes();
        IngestionResult result = ingestionService.ingerirEvento(
                badBytes,
                null,
                null,
                null,
                null,
                null,
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        assertThat(result.status()).isEqualTo("ANOMALIA_REGISTRADA");

        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
             java.sql.PreparedStatement ps = conn.prepareStatement("SELECT operador_id FROM reports.anomalia_evento WHERE id_anomalia = ?")) {
            ps.setLong(1, result.idAnomalia());
            java.sql.ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject("operador_id", UUID.class)).isEqualTo(operatorId);
        }
    }
}

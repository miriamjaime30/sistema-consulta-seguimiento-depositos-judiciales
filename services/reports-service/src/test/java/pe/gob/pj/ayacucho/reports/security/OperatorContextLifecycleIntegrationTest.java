package pe.gob.pj.ayacucho.reports.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.reports.service.EventIngestionService;
import pe.gob.pj.ayacucho.reports.service.IngestionResult;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas Obligatorias de Aislamiento y Ciclo de Vida de OperatorContextHolder (PostgreSQL 16)")
class OperatorContextLifecycleIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("reports_test_db")
            .withUsername("postgres")
            .withPassword("postgres_test_pass");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) throws Exception {
        postgres.start();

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

    @BeforeEach
    @AfterEach
    void tearDown() {
        OperatorContextHolder.clear();
    }

    private Connection createMigratorConnection() throws Exception {
        return DriverManager.getConnection(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass");
    }

    @Test
    @Order(1)
    @DisplayName("1. Una ejecución con operador A termina correctamente y el contexto anterior queda restaurado")
    void test01_ejecucionConOperadorTerminaCorrectamenteYContextoRestaurado() {
        assertThat(OperatorContextHolder.getOperator()).isNull();

        UUID operadorA = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        byte[] payload = "{\"resolucion\":\"auto_001\"}".getBytes();

        IngestionResult result = ingestionService.ingerirEvento(
                payload,
                eventId,
                "EXPEDIENTE",
                "EXP-001",
                1L,
                "{\"resolucion\":\"auto_001\"}",
                OffsetDateTime.now(ZoneOffset.UTC),
                operadorA
        );

        assertThat(result.status()).isEqualTo("PROCESADO");
        assertThat(OperatorContextHolder.getOperator()).isNull();
    }

    @Test
    @Order(2)
    @DisplayName("2. Una ejecución con operador A lanza una excepción y el contexto anterior queda restaurado")
    void test02_ejecucionConOperadorLanzaExcepcionYContextoRestaurado() {
        assertThat(OperatorContextHolder.getOperator()).isNull();

        UUID operadorA = UUID.randomUUID();

        assertThatThrownBy(() -> {
            OperatorContextHolder.withOperator(operadorA, () -> {
                assertThat(OperatorContextHolder.getOperator()).isEqualTo(operadorA);
                throw new IllegalStateException("Error inducido para prueba de excepción");
            });
        }).isInstanceOf(IllegalStateException.class).hasMessage("Error inducido para prueba de excepción");

        assertThat(OperatorContextHolder.getOperator()).isNull();
    }

    @Test
    @Order(3)
    @DisplayName("3. Una ejecución sin operador después de otra ejecución con operador A no hereda A")
    void test03_ejecucionSinOperadorDespuesDeOperadorANoHereda() throws Exception {
        UUID operadorA = UUID.randomUUID();
        byte[] badBytes1 = "MALFORMED_1".getBytes();

        // 1. Ejecución con operador A
        IngestionResult res1 = ingestionService.ingerirEvento(
                badBytes1,
                null,
                null,
                null,
                null,
                null,
                OffsetDateTime.now(ZoneOffset.UTC),
                operadorA
        );
        assertThat(res1.status()).isEqualTo("ANOMALIA_REGISTRADA");
        assertThat(OperatorContextHolder.getOperator()).isNull();

        // 2. Ejecución consecutiva en el mismo hilo sin operador
        byte[] badBytes2 = "MALFORMED_2".getBytes();
        IngestionResult res2 = ingestionService.ingerirEvento(
                badBytes2,
                null,
                null,
                null,
                null,
                null,
                OffsetDateTime.now(ZoneOffset.UTC),
                null
        );
        assertThat(res2.status()).isEqualTo("ANOMALIA_REGISTRADA");
        assertThat(OperatorContextHolder.getOperator()).isNull();

        // 3. Comprobación en base de datos
        try (Connection conn = createMigratorConnection();
             PreparedStatement ps1 = conn.prepareStatement("SELECT operador_id FROM reports.anomalia_evento WHERE id_anomalia = ?");
             PreparedStatement ps2 = conn.prepareStatement("SELECT operador_id FROM reports.anomalia_evento WHERE id_anomalia = ?")) {

            ps1.setLong(1, res1.idAnomalia());
            ResultSet rs1 = ps1.executeQuery();
            assertThat(rs1.next()).isTrue();
            assertThat(rs1.getObject("operador_id", UUID.class)).isEqualTo(operadorA);

            ps2.setLong(1, res2.idAnomalia());
            ResultSet rs2 = ps2.executeQuery();
            assertThat(rs2.next()).isTrue();
            assertThat(rs2.getObject("operador_id")).isNull();
        }
    }

    @Test
    @Order(4)
    @DisplayName("4. Dos ejecuciones consecutivas sobre el mismo hilo reutilizado no mezclan identidades")
    void test04_dosEjecucionesMismoHiloReutilizadoNoMezclanIdentidades() throws Exception {
        ExecutorService singleThread = Executors.newSingleThreadExecutor();

        UUID operadorA = UUID.randomUUID();
        UUID operadorB = UUID.randomUUID();

        // Tarea 1 en el hilo reutilizado: operador A
        Future<IngestionResult> f1 = singleThread.submit(() -> {
            assertThat(OperatorContextHolder.getOperator()).isNull();
            IngestionResult r = ingestionService.ingerirEvento(
                    "MALFORMED_TASK_1".getBytes(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    OffsetDateTime.now(ZoneOffset.UTC),
                    operadorA
            );
            assertThat(OperatorContextHolder.getOperator()).isNull();
            return r;
        });

        IngestionResult res1 = f1.get();

        // Tarea 2 en el MISMO hilo reutilizado: operador B
        Future<IngestionResult> f2 = singleThread.submit(() -> {
            assertThat(OperatorContextHolder.getOperator()).isNull();
            IngestionResult r = ingestionService.ingerirEvento(
                    "MALFORMED_TASK_2".getBytes(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    OffsetDateTime.now(ZoneOffset.UTC),
                    operadorB
            );
            assertThat(OperatorContextHolder.getOperator()).isNull();
            return r;
        });

        IngestionResult res2 = f2.get();

        // Tarea 3 en el MISMO hilo reutilizado: sin operador (null)
        Future<IngestionResult> f3 = singleThread.submit(() -> {
            assertThat(OperatorContextHolder.getOperator()).isNull();
            IngestionResult r = ingestionService.ingerirEvento(
                    "MALFORMED_TASK_3".getBytes(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    OffsetDateTime.now(ZoneOffset.UTC),
                    null
            );
            assertThat(OperatorContextHolder.getOperator()).isNull();
            return r;
        });

        IngestionResult res3 = f3.get();
        singleThread.shutdown();

        // Verificar en base de datos que ninguna anomalía heredó indebidamente la identidad anterior
        try (Connection conn = createMigratorConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT operador_id FROM reports.anomalia_evento WHERE id_anomalia = ?")) {

            ps.setLong(1, res1.idAnomalia());
            ResultSet rs1 = ps.executeQuery();
            assertThat(rs1.next()).isTrue();
            assertThat(rs1.getObject("operador_id", UUID.class)).isEqualTo(operadorA);

            ps.setLong(1, res2.idAnomalia());
            ResultSet rs2 = ps.executeQuery();
            assertThat(rs2.next()).isTrue();
            assertThat(rs2.getObject("operador_id", UUID.class)).isEqualTo(operadorB);

            ps.setLong(1, res3.idAnomalia());
            ResultSet rs3 = ps.executeQuery();
            assertThat(rs3.next()).isTrue();
            assertThat(rs3.getObject("operador_id")).isNull();
        }
    }

    @Test
    @Order(5)
    @DisplayName("5. El contexto anterior se restaura correctamente cuando existe un contexto anidado")
    void test05_contextoAnidadoRestauraContextoPrevio() {
        UUID operadorOuter = UUID.randomUUID();
        UUID operadorInner = UUID.randomUUID();

        OperatorContextHolder.setOperator(operadorOuter);
        assertThat(OperatorContextHolder.getOperator()).isEqualTo(operadorOuter);

        // Ingesta interna con operadorInner
        IngestionResult res = ingestionService.ingerirEvento(
                "{\"resolucion\":\"auto_nested\"}".getBytes(),
                UUID.randomUUID(),
                "EXPEDIENTE",
                "EXP-NESTED",
                1L,
                "{\"resolucion\":\"auto_nested\"}",
                OffsetDateTime.now(ZoneOffset.UTC),
                operadorInner
        );

        assertThat(res.status()).isEqualTo("PROCESADO");

        // Al finalizar la ejecución anidada, el contexto exterior operadorOuter debe estar intacto
        assertThat(OperatorContextHolder.getOperator()).isEqualTo(operadorOuter);

        OperatorContextHolder.clear();
        assertThat(OperatorContextHolder.getOperator()).isNull();
    }

    @Test
    @Order(6)
    @DisplayName("6. La persistencia REQUIRES_NEW continúa recibiendo explícitamente el UUID esperado")
    void test06_persistenciaRequiresNewRecibeUuidEsperado() throws Exception {
        UUID expectedOp = UUID.randomUUID();
        byte[] badBytes = "MALFORMED_REQUIRES_NEW_TEST".getBytes();

        IngestionResult res = ingestionService.ingerirEvento(
                badBytes,
                null,
                null,
                null,
                null,
                null,
                OffsetDateTime.now(ZoneOffset.UTC),
                expectedOp
        );

        assertThat(res.status()).isEqualTo("ANOMALIA_REGISTRADA");

        try (Connection conn = createMigratorConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT operador_id FROM reports.anomalia_evento WHERE id_anomalia = ?")) {
            ps.setLong(1, res.idAnomalia());
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject("operador_id", UUID.class)).isEqualTo(expectedOp);
        }
    }

    @Test
    @Order(7)
    @DisplayName("7. La ausencia de operador continúa admitiéndose como NULL para eventos automáticos")
    void test07_ausenciaDeOperadorSeRegistraComoNull() throws Exception {
        byte[] badBytes = "MALFORMED_AUTOMATIC_AMQP_EVENT".getBytes();

        IngestionResult res = ingestionService.ingerirEvento(
                badBytes,
                null,
                null,
                null,
                null,
                null,
                OffsetDateTime.now(ZoneOffset.UTC),
                null
        );

        assertThat(res.status()).isEqualTo("ANOMALIA_REGISTRADA");

        try (Connection conn = createMigratorConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT operador_id FROM reports.anomalia_evento WHERE id_anomalia = ?")) {
            ps.setLong(1, res.idAnomalia());
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject("operador_id")).isNull();
        }
    }

    @Test
    @Order(8)
    @DisplayName("8. Caso A: Sobrecarga de 7 parámetros en contexto anidado preserva operadorOuter al culminar con éxito")
    void test08_sobrecarga7ParametrosContextoAnidadoPreservaOperadorOuter() {
        UUID operadorOuter = UUID.randomUUID();
        OperatorContextHolder.setOperator(operadorOuter);
        assertThat(OperatorContextHolder.getOperator()).isEqualTo(operadorOuter);

        UUID eventId = UUID.randomUUID();
        byte[] payload = "{\"resolucion\":\"auto_7param_nested\"}".getBytes();

        IngestionResult result = ingestionService.ingerirEvento(
                payload,
                eventId,
                "EXPEDIENTE",
                "EXP-7P-001",
                1L,
                "{\"resolucion\":\"auto_7param_nested\"}",
                OffsetDateTime.now(ZoneOffset.UTC)
        );

        assertThat(result.status()).isEqualTo("PROCESADO");
        assertThat(OperatorContextHolder.getOperator()).isEqualTo(operadorOuter);

        OperatorContextHolder.clear();
        assertThat(OperatorContextHolder.getOperator()).isNull();
    }

    @Test
    @Order(9)
    @DisplayName("9. Caso B: Sobrecarga de 7 parámetros en contexto anidado preserva operadorOuter ante excepciones")
    void test09_sobrecarga7ParametrosContextoAnidadoConExcepcionPreservaOperadorOuter() {
        UUID operadorOuter = UUID.randomUUID();
        OperatorContextHolder.setOperator(operadorOuter);
        assertThat(OperatorContextHolder.getOperator()).isEqualTo(operadorOuter);

        assertThatThrownBy(() -> ingestionService.ingerirEvento(
                null,
                UUID.randomUUID(),
                "EXPEDIENTE",
                "EXP-ERR-7P",
                1L,
                "{}",
                OffsetDateTime.now(ZoneOffset.UTC)
        )).isInstanceOf(NullPointerException.class);

        assertThat(OperatorContextHolder.getOperator()).isEqualTo(operadorOuter);

        OperatorContextHolder.clear();
        assertThat(OperatorContextHolder.getOperator()).isNull();
    }

    @Test
    @Order(10)
    @DisplayName("10. Caso C: Sobrecarga de 7 parámetros sin operador permanece null y registra anomalía con operador_id null")
    void test10_sobrecarga7ParametrosInvocacionSinOperadorPermaneceNull() throws Exception {
        assertThat(OperatorContextHolder.getOperator()).isNull();

        byte[] badBytes = "MALFORMED_7PARAM_C".getBytes();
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
        assertThat(OperatorContextHolder.getOperator()).isNull();

        try (Connection conn = createMigratorConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT operador_id FROM reports.anomalia_evento WHERE id_anomalia = ?")) {
            ps.setLong(1, result.idAnomalia());
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject("operador_id")).isNull();
        }
    }

    @Test
    @Order(11)
    @DisplayName("11. Caso D: Reutilización del mismo hilo con sobrecarga de 7 parámetros no mezcla identidades")
    void test11_sobrecarga7ParametrosReutilizacionMismoHiloNoContamina() throws Exception {
        ExecutorService singleThread = Executors.newSingleThreadExecutor();

        UUID operadorA = UUID.randomUUID();
        UUID operadorOuter = UUID.randomUUID();

        // Sub-paso 1: Invocación con operador A en el hilo reutilizado (usando 8 parámetros)
        Future<IngestionResult> f1 = singleThread.submit(() -> {
            assertThat(OperatorContextHolder.getOperator()).isNull();
            IngestionResult r = ingestionService.ingerirEvento(
                    "MALFORMED_7P_REUSE_1".getBytes(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    OffsetDateTime.now(ZoneOffset.UTC),
                    operadorA
            );
            assertThat(OperatorContextHolder.getOperator()).isNull();
            return r;
        });
        IngestionResult res1 = f1.get();

        // Sub-paso 2: Invocación sin operador en el MISMO hilo reutilizado usando sobrecarga de 7 parámetros
        Future<IngestionResult> f2 = singleThread.submit(() -> {
            assertThat(OperatorContextHolder.getOperator()).isNull();
            IngestionResult r = ingestionService.ingerirEvento(
                    "MALFORMED_7P_REUSE_2".getBytes(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    OffsetDateTime.now(ZoneOffset.UTC)
            );
            assertThat(OperatorContextHolder.getOperator()).isNull();
            return r;
        });
        IngestionResult res2 = f2.get();

        // Sub-paso 3: Invocación anidada en el MISMO hilo reutilizado fijando operadorOuter y usando sobrecarga de 7 parámetros
        Future<IngestionResult> f3 = singleThread.submit(() -> {
            assertThat(OperatorContextHolder.getOperator()).isNull();
            OperatorContextHolder.setOperator(operadorOuter);
            try {
                IngestionResult r = ingestionService.ingerirEvento(
                        "MALFORMED_7P_REUSE_3".getBytes(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        OffsetDateTime.now(ZoneOffset.UTC)
                );
                // El contexto exterior operadorOuter DEBE estar intacto al terminar la invocación de 7 parámetros
                assertThat(OperatorContextHolder.getOperator()).isEqualTo(operadorOuter);
                return r;
            } finally {
                OperatorContextHolder.clear();
            }
        });
        IngestionResult res3 = f3.get();

        singleThread.shutdown();

        // Sub-paso 4: Verificación en base de datos para asegurar estricto aislamiento
        try (Connection conn = createMigratorConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT operador_id FROM reports.anomalia_evento WHERE id_anomalia = ?")) {

            ps.setLong(1, res1.idAnomalia());
            ResultSet rs1 = ps.executeQuery();
            assertThat(rs1.next()).isTrue();
            assertThat(rs1.getObject("operador_id", UUID.class)).isEqualTo(operadorA);

            ps.setLong(1, res2.idAnomalia());
            ResultSet rs2 = ps.executeQuery();
            assertThat(rs2.next()).isTrue();
            assertThat(rs2.getObject("operador_id")).isNull();

            ps.setLong(1, res3.idAnomalia());
            ResultSet rs3 = ps.executeQuery();
            assertThat(rs3.next()).isTrue();
            assertThat(rs3.getObject("operador_id", UUID.class)).isEqualTo(operadorOuter);
        }
    }
}

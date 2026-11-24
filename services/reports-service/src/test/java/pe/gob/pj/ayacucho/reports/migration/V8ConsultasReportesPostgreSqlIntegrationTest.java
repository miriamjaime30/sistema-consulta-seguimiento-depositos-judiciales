package pe.gob.pj.ayacucho.reports.migration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.reports.AbstractPostgreSqlIntegrationTest;
import pe.gob.pj.ayacucho.reports.dto.AnomalyMetricsResponseDto;
import pe.gob.pj.ayacucho.reports.dto.EventStatusResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteResumenResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteTimelineResponseDto;
import pe.gob.pj.ayacucho.reports.exception.HistorialNoDisponibleException;
import pe.gob.pj.ayacucho.reports.persistence.report.ReportReadOnlyRepository;
import pe.gob.pj.ayacucho.reports.service.report.ExpedienteReportService;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración contra PostgreSQL 16 aislado en Testcontainers.
 * Valida de forma exhaustiva:
 * - Metadatos, roles, search_path fijo y SECURITY DEFINER en funciones V8.
 * - Restricciones de privilegios para reports_app (sin SELECT ni DML directo).
 * - Las cuatro funciones SQL V8: timeline, resumen, estado de evento y métricas de anomalías.
 * - Escenarios de integridad causal, gaps (origen ausente, saltos intermedios, truncamiento en 100).
 * - Integración de extremo a extremo de las capas ReportReadOnlyRepository y ExpedienteReportService.
 */
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Integración PostgreSQL 16: Migración V8, Funciones SECURITY DEFINER y Gaps")
class V8ConsultasReportesPostgreSqlIntegrationTest extends AbstractPostgreSqlIntegrationTest {

    private Connection createConnectionAs(String user, String pass) throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), user, pass);
    }

    private ExpedienteReportService createReportServiceAsReportsApp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(),
                "reports_app",
                "app_pass"
        );
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        ReportReadOnlyRepository repository = new ReportReadOnlyRepository(jdbcTemplate);
        return new ExpedienteReportService(repository);
    }

    private ReportReadOnlyRepository createRepositoryAsReportsApp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(),
                "reports_app",
                "app_pass"
        );
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        return new ReportReadOnlyRepository(jdbcTemplate);
    }

    // ═══════════════════════════════════════════════════════════════════
    // 1. Metadatos de Seguridad y Permisos
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(1)
    @DisplayName("1. Todas las funciones V8 pertenecen a reports_owner y son SECURITY DEFINER con search_path seguro")
    void test01_funcionesV8SonSecurityDefinerConSearchPathSeguro() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        String sql = """
            SELECT
                p.proname,
                r.rolname AS owner,
                p.prosecdef,
                p.proconfig
            FROM pg_proc p
            JOIN pg_namespace n ON n.oid = p.pronamespace
            JOIN pg_roles r ON r.oid = p.proowner
            WHERE n.nspname = 'reports'
              AND p.proname IN (
                  'fn_consultar_timeline_expediente',
                  'fn_consultar_resumen_expediente',
                  'fn_consultar_estado_evento',
                  'fn_consultar_metricas_anomalias'
              );
            """;

        try (Connection conn = createConnectionAs("postgres", "postgres_test_pass");
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            int count = 0;
            while (rs.next()) {
                count++;
                String proname = rs.getString("proname");
                String owner = rs.getString("owner");
                boolean prosecdef = rs.getBoolean("prosecdef");
                String[] proconfig = (String[]) rs.getArray("proconfig").getArray();

                assertThat(owner).as("Función %s debe pertenecer a reports_owner", proname).isEqualTo("reports_owner");
                assertThat(prosecdef).as("Función %s debe ser SECURITY DEFINER", proname).isTrue();
                assertThat(proconfig).as("Función %s debe fijar search_path", proname)
                        .contains("search_path=pg_catalog, reports");
            }
            assertThat(count).as("Deben existir las 4 funciones V8").isEqualTo(4);
        }
    }

    @Test
    @Order(2)
    @DisplayName("2. reports_app no tiene permisos directos de SELECT ni DML sobre las tablas del esquema reports")
    void test02_reportsAppNoTieneSelectNiDmlDirecto() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        try (Connection conn = createConnectionAs("reports_app", "app_pass");
             Statement stmt = conn.createStatement()) {

            // SELECT denegado
            assertThatThrownBy(() -> stmt.executeQuery("SELECT * FROM reports.evento_candidato LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            assertThatThrownBy(() -> stmt.executeQuery("SELECT * FROM reports.anomalia_evento LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            assertThatThrownBy(() -> stmt.executeQuery("SELECT * FROM reports.inbox_deduplicacion LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            assertThatThrownBy(() -> stmt.executeQuery("SELECT * FROM reports.inbox_recepcion_amqp LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            assertThatThrownBy(() -> stmt.executeQuery("SELECT * FROM reports.inbox_dlq_outbox LIMIT 1"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            // INSERT denegado
            assertThatThrownBy(() -> stmt.executeUpdate("INSERT INTO reports.inbox_deduplicacion (event_id) VALUES ('" + UUID.randomUUID() + "')"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            // DELETE denegado
            assertThatThrownBy(() -> stmt.executeUpdate("DELETE FROM reports.evento_candidato"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // 2. Validación de Parámetros (SQLSTATE 22023)
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(3)
    @DisplayName("3. Validación de parámetros en funciones V8 arroja excepción 22023 ante entradas inválidas")
    void test03_validacionParametrosInvalidadosArroja22023() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        try (Connection conn = createConnectionAs("reports_app", "app_pass")) {
            // timeline: valor <= 0
            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_timeline_expediente(0);")) {
                assertThatThrownBy(ps::executeQuery)
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("22023"));
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_timeline_expediente(-5);")) {
                assertThatThrownBy(ps::executeQuery)
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("22023"));
            }

            // resumen: valor <= 0
            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_resumen_expediente(-1);")) {
                assertThatThrownBy(ps::executeQuery)
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("22023"));
            }

            // estado evento: UUID nulo
            try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_estado_evento(NULL);")) {
                assertThatThrownBy(ps::executeQuery)
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("22023"));
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // 3. Función: fn_consultar_timeline_expediente y Orden Causal
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(4)
    @DisplayName("4. reports_app ejecuta fn_consultar_timeline_expediente con ordenamiento causal determinista y sanitización")
    void test04_reportsAppEjecutaTimelineConOrdenamientoCausal() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        long expedienteId = 555L;

        // Inserción de datos sintéticos mediante reports_owner
        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");
            // Insertar versiones desordenadas intencionalmente: 2, luego 1, luego 3
            stmt.execute(String.format("""
                INSERT INTO reports.evento_candidato (
                    event_id, aggregate_type, aggregate_id, aggregate_version, payload,
                    canonical_hash, byte_length, causal_status
                ) VALUES
                ('%s', 'expediente', '%d', 2, '{"numeroExpediente":"00555-2026","codigoDistritoJudicial":"AYACUCHO","tipoOrgano":"JUZGADO_ESPECIALIZADO","especialidad":"CIVIL","numeroJuzgado":"1","estado":"AUDIENCIA","materia":"CIVIL","fechaRegistro":"2026-11-20T10:00:00Z","fechaActualizacion":"2026-11-21T10:00:00Z"}'::jsonb, '%s', 100, 'PENDIENTE'),
                ('%s', 'expediente', '%d', 1, '{"numeroExpediente":"00555-2026","codigoDistritoJudicial":"AYACUCHO","tipoOrgano":"JUZGADO_ESPECIALIZADO","especialidad":"CIVIL","numeroJuzgado":"1","estado":"TRAMITE","materia":"CIVIL","fechaRegistro":"2026-11-20T10:00:00Z","fechaActualizacion":"2026-11-20T10:00:00Z"}'::jsonb, '%s', 100, 'PENDIENTE'),
                ('%s', 'expediente', '%d', 3, '{"numeroExpediente":"00555-2026","codigoDistritoJudicial":"AYACUCHO","tipoOrgano":"JUZGADO_ESPECIALIZADO","especialidad":"CIVIL","numeroJuzgado":"1","estado":"SENTENCIA","materia":"CIVIL","fechaRegistro":"2026-11-20T10:00:00Z","fechaActualizacion":"2026-11-22T10:00:00Z"}'::jsonb, '%s', 100, 'PENDIENTE');
                """,
                    UUID.randomUUID(), expedienteId, "b".repeat(64),
                    UUID.randomUUID(), expedienteId, "a".repeat(64),
                    UUID.randomUUID(), expedienteId, "c".repeat(64)
            ));
            stmt.execute("RESET ROLE;");
        }

        // Consultar como reports_app y verificar ordenamiento estricto por aggregate_version ASC
        try (Connection conn = createConnectionAs("reports_app", "app_pass");
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_timeline_expediente(?);")) {

            ps.setLong(1, expedienteId);
            try (ResultSet rs = ps.executeQuery()) {
                // Fila 1: versión 1
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("aggregate_version")).isEqualTo(1L);
                assertThat(rs.getString("estado")).isEqualTo("TRAMITE");
                assertThat(rs.getString("distrito_judicial")).isEqualTo("AYACUCHO");

                // Fila 2: versión 2
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("aggregate_version")).isEqualTo(2L);
                assertThat(rs.getString("estado")).isEqualTo("AUDIENCIA");

                // Fila 3: versión 3
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("aggregate_version")).isEqualTo(3L);
                assertThat(rs.getString("estado")).isEqualTo("SENTENCIA");

                assertThat(rs.next()).isFalse();
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // 4. Función: fn_consultar_resumen_expediente
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(5)
    @DisplayName("5. reports_app ejecuta fn_consultar_resumen_expediente detectando historial completo y última versión")
    void test05_reportsAppEjecutaResumenExpedienteHistorialCompleto() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        long expedienteId = 555L;

        try (Connection conn = createConnectionAs("reports_app", "app_pass");
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM reports.fn_consultar_resumen_expediente(?);")) {

            ps.setLong(1, expedienteId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("expediente_id")).isEqualTo(expedienteId);
                assertThat(rs.getString("numero_expediente")).isEqualTo("00555-2026");
                assertThat(rs.getString("estado_actual")).isEqualTo("SENTENCIA");
                assertThat(rs.getLong("ultima_version")).isEqualTo(3L);
                assertThat(rs.getLong("total_versiones")).isEqualTo(3L);
                assertThat(rs.getLong("primera_version")).isEqualTo(1L);
                assertThat(rs.getBoolean("es_historial_completo")).isTrue();
                assertThat(rs.getBoolean("tiene_anomalias")).isFalse();
                assertThat(rs.next()).isFalse();
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // 5. Función: fn_consultar_estado_evento(UUID)
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(6)
    @DisplayName("6. fn_consultar_estado_evento: evento recibido y candidato existente (sin anomalía)")
    void test06_estadoEventoConCandidatoExitoso() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        UUID eventId = UUID.randomUUID();
        UUID leaseToken = UUID.randomUUID();

        // Inserción en deduplicación y evento candidato
        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");
            stmt.execute(String.format("""
                INSERT INTO reports.inbox_deduplicacion (
                    event_id, id_recepcion, received_at, canonical_hash, estado_inbox,
                    lease_token, fence_version, leased_at, first_received_at, intentos
                ) VALUES (
                    '%s', 101, clock_timestamp(), '%s', 'PROCESADO',
                    '%s', 1, clock_timestamp(), clock_timestamp(), 1
                );
                INSERT INTO reports.evento_candidato (
                    event_id, aggregate_type, aggregate_id, aggregate_version, payload,
                    canonical_hash, byte_length, causal_status
                ) VALUES (
                    '%s', 'expediente', '8001', 1, '{"numeroExpediente":"08001-2026"}'::jsonb,
                    '%s', 120, 'PROCESADO'
                );
                """,
                    eventId, "e".repeat(64), leaseToken,
                    eventId, "e".repeat(64)
            ));
            stmt.execute("RESET ROLE;");
        }

        // Consulta mediante Repository como reports_app
        ReportReadOnlyRepository repository = createRepositoryAsReportsApp();
        Optional<EventStatusResponseDto> resultado = repository.consultarEstadoEvento(eventId);

        assertThat(resultado).isPresent();
        EventStatusResponseDto dto = resultado.get();
        assertThat(dto.eventId()).isEqualTo(eventId);
        assertThat(dto.estadoInbox()).isEqualTo("PROCESADO");
        assertThat(dto.aggregateType()).isEqualTo("expediente");
        assertThat(dto.aggregateId()).isEqualTo("8001");
        assertThat(dto.aggregateVersion()).isEqualTo(1L);
        assertThat(dto.poseeAnomalia()).isFalse();
        assertThat(dto.tipoAnomalia()).isNull();
        assertThat(dto.severidadAnomalia()).isNull();
        assertThat(dto.totalIntentos()).isEqualTo(1);
    }

    @Test
    @Order(7)
    @DisplayName("7. fn_consultar_estado_evento: evento recibido sin candidato (en proceso inicial)")
    void test07_estadoEventoRecibidoSinCandidato() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        UUID eventId = UUID.randomUUID();
        UUID leaseToken = UUID.randomUUID();

        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");
            stmt.execute(String.format("""
                INSERT INTO reports.inbox_deduplicacion (
                    event_id, id_recepcion, received_at, canonical_hash, estado_inbox,
                    lease_token, fence_version, leased_at, first_received_at, intentos
                ) VALUES (
                    '%s', 102, clock_timestamp(), '%s', 'RESERVADO',
                    '%s', 1, clock_timestamp(), clock_timestamp(), 1
                );
                """,
                    eventId, "f".repeat(64), leaseToken
            ));
            stmt.execute("RESET ROLE;");
        }

        ReportReadOnlyRepository repository = createRepositoryAsReportsApp();
        Optional<EventStatusResponseDto> resultado = repository.consultarEstadoEvento(eventId);

        assertThat(resultado).isPresent();
        EventStatusResponseDto dto = resultado.get();
        assertThat(dto.eventId()).isEqualTo(eventId);
        assertThat(dto.estadoInbox()).isEqualTo("RESERVADO");
        assertThat(dto.aggregateType()).isNull();
        assertThat(dto.aggregateId()).isNull();
        assertThat(dto.aggregateVersion()).isNull();
        assertThat(dto.poseeAnomalia()).isFalse();
    }

    @Test
    @Order(8)
    @DisplayName("8. fn_consultar_estado_evento: evento inexistente retorna Optional vacío (0 filas)")
    void test08_estadoEventoInexistenteRetornaVacio() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        UUID eventIdInexistente = UUID.randomUUID();
        ReportReadOnlyRepository repository = createRepositoryAsReportsApp();
        Optional<EventStatusResponseDto> resultado = repository.consultarEstadoEvento(eventIdInexistente);

        assertThat(resultado).isEmpty();
    }

    @Test
    @Order(9)
    @DisplayName("9. fn_consultar_estado_evento: evento asociado a anomalía en deduplicación")
    void test09_estadoEventoAsociadoAAnomaliaEnDeduplicacion() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        UUID eventId = UUID.randomUUID();
        UUID leaseToken = UUID.randomUUID();

        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");
            stmt.execute(String.format("""
                INSERT INTO reports.inbox_deduplicacion (
                    event_id, id_recepcion, received_at, canonical_hash, estado_inbox,
                    lease_token, fence_version, leased_at, first_received_at, intentos
                ) VALUES (
                    '%s', 103, clock_timestamp(), '%s', 'ANOMALO',
                    '%s', 1, clock_timestamp(), clock_timestamp(), 2
                );
                INSERT INTO reports.anomalia_evento (
                    idempotency_key, id_recepcion, received_at, event_id, aggregate_type,
                    aggregate_id, tipo_anomalia, severidad, alcance_anomalia, raw_message_bytes,
                    descripcion_error, estado_anomalia
                ) VALUES (
                    'IDEMP_ANOM_%s', 103, clock_timestamp(), '%s', 'expediente',
                    '8002', 'COLISION_IDENTIDAD', 'CRITICA', 'EVENTO', decode('00', 'hex'),
                    'Colisión de identidad detectada', 'ABIERTA'
                );
                """,
                    eventId, "1".repeat(64), leaseToken,
                    eventId, eventId
            ));
            stmt.execute("RESET ROLE;");
        }

        ReportReadOnlyRepository repository = createRepositoryAsReportsApp();
        Optional<EventStatusResponseDto> resultado = repository.consultarEstadoEvento(eventId);

        assertThat(resultado).isPresent();
        EventStatusResponseDto dto = resultado.get();
        assertThat(dto.eventId()).isEqualTo(eventId);
        assertThat(dto.estadoInbox()).isEqualTo("ANOMALO");
        assertThat(dto.poseeAnomalia()).isTrue();
        assertThat(dto.tipoAnomalia()).isEqualTo("COLISION_IDENTIDAD");
        assertThat(dto.severidadAnomalia()).isEqualTo("CRITICA");
        assertThat(dto.totalIntentos()).isEqualTo(2);
    }

    @Test
    @Order(10)
    @DisplayName("10. fn_consultar_estado_evento: evento con anomalía temprana sin registro en deduplicación (fallback)")
    void test10_estadoEventoAnomaliaTempranaSinDeduplicacion() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        UUID eventId = UUID.randomUUID();

        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");
            stmt.execute(String.format("""
                INSERT INTO reports.anomalia_evento (
                    idempotency_key, id_recepcion, received_at, event_id, aggregate_type,
                    aggregate_id, received_version, tipo_anomalia, severidad, alcance_anomalia,
                    raw_message_bytes, descripcion_error, estado_anomalia, intentos_observados
                ) VALUES (
                    'IDEMP_EARLY_%s', 104, clock_timestamp(), '%s', 'expediente',
                    '8003', 1, 'MALFORMED_PAYLOAD', 'ALTA', 'MENSAJE', decode('00', 'hex'),
                    'Payload malformado descartado tempranamente', 'ABIERTA', 1
                );
                """,
                    eventId, eventId
            ));
            stmt.execute("RESET ROLE;");
        }

        ReportReadOnlyRepository repository = createRepositoryAsReportsApp();
        Optional<EventStatusResponseDto> resultado = repository.consultarEstadoEvento(eventId);

        assertThat(resultado).isPresent();
        EventStatusResponseDto dto = resultado.get();
        assertThat(dto.eventId()).isEqualTo(eventId);
        assertThat(dto.estadoInbox()).isEqualTo("ANOMALO");
        assertThat(dto.aggregateType()).isEqualTo("expediente");
        assertThat(dto.aggregateId()).isEqualTo("8003");
        assertThat(dto.aggregateVersion()).isEqualTo(1L);
        assertThat(dto.poseeAnomalia()).isTrue();
        assertThat(dto.tipoAnomalia()).isEqualTo("MALFORMED_PAYLOAD");
        assertThat(dto.severidadAnomalia()).isEqualTo("ALTA");
    }

    // ═══════════════════════════════════════════════════════════════════
    // 6. Función: fn_consultar_metricas_anomalias()
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(11)
    @DisplayName("11. fn_consultar_metricas_anomalias: conteo agregado y coherencia de totales")
    void test11_metricasAnomaliasConteoAgregadoYCoherenciaTotales() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        // Insertar conjunto variado de anomalías
        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");
            // Limpiar anomalías previas para tener control numérico exacto
            stmt.execute("TRUNCATE TABLE reports.anomalia_evento;");

            stmt.execute("""
                INSERT INTO reports.anomalia_evento (
                    idempotency_key, tipo_anomalia, severidad, alcance_anomalia,
                    raw_message_bytes, descripcion_error, estado_anomalia
                ) VALUES
                ('M_1', 'COLISION_IDENTIDAD', 'CRITICA', 'EVENTO', decode('00', 'hex'), 'Error 1', 'ABIERTA'),
                ('M_2', 'REINTENTOS_AGOTADOS', 'ALTA', 'EVENTO', decode('00', 'hex'), 'Error 2', 'ABIERTA'),
                ('M_3', 'CONFLICTO_CAUSAL_VERSION', 'MEDIA', 'AGREGADO', decode('00', 'hex'), 'Error 3', 'EN_ANALISIS'),
                ('M_4', 'DESBORDAMIENTO_IEEE754', 'BAJA', 'EVENTO', decode('00', 'hex'), 'Error 4', 'RESUELTA'),
                ('M_5', 'MALFORMED_PAYLOAD', 'CRITICA', 'MENSAJE', decode('00', 'hex'), 'Error 5', 'DESCARTADA');
                """);
            stmt.execute("RESET ROLE;");
        }

        ReportReadOnlyRepository repository = createRepositoryAsReportsApp();
        AnomalyMetricsResponseDto metrics = repository.consultarMetricasAnomalias();

        assertThat(metrics.totalAnomalias()).isEqualTo(5L);
        assertThat(metrics.anomaliasAbiertas()).isEqualTo(2L);
        assertThat(metrics.anomaliasEnAnalisis()).isEqualTo(1L);
        assertThat(metrics.anomaliasResueltas()).isEqualTo(1L);
        assertThat(metrics.anomaliasDescartadas()).isEqualTo(1L);
        assertThat(metrics.anomaliasCriticas()).isEqualTo(2L);
        assertThat(metrics.anomaliasAltas()).isEqualTo(1L);
        assertThat(metrics.anomaliasMedias()).isEqualTo(1L);
        assertThat(metrics.anomaliasBajas()).isEqualTo(1L);

        // Coherencia matemática de estados
        long sumaEstados = metrics.anomaliasAbiertas() + metrics.anomaliasEnAnalisis()
                + metrics.anomaliasResueltas() + metrics.anomaliasDescartadas();
        assertThat(sumaEstados).isEqualTo(metrics.totalAnomalias());

        // Coherencia matemática de severidades
        long sumaSeveridades = metrics.anomaliasCriticas() + metrics.anomaliasAltas()
                + metrics.anomaliasMedias() + metrics.anomaliasBajas();
        assertThat(sumaSeveridades).isEqualTo(metrics.totalAnomalias());
    }

    // ═══════════════════════════════════════════════════════════════════
    // 7. Gaps, Integridad Causal y Truncamiento Seguro
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @Order(12)
    @DisplayName("12. Gaps: ausencia de versión inicial (origen ausente v=3,4,5)")
    void test12_gapsAusenciaDeVersionInicial() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        long expedienteId = 601L;

        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");
            stmt.execute(String.format("""
                INSERT INTO reports.evento_candidato (
                    event_id, aggregate_type, aggregate_id, aggregate_version, payload,
                    canonical_hash, byte_length, causal_status
                ) VALUES
                ('%s', 'expediente', '%d', 3, '{"numeroExpediente":"00601-2026","estado":"AUDIENCIA"}'::jsonb, '%s', 100, 'PROCESADO'),
                ('%s', 'expediente', '%d', 4, '{"numeroExpediente":"00601-2026","estado":"CONCLUIDO"}'::jsonb, '%s', 100, 'PROCESADO'),
                ('%s', 'expediente', '%d', 5, '{"numeroExpediente":"00601-2026","estado":"ARCHIVO"}'::jsonb, '%s', 100, 'PROCESADO');
                """,
                    UUID.randomUUID(), expedienteId, "1".repeat(64),
                    UUID.randomUUID(), expedienteId, "2".repeat(64),
                    UUID.randomUUID(), expedienteId, "3".repeat(64)
            ));
            stmt.execute("RESET ROLE;");
        }

        ExpedienteReportService reportService = createReportServiceAsReportsApp();

        // 1. Verificar Resumen
        ExpedienteResumenResponseDto resumen = reportService.obtenerResumen(expedienteId);
        assertThat(resumen.esHistorialCompleto()).isFalse();
        assertThat(resumen.primeraVersion()).isEqualTo(3L);
        assertThat(resumen.ultimaVersion()).isEqualTo(5L);
        assertThat(resumen.totalVersiones()).isEqualTo(3L);

        // 2. Verificar Timeline
        ExpedienteTimelineResponseDto timeline = reportService.obtenerTimeline(expedienteId);
        assertThat(timeline.historialCompleto()).isFalse();
        assertThat(timeline.versionesFaltantes()).containsExactly(1L, 2L);
        assertThat(timeline.totalVersionesFaltantes()).isEqualTo(2L);
        assertThat(timeline.versionesFaltantesTruncadas()).isFalse();
    }

    @Test
    @Order(13)
    @DisplayName("13. Gaps: gap intermedio (versiones 1, 2, 5; faltan 3 y 4)")
    void test13_gapsIntermedio() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        long expedienteId = 602L;

        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");
            stmt.execute(String.format("""
                INSERT INTO reports.evento_candidato (
                    event_id, aggregate_type, aggregate_id, aggregate_version, payload,
                    canonical_hash, byte_length, causal_status
                ) VALUES
                ('%s', 'expediente', '%d', 1, '{"numeroExpediente":"00602-2026","estado":"INICIO"}'::jsonb, '%s', 100, 'PROCESADO'),
                ('%s', 'expediente', '%d', 2, '{"numeroExpediente":"00602-2026","estado":"TRAMITE"}'::jsonb, '%s', 100, 'PROCESADO'),
                ('%s', 'expediente', '%d', 5, '{"numeroExpediente":"00602-2026","estado":"SENTENCIA"}'::jsonb, '%s', 100, 'PROCESADO');
                """,
                    UUID.randomUUID(), expedienteId, "4".repeat(64),
                    UUID.randomUUID(), expedienteId, "5".repeat(64),
                    UUID.randomUUID(), expedienteId, "6".repeat(64)
            ));
            stmt.execute("RESET ROLE;");
        }

        ExpedienteReportService reportService = createReportServiceAsReportsApp();

        ExpedienteResumenResponseDto resumen = reportService.obtenerResumen(expedienteId);
        assertThat(resumen.esHistorialCompleto()).isFalse();
        assertThat(resumen.primeraVersion()).isEqualTo(1L);
        assertThat(resumen.ultimaVersion()).isEqualTo(5L);
        assertThat(resumen.totalVersiones()).isEqualTo(3L);

        ExpedienteTimelineResponseDto timeline = reportService.obtenerTimeline(expedienteId);
        assertThat(timeline.historialCompleto()).isFalse();
        assertThat(timeline.versionesFaltantes()).containsExactly(3L, 4L);
        assertThat(timeline.totalVersionesFaltantes()).isEqualTo(2L);
        assertThat(timeline.versionesFaltantesTruncadas()).isFalse();
    }

    @Test
    @Order(14)
    @DisplayName("14. Gaps: expediente sin eventos proyectados arroja HistorialNoDisponibleException")
    void test14_expedienteSinEventosProyectadosArroja404() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        long expedienteIdInexistente = 99999L;
        ExpedienteReportService reportService = createReportServiceAsReportsApp();

        assertThatThrownBy(() -> reportService.obtenerTimeline(expedienteIdInexistente))
                .isInstanceOf(HistorialNoDisponibleException.class)
                .hasMessageContaining("No se encontró historial disponible");

        assertThatThrownBy(() -> reportService.obtenerResumen(expedienteIdInexistente))
                .isInstanceOf(HistorialNoDisponibleException.class)
                .hasMessageContaining("No se encontró historial disponible");
    }

    @Test
    @Order(15)
    @DisplayName("15. Gaps: salto de versión masivo superior al límite de 100 faltantes activa truncamiento seguro")
    void test15_saltoDeVersionSuperiorALimiteActivaTruncamiento() throws Exception {
        if (!postgres.isRunning()) {
            return;
        }

        long expedienteId = 603L;

        try (Connection conn = createConnectionAs("reports_migrator", "migrator_pass");
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET ROLE reports_owner;");
            // Salto de versión 1 a 150 (148 versiones intermedias faltantes)
            stmt.execute(String.format("""
                INSERT INTO reports.evento_candidato (
                    event_id, aggregate_type, aggregate_id, aggregate_version, payload,
                    canonical_hash, byte_length, causal_status
                ) VALUES
                ('%s', 'expediente', '%d', 1, '{"numeroExpediente":"00603-2026","estado":"INICIO"}'::jsonb, '%s', 100, 'PROCESADO'),
                ('%s', 'expediente', '%d', 150, '{"numeroExpediente":"00603-2026","estado":"FINAL"}'::jsonb, '%s', 100, 'PROCESADO');
                """,
                    UUID.randomUUID(), expedienteId, "7".repeat(64),
                    UUID.randomUUID(), expedienteId, "8".repeat(64)
            ));
            stmt.execute("RESET ROLE;");
        }

        ExpedienteReportService reportService = createReportServiceAsReportsApp();
        ExpedienteTimelineResponseDto timeline = reportService.obtenerTimeline(expedienteId);

        assertThat(timeline.historialCompleto()).isFalse();
        assertThat(timeline.versionesFaltantesTruncadas()).isTrue();
        assertThat(timeline.totalVersionesFaltantes()).isEqualTo(148L);
        assertThat(timeline.versionesFaltantes()).hasSize(ExpedienteReportService.MAX_VERSIONES_FALTANTES_ENUMERADAS);
        assertThat(timeline.versionesFaltantes().get(0)).isEqualTo(2L);
        assertThat(timeline.versionesFaltantes().get(99)).isEqualTo(101L);
    }
}

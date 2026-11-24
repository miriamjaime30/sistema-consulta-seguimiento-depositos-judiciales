package pe.gob.pj.ayacucho.reports.migration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pruebas unitarias de estructura, sintaxis y validación de restricciones
 * de las migraciones Flyway V1, V2, V3, V4, V5, V6 y V7 para reports-service
 * (PostgreSQL 16).
 * <p>
 * Verifica el cumplimiento estricto de las directivas de persistencia y
 * seguridad.
 */
@DisplayName("Pruebas Unitarias de Estructura Flyway V1-V7 (PostgreSQL 16)")
class FlywayMigrationStructureTest {

    private String readMigrationSql(String filename) throws Exception {
        ClassPathResource resource = new ClassPathResource("db/migration/" + filename);
        assertThat(resource.exists())
                .as("El script de migración %s debe existir en classpath:db/migration/", filename)
                .isTrue();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }

    private String readNormalizedMigrationSql(String filename) throws Exception {
        return readMigrationSql(filename).replaceAll("\\s+", " ");
    }

    private String readConfigFile() throws Exception {
        ClassPathResource resource = new ClassPathResource("application.yml");
        assertThat(resource.exists())
                .as("El archivo application.yml debe existir en classpath:")
                .isTrue();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }

    @Nested
    @DisplayName("V1 — Inicialización de Esquema y Roles (V1__init_reports_schema_and_permissions.sql)")
    class V1SchemaAndPermissionsTests {

        @Test
        @DisplayName("V1 debe crear el esquema reports y asignar propiedad a reports_owner")
        void v1CreatesReportsSchema() throws Exception {
            String sql = readNormalizedMigrationSql("V1__init_reports_schema_and_permissions.sql");

            assertThat(sql).containsIgnoringCase("CREATE SCHEMA IF NOT EXISTS reports;");
            assertThat(sql).containsIgnoringCase("ALTER SCHEMA reports OWNER TO reports_owner;");
            assertThat(sql).containsIgnoringCase("REVOKE ALL ON SCHEMA reports FROM PUBLIC;");
        }

        @Test
        @DisplayName("V1 debe fallar explícitamente si faltan roles obligatorios o membresía de migración")
        void v1FailsExplicitlyWhenRolesMissing() throws Exception {
            String sql = readNormalizedMigrationSql("V1__init_reports_schema_and_permissions.sql");

            assertThat(sql).containsIgnoringCase("El rol obligatorio reports_owner no existe");
            assertThat(sql).containsIgnoringCase("El rol obligatorio reports_app no existe");
            assertThat(sql).containsIgnoringCase("pg_has_role(CURRENT_USER, 'reports_owner', 'MEMBER')");
            assertThat(sql).containsIgnoringCase("SET ROLE reports_owner");
        }

        @Test
        @DisplayName("V1 no debe contener credenciales ni contraseñas en texto plano")
        void v1ContainsNoPasswords() throws Exception {
            String sql = readNormalizedMigrationSql("V1__init_reports_schema_and_permissions.sql");

            assertThat(sql.toUpperCase()).doesNotContain("PASSWORD");
            assertThat(sql.toUpperCase()).doesNotContain("IDENTIFIED BY");
        }

        @Test
        @DisplayName("V1 debe revocar privilegios por defecto a PUBLIC sobre rutinas futuras")
        void v1RevokesDefaultRoutinesFromPublic() throws Exception {
            String sql = readNormalizedMigrationSql("V1__init_reports_schema_and_permissions.sql");

            assertThat(sql).containsIgnoringCase(
                    "ALTER DEFAULT PRIVILEGES IN SCHEMA reports REVOKE EXECUTE ON ROUTINES FROM PUBLIC;");
        }

        @Test
        @DisplayName("V1 debe conceder únicamente USAGE a reports_app")
        void v1GrantsOnlyUsageToReportsApp() throws Exception {
            String sql = readNormalizedMigrationSql("V1__init_reports_schema_and_permissions.sql");

            assertThat(sql).containsIgnoringCase("GRANT USAGE ON SCHEMA reports TO reports_app");
            assertThat(sql.toUpperCase()).doesNotContain("GRANT ALL ON SCHEMA reports TO reports_app");
            assertThat(sql.toUpperCase()).doesNotContain("GRANT INSERT ON");
            assertThat(sql.toUpperCase()).doesNotContain("GRANT UPDATE ON");
            assertThat(sql.toUpperCase()).doesNotContain("GRANT DELETE ON");
        }
    }

    @Nested
    @DisplayName("V2 — Recepción Particionada y Deduplicación (V2__create_reception_and_deduplication_tables.sql)")
    class V2ReceptionAndDeduplicationTests {

        @Test
        @DisplayName("V2 debe definir inbox_recepcion_amqp con particionamiento RANGE y PK compuesta")
        void v2CreatesPartitionedReceptionTable() throws Exception {
            String sql = readNormalizedMigrationSql("V2__create_reception_and_deduplication_tables.sql");

            assertThat(sql).containsIgnoringCase("CREATE TABLE IF NOT EXISTS reports.inbox_recepcion_amqp");
            assertThat(sql).containsIgnoringCase("id_recepcion BIGINT GENERATED BY DEFAULT AS IDENTITY");
            assertThat(sql).containsIgnoringCase("received_at TIMESTAMPTZ(6) NOT NULL");
            assertThat(sql).containsIgnoringCase("event_id_declarado UUID NULL");
            assertThat(sql).containsIgnoringCase("raw_message_bytes BYTEA NOT NULL");
            assertThat(sql).containsIgnoringCase("raw_payload_sha256 VARCHAR(64) NOT NULL");
            assertThat(sql).containsIgnoringCase("json_envelope JSONB NULL");
            assertThat(sql).containsIgnoringCase("canonical_bytes BYTEA NULL");
            assertThat(sql).containsIgnoringCase("canonical_hash VARCHAR(64) NULL");
            assertThat(sql).containsIgnoringCase("es_valido_ecst_v2 BOOLEAN NOT NULL DEFAULT FALSE");
            assertThat(sql).containsIgnoringCase("PRIMARY KEY (id_recepcion, received_at)");
            assertThat(sql).containsIgnoringCase("PARTITION BY RANGE (received_at)");
        }

        @Test
        @DisplayName("V2 debe crear la partición DEFAULT para recepciones")
        void v2CreatesDefaultPartition() throws Exception {
            String sql = readNormalizedMigrationSql("V2__create_reception_and_deduplication_tables.sql");

            assertThat(sql).containsIgnoringCase("CREATE TABLE IF NOT EXISTS reports.inbox_recepcion_amqp_default");
            assertThat(sql).containsIgnoringCase("PARTITION OF reports.inbox_recepcion_amqp DEFAULT;");
        }

        @Test
        @DisplayName("V2 debe definir inbox_deduplicacion NO particionada con PK event_id y control de fencing")
        void v2CreatesNonPartitionedDeduplicationTable() throws Exception {
            String sql = readNormalizedMigrationSql("V2__create_reception_and_deduplication_tables.sql");

            assertThat(sql).containsIgnoringCase("CREATE TABLE IF NOT EXISTS reports.inbox_deduplicacion");
            assertThat(sql).containsIgnoringCase("event_id UUID PRIMARY KEY");
            assertThat(sql).containsIgnoringCase("id_recepcion BIGINT NOT NULL");
            assertThat(sql).containsIgnoringCase("received_at TIMESTAMPTZ(6) NOT NULL");
            assertThat(sql).containsIgnoringCase("canonical_hash VARCHAR(64) NULL");
            assertThat(sql).containsIgnoringCase("estado_inbox VARCHAR(30) NOT NULL");
            assertThat(sql).containsIgnoringCase("lease_token UUID NOT NULL");
            assertThat(sql).containsIgnoringCase("fence_version BIGINT NOT NULL DEFAULT 1");
            assertThat(sql).containsIgnoringCase("leased_at TIMESTAMPTZ(6) NOT NULL");
            assertThat(sql).containsIgnoringCase("first_received_at TIMESTAMPTZ(6) NOT NULL");
            assertThat(sql).containsIgnoringCase("processed_at TIMESTAMPTZ(6) NULL");
        }

        @Test
        @DisplayName("V2 debe exigir que canonical_hash solo pueda ser NULL en estado RESERVADO")
        void v2RestrictsCanonicalHashNullabilityToReservado() throws Exception {
            String sql = readNormalizedMigrationSql("V2__create_reception_and_deduplication_tables.sql");

            assertThat(sql).containsIgnoringCase("canonical_hash IS NOT NULL OR estado_inbox = 'RESERVADO'");
        }

        @Test
        @DisplayName("V2 no debe contener una clave foránea física inválida hacia tabla particionada")
        void v2DoesNotContainInvalidForeignKey() throws Exception {
            String sql = readNormalizedMigrationSql("V2__create_reception_and_deduplication_tables.sql");

            assertThat(sql.toUpperCase())
                    .doesNotContain("FOREIGN KEY (ID_RECEPCION) REFERENCES REPORTS.INBOX_RECEPCION_AMQP");
            assertThat(sql.toUpperCase()).doesNotContain("REFERENCES REPORTS.INBOX_RECEPCION_AMQP(ID_RECEPCION)");
        }
    }

    @Nested
    @DisplayName("V3 — Candidatos y Anomalías (V3__create_candidates_and_anomalies_tables.sql)")
    class V3CandidatesAndAnomaliesTests {

        @Test
        @DisplayName("V3 debe crear evento_candidato con restricciones de unicidad por event_id y versión de agregado")
        void v3CreatesCandidatesTableWithUniqueness() throws Exception {
            String sql = readNormalizedMigrationSql("V3__create_candidates_and_anomalies_tables.sql");

            assertThat(sql).containsIgnoringCase("CREATE TABLE IF NOT EXISTS reports.evento_candidato");
            assertThat(sql).containsIgnoringCase("CONSTRAINT uq_evento_candidato_event_id UNIQUE (event_id)");
            assertThat(sql).containsIgnoringCase(
                    "CONSTRAINT uq_evento_candidato_aggregate_version UNIQUE (aggregate_type, aggregate_id, aggregate_version)");
            assertThat(sql).containsIgnoringCase("aggregate_version >= 0");
            assertThat(sql).containsIgnoringCase("byte_length > 0");
        }

        @Test
        @DisplayName("V3 debe crear anomalia_evento con event_id NULLABLE para mensajes malformados")
        void v3CreatesAnomaliesTableWithNullableEventId() throws Exception {
            String sql = readNormalizedMigrationSql("V3__create_candidates_and_anomalies_tables.sql");

            assertThat(sql).containsIgnoringCase("CREATE TABLE IF NOT EXISTS reports.anomalia_evento");
            assertThat(sql).containsIgnoringCase("idempotency_key VARCHAR(128) NOT NULL");
            assertThat(sql)
                    .containsIgnoringCase("CONSTRAINT uq_anomalia_evento_idempotency_key UNIQUE (idempotency_key)");
            assertThat(sql).containsIgnoringCase("event_id UUID NULL");
            assertThat(sql).containsIgnoringCase("raw_message_bytes BYTEA NOT NULL");
            assertThat(sql).containsIgnoringCase("estado_anomalia VARCHAR(30) NOT NULL DEFAULT 'ABIERTA'");
            assertThat(sql).containsIgnoringCase("intentos_observados INTEGER NOT NULL DEFAULT 1");
        }

        @Test
        @DisplayName("V3 no debe contener ON CONFLICT DO NOTHING")
        void v3DoesNotSilenceConflicts() throws Exception {
            String sql = readNormalizedMigrationSql("V3__create_candidates_and_anomalies_tables.sql");

            assertThat(sql.toUpperCase()).doesNotContain("ON CONFLICT DO NOTHING");
        }
    }

    @Nested
    @DisplayName("V4 — Auditoría Inmutable (V4__create_audit_log_table.sql)")
    class V4AuditLogTests {

        @Test
        @DisplayName("V4 debe crear log_auditoria_operacion con operador_id UUID y sin columna DNI")
        void v4CreatesAuditLogTableWithoutDni() throws Exception {
            String sql = readNormalizedMigrationSql("V4__create_audit_log_table.sql");

            assertThat(sql).containsIgnoringCase("CREATE TABLE IF NOT EXISTS reports.log_auditoria_operacion");
            assertThat(sql).containsIgnoringCase("operador_id UUID NOT NULL");
            assertThat(sql).containsIgnoringCase("detalles_json JSONB NOT NULL");
            assertThat(sql).containsIgnoringCase("trace_id VARCHAR(64) NOT NULL");
            assertThat(sql).doesNotContainIgnoringCase("operador_dni");
            assertThat(sql).doesNotMatch("(?i).*\\bdni\\s+(VARCHAR|CHAR|INT|TEXT|UUID).*");
        }

        @Test
        @DisplayName("V4 debe implementar triggers de inmutabilidad append-only para UPDATE, DELETE y TRUNCATE")
        void v4ImplementsImmutabilityTriggers() throws Exception {
            String sql = readNormalizedMigrationSql("V4__create_audit_log_table.sql");

            assertThat(sql)
                    .containsIgnoringCase("CREATE OR REPLACE FUNCTION reports.fn_prevent_audit_log_modification()");
            assertThat(sql).containsIgnoringCase("trg_protect_audit_log_immutability");
            assertThat(sql).containsIgnoringCase("BEFORE UPDATE OR DELETE ON reports.log_auditoria_operacion");

            // Protección de sentencia frente a TRUNCATE
            assertThat(sql).containsIgnoringCase("CREATE OR REPLACE FUNCTION reports.fn_prevent_audit_log_truncate()");
            assertThat(sql).containsIgnoringCase("trg_protect_audit_log_truncate");
            assertThat(sql).containsIgnoringCase("BEFORE TRUNCATE ON reports.log_auditoria_operacion");
            assertThat(sql).containsIgnoringCase("FOR EACH STATEMENT");
            assertThat(sql).containsIgnoringCase("55000"); // SQLSTATE object_not_in_prerequisite_state
        }
    }

    @Nested
    @DisplayName("V5 — Fencing, Leases, Funciones Seguras y Locks (V5__create_fencing_leases_and_security_functions.sql)")
    class V5FencingAndSecurityFunctionsTests {

        @Test
        @DisplayName("V5 debe extender inbox_deduplicacion con lease_expires_at e intentos")
        void v5ExtendsDeduplicacionTable() throws Exception {
            String sql = readNormalizedMigrationSql("V5__create_fencing_leases_and_security_functions.sql");

            assertThat(sql).containsIgnoringCase("ADD COLUMN IF NOT EXISTS lease_expires_at TIMESTAMPTZ(6)");
            assertThat(sql).containsIgnoringCase("ADD COLUMN IF NOT EXISTS intentos INTEGER");
            assertThat(sql).containsIgnoringCase("chk_inbox_dedup_intentos");
            assertThat(sql).containsIgnoringCase("chk_inbox_dedup_lease_expiry");
        }

        @Test
        @DisplayName("V5 debe definir funciones con SECURITY DEFINER y search_path seguro")
        void v5DefinesSecurityDefinerFunctions() throws Exception {
            String sql = readNormalizedMigrationSql("V5__create_fencing_leases_and_security_functions.sql");

            assertThat(sql).containsIgnoringCase("fn_adquirir_lease");
            assertThat(sql).containsIgnoringCase("fn_transicionar_inbox");
            assertThat(sql).containsIgnoringCase("fn_confirmar_evento");
            assertThat(sql).containsIgnoringCase("fn_renovar_lease");
            assertThat(sql).containsIgnoringCase("fn_registrar_recepcion");
            assertThat(sql).containsIgnoringCase("fn_registrar_candidato");
            assertThat(sql).containsIgnoringCase("fn_registrar_anomalia");
            assertThat(sql).containsIgnoringCase("SECURITY DEFINER");
            assertThat(sql).containsIgnoringCase("SET search_path = reports, pg_temp");
        }

        @Test
        @DisplayName("V5 debe revocar EXECUTE de PUBLIC y conceder solo a reports_app")
        void v5SecuresPrivilegesToReportsApp() throws Exception {
            String sql = readNormalizedMigrationSql("V5__create_fencing_leases_and_security_functions.sql");

            assertThat(sql).containsIgnoringCase("REVOKE ALL ON FUNCTION reports.fn_adquirir_lease");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_adquirir_lease");
            assertThat(sql).containsIgnoringCase("TO reports_app;");
            assertThat(sql).containsIgnoringCase("OWNER TO reports_owner;");
        }

        @Test
        @DisplayName("V5 debe implementar el protocolo de Advisory Locks (L1 escritor, L1 exclusivo, L2 corte)")
        void v5ImplementsAdvisoryLocksProtocol() throws Exception {
            String sql = readNormalizedMigrationSql("V5__create_fencing_leases_and_security_functions.sql");

            assertThat(sql).containsIgnoringCase("pg_advisory_xact_lock_shared(918273, 1)");
            assertThat(sql).containsIgnoringCase("pg_advisory_xact_lock(918273, 1)");
            assertThat(sql).containsIgnoringCase("pg_advisory_xact_lock(918273, 2)");
        }
    }

    @Nested
    @DisplayName("V6 — Inbox Durable, Full Jitter, Fencing y DLQ Terminal (V6__inbox_durable_recovery_and_dlq.sql)")
    class V6InboxDurableRecoveryTests {

        @Test
        @DisplayName("V6 debe extender inbox_recepcion_amqp con routing_key, message_id y estado_recepcion")
        void v6ExtendsInboxRecepcion() throws Exception {
            String sql = readNormalizedMigrationSql("V6__inbox_durable_recovery_and_dlq.sql");

            assertThat(sql).containsIgnoringCase("ADD COLUMN IF NOT EXISTS routing_key VARCHAR(150)");
            assertThat(sql).containsIgnoringCase("ADD COLUMN IF NOT EXISTS message_id VARCHAR(100)");
            assertThat(sql).containsIgnoringCase("ADD COLUMN IF NOT EXISTS estado_recepcion VARCHAR(30)");
            assertThat(sql).containsIgnoringCase("chk_inbox_recepcion_estado");
            assertThat(sql).containsIgnoringCase("idx_inbox_recepcion_huerfanos");
        }

        @Test
        @DisplayName("V6 debe extender inbox_deduplicacion con proximo_intento_en, motivo_ultimo_fallo y worker_id")
        void v6ExtendsInboxDeduplicacion() throws Exception {
            String sql = readNormalizedMigrationSql("V6__inbox_durable_recovery_and_dlq.sql");

            assertThat(sql).containsIgnoringCase("ADD COLUMN IF NOT EXISTS proximo_intento_en TIMESTAMPTZ(6)");
            assertThat(sql).containsIgnoringCase("ADD COLUMN IF NOT EXISTS motivo_ultimo_fallo TEXT");
            assertThat(sql).containsIgnoringCase("ADD COLUMN IF NOT EXISTS worker_id VARCHAR(100)");
            assertThat(sql).containsIgnoringCase("idx_inbox_dedup_proximo_intento");
        }

        @Test
        @DisplayName("V6 debe crear la tabla inbox_dlq_outbox con restricciones de estado, intentos e idempotency_key")
        void v6CreatesDlqOutboxTable() throws Exception {
            String sql = readNormalizedMigrationSql("V6__inbox_durable_recovery_and_dlq.sql");

            assertThat(sql).containsIgnoringCase("CREATE TABLE IF NOT EXISTS reports.inbox_dlq_outbox");
            assertThat(sql).containsIgnoringCase("id_dlq BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY");
            assertThat(sql).containsIgnoringCase("event_id UUID NULL");
            assertThat(sql).containsIgnoringCase("raw_message_bytes BYTEA NOT NULL");
            assertThat(sql).containsIgnoringCase("estado_publicacion VARCHAR(30) NOT NULL DEFAULT 'PENDIENTE'");
            assertThat(sql).containsIgnoringCase("idempotency_key VARCHAR(128) NOT NULL UNIQUE");
            assertThat(sql).containsIgnoringCase("chk_dlq_outbox_intentos");
            assertThat(sql).containsIgnoringCase("chk_dlq_outbox_estado");
            assertThat(sql).containsIgnoringCase("idx_inbox_dlq_outbox_pendientes");
        }

        @Test
        @DisplayName("V6 debe implementar las funciones SECURITY DEFINER con search_path seguro")
        void v6DefinesSecurityDefinerFunctions() throws Exception {
            String sql = readNormalizedMigrationSql("V6__inbox_durable_recovery_and_dlq.sql");

            assertThat(sql).containsIgnoringCase("fn_registrar_recepcion_v6");
            assertThat(sql).containsIgnoringCase("fn_actualizar_estado_recepcion");
            assertThat(sql).containsIgnoringCase("fn_registrar_fallo_transitorio_inbox");
            assertThat(sql).containsIgnoringCase("fn_reclamar_inbox_pendientes");
            assertThat(sql).containsIgnoringCase("fn_reclamar_recepciones_huerfanas");
            assertThat(sql).containsIgnoringCase("fn_registrar_dlq_outbox");
            assertThat(sql).containsIgnoringCase("fn_reclamar_dlq_outbox");
            assertThat(sql).containsIgnoringCase("fn_confirmar_publicacion_dlq");
            assertThat(sql).containsIgnoringCase("fn_fallar_publicacion_dlq");

            assertThat(sql).containsIgnoringCase("SECURITY DEFINER");
            assertThat(sql).containsIgnoringCase("SET search_path = reports, pg_temp");
        }

        @Test
        @DisplayName("V6 debe revocar privilegios de PUBLIC y conceder solo EXECUTE a reports_app")
        void v6SecuresPermissionsToReportsApp() throws Exception {
            String sql = readNormalizedMigrationSql("V6__inbox_durable_recovery_and_dlq.sql");

            assertThat(sql).containsIgnoringCase("REVOKE ALL ON FUNCTION reports.fn_registrar_recepcion_v6");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_registrar_recepcion_v6");
            assertThat(sql).containsIgnoringCase("REVOKE ALL ON FUNCTION reports.fn_reclamar_inbox_pendientes");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_reclamar_inbox_pendientes");
            assertThat(sql).containsIgnoringCase("REVOKE ALL ON FUNCTION reports.fn_registrar_dlq_outbox");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_registrar_dlq_outbox");
            assertThat(sql).containsIgnoringCase("TO reports_app;");
            assertThat(sql).containsIgnoringCase("OWNER TO reports_owner;");
        }
    }

    @Nested
    @DisplayName("V7 — Endurecimiento de Inbox, Sin Routing Key Falsa y Protección DLQ (V7__inbox_hardening_and_routing_fix.sql)")
    class V7HardeningTests {

        @Test
        @DisplayName("V7 debe eliminar el DEFAULT artificial en routing_key (H-01)")
        void v7DropsDefaultOnRoutingKey() throws Exception {
            String sql = readNormalizedMigrationSql("V7__inbox_hardening_and_routing_fix.sql");

            assertThat(sql).containsIgnoringCase("ALTER TABLE reports.inbox_recepcion_amqp");
            assertThat(sql).containsIgnoringCase("ALTER COLUMN routing_key DROP DEFAULT");
        }

        @Test
        @DisplayName("V7 actualiza fn_registrar_recepcion_v6 sin fallback a routing key falsa (H-01)")
        void v7UpdatesFnRegistrarRecepcionWithoutFalseDefault() throws Exception {
            String sql = readNormalizedMigrationSql("V7__inbox_hardening_and_routing_fix.sql");

            assertThat(sql).containsIgnoringCase("CREATE OR REPLACE FUNCTION reports.fn_registrar_recepcion_v6");
            assertThat(sql).doesNotContain("COALESCE(p_routing_key, 'judicial.expediente.registrado')");
        }

        @Test
        @DisplayName("V7 actualiza fn_reclamar_recepciones_huerfanas admitiendo EN_PROCESO (H-02)")
        void v7UpdatesFnReclamarRecepcionesHuerfanasForEnProceso() throws Exception {
            String sql = readNormalizedMigrationSql("V7__inbox_hardening_and_routing_fix.sql");

            assertThat(sql)
                    .containsIgnoringCase("CREATE OR REPLACE FUNCTION reports.fn_reclamar_recepciones_huerfanas");
            assertThat(sql).containsIgnoringCase("rx.estado_recepcion IN ('RECIBIDO', 'EN_PROCESO')");
        }

        @Test
        @DisplayName("V7 protege estado terminal en fn_registrar_dlq_outbox con CASE (H-03)")
        void v7ProtectsTerminalStatesInDlqOutbox() throws Exception {
            String sql = readNormalizedMigrationSql("V7__inbox_hardening_and_routing_fix.sql");

            assertThat(sql).containsIgnoringCase("CREATE OR REPLACE FUNCTION reports.fn_registrar_dlq_outbox");
            assertThat(sql).containsIgnoringCase(
                    "CASE WHEN reports.inbox_dlq_outbox.estado_publicacion IN ('PUBLICADO', 'FALLIDO')");
        }

        @Test
        @DisplayName("V7 mantiene privilegios mínimos revocando de PUBLIC y concediendo solo a reports_app")
        void v7MaintainsMinimalPrivileges() throws Exception {
            String sql = readNormalizedMigrationSql("V7__inbox_hardening_and_routing_fix.sql");

            assertThat(sql).containsIgnoringCase("REVOKE ALL ON FUNCTION reports.fn_registrar_recepcion_v6");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_registrar_recepcion_v6");
            assertThat(sql).containsIgnoringCase("REVOKE ALL ON FUNCTION reports.fn_reclamar_recepciones_huerfanas");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_reclamar_recepciones_huerfanas");
            assertThat(sql).containsIgnoringCase("REVOKE ALL ON FUNCTION reports.fn_registrar_dlq_outbox");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_registrar_dlq_outbox");
            assertThat(sql).containsIgnoringCase("TO reports_app;");
            assertThat(sql).containsIgnoringCase("OWNER TO reports_owner;");
        }
    }

    @Nested
    @DisplayName("V8 — Funciones de Lectura Seguras (V8__consultas_reportes_y_funciones_lectura.sql)")
    class V8ReadModelsAndSecurityFunctionsTests {

        @Test
        @DisplayName("V8 debe implementar fn_consultar_timeline_expediente con SECURITY DEFINER y search_path seguro")
        void v8ImplementsFnConsultarTimelineExpediente() throws Exception {
            String sql = readNormalizedMigrationSql("V8__consultas_reportes_y_funciones_lectura.sql");

            assertThat(sql).containsIgnoringCase("CREATE OR REPLACE FUNCTION reports.fn_consultar_timeline_expediente(p_expediente_id BIGINT)");
            assertThat(sql).containsIgnoringCase("SECURITY DEFINER");
            assertThat(sql).containsIgnoringCase("SET search_path = pg_catalog, reports");
            assertThat(sql).containsIgnoringCase("p_expediente_id IS NULL OR p_expediente_id <= 0");
            assertThat(sql).containsIgnoringCase("ORDER BY ec.aggregate_version ASC");
            assertThat(sql).containsIgnoringCase("ALTER FUNCTION reports.fn_consultar_timeline_expediente(BIGINT) OWNER TO reports_owner;");
            assertThat(sql).containsIgnoringCase("REVOKE ALL ON FUNCTION reports.fn_consultar_timeline_expediente(BIGINT) FROM PUBLIC;");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_consultar_timeline_expediente(BIGINT) TO reports_app;");
        }

        @Test
        @DisplayName("V8 debe implementar fn_consultar_resumen_expediente con métricas de integridad causal")
        void v8ImplementsFnConsultarResumenExpediente() throws Exception {
            String sql = readNormalizedMigrationSql("V8__consultas_reportes_y_funciones_lectura.sql");

            assertThat(sql).containsIgnoringCase("CREATE OR REPLACE FUNCTION reports.fn_consultar_resumen_expediente(p_expediente_id BIGINT)");
            assertThat(sql).containsIgnoringCase("SECURITY DEFINER");
            assertThat(sql).containsIgnoringCase("SET search_path = pg_catalog, reports");
            assertThat(sql).containsIgnoringCase("es_historial_completo");
            assertThat(sql).containsIgnoringCase("tiene_anomalias");
            assertThat(sql).containsIgnoringCase("ALTER FUNCTION reports.fn_consultar_resumen_expediente(BIGINT) OWNER TO reports_owner;");
            assertThat(sql).containsIgnoringCase("REVOKE ALL ON FUNCTION reports.fn_consultar_resumen_expediente(BIGINT) FROM PUBLIC;");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_consultar_resumen_expediente(BIGINT) TO reports_app;");
        }

        @Test
        @DisplayName("V8 debe implementar fn_consultar_estado_evento y fn_consultar_metricas_anomalias")
        void v8ImplementsDiagnosticFunctions() throws Exception {
            String sql = readNormalizedMigrationSql("V8__consultas_reportes_y_funciones_lectura.sql");

            assertThat(sql).containsIgnoringCase("CREATE OR REPLACE FUNCTION reports.fn_consultar_estado_evento(p_event_id UUID)");
            assertThat(sql).containsIgnoringCase("CREATE OR REPLACE FUNCTION reports.fn_consultar_metricas_anomalias()");
            assertThat(sql).containsIgnoringCase("ALTER FUNCTION reports.fn_consultar_estado_evento(UUID) OWNER TO reports_owner;");
            assertThat(sql).containsIgnoringCase("ALTER FUNCTION reports.fn_consultar_metricas_anomalias() OWNER TO reports_owner;");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_consultar_estado_evento(UUID) TO reports_app;");
            assertThat(sql).containsIgnoringCase("GRANT EXECUTE ON FUNCTION reports.fn_consultar_metricas_anomalias() TO reports_app;");
        }

        @Test
        @DisplayName("V8 no debe conceder SELECT directo a reports_app")
        void v8DoesNotGrantDirectSelectToReportsApp() throws Exception {
            String sql = readNormalizedMigrationSql("V8__consultas_reportes_y_funciones_lectura.sql");

            assertThat(sql.toUpperCase()).doesNotContain("GRANT SELECT ON");
        }
    }

    @Nested
    @DisplayName("Configuración y Separación de Roles en application.yml")
    class FlywayConfigurationAndRolesTests {

        @Test
        @DisplayName("application.yml debe desactivar baseline-on-migrate explícitamente")
        void baselineOnMigrateIsDisabled() throws Exception {
            String config = readConfigFile();

            assertThat(config).containsIgnoringCase("baseline-on-migrate: false");
            assertThat(config).doesNotContain("baseline-on-migrate: true");
        }

        @Test
        @DisplayName("application.yml debe separar conexión runtime (reports_app) de migración (reports_migrator)")
        void connectionSeparationIsConfigured() throws Exception {
            String config = readConfigFile();

            assertThat(config).containsIgnoringCase("reports_app");
            assertThat(config).containsIgnoringCase("reports_migrator");
            assertThat(config).containsIgnoringCase("initialization-fail-timeout: -1");
        }
    }
}

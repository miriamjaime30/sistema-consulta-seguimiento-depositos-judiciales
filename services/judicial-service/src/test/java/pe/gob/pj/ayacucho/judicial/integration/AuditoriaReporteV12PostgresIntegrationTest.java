package pe.gob.pj.ayacucho.judicial.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
@DisplayName("PostgreSQL 16: auditoría de reportes V12 append-only")
class AuditoriaReporteV12PostgresIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_v12_test")
            .withUsername("postgres")
            .withPassword("v12-test-only");

    @BeforeAll
    static void migrateWithTheRuntimeRolePresent() throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app NOLOGIN");
        }
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @Test
    @DisplayName("judicial_app conserva INSERT y no obtiene otros privilegios efectivos")
    void runtimePrivilegesAreInsertOnly() throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            var result = statement.executeQuery("""
                    SELECT has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'INSERT'),
                           has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'SELECT'),
                           has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'UPDATE'),
                           has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'DELETE'),
                           has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'TRUNCATE'),
                           has_table_privilege('judicial_app', 'public.auditoria_reporte_descarga', 'TRIGGER'),
                           (SELECT relowner = (SELECT oid FROM pg_roles WHERE rolname = 'judicial_app')
                              FROM pg_class WHERE oid = 'public.auditoria_reporte_descarga'::regclass)
                    """);
            assertThat(result.next()).isTrue();
            assertThat(result.getBoolean(1)).isTrue();
            for (int column = 2; column <= 7; column++) {
                assertThat(result.getBoolean(column)).isFalse();
            }
        }

        try (Connection connection = appRoleConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO public.auditoria_reporte_descarga
                        (id_usuario, tipo_reporte, sha256_hash, resultado, total_registros)
                    VALUES ('%s', 'MIS_DEPOSITOS_CONSOLIDADO', '%s', 'EXITOSO', 0)
                    """.formatted(UUID.randomUUID(), "a".repeat(64)));
            assertThatThrownBy(() -> statement.executeUpdate(
                    "UPDATE public.auditoria_reporte_descarga SET resultado = 'ALTERADO'"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> statement.executeUpdate(
                    "DELETE FROM public.auditoria_reporte_descarga"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> statement.execute("TRUNCATE public.auditoria_reporte_descarga"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    @DisplayName("Los triggers bloquean UPDATE, DELETE y TRUNCATE incluso ejecutados por el propietario")
    void ownerTriggersRejectMutationAndTruncate() throws SQLException {
        insertAuditAsOwner();
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.executeUpdate(
                    "UPDATE public.auditoria_reporte_descarga SET resultado = 'ALTERADO'"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> statement.executeUpdate(
                    "DELETE FROM public.auditoria_reporte_descarga"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> statement.execute("TRUNCATE public.auditoria_reporte_descarga"))
                    .isInstanceOf(SQLException.class);
        }
    }

    @Test
    @DisplayName("Permite auditar fallos sin PDF/hash y rechaza éxito sin hash")
    void errorAuditMayHaveNoPdfHashButSuccessfulResultMustHaveHash() throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO public.auditoria_reporte_descarga
                        (id_usuario, tipo_reporte, sha256_hash, resultado, total_registros)
                    VALUES ('%s', 'MIS_DEPOSITOS_CONSOLIDADO', NULL, 'ERROR_GENERACION', 1)
                    """.formatted(UUID.randomUUID()));
            assertThatThrownBy(() -> statement.execute("""
                    INSERT INTO public.auditoria_reporte_descarga
                        (id_usuario, tipo_reporte, sha256_hash, resultado, total_registros)
                    VALUES ('%s', 'MIS_DEPOSITOS_CONSOLIDADO', NULL, 'EXITOSO', 1)
                    """.formatted(UUID.randomUUID())))
                    .isInstanceOf(SQLException.class);
        }
    }

    private static void insertAuditAsOwner() throws SQLException {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO public.auditoria_reporte_descarga
                        (id_usuario, tipo_reporte, sha256_hash, resultado, total_registros)
                    VALUES ('%s', 'MIS_DEPOSITOS_CONSOLIDADO', '%s', 'EXITOSO', 0)
                    """.formatted(UUID.randomUUID(), "b".repeat(64)));
        }
    }

    private static Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Connection appRoleConnection() throws SQLException {
        Connection connection = adminConnection();
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET ROLE judicial_app");
        }
        return connection;
    }
}

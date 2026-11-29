package pe.gob.pj.ayacucho.identity.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba de integración con Testcontainers para verificar la cadena completa de migraciones Flyway
 * ({@code V1} a {@code V5}) contra PostgreSQL 16 real (TASK-ID-03, TASK-ID-04, TASK-ID-15, TASK-RBAC-02, TASK-RBAC-04).
 * <p>
 * Se ejecuta automáticamente si Docker está disponible en el entorno;
 * si Docker no está activo, la prueba se omite de forma segura.
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Pruebas de Integración Flyway: V1–V5 en PostgreSQL 16 (Testcontainers)")
class FlywaySchemaMigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_test_db")
            .withUsername("identity_admin")
            .withPassword("admin_test_pass");

    @Test
    @DisplayName("Debe ejecutar las migraciones V1–V7 en orden y verificar esquema, índices V3 y datos semilla")
    void flywayMigrationCreatesSchemaAndSeedsRolesAndPermissions() throws Exception {
        // 1. Configurar y ejecutar Flyway contra el contenedor PostgreSQL
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load();

        int appliedMigrations = flyway.migrate().migrationsExecuted;
        assertThat(appliedMigrations).isEqualTo(9);

        // 2. Verificar historial completo de Flyway en orden V1 -> V9
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).hasSize(9);
        assertThat(applied)
                .extracting(info -> info.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9");

        MigrationInfo current = flyway.info().current();
        assertThat(current).isNotNull();
        assertThat(current.getVersion().getVersion()).isEqualTo("9");
        assertThat(current.getDescription()).isEqualTo("add beneficiary linking permission");
        assertThat(current.getState().isApplied()).isTrue();

        // 3. Inspeccionar metadatos de la base de datos
        try (Connection connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {

            DatabaseMetaData metaData = connection.getMetaData();
            Set<String> tables = new HashSet<>();

            try (ResultSet rs = metaData.getTables(null, "public", "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    tables.add(rs.getString("TABLE_NAME").toLowerCase());
                }
            }

            // Excluir la tabla técnica de control de Flyway
            tables.remove("flyway_schema_history");

            // Verificar las 8 tablas físicas (7 base + password_reset_token V7)
            assertThat(tables).containsExactlyInAnyOrder(
                    "usuario",
                    "rol",
                    "permiso",
                    "usuario_rol",
                    "rol_permiso",
                    "refresh_token",
                    "auditoria_identity",
                    "password_reset_token"
            );

            // 4. Verificar columnas en tabla usuario (sin DNI, sin tipo_usuario, sin intentos_fallidos)
            Set<String> usuarioColumns = new HashSet<>();
            try (ResultSet rs = metaData.getColumns(null, "public", "usuario", "%")) {
                while (rs.next()) {
                    usuarioColumns.add(rs.getString("COLUMN_NAME").toLowerCase());
                }
            }

            assertThat(usuarioColumns).contains(
                    "id_usuario", "nombres", "apellidos", "username",
                    "correo", "password_hash", "estado", "creado_en", "actualizado_en"
            );
            assertThat(usuarioColumns).doesNotContain(
                    "dni", "tipo_usuario", "intentos_fallidos", "bloqueado_hasta"
            );

            // 5. Verificar datos semilla acumulados V2 + V6: 4 roles institucionales/ciudadanos
            try (Statement stmt = connection.createStatement()) {
                try (ResultSet rs = stmt.executeQuery("SELECT nombre_rol FROM rol ORDER BY nombre_rol")) {
                    Set<String> roles = new HashSet<>();
                    while (rs.next()) {
                        roles.add(rs.getString("nombre_rol"));
                    }
                    assertThat(roles).containsExactlyInAnyOrder(
                            "ADMINISTRADOR",
                            "PERSONAL_JUDICIAL",
                            "PERSONAL_VALIDADOR",
                            "BENEFICIARIO"
                    );
                }

                // 6. Verificar datos semilla acumulados V2 + V4 + V5 + V6 + V9: 15 permisos
                try (ResultSet rs = stmt.executeQuery("SELECT codigo_permiso FROM permiso")) {
                    Set<String> permisos = new HashSet<>();
                    while (rs.next()) {
                        permisos.add(rs.getString("codigo_permiso"));
                    }
                    assertThat(permisos).containsExactlyInAnyOrder(
                            "USUARIO_CREAR",
                            "USUARIO_MODIFICAR",
                            "DEPOSITO_REGISTRAR",
                            "DEPOSITO_VALIDAR",
                            "REPORTE_CONSULTAR",
                            "EXPEDIENTE_CONSULTAR",
                            "ASOCIACION_CONSULTAR",
                            "ASOCIACION_REVOCAR_SOLICITAR",
                            "ASOCIACION_REVOCAR_VALIDAR",
                            "BENEFICIARIO_EXPEDIENTE_CONSULTAR",
                            "BENEFICIARIO_DEPOSITO_CONSULTAR",
                            "REPORTE_PROPIO_CONSULTAR",
                            "CONSTANCIA_SOLICITAR",
                            "AUDITORIA_IDENTITY_CONSULTAR",
                            "BENEFICIARIO_VINCULAR_USUARIO"
                    );
                }

                // 7. Verificar asignaciones rol_permiso acumuladas V2 + V4 + V5 + V6 + V9: exactamente 18 asociaciones
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM rol_permiso")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(18);
                }

                // 8. Verificar presencia de los índices únicos funcionales creados por V3
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = 'usuario'")) {
                    Set<String> indexes = new HashSet<>();
                    while (rs.next()) {
                        indexes.add(rs.getString("indexname").toLowerCase());
                    }
                    assertThat(indexes).contains(
                            "uq_usuario_username_lower",
                            "uq_usuario_correo_lower"
                    );
                }

                // 9. Verificar que la tabla usuario esté vacía inicialmente (no se crean usuarios semilla)
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM usuario")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isZero();
                }

                // 10. Verificar inserción y lectura en auditoria_identity
                stmt.execute("INSERT INTO auditoria_identity (operacion, entidad, detalles) " +
                        "VALUES ('TEST_INIT', 'usuario', '{\"test\": true}'::jsonb)");
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM auditoria_identity")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }

                // 11. Verificar en PostgreSQL 16 que V3 impide duplicados case-insensitive en username y correo
                stmt.execute("INSERT INTO usuario (nombres, apellidos, username, correo, password_hash) " +
                        "VALUES ('Ana', 'Rojas', 'arojas', 'fixture-user-007@example.test', '$argon2id$test')");
                org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        stmt.execute("INSERT INTO usuario (nombres, apellidos, username, correo, password_hash) " +
                                "VALUES ('Ana', 'Rojas', 'ARojas', 'fixture-user-027@example.test', '$argon2id$test')")
                ).isInstanceOf(java.sql.SQLException.class);
                org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        stmt.execute("INSERT INTO usuario (nombres, apellidos, username, correo, password_hash) " +
                                "VALUES ('Ana', 'Rojas', 'otro_user', 'fixture-user-007@example.test', '$argon2id$test')")
                ).isInstanceOf(java.sql.SQLException.class);
            }
        }
    }
}

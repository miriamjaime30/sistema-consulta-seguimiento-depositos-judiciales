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
 * Prueba de integración con Testcontainers para verificar las migraciones Flyway
 * (V1__init_identity_schema.sql y V2__seed_roles_and_permissions.sql) contra PostgreSQL real
 * (TASK-ID-03 y TASK-ID-04).
 * <p>
 * Se ejecuta automáticamente si Docker está disponible en el entorno;
 * si Docker no está activo, la prueba se omite de forma segura.
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Pruebas de Integración Flyway: V1 y V2 (Testcontainers)")
class FlywaySchemaMigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_test_db")
            .withUsername("identity_admin")
            .withPassword("admin_test_pass");

    @Test
    @DisplayName("Debe ejecutar las migraciones V1 y V2 en PostgreSQL y verificar esquema y datos semilla")
    void flywayMigrationCreatesSchemaAndSeedsRolesAndPermissions() throws Exception {
        // 1. Configurar y ejecutar Flyway contra el contenedor PostgreSQL
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .load();

        int appliedMigrations = flyway.migrate().migrationsExecuted;
        assertThat(appliedMigrations).isGreaterThanOrEqualTo(2);

        // 2. Verificar historial de Flyway
        MigrationInfo current = flyway.info().current();
        assertThat(current).isNotNull();
        assertThat(current.getVersion().getVersion()).isEqualTo("2");
        assertThat(current.getDescription()).isEqualTo("seed roles and permissions");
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

            // Verificar exactamente las 7 tablas canónicas
            assertThat(tables).containsExactlyInAnyOrder(
                    "usuario",
                    "rol",
                    "permiso",
                    "usuario_rol",
                    "rol_permiso",
                    "refresh_token",
                    "auditoria_identity"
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

            // 5. Verificar datos semilla de V2: 3 roles (CA-05.1)
            try (Statement stmt = connection.createStatement()) {
                try (ResultSet rs = stmt.executeQuery("SELECT nombre_rol FROM rol ORDER BY nombre_rol")) {
                    Set<String> roles = new HashSet<>();
                    while (rs.next()) {
                        roles.add(rs.getString("nombre_rol"));
                    }
                    assertThat(roles).containsExactlyInAnyOrder(
                            "ADMINISTRADOR",
                            "PERSONAL_JUDICIAL",
                            "PERSONAL_VALIDADOR"
                    );
                }

                // 6. Verificar datos semilla de V2: 5 permisos (CA-05.2)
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
                            "REPORTE_CONSULTAR"
                    );
                }

                // 7. Verificar asignaciones rol_permiso: exactamente 6 asociaciones
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM rol_permiso")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(6);
                }

                // 8. Verificar que la tabla usuario esté vacía (no se crean usuarios semilla)
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM usuario")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isZero();
                }

                // 9. Verificar inserción y lectura en auditoria_identity
                stmt.execute("INSERT INTO auditoria_identity (operacion, entidad, detalles) " +
                        "VALUES ('TEST_INIT', 'usuario', '{\"test\": true}'::jsonb)");
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM auditoria_identity")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }
            }
        }
    }
}

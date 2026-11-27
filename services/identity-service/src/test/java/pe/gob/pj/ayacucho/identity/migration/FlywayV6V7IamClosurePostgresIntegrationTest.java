package pe.gob.pj.ayacucho.identity.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración en PostgreSQL 16 real (Testcontainers) para V6 y V7:
 * <ul>
 *   <li>Actualización sin datos perdidos desde una BD existente con V1–V3 hacia V4–V7 en orden normal.</li>
 *   <li>Separación estricta de permisos para BENEFICIARIO y ADMINISTRADOR.</li>
 *   <li>Verificación real de inmutabilidad en {@code auditoria_identity} conectando como rol {@code identity_app}
 *       y como {@code identity_admin} (trigger append-only + revocación DML).</li>
 * </ul>
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Integración PostgreSQL 16 Flyway V6–V7: BENEFICIARIO, upgrade V1-V3 y auditoría con identity_app")
class FlywayV6V7IamClosurePostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_v6v7_db")
            .withUsername("identity_admin")
            .withPassword("admin_test_pass");

    @Test
    @DisplayName("Actualiza BD existente con V1-V3 aplicando V4-V7 sin out-of-order y verifica RBAC e inmutabilidad real con identity_app")
    void upgradesExistingV1ToV3DatabaseAndEnforcesAuditImmutabilityWithIdentityApp() throws Exception {
        // 1. Preparar rol runtime identity_app con privilegios amplios por defecto (como 01-init-databases.sql)
        try (Connection adminConn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement stmt = adminConn.createStatement()) {
            stmt.execute("CREATE ROLE identity_app WITH LOGIN PASSWORD 'app_test_pass'");
            stmt.execute("GRANT CONNECT ON DATABASE identity_v6v7_db TO identity_app");
            stmt.execute("GRANT USAGE ON SCHEMA public TO identity_app");
            stmt.execute("ALTER DEFAULT PRIVILEGES FOR ROLE identity_admin IN SCHEMA public " +
                    "GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO identity_app");
            stmt.execute("ALTER DEFAULT PRIVILEGES FOR ROLE identity_admin IN SCHEMA public " +
                    "GRANT USAGE, SELECT ON SEQUENCES TO identity_app");
        }

        // 2. Simular instalación existente con V1-V3 aplicadas (sin out-of-order ni repair)
        Flyway initialFlyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("3")
                .load();
        assertThat(initialFlyway.migrate().migrationsExecuted).isEqualTo(3);

        // Insertar usuario y auditoría previos para comprobar preservación de datos existentes
        try (Connection adminConn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement stmt = adminConn.createStatement()) {
            stmt.execute("INSERT INTO usuario (nombres, apellidos, username, correo, password_hash) " +
                    "VALUES ('Justo', 'Quispe', 'jquispe', 'jquispe@example.test', '$argon2id$test')");
            stmt.execute("INSERT INTO auditoria_identity (operacion, entidad, id_entidad, detalles) " +
                    "VALUES ('SEED_PRE_UPGRADE', 'usuario', 'pre-1', '{\"preserved\":true}'::jsonb)");
        }

        // 3. Migrar normalmente hasta la última versión (V4 -> V5 -> V6 -> V7 -> V8 -> V9) sin out-of-order
        Flyway upgradeFlyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .outOfOrder(false)
                .load();
        assertThat(upgradeFlyway.migrate().migrationsExecuted).isEqualTo(6);

        MigrationInfo current = upgradeFlyway.info().current();
        assertThat(current).isNotNull();
        assertThat(current.getVersion().getVersion()).isEqualTo("9");
        assertThat(upgradeFlyway.info().applied())
                .extracting(info -> info.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9");

        // 4. Validar preservación de datos y matriz RBAC en PostgreSQL 16
        try (Connection adminConn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement stmt = adminConn.createStatement()) {

            try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM usuario WHERE username = 'jquispe'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }

            assertThat(findAuthoritiesByRole(adminConn, "BENEFICIARIO"))
                    .containsExactlyInAnyOrder(
                            "BENEFICIARIO_EXPEDIENTE_CONSULTAR",
                            "BENEFICIARIO_DEPOSITO_CONSULTAR",
                            "REPORTE_PROPIO_CONSULTAR",
                            "CONSTANCIA_SOLICITAR"
                    )
                    .doesNotContain(
                            "EXPEDIENTE_CONSULTAR",
                            "REPORTE_CONSULTAR",
                            "DEPOSITO_REGISTRAR",
                            "DEPOSITO_VALIDAR",
                            "ASOCIACION_CONSULTAR",
                            "USUARIO_CREAR",
                            "USUARIO_MODIFICAR",
                            "AUDITORIA_IDENTITY_CONSULTAR",
                            "BENEFICIARIO_VINCULAR_USUARIO"
                    );

            assertThat(findAuthoritiesByRole(adminConn, "ADMINISTRADOR"))
                    .containsExactlyInAnyOrder(
                            "USUARIO_CREAR",
                            "USUARIO_MODIFICAR",
                            "AUDITORIA_IDENTITY_CONSULTAR"
                    )
                    .doesNotContain(
                            "DEPOSITO_REGISTRAR",
                            "DEPOSITO_VALIDAR",
                            "EXPEDIENTE_CONSULTAR",
                            "REPORTE_CONSULTAR",
                            "REPORTE_PROPIO_CONSULTAR",
                            "ASOCIACION_CONSULTAR",
                            "BENEFICIARIO_VINCULAR_USUARIO"
                    );

            assertThat(findAuthoritiesByRole(adminConn, "PERSONAL_JUDICIAL"))
                    .contains("BENEFICIARIO_VINCULAR_USUARIO");

            assertThat(findAuthoritiesByRole(adminConn, "PERSONAL_VALIDADOR"))
                    .doesNotContain("BENEFICIARIO_VINCULAR_USUARIO");

            // El trigger bloquea UPDATE/DELETE/TRUNCATE incluso al propietario identity_admin (SQLSTATE 42501)
            assertThatThrownBy(() -> stmt.execute(
                    "UPDATE auditoria_identity SET operacion = 'ALTERADA' WHERE entidad = 'usuario'"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("solo inserción")
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

            assertThatThrownBy(() -> stmt.execute(
                    "DELETE FROM auditoria_identity WHERE entidad = 'usuario'"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("solo inserción")
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

            assertThatThrownBy(() -> stmt.execute("TRUNCATE TABLE auditoria_identity"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("solo inserción")
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
        }

        // 5. Verificación real conectando como rol runtime identity_app (AC-01, AUD-F3)
        try (Connection appConn = DriverManager.getConnection(
                postgres.getJdbcUrl(), "identity_app", "app_test_pass");
             Statement appStmt = appConn.createStatement()) {

            // identity_app SÍ puede insertar y consultar en auditoria_identity
            appStmt.execute("INSERT INTO auditoria_identity (operacion, entidad, id_entidad, detalles) " +
                    "VALUES ('APP_AUDIT_OK', 'sesion', '123', '{\"ok\":true}'::jsonb)");

            try (ResultSet rs = appStmt.executeQuery(
                    "SELECT COUNT(*) FROM auditoria_identity WHERE operacion = 'APP_AUDIT_OK'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }

            // identity_app NO puede actualizar, eliminar ni truncar registros (SQLSTATE 42501)
            assertThatThrownBy(() -> appStmt.execute(
                    "UPDATE auditoria_identity SET operacion = 'TAMPERED' WHERE operacion = 'APP_AUDIT_OK'"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

            assertThatThrownBy(() -> appStmt.execute(
                    "DELETE FROM auditoria_identity WHERE operacion = 'APP_AUDIT_OK'"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

            assertThatThrownBy(() -> appStmt.execute("TRUNCATE TABLE auditoria_identity"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

            // Verificación transaccional explícita: un fallo de TRUNCATE aborta y revierte la transacción completa
            appConn.setAutoCommit(false);
            try {
                appStmt.execute("INSERT INTO auditoria_identity (operacion, entidad, id_entidad, detalles) " +
                        "VALUES ('TX_ROLLBACK_AUDIT', 'sesion', '999', '{}'::jsonb)");
                assertThatThrownBy(() -> appStmt.execute("TRUNCATE TABLE auditoria_identity"))
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            } finally {
                appConn.rollback();
                appConn.setAutoCommit(true);
            }

            try (ResultSet rs = appStmt.executeQuery(
                    "SELECT COUNT(*) FROM auditoria_identity WHERE operacion = 'TX_ROLLBACK_AUDIT'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
            try (ResultSet rs = appStmt.executeQuery("SELECT COUNT(*) FROM auditoria_identity")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(2);
            }
        }
    }

    @Test
    @DisplayName("AUD-F3: Los triggers protegen contra UPDATE, DELETE y TRUNCATE incluso cuando el rol runtime se crea después de V7/V8")
    void triggersProtectEvenWhenRuntimeRoleCreatedAfterV7AndV8() throws Exception {
        try (PostgreSQLContainer<?> isolatedPg = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("identity_late_role_db")
                .withUsername("identity_admin")
                .withPassword("admin_test_pass")) {
            isolatedPg.start();

            Flyway.configure()
                    .dataSource(isolatedPg.getJdbcUrl(), isolatedPg.getUsername(), isolatedPg.getPassword())
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();

            // Simular creación tardía de identity_app DESPUÉS de V7/V8, incluso con GRANT amplio
            try (Connection adminConn = DriverManager.getConnection(
                    isolatedPg.getJdbcUrl(), isolatedPg.getUsername(), isolatedPg.getPassword());
                 Statement stmt = adminConn.createStatement()) {
                stmt.execute("CREATE ROLE identity_app WITH LOGIN PASSWORD 'late_app_pass'");
                stmt.execute("GRANT CONNECT ON DATABASE identity_late_role_db TO identity_app");
                stmt.execute("GRANT USAGE ON SCHEMA public TO identity_app");
                stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON TABLE auditoria_identity TO identity_app");
                stmt.execute("GRANT USAGE, SELECT ON SEQUENCE auditoria_identity_id_auditoria_seq TO identity_app");
            }

            try (Connection lateAppConn = DriverManager.getConnection(
                    isolatedPg.getJdbcUrl(), "identity_app", "late_app_pass");
                 Statement lateStmt = lateAppConn.createStatement()) {
                lateStmt.execute("INSERT INTO auditoria_identity (operacion, entidad, id_entidad, detalles) " +
                        "VALUES ('LATE_ROLE_OK', 'sesion', '1', '{}'::jsonb)");

                assertThatThrownBy(() -> lateStmt.execute("UPDATE auditoria_identity SET operacion = 'HACK'"))
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

                assertThatThrownBy(() -> lateStmt.execute("DELETE FROM auditoria_identity"))
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

                assertThatThrownBy(() -> lateStmt.execute("TRUNCATE TABLE auditoria_identity"))
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            }
        }
    }

    private List<String> findAuthoritiesByRole(Connection conn, String roleName) throws Exception {
        String sql = """
                SELECT p.codigo_permiso
                FROM rol r
                JOIN rol_permiso rp ON rp.id_rol = r.id_rol
                JOIN permiso p ON p.id_permiso = rp.id_permiso
                WHERE r.nombre_rol = ?
                ORDER BY p.codigo_permiso
                """;
        List<String> authorities = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, roleName);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    authorities.add(rs.getString(1));
                }
            }
        }
        return authorities;
    }
}

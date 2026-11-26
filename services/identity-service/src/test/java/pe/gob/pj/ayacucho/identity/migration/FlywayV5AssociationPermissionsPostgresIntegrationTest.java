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
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verificación de migraciones Flyway V1–V5 en PostgreSQL 16 aislado (Testcontainers)
 * para confirmar que las authorities ASOCIACION_* quedan sembradas con separación estricta.
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Integración PostgreSQL 16 Flyway V1–V5: Matriz ASOCIACION_*")
class FlywayV5AssociationPermissionsPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_v5_test_db")
            .withUsername("identity_admin")
            .withPassword("admin_test_pass");

    @Test
    @DisplayName("Ejecuta migraciones V1 a V5 desde BD vacía y valida matriz de authorities de asociación")
    void flywayV1ToV5SeedsAssociationAuthoritiesWithoutGrantingAdmin() throws Exception {
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("5")
                .load();

        int executed = flyway.migrate().migrationsExecuted;
        assertThat(executed).isGreaterThanOrEqualTo(5);

        MigrationInfo current = flyway.info().current();
        assertThat(current).isNotNull();
        assertThat(current.getVersion().getVersion()).isEqualTo("5");
        assertThat(current.getState().isApplied()).isTrue();

        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            assertThat(findAuthoritiesByRole(conn, "PERSONAL_JUDICIAL"))
                    .containsExactlyInAnyOrder(
                            "DEPOSITO_REGISTRAR",
                            "REPORTE_CONSULTAR",
                            "EXPEDIENTE_CONSULTAR",
                            "ASOCIACION_CONSULTAR",
                            "ASOCIACION_REVOCAR_SOLICITAR")
                    .doesNotContain("ASOCIACION_REVOCAR_VALIDAR", "DEPOSITO_VALIDAR");

            assertThat(findAuthoritiesByRole(conn, "PERSONAL_VALIDADOR"))
                    .containsExactlyInAnyOrder(
                            "DEPOSITO_VALIDAR",
                            "REPORTE_CONSULTAR",
                            "EXPEDIENTE_CONSULTAR",
                            "ASOCIACION_CONSULTAR",
                            "ASOCIACION_REVOCAR_VALIDAR")
                    .doesNotContain("ASOCIACION_REVOCAR_SOLICITAR", "DEPOSITO_REGISTRAR");

            assertThat(findAuthoritiesByRole(conn, "ADMINISTRADOR"))
                    .containsExactlyInAnyOrder("USUARIO_CREAR", "USUARIO_MODIFICAR")
                    .doesNotContain(
                            "ASOCIACION_CONSULTAR",
                            "ASOCIACION_REVOCAR_SOLICITAR",
                            "ASOCIACION_REVOCAR_VALIDAR",
                            "EXPEDIENTE_CONSULTAR",
                            "DEPOSITO_REGISTRAR",
                            "DEPOSITO_VALIDAR");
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

package pe.gob.pj.ayacucho.reports.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import pe.gob.pj.ayacucho.reports.AbstractPostgreSqlIntegrationTest;

import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Seguridad Efectiva y Funciones SECURITY DEFINER (PostgreSQL 16)")
class SecurityDefinerPermissionsIntegrationTest extends AbstractPostgreSqlIntegrationTest {

    private Connection createConnectionAs(String user, String pass) throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), user, pass);
    }

    @Test
    @Order(1)
    @DisplayName("1. reports_app puede ejecutar las funciones autorizadas SECURITY DEFINER")
    void test01_reportsAppPuedeEjecutarFuncionesAutorizadas() throws Exception {
        UUID eventId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        try (Connection conn = createConnectionAs("reports_app", "app_pass")) {
            // 1. fn_registrar_recepcion
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT reports.fn_registrar_recepcion(?, ?, 'RAW_BYTES'::bytea, '" + "a".repeat(64) + "', '{\"k\":\"v\"}'::jsonb, NULL, NULL, true) as id")) {
                ps.setObject(1, now);
                ps.setObject(2, eventId);
                ResultSet rs = ps.executeQuery();
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong("id")).isPositive();
            }

            // 2. fn_adquirir_lease
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT out_resultado, out_lease_token, out_fence_version FROM reports.fn_adquirir_lease(?, 1, ?, '" + "a".repeat(64) + "', 60)")) {
                ps.setObject(1, eventId);
                ps.setObject(2, now);
                ResultSet rs = ps.executeQuery();
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("out_resultado")).isEqualTo("ADQUIRIDO");
            }
        }
    }

    @Test
    @Order(2)
    @DisplayName("2. reports_app NO puede ejecutar DML directo sobre tablas protegidas")
    void test02_reportsAppNoPuedeHacerDmlDirecto() throws Exception {
        try (Connection conn = createConnectionAs("reports_app", "app_pass")) {

            // Intento INSERT directo
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO reports.inbox_deduplicacion (event_id, id_recepcion, received_at, estado_inbox, lease_token, leased_at, first_received_at) " +
                            "VALUES (?, 1, now(), 'RESERVADO', ?, now(), now())")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, UUID.randomUUID());
                assertThatThrownBy(ps::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("permission denied");
            }

            // Intento UPDATE directo
            try (Statement stmt = conn.createStatement()) {
                assertThatThrownBy(() -> stmt.execute("UPDATE reports.inbox_deduplicacion SET estado_inbox = 'ANOMALO'"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("permission denied");
            }

            // Intento DELETE directo
            try (Statement stmt = conn.createStatement()) {
                assertThatThrownBy(() -> stmt.execute("DELETE FROM reports.evento_candidato"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("permission denied");
            }

            // Intento TRUNCATE directo
            try (Statement stmt = conn.createStatement()) {
                assertThatThrownBy(() -> stmt.execute("TRUNCATE TABLE reports.anomalia_evento"))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("permission denied");
            }
        }
    }

    @Test
    @Order(3)
    @DisplayName("3. reports_app NO puede ejecutar DDL ni adoptar el rol reports_owner")
    void test03_reportsAppNoPuedeHacerDdlNiEscalar() throws Exception {
        try (Connection conn = createConnectionAs("reports_app", "app_pass");
             Statement stmt = conn.createStatement()) {

            // Intento DDL
            assertThatThrownBy(() -> stmt.execute("CREATE TABLE reports.hack_table (id INT)"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");

            // Intento SET ROLE
            assertThatThrownBy(() -> stmt.execute("SET ROLE reports_owner"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");
        }
    }

    @Test
    @Order(4)
    @DisplayName("4. El propietario de todas las funciones fn_% en el esquema reports es reports_owner")
    void test04_propietarioDeFuncionesEsReportsOwner() throws Exception {
        try (Connection conn = createConnectionAs("postgres", "postgres_test_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT p.proname, r.rolname " +
                             "FROM pg_proc p " +
                             "JOIN pg_namespace n ON p.pronamespace = n.oid " +
                             "JOIN pg_roles r ON p.proowner = r.oid " +
                             "WHERE n.nspname = 'reports' AND p.proname LIKE 'fn_%'")) {
            ResultSet rs = ps.executeQuery();
            int checkedFunctions = 0;
            while (rs.next()) {
                checkedFunctions++;
                assertThat(rs.getString("rolname")).isEqualTo("reports_owner");
            }
            assertThat(checkedFunctions).isGreaterThanOrEqualTo(7);
        }
    }

    @Test
    @Order(5)
    @DisplayName("5. PUBLIC carece de privilegios de ejecución sobre las funciones seguras")
    void test05_publicCareceDePrivilegiosSobreFunciones() throws Exception {
        try (Connection conn = createConnectionAs("postgres", "postgres_test_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT has_function_privilege('public', 'reports.fn_adquirir_lease(uuid, bigint, timestamp with time zone, character varying, integer)', 'EXECUTE') as priv_lease, " +
                             "has_function_privilege('public', 'reports.fn_transicionar_inbox(uuid, uuid, bigint, character varying, character varying, character varying)', 'EXECUTE') as priv_trans, " +
                             "has_function_privilege('public', 'reports.fn_confirmar_evento(uuid, uuid, bigint)', 'EXECUTE') as priv_conf")) {
            ResultSet rs = ps.executeQuery();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getBoolean("priv_lease")).isFalse();
            assertThat(rs.getBoolean("priv_trans")).isFalse();
            assertThat(rs.getBoolean("priv_conf")).isFalse();
        }
    }

    @Test
    @Order(6)
    @DisplayName("6. Todas las funciones tienen search_path fijado de forma segura a reports, pg_temp")
    void test06_searchPathEsSeguro() throws Exception {
        try (Connection conn = createConnectionAs("postgres", "postgres_test_pass");
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT p.proname, p.proconfig " +
                             "FROM pg_proc p " +
                             "JOIN pg_namespace n ON p.pronamespace = n.oid " +
                             "WHERE n.nspname = 'reports' AND p.proname IN (" +
                             "'fn_adquirir_lock_escritor_compartido', " +
                             "'fn_adquirir_lock_exclusivo_global', " +
                             "'fn_adquirir_lock_corte', " +
                             "'fn_registrar_recepcion', " +
                             "'fn_adquirir_lease', " +
                             "'fn_transicionar_inbox', " +
                             "'fn_confirmar_evento', " +
                             "'fn_renovar_lease', " +
                             "'fn_registrar_candidato', " +
                             "'fn_registrar_anomalia')")) {
            ResultSet rs = ps.executeQuery();
            int verified = 0;
            while (rs.next()) {
                Array proconfig = rs.getArray("proconfig");
                assertThat(proconfig).isNotNull();
                String[] configEntries = (String[]) proconfig.getArray();
                boolean hasSafeSearchPath = false;
                for (String entry : configEntries) {
                    if (entry.replace(" ", "").equalsIgnoreCase("search_path=reports,pg_temp")) {
                        hasSafeSearchPath = true;
                        break;
                    }
                }
                assertThat(hasSafeSearchPath).as("Función %s debe tener search_path=reports, pg_temp", rs.getString("proname")).isTrue();
                verified++;
            }
            assertThat(verified).isGreaterThanOrEqualTo(7);
        }
    }
}

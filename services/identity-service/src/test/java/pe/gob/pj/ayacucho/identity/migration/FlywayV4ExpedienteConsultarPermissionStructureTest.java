package pe.gob.pj.ayacucho.identity.migration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pruebas unitarias de estructura DML para la migración Flyway
 * {@code V4__seed_expediente_consultar_permission.sql} (TASK-RBAC-02 §2.3).
 */
@DisplayName("Pruebas Unitarias de Estructura DML: V4__seed_expediente_consultar_permission.sql")
class FlywayV4ExpedienteConsultarPermissionStructureTest {

    private String readV4MigrationSql() throws Exception {
        ClassPathResource resource = new ClassPathResource(
                "db/migration/V4__seed_expediente_consultar_permission.sql");
        assertThat(resource.exists()).isTrue();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }

    @Test
    @DisplayName("La migración V4 existe y registra el permiso EXPEDIENTE_CONSULTAR en el módulo EXPEDIENTES")
    void v4ScriptSeedsExpedienteConsultarPermissionIdempotently() throws Exception {
        String sql = readV4MigrationSql();

        assertThat(sql).isNotEmpty();
        assertThat(sql).contains("V4__seed_expediente_consultar_permission.sql");
        assertThat(sql).contains("INSERT INTO permiso (codigo_permiso, descripcion, modulo) VALUES");
        assertThat(sql).contains("'EXPEDIENTE_CONSULTAR'");
        assertThat(sql).contains("'EXPEDIENTES'");
        assertThat(sql).contains("ON CONFLICT (codigo_permiso) DO NOTHING;");
    }

    @Test
    @DisplayName("Asigna EXPEDIENTE_CONSULTAR únicamente a PERSONAL_JUDICIAL y PERSONAL_VALIDADOR")
    void v4ScriptAssignsPermissionOnlyToJudicialRoles() throws Exception {
        String sql = readV4MigrationSql();

        assertThat(sql).contains("INSERT INTO rol_permiso (id_rol, id_permiso)");
        assertThat(sql).contains("r.nombre_rol IN ('PERSONAL_JUDICIAL', 'PERSONAL_VALIDADOR')");
        assertThat(sql).contains("p.codigo_permiso = 'EXPEDIENTE_CONSULTAR'");
        assertThat(sql).contains("ON CONFLICT (id_rol, id_permiso) DO NOTHING;");
        assertThat(sql).doesNotContain("WHERE r.nombre_rol = 'ADMINISTRADOR'");
        assertThat(sql).doesNotContain("'ADMINISTRADOR'");
    }
}

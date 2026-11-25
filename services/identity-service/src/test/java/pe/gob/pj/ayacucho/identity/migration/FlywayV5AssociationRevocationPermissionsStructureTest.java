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
 * {@code V5__add_association_revocation_permissions.sql} (TASK-RBAC-04 §3).
 */
@DisplayName("Pruebas Unitarias de Estructura DML: V5__add_association_revocation_permissions.sql")
class FlywayV5AssociationRevocationPermissionsStructureTest {

    private String readV5MigrationSql() throws Exception {
        ClassPathResource resource = new ClassPathResource(
                "db/migration/V5__add_association_revocation_permissions.sql");
        assertThat(resource.exists()).isTrue();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }

    @Test
    @DisplayName("V5 inserta las 3 authorities de asociación en el catálogo permiso de forma idempotente")
    void v5SeedsThreeAssociationPermissionsIdempotently() throws Exception {
        String sql = readV5MigrationSql();

        assertThat(sql).contains("V5__add_association_revocation_permissions.sql");
        assertThat(sql).contains("INSERT INTO permiso (codigo_permiso, descripcion, modulo) VALUES");
        assertThat(sql).contains("'ASOCIACION_CONSULTAR'");
        assertThat(sql).contains("'ASOCIACION_REVOCAR_SOLICITAR'");
        assertThat(sql).contains("'ASOCIACION_REVOCAR_VALIDAR'");
        assertThat(sql).contains("'JUDICIAL'");
        assertThat(sql).contains("ON CONFLICT (codigo_permiso) DO NOTHING;");
    }

    @Test
    @DisplayName("V5 respeta separación de funciones y excluye estrictamente a ADMINISTRADOR")
    void v5AssignsPermissionsWithFourEyesSeparationAndExcludesAdmin() throws Exception {
        String sql = readV5MigrationSql();

        assertThat(sql).contains("WHERE r.nombre_rol = 'PERSONAL_JUDICIAL'");
        assertThat(sql).contains("p.codigo_permiso IN ('ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_SOLICITAR')");
        assertThat(sql).contains("WHERE r.nombre_rol = 'PERSONAL_VALIDADOR'");
        assertThat(sql).contains("p.codigo_permiso IN ('ASOCIACION_CONSULTAR', 'ASOCIACION_REVOCAR_VALIDAR')");
        assertThat(sql).contains("ON CONFLICT (id_rol, id_permiso) DO NOTHING;");
        assertThat(sql).doesNotContain("WHERE r.nombre_rol = 'ADMINISTRADOR'");
        assertThat(sql).doesNotContain("r.nombre_rol IN ('ADMINISTRADOR'");
    }
}

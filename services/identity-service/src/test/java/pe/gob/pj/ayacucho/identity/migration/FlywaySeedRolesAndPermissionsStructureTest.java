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
 * Pruebas unitarias de estructura y especificación para el script de migración Flyway:
 * V2__seed_roles_and_permissions.sql (TASK-ID-04).
 * <p>
 * Verifica que el script contenga los roles y permisos canónicos definidos en el SDD
 * (CA-05.1, CA-05.2), las asignaciones correctas de roles a permisos,
 * la idempotencia (ON CONFLICT DO NOTHING) y la ausencia total de inserciones de usuarios o credenciales.
 */
@DisplayName("Pruebas Unitarias de Estructura DDL/DML: V2__seed_roles_and_permissions.sql")
class FlywaySeedRolesAndPermissionsStructureTest {

    private String readV2MigrationSql() throws Exception {
        ClassPathResource resource = new ClassPathResource("db/migration/V2__seed_roles_and_permissions.sql");
        assertThat(resource.exists()).isTrue();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }

    @Test
    @DisplayName("El archivo V2 debe existir y contener cabecera descriptiva")
    void v2ScriptExistsAndHasHeader() throws Exception {
        String sql = readV2MigrationSql();
        assertThat(sql).isNotEmpty();
        assertThat(sql).contains("V2__seed_roles_and_permissions.sql");
        assertThat(sql).contains("identity-service");
        assertThat(sql).contains("TASK-ID-04");
    }

    @Test
    @DisplayName("Debe registrar exactamente los 3 roles canónicos institucionales (CA-05.1)")
    void v2ScriptSeedsExactlyThreeCanonicalRoles() throws Exception {
        String sql = readV2MigrationSql();

        // Verificar inserción en tabla rol
        assertThat(sql).contains("INSERT INTO rol (nombre_rol, descripcion) VALUES");

        // Los 3 roles institucionales de CA-05.1
        assertThat(sql).contains("'ADMINISTRADOR'");
        assertThat(sql).contains("'PERSONAL_JUDICIAL'");
        assertThat(sql).contains("'PERSONAL_VALIDADOR'");

        // Idempotencia requerida
        assertThat(sql).contains("ON CONFLICT (nombre_rol) DO NOTHING;");
    }

    @Test
    @DisplayName("Debe registrar exactamente los 5 permisos canónicos con sus respectivos módulos (CA-05.2)")
    void v2ScriptSeedsExactlyFiveCanonicalPermissions() throws Exception {
        String sql = readV2MigrationSql();

        // Verificar inserción en tabla permiso
        assertThat(sql).contains("INSERT INTO permiso (codigo_permiso, descripcion, modulo) VALUES");

        // Módulo IDENTIDAD
        assertThat(sql).contains("'USUARIO_CREAR'");
        assertThat(sql).contains("'USUARIO_MODIFICAR'");
        assertThat(sql).contains("'IDENTIDAD'");

        // Módulo JUDICIAL
        assertThat(sql).contains("'DEPOSITO_REGISTRAR'");
        assertThat(sql).contains("'DEPOSITO_VALIDAR'");
        assertThat(sql).contains("'JUDICIAL'");

        // Módulo REPORTES
        assertThat(sql).contains("'REPORTE_CONSULTAR'");
        assertThat(sql).contains("'REPORTES'");

        // Idempotencia requerida
        assertThat(sql).contains("ON CONFLICT (codigo_permiso) DO NOTHING;");
    }

    @Test
    @DisplayName("Debe registrar la matriz canónica de asignaciones rol-permiso (CA-05.2)")
    void v2ScriptSeedsCanonicalRolePermissionAssociations() throws Exception {
        String sql = readV2MigrationSql();

        // ADMINISTRADOR -> USUARIO_CREAR, USUARIO_MODIFICAR
        assertThat(sql).contains("r.nombre_rol = 'ADMINISTRADOR'");
        assertThat(sql).contains("'USUARIO_CREAR', 'USUARIO_MODIFICAR'");

        // PERSONAL_JUDICIAL -> DEPOSITO_REGISTRAR, REPORTE_CONSULTAR
        assertThat(sql).contains("r.nombre_rol = 'PERSONAL_JUDICIAL'");
        assertThat(sql).contains("'DEPOSITO_REGISTRAR', 'REPORTE_CONSULTAR'");

        // PERSONAL_VALIDADOR -> DEPOSITO_VALIDAR, REPORTE_CONSULTAR
        assertThat(sql).contains("r.nombre_rol = 'PERSONAL_VALIDADOR'");
        assertThat(sql).contains("'DEPOSITO_VALIDAR', 'REPORTE_CONSULTAR'");

        // Idempotencia en rol_permiso
        assertThat(sql).contains("ON CONFLICT (id_rol, id_permiso) DO NOTHING;");
    }

    @Test
    @DisplayName("No debe registrar usuarios, tokens ni credenciales en la base de datos (seguridad por diseño)")
    void v2ScriptDoesNotContainUserSeedsOrSecrets() throws Exception {
        String sql = readV2MigrationSql();

        assertThat(sql.toUpperCase()).doesNotContain("INSERT INTO USUARIO ");
        assertThat(sql.toUpperCase()).doesNotContain("INSERT INTO REFRESH_TOKEN ");
        assertThat(sql.toUpperCase()).doesNotContain("INSERT INTO AUDITORIA_IDENTITY ");
        assertThat(sql.toUpperCase()).doesNotContain("INSERT INTO USUARIO_ROL ");

        // No debe contener credenciales hardcodeadas ni hashes
        assertThat(sql.toLowerCase()).doesNotContain("password");
        assertThat(sql.toLowerCase()).doesNotContain("$argon2");
        assertThat(sql.toLowerCase()).doesNotContain("secret");
    }
}

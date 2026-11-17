package pe.gob.pj.ayacucho.identity.migration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Pruebas Unitarias de Especificación DDL: V1__init_identity_schema.sql")
class FlywayMigrationScriptStructureTest {

    private String readMigrationSql() throws Exception {
        ClassPathResource resource = new ClassPathResource("db/migration/V1__init_identity_schema.sql");
        assertThat(resource.exists()).isTrue();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }

    @Test
    @DisplayName("Debe definir exactamente las 7 tablas canónicas de Identity Service")
    void scriptDefinesExactlySevenCanonicalTables() throws Exception {
        String sql = readMigrationSql();

        Pattern pattern = Pattern.compile("CREATE\\s+TABLE\\s+([a-zA-Z_]+)", Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(sql);

        List<String> tables = new ArrayList<>();
        while (matcher.find()) {
            tables.add(matcher.group(1).toLowerCase());
        }

        assertThat(tables).containsExactly(
                "usuario",
                "rol",
                "permiso",
                "usuario_rol",
                "rol_permiso",
                "refresh_token",
                "auditoria_identity"
        );
    }

    @Test
    @DisplayName("La tabla usuario debe respetar la nomenclatura canónica y no contener DNI, tipo_usuario ni contadores")
    void usuarioTableConformsToCanonicalSpecification() throws Exception {
        String sql = readMigrationSql();

        // Extraer el bloque CREATE TABLE usuario (...)
        Pattern pattern = Pattern.compile("CREATE\\s+TABLE\\s+usuario\\s*\\((.*?)\\);", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher matcher = pattern.matcher(sql);
        assertThat(matcher.find()).isTrue();
        String usuarioBody = matcher.group(1).toLowerCase();

        // Atributos obligatorios canónicos
        assertThat(usuarioBody).contains("id_usuario uuid default gen_random_uuid() primary key");
        assertThat(usuarioBody).contains("nombres varchar(100) not null");
        assertThat(usuarioBody).contains("apellidos varchar(100) not null");
        assertThat(usuarioBody).contains("username varchar(50) not null unique");
        assertThat(usuarioBody).contains("correo varchar(150) not null unique");
        assertThat(usuarioBody).contains("password_hash varchar(255) not null");
        assertThat(usuarioBody).contains("estado boolean not null default true");
        assertThat(usuarioBody).contains("creado_en timestamptz not null default current_timestamp");
        assertThat(usuarioBody).contains("actualizado_en timestamptz not null default current_timestamp");

        // Restricciones negativas obligatorias
        assertThat(usuarioBody).doesNotContain("dni");
        assertThat(usuarioBody).doesNotContain("tipo_usuario");
        assertThat(usuarioBody).doesNotContain("intentos_fallidos");
        assertThat(usuarioBody).doesNotContain("bloqueado_hasta");
    }

    @Test
    @DisplayName("La tabla refresh_token debe almacenar hash SHA-256 (64 hex) y FK con ON DELETE CASCADE")
    void refreshTokenTableConformsToSpecification() throws Exception {
        String sql = readMigrationSql();

        Pattern pattern = Pattern.compile("CREATE\\s+TABLE\\s+refresh_token\\s*\\((.*?)\\);", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher matcher = pattern.matcher(sql);
        assertThat(matcher.find()).isTrue();
        String body = matcher.group(1).toLowerCase();

        assertThat(body).contains("id_refresh_token uuid default gen_random_uuid() primary key");
        assertThat(body).contains("id_usuario uuid not null references usuario(id_usuario) on delete cascade");
        assertThat(body).contains("token_hash varchar(64) not null unique");
        assertThat(body).contains("expira_en timestamptz not null");
        assertThat(body).contains("revocado boolean not null default false");
    }

    @Test
    @DisplayName("La tabla auditoria_identity debe tener id BIGSERIAL, detalles JSONB y fecha TIMESTAMPTZ")
    void auditoriaIdentityTableConformsToSpecification() throws Exception {
        String sql = readMigrationSql();

        Pattern pattern = Pattern.compile("CREATE\\s+TABLE\\s+auditoria_identity\\s*\\((.*?)\\);", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher matcher = pattern.matcher(sql);
        assertThat(matcher.find()).isTrue();
        String body = matcher.group(1).toLowerCase();

        assertThat(body).contains("id_auditoria bigserial primary key");
        assertThat(body).contains("detalles jsonb");
        assertThat(body).contains("fecha_operacion timestamptz not null default current_timestamp");
    }

    @Test
    @DisplayName("Debe definir todos los índices requeridos por la especificación de diseño")
    void indexesAreProperlyDeclared() throws Exception {
        String sql = readMigrationSql();

        assertThat(sql).containsIgnoringCase("CREATE INDEX idx_usuario_username ON usuario (username);");
        assertThat(sql).containsIgnoringCase("CREATE INDEX idx_usuario_correo ON usuario (correo);");
        assertThat(sql).containsIgnoringCase("CREATE INDEX idx_refresh_token_hash ON refresh_token (token_hash);");
        assertThat(sql).containsIgnoringCase("CREATE INDEX idx_refresh_token_usuario ON refresh_token (id_usuario);");
        assertThat(sql).containsIgnoringCase("CREATE INDEX idx_auditoria_identity_fecha ON auditoria_identity (fecha_operacion);");
        assertThat(sql).containsIgnoringCase("CREATE INDEX idx_auditoria_identity_usuario ON auditoria_identity (id_usuario_operacion);");
    }
}

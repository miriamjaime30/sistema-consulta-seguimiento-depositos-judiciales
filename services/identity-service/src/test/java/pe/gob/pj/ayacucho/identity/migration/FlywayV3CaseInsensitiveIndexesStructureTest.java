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
 * Pruebas unitarias de estructura para el script Flyway V3__case_insensitive_unique_indexes.sql
 * (TASK-ID-15, H-ID11-04).
 */
@DisplayName("Pruebas Unitarias de Estructura DDL: V3__case_insensitive_unique_indexes.sql")
class FlywayV3CaseInsensitiveIndexesStructureTest {

    private String readV3MigrationSql() throws Exception {
        ClassPathResource resource = new ClassPathResource("db/migration/V3__case_insensitive_unique_indexes.sql");
        assertThat(resource.exists()).isTrue();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }

    @Test
    @DisplayName("El script V3 debe existir y contener cabecera descriptiva de H-ID11-04")
    void v3ScriptExistsAndHasHeader() throws Exception {
        String sql = readV3MigrationSql();
        assertThat(sql).isNotEmpty();
        assertThat(sql).contains("V3__case_insensitive_unique_indexes.sql");
        assertThat(sql).contains("H-ID11-04");
    }

    @Test
    @DisplayName("Debe contener la normalización preventiva de datos existentes a minúsculas")
    void v3ScriptNormalizesExistingData() throws Exception {
        String sql = readV3MigrationSql();
        assertThat(sql).containsIgnoringCase("UPDATE usuario");
        assertThat(sql).containsIgnoringCase("username = LOWER(TRIM(username))");
        assertThat(sql).containsIgnoringCase("correo = LOWER(TRIM(correo))");
    }

    @Test
    @DisplayName("Debe crear los índices únicos funcionales sobre LOWER(username) y LOWER(correo)")
    void v3ScriptCreatesFunctionalUniqueIndexes() throws Exception {
        String sql = readV3MigrationSql();
        assertThat(sql).containsIgnoringCase("CREATE UNIQUE INDEX IF NOT EXISTS uq_usuario_username_lower ON usuario (LOWER(username));");
        assertThat(sql).containsIgnoringCase("CREATE UNIQUE INDEX IF NOT EXISTS uq_usuario_correo_lower ON usuario (LOWER(correo));");
    }
}

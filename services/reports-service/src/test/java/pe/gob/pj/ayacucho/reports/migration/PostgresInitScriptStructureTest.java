package pe.gob.pj.ayacucho.reports.migration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Validación Estructural y de Seguridad del Script PostgreSQL (01-init-databases.sql)")
class PostgresInitScriptStructureTest {

    private static String scriptContent;
    private static String normalizedScript;

    @BeforeAll
    static void loadScript() throws IOException {
        File file = new File("../../docker/postgres/01-init-databases.sql");
        if (!file.exists()) {
            file = new File("docker/postgres/01-init-databases.sql");
        }
        assertThat(file).as("El archivo 01-init-databases.sql debe existir").exists();
        scriptContent = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        normalizedScript = scriptContent.replaceAll("\\s+", " ");
    }

    @Nested
    @DisplayName("1. Existencia y Declaración de Roles de reports-service")
    class RoleDeclarationTests {

        @Test
        @DisplayName("Debe declarar reports_admin con LOGIN y NOCREATEDB")
        void declaresReportsAdmin() {
            assertThat(normalizedScript)
                    .contains("CREATE ROLE reports_admin WITH LOGIN")
                    .contains("ALTER ROLE reports_admin WITH PASSWORD")
                    .contains("rolname = 'reports_admin'");
        }

        @Test
        @DisplayName("Debe declarar reports_owner con NOLOGIN y NOCREATEDB")
        void declaresReportsOwner() {
            assertThat(normalizedScript)
                    .contains("CREATE ROLE reports_owner NOLOGIN NOCREATEDB")
                    .contains("ALTER ROLE reports_owner NOLOGIN NOCREATEDB")
                    .contains("rolname = 'reports_owner'");

            // Garantizar que NO posee LOGIN
            assertThat(normalizedScript)
                    .doesNotContain("CREATE ROLE reports_owner WITH LOGIN")
                    .doesNotContain("ALTER ROLE reports_owner WITH LOGIN");
        }

        @Test
        @DisplayName("Debe declarar reports_migrator con LOGIN y membresía en reports_owner")
        void declaresReportsMigratorWithMembership() {
            assertThat(normalizedScript)
                    .contains("CREATE ROLE reports_migrator WITH LOGIN")
                    .contains("rolname = 'reports_migrator'")
                    .contains("GRANT reports_owner TO reports_migrator;");
        }

        @Test
        @DisplayName("Debe declarar reports_app con LOGIN y NOCREATEDB")
        void declaresReportsApp() {
            assertThat(normalizedScript)
                    .contains("CREATE ROLE reports_app WITH LOGIN")
                    .contains("rolname = 'reports_app'");
        }
    }

    @Nested
    @DisplayName("2. Orden y Dependencias de Inicialización")
    class InitializationOrderTests {

        @Test
        @DisplayName("La creación de roles debe preceder a la creación de bases de datos y esquemas")
        void roleCreationPrecedesDatabaseCreation() {
            int rolesIndex = scriptContent.indexOf("1. Creación de Roles de Administración");
            int dbIndex = scriptContent.indexOf("2. Creación de Bases de Datos Lógicas");
            int isolationIndex = scriptContent.indexOf("3. Aislamiento Estricto de Conexión");
            int schemaIndex = scriptContent.indexOf("6. Configuración de Esquema y Privilegios: reports_db");

            assertThat(rolesIndex).as("Sección de roles debe existir").isGreaterThanOrEqualTo(0);
            assertThat(dbIndex).as("Sección de bases de datos debe existir").isGreaterThan(rolesIndex);
            assertThat(isolationIndex).as("Sección de aislamiento debe existir").isGreaterThan(dbIndex);
            assertThat(schemaIndex).as("Sección de esquema reports debe existir").isGreaterThan(isolationIndex);
        }
    }

    @Nested
    @DisplayName("3. Privilegios a Nivel de Base de Datos reports_db")
    class DatabasePrivilegesTests {

        @Test
        @DisplayName("Debe revocar CONNECT a PUBLIC en reports_db")
        void revokesConnectFromPublic() {
            assertThat(normalizedScript).contains("REVOKE CONNECT ON DATABASE reports_db FROM PUBLIC;");
        }

        @Test
        @DisplayName("Debe conceder CONNECT y CREATE a reports_owner y reports_migrator")
        void grantsConnectAndCreateToOwnerAndMigrator() {
            assertThat(normalizedScript)
                    .contains("GRANT CONNECT, CREATE ON DATABASE reports_db TO reports_owner;")
                    .contains("GRANT CONNECT, CREATE ON DATABASE reports_db TO reports_migrator;");
        }

        @Test
        @DisplayName("Debe conceder CONNECT a reports_app y reports_admin")
        void grantsConnectToAppAndAdmin() {
            assertThat(normalizedScript)
                    .contains("GRANT CONNECT ON DATABASE reports_db TO reports_app;")
                    .contains("GRANT CONNECT ON DATABASE reports_db TO reports_admin;");
        }
    }

    @Nested
    @DisplayName("4. Configuración del Esquema reports y Principio de Mínimo Privilegio")
    class SchemaConfigurationTests {

        @Test
        @DisplayName("Debe crear el esquema reports con AUTHORIZATION reports_owner")
        void createsSchemaReportsWithOwner() {
            assertThat(normalizedScript)
                    .contains("CREATE SCHEMA IF NOT EXISTS reports AUTHORIZATION reports_owner;");
        }

        @Test
        @DisplayName("Debe otorgar USAGE y CREATE a reports_migrator sobre el esquema reports")
        void grantsUsageAndCreateToMigrator() {
            assertThat(normalizedScript)
                    .contains("GRANT USAGE, CREATE ON SCHEMA reports TO reports_migrator;");
        }

        @Test
        @DisplayName("Debe otorgar USAGE a reports_app sobre el esquema reports")
        void grantsUsageToApp() {
            assertThat(normalizedScript)
                    .contains("GRANT USAGE ON SCHEMA reports TO reports_app;");
        }

        @Test
        @DisplayName("reports_app NO debe recibir permisos directos de DML en tablas de reports")
        void noDirectDmlOnReportsTablesForApp() {
            assertThat(normalizedScript)
                    .doesNotContain("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA reports TO reports_app")
                    .doesNotContain("GRANT SELECT ON ALL TABLES IN SCHEMA reports TO reports_app");
        }

        @Test
        @DisplayName("Debe revocar privilegios del esquema public a reports_app en reports_db")
        void revokesPublicSchemaFromAppInReportsDb() {
            assertThat(normalizedScript)
                    .contains("REVOKE ALL ON SCHEMA public FROM reports_app;");
        }
    }

    @Nested
    @DisplayName("5. Gestión de Secretos y Parametrización Segura")
    class SecretManagementTests {

        @Test
        @DisplayName("Debe cargar contraseñas mediante \\getenv para todos los roles de reports")
        void loadsSecretsUsingGetenv() {
            assertThat(scriptContent)
                    .contains("\\getenv REPORTS_ADMIN_PASS REPORTS_DB_ADMIN_PASSWORD")
                    .contains("\\getenv REPORTS_MIGRATOR_PASS REPORTS_DB_MIGRATOR_PASSWORD")
                    .contains("\\getenv REPORTS_APP_PASS REPORTS_DB_PASSWORD");
        }

        @Test
        @DisplayName("Debe utilizar format() y \\gexec para interpolación segura sin credenciales fijas en DDL")
        void usesFormatAndGexec() {
            assertThat(normalizedScript)
                    .contains("format('CREATE ROLE reports_migrator WITH LOGIN PASSWORD %L NOCREATEDB', :'REPORTS_MIGRATOR_PASS')")
                    .contains("format('CREATE ROLE reports_app WITH LOGIN PASSWORD %L NOCREATEDB', :'REPORTS_APP_PASS')")
                    .contains("format('CREATE ROLE reports_admin WITH LOGIN PASSWORD %L NOCREATEDB', :'REPORTS_ADMIN_PASS')");
        }
    }
}

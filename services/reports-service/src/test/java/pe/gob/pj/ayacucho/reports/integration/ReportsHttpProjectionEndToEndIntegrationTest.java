package pe.gob.pj.ayacucho.reports.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TASK-INT-07: Prueba de Integración Funcional End-to-End sobre Proyecciones PostgreSQL 16.
 *
 * Demuestra el recorrido completo:
 * JWT (RS256 con claims canónicos de Identity) -> HTTP Request -> Filtro de Seguridad ->
 * Controlador REST -> Funciones V8 en PostgreSQL 16 -> Respuesta HTTP (200 / 403 / 401 / 404 / 400).
 *
 * Utiliza las proyecciones y funciones SQL V8 generadas sobre el esquema Flyway V1-V8:
 * - fn_consultar_timeline_expediente(id)
 * - fn_consultar_resumen_expediente(id)
 * - fn_obtener_metricas_anomalias()
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class ReportsHttpProjectionEndToEndIntegrationTest {

    private static final String ISSUER = "https://pj.ayacucho.gob.pe/identity";
    private static final String KEY_ID = "identity-2026-v1";

    public static final Long EXPEDIENTE_ID = 120501L;
    public static final String NUMERO_EXPEDIENTE = "00123-2024-0-0501-JR-CI-01";

    private static final UUID JUDICIAL_USER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ADMIN_USER_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private static RSAKey rsaJwk;
    private static JWSSigner signer;
    private static final ObjectMapper objectMapper = new ObjectMapper();

    private static HttpServer jwksHttpServer;
    private static int jwksPort;

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("reports_test_db")
            .withUsername("postgres")
            .withPassword("postgres_master_pass");

    private static JdbcTemplate adminJdbcTemplate;

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    private static String tokenPersonalJudicial;
    private static String tokenAdministrador;

    @BeforeAll
    static void setUpAll() throws Exception {
        // 1. Inicializar roles de base de datos para PostgreSQL 16
        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement stmt = conn.createStatement()) {

            stmt.execute("DO $$\n" +
                    "BEGIN\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_owner') THEN\n" +
                    "        CREATE ROLE reports_owner NOLOGIN;\n" +
                    "    END IF;\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_migrator') THEN\n" +
                    "        CREATE ROLE reports_migrator WITH LOGIN PASSWORD 'migrator_pass' IN ROLE reports_owner;\n" +
                    "    END IF;\n" +
                    "    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'reports_app') THEN\n" +
                    "        CREATE ROLE reports_app WITH LOGIN PASSWORD 'app_pass' NOCREATEDB;\n" +
                    "    END IF;\n" +
                    "END\n" +
                    "$$;\n" +
                    "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName() + " TO reports_owner;\n" +
                    "GRANT CONNECT, CREATE ON DATABASE " + postgres.getDatabaseName() + " TO reports_migrator;\n" +
                    "GRANT CONNECT ON DATABASE " + postgres.getDatabaseName() + " TO reports_app;\n" +
                    "CREATE SCHEMA IF NOT EXISTS reports AUTHORIZATION reports_owner;");
        }

        // 2. Ejecutar todas las migraciones Flyway V1-V8 como reports_migrator
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
                .schemas("reports")
                .locations("classpath:db/migration")
                .baselineOnMigrate(false)
                .cleanDisabled(false)
                .load();
        flyway.migrate();

        // 3. JdbcTemplate administrativo para sembrar proyecciones
        adminJdbcTemplate = new JdbcTemplate(
                new DriverManagerDataSource(postgres.getJdbcUrl(), "reports_migrator", "migrator_pass")
        );

        // 4. Generar par de claves RSA 2048 de prueba
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();

        rsaJwk = new RSAKey.Builder((RSAPublicKey) kp.getPublic())
                .privateKey((RSAPrivateKey) kp.getPrivate())
                .keyID(KEY_ID)
                .build();
        signer = new RSASSASigner(rsaJwk);

        // 5. Servidor HTTP ligero embebido de Java SE para endpoint JWKS
        jwksHttpServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        jwksHttpServer.createContext("/.well-known/jwks.json", exchange -> {
            try {
                JWKSet jwkSet = new JWKSet(rsaJwk.toPublicJWK());
                byte[] responseBytes = objectMapper.writeValueAsString(jwkSet.toJSONObject()).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, responseBytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(responseBytes);
                }
            } catch (Exception e) {
                exchange.sendResponseHeaders(500, -1);
            }
        });
        jwksHttpServer.start();
        jwksPort = jwksHttpServer.getAddress().getPort();

        // 6. Generar tokens auténticos con claims canónicos de Identity
        tokenPersonalJudicial = buildJwt(JUDICIAL_USER_ID, "operador.judicial",
                List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "REPORTE_CONSULTAR"));

        tokenAdministrador = buildJwt(ADMIN_USER_ID, "admin.general",
                List.of("ADMINISTRADOR"),
                List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));
    }

    @AfterAll
    static void tearDownAll() {
        if (jwksHttpServer != null) {
            try { jwksHttpServer.stop(0); } catch (Exception ignored) {}
        }
    }

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "reports_app");
        registry.add("spring.datasource.password", () -> "app_pass");
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("security.jwt.jwks-uri", () -> "http://localhost:" + jwksPort + "/.well-known/jwks.json");
        registry.add("security.jwt.expected-issuer", () -> ISSUER);
        // Deshabilitar consumo activo AMQP en este contexto HTTP
        registry.add("amqp.inbox.consumer.enabled", () -> "false");
        registry.add("app.rabbitmq.listener.enabled", () -> "false");
        registry.add("app.inbox.sweeper.enabled", () -> "false");
        registry.add("app.inbox.dlq-publisher.enabled", () -> "false");
        registry.add("spring.rabbitmq.host", () -> "localhost");
        registry.add("spring.rabbitmq.port", () -> "5672");
    }

    @BeforeEach
    void seedProjectionData() {
        // Limpiar datos previos con permisos de administrador
        adminJdbcTemplate.execute("DELETE FROM reports.anomalia_evento WHERE true");
        adminJdbcTemplate.execute("DELETE FROM reports.evento_candidato WHERE true");
        adminJdbcTemplate.execute("DELETE FROM reports.inbox_deduplicacion WHERE true");
        adminJdbcTemplate.execute("DELETE FROM reports.inbox_recepcion_amqp WHERE true");

        // Insertar datos del expediente 120501: versiones 1 y 2
        UUID event1Id = UUID.randomUUID();
        UUID event2Id = UUID.randomUUID();

        String payloadV1 = "{\"numeroExpediente\":\"" + NUMERO_EXPEDIENTE + "\",\"codigoDistritoJudicial\":\"0501\"," +
                "\"tipoOrgano\":\"JUZGADO ESPECIALIZADO\",\"especialidad\":\"CIVIL\",\"numeroJuzgado\":\"01\"," +
                "\"estado\":\"EN_TRAMITE\",\"materia\":\"INDEMNIZACION\"," +
                "\"fechaRegistro\":\"2026-11-20T10:00:00Z\",\"fechaActualizacion\":\"2026-11-20T10:00:00Z\"}";

        String payloadV2 = "{\"numeroExpediente\":\"" + NUMERO_EXPEDIENTE + "\",\"codigoDistritoJudicial\":\"0501\"," +
                "\"tipoOrgano\":\"JUZGADO ESPECIALIZADO\",\"especialidad\":\"CIVIL\",\"numeroJuzgado\":\"01\"," +
                "\"estado\":\"EN_EJECUCION\",\"materia\":\"INDEMNIZACION\"," +
                "\"fechaRegistro\":\"2026-11-20T10:00:00Z\",\"fechaActualizacion\":\"2026-11-21T10:00:00Z\"}";

        adminJdbcTemplate.execute(String.format("""
                INSERT INTO reports.evento_candidato (
                    event_id, aggregate_type, aggregate_id, aggregate_version, payload,
                    canonical_hash, byte_length, causal_status
                ) VALUES
                ('%s', 'expediente', '%d', 1, '%s'::jsonb, '%s', 120, 'PROCESADO'),
                ('%s', 'expediente', '%d', 2, '%s'::jsonb, '%s', 120, 'PROCESADO');
                """,
                event1Id, EXPEDIENTE_ID, payloadV1, "1".repeat(64),
                event2Id, EXPEDIENTE_ID, payloadV2, "2".repeat(64)
        ));
    }

    private String getBaseUrl() {
        return "http://localhost:" + port;
    }

    private HttpHeaders createHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return headers;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Pruebas End-to-End con PostgreSQL 16
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("01. Endpoint Timeline: consulta exitosa sobre función V8 en PostgreSQL 16 con REPORTE_CONSULTAR")
    void test01_consultarTimelineExitosoPostgresV8() {
        HttpEntity<Void> request = new HttpEntity<>(createHeaders(tokenPersonalJudicial));
        ResponseEntity<String> response = restTemplate.exchange(
                getBaseUrl() + "/api/v1/reports/expedientes/" + EXPEDIENTE_ID + "/timeline",
                HttpMethod.GET, request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"expedienteId\":" + EXPEDIENTE_ID);
        assertThat(response.getBody()).contains("\"numeroExpediente\":\"" + NUMERO_EXPEDIENTE + "\"");
        assertThat(response.getBody()).contains("\"totalVersionesRegistradas\":2");
        assertThat(response.getBody()).contains("\"historialCompleto\":true");
    }

    @Test
    @Order(2)
    @DisplayName("02. Endpoint Resumen: consulta exitosa sobre función V8 en PostgreSQL 16 con REPORTE_CONSULTAR")
    void test02_consultarResumenExitosoPostgresV8() {
        HttpEntity<Void> request = new HttpEntity<>(createHeaders(tokenPersonalJudicial));
        ResponseEntity<String> response = restTemplate.exchange(
                getBaseUrl() + "/api/v1/reports/expedientes/" + EXPEDIENTE_ID + "/resumen",
                HttpMethod.GET, request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"expedienteId\":" + EXPEDIENTE_ID);
        assertThat(response.getBody()).contains("\"ultimaVersion\":2");
        assertThat(response.getBody()).contains("\"esHistorialCompleto\":true");
        assertThat(response.getBody()).contains("\"tieneAnomalias\":false");
    }

    @Test
    @Order(3)
    @DisplayName("03. Endpoint Timeline: usuario ADMINISTRADOR sin REPORTE_CONSULTAR recibe HTTP 403 Forbidden")
    void test03_administradorSinPermisoRecibe403() {
        HttpEntity<Void> request = new HttpEntity<>(createHeaders(tokenAdministrador));
        ResponseEntity<String> response = restTemplate.exchange(
                getBaseUrl() + "/api/v1/reports/expedientes/" + EXPEDIENTE_ID + "/timeline",
                HttpMethod.GET, request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).contains("\"status\":403");
        assertThat(response.getBody()).contains("\"title\":\"Acceso denegado\"");
    }

    @Test
    @Order(4)
    @DisplayName("04. Endpoint Resumen: usuario ADMINISTRADOR sin REPORTE_CONSULTAR recibe HTTP 403 Forbidden")
    void test04_administradorEnResumenRecibe403() {
        HttpEntity<Void> request = new HttpEntity<>(createHeaders(tokenAdministrador));
        ResponseEntity<String> response = restTemplate.exchange(
                getBaseUrl() + "/api/v1/reports/expedientes/" + EXPEDIENTE_ID + "/resumen",
                HttpMethod.GET, request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).contains("\"status\":403");
    }

    @Test
    @Order(5)
    @DisplayName("05. Endpoint Métricas: ADMINISTRADOR consulta exitosamente métricas agregadas (200 OK)")
    void test05_administradorConsultaMetricas200() {
        HttpEntity<Void> request = new HttpEntity<>(createHeaders(tokenAdministrador));
        ResponseEntity<String> response = restTemplate.exchange(
                getBaseUrl() + "/api/v1/reports/anomalies/metrics",
                HttpMethod.GET, request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"totalAnomalias\":0");
    }

    @Test
    @Order(6)
    @DisplayName("06. Endpoint Métricas: PERSONAL_JUDICIAL es bloqueado con HTTP 403 Forbidden")
    void test06_personalJudicialBloqueadoEnMetricas403() {
        HttpEntity<Void> request = new HttpEntity<>(createHeaders(tokenPersonalJudicial));
        ResponseEntity<String> response = restTemplate.exchange(
                getBaseUrl() + "/api/v1/reports/anomalies/metrics",
                HttpMethod.GET, request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @Order(7)
    @DisplayName("07. Solicitud sin token retorna HTTP 401 Unauthorized Problem Details RFC 7807")
    void test07_solicitudSinTokenRetorna401() {
        HttpEntity<Void> request = new HttpEntity<>(createHeaders(null));
        ResponseEntity<String> response = restTemplate.exchange(
                getBaseUrl() + "/api/v1/reports/expedientes/" + EXPEDIENTE_ID + "/timeline",
                HttpMethod.GET, request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).contains("\"status\":401");
        assertThat(response.getBody()).contains("\"title\":\"No autenticado\"");
    }

    @Test
    @Order(8)
    @DisplayName("08. Consulta de expediente inexistente (999999) retorna HTTP 404 Not Found RFC 7807")
    void test08_expedienteInexistenteRetorna404() {
        HttpEntity<Void> request = new HttpEntity<>(createHeaders(tokenPersonalJudicial));
        ResponseEntity<String> response = restTemplate.exchange(
                getBaseUrl() + "/api/v1/reports/expedientes/999999/timeline",
                HttpMethod.GET, request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).contains("\"status\":404");
        assertThat(response.getBody()).contains("Historial no disponible");
    }

    @Test
    @Order(9)
    @DisplayName("09. Parámetro expedienteId menor o igual a 0 retorna HTTP 400 Bad Request RFC 7807")
    void test09_parametroInvalidoRetorna400() {
        HttpEntity<Void> request = new HttpEntity<>(createHeaders(tokenPersonalJudicial));
        ResponseEntity<String> response = restTemplate.exchange(
                getBaseUrl() + "/api/v1/reports/expedientes/0/timeline",
                HttpMethod.GET, request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("\"status\":400");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helper
    // ─────────────────────────────────────────────────────────────────────────

    private static String buildJwt(UUID userId, String username, List<String> roles, List<String> perms) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(userId.toString())
                .claim("username", username)
                .claim("correo", username + "@pj.ayacucho.gob.pe")
                .claim("roles", roles)
                .claim("authorities", perms)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(900)))
                .jwtID(UUID.randomUUID().toString())
                .build();

        SignedJWT signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(),
                claims
        );
        signed.sign(signer);
        return signed.serialize();
    }
}

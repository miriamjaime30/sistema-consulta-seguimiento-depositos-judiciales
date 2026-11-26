package pe.gob.pj.ayacucho.identity.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.request.LoginRequest;
import pe.gob.pj.ayacucho.identity.repository.RolRepository;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pruebas de integración PostgreSQL 16 + Spring Security + MockMvc para el endpoint
 * administrativo de consulta de auditoría {@code GET /api/v1/audit/events} (RF-40).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Integración PG16 + MockMvc: Consulta Administrativa de Auditoría (RF-40)")
class AuditQueryPostgresIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_audit_query_db")
            .withUsername("identity_admin")
            .withPassword("admin_test_pass");

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthenticationService authenticationService;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Autowired
    private RolRepository rolRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private String adminAccessToken;
    private String beneficiaryAccessToken;
    private String judicialAccessToken;

    @BeforeEach
    void setUp() {
        var keys = redisTemplate.keys("auth:*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }

        String adminUser = "adm.audit." + UUID.randomUUID().toString().substring(0, 8);
        String benUser = "ben.audit." + UUID.randomUUID().toString().substring(0, 8);
        String judUser = "jud.audit." + UUID.randomUUID().toString().substring(0, 8);

        createUserWithRole(adminUser, "ADMINISTRADOR");
        createUserWithRole(benUser, "BENEFICIARIO");
        createUserWithRole(judUser, "PERSONAL_JUDICIAL");

        adminAccessToken = authenticationService.login(
                new LoginRequest(adminUser, "AuditPass#2026"), "10.0.1.10", "JUnit").accessToken();
        beneficiaryAccessToken = authenticationService.login(
                new LoginRequest(benUser, "AuditPass#2026"), "10.0.1.11", "JUnit").accessToken();
        judicialAccessToken = authenticationService.login(
                new LoginRequest(judUser, "AuditPass#2026"), "10.0.1.12", "JUnit").accessToken();
    }

    @Test
    @DisplayName("ADMINISTRADOR con JWT real filtra por usuario, username, operacion, entidad, fechas y ordena")
    void adminQueriesWithFiltersPaginationSortAndSanitization() throws Exception {
        UUID targetUserA = UUID.randomUUID();
        UUID targetUserB = UUID.randomUUID();
        String marker = "rf40." + UUID.randomUUID().toString().substring(0, 8);

        Instant t1 = Instant.parse("2026-11-10T10:00:00Z");
        Instant t2 = Instant.parse("2026-11-12T12:00:00Z");
        Instant t3 = Instant.parse("2026-11-15T14:00:00Z");

        insertAuditRow(targetUserA, marker + ".alpha", "LOGIN_FALLIDO", "SESION", targetUserA.toString(),
                "{\"motivo\":\"bad_pass\",\"password\":\"LEAK_SHOULD_HIDE\",\"token\":\"JWT_LEAK\"}",
                "192.168.1.50", t1);
        insertAuditRow(targetUserA, marker + ".alpha", "CREACION", "USUARIO", targetUserA.toString(),
                "{\"rolAsignado\":\"BENEFICIARIO\",\"resetToken\":\"SECRET_RESET\"}",
                "192.168.1.51", t2);
        insertAuditRow(targetUserB, marker + ".beta", "LOGIN_EXITOSO", "SESION", targetUserB.toString(),
                "{\"canal\":\"WEB\"}",
                "192.168.1.52", t3);

        mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + adminAccessToken)
                        .param("username", marker + ".alpha")
                        .param("sort", "fechaOperacion,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].operacion", is("LOGIN_FALLIDO")))
                .andExpect(jsonPath("$.content[0].detalles.motivo", is("bad_pass")))
                .andExpect(jsonPath("$.content[0].detalles.password").doesNotExist())
                .andExpect(jsonPath("$.content[0].detalles.token").doesNotExist())
                .andExpect(jsonPath("$.content[1].operacion", is("CREACION")))
                .andExpect(jsonPath("$.content[1].detalles.rolAsignado", is("BENEFICIARIO")))
                .andExpect(jsonPath("$.content[1].detalles.resetToken").doesNotExist());

        mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + adminAccessToken)
                        .param("usuarioId", targetUserA.toString())
                        .param("operacion", "login_fallido")
                        .param("entidad", "sesion")
                        .param("from", "2026-11-10T00:00:00Z")
                        .param("until", "2026-11-11T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].idUsuarioOperacion", is(targetUserA.toString())))
                .andExpect(jsonPath("$.content[0].operacion", is("LOGIN_FALLIDO")));
    }

    @Test
    @DisplayName("BENEFICIARIO y PERSONAL_JUDICIAL reciben HTTP 403 Forbidden aunque envíen JWT válido")
    void nonAdminRolesAreForbidden() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + beneficiaryAccessToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));

        mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + judicialAccessToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));

        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)));
    }

    @Test
    @DisplayName("Rechaza size > 100, campo sort fuera de lista blanca, from > until y UUID inválido con HTTP 400")
    void validatesPaginationSortDateRangeAndUuid() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + adminAccessToken)
                        .param("size", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)));

        mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + adminAccessToken)
                        .param("sort", "detalles,desc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)));

        mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + adminAccessToken)
                        .param("from", "2026-12-05T00:00:00Z")
                        .param("until", "2026-12-01T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)));

        mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + adminAccessToken)
                        .param("usuarioId", "invalido"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)));
    }

    private void createUserWithRole(String username, String roleName) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Rol role = rolRepository.findByNombreRol(roleName).orElseThrow();
            Usuario usuario = new Usuario(
                    "Audit",
                    "Test",
                    username,
                    username + "@pj.gob.pe",
                    passwordEncoder.encode("AuditPass#2026")
            );
            usuario.addRol(role);
            usuarioRepository.saveAndFlush(usuario);
        });
    }

    private void insertAuditRow(
            UUID actorId,
            String username,
            String operacion,
            String entidad,
            String idEntidad,
            String rawJson,
            String ip,
            Instant fechaOperacion) {
        jdbcTemplate.update(
                "INSERT INTO auditoria_identity " +
                "(id_usuario_operacion, nombre_usuario_operacion, operacion, entidad, id_entidad, detalles, direccion_ip, fecha_operacion) " +
                "VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?)",
                actorId, username, operacion, entidad, idEntidad, rawJson, ip, Timestamp.from(fechaOperacion)
        );
    }
}

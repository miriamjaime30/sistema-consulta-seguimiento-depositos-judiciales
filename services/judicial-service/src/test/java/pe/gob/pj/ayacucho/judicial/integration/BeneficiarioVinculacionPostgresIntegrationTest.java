package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.beneficiary.client.BeneficiaryEligibilityDto;
import pe.gob.pj.ayacucho.judicial.beneficiary.client.IdentityUserClient;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CorregirVinculacionUsuarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.DesvincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.VincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.security.JwtTokenValidator;
import pe.gob.pj.ayacucho.judicial.shared.exception.IdentityServiceUnavailableException;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Integración PostgreSQL 16: Vinculación Segura de Beneficiario, Concurrencia y Auditoría Inmutable")
class BeneficiarioVinculacionPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_linking_test")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        prepareRuntimeRole();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
    }

    private static void prepareRuntimeRole() {
        if (!postgres.isRunning()) postgres.start();
        try (Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app NOLOGIN");
        } catch (SQLException failure) {
            throw new IllegalStateException("No se pudo preparar judicial_app para Flyway V13", failure);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private BeneficiarioRepository beneficiarioRepository;

    @MockBean
    private JwtTokenValidator tokenValidator;

    @MockBean
    private IdentityUserClient identityUserClient;

    private static final AtomicInteger DNI_SEQ = new AtomicInteger(0);

    private String stubJudicialLinker(UUID actorId, String username) {
        String token = "jwt." + actorId;
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(actorId.toString())
                .claim("username", username)
                .claim("roles", List.of("PERSONAL_JUDICIAL"))
                .claim("authorities", List.of("DEPOSITO_REGISTRAR", "BENEFICIARIO_VINCULAR_USUARIO"))
                .build();
        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);
        return token;
    }

    private Beneficiario crearBeneficiarioSinVinculo() {
        String dni = "TST" + String.format("%05d", DNI_SEQ.incrementAndGet());
        return beneficiarioRepository.saveAndFlush(Beneficiario.builder()
                .dni(dni)
                .nombres("Carlos")
                .apellidos("Huamán Soto")
                .correo("carlos.huaman@example.com")
                .build());
    }

    @Test
    @Order(1)
    @DisplayName("1. Vinculación inicial exitosa persiste id_usuario, audita JSONB sin DNI y rechaza sobrescritura con 409")
    void vinculacionInicial_persisteAuditaSinDni_yRechazaSobrescritura() throws Exception {
        UUID actorId = UUID.randomUUID();
        String token = stubJudicialLinker(actorId, "jperez_linking");
        Beneficiario benef = crearBeneficiarioSinVinculo();
        UUID user1 = UUID.randomUUID();
        UUID user2 = UUID.randomUUID();

        when(identityUserClient.getBeneficiaryEligibility(eq(user1), eq(token), any()))
                .thenReturn(new BeneficiaryEligibilityDto(user1, true, true, true));
        when(identityUserClient.getBeneficiaryEligibility(eq(user2), eq(token), any()))
                .thenReturn(new BeneficiaryEligibilityDto(user2, true, true, true));

        mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", benef.getIdBeneficiario())
                        .header("Authorization", "Bearer " + token)
                        .header("X-Correlation-Id", "corr-pg-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new VincularUsuarioBeneficiarioRequest(user1, "Vinculación verificada en ventanilla"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idBeneficiario").value(benef.getIdBeneficiario()))
                .andExpect(jsonPath("$.idUsuario").value(user1.toString()));

        Beneficiario persistido = beneficiarioRepository.findById(benef.getIdBeneficiario()).orElseThrow();
        assertThat(persistido.getIdUsuario()).isEqualTo(user1);

        List<Map<String, Object>> auditRows = jdbcTemplate.queryForList(
                "SELECT id_usuario, accion, entidad, id_entidad, detalle::text AS detalle "
                        + "FROM auditoria_judicial WHERE entidad = 'beneficiario' AND id_entidad = ? "
                        + "ORDER BY id_auditoria DESC",
                String.valueOf(benef.getIdBeneficiario()));
        assertThat(auditRows).hasSize(1);
        assertThat(auditRows.get(0).get("id_usuario")).isEqualTo(actorId);
        assertThat(auditRows.get(0).get("accion")).isEqualTo("BENEFICIARIO_USUARIO_VINCULADO");
        String detalleRaw = (String) auditRows.get(0).get("detalle");
        assertThat(detalleRaw).doesNotContain(benef.getDni());
        assertThat(detalleRaw).doesNotContain("carlos.huaman@example.com");
        JsonNode detalleJson = objectMapper.readTree(detalleRaw);
        assertThat(detalleJson.get("idUsuarioNuevo").asText()).isEqualTo(user1.toString());

        // Intento de sobrescritura silenciosa via PUT -> 409 Conflict
        mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", benef.getIdBeneficiario())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new VincularUsuarioBeneficiarioRequest(user2, "Intento de sobrescritura"))))
                .andExpect(status().isConflict());
    }

    @Test
    @Order(2)
    @DisplayName("2. Fallo de Identity Service (503) falla cerrado sin persistir id_usuario ni auditoría")
    void identityNoDisponible_failClosed503_sinCambiosEnBd() throws Exception {
        UUID actorId = UUID.randomUUID();
        String token = stubJudicialLinker(actorId, "jperez_503");
        Beneficiario benef = crearBeneficiarioSinVinculo();
        UUID userId = UUID.randomUUID();

        when(identityUserClient.getBeneficiaryEligibility(eq(userId), eq(token), any()))
                .thenThrow(new IdentityServiceUnavailableException("Identity Service fuera de línea"));

        mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", benef.getIdBeneficiario())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new VincularUsuarioBeneficiarioRequest(userId, null))))
                .andExpect(status().isServiceUnavailable());

        Beneficiario recargado = beneficiarioRepository.findById(benef.getIdBeneficiario()).orElseThrow();
        assertThat(recargado.getIdUsuario()).isNull();

        Integer auditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'beneficiario' AND id_entidad = ?",
                Integer.class,
                String.valueOf(benef.getIdBeneficiario()));
        assertThat(auditCount).isZero();
    }

    @Test
    @Order(3)
    @DisplayName("3. Concurrencia sobre el mismo beneficiario: FOR UPDATE serializa y produce exactamente un 200 y un 409")
    void concurrenciaMismoBeneficiario_un200YUn409() throws Exception {
        UUID actor1 = UUID.randomUUID();
        UUID actor2 = UUID.randomUUID();
        String token1 = stubJudicialLinker(actor1, "op1");
        String token2 = stubJudicialLinker(actor2, "op2");
        Beneficiario benef = crearBeneficiarioSinVinculo();
        UUID uA = UUID.randomUUID();
        UUID uB = UUID.randomUUID();

        when(identityUserClient.getBeneficiaryEligibility(eq(uA), eq(token1), any()))
                .thenReturn(new BeneficiaryEligibilityDto(uA, true, true, true));
        when(identityUserClient.getBeneficiaryEligibility(eq(uB), eq(token2), any()))
                .thenReturn(new BeneficiaryEligibilityDto(uB, true, true, true));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Integer> task1 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            MvcResult res = mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", benef.getIdBeneficiario())
                            .header("Authorization", "Bearer " + token1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(uA, "Carrera A"))))
                    .andReturn();
            return res.getResponse().getStatus();
        };
        Callable<Integer> task2 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            MvcResult res = mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", benef.getIdBeneficiario())
                            .header("Authorization", "Bearer " + token2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(uB, "Carrera B"))))
                    .andReturn();
            return res.getResponse().getStatus();
        };

        try {
            Future<Integer> f1 = pool.submit(task1);
            Future<Integer> f2 = pool.submit(task2);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);

            Integer auditCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'beneficiario' AND id_entidad = ? AND accion = 'BENEFICIARIO_USUARIO_VINCULADO'",
                    Integer.class,
                    String.valueOf(benef.getIdBeneficiario()));
            assertThat(auditCount).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Order(4)
    @DisplayName("4. Concurrencia de dos beneficiarios reclamando el mismo idUsuario: UNIQUE garantiza exactamente un 200 y un 409")
    void concurrenciaMismoIdUsuario_un200YUn409() throws Exception {
        UUID actor1 = UUID.randomUUID();
        UUID actor2 = UUID.randomUUID();
        String token1 = stubJudicialLinker(actor1, "op_u1");
        String token2 = stubJudicialLinker(actor2, "op_u2");
        Beneficiario b1 = crearBeneficiarioSinVinculo();
        Beneficiario b2 = crearBeneficiarioSinVinculo();
        UUID sharedUserId = UUID.randomUUID();

        when(identityUserClient.getBeneficiaryEligibility(eq(sharedUserId), any(), any()))
                .thenReturn(new BeneficiaryEligibilityDto(sharedUserId, true, true, true));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Integer> task1 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", b1.getIdBeneficiario())
                            .header("Authorization", "Bearer " + token1)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(sharedUserId, "B1"))))
                    .andReturn().getResponse().getStatus();
        };
        Callable<Integer> task2 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", b2.getIdBeneficiario())
                            .header("Authorization", "Bearer " + token2)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(sharedUserId, "B2"))))
                    .andReturn().getResponse().getStatus();
        };

        try {
            Future<Integer> f1 = pool.submit(task1);
            Future<Integer> f2 = pool.submit(task2);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);

            Integer linkedRows = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM beneficiario WHERE id_usuario = ?",
                    Integer.class,
                    sharedUserId);
            assertThat(linkedRows).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Order(5)
    @DisplayName("5. Corrección justificada y desvinculación explícita funcionan end-to-end y verifican inmutabilidad de auditoria_judicial")
    void correccionDesvinculacionEInmutabilidadAuditoria() throws Exception {
        UUID actorId = UUID.randomUUID();
        String token = stubJudicialLinker(actorId, "op_lifecycle");
        Beneficiario benef = crearBeneficiarioSinVinculo();
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        UUID uWrong = UUID.randomUUID();

        when(identityUserClient.getBeneficiaryEligibility(eq(u1), eq(token), any()))
                .thenReturn(new BeneficiaryEligibilityDto(u1, true, true, true));
        when(identityUserClient.getBeneficiaryEligibility(eq(u2), eq(token), any()))
                .thenReturn(new BeneficiaryEligibilityDto(u2, true, true, true));

        // 1. Vinculación inicial u1
        mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", benef.getIdBeneficiario())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new VincularUsuarioBeneficiarioRequest(u1, null))))
                .andExpect(status().isOk());

        // 2. Corrección con idUsuarioActualEsperado incorrecto -> 409
        mockMvc.perform(post("/api/v1/beneficiarios/{id}/vinculacion-usuario/corregir", benef.getIdBeneficiario())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CorregirVinculacionUsuarioRequest(uWrong, u2, "Intento con estado esperado incorrecto"))))
                .andExpect(status().isConflict());

        // 3. Corrección válida u1 -> u2
        mockMvc.perform(post("/api/v1/beneficiarios/{id}/vinculacion-usuario/corregir", benef.getIdBeneficiario())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CorregirVinculacionUsuarioRequest(u1, u2, "Corrección por cuenta duplicada"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idUsuario").value(u2.toString()));

        // 4. Desvinculación explícita incluso si Identity estuviera caído para u2
        when(identityUserClient.getBeneficiaryEligibility(eq(u2), any(), any()))
                .thenThrow(new IdentityServiceUnavailableException("Identity caído"));

        mockMvc.perform(post("/api/v1/beneficiarios/{id}/vinculacion-usuario/desvincular", benef.getIdBeneficiario())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new DesvincularUsuarioBeneficiarioRequest(u2, "Solicitud formal de cierre de portal"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idUsuario").doesNotExist());

        assertThat(beneficiarioRepository.findById(benef.getIdBeneficiario()).orElseThrow().getIdUsuario()).isNull();

        List<String> acciones = jdbcTemplate.queryForList(
                "SELECT accion FROM auditoria_judicial WHERE entidad = 'beneficiario' AND id_entidad = ? ORDER BY id_auditoria ASC",
                String.class,
                String.valueOf(benef.getIdBeneficiario()));
        assertThat(acciones).containsExactly(
                "BENEFICIARIO_USUARIO_VINCULADO",
                "BENEFICIARIO_USUARIO_CORREGIDO",
                "BENEFICIARIO_USUARIO_DESVINCULADO");

        // Verificar trigger append-only trg_auditoria_judicial_inmutabilidad (SQLSTATE 23514)
        Long auditId = jdbcTemplate.queryForObject(
                "SELECT id_auditoria FROM auditoria_judicial WHERE entidad = 'beneficiario' AND id_entidad = ? ORDER BY id_auditoria ASC LIMIT 1",
                Long.class,
                String.valueOf(benef.getIdBeneficiario()));

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE auditoria_judicial SET accion = 'ALTERADA' WHERE id_auditoria = ?", auditId))
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertSqlState23514(ex));

        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM auditoria_judicial WHERE id_auditoria = ?", auditId))
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertSqlState23514(ex));
    }

    @Test
    @Order(6)
    @DisplayName("6. Atomicidad transaccional: fallo al insertar auditoria_judicial revierte beneficiario.id_usuario")
    void falloAuditoria_revierteVinculacionEnPostgres() throws Exception {
        UUID actorId = UUID.randomUUID();
        String token = stubJudicialLinker(actorId, "op_rollback");
        Beneficiario benef = crearBeneficiarioSinVinculo();
        UUID u1 = UUID.randomUUID();

        when(identityUserClient.getBeneficiaryEligibility(eq(u1), eq(token), any()))
                .thenReturn(new BeneficiaryEligibilityDto(u1, true, true, true));

        jdbcTemplate.execute("""
                CREATE OR REPLACE FUNCTION fn_test_reject_audit_benef()
                RETURNS TRIGGER AS $$
                BEGIN
                    IF NEW.entidad = 'beneficiario' AND NEW.accion = 'BENEFICIARIO_USUARIO_VINCULADO' THEN
                        RAISE EXCEPTION 'Fallo simulado de auditoría para prueba de rollback';
                    END IF;
                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql;
                """);
        jdbcTemplate.execute("""
                CREATE TRIGGER trg_test_reject_audit_benef
                BEFORE INSERT ON auditoria_judicial
                FOR EACH ROW EXECUTE FUNCTION fn_test_reject_audit_benef();
                """);

        try {
            mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", benef.getIdBeneficiario())
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    new VincularUsuarioBeneficiarioRequest(u1, "Prueba rollback atómico"))))
                    .andExpect(status().is5xxServerError());

            Beneficiario recargado = beneficiarioRepository.findById(benef.getIdBeneficiario()).orElseThrow();
            assertThat(recargado.getIdUsuario()).isNull();

            Integer auditCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'beneficiario' AND id_entidad = ?",
                    Integer.class,
                    String.valueOf(benef.getIdBeneficiario()));
            assertThat(auditCount).isZero();
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS trg_test_reject_audit_benef ON auditoria_judicial");
            jdbcTemplate.execute("DROP FUNCTION IF EXISTS fn_test_reject_audit_benef()");
        }
    }

    @Test
    @Order(7)
    @DisplayName("7. AUD-L1: Desvinculación directa con idUsuarioActualEsperado obsoleto retorna 409, conserva U1 e intacta la auditoría")
    void desvincularConPrecondicionObsoleta_retorna409ConservaU1YAuditoriaIntacta() throws Exception {
        UUID actorId = UUID.randomUUID();
        String token = stubJudicialLinker(actorId, "op_unlink_stale");
        Beneficiario benef = crearBeneficiarioSinVinculo();
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();

        when(identityUserClient.getBeneficiaryEligibility(eq(u1), eq(token), any()))
                .thenReturn(new BeneficiaryEligibilityDto(u1, true, true, true));

        // 1. Vinculación inicial hacia U1
        mockMvc.perform(put("/api/v1/beneficiarios/{id}/vinculacion-usuario", benef.getIdBeneficiario())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new VincularUsuarioBeneficiarioRequest(u1, "Vinculación previa para prueba AUD-L1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idUsuario").value(u1.toString()));

        List<Map<String, Object>> auditoriaPrevia = jdbcTemplate.queryForList(
                "SELECT id_auditoria, accion, detalle::text AS detalle "
                        + "FROM auditoria_judicial WHERE entidad = 'beneficiario' AND id_entidad = ? "
                        + "ORDER BY id_auditoria ASC",
                String.valueOf(benef.getIdBeneficiario()));
        assertThat(auditoriaPrevia).hasSize(1);
        assertThat(auditoriaPrevia.get(0).get("accion")).isEqualTo("BENEFICIARIO_USUARIO_VINCULADO");

        // 2. Desvinculación con idUsuarioActualEsperado diferente (U2 != U1) -> HTTP 409 Conflict
        mockMvc.perform(post("/api/v1/beneficiarios/{id}/vinculacion-usuario/desvincular", benef.getIdBeneficiario())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new DesvincularUsuarioBeneficiarioRequest(u2, "Solicitud con estado esperado obsoleto U2"))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 3. beneficiario.id_usuario conserva U1
        Beneficiario recargado = beneficiarioRepository.findById(benef.getIdBeneficiario()).orElseThrow();
        assertThat(recargado.getIdUsuario()).isEqualTo(u1);

        // 4. No se registra auditoría de desvinculación y las filas previas permanecen intactas
        Integer unlinkAuditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'beneficiario' AND id_entidad = ? "
                        + "AND accion = 'BENEFICIARIO_USUARIO_DESVINCULADO'",
                Integer.class,
                String.valueOf(benef.getIdBeneficiario()));
        assertThat(unlinkAuditCount).isZero();

        List<Map<String, Object>> auditoriaPosterior = jdbcTemplate.queryForList(
                "SELECT id_auditoria, accion, detalle::text AS detalle "
                        + "FROM auditoria_judicial WHERE entidad = 'beneficiario' AND id_entidad = ? "
                        + "ORDER BY id_auditoria ASC",
                String.valueOf(benef.getIdBeneficiario()));
        assertThat(auditoriaPosterior).containsExactlyElementsOf(auditoriaPrevia);
    }

    private void assertSqlState23514(Throwable ex) {
        Throwable curr = ex;
        boolean found = false;
        while (curr != null) {
            if (curr instanceof SQLException sqlEx && "23514".equals(sqlEx.getSQLState())) {
                found = true;
                break;
            }
            curr = curr.getCause();
        }
        assertThat(found).isTrue();
    }
}

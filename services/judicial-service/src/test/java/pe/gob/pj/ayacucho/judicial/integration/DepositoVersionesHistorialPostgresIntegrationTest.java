package pe.gob.pj.ayacucho.judicial.integration;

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
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.security.JwtTokenValidator;

import java.math.BigDecimal;
import java.time.Instant;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TASK-JUD-DEP-01 (H-CON-06): Validación de GET /api/v1/depositos/{id}/versiones
 * contra PostgreSQL 16 real (404 RFC 7807 para inexistente, 200 [] para existente sin versiones,
 * y orden determinista creadoEn DESC, idVersion DESC ante empates de creadoEn).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Integración PostgreSQL 16: GET /api/v1/depositos/{id}/versiones (TASK-JUD-DEP-01)")
class DepositoVersionesHistorialPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_dep01_test")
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

    @Autowired private MockMvc mockMvc;
    @Autowired private ExpedienteRepository expedienteRepository;
    @Autowired private BeneficiarioRepository beneficiarioRepository;
    @Autowired private DepositoJudicialRepository depositoRepository;
    @Autowired private DepositoVersionRepository versionRepository;

    @MockBean
    private JwtTokenValidator tokenValidator;

    private static final String TOKEN_JUDICIAL = "token.dep01.judicial";
    private static final String TOKEN_VALIDADOR = "token.dep01.validador";
    private static final String TOKEN_ADMIN = "token.dep01.admin";
    private static final Instant T0 = Instant.parse("2026-11-26T08:00:00Z");

    private static Long depositoConEmpatesId;
    private static Long depositoSinVersionesId;
    private static Long v1Id;
    private static Long v2Id;
    private static Long v3Id;

    private void stubTokens() {
        stubJwt(TOKEN_JUDICIAL, UUID.fromString("11111111-1111-4111-8111-111111111111"),
                "personal.judicial", List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR"));
        stubJwt(TOKEN_VALIDADOR, UUID.fromString("66666666-6666-4666-8666-666666666666"),
                "personal.validador", List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "EXPEDIENTE_CONSULTAR"));
        stubJwt(TOKEN_ADMIN, UUID.fromString("22222222-2222-4222-8222-222222222222"),
                "admin.sistema", List.of("ADMINISTRADOR"),
                List.of("USUARIO_CREAR"));
    }

    private void stubJwt(String token, UUID sub, String username, List<String> roles, List<String> authorities) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(sub.toString())
                .claim("username", username)
                .claim("roles", roles)
                .claim("authorities", authorities)
                .build();
        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);
    }

    @Test
    @Order(1)
    @DisplayName("01. Carga de depósito con versiones empatadas en T0 y depósito existente sin versiones")
    void prepararDatosEnPostgres16() {
        Expediente expediente = expedienteRepository.save(Expediente.builder()
                .numeroExpediente("00800-2026-0-AYAC-JR-FA-01")
                .anio(2026)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("FA")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia("ALIMENTOS")
                .build());

        Beneficiario beneficiario = beneficiarioRepository.save(Beneficiario.builder()
                .dni("43001122")
                .nombres("Lucía")
                .apellidos("Vargas")
                .build());

        DepositoJudicial depConVersiones = depositoRepository.save(DepositoJudicial.builder()
                .expediente(expediente)
                .beneficiario(beneficiario)
                .numeroDeposito("DEP-2026-PG01")
                .depositante("Empresa Origen")
                .moneda("PEN")
                .monto(new BigDecimal("1000.00"))
                .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                .fechaEmision(T0.minusSeconds(120))
                .build());
        depositoConEmpatesId = depConVersiones.getIdDeposito();

        v1Id = versionRepository.save(buildVersion(depConVersiones, "1000.00", false, T0)).getIdVersion();
        v2Id = versionRepository.save(buildVersion(depConVersiones, "1200.00", false, T0)).getIdVersion();
        v3Id = versionRepository.save(buildVersion(depConVersiones, "1500.00", true, T0)).getIdVersion();

        DepositoJudicial depSinVersiones = depositoRepository.save(DepositoJudicial.builder()
                .expediente(expediente)
                .beneficiario(beneficiario)
                .numeroDeposito("DEP-2026-PG02")
                .depositante("Empresa Vacía")
                .moneda("PEN")
                .monto(new BigDecimal("500.00"))
                .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                .fechaEmision(T0)
                .build());
        depositoSinVersionesId = depSinVersiones.getIdDeposito();
    }

    @Test
    @Order(2)
    @DisplayName("02. GET /versiones retorna 404 RFC 7807 si no existe, 200 [] si existe sin versiones y orden determinista idVersion DESC")
    void verificarContratoEnPostgres16() throws Exception {
        stubTokens();

        // 1. Depósito inexistente -> 404 RFC 7807
        mockMvc.perform(get("/api/v1/depositos/999999/versiones")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Recurso no encontrado"))
                .andExpect(jsonPath("$.detail").value("Depósito judicial no encontrado con id: 999999"));

        // 2. Depósito existente sin versiones -> 200 []
        mockMvc.perform(get("/api/v1/depositos/" + depositoSinVersionesId + "/versiones")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(0));

        // 3. Empate exacto de creadoEn = T0 -> orden determinista idVersion DESC (v3, v2, v1)
        for (String token : List.of(TOKEN_JUDICIAL, TOKEN_VALIDADOR)) {
            mockMvc.perform(get("/api/v1/depositos/" + depositoConEmpatesId + "/versiones")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(3))
                    .andExpect(jsonPath("$[0].idVersion").value(v3Id))
                    .andExpect(jsonPath("$[0].esVigente").value(true))
                    .andExpect(jsonPath("$[1].idVersion").value(v2Id))
                    .andExpect(jsonPath("$[1].esVigente").value(false))
                    .andExpect(jsonPath("$[2].idVersion").value(v1Id))
                    .andExpect(jsonPath("$[2].esVigente").value(false));
        }

        // 4. RBAC conservado (403 ADMINISTRADOR, 401 sin token)
        mockMvc.perform(get("/api/v1/depositos/" + depositoConEmpatesId + "/versiones")
                        .header("Authorization", "Bearer " + TOKEN_ADMIN))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/depositos/" + depositoConEmpatesId + "/versiones"))
                .andExpect(status().isUnauthorized());
    }

    private DepositoVersion buildVersion(DepositoJudicial deposito, String monto, boolean vigente, Instant creadoEn) {
        return DepositoVersion.builder()
                .deposito(deposito)
                .numeroDeposito(deposito.getNumeroDeposito())
                .depositante("Empresa Origen")
                .moneda("PEN")
                .monto(new BigDecimal(monto))
                .organoJurisdiccional("1er Juzgado de Familia")
                .secretario("Sec. Perez")
                .demandante("Lucía Vargas")
                .demandado("Empresa Origen")
                .motivoDeposito("Alimentos")
                .esVigente(vigente)
                .creadoEn(creadoEn)
                .build();
    }
}

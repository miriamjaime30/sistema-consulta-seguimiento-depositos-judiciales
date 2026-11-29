package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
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
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SolicitarRevocacionAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SubsanarRevocacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.security.JwtTokenValidator;

import java.math.BigDecimal;
import java.time.Instant;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TASK-GLOBAL-02-FIX-04: Integración real de GET /api/v1/solicitudes-cambio/pendientes
 * con contexto completo Spring Boot, MockMvc, seguridad RBAC, Flyway V1–V13 y PostgreSQL 16.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Integración PostgreSQL 16: GET /api/v1/solicitudes-cambio/pendientes paginado (TASK-GLOBAL-02-FIX-04)")
class SolicitudCambioPendientesPostgresIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(SolicitudCambioPendientesPostgresIntegrationTest.class);

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_pendientes_test")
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
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ExpedienteRepository expedienteRepository;
    @Autowired private BeneficiarioRepository beneficiarioRepository;
    @Autowired private BeneficiarioExpedienteRepository asociacionRepository;
    @Autowired private DepositoJudicialRepository depositoRepository;
    @Autowired private SolicitudCambioRepository solicitudRepository;
    @Autowired private SolicitudCambioService solicitudService;

    @MockBean
    private JwtTokenValidator tokenValidator;

    private static final String TOKEN_VALIDADOR_AMBOS = "token.validador.ambos";
    private static final String TOKEN_VALIDADOR_SOLO_REVOCACION = "token.validador.revocacion";
    private static final String TOKEN_VALIDADOR_SOLO_DEPOSITO = "token.validador.deposito";
    private static final String TOKEN_JUDICIAL = "token.personal.judicial";
    private static final String TOKEN_ADMIN = "token.administrador";

    private static final Instant T0 = Instant.parse("2026-11-25T10:00:00Z");

    private static final List<Long> tiedIdsAtT0 = new ArrayList<>();
    private static final List<Long> excludedNonPendingIds = new ArrayList<>();
    private static Long subsanadaId;

    private void stubTokens() {
        stubJwt(TOKEN_VALIDADOR_AMBOS, UUID.fromString("44444444-4444-4444-8444-444444444444"),
                "validador.ambos", List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "ASOCIACION_REVOCAR_VALIDAR", "ASOCIACION_CONSULTAR"));
        stubJwt(TOKEN_VALIDADOR_SOLO_REVOCACION, UUID.fromString("55555555-5555-4555-8555-555555555555"),
                "validador.revocacion", List.of("PERSONAL_VALIDADOR"),
                List.of("ASOCIACION_REVOCAR_VALIDAR", "ASOCIACION_CONSULTAR"));
        stubJwt(TOKEN_VALIDADOR_SOLO_DEPOSITO, UUID.fromString("66666666-6666-4666-8666-666666666666"),
                "validador.deposito", List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "EXPEDIENTE_CONSULTAR"));
        stubJwt(TOKEN_JUDICIAL, UUID.fromString("11111111-1111-4111-8111-111111111111"),
                "personal.judicial", List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR", "ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_SOLICITAR"));
        stubJwt(TOKEN_ADMIN, UUID.fromString("22222222-2222-4222-8222-222222222222"),
                "admin.sistema", List.of("ADMINISTRADOR"),
                List.of("USUARIO_CREAR", "ROL_GESTIONAR"));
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
    @DisplayName("01. Flyway V1–V13, índice parcial V8 en public.solicitud_cambio y consulta paginada vacía")
    void migracionesV1AV8IndiceParcialYConsultaVacia() throws Exception {
        stubTokens();

        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = TRUE AND version IN ('1','2','3','4','5','6','7','8','9','10','11','12','13')",
                Integer.class);
        assertThat(applied).isEqualTo(13);

        String indexDef = jdbcTemplate.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' AND tablename = 'solicitud_cambio' AND indexname = 'idx_solicitud_pendiente_fecha_id'",
                String.class);
        assertThat(indexDef)
                .isNotNull()
                .contains("ON public.solicitud_cambio")
                .contains("(fecha_registro, id_solicitud_cambio)")
                .contains("INCLUDE (tipo_cambio)")
                .contains("WHERE ((estado_solicitud)::text = 'PENDIENTE'::text)");

        mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_AMBOS))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0))
                .andExpect(jsonPath("$.first").value(true))
                .andExpect(jsonPath("$.last").value(true));
    }

    @Test
    @Order(2)
    @DisplayName("02. Carga dataset sintético aislado (25 PENDIENTE + 4 no pendientes + 6 empatadas en T0)")
    void cargaDatasetSintetico() {
        UUID registrador = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID validadorExterno = UUID.fromString("77777777-7777-4777-8777-777777777777");

        Expediente expediente = expedienteRepository.save(Expediente.builder()
                .numeroExpediente("00900-2026-0-AYAC-JR-CI-01")
                .anio(2026)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("CI")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia("ALIMENTOS")
                .build());

        Beneficiario benefDeposito = beneficiarioRepository.save(Beneficiario.builder()
                .dni("TESTDNI1")
                .nombres("Carlos")
                .apellidos("Mendoza")
                .build());

        DepositoJudicial deposito = depositoRepository.save(DepositoJudicial.builder()
                .expediente(expediente)
                .beneficiario(benefDeposito)
                .numeroDeposito("DEP-2026-FIX04-001")
                .depositante("Consignante Sintético")
                .moneda("PEN")
                .monto(new BigDecimal("2500.00"))
                .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                .fechaEmision(T0.minusSeconds(3600))
                .build());

        // 1. Grupo A: 6 solicitudes PENDIENTE de depósito con exactamente la misma fechaRegistro = T0
        // (Cada MODIFICACION_DEPOSITO apunta a su propio depósito conforme a V9 uq_solicitud_deposito_abierta;
        //  ALTA_DEPOSITO apunta al expediente con idDeposito = null conforme a V9 chk_solicitud_objetivo)
        for (int i = 0; i < 6; i++) {
            TipoCambio tipo = (i % 2 == 0) ? TipoCambio.ALTA_DEPOSITO : TipoCambio.MODIFICACION_DEPOSITO;
            DepositoJudicial depObjetivo = (tipo == TipoCambio.ALTA_DEPOSITO)
                    ? null
                    : depositoRepository.save(DepositoJudicial.builder()
                            .expediente(expediente)
                            .beneficiario(benefDeposito)
                            .numeroDeposito("DEP-2026-FIX04-A-" + i)
                            .depositante("Consignante Sintético")
                            .moneda("PEN")
                            .monto(new BigDecimal("2500.00"))
                            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                            .fechaEmision(T0.minusSeconds(3600))
                            .build());
            SolicitudCambio saved = solicitudRepository.save(SolicitudCambio.builder()
                    .deposito(depObjetivo)
                    .expediente(expediente)
                    .idUsuarioRegistra(registrador)
                    .tipoCambio(tipo)
                    .datosPropuestos("{\"grupo\":\"A\",\"seq\":" + i + "}")
                    .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                    .fechaRegistro(T0)
                    .build());
            tiedIdsAtT0.add(saved.getIdSolicitudCambio());
        }

        // 2. Grupo B-depósito: 8 solicitudes PENDIENTE adicionales (total depósito = 14)
        for (int i = 0; i < 8; i++) {
            TipoCambio tipo = (i % 2 == 0) ? TipoCambio.MODIFICACION_DEPOSITO : TipoCambio.ANULACION_DEPOSITO;
            DepositoJudicial depGrupoB = depositoRepository.save(DepositoJudicial.builder()
                    .expediente(expediente)
                    .beneficiario(benefDeposito)
                    .numeroDeposito("DEP-2026-FIX04-B-" + i)
                    .depositante("Consignante Sintético")
                    .moneda("PEN")
                    .monto(new BigDecimal("2500.00"))
                    .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                    .fechaEmision(T0.minusSeconds(3600))
                    .build());
            solicitudRepository.save(SolicitudCambio.builder()
                    .deposito(depGrupoB)
                    .expediente(expediente)
                    .idUsuarioRegistra(registrador)
                    .tipoCambio(tipo)
                    .datosPropuestos("{\"grupo\":\"B-DEP\",\"seq\":" + i + "}")
                    .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                    .fechaRegistro(T0.plusSeconds(60L * (i + 1)))
                    .build());
        }

        // 3. Grupo B-revocación: 10 solicitudes PENDIENTE REVOCACION_ASOCIACION + 1 subsanada (total revocación = 11)
        for (int i = 0; i < 10; i++) {
            Beneficiario benef = beneficiarioRepository.save(Beneficiario.builder()
                    .dni("TST" + String.format("%05d", i))
                    .nombres("Beneficiario" + i)
                    .apellidos("Sintetico")
                    .build());
            BeneficiarioExpediente rel = asociacionRepository.save(BeneficiarioExpediente.builder()
                    .beneficiario(benef)
                    .expediente(expediente)
                    .relacionExpediente("TITULAR")
                    .fechaAsociacion(T0.minusSeconds(7200))
                    .fechaInicio(T0.minusSeconds(7200))
                    .estadoAsociacion(EstadoAsociacion.ACTIVO)
                    .autorizado(true)
                    .idUsuarioRegistra(registrador)
                    .build());
            solicitudRepository.save(SolicitudCambio.builder()
                    .expediente(expediente)
                    .beneficiarioExpediente(rel)
                    .idUsuarioRegistra(registrador)
                    .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
                    .datosPropuestos("{\"motivo\":\"Revocación sintética " + i + "\"}")
                    .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                    .fechaRegistro(T0.plusSeconds(500L + (i * 30L)))
                    .build());
        }

        // Solicitud subsanada mediante flujo real del servicio (OBSERVADA -> PENDIENTE, rondaRevision=2)
        Beneficiario benefSub = beneficiarioRepository.save(Beneficiario.builder()
                .dni("TESTDNI2")
                .nombres("Subsanada")
                .apellidos("Sintetica")
                .build());
        BeneficiarioExpediente relSub = asociacionRepository.save(BeneficiarioExpediente.builder()
                .beneficiario(benefSub)
                .expediente(expediente)
                .relacionExpediente("TITULAR")
                .fechaAsociacion(T0.minusSeconds(7200))
                .fechaInicio(T0.minusSeconds(7200))
                .estadoAsociacion(EstadoAsociacion.ACTIVO)
                .autorizado(true)
                .idUsuarioRegistra(registrador)
                .build());
        SolicitudCambioResponse creadaSub = solicitudService.solicitarRevocacionAsociacion(
                relSub.getIdRelacion(),
                new SolicitarRevocacionAsociacionRequest("Mandato judicial por subsanar", null),
                registrador, "127.0.0.1");
        solicitudService.observar(
                creadaSub.idSolicitudCambio(), "Adjuntar sustento firmado",
                validadorExterno, "127.0.0.1", Set.of("ASOCIACION_REVOCAR_VALIDAR"));
        SolicitudCambioResponse reenviada = solicitudService.subsanarRevocacionAsociacion(
                relSub.getIdRelacion(), creadaSub.idSolicitudCambio(),
                new SubsanarRevocacionRequest("Sustento adjuntado"),
                registrador, "127.0.0.1", Set.of("ASOCIACION_REVOCAR_SOLICITAR"));
        subsanadaId = reenviada.idSolicitudCambio();
        assertThat(reenviada.estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(reenviada.rondaRevision()).isEqualTo(2);

        // 4. Grupo C: 4 solicitudes no-PENDIENTE (OBSERVADA, APROBADA, RECHAZADA) excluidas de /pendientes
        SolicitudCambio obsDep = solicitudRepository.save(SolicitudCambio.builder()
                .deposito(null).expediente(expediente).idUsuarioRegistra(registrador)
                .tipoCambio(TipoCambio.ALTA_DEPOSITO).datosPropuestos("{\"grupo\":\"OBS\"}")
                .estadoSolicitud(EstadoSolicitud.PENDIENTE).fechaRegistro(T0.minusSeconds(300)).build());
        obsDep.resolver(EstadoSolicitud.OBSERVADA, validadorExterno, "Falta sello");
        excludedNonPendingIds.add(solicitudRepository.save(obsDep).getIdSolicitudCambio());

        SolicitudCambio aprDep = solicitudRepository.save(SolicitudCambio.builder()
                .deposito(deposito).expediente(expediente).idUsuarioRegistra(registrador)
                .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO).datosPropuestos("{\"grupo\":\"APR\"}")
                .estadoSolicitud(EstadoSolicitud.PENDIENTE).fechaRegistro(T0.minusSeconds(250)).build());
        aprDep.resolver(EstadoSolicitud.APROBADA, validadorExterno, null);
        excludedNonPendingIds.add(solicitudRepository.save(aprDep).getIdSolicitudCambio());

        Beneficiario benefExcl1 = beneficiarioRepository.save(Beneficiario.builder()
                .dni("TESTDNI3").nombres("Excl1").apellidos("Obs").build());
        BeneficiarioExpediente relExcl1 = asociacionRepository.save(BeneficiarioExpediente.builder()
                .beneficiario(benefExcl1).expediente(expediente).relacionExpediente("TITULAR")
                .fechaAsociacion(T0.minusSeconds(7200)).fechaInicio(T0.minusSeconds(7200))
                .estadoAsociacion(EstadoAsociacion.ACTIVO).autorizado(true).idUsuarioRegistra(registrador).build());
        SolicitudCambio obsRev = solicitudRepository.save(SolicitudCambio.builder()
                .expediente(expediente).beneficiarioExpediente(relExcl1).idUsuarioRegistra(registrador)
                .tipoCambio(TipoCambio.REVOCACION_ASOCIACION).datosPropuestos("{\"motivo\":\"Obs rev\"}")
                .estadoSolicitud(EstadoSolicitud.PENDIENTE).fechaRegistro(T0.minusSeconds(200)).build());
        obsRev.resolver(EstadoSolicitud.OBSERVADA, validadorExterno, "Observada");
        excludedNonPendingIds.add(solicitudRepository.save(obsRev).getIdSolicitudCambio());

        Beneficiario benefExcl2 = beneficiarioRepository.save(Beneficiario.builder()
                .dni("TESTDNI4").nombres("Excl2").apellidos("Rech").build());
        BeneficiarioExpediente relExcl2 = asociacionRepository.save(BeneficiarioExpediente.builder()
                .beneficiario(benefExcl2).expediente(expediente).relacionExpediente("TITULAR")
                .fechaAsociacion(T0.minusSeconds(7200)).fechaInicio(T0.minusSeconds(7200))
                .estadoAsociacion(EstadoAsociacion.ACTIVO).autorizado(true).idUsuarioRegistra(registrador).build());
        SolicitudCambio rechRev = solicitudRepository.save(SolicitudCambio.builder()
                .expediente(expediente).beneficiarioExpediente(relExcl2).idUsuarioRegistra(registrador)
                .tipoCambio(TipoCambio.REVOCACION_ASOCIACION).datosPropuestos("{\"motivo\":\"Rech rev\"}")
                .estadoSolicitud(EstadoSolicitud.PENDIENTE).fechaRegistro(T0.minusSeconds(150)).build());
        rechRev.resolver(EstadoSolicitud.RECHAZADA, validadorExterno, "Rechazada");
        excludedNonPendingIds.add(solicitudRepository.save(rechRev).getIdSolicitudCambio());
    }

    @Test
    @Order(3)
    @DisplayName("03. Paginación real (defaults, size=10, última, fuera de rango) y orden FIFO determinista con desempate")
    void paginacionYOrdenFifoEnPostgres16() throws Exception {
        stubTokens();

        // 1. Primera página con parámetros predeterminados (page=0, size=20)
        mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_AMBOS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(25))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.first").value(true))
                .andExpect(jsonPath("$.last").value(false))
                .andExpect(jsonPath("$.content.length()").value(20));

        // 2. Recorrer las 3 páginas con size=10 (10, 10, 5)
        List<Long> allIds = new ArrayList<>();
        List<Instant> allTimestamps = new ArrayList<>();

        for (int p = 0; p < 3; p++) {
            MvcResult res = mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                            .param("page", String.valueOf(p))
                            .param("size", "10")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR_AMBOS))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(p))
                    .andExpect(jsonPath("$.size").value(10))
                    .andExpect(jsonPath("$.totalElements").value(25))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.first").value(p == 0))
                    .andExpect(jsonPath("$.last").value(p == 2))
                    .andReturn();

            JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
            JsonNode content = root.get("content");
            assertThat(content.size()).isEqualTo(p < 2 ? 10 : 5);
            for (JsonNode item : content) {
                allIds.add(item.get("idSolicitudCambio").asLong());
                allTimestamps.add(Instant.parse(item.get("fechaRegistro").asText()));
                assertThat(item.get("estadoSolicitud").asText()).isEqualTo("PENDIENTE");
            }
        }

        // Sin duplicados, excluye OBSERVADA/APROBADA/RECHAZADA y mantiene FIFO + desempate por id
        assertThat(allIds).hasSize(25);
        assertThat(new HashSet<>(allIds)).hasSize(25);
        assertThat(allIds).doesNotContainAnyElementsOf(excludedNonPendingIds);
        assertThat(allIds).contains(subsanadaId);
        for (int i = 1; i < allTimestamps.size(); i++) {
            assertThat(allTimestamps.get(i)).isAfterOrEqualTo(allTimestamps.get(i - 1));
        }
        assertThat(allIds.subList(0, 6)).containsExactlyElementsOf(tiedIdsAtT0);

        // 3. Página fuera de rango
        mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .param("page", "99")
                        .param("size", "10")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_AMBOS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.page").value(99))
                .andExpect(jsonPath("$.totalElements").value(25))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.first").value(false))
                .andExpect(jsonPath("$.last").value(true));
    }

    @Test
    @Order(4)
    @DisplayName("04. Filtro por tipoCambio y RBAC SQL estricto antes de paginar y calcular totalElements")
    void filtroTipoCambioYRbacAntesDePaginar() throws Exception {
        stubTokens();

        // Actor con ambas authorities filtrando por REVOCACION_ASOCIACION -> 11 registros en 3 páginas de 5
        MvcResult revRes = mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .param("page", "2")
                        .param("size", "5")
                        .param("tipoCambio", "REVOCACION_ASOCIACION")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_AMBOS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(11))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.first").value(false))
                .andExpect(jsonPath("$.last").value(true))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andReturn();
        JsonNode revLast = objectMapper.readTree(revRes.getResponse().getContentAsString()).get("content").get(0);
        assertThat(revLast.get("idSolicitudCambio").asLong()).isEqualTo(subsanadaId);
        assertThat(revLast.get("rondaRevision").asInt()).isEqualTo(2);

        // Actor con solo ASOCIACION_REVOCAR_VALIDAR: ve exactamente las 11 revocaciones (excluye 14 depósitos antes del COUNT)
        MvcResult soloRevRes = mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_SOLO_REVOCACION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(11))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.content.length()").value(11))
                .andReturn();
        for (JsonNode item : objectMapper.readTree(soloRevRes.getResponse().getContentAsString()).get("content")) {
            assertThat(item.get("tipoCambio").asText()).isEqualTo("REVOCACION_ASOCIACION");
        }

        // Actor con solo ASOCIACION_REVOCAR_VALIDAR intentando filtrar por ALTA_DEPOSITO -> 403
        mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .param("tipoCambio", "ALTA_DEPOSITO")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_SOLO_REVOCACION))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));

        // Actor con solo DEPOSITO_VALIDAR: ve exactamente los 14 depósitos (excluye 11 revocaciones antes del COUNT)
        MvcResult soloDepRes = mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_SOLO_DEPOSITO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(14))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.content.length()").value(14))
                .andReturn();
        for (JsonNode item : objectMapper.readTree(soloDepRes.getResponse().getContentAsString()).get("content")) {
            assertThat(item.get("tipoCambio").asText()).isNotEqualTo("REVOCACION_ASOCIACION");
        }

        // Actor sin ASOCIACION_REVOCAR_VALIDAR intentando filtrar por REVOCACION_ASOCIACION -> 403 Forbidden
        mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .param("tipoCambio", "REVOCACION_ASOCIACION")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_SOLO_DEPOSITO))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));

        // PERSONAL_JUDICIAL y ADMINISTRADOR -> 403; sin token -> 401
        mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                        .header("Authorization", "Bearer " + TOKEN_ADMIN))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @Order(5)
    @DisplayName("05. Validaciones HTTP 400 RFC 7807 con parámetros inválidos sin exponer detalles internos")
    void validacionesHttp400Rfc7807() throws Exception {
        stubTokens();

        List<Map.Entry<String, String>> invalidParams = List.of(
                Map.entry("page", "abc"),
                Map.entry("page", "-1"),
                Map.entry("size", "0"),
                Map.entry("size", "101"),
                Map.entry("tipoCambio", "INVALIDO")
        );

        for (Map.Entry<String, String> entry : invalidParams) {
            MvcResult result = mockMvc.perform(get("/api/v1/solicitudes-cambio/pendientes")
                            .param(entry.getKey(), entry.getValue())
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR_AMBOS))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.title").isNotEmpty())
                    .andExpect(jsonPath("$.detail").isNotEmpty())
                    .andExpect(jsonPath("$.errores").isArray())
                    .andReturn();

            String body = result.getResponse().getContentAsString();
            assertThat(body)
                    .doesNotContain("pe.gob.pj")
                    .doesNotContain("Exception")
                    .doesNotContain("TipoCambio")
                    .doesNotContain("NumberFormatException")
                    .doesNotContain("listarPendientes")
                    .doesNotContain("SELECT ");
        }
    }

    @Test
    @Order(6)
    @DisplayName("06. Documenta EXPLAIN (ANALYZE, BUFFERS) de la consulta paginada en PostgreSQL 16 (dataset sintético de 25 pendientes)")
    void documentaExplainAnalyzeBuffers() {
        List<String> planLines = jdbcTemplate.queryForList(
                "EXPLAIN (ANALYZE, BUFFERS) " +
                "SELECT id_solicitud_cambio, tipo_cambio, fecha_registro " +
                "FROM public.solicitud_cambio " +
                "WHERE estado_solicitud = 'PENDIENTE' " +
                "  AND tipo_cambio IN ('REVOCACION_ASOCIACION') " +
                "ORDER BY fecha_registro ASC, id_solicitud_cambio ASC " +
                "LIMIT 20 OFFSET 0",
                String.class);

        assertThat(planLines).isNotEmpty();
        log.info("EXPLAIN (ANALYZE, BUFFERS) sobre 29 filas totales (25 PENDIENTE):\n{}",
                String.join("\n", planLines));
    }
}

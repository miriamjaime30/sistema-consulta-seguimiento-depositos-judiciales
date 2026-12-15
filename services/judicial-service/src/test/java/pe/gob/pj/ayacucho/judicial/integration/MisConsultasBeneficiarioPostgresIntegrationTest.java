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
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.DesvincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.PortalBeneficiarioConsultaService;
import pe.gob.pj.ayacucho.judicial.deposit.DepositoAltaDirectaHistoricaFixture;
import pe.gob.pj.ayacucho.judicial.deposit.dto.RegistrarDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.security.JwtTokenValidator;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Integración PostgreSQL 16: Consulta Autónoma del Beneficiario, Anti-IDOR, Publicación y Concurrencia")
class MisConsultasBeneficiarioPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_portal_test")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        if (!postgres.isRunning()) {
            postgres.start();
        }
        createReportRuntimeRoleForMigrations();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        registry.add("app.reportes.pdf.max-evidencias-relacionadas", () -> "2");
    }

    private static void createReportRuntimeRoleForMigrations() {
        try (Connection connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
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
    @Autowired private DepositoVersionRepository versionRepository;
    @Autowired private HistorialDepositoRepository historialRepository;
    @Autowired private AuditoriaJudicialRepository auditoriaRepository;
    @Autowired private PortalBeneficiarioConsultaService portalService;

    @MockBean
    private JwtTokenValidator tokenValidator;

    private static final AtomicInteger SEQ = new AtomicInteger(1000);

    private static final UUID REGISTRADOR_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID VALIDADOR_1_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID VALIDADOR_2_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final String TOKEN_REGISTRADOR = "jwt.portal.registrador";
    private static final String TOKEN_VALIDADOR_1 = "jwt.portal.validador1";
    private static final String TOKEN_VALIDADOR_2 = "jwt.portal.validador2";

    private void stubStaffTokens() {
        stubJwt(TOKEN_REGISTRADOR, REGISTRADOR_ID, "jperez",
                List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR", "ASOCIACION_CONSULTAR", "BENEFICIARIO_VINCULAR_USUARIO"));
        stubJwt(TOKEN_VALIDADOR_1, VALIDADOR_1_ID, "mvalidador1",
                List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "ASOCIACION_REVOCAR_VALIDAR", "EXPEDIENTE_CONSULTAR"));
        stubJwt(TOKEN_VALIDADOR_2, VALIDADOR_2_ID, "mvalidador2",
                List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "ASOCIACION_REVOCAR_VALIDAR", "EXPEDIENTE_CONSULTAR"));
    }

    private String stubBeneficiaryJwt(UUID userId, String username) {
        String token = "jwt.benef." + userId;
        stubJwt(token, userId, username,
                List.of("BENEFICIARIO"),
                List.of("BENEFICIARIO_EXPEDIENTE_CONSULTAR", "BENEFICIARIO_DEPOSITO_CONSULTAR"));
        return token;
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

    private Beneficiario crearBeneficiario(UUID idUsuario, String nombres) {
        int s = SEQ.incrementAndGet();
        return beneficiarioRepository.saveAndFlush(Beneficiario.builder()
                .idUsuario(idUsuario)
                .dni("TST" + String.format("%05d", s))
                .nombres(nombres)
                .apellidos("Ayacucho")
                .build());
    }

    private Expediente crearExpediente(int anio, String materia) {
        int s = SEQ.incrementAndGet();
        return expedienteRepository.saveAndFlush(Expediente.builder()
                .numeroExpediente(String.format("%05d-%d-0-AYAC-JR-FA-01", s, anio))
                .anio(anio)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("FA")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia(materia)
                .juez("Dr. Ramos")
                .secretario("Sec. Soto")
                .build());
    }

    private BeneficiarioExpediente asociar(
            Beneficiario b,
            Expediente e,
            EstadoAsociacion estado,
            boolean autorizado,
            Instant inicio,
            Instant fin) {
        return asociacionRepository.saveAndFlush(BeneficiarioExpediente.builder()
                .beneficiario(b)
                .expediente(e)
                .relacionExpediente("DEMANDANTE")
                .fechaAsociacion(Instant.now().minus(5, ChronoUnit.DAYS))
                .fechaInicio(inicio)
                .fechaFin(fin)
                .estadoAsociacion(estado)
                .autorizado(autorizado)
                .motivoDesvinculacion("Motivo interno confidencial")
                .observacion("Observación interna confidencial")
                .idUsuarioRegistra(REGISTRADOR_ID)
                .build());
    }

    /** TASK-77F: depósito histórico de alta directa (ruta retirada), sin ALTA_DEPOSITO. */
    private long crearDepositoAltaDirectaHistorico(RegistrarDepositoRequest req) {
        return DepositoAltaDirectaHistoricaFixture.crear(
                new DepositoAltaDirectaHistoricaFixture.Repositorios(
                        expedienteRepository, beneficiarioRepository, depositoRepository,
                        versionRepository, historialRepository, auditoriaRepository),
                req, REGISTRADOR_ID).getIdDeposito();
    }

    private long aprobarAltaDeposito(
            Long idExpediente,
            Long idBeneficiario,
            String numeroDeposito,
            BigDecimal monto,
            String organo,
            String motivo) throws Exception {
        String benefLine = idBeneficiario != null ? "\"idBeneficiario\": " + idBeneficiario + "," : "";
        String altaJson = """
                {
                  "idExpediente": %d,
                  %s
                  "numeroDeposito": "%s",
                  "depositante": "Consignante Judicial S.A.",
                  "moneda": "PEN",
                  "monto": %s,
                  "fechaEmision": "2026-11-20T10:00:00Z",
                  "organoJurisdiccional": "%s",
                  "secretario": "Sec. Soto",
                  "demandante": "Beneficiario Titular",
                  "demandado": "Demandado Uno",
                  "motivoDeposito": "%s"
                }
                """.formatted(idExpediente, benefLine, numeroDeposito, monto.toPlainString(), organo, motivo);

        MvcResult reg = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_REGISTRADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                null, idExpediente, TipoCambio.ALTA_DEPOSITO, null, altaJson, null))))
                .andExpect(status().isCreated())
                .andReturn();
        long idSol = objectMapper.readTree(reg.getResponse().getContentAsString()).get("idSolicitudCambio").asLong();

        MvcResult apr = mockMvc.perform(post("/api/v1/solicitudes-cambio/{id}/aprobar", idSol)
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"))
                .andReturn();
        return objectMapper.readTree(apr.getResponse().getContentAsString()).get("idDeposito").asLong();
    }

    @Test
    @Order(1)
    @DisplayName("1. Aislamiento B1 vs B2 en expediente compartido, exclusión de NULL y depósitos no validados (even con fecha DB manual)")
    void aislamientoEntreBeneficiarios_exclusionNullYNoValidados() throws Exception {
        stubStaffTokens();

        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        String tokenB1 = stubBeneficiaryJwt(u1, "b1.portal");
        String tokenB2 = stubBeneficiaryJwt(u2, "b2.portal");

        Beneficiario b1 = crearBeneficiario(u1, "Rosa");
        Beneficiario b2 = crearBeneficiario(u2, "Carlos");
        Expediente expCompartido = crearExpediente(2026, "ALIMENTOS");
        Expediente expSoloB2 = crearExpediente(2025, "CIVIL");

        Instant haceUnaHora = Instant.now().minus(1, ChronoUnit.HOURS);
        asociar(b1, expCompartido, EstadoAsociacion.ACTIVO, true, haceUnaHora, null);
        asociar(b2, expCompartido, EstadoAsociacion.ACTIVO, true, haceUnaHora, null);
        asociar(b2, expSoloB2, EstadoAsociacion.ACTIVO, true, haceUnaHora, null);

        // Depósitos aprobados vía ALTA_DEPOSITO en el MISMO expediente compartido
        long depB1 = aprobarAltaDeposito(
                expCompartido.getIdExpediente(), b1.getIdBeneficiario(),
                "DEP-B1-OK-01", new BigDecimal("1500.00"), "1er Juzgado Ayacucho", "Alimentos B1");
        long depB2 = aprobarAltaDeposito(
                expCompartido.getIdExpediente(), b2.getIdBeneficiario(),
                "DEP-B2-OK-02", new BigDecimal("2500.00"), "1er Juzgado Ayacucho", "Alimentos B2");
        long depSinBenef = aprobarAltaDeposito(
                expCompartido.getIdExpediente(), null,
                "DEP-NULL-03", new BigDecimal("900.00"), "1er Juzgado Ayacucho", "Sin beneficiario");

        // TASK-77F: el alta directa está retirada -> 410 Gone sin persistir ningún depósito
        RegistrarDepositoRequest altaDirecta = new RegistrarDepositoRequest(
                expCompartido.getIdExpediente(), b1.getIdBeneficiario(),
                "DEP-MANUAL-04", "Depositante Manual", "PEN", new BigDecimal("700.00"),
                Instant.now().minus(1, ChronoUnit.DAYS), "1er Juzgado Ayacucho",
                "Sec. Soto", "Rosa", "Demandado", "Borrador sin validar");
        mockMvc.perform(post("/api/v1/depositos")
                        .header("Authorization", "Bearer " + TOKEN_REGISTRADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(altaDirecta)))
                .andExpect(status().isGone());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_judicial WHERE numero_deposito = ?", Integer.class, "DEP-MANUAL-04"))
                .isZero();

        // Depósito histórico de alta directa (anterior a TASK-77F, sin four-eyes) para B1
        long depManualSinValidar = crearDepositoAltaDirectaHistorico(altaDirecta);

        // Incluso si alguien inserta una fecha_ultima_verificacion manual en depManualSinValidar sin flujo acreditado,
        // NO debe exponerlo ni marcarlo verificado.
        jdbcTemplate.update("UPDATE deposito_judicial SET fecha_ultima_verificacion = ? WHERE id_deposito = ?",
                Timestamp.from(Instant.now()), depManualSinValidar);

        // B1 lista únicamente SU expediente y únicamente SU depósito acreditado (DEP-B1-OK-01)
        MvcResult expListRes = mockMvc.perform(get("/api/v1/mis-expedientes")
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].idExpediente").value(expCompartido.getIdExpediente()))
                .andReturn();
        assertThat(expListRes.getResponse().getContentAsString())
                .doesNotContain("Motivo interno confidencial")
                .doesNotContain("Observación interna confidencial")
                .doesNotContain(REGISTRADOR_ID.toString());

        // B1 intentando acceder a expediente solo de B2 -> 404 uniforme y filtro ?idExpediente vacío
        mockMvc.perform(get("/api/v1/mis-expedientes/{id}", expSoloB2.getIdExpediente())
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/mis-depositos?idExpediente={id}", expSoloB2.getIdExpediente())
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // B1 en /mis-depositos ve exclusivamente depB1 (ni depB2 del mismo expediente, ni depSinBenef, ni depManualSinValidar)
        mockMvc.perform(get("/api/v1/mis-depositos?idBeneficiario={ajeno}&dni=DNI-TEST-QUERY-001", b2.getIdBeneficiario())
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].idDeposito").value(depB1))
                .andExpect(jsonPath("$.content[0].verificado").value(false))
                .andExpect(jsonPath("$.content[0].fechaUltimaVerificacion").doesNotExist());

        // Detalle e historial propios para depB1 OK; todos los ajenos / NULL / no validados -> 404 uniforme
        mockMvc.perform(get("/api/v1/mis-depositos/{id}", depB1)
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.numeroDeposito").value("DEP-B1-OK-01"))
                .andExpect(jsonPath("$.verificado").value(false))
                .andExpect(jsonPath("$.fechaUltimaVerificacion").doesNotExist());

        for (long forbiddenDepositId : List.of(depB2, depSinBenef, depManualSinValidar)) {
            mockMvc.perform(get("/api/v1/mis-depositos/{id}", forbiddenDepositId)
                            .header("Authorization", "Bearer " + tokenB1))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get("/api/v1/mis-depositos/{id}/historial", forbiddenDepositId)
                            .header("Authorization", "Bearer " + tokenB1))
                    .andExpect(status().isNotFound());
        }

        // B2 ve exclusivamente depB2 (nunca depB1)
        mockMvc.perform(get("/api/v1/mis-depositos")
                        .header("Authorization", "Bearer " + tokenB2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].idDeposito").value(depB2));

        // Beneficiario bloqueado en endpoints internos
        mockMvc.perform(get("/api/v1/depositos/{id}", depB1)
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isForbidden());
    }

    @Test
    @Order(2)
    @DisplayName("2. Modificación pendiente/observada preserva versión aprobada; versión huérfana v3 sin solicitud propia queda excluida")
    void modificacionesVersionesYExclusionVersionSinSolicitudPropia() throws Exception {
        stubStaffTokens();

        UUID u1 = UUID.randomUUID();
        String tokenB1 = stubBeneficiaryJwt(u1, "b.versiones");
        Beneficiario b1 = crearBeneficiario(u1, "Elena");
        Expediente exp = crearExpediente(2026, "CIVIL");
        asociar(b1, exp, EstadoAsociacion.ACTIVO, true, Instant.now().minus(1, ChronoUnit.DAYS), null);

        long idDeposito = aprobarAltaDeposito(
                exp.getIdExpediente(), b1.getIdBeneficiario(),
                "DEP-VER-01", new BigDecimal("3100.00"), "Juzgado Inicial V1", "Motivo V1");

        // Obtener idVersion v1 y crear MODIFICACION_DEPOSITO pendiente
        Long idVersionV1 = jdbcTemplate.queryForObject(
                "SELECT id_version FROM deposito_version WHERE id_deposito = ? AND es_vigente = TRUE",
                Long.class, idDeposito);
        String modJson = """
                {
                  "organoJurisdiccional": "2do Juzgado Modificado V2",
                  "secretario": "Sec. Modificada Segunda",
                  "demandante": "Elena Ayacucho",
                  "demandado": "Demandado Uno",
                  "motivoDeposito": "Motivo Actualizado V2",
                  "motivoCambio": "Actualización de despacho judicial"
                }
                """;
        String datosAnt = "{\"idVersionVigente\":" + idVersionV1 + "}";
        MvcResult regMod = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_REGISTRADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                idDeposito, null, TipoCambio.MODIFICACION_DEPOSITO, datosAnt, conNumeroVerificado(modJson, idDeposito), null))))
                .andExpect(status().isCreated())
                .andReturn();
        long idSolMod = objectMapper.readTree(regMod.getResponse().getContentAsString()).get("idSolicitudCambio").asLong();

        // Mientras está PENDIENTE y luego OBSERVADA, B1 sigue viendo V1 aprobada
        mockMvc.perform(get("/api/v1/mis-depositos/{id}", idDeposito)
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idVersionVigente").value(idVersionV1))
                .andExpect(jsonPath("$.organoJurisdiccional").value("Juzgado Inicial V1"))
                .andExpect(jsonPath("$.motivoDeposito").value("Motivo V1"));

        mockMvc.perform(post("/api/v1/solicitudes-cambio/{id}/observar", idSolMod)
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Observación interna confidencial cuatro ojos\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/mis-depositos/{id}", idDeposito)
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idVersionVigente").value(idVersionV1));

        // Rechazar solicitud observada para poder abrir una nueva MODIFICACION_DEPOSITO (uq_solicitud_deposito_abierta)
        mockMvc.perform(post("/api/v1/solicitudes-cambio/{id}/rechazar", idSolMod)
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Rechazada tras observación interna\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/mis-depositos/{id}", idDeposito)
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idVersionVigente").value(idVersionV1));

        // Registrar segunda MODIFICACION_DEPOSITO y aprobar por VALIDADOR_2 -> publica V2
        MvcResult regMod2 = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_REGISTRADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                idDeposito, null, TipoCambio.MODIFICACION_DEPOSITO, datosAnt, conNumeroVerificado(modJson, idDeposito), null))))
                .andExpect(status().isCreated())
                .andReturn();
        long idSolMod2 = objectMapper.readTree(regMod2.getResponse().getContentAsString()).get("idSolicitudCambio").asLong();

        mockMvc.perform(get("/api/v1/mis-depositos/{id}", idDeposito)
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idVersionVigente").value(idVersionV1));

        mockMvc.perform(post("/api/v1/solicitudes-cambio/{id}/aprobar", idSolMod2)
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_2))
                .andExpect(status().isOk());

        Long idVersionV2 = jdbcTemplate.queryForObject(
                "SELECT id_version FROM deposito_version WHERE id_deposito = ? AND es_vigente = TRUE",
                Long.class, idDeposito);
        assertThat(idVersionV2).isNotEqualTo(idVersionV1);

        mockMvc.perform(get("/api/v1/mis-depositos/{id}", idDeposito)
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idVersionVigente").value(idVersionV2))
                .andExpect(jsonPath("$.organoJurisdiccional").value("2do Juzgado Modificado V2"))
                .andExpect(jsonPath("$.motivoDeposito").value("Motivo Actualizado V2"))
                .andExpect(jsonPath("$.verificado").value(false))
                .andExpect(jsonPath("$.fechaUltimaVerificacion").doesNotExist());

        // Historial sin fuga de idUsuario, idSolicitudCambio ni observaciones internas
        MvcResult histRes = mockMvc.perform(get("/api/v1/mis-depositos/{id}/historial", idDeposito)
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andReturn();
        String histBody = histRes.getResponse().getContentAsString();
        assertThat(histBody)
                .doesNotContain("idUsuario")
                .doesNotContain("idSolicitudCambio")
                .doesNotContain("Observación interna confidencial")
                .doesNotContain(VALIDADOR_1_ID.toString())
                .doesNotContain(VALIDADOR_2_ID.toString());

        // Regla crítica §2.3-2.4: si existe una versión v3 marcada es_vigente=TRUE sin solicitud aprobada vinculada a v3,
        // las solicitudes aprobadas de v1/v2 NO acreditan v3 -> depósito excluido por completo!
        jdbcTemplate.update("UPDATE deposito_version SET es_vigente = FALSE WHERE id_version = ?", idVersionV2);
        jdbcTemplate.update("""
                INSERT INTO deposito_version (id_deposito, numero_deposito, organo_jurisdiccional, secretario, demandante, demandado, depositante, moneda, monto, motivo_deposito, es_vigente)
                VALUES (?, 'DEP-VER-01', 'Juzgado No Aprobado V3', 'Sec. X', 'Elena Ayacucho', 'Demandado Uno', 'Consignante Judicial S.A.', 'PEN', 3100.00, 'V3 Huérfana', TRUE)
                """, idDeposito);

        mockMvc.perform(get("/api/v1/mis-depositos/{id}", idDeposito)
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/mis-depositos")
                        .header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @Order(3)
    @DisplayName("3. Asociaciones INACTIVO, REVOCADO, autorizado=false y fuera de vigencia bloquean expediente y depósitos")
    void vigenciaAsociaciones_filtraExpedientesYDepositos() throws Exception {
        stubStaffTokens();

        UUID u = UUID.randomUUID();
        String tokenB = stubBeneficiaryJwt(u, "b.vigencias");
        Beneficiario ben = crearBeneficiario(u, "Mateo");

        Expediente eVigente = crearExpediente(2026, "ALIMENTOS");
        Expediente eInactivo = crearExpediente(2026, "CIVIL");
        Expediente eRevocado = crearExpediente(2026, "LABORAL");
        Expediente eNoAut = crearExpediente(2026, "PENAL");
        Expediente eVencida = crearExpediente(2025, "FAMILIA");
        Expediente eFutura = crearExpediente(2026, "CONSTITUCIONAL");

        Instant ahora = Instant.now();
        asociar(ben, eVigente, EstadoAsociacion.ACTIVO, true, ahora.minus(2, ChronoUnit.DAYS), null);
        asociar(ben, eInactivo, EstadoAsociacion.INACTIVO, false, ahora.minus(2, ChronoUnit.DAYS), ahora.minus(1, ChronoUnit.HOURS));
        asociar(ben, eRevocado, EstadoAsociacion.REVOCADO, false, ahora.minus(2, ChronoUnit.DAYS), ahora.minus(1, ChronoUnit.HOURS));
        asociar(ben, eNoAut, EstadoAsociacion.ACTIVO, false, ahora.minus(2, ChronoUnit.DAYS), null);
        asociar(ben, eVencida, EstadoAsociacion.ACTIVO, true, ahora.minus(5, ChronoUnit.DAYS), ahora.minus(1, ChronoUnit.MINUTES));
        asociar(ben, eFutura, EstadoAsociacion.ACTIVO, true, ahora.plus(1, ChronoUnit.DAYS), null);

        long depVigente = aprobarAltaDeposito(eVigente.getIdExpediente(), ben.getIdBeneficiario(),
                "DEP-VIG-01", new BigDecimal("500.00"), "Juzgado Vigente", "Vigente");

        // Crear un depósito aprobado mientras la asociación estuvo brevemente activa y luego marcar asociación vencida/revocada
        Expediente eLuegoRev = crearExpediente(2026, "ALIMENTOS");
        BeneficiarioExpediente asocLuegoRev = asociar(ben, eLuegoRev, EstadoAsociacion.ACTIVO, true, ahora.minus(1, ChronoUnit.HOURS), null);
        long depLuegoRev = aprobarAltaDeposito(eLuegoRev.getIdExpediente(), ben.getIdBeneficiario(),
                "DEP-REV-02", new BigDecimal("600.00"), "Juzgado Rev", "Luego revocado");
        jdbcTemplate.update("UPDATE beneficiario_expediente SET estado_asociacion = 'REVOCADO', autorizado = FALSE, fecha_fin = ? WHERE id_relacion = ?",
                Timestamp.from(Instant.now()), asocLuegoRev.getIdRelacion());

        mockMvc.perform(get("/api/v1/mis-expedientes")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].idExpediente").value(eVigente.getIdExpediente()));

        for (Long idExpInvalido : List.of(
                eInactivo.getIdExpediente(),
                eRevocado.getIdExpediente(),
                eNoAut.getIdExpediente(),
                eVencida.getIdExpediente(),
                eFutura.getIdExpediente(),
                eLuegoRev.getIdExpediente())) {
            mockMvc.perform(get("/api/v1/mis-expedientes/{id}", idExpInvalido)
                            .header("Authorization", "Bearer " + tokenB))
                    .andExpect(status().isNotFound());
        }

        mockMvc.perform(get("/api/v1/mis-depositos")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].idDeposito").value(depVigente));

        mockMvc.perform(get("/api/v1/mis-depositos/{id}", depLuegoRev)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        // Corte inmediato tras desvincular cuenta en judicial-service (mismo JWT vigente -> 403)
        mockMvc.perform(post("/api/v1/beneficiarios/{id}/vinculacion-usuario/desvincular", ben.getIdBeneficiario())
                        .header("Authorization", "Bearer " + TOKEN_REGISTRADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DesvincularUsuarioBeneficiarioRequest(
                                u, "Corte inmediato de acceso por deshabilitación"))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/mis-expedientes")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/mis-depositos/{id}", depVigente)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isForbidden());
    }

    @Test
    @Order(4)
    @DisplayName("4. Paginación, ordenamiento whitelist y concurrencia real lectura vs aprobación MODIFICACION_DEPOSITO")
    void paginacionOrdenamientoYConcurrenciaLecturaVsAprobacion() throws Exception {
        stubStaffTokens();

        UUID u = UUID.randomUUID();
        String tokenB = stubBeneficiaryJwt(u, "b.pag.conc");
        Beneficiario ben = crearBeneficiario(u, "Sofía");
        Expediente exp = crearExpediente(2026, "ALIMENTOS");
        asociar(ben, exp, EstadoAsociacion.ACTIVO, true, Instant.now().minus(1, ChronoUnit.DAYS), null);

        long d1 = aprobarAltaDeposito(exp.getIdExpediente(), ben.getIdBeneficiario(),
                "DEP-ORD-01", new BigDecimal("300.00"), "Juzgado A", "Motivo A");
        long d2 = aprobarAltaDeposito(exp.getIdExpediente(), ben.getIdBeneficiario(),
                "DEP-ORD-02", new BigDecimal("100.00"), "Juzgado B", "Motivo B");
        long d3 = aprobarAltaDeposito(exp.getIdExpediente(), ben.getIdBeneficiario(),
                "DEP-ORD-03", new BigDecimal("200.00"), "Juzgado C", "Motivo C");

        // Ordenamiento por monto ASC paginado size=2
        mockMvc.perform(get("/api/v1/mis-depositos?page=0&size=2&sort=monto,asc")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content[0].idDeposito").value(d2))
                .andExpect(jsonPath("$.content[1].idDeposito").value(d3));

        mockMvc.perform(get("/api/v1/mis-depositos?page=1&size=2&sort=monto,asc")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].idDeposito").value(d1))
                .andExpect(jsonPath("$.last").value(true));

        // Sort no permitido -> 400
        mockMvc.perform(get("/api/v1/mis-depositos?sort=beneficiario.dni,asc")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isBadRequest());

        // Concurrencia: aprobar MODIFICACION_DEPOSITO en d1 mientras 4 hilos leen /mis-depositos/{d1}
        Long idVersionV1 = jdbcTemplate.queryForObject(
                "SELECT id_version FROM deposito_version WHERE id_deposito = ? AND es_vigente = TRUE",
                Long.class, d1);
        String modJson = """
                {
                  "organoJurisdiccional": "Juzgado Concurrente V2",
                  "secretario": "Sec. Concurrente Segunda",
                  "demandante": "Sofía Ayacucho",
                  "demandado": "Demandado Uno",
                  "motivoDeposito": "Motivo Concurrente V2",
                  "motivoCambio": "Prueba de lectura concurrente durante aprobación"
                }
                """;
        MvcResult regMod = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_REGISTRADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                d1, null, TipoCambio.MODIFICACION_DEPOSITO, "{\"idVersionVigente\":" + idVersionV1 + "}", conNumeroVerificado(modJson, d1), null))))
                .andExpect(status().isCreated())
                .andReturn();
        long idSol = objectMapper.readTree(regMod.getResponse().getContentAsString()).get("idSolicitudCambio").asLong();

        ExecutorService pool = Executors.newFixedThreadPool(5);
        CountDownLatch ready = new CountDownLatch(5);
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<String>> readers = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            readers.add(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                MvcResult res = mockMvc.perform(get("/api/v1/mis-depositos/{id}", d1)
                                .header("Authorization", "Bearer " + tokenB))
                        .andReturn();
                assertThat(res.getResponse().getStatus()).isEqualTo(200);
                JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
                return node.get("organoJurisdiccional").asText() + "|" + node.get("motivoDeposito").asText();
            });
        }
        Callable<Integer> approver = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return mockMvc.perform(post("/api/v1/solicitudes-cambio/{id}/aprobar", idSol)
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                    .andReturn().getResponse().getStatus();
        };

        try {
            List<Future<String>> readerFutures = new ArrayList<>();
            for (Callable<String> r : readers) {
                readerFutures.add(pool.submit(r));
            }
            Future<Integer> approveFuture = pool.submit(approver);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(approveFuture.get(15, TimeUnit.SECONDS)).isEqualTo(200);
            Set<String> validSnapshots = Set.of(
                    "Juzgado A|Motivo A",
                    "Juzgado Concurrente V2|Motivo Concurrente V2");
            for (Future<String> rf : readerFutures) {
                assertThat(rf.get(15, TimeUnit.SECONDS)).isIn(validSnapshots);
            }

            // Tras completar aprobación, todas las lecturas posteriores ven consistentemente V2
            mockMvc.perform(get("/api/v1/mis-depositos/{id}", d1)
                            .header("Authorization", "Bearer " + tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.organoJurisdiccional").value("Juzgado Concurrente V2"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Order(5)
    @DisplayName("5. Reporte PostgreSQL rechaza y audita exceso de cardinalidad de evidencias relacionadas")
    void reporteExcedeEvidenciasRelacionadas_rechazaConjuntoCompletoYAudita() throws Exception {
        stubStaffTokens();
        UUID beneficiarioUserId = UUID.randomUUID();
        String token = stubBeneficiaryJwt(beneficiarioUserId, "benef.evidencias");
        Beneficiario beneficiario = crearBeneficiario(beneficiarioUserId, "Evidencias");
        Expediente expediente = crearExpediente(2026, "EVIDENCIAS");
        asociar(beneficiario, expediente, EstadoAsociacion.ACTIVO, true, Instant.now().minus(1, ChronoUnit.HOURS), null);
        long depositoId = aprobarAltaDeposito(expediente.getIdExpediente(), beneficiario.getIdBeneficiario(),
                "DEP-EVIDENCIAS-01", new BigDecimal("45.00"), "Juzgado de Prueba", "Alta publicada");

        // Un caso válido con una evidencia de auditoría por depósito permanece dentro del cap=2.
        mockMvc.perform(get("/api/v1/mis-depositos/reporte-pdf")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        Instant ahora = Instant.now();
        for (int i = 0; i < 2; i++) {
            jdbcTemplate.update("""
                    INSERT INTO auditoria_judicial
                        (id_usuario, accion, entidad, id_entidad, fecha_operacion, detalle, direccion_ip)
                    VALUES (?, 'DEPOSITO_VERSIONADO', 'deposito_judicial', ?, ?, CAST(? AS jsonb), '127.0.0.1')
                    """, REGISTRADOR_ID, String.valueOf(depositoId), Timestamp.from(ahora.plusSeconds(i + 1)),
                    "{\"evento\":\"fixture-evidencia-" + i + "\"}");
        }

        MvcResult limite = mockMvc.perform(get("/api/v1/mis-depositos/reporte-pdf")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isPayloadTooLarge())
                .andReturn();
        assertThat(limite.getResponse().getContentType()).contains("application/problem+json");
        assertThat(limite.getResponse().getContentAsString()).doesNotStartWith("%PDF");

        Integer erroresAuditados = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM auditoria_reporte_descarga
                WHERE id_usuario = ? AND resultado = 'ERROR_LIMITE_RECURSOS'
                """, Integer.class, beneficiarioUserId);
        assertThat(erroresAuditados).isEqualTo(1);
        Integer exitosos = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM auditoria_reporte_descarga
                WHERE id_usuario = ? AND resultado = 'EXITOSO'
                """, Integer.class, beneficiarioUserId);
        assertThat(exitosos).isEqualTo(1);
    }

    @Test
    @Order(6)
    @DisplayName("6. TASK-77F: alta directa histórica + MODIFICACION aprobada con cuatro ojos no se publica en listado, detalle, historial ni PDF")
    void altaDirectaHistoricaConModificacionAprobada_noSePublica() throws Exception {
        stubStaffTokens();
        UUID u1 = UUID.randomUUID();
        String tokenB1 = stubBeneficiaryJwt(u1, "b.legado77f");
        Beneficiario b1 = crearBeneficiario(u1, "Legado");
        Expediente exp = crearExpediente(2026, "LEGADO");
        asociar(b1, exp, EstadoAsociacion.ACTIVO, true, Instant.now().minus(1, ChronoUnit.HOURS), null);

        // Control positivo: depósito nacido de ALTA_DEPOSITO aprobada con cuatro ojos
        long depOficial = aprobarAltaDeposito(exp.getIdExpediente(), b1.getIdBeneficiario(),
                "DEP-77F-OFICIAL", new BigDecimal("320.00"), "Juzgado Oficial", "Alta oficial");

        // Depósito histórico de alta directa
        long depLegado = crearDepositoAltaDirectaHistorico(new RegistrarDepositoRequest(
                exp.getIdExpediente(), b1.getIdBeneficiario(), "DEP-77F-LEGADO", "Consignante Judicial S.A.", "PEN",
                new BigDecimal("990.00"), Instant.parse("2026-11-20T10:00:00Z"), "Juzgado Legado",
                "Sec. Soto", "Beneficiario Titular", "Demandado Uno", "Alta directa histórica"));
        Long idVersionLegadoV1 = jdbcTemplate.queryForObject(
                "SELECT id_version FROM deposito_version WHERE id_deposito = ? AND es_vigente = TRUE",
                Long.class, depLegado);

        // MODIFICACION_DEPOSITO correctamente registrada y aprobada por otro usuario sobre el depósito legado
        String modJson = """
                {
                  "organoJurisdiccional": "Juzgado Legado Modificado",
                  "secretario": "Sec. Soto",
                  "demandante": "Beneficiario Titular",
                  "demandado": "Demandado Uno",
                  "motivoDeposito": "Alta directa histórica",
                  "motivoCambio": "Actualización administrativa"
                }
                """;
        MvcResult regMod = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_REGISTRADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depLegado, null, TipoCambio.MODIFICACION_DEPOSITO,
                                "{\"idVersionVigente\":" + idVersionLegadoV1 + "}", conNumeroVerificado(modJson, depLegado), null))))
                .andExpect(status().isCreated())
                .andReturn();
        long idMod = objectMapper.readTree(regMod.getResponse().getContentAsString()).get("idSolicitudCambio").asLong();
        mockMvc.perform(post("/api/v1/solicitudes-cambio/{id}/aprobar", idMod)
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"));

        // La evidencia de la modificación existe; el alta oficial no
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'deposito_judicial' AND id_entidad = ? "
                        + "AND accion = 'DEPOSITO_VERSIONADO'", Integer.class, String.valueOf(depLegado))).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE id_deposito = ? AND tipo_cambio = 'ALTA_DEPOSITO'",
                Integer.class, depLegado)).isZero();

        // Listado: solo el depósito oficial
        mockMvc.perform(get("/api/v1/mis-depositos").header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].idDeposito").value(depOficial));

        // Detalle e historial: oficial visible, legado 404 uniforme
        mockMvc.perform(get("/api/v1/mis-depositos/{id}", depOficial).header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.numeroDeposito").value("DEP-77F-OFICIAL"));
        mockMvc.perform(get("/api/v1/mis-depositos/{id}", depLegado).header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/mis-depositos/{id}/historial", depLegado).header("Authorization", "Bearer " + tokenB1))
                .andExpect(status().isNotFound());

        // PDF: mismos datos que el informe consolidado (consulta JPQL real en PostgreSQL + regla central)
        var datosReporte = portalService.prepararDatosReporte(u1, null);
        assertThat(datosReporte.items())
                .extracting(pe.gob.pj.ayacucho.judicial.report.dto.ReporteDepositoItem::idDeposito)
                .containsExactly(depOficial);
        var datosReporteExpediente = portalService.prepararDatosReporte(u1, exp.getIdExpediente());
        assertThat(datosReporteExpediente.items())
                .extracting(pe.gob.pj.ayacucho.judicial.report.dto.ReporteDepositoItem::idDeposito)
                .containsExactly(depOficial);
    }

    /**
     * TASK-UX-03C (D5): el número oficial verificado es obligatorio al registrar MODIFICACION_DEPOSITO. Se añade el
     * número real del depósito al inicio del payload sin alterar el resto del JSON.
     */
    private String conNumeroVerificado(String payload, Number idDeposito) {
        String numero = jdbcTemplate.queryForObject(
                "SELECT numero_deposito FROM deposito_judicial WHERE id_deposito = ?", String.class, idDeposito);
        int llave = payload.indexOf('{');
        return payload.substring(0, llave + 1) + "\"numeroDepositoVerificado\":\"" + numero + "\","
                + payload.substring(llave + 1);
    }
}

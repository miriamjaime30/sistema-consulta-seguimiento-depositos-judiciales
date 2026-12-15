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
import org.springframework.dao.DataIntegrityViolationException;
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
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TASK-JUD-DEP-03 (H-CON-05): Integración real con PostgreSQL 16 (Flyway V1–V13)
 * validando restricciones SQL (chk_solicitud_objetivo, uq_solicitud_deposito_abierta),
 * concurrencia, validaciones por TipoCambio y preservación de REVOCACION_ASOCIACION y triggers V1–V8.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Integración PostgreSQL 16: Validaciones V9 y unicidad abierta de depósitos (TASK-JUD-DEP-03)")
class SolicitudCambioDepositoValidacionPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_dep03_test")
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
    @Autowired private DepositoVersionRepository versionRepository;
    @Autowired private SolicitudCambioRepository solicitudRepository;

    @MockBean
    private JwtTokenValidator tokenValidator;

    private static final String TOKEN_JUDICIAL = "token.dep03.judicial";
    private static final String TOKEN_VALIDADOR = "token.dep03.validador";
    private static final String TOKEN_ADMIN = "token.dep03.admin";

    private static final UUID REGISTRADOR_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID VALIDADOR_ID = UUID.fromString("66666666-6666-4666-8666-666666666666");
    private static final UUID ADMIN_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private static Long expedienteId;
    private static Long beneficiarioActivoId;
    private static Long beneficiarioInactivoId;
    private static Long asociacionActivaId;
    private static Long depAId;
    private static Long depBId;
    private static Long depCConcurrentSqlId;
    private static Long depDConcurrentHttpId;
    private static Long depTerminalId;
    private static Long solicitudDepAId;

    private void stubTokens() {
        stubJwt(TOKEN_JUDICIAL, REGISTRADOR_ID, "personal.judicial", List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR", "ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_SOLICITAR"));
        stubJwt(TOKEN_VALIDADOR, VALIDADOR_ID, "personal.validador", List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "EXPEDIENTE_CONSULTAR", "ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_VALIDAR"));
        stubJwt(TOKEN_ADMIN, ADMIN_ID, "admin.sistema", List.of("ADMINISTRADOR"),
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
    @DisplayName("01. Flyway V1–V13, índice uq_solicitud_deposito_abierta y preservación de restricciones V1–V8")
    void verificarMigracionV9YRestriccionesExistentes() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = TRUE AND version IN ('1','2','3','4','5','6','7','8','9','10','11','12','13')",
                Integer.class);
        assertThat(applied).isEqualTo(13);

        String idxDeposito = jdbcTemplate.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' AND tablename = 'solicitud_cambio' AND indexname = 'uq_solicitud_deposito_abierta'",
                String.class);
        assertThat(idxDeposito)
                .isNotNull()
                .contains("CREATE UNIQUE INDEX uq_solicitud_deposito_abierta")
                .contains("MODIFICACION_DEPOSITO")
                .contains("ANULACION_DEPOSITO")
                .contains("PENDIENTE")
                .contains("OBSERVADA");

        Integer revIdxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = 'public' AND indexname IN ('uq_solicitud_revocacion_abierta','idx_solicitud_pendiente_fecha_id')",
                Integer.class);
        assertThat(revIdxCount).isEqualTo(2);

        Integer triggersCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_trigger t JOIN pg_class c ON t.tgrelid = c.oid WHERE t.tgname IN ('trg_deposito_version_inmutabilidad','trg_solicitud_cambio_no_delete')",
                Integer.class);
        assertThat(triggersCount).isEqualTo(2);
    }

    @Test
    @Order(2)
    @DisplayName("02. Carga dataset sintético y verifica chk_solicitud_objetivo ante combinaciones contradictorias")
    void cargarDatosYVerificarCheckObjetivo() {
        Instant ahora = Instant.parse("2026-11-26T09:00:00Z");

        Expediente exp = expedienteRepository.save(Expediente.builder()
                .numeroExpediente("00777-2026-0-AYAC-JR-FA-01")
                .anio(2026)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("FA")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia("ALIMENTOS")
                .build());
        expedienteId = exp.getIdExpediente();

        Beneficiario benActivo = beneficiarioRepository.save(Beneficiario.builder()
                .dni("TESTDNI1").nombres("Rosa").apellidos("Huamán").build());
        beneficiarioActivoId = benActivo.getIdBeneficiario();

        Beneficiario benInactivo = beneficiarioRepository.save(Beneficiario.builder()
                .dni("TESTDNI2").nombres("Luis").apellidos("Gómez").build());
        beneficiarioInactivoId = benInactivo.getIdBeneficiario();

        BeneficiarioExpediente relActiva = asociacionRepository.save(BeneficiarioExpediente.builder()
                .beneficiario(benActivo)
                .expediente(exp)
                .relacionExpediente("DEMANDANTE")
                .fechaAsociacion(ahora.minusSeconds(3600))
                .fechaInicio(ahora.minusSeconds(3600))
                .estadoAsociacion(EstadoAsociacion.ACTIVO)
                .autorizado(true)
                .idUsuarioRegistra(REGISTRADOR_ID)
                .build());
        asociacionActivaId = relActiva.getIdRelacion();

        asociacionRepository.save(BeneficiarioExpediente.builder()
                .beneficiario(benInactivo)
                .expediente(exp)
                .relacionExpediente("DEMANDANTE")
                .fechaAsociacion(ahora.minusSeconds(7200))
                .fechaInicio(ahora.minusSeconds(7200))
                .fechaFin(ahora.minusSeconds(1800))
                .estadoAsociacion(EstadoAsociacion.INACTIVO)
                .autorizado(false)
                .idUsuarioRegistra(REGISTRADOR_ID)
                .build());

        depAId = crearDepositoConVersion(exp, benActivo, "DEP-2026-DEP03-A", EstadoDeposito.PENDIENTE_PROVEIDO, ahora);
        depBId = crearDepositoConVersion(exp, benActivo, "DEP-2026-DEP03-B", EstadoDeposito.PENDIENTE_PROVEIDO, ahora);
        depCConcurrentSqlId = crearDepositoConVersion(exp, benActivo, "DEP-2026-DEP03-C", EstadoDeposito.PENDIENTE_PROVEIDO, ahora);
        depDConcurrentHttpId = crearDepositoConVersion(exp, benActivo, "DEP-2026-DEP03-D", EstadoDeposito.PENDIENTE_PROVEIDO, ahora);
        depTerminalId = crearDepositoConVersion(exp, benActivo, "DEP-2026-DEP03-TERM", EstadoDeposito.COBRADO_TOTAL, ahora);

        // SQL directo contradictorio: ALTA_DEPOSITO PENDIENTE con id_deposito no nulo -> chk_solicitud_objetivo
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO solicitud_cambio (id_deposito, id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos, estado_solicitud) " +
                "VALUES (?, ?, ?, 'ALTA_DEPOSITO', '{\"x\":1}'::jsonb, 'PENDIENTE')",
                depAId, expedienteId, REGISTRADOR_ID))
                .isInstanceOf(DataIntegrityViolationException.class);

        // SQL directo contradictorio: MODIFICACION_DEPOSITO sin id_deposito -> chk_solicitud_objetivo
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO solicitud_cambio (id_deposito, id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos, estado_solicitud) " +
                "VALUES (NULL, ?, ?, 'MODIFICACION_DEPOSITO', '{\"x\":1}'::jsonb, 'PENDIENTE')",
                expedienteId, REGISTRADOR_ID))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Order(3)
    @DisplayName("03. Validación ALTA_DEPOSITO, MODIFICACION_DEPOSITO, ANULACION_DEPOSITO, conflicto 409 y RBAC")
    void validarTiposYUnicidadAbiertaViaHttp() throws Exception {
        stubTokens();

        // 1. ALTA_DEPOSITO válida
        String altaJson = """
            {
              "idExpediente": %d,
              "idBeneficiario": %d,
              "numeroDeposito": "DEP-2026-ALTA-001",
              "depositante": "Consignante Test",
              "monto": 2250.75,
              "fechaEmision": "2026-11-26T09:00:00Z",
              "organoJurisdiccional": "1er Juzgado de Familia",
              "secretario": "Dr. Mendoza",
              "demandante": "Rosa Huamán",
              "demandado": "Consignante Test",
              "motivoDeposito": "Alimentos"
            }
            """.formatted(expedienteId, beneficiarioActivoId);

        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                null, expedienteId, TipoCambio.ALTA_DEPOSITO, null, altaJson, null))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tipoCambio").value("ALTA_DEPOSITO"))
                .andExpect(jsonPath("$.estadoSolicitud").value("PENDIENTE"))
                .andExpect(jsonPath("$.idDeposito").doesNotExist())
                .andExpect(jsonPath("$.idExpediente").value(expedienteId));

        // 2. ALTA_DEPOSITO con beneficiario inactivo -> 422
        String altaBenefInactivo = altaJson
                .replace("\"idBeneficiario\": " + beneficiarioActivoId, "\"idBeneficiario\": " + beneficiarioInactivoId)
                .replace("DEP-2026-ALTA-001", "DEP-2026-ALTA-002");
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                null, expedienteId, TipoCambio.ALTA_DEPOSITO, null, altaBenefInactivo, null))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 3. ALTA_DEPOSITO con número ya existente en deposito_judicial -> 409
        String altaNumDuplicado = altaJson.replace("DEP-2026-ALTA-001", "DEP-2026-DEP03-A");
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                null, expedienteId, TipoCambio.ALTA_DEPOSITO, null, altaNumDuplicado, null))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 4. MODIFICACION_DEPOSITO con monto/moneda/depositante incluso idénticos al actual -> 422 RFC 7807
        String modConFinancierosJson = """
            {
              "organoJurisdiccional": "1er Juzgado de Familia",
              "secretario": "Dr. Mendoza",
              "demandante": "Rosa Huamán",
              "demandado": "Consignante Base",
              "depositante": "Consignante Base",
              "monto": 1500.00,
              "moneda": "PEN",
              "motivoCambio": "Intento con datos bancarios"
            }
            """;
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depAId, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(modConFinancierosJson, depAId), null))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 4b. MODIFICACION_DEPOSITO válida en depA (solo datos administrativos y tri-estado) -> 201 + snapshot servidor en DB
        String modJson = """
            {
              "organoJurisdiccional": "2do Juzgado de Familia",
              "secretario": "Dr. Mendoza Actualizado",
              "demandante": "Rosa Huamán",
              "demandado": "Consignante Base",
              "motivoDeposito": null,
              "motivoCambio": "Corrección administrativa de juzgado"
            }
            """;

        MvcResult modRes = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depAId, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(modJson, depAId), null))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.estadoSolicitud").value("PENDIENTE"))
                .andReturn();
        solicitudDepAId = objectMapper.readTree(modRes.getResponse().getContentAsString()).get("idSolicitudCambio").asLong();

        SolicitudCambio solEnDb = solicitudRepository.findById(solicitudDepAId).orElseThrow();
        JsonNode anteriorNode = objectMapper.readTree(solEnDb.getDatosAnteriores());
        assertThat(anteriorNode.get("estadoDeposito").asText()).isEqualTo("PENDIENTE_PROVEIDO");
        assertThat(anteriorNode.get("idVersionVigente").asLong()).isPositive();
        assertThat(anteriorNode.has("proveidoArchivoUuid")).isTrue();
        assertThat(anteriorNode.has("proveidoHashSha256")).isTrue();
        // Verificar persistencia tri-estado en JSONB PostgreSQL 16 (null explícito vs clave omitida)
        JsonNode propNode = objectMapper.readTree(solEnDb.getDatosPropuestos());
        assertThat(propNode.has("motivoDeposito")).isTrue();
        assertThat(propNode.get("motivoDeposito").isNull()).isTrue();
        assertThat(propNode.has("proveidoArchivoUuid")).isFalse();
        assertThat(propNode.has("proveidoHashSha256")).isFalse();

        // 5. TASK-77J: el registro de ANULACION_DEPOSITO está suspendido -> 422 RFC 7807, aunque haya otra solicitud
        //    abierta sobre depA (la suspensión se aplica antes que la unicidad y no crea ninguna solicitud)
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depAId, null, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Competencia simultánea\"}", null))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(
                        "registro de solicitudes de anulación de depósito está temporalmente suspendido")));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE id_deposito = ? AND tipo_cambio = 'ANULACION_DEPOSITO'",
                Integer.class, depAId)).isZero();

        // 6. Observar solicitud de depA -> sigue abierta en OBSERVADA -> bloquea nueva modificación en depA (409)
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + solicitudDepAId + "/observar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Adjuntar sustento\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("OBSERVADA"));

        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depAId, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(modJson, depAId), null))))
                .andExpect(status().isConflict());

        // 7. Coexistencia en depósito diferente (depB) -> 201 Created. Se usa MODIFICACION_DEPOSITO porque el registro de
        //    ANULACION_DEPOSITO está suspendido (TASK-77J), lo que se comprueba también en depB (422, sin crear nada).
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depBId, null, TipoCambio.ANULACION_DEPOSITO, null, "{\"motivo\":\"Depósito distinto\"}", null))))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depBId, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(modJson, depBId), null))))
                .andExpect(status().isCreated());

        // 8. Cerrar (rechazar) solicitud en depA -> permite nueva solicitud (MODIFICACION_DEPOSITO) sobre depA
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + solicitudDepAId + "/rechazar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Rechazada para nueva presentación\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("RECHAZADA"));

        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depAId, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(modJson, depAId), null))))
                .andExpect(status().isCreated());

        // 9. Depósito terminal COBRADO_TOTAL -> 422
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depTerminalId, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(modJson, depTerminalId), null))))
                .andExpect(status().isUnprocessableEntity());

        // 10. RBAC intacto (ADMIN 403, VALIDADOR 403 al registrar, 401 sin token)
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depBId, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(modJson, depBId), null))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                depBId, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(modJson, depBId), null))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @Order(4)
    @DisplayName("04. Concurrencia PostgreSQL 16 (SQL directo + HTTP) y compatibilidad REVOCACION_ASOCIACION")
    void concurrenciaUnicidadYCompatibilidadRevocacion() throws Exception {
        stubTokens();

        // A) Concurrencia directa sobre PostgreSQL uq_solicitud_deposito_abierta (2 inserts simultáneos)
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            AtomicInteger exitos = new AtomicInteger();
            AtomicInteger conflictosDb = new AtomicInteger();

            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                final TipoCambio tipo = (i == 0) ? TipoCambio.MODIFICACION_DEPOSITO : TipoCambio.ANULACION_DEPOSITO;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        jdbcTemplate.update(
                                "INSERT INTO solicitud_cambio (id_deposito, id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos, estado_solicitud) " +
                                "VALUES (?, ?, ?, ?, '{\"motivo\":\"race\"}'::jsonb, 'PENDIENTE')",
                                depCConcurrentSqlId, expedienteId, REGISTRADOR_ID, tipo.name());
                        exitos.incrementAndGet();
                    } catch (DataIntegrityViolationException ex) {
                        conflictosDb.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            go.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
            assertThat(exitos.get()).isEqualTo(1);
            assertThat(conflictosDb.get()).isEqualTo(1);

            // B) Concurrencia HTTP real sobre depD: dos MODIFICACION_DEPOSITO compiten por la única solicitud abierta
            //    permitida (uq_solicitud_deposito_abierta). Exactamente una se registra (201) y la otra recibe 409,
            //    sea por la comprobación previa o por el índice único, según el orden de llegada.
            String modBody = objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                    depDConcurrentHttpId, null, TipoCambio.MODIFICACION_DEPOSITO, null,
                    conNumeroVerificado("{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"Carrera HTTP A\"}",
                            depDConcurrentHttpId),
                    null));
            String modBody2 = objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                    depDConcurrentHttpId, null, TipoCambio.MODIFICACION_DEPOSITO, null,
                    conNumeroVerificado("{\"organoJurisdiccional\":\"J\",\"secretario\":\"S\",\"demandante\":\"D\",\"demandado\":\"Dd\",\"motivoCambio\":\"Carrera HTTP B\"}",
                            depDConcurrentHttpId),
                    null));

            CountDownLatch httpReady = new CountDownLatch(2);
            CountDownLatch httpGo = new CountDownLatch(1);
            List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());

            Future<?> f1 = pool.submit(() -> {
                httpReady.countDown();
                httpGo.await();
                int st = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                                .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(modBody))
                        .andReturn().getResponse().getStatus();
                statuses.add(st);
                return null;
            });
            Future<?> f2 = pool.submit(() -> {
                httpReady.countDown();
                httpGo.await();
                int st = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                                .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(modBody2))
                        .andReturn().getResponse().getStatus();
                statuses.add(st);
                return null;
            });
            httpReady.await(5, TimeUnit.SECONDS);
            httpGo.countDown();
            f1.get(15, TimeUnit.SECONDS);
            f2.get(15, TimeUnit.SECONDS);
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM solicitud_cambio WHERE id_deposito = ? AND tipo_cambio = 'MODIFICACION_DEPOSITO'"
                            + " AND estado_solicitud IN ('PENDIENTE', 'OBSERVADA')",
                    Integer.class, depDConcurrentHttpId)).isEqualTo(1);

            // B2) Prueba independiente de la carrera: la ANULACION_DEPOSITO, suspendida (TASK-77J), se rechaza con 422
            //     RFC 7807 antes de cualquier comprobación de unicidad y no crea ninguna solicitud.
            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                    depDConcurrentHttpId, null, TipoCambio.ANULACION_DEPOSITO, null,
                                    "{\"motivo\":\"Anulación suspendida\"}", null))))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(422))
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(
                            "registro de solicitudes de anulación de depósito está temporalmente suspendido")));
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM solicitud_cambio WHERE id_deposito = ? AND tipo_cambio = 'ANULACION_DEPOSITO'",
                    Integer.class, depDConcurrentHttpId)).isZero();
        } finally {
            pool.shutdownNow();
        }

        // C) REVOCACION_ASOCIACION conserva comportamiento completo
        MvcResult revRes = mockMvc.perform(post("/api/v1/asociaciones/" + asociacionActivaId + "/solicitudes-revocacion")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SolicitarRevocacionAsociacionRequest("Revocación compatible"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tipoCambio").value("REVOCACION_ASOCIACION"))
                .andReturn();

        long idSolRev = objectMapper.readTree(revRes.getResponse().getContentAsString()).get("idSolicitudCambio").asLong();
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolRev + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"));
    }

    private Long crearDepositoConVersion(Expediente exp, Beneficiario ben, String numero, EstadoDeposito estado, Instant fecha) {
        DepositoJudicial dep = depositoRepository.save(DepositoJudicial.builder()
                .expediente(exp)
                .beneficiario(ben)
                .numeroDeposito(numero)
                .depositante("Consignante Base")
                .moneda("PEN")
                .monto(new BigDecimal("1500.00"))
                .estadoDeposito(estado)
                .fechaEmision(fecha)
                .build());
        versionRepository.save(DepositoVersion.builder()
                .deposito(dep)
                .numeroDeposito(numero)
                .depositante("Consignante Base")
                .moneda("PEN")
                .monto(new BigDecimal("1500.00"))
                .organoJurisdiccional("1er Juzgado de Familia")
                .secretario("Dr. Mendoza")
                .demandante("Rosa Huamán")
                .demandado("Consignante Base")
                .esVigente(true)
                .creadoEn(fecha)
                .build());
        return dep.getIdDeposito();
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

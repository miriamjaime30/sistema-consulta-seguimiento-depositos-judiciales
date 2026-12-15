package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.mockito.Mockito;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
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
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.security.JwtTokenValidator;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventRouting;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;

import java.time.Instant;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TASK-JUD-DEP-04-IMPLEMENT-01: Suite de integración real PostgreSQL 16 (Flyway V1–V13)
 * verificando aprobación transaccional de ALTA_DEPOSITO, materialización de depósito/versión/historial,
 * concurrencia con mismo número y números distintos, doble aprobación simultánea, idempotencia,
 * rollback completo ante fallos de historial/Outbox, contratos Outbox v1.0 y seguridad RBAC/RFC 7807.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@Import(SolicitudCambioAltaDepositoAprobacionPostgresIntegrationTest.PreLockHookConfig.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Integración PostgreSQL 16: Aprobación Transaccional de ALTA_DEPOSITO (TASK-JUD-DEP-04)")
class SolicitudCambioAltaDepositoAprobacionPostgresIntegrationTest {

    private static final AtomicReference<java.util.function.Consumer<Long>> PRE_LOCK_HOOK = new AtomicReference<>();

    @TestConfiguration
    static class PreLockHookConfig {
        @Bean
        BeanPostProcessor asociacionPreLockHookPostProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof BeneficiarioExpedienteRepository target) {
                        return java.lang.reflect.Proxy.newProxyInstance(
                                BeneficiarioExpedienteRepository.class.getClassLoader(),
                                new Class<?>[]{BeneficiarioExpedienteRepository.class},
                                (proxy, method, args) -> {
                                    if ("findByIdWithLock".equals(method.getName())
                                            && args != null && args.length == 1
                                            && args[0] instanceof Long idRelacion) {
                                        var hook = PRE_LOCK_HOOK.get();
                                        if (hook != null) {
                                            hook.accept(idRelacion);
                                        }
                                    }
                                    try {
                                        return method.invoke(target, args);
                                    } catch (java.lang.reflect.InvocationTargetException ex) {
                                        throw ex.getTargetException();
                                    }
                                });
                    }
                    return bean;
                }
            };
        }
    }

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_dep04_test")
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
        // TASK-UX-03E (aislamiento): el perfil "postgres" apunta RabbitMQ a 127.0.0.1:5672, donde puede haber un broker
        // persistente del proyecto, y los @RabbitListener arrancan siempre. Se redirige a un puerto sin servicio.
        registry.add("spring.rabbitmq.host", () -> "127.0.0.1");
        registry.add("spring.rabbitmq.port", () -> "1");
        registry.add("security.jwt.jwks-uri", () -> "http://127.0.0.1:1/.well-known/jwks.json");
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
    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private SolicitudCambioService solicitudService;

    @SpyBean
    private HistorialDepositoRepository historialRepository;

    @SpyBean
    private OutboxService outboxService;

    @MockBean
    private JwtTokenValidator tokenValidator;

    private static final UUID REGISTRADOR_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID VALIDADOR_1_ID = UUID.fromString("66666666-6666-4666-8666-666666666666");
    private static final UUID VALIDADOR_2_ID = UUID.fromString("77777777-7777-4777-8777-777777777777");
    private static final UUID ADMIN_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private static final String TOKEN_JUDICIAL = "token.dep04.judicial";
    private static final String TOKEN_VALIDADOR_1 = "token.dep04.validador1";
    private static final String TOKEN_VALIDADOR_2 = "token.dep04.validador2";
    private static final String TOKEN_ADMIN = "token.dep04.admin";
    private static final String TOKEN_AUTOAPROB = "token.dep04.autoaprob";
    private static final String TOKEN_SOLO_REV = "token.dep04.solorev";

    private static Long expedienteId;
    private static Long beneficiarioId;

    private void stubTokens() {
        stubJwt(TOKEN_JUDICIAL, REGISTRADOR_ID, "personal.judicial", List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR", "ASOCIACION_CONSULTAR"));
        stubJwt(TOKEN_VALIDADOR_1, VALIDADOR_1_ID, "personal.validador1", List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "EXPEDIENTE_CONSULTAR", "ASOCIACION_CONSULTAR"));
        stubJwt(TOKEN_VALIDADOR_2, VALIDADOR_2_ID, "personal.validador2", List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR", "EXPEDIENTE_CONSULTAR", "ASOCIACION_CONSULTAR"));
        stubJwt(TOKEN_ADMIN, ADMIN_ID, "admin.sistema", List.of("ADMINISTRADOR"),
                List.of("USUARIO_CREAR"));
        stubJwt(TOKEN_AUTOAPROB, REGISTRADOR_ID, "pj.dual", List.of("PERSONAL_JUDICIAL"),
                List.of("DEPOSITO_REGISTRAR", "DEPOSITO_VALIDAR"));
        stubJwt(TOKEN_SOLO_REV, VALIDADOR_1_ID, "pv.solorev", List.of("PERSONAL_VALIDADOR"),
                List.of("ASOCIACION_REVOCAR_VALIDAR"));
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
    @DisplayName("01. Migraciones limpias V1–V13, ddl-auto=validate y preparación de expediente/asociación")
    void migracionesLimpiasYPreparacionBase() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = TRUE AND version IN ('1','2','3','4','5','6','7','8','9','10','11','12','13')",
                Integer.class);
        assertThat(applied).isEqualTo(13);

        Expediente exp = expedienteRepository.save(Expediente.builder()
                .numeroExpediente("00940-2026-0-AYAC-JR-FA-01")
                .anio(2026)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("FA")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia("ALIMENTOS")
                .build());
        expedienteId = exp.getIdExpediente();

        Beneficiario ben = beneficiarioRepository.save(Beneficiario.builder()
                .dni("TESTDNI1")
                .nombres("Elena")
                .apellidos("Quispe")
                .build());
        beneficiarioId = ben.getIdBeneficiario();

        Instant ahora = Instant.parse("2026-11-26T08:00:00Z");
        asociacionRepository.save(BeneficiarioExpediente.builder()
                .beneficiario(ben)
                .expediente(exp)
                .relacionExpediente("DEMANDANTE")
                .fechaAsociacion(ahora)
                .fechaInicio(ahora)
                .estadoAsociacion(EstadoAsociacion.ACTIVO)
                .autorizado(true)
                .idUsuarioRegistra(REGISTRADOR_ID)
                .build());

        // V10 rechaza ALTA_DEPOSITO APROBADA sin id_deposito en PostgreSQL
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO solicitud_cambio (id_deposito, id_expediente, id_usuario_registra, id_usuario_valida, tipo_cambio, datos_propuestos, estado_solicitud) " +
                "VALUES (NULL, ?, ?, ?, 'ALTA_DEPOSITO', '{\"numeroDeposito\":\"DEP-DIRECT-NULL\"}'::jsonb, 'APROBADA')",
                expedienteId, REGISTRADOR_ID, VALIDADOR_1_ID))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Order(2)
    @DisplayName("02. Registro + Aprobación HTTP de ALTA_DEPOSITO materializa todo atómicamente, cumple V10, consulta inmediata y Outbox v1.0")
    void flujoHttpCompletoAltaDepositoMaterializaYConsultableInmediato() throws Exception {
        stubTokens();

        UUID proveidoUuid = UUID.fromString("99999999-9999-4999-8999-999999999999");
        String proveidoHash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        String altaJson = """
            {
              "idExpediente": %d,
              "idBeneficiario": %d,
              "numeroDeposito": "DEP-2026-DEP04-E2E",
              "depositante": "Consignante Andino S.A.",
              "monto": 2850.50,
              "fechaEmision": "2026-11-26T09:15:00Z",
              "organoJurisdiccional": "1er Juzgado de Familia de Huamanga",
              "secretario": "Dr. Huarcaya",
              "demandante": "Elena Quispe",
              "demandado": "Consignante Andino S.A.",
              "motivoDeposito": "Pensión alimenticia noviembre",
              "proveidoArchivoUuid": "%s",
              "proveidoHashSha256": "%s"
            }
            """.formatted(expedienteId, beneficiarioId, proveidoUuid, proveidoHash);

        MvcResult regRes = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                null, expedienteId, TipoCambio.ALTA_DEPOSITO, null, altaJson, null))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.estadoSolicitud").value("PENDIENTE"))
                .andExpect(jsonPath("$.idDeposito").doesNotExist())
                .andReturn();

        long idSolicitud = objectMapper.readTree(regRes.getResponse().getContentAsString())
                .get("idSolicitudCambio").asLong();

        // RBAC + cuatro ojos antes de aprobar
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud + "/aprobar"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_ADMIN))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_SOLO_REV))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_AUTOAPROB))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Aprobación válida
        MvcResult aprRes = mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"))
                .andExpect(jsonPath("$.idUsuarioValida").value(VALIDADOR_1_ID.toString()))
                .andExpect(jsonPath("$.idDeposito").isNumber())
                .andReturn();

        long idDeposito = objectMapper.readTree(aprRes.getResponse().getContentAsString())
                .get("idDeposito").asLong();

        // Reintento idempotente del validador ganador -> 200 OK con el mismo idDeposito y sin duplicar registros
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"))
                .andExpect(jsonPath("$.idDeposito").value(idDeposito));

        // Otro validador distinto sobre la ya aprobada -> 422
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_2))
                .andExpect(status().isUnprocessableEntity());

        // Verificación directa en PostgreSQL 16
        SolicitudCambio solDb = solicitudRepository.findById(idSolicitud).orElseThrow();
        assertThat(solDb.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(solDb.getDeposito()).isNotNull();
        assertThat(solDb.getDeposito().getIdDeposito()).isEqualTo(idDeposito);

        DepositoJudicial depDb = depositoRepository.findById(idDeposito).orElseThrow();
        assertThat(depDb.getEstadoDeposito()).isEqualTo(EstadoDeposito.PENDIENTE_PROVEIDO);
        assertThat(depDb.getNumeroDeposito()).isEqualTo("DEP-2026-DEP04-E2E");
        assertThat(depDb.getMonto()).isEqualByComparingTo("2850.50");
        assertThat(depDb.getMoneda()).isEqualTo("PEN");
        assertThat(depDb.getDepositante()).isEqualTo("Consignante Andino S.A.");
        assertThat(depDb.getFechaEmision()).isEqualTo(Instant.parse("2026-11-26T09:15:00Z"));

        List<DepositoVersion> versiones = versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(idDeposito);
        assertThat(versiones).hasSize(1);
        DepositoVersion ver = versiones.get(0);
        assertThat(ver.isEsVigente()).isTrue();
        assertThat(ver.getProveidoArchivoUuid()).isEqualTo(proveidoUuid);
        assertThat(ver.getProveidoHashSha256()).isEqualTo(proveidoHash);
        assertThat(ver.getMotivoDeposito()).isEqualTo("Pensión alimenticia noviembre");

        List<HistorialDeposito> historiales = historialRepository.findByDeposito_IdDepositoOrderByFechaCambioAsc(idDeposito);
        assertThat(historiales).hasSize(1);
        HistorialDeposito hist = historiales.get(0);
        assertThat(hist.getEstadoAnterior()).isNull();
        assertThat(hist.getEstadoNuevo()).isEqualTo("PENDIENTE_PROVEIDO");
        assertThat(hist.getIdSolicitudCambio()).isEqualTo(idSolicitud);
        assertThat(hist.getIdUsuario()).isEqualTo(VALIDADOR_1_ID);

        // Auditorías (2 exactamente)
        Integer audDep = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'deposito_judicial' AND id_entidad = ? AND accion = 'DEPOSITO_REGISTRADO'",
                Integer.class, String.valueOf(idDeposito));
        Integer audSol = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'solicitud_cambio' AND id_entidad = ? AND accion = 'SOLICITUD_APROBADA'",
                Integer.class, String.valueOf(idSolicitud));
        assertThat(audDep).isEqualTo(1);
        assertThat(audSol).isEqualTo(1);

        // Outbox v1.0 y compatibilidad con JudicialEventEnvelope + JudicialEventRouting
        List<OutboxEvent> outboxDepList = outboxEventRepository.findAll().stream()
                .filter(e -> "deposito_judicial".equals(e.getAgregadoTipo()) && String.valueOf(idDeposito).equals(e.getAgregadoId()))
                .toList();
        List<OutboxEvent> outboxSolList = outboxEventRepository.findAll().stream()
                .filter(e -> "solicitud_cambio".equals(e.getAgregadoTipo()) && String.valueOf(idSolicitud).equals(e.getAgregadoId()))
                .toList();
        assertThat(outboxDepList).hasSize(1);
        assertThat(outboxSolList).hasSize(1);

        OutboxEvent depEvt = outboxDepList.get(0);
        assertThat(depEvt.getEventVersion()).isEqualTo("1.0");
        assertThat(depEvt.getTipoEvento()).isEqualTo("DEPOSITO_REGISTRADO");
        assertThat(JudicialEventRouting.resolveRoutingKey(depEvt.getTipoEvento())).isEqualTo("judicial.deposito.registrado");
        JudicialEventEnvelope depEnv = JudicialEventEnvelope.fromOutboxEvent(depEvt, objectMapper);
        assertThat(depEnv.getEventVersion()).isEqualTo("1.0");
        assertThat(depEnv.getPayload().get("idDeposito").asLong()).isEqualTo(idDeposito);
        assertThat(depEnv.getPayload().get("numero").asText()).isEqualTo("DEP-2026-DEP04-E2E");
        assertThat(depEnv.getPayload().get("estado").asText()).isEqualTo("PENDIENTE_PROVEIDO");
        assertThat(depEnv.getPayload().has("dni")).isFalse();

        OutboxEvent solEvt = outboxSolList.get(0);
        assertThat(solEvt.getEventVersion()).isEqualTo("1.0");
        assertThat(solEvt.getTipoEvento()).isEqualTo("SOLICITUD_APROBADA");
        assertThat(JudicialEventRouting.resolveRoutingKey(solEvt.getTipoEvento())).isEqualTo("judicial.solicitud.aprobada");
        JudicialEventEnvelope solEnv = JudicialEventEnvelope.fromOutboxEvent(solEvt, objectMapper);
        assertThat(solEnv.getEventVersion()).isEqualTo("1.0");
        assertThat(solEnv.getPayload().get("idDeposito").asLong()).isEqualTo(idDeposito);

        // Consulta HTTP inmediata del depósito y su versión vigente
        mockMvc.perform(get("/api/v1/depositos/" + idDeposito)
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idDeposito").value(idDeposito))
                .andExpect(jsonPath("$.estadoDeposito").value("PENDIENTE_PROVEIDO"));

        mockMvc.perform(get("/api/v1/depositos/" + idDeposito + "/version-vigente")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.esVigente").value(true))
                .andExpect(jsonPath("$.proveidoArchivoUuid").value(proveidoUuid.toString()));

        mockMvc.perform(get("/api/v1/depositos/" + idDeposito + "/versiones")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    @Order(3)
    @DisplayName("03. Concurrencia: dos altas PENDIENTES con igual número -> 1 aprueba (200) y 1 falla (409 sin fuga SQL, rollback íntegro)")
    void dosAltasConcurrentesMismoNumeroSoloUnaAprueba() throws Exception {
        stubTokens();

        String numeroCompartido = "DEP-2026-RACE-SAME";
        long sol1Id = registrarAltaHttp(numeroCompartido);
        // TASK-UX-03E: desde TASK-UX-03C el registro rechaza una segunda alta abierta con el mismo número (409), así
        // que la segunda solicitud PENDIENTE solo puede existir como dato heredado anterior a esa regla. Se crea con
        // un fixture SQL (copia de la primera) sin tocar las validaciones de producción; la prueba sigue verificando
        // la carrera entre las dos APROBACIONES.
        registrarAltaHttpEsperandoConflicto(numeroCompartido);
        long sol2Id = insertarAltaPendienteHeredadaFixture(sol1Id);

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());
        List<String> bodies = Collections.synchronizedList(new ArrayList<>());

        Callable<Void> task1 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            MvcResult r = mockMvc.perform(post("/api/v1/solicitudes-cambio/" + sol1Id + "/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                    .andReturn();
            statuses.add(r.getResponse().getStatus());
            bodies.add(r.getResponse().getContentAsString());
            return null;
        };
        Callable<Void> task2 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            MvcResult r = mockMvc.perform(post("/api/v1/solicitudes-cambio/" + sol2Id + "/aprobar")
                            .header("Authorization", "Bearer " + TOKEN_VALIDADOR_2))
                    .andReturn();
            statuses.add(r.getResponse().getStatus());
            bodies.add(r.getResponse().getContentAsString());
            return null;
        };

        List<Future<Void>> futures = pool.invokeAll(List.of(task1, task2));
        for (Future<Void> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);

        String conflictBody = bodies.stream()
                .filter(b -> b.contains("409"))
                .findFirst()
                .orElseThrow();
        assertThat(conflictBody)
                .doesNotContain("deposito_judicial_numero_deposito_key")
                .doesNotContain("ERROR:")
                .doesNotContain("SELECT ");

        // Verificar estado físico en PostgreSQL: exactamente 1 depósito creado
        Integer depCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_judicial WHERE numero_deposito = ?",
                Integer.class, numeroCompartido);
        assertThat(depCount).isEqualTo(1);

        Long ganadorDepId = jdbcTemplate.queryForObject(
                "SELECT id_deposito FROM deposito_judicial WHERE numero_deposito = ?",
                Long.class, numeroCompartido);
        Integer verCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_version WHERE id_deposito = ?",
                Integer.class, ganadorDepId);
        Integer histCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM historial_deposito WHERE id_deposito = ?",
                Integer.class, ganadorDepId);
        assertThat(verCount).isEqualTo(1);
        assertThat(histCount).isEqualTo(1);

        SolicitudCambio s1 = solicitudRepository.findById(sol1Id).orElseThrow();
        SolicitudCambio s2 = solicitudRepository.findById(sol2Id).orElseThrow();
        List<SolicitudCambio> ambas = List.of(s1, s2);
        assertThat(ambas).filteredOn(s -> s.getEstadoSolicitud() == EstadoSolicitud.APROBADA)
                .hasSize(1)
                .allSatisfy(s -> assertThat(s.getDeposito().getIdDeposito()).isEqualTo(ganadorDepId));
        assertThat(ambas).filteredOn(s -> s.getEstadoSolicitud() == EstadoSolicitud.PENDIENTE)
                .hasSize(1)
                .allSatisfy(s -> assertThat(s.getDeposito()).isNull());

        Long perdedoraId = ambas.stream()
                .filter(s -> s.getEstadoSolicitud() == EstadoSolicitud.PENDIENTE)
                .findFirst().orElseThrow().getIdSolicitudCambio();
        Integer outboxPerdedora = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo = 'solicitud_cambio' AND agregado_id = ?",
                Integer.class, String.valueOf(perdedoraId));
        assertThat(outboxPerdedora).isZero();
    }

    @Test
    @Order(4)
    @DisplayName("04. Dos altas concurrentes con números distintos aprueban ambas sin bloqueo mutuo")
    void dosAltasConcurrentesNumerosDistintosAmbasAprueban() throws Exception {
        long sA = registrarAltaHttp("DEP-2026-DIST-A");
        long sB = registrarAltaHttp("DEP-2026-DIST-B");

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<SolicitudCambioResponse> results = Collections.synchronizedList(new ArrayList<>());

        Callable<Void> t1 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            results.add(solicitudService.aprobar(sA, VALIDADOR_1_ID, "10.0.0.1"));
            return null;
        };
        Callable<Void> t2 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            results.add(solicitudService.aprobar(sB, VALIDADOR_2_ID, "10.0.0.2"));
            return null;
        };

        List<Future<Void>> futures = pool.invokeAll(List.of(t1, t2));
        for (Future<Void> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(results).hasSize(2);
        assertThat(results).allSatisfy(r -> {
            assertThat(r.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
            assertThat(r.idDeposito()).isPositive();
        });
    }

    @Test
    @Order(5)
    @DisplayName("05. Dos aprobaciones simultáneas de la misma solicitud: 1 materialización y reintento idempotente")
    void dosAprobacionesConcurrentesMismaSolicitudSoloUnaMaterializa() throws Exception {
        long idSol = registrarAltaHttp("DEP-2026-SAME-SOL");

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<SolicitudCambioResponse> ok = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> fail = Collections.synchronizedList(new ArrayList<>());

        Callable<Void> t1 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                ok.add(solicitudService.aprobar(idSol, VALIDADOR_1_ID, "10.0.0.10"));
            } catch (Throwable t) {
                fail.add(t);
            }
            return null;
        };
        Callable<Void> t2 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                ok.add(solicitudService.aprobar(idSol, VALIDADOR_2_ID, "10.0.0.11"));
            } catch (Throwable t) {
                fail.add(t);
            }
            return null;
        };

        List<Future<Void>> futures = pool.invokeAll(List.of(t1, t2));
        for (Future<Void> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(ok).hasSize(1);
        assertThat(fail).hasSize(1);

        Long depId = ok.get(0).idDeposito();
        UUID ganador = ok.get(0).idUsuarioValida();

        // Reintento idempotente del ganador
        SolicitudCambioResponse retry = solicitudService.aprobar(idSol, ganador, "10.0.0.99");
        assertThat(retry.idDeposito()).isEqualTo(depId);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_judicial WHERE numero_deposito = 'DEP-2026-SAME-SOL'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_version WHERE id_deposito = ?", Integer.class, depId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM historial_deposito WHERE id_solicitud_cambio = ?", Integer.class, idSol))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo = 'deposito_judicial' AND agregado_id = ?",
                Integer.class, String.valueOf(depId)))
                .isEqualTo(1);
    }

    @Test
    @Order(6)
    @DisplayName("06. Rollback transaccional completo en PostgreSQL 16 cuando falla HistorialDeposito u Outbox")
    void rollbackCompletoSiFallaHistorialOOutbox() throws Exception {
        // A) Fallo al guardar HistorialDeposito
        long solHistFail = registrarAltaHttp("DEP-2026-RB-HIST");
        try {
            doThrow(new IllegalStateException("Error simulado al persistir historial_deposito"))
                    .when(historialRepository).save(any(HistorialDeposito.class));

            assertThatThrownBy(() -> solicitudService.aprobar(solHistFail, VALIDADOR_1_ID, "10.0.0.20"))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("Error simulado al persistir historial_deposito");
        } finally {
            Mockito.reset(historialRepository);
        }

        SolicitudCambio solEnBdA = solicitudRepository.findById(solHistFail).orElseThrow();
        assertThat(solEnBdA.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(solEnBdA.getDeposito()).isNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_judicial WHERE numero_deposito = 'DEP-2026-RB-HIST'", Integer.class))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo = 'solicitud_cambio' AND agregado_id = ?",
                Integer.class, String.valueOf(solHistFail)))
                .isZero();

        // B) Fallo en Outbox después de insertar depósito, versión, historial y actualizar solicitud
        long solOutboxFail = registrarAltaHttp("DEP-2026-RB-OUTBOX");
        try {
            doThrow(new IllegalStateException("Error simulado en outbox_event"))
                    .when(outboxService).registrarEvento(eq("SOLICITUD_APROBADA"), any(), any(), any());

            assertThatThrownBy(() -> solicitudService.aprobar(solOutboxFail, VALIDADOR_1_ID, "10.0.0.21"))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            Mockito.reset(outboxService);
        }

        SolicitudCambio solEnBdB = solicitudRepository.findById(solOutboxFail).orElseThrow();
        assertThat(solEnBdB.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(solEnBdB.getDeposito()).isNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_judicial WHERE numero_deposito = 'DEP-2026-RB-OUTBOX'", Integer.class))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_version WHERE numero_deposito = 'DEP-2026-RB-OUTBOX'", Integer.class))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM historial_deposito WHERE id_solicitud_cambio = ?",
                Integer.class, solOutboxFail))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'solicitud_cambio' AND id_entidad = ? AND accion = 'SOLICITUD_APROBADA'",
                Integer.class, String.valueOf(solOutboxFail)))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo = 'solicitud_cambio' AND agregado_id = ?",
                Integer.class, String.valueOf(solOutboxFail)))
                .isZero();
    }

    @Test
    @Order(7)
    @DisplayName("07. Aprobación exitosa de ALTA_DEPOSITO con beneficiario opcional null deja id_beneficiario IS NULL en PostgreSQL 16")
    void aprobarAltaDepositoSinBeneficiario_materializaConIdBeneficiarioNullEnPostgres16() throws Exception {
        stubTokens();

        String altaSinBeneficiarioJson = """
            {
              "idExpediente": %d,
              "numeroDeposito": "DEP-2026-SIN-BEN-PG16",
              "depositante": "Consignante Opcional S.A.",
              "monto": 1750.25,
              "fechaEmision": "2026-11-26T10:30:00Z",
              "organoJurisdiccional": "1er Juzgado de Familia de Huamanga",
              "secretario": "Dr. Mendoza",
              "demandante": "Elena Quispe",
              "demandado": "Consignante Opcional S.A."
            }
            """.formatted(expedienteId);

        MvcResult regRes = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                null, expedienteId, TipoCambio.ALTA_DEPOSITO, null, altaSinBeneficiarioJson, null))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.estadoSolicitud").value("PENDIENTE"))
                .andReturn();

        long idSolicitud = objectMapper.readTree(regRes.getResponse().getContentAsString())
                .get("idSolicitudCambio").asLong();

        MvcResult aprRes = mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"))
                .andExpect(jsonPath("$.idDeposito").isNumber())
                .andReturn();

        long idDeposito = objectMapper.readTree(aprRes.getResponse().getContentAsString())
                .get("idDeposito").asLong();

        Long idBeneficiarioDb = jdbcTemplate.queryForObject(
                "SELECT id_beneficiario FROM deposito_judicial WHERE id_deposito = ?",
                Long.class, idDeposito);
        assertThat(idBeneficiarioDb).isNull();

        DepositoJudicial depositoDb = depositoRepository.findById(idDeposito).orElseThrow();
        assertThat(depositoDb.getEstadoDeposito()).isEqualTo(EstadoDeposito.PENDIENTE_PROVEIDO);
        assertThat(versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(idDeposito)).hasSize(1);
        assertThat(historialRepository.findByDeposito_IdDepositoOrderByFechaCambioAsc(idDeposito)).hasSize(1);

        mockMvc.perform(get("/api/v1/depositos/" + idDeposito)
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idDeposito").value(idDeposito))
                .andExpect(jsonPath("$.idBeneficiario").doesNotExist())
                .andExpect(jsonPath("$.estadoDeposito").value("PENDIENTE_PROVEIDO"));
    }

    @Test
    @Order(8)
    @DisplayName("08. Carrera determinista en PG16: revocación comiteada entre lectura inicial y findByIdWithLock rechaza ALTA_DEPOSITO sin materializar")
    void carreraDeterministaRevocacionEntreLecturaYLock_rechazaAltaSinMaterializarEnPostgres16() throws Exception {
        Expediente expRace = expedienteRepository.save(Expediente.builder()
                .numeroExpediente("00950-2026-0-AYAC-JR-FA-01")
                .anio(2026)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("FA")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia("ALIMENTOS")
                .build());
        Beneficiario benRace = beneficiarioRepository.save(Beneficiario.builder()
                .dni("TESTDNI2")
                .nombres("Carlos")
                .apellidos("Palomino")
                .build());
        Instant inicio = Instant.now().minusSeconds(600);
        BeneficiarioExpediente asocRace = asociacionRepository.save(BeneficiarioExpediente.builder()
                .beneficiario(benRace)
                .expediente(expRace)
                .relacionExpediente("DEMANDANTE")
                .fechaAsociacion(inicio)
                .fechaInicio(inicio)
                .estadoAsociacion(EstadoAsociacion.ACTIVO)
                .autorizado(true)
                .idUsuarioRegistra(REGISTRADOR_ID)
                .build());
        Long idRelacionRace = asocRace.getIdRelacion();

        String altaRaceJson = """
            {
              "idExpediente": %d,
              "idBeneficiario": %d,
              "numeroDeposito": "DEP-2026-RACE-REVOC",
              "depositante": "Consignante Carrera S.A.",
              "monto": 2200.00,
              "fechaEmision": "2026-11-26T11:00:00Z",
              "organoJurisdiccional": "1er Juzgado de Familia",
              "secretario": "Dr. Mendoza",
              "demandante": "Carlos Palomino",
              "demandado": "Consignante Carrera S.A."
            }
            """.formatted(expRace.getIdExpediente(), benRace.getIdBeneficiario());

        long altaSolId = solicitudService.registrar(
                new RegistrarSolicitudCambioRequest(
                        null, expRace.getIdExpediente(), TipoCambio.ALTA_DEPOSITO, null, altaRaceJson, null),
                REGISTRADOR_ID, "10.0.0.50", Set.of("DEPOSITO_REGISTRAR"))
                .idSolicitudCambio();

        long revSolId = solicitudService.solicitarRevocacionAsociacion(
                idRelacionRace,
                new pe.gob.pj.ayacucho.judicial.beneficiary.dto.SolicitarRevocacionAsociacionRequest(
                        "Revocación concurrente determinista de mandato"),
                REGISTRADOR_ID, "10.0.0.51")
                .idSolicitudCambio();

        CountDownLatch altaEnPausaAntesDeLock = new CountDownLatch(1);
        CountDownLatch revocacionComiteada = new CountDownLatch(1);
        AtomicReference<Thread> altaThreadRef = new AtomicReference<>();
        AtomicBoolean soloPrimeraVez = new AtomicBoolean(true);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            PRE_LOCK_HOOK.set(lockedId -> {
                if (idRelacionRace.equals(lockedId)
                        && Thread.currentThread() == altaThreadRef.get()
                        && soloPrimeraVez.compareAndSet(true, false)) {
                    altaEnPausaAntesDeLock.countDown();
                    try {
                        boolean signaled = revocacionComiteada.await(10, TimeUnit.SECONDS);
                        if (!signaled) {
                            throw new IllegalStateException("Timeout esperando commit de revocación concurrente");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Interrupción esperando revocación", e);
                    }
                }
            });

            Future<Throwable> altaOutcome = pool.submit(() -> {
                altaThreadRef.set(Thread.currentThread());
                try {
                    solicitudService.aprobar(altaSolId, VALIDADOR_1_ID, "10.0.0.60", Set.of("DEPOSITO_VALIDAR"));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });

            Future<SolicitudCambioResponse> revOutcome = pool.submit(() -> {
                boolean ready = altaEnPausaAntesDeLock.await(10, TimeUnit.SECONDS);
                if (!ready) {
                    throw new IllegalStateException("Timeout esperando lectura inicial de ALTA_DEPOSITO");
                }
                try {
                    return solicitudService.aprobar(
                            revSolId, VALIDADOR_2_ID, "10.0.0.61", Set.of("ASOCIACION_REVOCAR_VALIDAR"));
                } finally {
                    revocacionComiteada.countDown();
                }
            });

            SolicitudCambioResponse revResp = revOutcome.get(15, TimeUnit.SECONDS);
            assertThat(revResp.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);

            Throwable altaEx = altaOutcome.get(15, TimeUnit.SECONDS);
            assertThat(altaEx)
                    .isNotNull()
                    .isInstanceOf(pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNoActivaException.class);
        } finally {
            PRE_LOCK_HOOK.set(null);
            pool.shutdown();
        }

        // Confirmar en PostgreSQL 16 que no se materializó depósito alguno ni se alteró la solicitud ALTA
        SolicitudCambio altaEnBd = solicitudRepository.findById(altaSolId).orElseThrow();
        assertThat(altaEnBd.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(altaEnBd.getDeposito()).isNull();

        BeneficiarioExpediente asocEnBd = asociacionRepository.findById(idRelacionRace).orElseThrow();
        assertThat(asocEnBd.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.REVOCADO);
        assertThat(asocEnBd.isAutorizado()).isFalse();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_judicial WHERE numero_deposito = 'DEP-2026-RACE-REVOC'",
                Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo = 'solicitud_cambio' AND agregado_id = ?",
                Integer.class, String.valueOf(altaSolId))).isZero();
    }

    /** TASK-UX-03E: copia PENDIENTE de una alta existente (dato heredado anterior a la unicidad en el registro). */
    private long insertarAltaPendienteHeredadaFixture(long solicitudOrigenId) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO solicitud_cambio (id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos, estado_solicitud)
                SELECT id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos, 'PENDIENTE'
                FROM solicitud_cambio
                WHERE id_solicitud_cambio = ? AND tipo_cambio = 'ALTA_DEPOSITO' AND estado_solicitud = 'PENDIENTE'
                RETURNING id_solicitud_cambio
                """, Long.class, solicitudOrigenId);
    }

    /** TASK-UX-03E: el registro HTTP de un número con alta abierta responde 409 y no persiste nada. */
    private void registrarAltaHttpEsperandoConflicto(String numeroDeposito) throws Exception {
        Integer antes = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE datos_propuestos ->> 'numeroDeposito' = ?", Integer.class, numeroDeposito);
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                null, expedienteId, TipoCambio.ALTA_DEPOSITO, null, altaJson(numeroDeposito), null))))
                .andExpect(status().isConflict());
        Integer despues = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE datos_propuestos ->> 'numeroDeposito' = ?", Integer.class, numeroDeposito);
        assertThat(despues).isEqualTo(antes);
    }

    private long registrarAltaHttp(String numeroDeposito) throws Exception {
        stubTokens();
        String altaJson = altaJson(numeroDeposito);

        MvcResult res = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                null, expedienteId, TipoCambio.ALTA_DEPOSITO, null, altaJson, null))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        return json.get("idSolicitudCambio").asLong();
    }

    private String altaJson(String numeroDeposito) {
        return """
            {
              "idExpediente": %d,
              "idBeneficiario": %d,
              "numeroDeposito": "%s",
              "depositante": "Consignante Test",
              "monto": 1500.00,
              "fechaEmision": "2026-11-26T10:00:00Z",
              "organoJurisdiccional": "1er Juzgado de Familia",
              "secretario": "Dr. Mendoza",
              "demandante": "Elena Quispe",
              "demandado": "Consignante Test"
            }
            """.formatted(expedienteId, beneficiarioId, numeroDeposito);
    }
}

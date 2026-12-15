package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import com.rabbitmq.client.Channel;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.consumer.DepositoEventoConsumer;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.dto.NuevaVersionDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.deposit.service.DepositoService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.security.JwtTokenValidator;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventRouting;
import pe.gob.pj.ayacucho.judicial.shared.exception.EstadoInvalidoException;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TASK-JUD-DEP-05-IMPLEMENT: Integración real PostgreSQL 16 (Flyway V1–V13)
 * verificando aprobación transaccional de MODIFICACION_DEPOSITO con inmutabilidad financiera,
 * preservación íntegra de DepositoJudicial (incluidos versionControl y actualizadoEn),
 * semántica tri-estado sobre JSONB, consistencia financiera, comparación estricta de versión base,
 * retiro 410 Gone del endpoint legado, rollback completo, concurrencia determinista y Outbox v1.0.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@Import(SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest.PreLockHookConfig.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Integración PostgreSQL 16: Aprobación Transaccional de MODIFICACION_DEPOSITO (TASK-JUD-DEP-05)")
class SolicitudCambioModificacionDepositoAprobacionPostgresIntegrationTest {

    private static final AtomicReference<Consumer<Long>> DEPOSITO_PRE_LOCK_HOOK = new AtomicReference<>();

    @TestConfiguration
    static class PreLockHookConfig {
        @Bean
        BeanPostProcessor depositoPreLockHookPostProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof DepositoJudicialRepository target) {
                        return Proxy.newProxyInstance(
                                DepositoJudicialRepository.class.getClassLoader(),
                                new Class<?>[]{DepositoJudicialRepository.class},
                                (proxy, method, args) -> {
                                    if ("findByIdWithLock".equals(method.getName())
                                            && args != null && args.length == 1
                                            && args[0] instanceof Long idDep) {
                                        var hook = DEPOSITO_PRE_LOCK_HOOK.get();
                                        if (hook != null) {
                                            hook.accept(idDep);
                                        }
                                    }
                                    try {
                                        return method.invoke(target, args);
                                    } catch (InvocationTargetException ex) {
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
            .withDatabaseName("judicial_dep05_test")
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
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private ExpedienteRepository expedienteRepository;
    @Autowired private BeneficiarioRepository beneficiarioRepository;
    @Autowired private DepositoJudicialRepository depositoRepository;
    @Autowired private DepositoVersionRepository versionRepository;
    @Autowired private SolicitudCambioRepository solicitudRepository;
    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private SolicitudCambioService solicitudService;
    @Autowired private DepositoService depositoService;
    @Autowired private DepositoEventoConsumer depositoEventoConsumer;

    @SpyBean
    private HistorialDepositoRepository historialRepository;

    @SpyBean
    private OutboxService outboxService;

    @SpyBean
    private AuditoriaJudicialService auditoriaService;

    @MockBean
    private JwtTokenValidator tokenValidator;

    private static final UUID REGISTRADOR_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID VALIDADOR_1_ID = UUID.fromString("66666666-6666-4666-8666-666666666666");
    private static final UUID VALIDADOR_2_ID = UUID.fromString("77777777-7777-4777-8777-777777777777");
    private static final UUID ADMIN_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private static final String TOKEN_JUDICIAL = "token.dep05.judicial";
    private static final String TOKEN_VALIDADOR_1 = "token.dep05.validador1";
    private static final String TOKEN_VALIDADOR_2 = "token.dep05.validador2";
    private static final String TOKEN_ADMIN = "token.dep05.admin";
    private static final String TOKEN_AUTOAPROB = "token.dep05.autoaprob";
    private static final String TOKEN_SOLO_REV = "token.dep05.solorev";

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
    @DisplayName("01. Flyway V1–V13 íntegro y preparación de datos base")
    void flywayV10IntegroYPreparacionBase() {
        Integer maxVersion = jdbcTemplate.queryForObject(
                "SELECT MAX(version::int) FROM flyway_schema_history WHERE success = TRUE",
                Integer.class);
        assertThat(maxVersion).isEqualTo(13);

        Expediente exp = expedienteRepository.save(Expediente.builder()
                .numeroExpediente("00955-2026-0-AYAC-JR-FA-01")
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
                .nombres("Lucía")
                .apellidos("Mendoza")
                .build());
        beneficiarioId = ben.getIdBeneficiario();
    }

    @Test
    @Order(2)
    @DisplayName("02. E2E HTTP: rechazo 422 inmutables, aprobación admin con tri-estado, DepositoJudicial intacto y Outbox/consumidor")
    void flujoE2eAprobacionAdminTriEstadoDepositoIntactoYOutbox() throws Exception {
        stubTokens();

        UUID proveidoUuidV1 = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111");
        String hashV1 = "c".repeat(64);
        String hashV2Upper = "D1E2F3A4B5C67890".repeat(4);
        UUID proveidoUuidV2 = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222");

        DepositoJudicial dep = crearDepositoConVersion(
                "DEP-2026-DEP05-E2E",
                "Banco Nación Perú S.A.",
                "PEN",
                new BigDecimal("3200.50"),
                EstadoDeposito.OBSERVADO,
                "Motivo Inicial V1",
                proveidoUuidV1,
                hashV1);
        Long idDeposito = dep.getIdDeposito();

        Timestamp actualizadoAntes = jdbcTemplate.queryForObject(
                "SELECT actualizado_en FROM deposito_judicial WHERE id_deposito = ?",
                Timestamp.class, idDeposito);
        Long versionControlAntes = jdbcTemplate.queryForObject(
                "SELECT version_control FROM deposito_judicial WHERE id_deposito = ?",
                Long.class, idDeposito);

        // 1. Rechazo 422 para campos financieros/inmutables (incluso con valor coincidente al actual)
        for (String extra : List.of(
                "\"monto\": 3200.50",
                "\"moneda\": \"PEN\"",
                "\"depositante\": \"Banco Nación Perú S.A.\"",
                "\"numeroDeposito\": \"DEP-2026-DEP05-E2E\"",
                "\"fechaEmision\": \"2026-11-26T08:00:00Z\"",
                "\"idBeneficiario\": " + beneficiarioId,
                "\"idExpediente\": " + expedienteId,
                "\"estadoDeposito\": \"OBSERVADO\"",
                "\"esVigente\": true",
                "\"idVersion\": 1",
                "\"idDeposito\": " + idDeposito)) {
            String invalidPayload = """
                {
                  "organoJurisdiccional": "2do Juzgado de Familia",
                  "secretario": "Dr. Actualizado",
                  "demandante": "Lucía Mendoza",
                  "demandado": "Demandado X",
                  %s,
                  "motivoCambio": "Intento con campo prohibido"
                }
                """.formatted(extra);
            mockMvc.perform(post("/api/v1/solicitudes-cambio")
                            .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                    idDeposito, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(invalidPayload, idDeposito), null))))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }

        // 1b. TASK-77J: el proveído se registra, conserva o elimina como unidad. Borrar solo el archivo y fijar un hash
        //     nuevo (par incompleto) se rechaza con 422 sin crear la solicitud.
        String payloadProveidoIncompleto = """
            {
              "accion": "MODIFICACION_DEPOSITO",
              "organoJurisdiccional": "2do Juzgado Especializado de Familia",
              "secretario": "Dr. Morales",
              "demandante": "Lucía Mendoza Quispe",
              "demandado": "Demandado Rectificado S.A.",
              "proveidoArchivoUuid": null,
              "proveidoHashSha256": "%s",
              "motivoCambio": "Rectificación administrativa por Resolución N° 05"
            }
            """.formatted(hashV2Upper);
        Integer solicitudesAntesProveidoIncompleto = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE id_deposito = ?", Integer.class, idDeposito);
        mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                idDeposito, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(payloadProveidoIncompleto, idDeposito), null))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(
                        "se registran, conservan o eliminan siempre juntos")));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE id_deposito = ?", Integer.class, idDeposito))
                .as("el par de proveído incompleto no debe crear ninguna solicitud")
                .isEqualTo(solicitudesAntesProveidoIncompleto);

        // 2. Registro válido: motivoDeposito omitido (conserva V1); proveído reemplazado como unidad (UUID y hash nuevos,
        //    hash en mayúsculas para verificar su normalización)
        String payloadValido = """
            {
              "accion": "MODIFICACION_DEPOSITO",
              "organoJurisdiccional": "2do Juzgado Especializado de Familia",
              "secretario": "Dr. Morales",
              "demandante": "Lucía Mendoza Quispe",
              "demandado": "Demandado Rectificado S.A.",
              "proveidoArchivoUuid": "%s",
              "proveidoHashSha256": "%s",
              "motivoCambio": "Rectificación administrativa por Resolución N° 05"
            }
            """.formatted(proveidoUuidV2, hashV2Upper);

        MvcResult regRes = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                idDeposito, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(payloadValido, idDeposito), null))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.estadoSolicitud").value("PENDIENTE"))
                .andReturn();

        long idSolicitud1 = objectMapper.readTree(regRes.getResponse().getContentAsString())
                .get("idSolicitudCambio").asLong();

        // RBAC + cuatro ojos antes de aprobar
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud1 + "/aprobar"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud1 + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud1 + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_ADMIN))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud1 + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_SOLO_REV))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud1 + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_AUTOAPROB))
                .andExpect(status().isUnprocessableEntity());

        // 3. Aprobación válida sobre depósito en OBSERVADO
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud1 + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"))
                .andExpect(jsonPath("$.idUsuarioValida").value(VALIDADOR_1_ID.toString()))
                .andExpect(jsonPath("$.idDeposito").value(idDeposito));

        // Idempotencia y bloqueo a segundo validador
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud1 + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"));
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud1 + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_2))
                .andExpect(status().isUnprocessableEntity());

        // 4. Verificaciones en PostgreSQL 16
        List<DepositoVersion> versiones = versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(idDeposito);
        assertThat(versiones).hasSize(2);
        DepositoVersion v2 = versiones.get(0);
        DepositoVersion v1 = versiones.get(1);

        assertThat(v1.isEsVigente()).isFalse();
        assertThat(v1.getOrganoJurisdiccional()).isEqualTo("1er Juzgado de Familia");
        assertThat(v1.getProveidoArchivoUuid()).isEqualTo(proveidoUuidV1);

        assertThat(v2.isEsVigente()).isTrue();
        assertThat(v2.getNumeroDeposito()).isEqualTo("DEP-2026-DEP05-E2E");
        assertThat(v2.getDepositante()).isEqualTo("Banco Nación Perú S.A.");
        assertThat(v2.getMoneda()).isEqualTo("PEN");
        assertThat(v2.getMonto()).isEqualByComparingTo("3200.50");
        assertThat(v2.getOrganoJurisdiccional()).isEqualTo("2do Juzgado Especializado de Familia");
        assertThat(v2.getSecretario()).isEqualTo("Dr. Morales");
        assertThat(v2.getDemandante()).isEqualTo("Lucía Mendoza Quispe");
        assertThat(v2.getDemandado()).isEqualTo("Demandado Rectificado S.A.");
        assertThat(v2.getMotivoDeposito()).isEqualTo("Motivo Inicial V1"); // omitido -> conservado
        assertThat(v2.getProveidoArchivoUuid()).isEqualTo(proveidoUuidV2); // reemplazado junto con el hash
        assertThat(v2.getProveidoHashSha256()).isEqualTo(hashV2Upper.toLowerCase());

        // DepositoJudicial completamente intacto (incluidos versionControl y actualizadoEn)
        DepositoJudicial depDespues = depositoRepository.findById(idDeposito).orElseThrow();
        assertThat(depDespues.getEstadoDeposito()).isEqualTo(EstadoDeposito.OBSERVADO);
        assertThat(depDespues.getMonto()).isEqualByComparingTo("3200.50");
        assertThat(depDespues.getMoneda()).isEqualTo("PEN");
        assertThat(depDespues.getDepositante()).isEqualTo("Banco Nación Perú S.A.");
        assertThat(depDespues.getVersionControl()).isEqualTo(versionControlAntes);
        Timestamp actualizadoDespues = jdbcTemplate.queryForObject(
                "SELECT actualizado_en FROM deposito_judicial WHERE id_deposito = ?",
                Timestamp.class, idDeposito);
        assertThat(actualizadoDespues).isEqualTo(actualizadoAntes);

        // Historial, Auditoría (sin PII/DNI), Outbox v1.0 y compatibilidad con DepositoEventoConsumer
        List<HistorialDeposito> historiales = historialRepository.findByDeposito_IdDepositoOrderByFechaCambioAsc(idDeposito);
        assertThat(historiales).hasSize(2);
        HistorialDeposito histMod = historiales.get(1);
        assertThat(histMod.getIdSolicitudCambio()).isEqualTo(idSolicitud1);
        assertThat(histMod.getEstadoAnterior()).isEqualTo("OBSERVADO");
        assertThat(histMod.getEstadoNuevo()).isEqualTo("OBSERVADO");

        Integer audVerCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'deposito_judicial' AND id_entidad = ? AND accion = 'DEPOSITO_VERSIONADO'",
                Integer.class, String.valueOf(idDeposito));
        Integer audSolCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'solicitud_cambio' AND id_entidad = ? AND accion = 'SOLICITUD_APROBADA'",
                Integer.class, String.valueOf(idSolicitud1));
        assertThat(audVerCount).isEqualTo(1);
        assertThat(audSolCount).isEqualTo(1);

        List<OutboxEvent> depOutbox = outboxEventRepository.findAll().stream()
                .filter(e -> "deposito_judicial".equals(e.getAgregadoTipo()) && String.valueOf(idDeposito).equals(e.getAgregadoId()))
                .toList();
        List<OutboxEvent> solOutbox = outboxEventRepository.findAll().stream()
                .filter(e -> "solicitud_cambio".equals(e.getAgregadoTipo()) && String.valueOf(idSolicitud1).equals(e.getAgregadoId()))
                .toList();
        assertThat(depOutbox).hasSize(1);
        assertThat(solOutbox).hasSize(1);

        OutboxEvent evtVer = depOutbox.get(0);
        assertThat(evtVer.getTipoEvento()).isEqualTo("DEPOSITO_VERSIONADO");
        assertThat(evtVer.getEventVersion()).isEqualTo("1.0");
        assertThat(JudicialEventRouting.resolveRoutingKey(evtVer.getTipoEvento())).isEqualTo("judicial.deposito.versionado");
        JudicialEventEnvelope envelope = JudicialEventEnvelope.fromOutboxEvent(evtVer, objectMapper);
        assertThat(envelope.getAggregateType()).isEqualTo("deposito_judicial");
        assertThat(envelope.getAggregateId()).isEqualTo(String.valueOf(idDeposito));
        assertThat(envelope.getPayload().get("idVersion").asLong()).isEqualTo(v2.getIdVersion());
        assertThat(envelope.getPayload().get("idVersionAnterior").asLong()).isEqualTo(v1.getIdVersion());
        assertThat(envelope.getPayload().has("dni")).isFalse();

        // Compatibilidad directa con DepositoEventoConsumer en PostgreSQL 16 (deduplicación mensaje_consumido)
        depositoEventoConsumer.resetCounts();
        Channel channel = mock(Channel.class);
        depositoEventoConsumer.onMessage(envelope, channel, 101L);
        verify(channel).basicAck(101L, false);
        assertThat(depositoEventoConsumer.getEfectosProcesadosCount()).isEqualTo(1);

        // Consultas HTTP inmediatas
        mockMvc.perform(get("/api/v1/depositos/" + idDeposito + "/version-vigente")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idVersion").value(v2.getIdVersion()))
                .andExpect(jsonPath("$.organoJurisdiccional").value("2do Juzgado Especializado de Familia"))
                .andExpect(jsonPath("$.motivoDeposito").value("Motivo Inicial V1"));

        mockMvc.perform(get("/api/v1/depositos/" + idDeposito + "/versiones")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].idVersion").value(v2.getIdVersion()))
                .andExpect(jsonPath("$[1].idVersion").value(v1.getIdVersion()));

        // 5. Segunda solicitud limpiando motivoDeposito mediante "" y el proveído como unidad (UUID null, hash en blanco)
        String payloadLimpiarConVacios = """
            {
              "organoJurisdiccional": "3er Juzgado de Familia",
              "secretario": "Dr. Morales",
              "demandante": "Lucía Mendoza Quispe",
              "demandado": "Demandado Rectificado S.A.",
              "motivoDeposito": "",
              "proveidoArchivoUuid": null,
              "proveidoHashSha256": "   ",
              "motivoCambio": "Limpieza documental con cadenas vacías"
            }
            """;
        MvcResult reg2 = mockMvc.perform(post("/api/v1/solicitudes-cambio")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegistrarSolicitudCambioRequest(
                                idDeposito, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(payloadLimpiarConVacios, idDeposito), null))))
                .andExpect(status().isCreated())
                .andReturn();
        long idSolicitud2 = objectMapper.readTree(reg2.getResponse().getContentAsString()).get("idSolicitudCambio").asLong();

        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSolicitud2 + "/aprobar")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isOk());

        DepositoVersion v3 = versionRepository.findVersionVigente(idDeposito).orElseThrow();
        assertThat(v3.getIdVersion()).isGreaterThan(v2.getIdVersion());
        assertThat(v3.getMotivoDeposito()).isNull();
        assertThat(v3.getProveidoArchivoUuid()).isNull();
        assertThat(v3.getProveidoHashSha256()).isNull();
    }

    @Test
    @Order(3)
    @DisplayName("03. Endpoint legado POST /versiones -> 410 Gone, servicio inhabilitado y ausencia de vía financiera alternativa")
    void endpointLegadoRetirado410YServicioInhabilitado() throws Exception {
        stubTokens();

        DepositoJudicial dep = crearDepositoConVersion(
                "DEP-2026-DEP05-LEG",
                "Consignante Legado S.A.",
                "PEN",
                new BigDecimal("1400.00"),
                EstadoDeposito.DISPONIBLE_COBRO,
                "Motivo legado",
                null,
                null);

        String legacyJson = objectMapper.writeValueAsString(new NuevaVersionDepositoRequest(
                "Juzgado", "Sec", "Dem", "Ddo", "Otro Consignante",
                new BigDecimal("9999.00"), "USD", "Motivo", "Bypass"));

        mockMvc.perform(post("/api/v1/depositos/" + dep.getIdDeposito() + "/versiones")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(legacyJson))
                .andExpect(status().isGone())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(410))
                .andExpect(jsonPath("$.type").value("https://pj.ayacucho.gob.pe/errors/endpoint-deprecated"));

        mockMvc.perform(post("/api/v1/depositos/" + dep.getIdDeposito() + "/versiones")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL))
                .andExpect(status().isGone());

        mockMvc.perform(post("/api/v1/depositos/" + dep.getIdDeposito() + "/versiones")
                        .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/depositos/" + dep.getIdDeposito() + "/versiones")
                        .header("Authorization", "Bearer " + TOKEN_ADMIN))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/depositos/" + dep.getIdDeposito() + "/versiones"))
                .andExpect(status().isUnauthorized());

        assertThatThrownBy(() -> depositoService.crearNuevaVersion(
                dep.getIdDeposito(),
                new NuevaVersionDepositoRequest("J", "S", "D", "Dd", "Otro", new BigDecimal("50.00"), "USD", null, "Intento"),
                REGISTRADOR_ID, "127.0.0.1"))
                .isInstanceOf(EstadoInvalidoException.class);

        // TASK-77F: POST /api/v1/depositos está retirado (410) y no sobrescribe el depósito existente
        mockMvc.perform(post("/api/v1/depositos")
                        .header("Authorization", "Bearer " + TOKEN_JUDICIAL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {
                              "idExpediente": %d,
                              "idBeneficiario": %d,
                              "numeroDeposito": "DEP-2026-DEP05-LEG",
                              "depositante": "Otro Consignante",
                              "moneda": "USD",
                              "monto": 9999.00,
                              "fechaEmision": "2026-11-26T09:00:00Z",
                              "organoJurisdiccional": "J",
                              "secretario": "S",
                              "demandante": "D",
                              "demandado": "Dd"
                            }
                            """.formatted(expedienteId, beneficiarioId)))
                .andExpect(status().isGone());

        assertThat(versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(dep.getIdDeposito()))
                .hasSize(1);
    }

    @Test
    @Order(4)
    @DisplayName("04. Discrepancia de versión base (V2 intermedia), inconsistencia financiera y rollback integral en PostgreSQL 16")
    void versionBaseObsoletaInconsistenciaFinancieraYRollbackPostgres() throws Exception {
        // A) Versión base obsoleta: solicitud registrada sobre V1, posteriormente se publica V2 en BD -> aprobar falla 422
        DepositoJudicial depBase = crearDepositoConVersion(
                "DEP-2026-DEP05-BASE",
                "Consignante Base",
                "PEN",
                new BigDecimal("1100.00"),
                EstadoDeposito.PENDIENTE_PROVEIDO,
                null, null, null);
        DepositoVersion v1Base = versionRepository.findVersionVigente(depBase.getIdDeposito()).orElseThrow();

        long idSolObsoleta = registrarModificacionService(depBase.getIdDeposito(), "Juzgado Rectificado A");

        // Simular publicación legítima previa de V2 en BD (respetando trigger V1: TRUE -> FALSE + INSERT V2)
        transactionTemplate.executeWithoutResult(status -> {
            v1Base.desactivarVigencia();
            versionRepository.saveAndFlush(v1Base);
            versionRepository.saveAndFlush(DepositoVersion.builder()
                    .deposito(depBase)
                    .numeroDeposito(depBase.getNumeroDeposito())
                    .depositante(depBase.getDepositante())
                    .moneda(depBase.getMoneda())
                    .monto(depBase.getMonto())
                    .organoJurisdiccional("Juzgado Intermedio V2")
                    .secretario("Dr. Intermedio")
                    .demandante("Lucía Mendoza")
                    .demandado("Consignante Base")
                    .esVigente(true)
                    .build());
        });

        assertThatThrownBy(() -> solicitudService.aprobar(idSolObsoleta, VALIDADOR_1_ID, "10.0.0.5"))
                .isInstanceOf(EstadoInvalidoException.class)
                .hasMessageContaining("versión vigente");

        assertThat(solicitudRepository.findById(idSolObsoleta).orElseThrow().getEstadoSolicitud())
                .isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(versionRepository.findVersionVigente(depBase.getIdDeposito()).orElseThrow().getOrganoJurisdiccional())
                .isEqualTo("Juzgado Intermedio V2");

        // B) Inconsistencia financiera entre deposito_judicial y deposito_version -> aborta 422 sin desactivar V1
        DepositoJudicial depInconsistente = crearDepositoConVersion(
                "DEP-2026-DEP05-INC",
                "Consignante Consistente",
                "PEN",
                new BigDecimal("2100.00"),
                EstadoDeposito.DISPONIBLE_COBRO,
                null, null, null);
        long idSolInconsistente = registrarModificacionService(depInconsistente.getIdDeposito(), "Juzgado Consistencia");
        // Introducir discrepancia directa en BD sobre monto en deposito_judicial
        jdbcTemplate.update("UPDATE deposito_judicial SET monto = 31.75 WHERE id_deposito = ?", depInconsistente.getIdDeposito());

        assertThatThrownBy(() -> solicitudService.aprobar(idSolInconsistente, VALIDADOR_1_ID, "10.0.0.6"))
                .isInstanceOf(EstadoInvalidoException.class)
                .hasMessageContaining("Inconsistencia financiera");
        assertThat(versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(depInconsistente.getIdDeposito()))
                .hasSize(1)
                .allMatch(DepositoVersion::isEsVigente);
        assertThat(solicitudRepository.findById(idSolInconsistente).orElseThrow().getEstadoSolicitud())
                .isEqualTo(EstadoSolicitud.PENDIENTE);

        // C) Rollback integral ante fallo en HistorialDeposito
        DepositoJudicial depRbHist = crearDepositoConVersion(
                "DEP-2026-DEP05-RBH",
                "Consignante RBH",
                "PEN",
                new BigDecimal("1300.00"),
                EstadoDeposito.PENDIENTE_PROVEIDO,
                null, null, null);
        long idSolRbHist = registrarModificacionService(depRbHist.getIdDeposito(), "Juzgado RBH");
        try {
            doThrow(new IllegalStateException("Error simulado historial_deposito"))
                    .when(historialRepository).save(any(HistorialDeposito.class));
            assertThatThrownBy(() -> solicitudService.aprobar(idSolRbHist, VALIDADOR_1_ID, "10.0.0.7"))
                    .isInstanceOf(RuntimeException.class);
        } finally {
            Mockito.reset(historialRepository);
        }
        assertRollbackIntegro(depRbHist.getIdDeposito(), idSolRbHist);

        // D) Rollback integral ante fallo en OutboxService después de guardar v2, historial y resolver solicitud
        DepositoJudicial depRbOutbox = crearDepositoConVersion(
                "DEP-2026-DEP05-RBO",
                "Consignante RBO",
                "PEN",
                new BigDecimal("1600.00"),
                EstadoDeposito.DISPONIBLE_COBRO,
                null, null, null);
        long idSolRbOutbox = registrarModificacionService(depRbOutbox.getIdDeposito(), "Juzgado RBO");
        try {
            doThrow(new IllegalStateException("Error simulado outbox_event"))
                    .when(outboxService).registrarEvento(eq("DEPOSITO_VERSIONADO"), any(), any(), any());
            assertThatThrownBy(() -> solicitudService.aprobar(idSolRbOutbox, VALIDADOR_1_ID, "10.0.0.8"))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            Mockito.reset(outboxService);
        }
        assertRollbackIntegro(depRbOutbox.getIdDeposito(), idSolRbOutbox);
    }

    @Test
    @Order(5)
    @DisplayName("05. Concurrencia determinista: Escenario A (2 validadores distintos -> 200 vs 422), Escenario B (mismo validador -> 200 idempotente) y Escenario C (carrera cambio a terminal)")
    void concurrenciaDeterministaAprobacionModificacionDeposito() throws Exception {
        stubTokens();

        // Escenario A: Dos validadores distintos simultáneos (CyclicBarrier(2))
        DepositoJudicial depA = crearDepositoConVersion(
                "DEP-2026-DEP05-CONC-A",
                "Consignante Conc A",
                "PEN",
                new BigDecimal("1700.00"),
                EstadoDeposito.PENDIENTE_PROVEIDO,
                null, null, null);
        long solA = registrarModificacionService(depA.getIdDeposito(), "Juzgado Conc A");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CyclicBarrier barrierA = new CyclicBarrier(2);
            List<Integer> statusesA = Collections.synchronizedList(new ArrayList<>());
            Callable<Void> taskA1 = () -> {
                barrierA.await(5, TimeUnit.SECONDS);
                statusesA.add(mockMvc.perform(post("/api/v1/solicitudes-cambio/" + solA + "/aprobar")
                                .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                        .andReturn().getResponse().getStatus());
                return null;
            };
            Callable<Void> taskA2 = () -> {
                barrierA.await(5, TimeUnit.SECONDS);
                statusesA.add(mockMvc.perform(post("/api/v1/solicitudes-cambio/" + solA + "/aprobar")
                                .header("Authorization", "Bearer " + TOKEN_VALIDADOR_2))
                        .andReturn().getResponse().getStatus());
                return null;
            };
            for (Future<Void> f : pool.invokeAll(List.of(taskA1, taskA2))) {
                f.get(15, TimeUnit.SECONDS);
            }
            assertThat(statusesA).containsExactlyInAnyOrder(200, 422);
            assertAprobacionConcurrenteSinDuplicados(depA.getIdDeposito(), solA, null);

            // Escenario B: Mismo validador reintento simultáneo (CyclicBarrier(2)) -> ambos 200 OK sin duplicar versión ni eventos
            DepositoJudicial depB = crearDepositoConVersion(
                    "DEP-2026-DEP05-CONC-B",
                    "Consignante Conc B",
                    "PEN",
                    new BigDecimal("1750.00"),
                    EstadoDeposito.DISPONIBLE_COBRO,
                    null, null, null);
            long solB = registrarModificacionService(depB.getIdDeposito(), "Juzgado Conc B");

            CyclicBarrier barrierB = new CyclicBarrier(2);
            List<Integer> statusesB = Collections.synchronizedList(new ArrayList<>());
            Callable<Void> taskB = () -> {
                barrierB.await(5, TimeUnit.SECONDS);
                statusesB.add(mockMvc.perform(post("/api/v1/solicitudes-cambio/" + solB + "/aprobar")
                                .header("Authorization", "Bearer " + TOKEN_VALIDADOR_1))
                        .andReturn().getResponse().getStatus());
                return null;
            };
            for (Future<Void> f : pool.invokeAll(List.of(taskB, taskB))) {
                f.get(15, TimeUnit.SECONDS);
            }
            assertThat(statusesB).containsExactly(200, 200);
            assertAprobacionConcurrenteSinDuplicados(depB.getIdDeposito(), solB, VALIDADOR_1_ID);

            // Escenario C: Cambio concurrente a terminal COBRADO_TOTAL comiteado antes de findByIdWithLock
            DepositoJudicial depC = crearDepositoConVersion(
                    "DEP-2026-DEP05-CONC-C",
                    "Consignante Conc C",
                    "PEN",
                    new BigDecimal("2900.00"),
                    EstadoDeposito.DISPONIBLE_COBRO,
                    null, null, null);
            Long idDepC = depC.getIdDeposito();
            long solC = registrarModificacionService(idDepC, "Juzgado Conc C");

            CountDownLatch aprobarAntesDeLock = new CountDownLatch(1);
            CountDownLatch terminalComiteado = new CountDownLatch(1);
            AtomicReference<Thread> aprobarThread = new AtomicReference<>();
            AtomicBoolean soloPrimeraVez = new AtomicBoolean(true);

            DEPOSITO_PRE_LOCK_HOOK.set(lockedDepId -> {
                if (idDepC.equals(lockedDepId)
                        && Thread.currentThread() == aprobarThread.get()
                        && soloPrimeraVez.compareAndSet(true, false)) {
                    aprobarAntesDeLock.countDown();
                    try {
                        if (!terminalComiteado.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Timeout esperando transición concurrente a terminal");
                        }
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Interrupción en barrera determinista", ie);
                    }
                }
            });

            Future<Throwable> aprobarOutcome = pool.submit(() -> {
                aprobarThread.set(Thread.currentThread());
                try {
                    solicitudService.aprobar(solC, VALIDADOR_1_ID, "10.0.0.90", Set.of("DEPOSITO_VALIDAR"));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });

            Future<Void> terminalOutcome = pool.submit(() -> {
                if (!aprobarAntesDeLock.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timeout esperando pre-lock en aprobar");
                }
                try {
                    transactionTemplate.executeWithoutResult(status -> {
                        DepositoJudicial d = depositoRepository.findByIdWithLock(idDepC).orElseThrow();
                        d.transicionarEstado(EstadoDeposito.COBRADO_TOTAL);
                        depositoRepository.saveAndFlush(d);
                    });
                } finally {
                    terminalComiteado.countDown();
                }
                return null;
            });

            terminalOutcome.get(15, TimeUnit.SECONDS);
            Throwable aprobarEx = aprobarOutcome.get(15, TimeUnit.SECONDS);
            assertThat(aprobarEx)
                    .isNotNull()
                    .isInstanceOf(EstadoInvalidoException.class)
                    .hasMessageContaining("terminal");

            assertThat(versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(idDepC)).hasSize(1);
            assertThat(solicitudRepository.findById(solC).orElseThrow().getEstadoSolicitud())
                    .isEqualTo(EstadoSolicitud.PENDIENTE);
        } finally {
            DEPOSITO_PRE_LOCK_HOOK.set(null);
            pool.shutdownNow();
        }
    }

    @Test
    @Order(6)
    @DisplayName("06. Consistencia financiera en PG16: discrepancia individual en numeroDeposito, depositante, monto y moneda")
    void consistenciaFinancieraCuatroCamposPostgres() {
        // 1. numeroDeposito
        DepositoJudicial depNum = crearDepositoConVersion(
                "DEP-2026-DEP05-FIN-NUM",
                "Consignante Num S.A.",
                "PEN",
                new BigDecimal("1900.00"),
                EstadoDeposito.PENDIENTE_PROVEIDO,
                null, null, null);
        long solNum = registrarModificacionService(depNum.getIdDeposito(), "Juzgado Fin Num");
        jdbcTemplate.update(
                "UPDATE deposito_judicial SET numero_deposito = ? WHERE id_deposito = ?",
                "DEP-2026-DEP05-FIN-NUM-ALT", depNum.getIdDeposito());
        assertThatThrownBy(() -> solicitudService.aprobar(solNum, VALIDADOR_1_ID, "10.0.0.11"))
                .isInstanceOf(EstadoInvalidoException.class)
                .hasMessageContaining("Inconsistencia financiera");
        assertRollbackIntegro(depNum.getIdDeposito(), solNum);

        // 2. depositante
        DepositoJudicial depDep = crearDepositoConVersion(
                "DEP-2026-DEP05-FIN-DEP",
                "Consignante Original S.A.",
                "PEN",
                new BigDecimal("1950.00"),
                EstadoDeposito.DISPONIBLE_COBRO,
                null, null, null);
        long solDep = registrarModificacionService(depDep.getIdDeposito(), "Juzgado Fin Dep");
        jdbcTemplate.update(
                "UPDATE deposito_judicial SET depositante = ? WHERE id_deposito = ?",
                "Consignante Alterado S.A.", depDep.getIdDeposito());
        assertThatThrownBy(() -> solicitudService.aprobar(solDep, VALIDADOR_1_ID, "10.0.0.12"))
                .isInstanceOf(EstadoInvalidoException.class)
                .hasMessageContaining("Inconsistencia financiera");
        assertRollbackIntegro(depDep.getIdDeposito(), solDep);

        // 3. monto
        DepositoJudicial depMnt = crearDepositoConVersion(
                "DEP-2026-DEP05-FIN-MNT",
                "Consignante Mnt S.A.",
                "PEN",
                new BigDecimal("2000.00"),
                EstadoDeposito.OBSERVADO,
                null, null, null);
        long solMnt = registrarModificacionService(depMnt.getIdDeposito(), "Juzgado Fin Mnt");
        jdbcTemplate.update(
                "UPDATE deposito_judicial SET monto = 42.80 WHERE id_deposito = ?",
                depMnt.getIdDeposito());
        assertThatThrownBy(() -> solicitudService.aprobar(solMnt, VALIDADOR_1_ID, "10.0.0.13"))
                .isInstanceOf(EstadoInvalidoException.class)
                .hasMessageContaining("Inconsistencia financiera");
        assertRollbackIntegro(depMnt.getIdDeposito(), solMnt);

        // 4. moneda
        DepositoJudicial depMon = crearDepositoConVersion(
                "DEP-2026-DEP05-FIN-MON",
                "Consignante Mon S.A.",
                "PEN",
                new BigDecimal("2050.00"),
                EstadoDeposito.PENDIENTE_PROVEIDO,
                null, null, null);
        long solMon = registrarModificacionService(depMon.getIdDeposito(), "Juzgado Fin Mon");
        jdbcTemplate.update(
                "UPDATE deposito_judicial SET moneda = 'USD' WHERE id_deposito = ?",
                depMon.getIdDeposito());
        assertThatThrownBy(() -> solicitudService.aprobar(solMon, VALIDADOR_1_ID, "10.0.0.14"))
                .isInstanceOf(EstadoInvalidoException.class)
                .hasMessageContaining("Inconsistencia financiera");
        assertRollbackIntegro(depMon.getIdDeposito(), solMon);
    }

    @Test
    @Order(7)
    @DisplayName("07. Rollback integral en PG16 ante fallo de auditoría (SOLICITUD_APROBADA) y violación de trigger trg_deposito_version_inmutabilidad")
    void rollbackPorFalloAuditoriaYTriggerSqlPostgres() {
        // C1. Fallo de auditoría en SOLICITUD_APROBADA después de haber registrado DEPOSITO_VERSIONADO
        DepositoJudicial depAud = crearDepositoConVersion(
                "DEP-2026-DEP05-RB-AUD",
                "Consignante RB Aud",
                "PEN",
                new BigDecimal("2150.00"),
                EstadoDeposito.DISPONIBLE_COBRO,
                null, null, null);
        long solAud = registrarModificacionService(depAud.getIdDeposito(), "Juzgado RB Aud");
        Long idDepAud = depAud.getIdDeposito();

        try {
            doThrow(new IllegalStateException("Error simulado auditoria SOLICITUD_APROBADA"))
                    .when(auditoriaService)
                    .registrar(any(), eq("SOLICITUD_APROBADA"), eq("solicitud_cambio"),
                            eq(String.valueOf(solAud)), any(), any());

            assertThatThrownBy(() -> solicitudService.aprobar(solAud, VALIDADOR_1_ID, "10.0.0.15"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("SOLICITUD_APROBADA");

            verify(auditoriaService).registrar(
                    eq(VALIDADOR_1_ID), eq("DEPOSITO_VERSIONADO"), eq("deposito_judicial"),
                    eq(String.valueOf(idDepAud)), any(), eq("10.0.0.15"));
        } finally {
            Mockito.reset(auditoriaService);
        }
        assertRollbackIntegro(idDepAud, solAud);

        // C2. Fallo SQL real por trigger trg_deposito_version_inmutabilidad dentro de la misma transacción de aprobar()
        DepositoJudicial depTrg = crearDepositoConVersion(
                "DEP-2026-DEP05-RB-TRG",
                "Consignante RB Trigger",
                "PEN",
                new BigDecimal("2250.00"),
                EstadoDeposito.OBSERVADO,
                null, null, null);
        long solTrg = registrarModificacionService(depTrg.getIdDeposito(), "Juzgado RB Trigger");
        Long idDepTrg = depTrg.getIdDeposito();

        try {
            doAnswer(invocation -> {
                jdbcTemplate.update(
                        "UPDATE deposito_version SET es_vigente = TRUE WHERE id_deposito = ? AND es_vigente = FALSE",
                        idDepTrg);
                return invocation.getArgument(0);
            }).when(historialRepository).save(any(HistorialDeposito.class));

            assertThatThrownBy(() -> solicitudService.aprobar(solTrg, VALIDADOR_1_ID, "10.0.0.16"))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("deposito_version");
        } finally {
            Mockito.reset(historialRepository);
        }
        assertRollbackIntegro(idDepTrg, solTrg);
    }

    private void assertAprobacionConcurrenteSinDuplicados(Long idDeposito, Long idSolicitud, UUID validadorEsperado) {
        SolicitudCambio solEnBd = solicitudRepository.findById(idSolicitud).orElseThrow();
        assertThat(solEnBd.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        if (validadorEsperado != null) {
            assertThat(solEnBd.getIdUsuarioValida()).isEqualTo(validadorEsperado);
        } else {
            assertThat(solEnBd.getIdUsuarioValida()).isIn(VALIDADOR_1_ID, VALIDADOR_2_ID);
        }

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_version WHERE id_deposito = ?",
                Integer.class, idDeposito)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_version WHERE id_deposito = ? AND es_vigente = TRUE",
                Integer.class, idDeposito)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_version WHERE id_deposito = ? AND es_vigente = FALSE",
                Integer.class, idDeposito)).isEqualTo(1);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM historial_deposito WHERE id_solicitud_cambio = ?",
                Integer.class, idSolicitud)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM historial_deposito WHERE id_deposito = ?",
                Integer.class, idDeposito)).isEqualTo(2);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'solicitud_cambio' AND id_entidad = ? AND accion = 'SOLICITUD_APROBADA'",
                Integer.class, String.valueOf(idSolicitud))).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'deposito_judicial' AND id_entidad = ? AND accion = 'DEPOSITO_VERSIONADO'",
                Integer.class, String.valueOf(idDeposito))).isEqualTo(1);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo = 'solicitud_cambio' AND agregado_id = ? AND tipo_evento = 'SOLICITUD_APROBADA'",
                Integer.class, String.valueOf(idSolicitud))).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo = 'deposito_judicial' AND agregado_id = ? AND tipo_evento = 'DEPOSITO_VERSIONADO'",
                Integer.class, String.valueOf(idDeposito))).isEqualTo(1);
    }

    private void assertRollbackIntegro(Long idDeposito, Long idSolicitud) {
        SolicitudCambio solEnBd = solicitudRepository.findById(idSolicitud).orElseThrow();
        assertThat(solEnBd.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(solEnBd.getIdUsuarioValida()).isNull();

        List<DepositoVersion> versiones = versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(idDeposito);
        assertThat(versiones).hasSize(1);
        assertThat(versiones.get(0).isEsVigente()).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_version WHERE id_deposito = ? AND es_vigente = TRUE",
                Integer.class, idDeposito)).isEqualTo(1);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM historial_deposito WHERE id_solicitud_cambio = ?",
                Integer.class, idSolicitud)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM historial_deposito WHERE id_deposito = ?",
                Integer.class, idDeposito)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'solicitud_cambio' AND id_entidad = ? AND accion = 'SOLICITUD_APROBADA'",
                Integer.class, String.valueOf(idSolicitud))).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad = 'deposito_judicial' AND id_entidad = ? AND accion = 'DEPOSITO_VERSIONADO'",
                Integer.class, String.valueOf(idDeposito))).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo = 'solicitud_cambio' AND agregado_id = ?",
                Integer.class, String.valueOf(idSolicitud))).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo = 'deposito_judicial' AND agregado_id = ?",
                Integer.class, String.valueOf(idDeposito))).isZero();
    }

    private long registrarModificacionService(Long idDeposito, String organoJurisdiccional) {
        String json = """
            {
              "organoJurisdiccional": "%s",
              "secretario": "Dr. Mendoza",
              "demandante": "Lucía Mendoza",
              "demandado": "Consignante Base",
              "motivoCambio": "Actualización administrativa"
            }
            """.formatted(organoJurisdiccional);
        return solicitudService.registrar(
                new RegistrarSolicitudCambioRequest(idDeposito, null, TipoCambio.MODIFICACION_DEPOSITO, null, conNumeroVerificado(json, idDeposito), null),
                REGISTRADOR_ID, "10.0.0.1", Set.of("DEPOSITO_REGISTRAR"))
                .idSolicitudCambio();
    }

    private DepositoJudicial crearDepositoConVersion(String numero,
                                                     String depositante,
                                                     String moneda,
                                                     BigDecimal monto,
                                                     EstadoDeposito estado,
                                                     String motivoDeposito,
                                                     UUID proveidoUuid,
                                                     String proveidoHash) {
        Expediente exp = expedienteRepository.findById(expedienteId).orElseThrow();
        Beneficiario ben = beneficiarioRepository.findById(beneficiarioId).orElseThrow();
        Instant ahora = Instant.parse("2026-11-26T08:00:00Z");

        DepositoJudicial dep = depositoRepository.save(DepositoJudicial.builder()
                .expediente(exp)
                .beneficiario(ben)
                .numeroDeposito(numero)
                .depositante(depositante)
                .moneda(moneda)
                .monto(monto)
                .estadoDeposito(estado)
                .fechaEmision(ahora)
                .build());

        versionRepository.save(DepositoVersion.builder()
                .deposito(dep)
                .numeroDeposito(numero)
                .depositante(depositante)
                .moneda(moneda)
                .monto(monto)
                .organoJurisdiccional("1er Juzgado de Familia")
                .secretario("Dr. Antiguo")
                .demandante("Lucía Mendoza")
                .demandado("Demandado Inicial")
                .motivoDeposito(motivoDeposito)
                .proveidoArchivoUuid(proveidoUuid)
                .proveidoHashSha256(proveidoHash)
                .esVigente(true)
                .creadoEn(ahora)
                .build());

        historialRepository.save(HistorialDeposito.builder()
                .deposito(dep)
                .idUsuario(REGISTRADOR_ID)
                .estadoAnterior(null)
                .estadoNuevo(estado.name())
                .observacion("Depósito base de prueba")
                .build());

        return dep;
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

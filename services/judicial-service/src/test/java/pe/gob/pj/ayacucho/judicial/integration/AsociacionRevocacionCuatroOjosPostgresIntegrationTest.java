package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTClaimsSet;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataAccessException;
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
import pe.gob.pj.ayacucho.judicial.beneficiary.service.AsociacionService;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.security.JwtTokenValidator;
import pe.gob.pj.ayacucho.judicial.shared.exception.AsociacionNoActivaException;
import pe.gob.pj.ayacucho.judicial.shared.exception.EstadoInvalidoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.SolicitudDuplicadaException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Suite de integración real PostgreSQL 16 (Testcontainers) para TASK-RBAC-04:
 * - Migraciones Flyway V1–V6 desde base vacía
 * - Invariantes SQL (chk_solicitud_tipo, chk_solicitud_objetivo, chk_solicitud_cuatro_ojos, uq_solicitud_revocacion_abierta, triggers anti-DELETE)
 * - Concurrencia pesimista ordenada (solicitudes simultáneas, validadores simultáneos, carrera desvincular vs aprobar)
 * - Reintento idempotente, rollback/atomicidad transaccional, auditoría JSONB y respuestas RFC 7807 end-to-end.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Integración PostgreSQL 16: Revocación Cuatro Ojos y Concurrencia (TASK-RBAC-04)")
class AsociacionRevocacionCuatroOjosPostgresIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_rbac04_test")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private BeneficiarioRepository beneficiarioRepository;

    @Autowired
    private ExpedienteRepository expedienteRepository;

    @Autowired
    private BeneficiarioExpedienteRepository asociacionRepository;

    @Autowired
    private SolicitudCambioRepository solicitudRepository;

    @Autowired
    private AsociacionService asociacionService;

    @Autowired
    private SolicitudCambioService solicitudService;

    @MockBean
    private JwtTokenValidator tokenValidator;

    private static final AtomicInteger SEQ = new AtomicInteger(50000);

    private BeneficiarioExpediente crearAsociacionActiva(UUID usuarioCreador) {
        int suffix = SEQ.incrementAndGet();
        Beneficiario benef = beneficiarioRepository.save(Beneficiario.builder()
                .dni(String.format("%08d", 40000000 + suffix))
                .nombres("Lucía")
                .apellidos("Paredes")
                .build());
        Expediente exp = expedienteRepository.save(Expediente.builder()
                .numeroExpediente(String.format("%06d-2026-0-AYAC-JR-CI-01", suffix))
                .anio(2026)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("CI")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia("CIVIL")
                .build());
        return asociacionRepository.save(BeneficiarioExpediente.builder()
                .beneficiario(benef)
                .expediente(exp)
                .relacionExpediente("DEMANDANTE")
                .fechaInicio(Instant.now().minusSeconds(300))
                .estadoAsociacion(EstadoAsociacion.ACTIVO)
                .autorizado(true)
                .idUsuarioRegistra(usuarioCreador)
                .build());
    }

    private void stubJwt(String token, UUID userId, List<String> roles, List<String> authorities) {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(userId.toString())
                .claim("username", "user-" + userId.toString().substring(0, 6))
                .claim("roles", roles)
                .claim("authorities", authorities)
                .build();
        when(tokenValidator.parseAndValidateClaims(token)).thenReturn(claims);
    }

    @Test
    @Order(1)
    @DisplayName("01. Flyway V1–V6 desde BD vacía, restricciones CHECK, FK y triggers anti-borrado")
    void migracionesV1AV6YRestriccionesSqlEnPostgreSql16() {
        Integer appliedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = TRUE AND version IN ('1','2','3','4','5','6')",
                Integer.class);
        assertThat(appliedCount).isEqualTo(6);

        // Idempotencia Flyway
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load();
        assertThat(flyway.migrate().migrationsExecuted).isZero();

        UUID solicitante = UUID.randomUUID();
        BeneficiarioExpediente asoc = crearAsociacionActiva(solicitante);
        Long idRel = asoc.getIdRelacion();

        // chk_solicitud_tipo rechaza tipo inexistente
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO solicitud_cambio (id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos) VALUES (?, ?, 'TIPO_FICTICIO', '{}'::jsonb)",
                asoc.getExpediente().getIdExpediente(), solicitante))
                .isInstanceOf(DataAccessException.class);

        // chk_solicitud_objetivo rechaza REVOCACION_ASOCIACION sin id_relacion
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO solicitud_cambio (id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos) VALUES (?, ?, 'REVOCACION_ASOCIACION', '{\"motivo\":\"x\"}'::jsonb)",
                asoc.getExpediente().getIdExpediente(), solicitante))
                .isInstanceOf(DataAccessException.class);

        // chk_solicitud_cuatro_ojos rechaza aprobación con mismo usuario registrador/validador
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO solicitud_cambio (id_relacion, id_usuario_registra, id_usuario_valida, tipo_cambio, datos_propuestos, estado_solicitud) VALUES (?, ?, ?, 'REVOCACION_ASOCIACION', '{\"motivo\":\"x\"}'::jsonb, 'APROBADA')",
                idRel, solicitante, solicitante))
                .isInstanceOf(DataAccessException.class);

        // Protección anti-DELETE en beneficiario_expediente y solicitud_cambio
        SolicitudCambioResponse creada = solicitudService.solicitarRevocacionAsociacion(
                idRel, new SolicitarRevocacionAsociacionRequest("Motivo formal"), solicitante, "10.1.1.1");

        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM solicitud_cambio WHERE id_solicitud_cambio = ?", creada.idSolicitudCambio()))
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM beneficiario_expediente WHERE id_relacion = ?", idRel))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    @Order(2)
    @DisplayName("02. Índice único parcial uq_solicitud_revocacion_abierta bloquea duplicadas y habilita tras rechazo")
    void indiceUnicoParcialBloqueaDuplicadasYPermiteTrasRechazo() {
        UUID solicitante = UUID.randomUUID();
        UUID validador = UUID.randomUUID();
        BeneficiarioExpediente asoc = crearAsociacionActiva(solicitante);
        Long idRel = asoc.getIdRelacion();

        SolicitudCambioResponse sol1 = solicitudService.solicitarRevocacionAsociacion(
                idRel, new SolicitarRevocacionAsociacionRequest("Primera solicitud"), solicitante, "10.0.0.1");

        // Bloqueada vía servicio (409) y vía SQL directo (índice parcial)
        assertThatThrownBy(() -> solicitudService.solicitarRevocacionAsociacion(
                idRel, new SolicitarRevocacionAsociacionRequest("Duplicada"), solicitante, "10.0.0.1"))
                .isInstanceOf(SolicitudDuplicadaException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO solicitud_cambio (id_relacion, id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos, estado_solicitud) VALUES (?, ?, ?, 'REVOCACION_ASOCIACION', '{\"motivo\":\"SQL\"}'::jsonb, 'PENDIENTE')",
                idRel, asoc.getExpediente().getIdExpediente(), solicitante))
                .isInstanceOf(DataIntegrityViolationException.class);

        // En OBSERVADA sigue bloqueada
        solicitudService.observar(sol1.idSolicitudCambio(), "Adjuntar resolución", validador, "10.0.0.2");
        assertThatThrownBy(() -> solicitudService.solicitarRevocacionAsociacion(
                idRel, new SolicitarRevocacionAsociacionRequest("En observada"), solicitante, "10.0.0.1"))
                .isInstanceOf(SolicitudDuplicadaException.class);

        // Al pasar a RECHAZADA, la asociación continúa ACTIVA y puede abrirse una nueva solicitud
        solicitudService.rechazar(sol1.idSolicitudCambio(), "Sustento insuficiente", validador, "10.0.0.2");
        BeneficiarioExpediente trasRechazo = asociacionRepository.findById(idRel).orElseThrow();
        assertThat(trasRechazo.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.ACTIVO);
        assertThat(trasRechazo.isAutorizado()).isTrue();

        SolicitudCambioResponse sol2 = solicitudService.solicitarRevocacionAsociacion(
                idRel, new SolicitarRevocacionAsociacionRequest("Nueva solicitud con resolución"), solicitante, "10.0.0.1");
        assertThat(sol2.idSolicitudCambio()).isNotEqualTo(sol1.idSolicitudCambio());
        assertThat(sol2.estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
    }

    @Test
    @Order(3)
    @DisplayName("03. Dos solicitudes concurrentes sobre la misma asociación: exactamente 1 creada y 1 rechazada")
    void dosSolicitudesConcurrentesSoloUnaGana() throws Exception {
        UUID solicitante1 = UUID.randomUUID();
        UUID solicitante2 = UUID.randomUUID();
        BeneficiarioExpediente asoc = crearAsociacionActiva(solicitante1);
        Long idRel = asoc.getIdRelacion();

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        List<SolicitudCambioResponse> successes = Collections.synchronizedList(new ArrayList<>());

        Callable<Void> task1 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                successes.add(solicitudService.solicitarRevocacionAsociacion(
                        idRel, new SolicitarRevocacionAsociacionRequest("Hilo 1"), solicitante1, "10.0.0.10"));
            } catch (Throwable t) {
                errors.add(t);
            }
            return null;
        };
        Callable<Void> task2 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                successes.add(solicitudService.solicitarRevocacionAsociacion(
                        idRel, new SolicitarRevocacionAsociacionRequest("Hilo 2"), solicitante2, "10.0.0.11"));
            } catch (Throwable t) {
                errors.add(t);
            }
            return null;
        };

        List<Future<Void>> futures = pool.invokeAll(List.of(task1, task2));
        for (Future<Void> f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(successes).hasSize(1);
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).satisfiesAnyOf(
                e -> assertThat(e).isInstanceOf(SolicitudDuplicadaException.class),
                e -> assertThat(e).isInstanceOf(DataIntegrityViolationException.class));

        Integer abiertas = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE id_relacion = ? AND estado_solicitud IN ('PENDIENTE','OBSERVADA')",
                Integer.class, idRel);
        assertThat(abiertas).isEqualTo(1);
    }

    @Test
    @Order(4)
    @DisplayName("04. Dos validadores aprobando simultáneamente e idempotencia ante reintento del ganador")
    void dosValidadoresConcurrentesSoloUnoApruebaYReintentoEsIdempotente() throws Exception {
        UUID solicitante = UUID.randomUUID();
        UUID validador1 = UUID.randomUUID();
        UUID validador2 = UUID.randomUUID();
        BeneficiarioExpediente asoc = crearAsociacionActiva(solicitante);
        Long idRel = asoc.getIdRelacion();

        SolicitudCambioResponse creada = solicitudService.solicitarRevocacionAsociacion(
                idRel, new SolicitarRevocacionAsociacionRequest("Resolución concurrente \"N° 5\\2026\""), solicitante, "10.0.0.1");
        Long idSolicitud = creada.idSolicitudCambio();

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        List<SolicitudCambioResponse> successes = Collections.synchronizedList(new ArrayList<>());

        Callable<Void> approve1 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                successes.add(solicitudService.aprobar(idSolicitud, validador1, "10.0.0.21"));
            } catch (Throwable t) {
                errors.add(t);
            }
            return null;
        };
        Callable<Void> approve2 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                successes.add(solicitudService.aprobar(idSolicitud, validador2, "10.0.0.22"));
            } catch (Throwable t) {
                errors.add(t);
            }
            return null;
        };

        List<Future<Void>> futures = pool.invokeAll(List.of(approve1, approve2));
        for (Future<Void> f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(successes).hasSize(1);
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).isInstanceOf(EstadoInvalidoException.class);

        UUID ganador = successes.get(0).idUsuarioValida();
        Instant fechaValidacionOriginal = successes.get(0).fechaValidacion();

        // Reintento idempotente posterior del mismo validador ganador
        SolicitudCambioResponse retry = solicitudService.aprobar(idSolicitud, ganador, "10.0.0.99");
        assertThat(retry.estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(retry.idUsuarioValida()).isEqualTo(ganador);
        assertThat(retry.fechaValidacion().truncatedTo(ChronoUnit.MILLIS))
                .isEqualTo(fechaValidacionOriginal.truncatedTo(ChronoUnit.MILLIS));

        BeneficiarioExpediente revocada = asociacionRepository.findById(idRel).orElseThrow();
        assertThat(revocada.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.REVOCADO);
        assertThat(revocada.isAutorizado()).isFalse();
        assertThat(revocada.getIdUsuarioRegistra()).isEqualTo(solicitante);
        assertThat(revocada.getIdUsuarioRevoca()).isEqualTo(ganador);
        assertThat(revocada.getIdSolicitudRevocacion()).isEqualTo(idSolicitud);

        Integer auditSol = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad='solicitud_cambio' AND id_entidad=? AND accion='SOLICITUD_APROBADA'",
                Integer.class, String.valueOf(idSolicitud));
        Integer auditAsoc = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad='beneficiario_expediente' AND id_entidad=? AND accion='ASOCIACION_REVOCADA'",
                Integer.class, String.valueOf(idRel));
        Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo='solicitud_cambio' AND agregado_id=? AND tipo_evento='SOLICITUD_APROBADA'",
                Integer.class, String.valueOf(idSolicitud));

        assertThat(auditSol).isEqualTo(1);
        assertThat(auditAsoc).isEqualTo(1);
        assertThat(outboxCount).isEqualTo(1);
    }

    @Test
    @Order(5)
    @DisplayName("05. Carrera concurrente desvincular vs aprobar revocación y rollback ante asociación no activa")
    void carreraDesvincularVsAprobarYRollbackAtomico() throws Exception {
        UUID solicitante = UUID.randomUUID();
        UUID validador = UUID.randomUUID();
        BeneficiarioExpediente asoc = crearAsociacionActiva(solicitante);
        Long idRel = asoc.getIdRelacion();

        SolicitudCambioResponse creada = solicitudService.solicitarRevocacionAsociacion(
                idRel, new SolicitarRevocacionAsociacionRequest("Revocación concurrente"), solicitante, "10.0.0.1");

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<String> outcomes = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        Callable<Void> desvincularTask = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                asociacionService.desvincular(idRel, "Cierre ordinario de proceso", solicitante, "10.0.0.30");
                outcomes.add("INACTIVO");
            } catch (Throwable t) {
                errors.add(t);
            }
            return null;
        };
        Callable<Void> aprobarRevocacionTask = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                solicitudService.aprobar(creada.idSolicitudCambio(), validador, "10.0.0.31");
                outcomes.add("REVOCADO");
            } catch (Throwable t) {
                errors.add(t);
            }
            return null;
        };

        List<Future<Void>> futures = pool.invokeAll(List.of(desvincularTask, aprobarRevocacionTask));
        for (Future<Void> f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(outcomes).hasSize(1);
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).isInstanceOf(AsociacionNoActivaException.class);

        BeneficiarioExpediente estadoFinalAsoc = asociacionRepository.findById(idRel).orElseThrow();
        SolicitudCambio estadoFinalSol = solicitudRepository.findById(creada.idSolicitudCambio()).orElseThrow();

        if ("INACTIVO".equals(outcomes.get(0))) {
            assertThat(estadoFinalAsoc.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.INACTIVO);
            // Rollback total de la aprobación cuando falló la verificación de asociación activa
            assertThat(estadoFinalSol.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
            Integer outboxCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo='solicitud_cambio' AND agregado_id=?",
                    Integer.class, String.valueOf(creada.idSolicitudCambio()));
            assertThat(outboxCount).isZero();
        } else {
            assertThat(estadoFinalAsoc.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.REVOCADO);
            assertThat(estadoFinalSol.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        }
    }

    @Test
    @Order(6)
    @DisplayName("06. Flujo HTTP JWT end-to-end contra PostgreSQL 16: RBAC, cuatro ojos y RFC 7807")
    void flujoHttpEndToEndConRbacCuatroOjosYRfc7807() throws Exception {
        UUID pjUser = UUID.randomUUID();
        UUID pvUser = UUID.randomUUID();
        UUID adminUser = UUID.randomUUID();
        UUID pvOnlyDeposito = UUID.randomUUID();

        BeneficiarioExpediente asoc = crearAsociacionActiva(pjUser);
        Long idRel = asoc.getIdRelacion();

        String tokPj = "e2e-pj";
        String tokPv = "e2e-pv";
        String tokAdmin = "e2e-admin";
        String tokPvDepOnly = "e2e-pv-dep";
        String tokPjAuto = "e2e-pj-auto";

        stubJwt(tokPj, pjUser, List.of("PERSONAL_JUDICIAL"),
                List.of("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_SOLICITAR", "DEPOSITO_REGISTRAR"));
        stubJwt(tokPv, pvUser, List.of("PERSONAL_VALIDADOR"),
                List.of("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_VALIDAR", "DEPOSITO_VALIDAR"));
        stubJwt(tokAdmin, adminUser, List.of("ADMINISTRADOR"),
                List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));
        stubJwt(tokPvDepOnly, pvOnlyDeposito, List.of("PERSONAL_VALIDADOR"),
                List.of("DEPOSITO_VALIDAR"));
        stubJwt(tokPjAuto, pjUser, List.of("PERSONAL_JUDICIAL"),
                List.of("ASOCIACION_REVOCAR_SOLICITAR", "ASOCIACION_REVOCAR_VALIDAR"));

        // 1. Anónimo -> 401 RFC 7807
        mockMvc.perform(post("/api/v1/asociaciones/" + idRel + "/solicitudes-revocacion")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Sin auth\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 2. ADMINISTRADOR -> 403 en solicitar, /revocar y consultar
        mockMvc.perform(post("/api/v1/asociaciones/" + idRel + "/revocar")
                        .header("Authorization", "Bearer " + tokAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"No admin\"}"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/asociaciones/" + idRel + "/solicitudes-revocacion")
                        .header("Authorization", "Bearer " + tokAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"No admin\"}"))
                .andExpect(status().isForbidden());

        // 3. PERSONAL_JUDICIAL solicita revocación con comillas y backslash -> 201 Created (aún ACTIVA)
        String payload = objectMapper.writeValueAsString(
                Map.of("motivo", "Resolución \"N° 44\\2026\" - cese inmediato"));
        MvcResult creadaRes = mockMvc.perform(post("/api/v1/asociaciones/" + idRel + "/solicitudes-revocacion")
                        .header("Authorization", "Bearer " + tokPj)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tipoCambio").value("REVOCACION_ASOCIACION"))
                .andExpect(jsonPath("$.estadoSolicitud").value("PENDIENTE"))
                .andReturn();

        JsonNode solJson = objectMapper.readTree(creadaRes.getResponse().getContentAsString());
        long idSol = solJson.get("idSolicitudCambio").asLong();

        // Asociación continúa ACTIVA mientras la solicitud esté PENDIENTE
        mockMvc.perform(get("/api/v1/asociaciones/" + idRel)
                        .header("Authorization", "Bearer " + tokPj))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoAsociacion").value("ACTIVO"))
                .andExpect(jsonPath("$.autorizado").value(true));

        // 4. PERSONAL_JUDICIAL sin ASOCIACION_REVOCAR_VALIDAR -> 403; mismo usuario con ambas authorities -> 422 Autoaprobacion
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/aprobar")
                        .header("Authorization", "Bearer " + tokPj))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/aprobar")
                        .header("Authorization", "Bearer " + tokPjAuto))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(422));

        // 5. Validador con solo DEPOSITO_VALIDAR -> 403 en REVOCACION_ASOCIACION
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/aprobar")
                        .header("Authorization", "Bearer " + tokPvDepOnly))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 6. Validador autorizado distinto aprueba -> 200 OK y revoca atómicamente
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/aprobar")
                        .header("Authorization", "Bearer " + tokPv))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"))
                .andExpect(jsonPath("$.idUsuarioValida").value(pvUser.toString()));

        // Reintento idempotente HTTP devuelve 200 OK sin error ni duplicación
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/aprobar")
                        .header("Authorization", "Bearer " + tokPv))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"));

        // Asociación quedó REVOCADA y auditada
        mockMvc.perform(get("/api/v1/asociaciones/" + idRel)
                        .header("Authorization", "Bearer " + tokPv))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoAsociacion").value("REVOCADO"))
                .andExpect(jsonPath("$.autorizado").value(false))
                .andExpect(jsonPath("$.idUsuarioRevoca").value(pvUser.toString()))
                .andExpect(jsonPath("$.idSolicitudRevocacion").value(idSol));

        // 404 RFC 7807 en asociación inexistente
        mockMvc.perform(get("/api/v1/asociaciones/999999")
                        .header("Authorization", "Bearer " + tokPj))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    @Order(7)
    @DisplayName("07. Rollback atómico en PostgreSQL 16 cuando falla el UPDATE de beneficiario_expediente")
    void rollbackTotalSiFallaPersistenciaDeAsociacionDuranteAprobacion() {
        UUID solicitante = UUID.randomUUID();
        UUID validador = UUID.randomUUID();

        BeneficiarioExpediente asoc = crearAsociacionActiva(solicitante);
        // Fecha de inicio futura provoca violación de chk_asociacion_rango_fechas cuando fecha_fin = now
        jdbcTemplate.update(
                "UPDATE beneficiario_expediente SET fecha_inicio = CURRENT_TIMESTAMP + INTERVAL '2 days' WHERE id_relacion = ?",
                asoc.getIdRelacion());

        SolicitudCambioResponse sol = solicitudService.solicitarRevocacionAsociacion(
                asoc.getIdRelacion(),
                new SolicitarRevocacionAsociacionRequest("Prueba rollback atómico"),
                solicitante,
                "10.0.0.50");

        assertThatThrownBy(() -> solicitudService.aprobar(sol.idSolicitudCambio(), validador, "10.0.0.51"))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Verificar en PostgreSQL que NI solicitud NI asociación NI auditoría NI outbox quedaron parcialmente persistidos
        SolicitudCambio solicitudEnBd = solicitudRepository.findById(sol.idSolicitudCambio()).orElseThrow();
        BeneficiarioExpediente asociacionEnBd = asociacionRepository.findById(asoc.getIdRelacion()).orElseThrow();

        assertThat(solicitudEnBd.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(solicitudEnBd.getIdUsuarioValida()).isNull();
        assertThat(asociacionEnBd.getEstadoAsociacion()).isEqualTo(EstadoAsociacion.ACTIVO);
        assertThat(asociacionEnBd.isAutorizado()).isTrue();
        assertThat(asociacionEnBd.getIdSolicitudRevocacion()).isNull();

        Integer auditAprobaciones = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad='solicitud_cambio' AND id_entidad=? AND accion='SOLICITUD_APROBADA'",
                Integer.class, String.valueOf(sol.idSolicitudCambio()));
        Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo='solicitud_cambio' AND agregado_id=?",
                Integer.class, String.valueOf(sol.idSolicitudCambio()));
        assertThat(auditAprobaciones).isZero();
        assertThat(outboxCount).isZero();
    }
}

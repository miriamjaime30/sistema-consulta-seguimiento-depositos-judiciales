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
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.SubsanarRevocacionRequest;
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
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    @DisplayName("01. Flyway V1–V13 desde BD vacía, restricciones CHECK, FK y triggers anti-borrado")
    void migracionesV1AV6YRestriccionesSqlEnPostgreSql16() {
        Integer appliedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = TRUE AND version IN ('1','2','3','4','5','6','7','8','9','10','11','12','13')",
                Integer.class);
        assertThat(appliedCount).isEqualTo(13);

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

    @Test
    @Order(8)
    @DisplayName("08. Ciclo multi-ronda OBSERVADA->subsanación->revalidación en PostgreSQL 16, separación de observadores y rechazo")
    void flujoMultiRondaSubsanacionYRevalidacionEnPostgreSql16() throws Exception {
        UUID pjOriginal = UUID.randomUUID();
        UUID pjOtro = UUID.randomUUID();
        UUID pv1Observa = UUID.randomUUID();
        UUID pv2Observa = UUID.randomUUID();
        UUID pv3Aprueba = UUID.randomUUID();

        BeneficiarioExpediente asoc = crearAsociacionActiva(pjOriginal);
        Long idRel = asoc.getIdRelacion();

        String tokPj = "t08-pj";
        String tokPjOtro = "t08-pj-otro";
        String tokPv1 = "t08-pv1";
        String tokPv2 = "t08-pv2";
        String tokPv3 = "t08-pv3";

        stubJwt(tokPj, pjOriginal, List.of("PERSONAL_JUDICIAL"),
                List.of("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_SOLICITAR"));
        stubJwt(tokPjOtro, pjOtro, List.of("PERSONAL_JUDICIAL"),
                List.of("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_SOLICITAR"));
        stubJwt(tokPv1, pv1Observa, List.of("PERSONAL_VALIDADOR"),
                List.of("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_VALIDAR"));
        stubJwt(tokPv2, pv2Observa, List.of("PERSONAL_VALIDADOR"),
                List.of("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_VALIDAR"));
        stubJwt(tokPv3, pv3Aprueba, List.of("PERSONAL_VALIDADOR"),
                List.of("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_VALIDAR"));

        // 1. PJ original crea solicitud -> PENDIENTE (ronda 1)
        MvcResult createRes = mockMvc.perform(post("/api/v1/asociaciones/" + idRel + "/solicitudes-revocacion")
                        .header("Authorization", "Bearer " + tokPj)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Mandato inicial\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long idSol = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("idSolicitudCambio").asLong();

        // 2. PV1 observa (ronda 1) -> OBSERVADA
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/observar")
                        .header("Authorization", "Bearer " + tokPv1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Falta resolución adjunta\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("OBSERVADA"))
                .andExpect(jsonPath("$.idUsuarioObserva").value(pv1Observa.toString()));

        // Otro operador con la misma authority recibe 403 al intentar subsanar
        mockMvc.perform(post("/api/v1/asociaciones/" + idRel + "/solicitudes-revocacion/" + idSol + "/subsanar")
                        .header("Authorization", "Bearer " + tokPjOtro)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"respuesta\":\"Intento por otro operador\"}"))
                .andExpect(status().isForbidden());

        // 3. PJ original subsana sin documento (hash opcional) -> PENDIENTE (ronda 2)
        mockMvc.perform(post("/api/v1/asociaciones/" + idRel + "/solicitudes-revocacion/" + idSol + "/subsanar")
                        .header("Authorization", "Bearer " + tokPj)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"respuesta\":\"Se aclara número de resolución\",\"presentaDocumento\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idSolicitudCambio").value(idSol))
                .andExpect(jsonPath("$.estadoSolicitud").value("PENDIENTE"))
                .andExpect(jsonPath("$.rondaRevision").value(2))
                .andExpect(jsonPath("$.motivoObservacion").value("Falta resolución adjunta"));

        // PV1 que observó NO puede aprobar (422 Java + CHECK PostgreSQL)
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/aprobar")
                        .header("Authorization", "Bearer " + tokPv1))
                .andExpect(status().isUnprocessableEntity());

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE solicitud_cambio SET estado_solicitud = 'APROBADA', id_usuario_valida = ? WHERE id_solicitud_cambio = ?",
                pv1Observa, idSol))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 4. PV2 observa nuevamente (ronda 2) -> PJ original subsana con hash (ronda 3)
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/observar")
                        .header("Authorization", "Bearer " + tokPv2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Adjuntar hash SHA-256\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.validadoresObservadores.length()").value(2));

        mockMvc.perform(post("/api/v1/asociaciones/" + idRel + "/solicitudes-revocacion/" + idSol + "/subsanar")
                        .header("Authorization", "Bearer " + tokPj)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "respuesta", "Documento adjuntado",
                                "presentaDocumento", true,
                                "documentoHashSha256", "d".repeat(64)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rondaRevision").value(3));

        // Ni PV1 ni PV2 pueden aprobar
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/aprobar")
                        .header("Authorization", "Bearer " + tokPv1))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/aprobar")
                        .header("Authorization", "Bearer " + tokPv2))
                .andExpect(status().isUnprocessableEntity());

        // 5. PV3 distinto aprueba -> APROBADA y asociación REVOCADO
        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + idSol + "/aprobar")
                        .header("Authorization", "Bearer " + tokPv3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("APROBADA"))
                .andExpect(jsonPath("$.idUsuarioValida").value(pv3Aprueba.toString()))
                .andExpect(jsonPath("$.motivoObservacion").value("Adjuntar hash SHA-256"));

        // Historial cronológico completo en auditoria_judicial (6 actuaciones)
        mockMvc.perform(get("/api/v1/solicitudes-cambio/" + idSol + "/actuaciones")
                        .header("Authorization", "Bearer " + tokPv3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$[0].accion").value("SOLICITUD_REGISTRADA"))
                .andExpect(jsonPath("$[1].accion").value("SOLICITUD_OBSERVADA"))
                .andExpect(jsonPath("$[2].accion").value("SOLICITUD_SUBSANADA"))
                .andExpect(jsonPath("$[3].accion").value("SOLICITUD_OBSERVADA"))
                .andExpect(jsonPath("$[4].accion").value("SOLICITUD_SUBSANADA"))
                .andExpect(jsonPath("$[5].accion").value("SOLICITUD_APROBADA"));

        // 6. En otra asociación: OBSERVADA -> RECHAZADA conserva motivoObservacion y libera índice
        BeneficiarioExpediente asoc2 = crearAsociacionActiva(pjOriginal);
        SolicitudCambioResponse s2 = solicitudService.solicitarRevocacionAsociacion(
                asoc2.getIdRelacion(), new SolicitarRevocacionAsociacionRequest("Solicitud 2"), pjOriginal, "10.0.0.1");
        solicitudService.observar(s2.idSolicitudCambio(), "Observación previa", pv1Observa, "10.0.0.2");

        mockMvc.perform(post("/api/v1/solicitudes-cambio/" + s2.idSolicitudCambio() + "/rechazar")
                        .header("Authorization", "Bearer " + tokPv1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"motivo\":\"Rechazo definitivo\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estadoSolicitud").value("RECHAZADA"))
                .andExpect(jsonPath("$.motivoObservacion").value("Observación previa"))
                .andExpect(jsonPath("$.motivoResolucion").value("Rechazo definitivo"));

        // Asociación sigue ACTIVA y terminal RECHAZADA no puede subsanarse ni reabrirse
        assertThat(asociacionRepository.findById(asoc2.getIdRelacion()).orElseThrow().getEstadoAsociacion())
                .isEqualTo(EstadoAsociacion.ACTIVO);
        mockMvc.perform(post("/api/v1/asociaciones/" + asoc2.getIdRelacion() + "/solicitudes-revocacion/" + s2.idSolicitudCambio() + "/subsanar")
                        .header("Authorization", "Bearer " + tokPj)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"respuesta\":\"No debe reabrirse\"}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    @Order(9)
    @DisplayName("09. Concurrencia, idempotencia y rollback real en PostgreSQL 16 durante subsanación")
    void concurrenciaIdempotenciaYRollbackEnSubsanacionPostgreSql16() throws Exception {
        UUID pj = UUID.randomUUID();
        UUID pv = UUID.randomUUID();
        BeneficiarioExpediente asoc = crearAsociacionActiva(pj);
        Long idRel = asoc.getIdRelacion();

        SolicitudCambioResponse creada = solicitudService.solicitarRevocacionAsociacion(
                idRel, new SolicitarRevocacionAsociacionRequest("Base"), pj, "10.0.0.1");
        solicitudService.observar(creada.idSolicitudCambio(), "Corregir dato", pv, "10.0.0.2");

        // 1. Dos subsanaciones concurrentes con distinto payload: exactamente 1 gana y 1 falla
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<SolicitudCambioResponse> ok = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> fail = Collections.synchronizedList(new ArrayList<>());

        Callable<Void> t1 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                ok.add(solicitudService.subsanarRevocacionAsociacion(
                        idRel, creada.idSolicitudCambio(),
                        new SubsanarRevocacionRequest("Subsanación A"),
                        pj, "10.0.0.10", Set.of("ASOCIACION_REVOCAR_SOLICITAR")));
            } catch (Throwable t) {
                fail.add(t);
            }
            return null;
        };
        Callable<Void> t2 = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                ok.add(solicitudService.subsanarRevocacionAsociacion(
                        idRel, creada.idSolicitudCambio(),
                        new SubsanarRevocacionRequest("Subsanación B"),
                        pj, "10.0.0.11", Set.of("ASOCIACION_REVOCAR_SOLICITAR")));
            } catch (Throwable t) {
                fail.add(t);
            }
            return null;
        };

        for (Future<Void> f : pool.invokeAll(List.of(t1, t2))) {
            f.get(10, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(ok).hasSize(1);
        assertThat(fail).hasSize(1);
        assertThat(fail.get(0)).isInstanceOf(EstadoInvalidoException.class);
        assertThat(ok.get(0).rondaRevision()).isEqualTo(2);

        // 2. Reintento idempotente con mismo payload ganador no duplica auditoría ni outbox
        String respuestaGanadora = ok.get(0).respuestaSubsanacion();
        SolicitudCambioResponse idempotente = solicitudService.subsanarRevocacionAsociacion(
                idRel, creada.idSolicitudCambio(),
                new SubsanarRevocacionRequest(respuestaGanadora),
                pj, "10.0.0.10", Set.of("ASOCIACION_REVOCAR_SOLICITAR"));
        assertThat(idempotente.rondaRevision()).isEqualTo(2);

        Integer subsanacionesAudit = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auditoria_judicial WHERE entidad='solicitud_cambio' AND id_entidad=? AND accion='SOLICITUD_SUBSANADA'",
                Integer.class, String.valueOf(creada.idSolicitudCambio()));
        Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_event WHERE agregado_tipo='solicitud_cambio' AND agregado_id=?",
                Integer.class, String.valueOf(creada.idSolicitudCambio()));
        assertThat(subsanacionesAudit).isEqualTo(1);
        assertThat(outboxCount).isZero();

        // 3. Rollback atómico real en PostgreSQL si falla la auditoría al subsanar otra solicitud
        BeneficiarioExpediente asocRb = crearAsociacionActiva(pj);
        SolicitudCambioResponse solRb = solicitudService.solicitarRevocacionAsociacion(
                asocRb.getIdRelacion(), new SolicitarRevocacionAsociacionRequest("Rollback subsanar"), pj, "10.0.0.1");
        solicitudService.observar(solRb.idSolicitudCambio(), "Obs rollback", pv, "10.0.0.2");

        // Hash inválido largo o violación en BD tras flush forzado mediante check constraint de hash en tabla
        jdbcTemplate.execute(
                "CREATE OR REPLACE FUNCTION fn_test_fail_subsanacion_audit() RETURNS TRIGGER AS $$ "
                + "BEGIN IF NEW.accion = 'SOLICITUD_SUBSANADA' AND NEW.id_entidad = '" + solRb.idSolicitudCambio() + "' "
                + "THEN RAISE EXCEPTION 'Fallo simulado de auditoría' USING ERRCODE = '23514'; END IF; RETURN NEW; END; $$ LANGUAGE plpgsql;");
        jdbcTemplate.execute(
                "CREATE TRIGGER trg_test_fail_subsanacion_audit BEFORE INSERT ON auditoria_judicial "
                + "FOR EACH ROW EXECUTE FUNCTION fn_test_fail_subsanacion_audit();");
        try {
            assertThatThrownBy(() -> solicitudService.subsanarRevocacionAsociacion(
                    asocRb.getIdRelacion(), solRb.idSolicitudCambio(),
                    new SubsanarRevocacionRequest("Texto que debe revertirse"),
                    pj, "10.0.0.20", Set.of("ASOCIACION_REVOCAR_SOLICITAR")))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS trg_test_fail_subsanacion_audit ON auditoria_judicial;");
            jdbcTemplate.execute("DROP FUNCTION IF EXISTS fn_test_fail_subsanacion_audit();");
        }

        SolicitudCambio trasRollback = solicitudRepository.findById(solRb.idSolicitudCambio()).orElseThrow();
        assertThat(trasRollback.getEstadoSolicitud()).isEqualTo(EstadoSolicitud.OBSERVADA);
        assertThat(trasRollback.getRondaRevision()).isEqualTo(1);
        assertThat(trasRollback.getRespuestaSubsanacion()).isNull();
    }
}

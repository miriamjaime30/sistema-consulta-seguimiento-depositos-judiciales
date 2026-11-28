package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ActualizarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;

import java.util.List;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.*;

/**
 * TASK-JUD-06-B / TASK-INT-06: Pruebas de integración reales contra PostgreSQL 16 (Testcontainers).
 * Valida la emisión transaccional de eventos Outbox V2 para el agregado Expediente:
 * - Atomicidad y rollback integral de transacciones
 * - Versionado monotónico (v1 -> v2 -> v3)
 * - Contrato ECST V2 y minimización de datos (Ley N° 29733)
 * - Operaciones NO-OP sin incremento de versión ni emisión de eventos
 * - Restricciones de unicidad uq_outbox_agregado_version_v2
 * - Control de concurrencia optimista mediante @Version (version_control)
 */
@Testcontainers
@SpringBootTest
@ActiveProfiles("postgres")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class ExpedienteOutboxV2RealIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("test_judicial_db")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass");

    @DynamicPropertySource
    static void configureDynamicProperties(DynamicPropertyRegistry registry) {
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
    private ExpedienteService expedienteService;

    @Autowired
    private ExpedienteRepository expedienteRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private static Long idExpedienteCompartido;
    private static String numeroExpedienteCompartido;
    private static String idTest8;
    private static String idComunTest9;
    private static final UUID USUARIO_TEST = UUID.randomUUID();
    private static final AtomicInteger SECUENCIAL_BASE = new AtomicInteger((int) (System.currentTimeMillis() % 800000) + 100000);

    private static String generarNumeroExpedienteUnico() {
        int sec = SECUENCIAL_BASE.incrementAndGet();
        return String.format("%06d-2024-0-AYAC-JR-CI-01", sec);
    }

    @Test
    @Order(1)
    @DisplayName("1. Registro genera exactamente un evento Outbox V2 con versionAgregado=1 y estado completo")
    void test01_registroGeneraExactamenteUnEventoV2ConVersion1() throws Exception {
        jdbcTemplate.update("DELETE FROM outbox_event WHERE agregado_tipo = 'expediente'");

        numeroExpedienteCompartido = generarNumeroExpedienteUnico();
        RegistrarExpedienteRequest req = new RegistrarExpedienteRequest(
            numeroExpedienteCompartido,
            2024,
            "AYAC",
            "JR",
            "CI",
            "01",
            "CIVIL - CONTRATOS",
            "Dr. GARCIA PAREDES",
            "Sra. LOPEZ MENDOZA"
        );

        ExpedienteResponse resp = expedienteService.registrar(req, USUARIO_TEST, "127.0.0.1");

        assertNotNull(resp);
        assertNotNull(resp.idExpediente());
        assertEquals(1L, resp.versionAgregado());
        assertEquals("EN_TRAMITE", resp.estado());
        idExpedienteCompartido = resp.idExpediente();

        // 1.1 Verificar persistencia en tabla expediente
        Expediente enBd = expedienteRepository.findById(idExpedienteCompartido).orElseThrow();
        assertEquals(1L, enBd.getVersionAgregado());
        assertEquals(0L, enBd.getVersionControl(), "version_control gestionado por Hibernate debe iniciar en 0");

        // 1.2 Verificar persistencia en tabla outbox_event
        List<Map<String, Object>> outboxRows = jdbcTemplate.queryForList(
            "SELECT id_evento, tipo_evento, agregado_tipo, agregado_id, aggregate_version, event_version, estado_publicacion, payload::text as payload_text " +
            "FROM outbox_event WHERE agregado_tipo = 'expediente' AND agregado_id = ?",
            String.valueOf(idExpedienteCompartido)
        );

        assertEquals(1, outboxRows.size(), "Debe existir exactamente 1 fila en outbox_event");
        Map<String, Object> outboxRow = outboxRows.get(0);
        assertEquals("EXPEDIENTE_REGISTRADO", outboxRow.get("tipo_evento"));
        assertEquals("expediente", outboxRow.get("agregado_tipo"));
        assertEquals(String.valueOf(idExpedienteCompartido), outboxRow.get("agregado_id"));
        assertEquals(1L, ((Number) outboxRow.get("aggregate_version")).longValue());
        assertEquals("2.0", outboxRow.get("event_version"));
        assertEquals("PENDIENTE", outboxRow.get("estado_publicacion"));

        // 1.3 Verificar contrato de payload y minimización de datos (Ley N° 29733)
        String payloadText = (String) outboxRow.get("payload_text");
        JsonNode json = objectMapper.readTree(payloadText);
        assertEquals(idExpedienteCompartido, json.get("expedienteId").asLong());
        assertEquals(numeroExpedienteCompartido, json.get("numeroExpediente").asText());
        assertEquals(2024, json.get("anio").asInt());
        assertEquals("AYAC", json.get("codigoDistritoJudicial").asText());
        assertEquals("JR", json.get("tipoOrgano").asText());
        assertEquals("CI", json.get("especialidad").asText());
        assertEquals("01", json.get("numeroJuzgado").asText());
        assertEquals("EN_TRAMITE", json.get("estado").asText());
        assertEquals("CIVIL - CONTRATOS", json.get("materia").asText());
        assertEquals(1L, json.get("versionAgregado").asLong());

        // Minimización estricta: NO debe incluir juez, secretario ni DNI
        assertFalse(json.has("juez"), "Payload ECST no debe incluir nombres de jueces");
        assertFalse(json.has("secretario"), "Payload ECST no debe incluir nombres de secretarios");
        assertFalse(json.has("dni"), "Payload ECST no debe incluir datos de justiciables");
    }

    @Test
    @Order(2)
    @DisplayName("2. Actualización sustantiva genera evento Outbox V2 con version incrementada a 2")
    void test02_actualizacionSustantivaGeneraEventoV2ConVersionIncrementada() throws Exception {
        assertNotNull(idExpedienteCompartido, "Debe existir expediente creado en test 1");

        ActualizarExpedienteRequest updateReq = new ActualizarExpedienteRequest("EN_EJECUCION", null, null, null);
        ExpedienteResponse resp = expedienteService.actualizar(idExpedienteCompartido, updateReq, USUARIO_TEST, "127.0.0.1");

        assertEquals("EN_EJECUCION", resp.estado());
        assertEquals(2L, resp.versionAgregado());

        // 2.1 Verificar tabla expediente
        Expediente enBd = expedienteRepository.findById(idExpedienteCompartido).orElseThrow();
        assertEquals(2L, enBd.getVersionAgregado());
        assertEquals(1L, enBd.getVersionControl(), "version_control de Hibernate debe haber incrementado a 1");

        // 2.2 Verificar tabla outbox_event (ahora hay 2 eventos para este agregado)
        List<Map<String, Object>> outboxRows = jdbcTemplate.queryForList(
            "SELECT tipo_evento, aggregate_version, event_version, payload::text as payload_text " +
            "FROM outbox_event WHERE agregado_tipo = 'expediente' AND agregado_id = ? " +
            "ORDER BY aggregate_version ASC",
            String.valueOf(idExpedienteCompartido)
        );

        assertEquals(2, outboxRows.size());
        Map<String, Object> segundoEvento = outboxRows.get(1);
        assertEquals("EXPEDIENTE_ACTUALIZADO", segundoEvento.get("tipo_evento"));
        assertEquals(2L, ((Number) segundoEvento.get("aggregate_version")).longValue());
        assertEquals("2.0", segundoEvento.get("event_version"));

        JsonNode json = objectMapper.readTree((String) segundoEvento.get("payload_text"));
        assertEquals("EN_EJECUCION", json.get("estado").asText());
        assertEquals(2L, json.get("versionAgregado").asLong());
        assertFalse(json.has("juez"));
        assertFalse(json.has("secretario"));
    }

    @Test
    @Order(3)
    @DisplayName("3. Dos actualizaciones sustantivas consecutivas generan versiones monotónicas 2 y 3")
    void test03_dosActualizacionesConsecutivasGeneranVersionesMonotonicas() {
        assertNotNull(idExpedienteCompartido);

        ActualizarExpedienteRequest updateReq = new ActualizarExpedienteRequest(null, "CIVIL - INDEMNIZACION", null, null);
        ExpedienteResponse resp = expedienteService.actualizar(idExpedienteCompartido, updateReq, USUARIO_TEST, "127.0.0.1");

        assertEquals(3L, resp.versionAgregado());
        assertEquals("CIVIL - INDEMNIZACION", resp.materia());

        List<Long> versiones = jdbcTemplate.queryForList(
            "SELECT aggregate_version FROM outbox_event WHERE agregado_tipo = 'expediente' AND agregado_id = ? ORDER BY aggregate_version ASC",
            Long.class,
            String.valueOf(idExpedienteCompartido)
        );

        assertThat(versiones).containsExactly(1L, 2L, 3L);
    }

    @Test
    @Order(4)
    @DisplayName("4. Actualización sin cambios efectivos (NO-OP) NO genera evento ni incrementa version")
    void test04_actualizacionSinCambiosNoGeneraEventoNiIncrementaVersion() {
        assertNotNull(idExpedienteCompartido);

        int conteoAntes = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM outbox_event WHERE agregado_tipo = 'expediente' AND agregado_id = ?",
            Integer.class,
            String.valueOf(idExpedienteCompartido)
        );
        assertEquals(3, conteoAntes);

        // Enviar exactamente los mismos valores actuales
        ActualizarExpedienteRequest noOpReq = new ActualizarExpedienteRequest("EN_EJECUCION", "CIVIL - INDEMNIZACION", "Dr. GARCIA PAREDES", "Sra. LOPEZ MENDOZA");
        ExpedienteResponse resp = expedienteService.actualizar(idExpedienteCompartido, noOpReq, USUARIO_TEST, "127.0.0.1");

        assertEquals(3L, resp.versionAgregado());

        int conteoDespues = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM outbox_event WHERE agregado_tipo = 'expediente' AND agregado_id = ?",
            Integer.class,
            String.valueOf(idExpedienteCompartido)
        );
        assertEquals(conteoAntes, conteoDespues, "El conteo de eventos outbox no debe cambiar ante una operación NO-OP");

        Expediente exp = expedienteRepository.findById(idExpedienteCompartido).orElseThrow();
        assertEquals(3L, exp.getVersionAgregado());
        assertEquals(2L, exp.getVersionControl());
    }

    @Test
    @Order(5)
    @DisplayName("5. Fallo en inserción Outbox revierte el registro del expediente (Rollback Atómico)")
    void test05_falloEnInsercionOutboxRevierteRegistroExpediente() {
        // Obtenemos el próximo ID exacto que asignará la secuencia y reposicionamos la secuencia
        Long nextId = jdbcTemplate.queryForObject("SELECT nextval('expediente_id_expediente_seq')", Long.class);
        jdbcTemplate.queryForObject("SELECT setval('expediente_id_expediente_seq', ? - 1)", Long.class, nextId);

        // Pre-insertamos deliberadamente un evento Outbox V2 para ese ID y versión 1
        // para forzar una colisión contra uq_outbox_agregado_version_v2
        jdbcTemplate.update(
            "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, aggregate_version, event_version, estado_publicacion, correlation_id, proximo_intento_en) " +
            "VALUES (gen_random_uuid(), 'EXPEDIENTE_REGISTRADO', 'expediente', ?, '{\"v\":1}'::jsonb, 1, '2.0', 'PENDIENTE', gen_random_uuid(), CURRENT_TIMESTAMP)",
            String.valueOf(nextId)
        );

        String numeroExpedienteFalla = generarNumeroExpedienteUnico();
        RegistrarExpedienteRequest req = new RegistrarExpedienteRequest(
            numeroExpedienteFalla, 2024, "AYAC", "JR", "CI", "01", "CIVIL", null, null);

        // Intentar registrar debe fallar por colisión de unicidad outbox V2
        assertThatThrownBy(() -> expedienteService.registrar(req, USUARIO_TEST, "127.0.0.1"))
            .isInstanceOf(DataIntegrityViolationException.class);

        // Demostrar atomicidad: El expediente no debe existir en la base de datos
        Optional<Expediente> expFallido = expedienteRepository.findByNumeroExpediente(numeroExpedienteFalla);
        assertTrue(expFallido.isEmpty(), "El expediente no debe persistirse si falla la inserción en Outbox");
    }

    @Test
    @Order(6)
    @DisplayName("6. Fallo en inserción Outbox revierte la actualización del expediente (Rollback Atómico)")
    void test06_falloEnInsercionOutboxRevierteActualizacion() {
        String numExp = generarNumeroExpedienteUnico();
        RegistrarExpedienteRequest req = new RegistrarExpedienteRequest(
            numExp, 2024, "AYAC", "JR", "CI", "01", "CIVIL", null, null);
        ExpedienteResponse creado = expedienteService.registrar(req, USUARIO_TEST, "127.0.0.1");

        Long idExp = creado.idExpediente();
        assertEquals(1L, creado.versionAgregado());

        // Pre-insertar versión 2 en Outbox para ese expediente
        jdbcTemplate.update(
            "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, aggregate_version, event_version, estado_publicacion, correlation_id, proximo_intento_en) " +
            "VALUES (gen_random_uuid(), 'EXPEDIENTE_ACTUALIZADO', 'expediente', ?, '{\"v\":2}'::jsonb, 2, '2.0', 'PENDIENTE', gen_random_uuid(), CURRENT_TIMESTAMP)",
            String.valueOf(idExp)
        );

        // Actualización sustantiva que intentará insertar versión 2 en Outbox
        ActualizarExpedienteRequest updateReq = new ActualizarExpedienteRequest("EN_EJECUCION", null, null, null);

        assertThatThrownBy(() -> expedienteService.actualizar(idExp, updateReq, USUARIO_TEST, "127.0.0.1"))
            .isInstanceOf(DataIntegrityViolationException.class);

        // Verificar que el expediente en BD no mutó (conserva estado original y version 1)
        Expediente expEnBd = expedienteRepository.findById(idExp).orElseThrow();
        assertEquals("EN_TRAMITE", expEnBd.getEstado(), "El estado debe permanecer sin cambios tras rollback");
        assertEquals(1L, expEnBd.getVersionAgregado(), "version_agregado debe permanecer en 1 tras rollback");
        assertEquals(0L, expEnBd.getVersionControl(), "version_control debe permanecer en 0 tras rollback");
    }

    @Test
    @Order(7)
    @DisplayName("7. Actualización concurrente incompatible genera conflicto optimista y revierte sin eventos huérfanos")
    void test07_actualizacionConcurrenteOptimistaNoDejaEventoHuerfano() {
        String numExp = generarNumeroExpedienteUnico();
        RegistrarExpedienteRequest req = new RegistrarExpedienteRequest(
            numExp, 2024, "AYAC", "JR", "CI", "01", "CIVIL", null, null);
        ExpedienteResponse creado = expedienteService.registrar(req, USUARIO_TEST, "127.0.0.1");
        Long idExp = creado.idExpediente();

        // Cargar entidad en memoria con version_control = 0
        Expediente entidadDesfasada = expedienteRepository.findById(idExp).orElseThrow();

        // Simular que otra transacción actualizó version_control concurrentemente en BD
        jdbcTemplate.update("UPDATE expediente SET version_control = version_control + 1 WHERE id_expediente = ?", idExp);

        // Modificar entidad desfasada e intentar persistir con version_control obsoleto
        entidadDesfasada.setEstado("EN_EJECUCION");
        assertThatThrownBy(() -> expedienteRepository.saveAndFlush(entidadDesfasada))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        // Confirmar que no se generó ningún evento huérfano con version_agregado = 2
        Integer eventosV2 = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM outbox_event WHERE agregado_tipo = 'expediente' AND agregado_id = ? AND aggregate_version = 2",
            Integer.class,
            String.valueOf(idExp)
        );
        assertEquals(0, eventosV2, "No debe existir evento huérfano de versión no confirmada");
    }

    @Test
    @Order(8)
    @DisplayName("8. Restricción única uq_outbox_agregado_version_v2 rechaza duplicados de agregado expediente")
    void test08_unicidadOutboxV2Expediente() {
        idTest8 = String.valueOf(System.currentTimeMillis() % 1000000 + 8000000);

        // Primer INSERT v2 -> Éxito
        jdbcTemplate.update(
            "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, aggregate_version, event_version, estado_publicacion, correlation_id, proximo_intento_en) " +
            "VALUES (gen_random_uuid(), 'EXPEDIENTE_REGISTRADO', 'expediente', ?, '{\"v\":1}'::jsonb, 1, '2.0', 'PENDIENTE', gen_random_uuid(), CURRENT_TIMESTAMP)",
            idTest8
        );

        // Segundo INSERT v2 idéntico -> Debe violar restricción uq_outbox_agregado_version_v2 (SQLSTATE 23505)
        assertThatThrownBy(() -> jdbcTemplate.update(
            "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, aggregate_version, event_version, estado_publicacion, correlation_id, proximo_intento_en) " +
            "VALUES (gen_random_uuid(), 'EXPEDIENTE_REGISTRADO', 'expediente', ?, '{\"v\":\"1_dup\"}'::jsonb, 1, '2.0', 'PENDIENTE', gen_random_uuid(), CURRENT_TIMESTAMP)",
            idTest8
        ))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("uq_outbox_agregado_version_v2");
    }

    @Test
    @Order(9)
    @DisplayName("9. Compatibilidad: coexisten eventos V2 de expediente, deposito_judicial y solicitud_cambio")
    void test09_compatibilidadEventosV2DepositosYSolicitudes() {
        idComunTest9 = String.valueOf(System.currentTimeMillis() % 1000000 + 7000000);

        // Insertar v2 de deposito_judicial con aggregate_version = 1
        jdbcTemplate.update(
            "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, aggregate_version, event_version, estado_publicacion, correlation_id, proximo_intento_en) " +
            "VALUES (gen_random_uuid(), 'DEPOSITO_VERSIONADO', 'deposito_judicial', ?, '{\"v\":1}'::jsonb, 1, '2.0', 'PENDIENTE', gen_random_uuid(), CURRENT_TIMESTAMP)",
            idComunTest9
        );

        // Insertar v2 de solicitud_cambio con aggregate_version = 1
        jdbcTemplate.update(
            "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, aggregate_version, event_version, estado_publicacion, correlation_id, proximo_intento_en) " +
            "VALUES (gen_random_uuid(), 'SOLICITUD_APROBADA', 'solicitud_cambio', ?, '{\"v\":1}'::jsonb, 1, '2.0', 'PENDIENTE', gen_random_uuid(), CURRENT_TIMESTAMP)",
            idComunTest9
        );

        // Insertar v2 de expediente con aggregate_version = 1
        jdbcTemplate.update(
            "INSERT INTO outbox_event (id_evento, tipo_evento, agregado_tipo, agregado_id, payload, aggregate_version, event_version, estado_publicacion, correlation_id, proximo_intento_en) " +
            "VALUES (gen_random_uuid(), 'EXPEDIENTE_REGISTRADO', 'expediente', ?, '{\"v\":1}'::jsonb, 1, '2.0', 'PENDIENTE', gen_random_uuid(), CURRENT_TIMESTAMP)",
            idComunTest9
        );

        Integer total = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM outbox_event WHERE agregado_id = ? AND aggregate_version = 1 AND event_version = '2.0'",
            Integer.class,
            idComunTest9
        );
        assertEquals(3, total, "Deben coexistir 3 eventos V2 de tipos de agregado distintos con el mismo agregado_id y version");
    }

    @Test
    @Order(10)
    @DisplayName("10. No se generan eventos V1 para el agregado Expediente y limpieza de outbox de prueba")
    void test10_noSeGeneranEventosV1NuevosParaExpediente() {
        Integer eventosV1 = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM outbox_event WHERE agregado_tipo = 'expediente' AND event_version = '1.0'",
            Integer.class
        );
        assertEquals(0, eventosV1, "No debe existir ningún evento V1 para el agregado expediente");

        // Limpieza de eventos outbox creados durante las pruebas para garantizar aislamiento total
        jdbcTemplate.update("DELETE FROM outbox_event WHERE agregado_tipo = 'expediente'");
        if (idComunTest9 != null) {
            jdbcTemplate.update("DELETE FROM outbox_event WHERE agregado_id = ?", idComunTest9);
        }
        if (idTest8 != null) {
            jdbcTemplate.update("DELETE FROM outbox_event WHERE agregado_id = ?", idTest8);
        }
    }
}

package pe.gob.pj.ayacucho.judicial.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.security.JwtTokenValidator;
import pe.gob.pj.ayacucho.judicial.shared.exception.SolicitudDuplicadaException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * TASK-UX-03E: verificación en PostgreSQL 16 REAL (Testcontainers, base exclusiva y desechable) de las garantías de
 * TASK-UX-03C sobre el número de depósito.
 *
 * <ul>
 *   <li>D1: exclusión mutua por {@code pg_advisory_xact_lock} entre registro y aprobación de altas. Las carreras se
 *       fuerzan de forma determinista: un hilo se detiene DENTRO de la ventana comprobación → inserción (después de
 *       consultar si el depósito existe y antes de insertar), con el bloqueo tomado, y la prueba comprueba en
 *       {@code pg_locks}/{@code pg_stat_activity} que el otro camino espera exactamente la misma clave.</li>
 *   <li>D2: unicidad sin distinguir mayúsculas ni espacios externos, con la consulta derivada
 *       {@code existsByNumeroDepositoIgnoreCase} y la consulta nativa {@code existeAltaDepositoAbiertaConNumero}
 *       ejecutadas contra PostgreSQL, aunque la restricción UNIQUE de la base distinga mayúsculas.</li>
 * </ul>
 *
 * <p>Aislamiento: la base es la del contenedor dinámico (nunca el perfil {@code 127.0.0.1:5433}); RabbitMQ y JWKS
 * se redirigen a un puerto donde no escucha nada para que el contexto no pueda conectarse a brokers persistentes
 * del equipo. Las «solicitudes heredadas» (números en minúsculas o dos altas abiertas con el mismo número) se crean
 * con SQL de prueba porque la captura actual ya no permite crearlas; representan datos anteriores a TASK-UX-03C.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("postgres")
@Import(SolicitudCambioUnicidadNumeroDepositoPostgresIntegrationTest.VentanaCarreraConfig.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("TASK-UX-03E: unicidad y exclusión mutua del número de depósito en PostgreSQL 16 real")
class SolicitudCambioUnicidadNumeroDepositoPostgresIntegrationTest {

    private static final String NOMBRE_BD = "judicial_ux03e_test";
    /** Prefijo de la clave del bloqueo transaccional definido por SolicitudCambioService (TASK-UX-03C, D1). */
    private static final String PREFIJO_CLAVE = "scs:deposito:numero:";

    private static final UUID REGISTRADOR = UUID.fromString("31111111-1111-4111-8111-111111111111");
    private static final UUID VALIDADOR_1 = UUID.fromString("36666666-6666-4666-8666-666666666666");
    private static final UUID VALIDADOR_2 = UUID.fromString("37777777-7777-4777-8777-777777777777");
    private static final Set<String> AUT_REGISTRAR = Set.of("DEPOSITO_REGISTRAR");
    private static final Set<String> AUT_VALIDAR = Set.of("DEPOSITO_VALIDAR");

    /**
     * Pausa un hilo concreto justo DESPUÉS de que {@code existsByNumeroDepositoIgnoreCase} devuelva su resultado.
     * Tanto el registro como la aprobación de altas llaman a esa consulta inmediatamente después de tomar el bloqueo
     * por número y antes de insertar, así que el hilo queda detenido dentro de la ventana comprobación → inserción,
     * con su transacción abierta y el bloqueo concedido.
     */
    static final class Pausa {
        final String hilo;
        final CountDownLatch enVentana = new CountDownLatch(1);
        final CountDownLatch continuar = new CountDownLatch(1);

        Pausa(String hilo) {
            this.hilo = hilo;
        }
    }

    private static final AtomicReference<Pausa> PAUSA = new AtomicReference<>();

    @TestConfiguration
    static class VentanaCarreraConfig {
        @Bean
        static BeanPostProcessor ventanaCarreraDepositoPostProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (!(bean instanceof DepositoJudicialRepository target)) {
                        return bean;
                    }
                    return Proxy.newProxyInstance(
                            DepositoJudicialRepository.class.getClassLoader(),
                            new Class<?>[]{DepositoJudicialRepository.class},
                            (proxy, method, args) -> {
                                Object resultado;
                                try {
                                    resultado = method.invoke(target, args);
                                } catch (InvocationTargetException ex) {
                                    throw ex.getTargetException();
                                }
                                if ("existsByNumeroDepositoIgnoreCase".equals(method.getName())) {
                                    Pausa pausa = PAUSA.get();
                                    if (pausa != null && pausa.hilo.equals(Thread.currentThread().getName())) {
                                        pausa.enVentana.countDown();
                                        if (!pausa.continuar.await(30, TimeUnit.SECONDS)) {
                                            throw new IllegalStateException("La prueba no liberó la ventana de carrera");
                                        }
                                    }
                                }
                                return resultado;
                            });
                }
            };
        }
    }

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName(NOMBRE_BD)
            .withUsername("judicial_admin")
            .withPassword("ux03e-solo-prueba-desechable");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        prepareRuntimeRole();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        // Aislamiento: el perfil "postgres" apunta RabbitMQ a 127.0.0.1:5672, puerto en el que puede haber un broker
        // persistente del proyecto, y los @RabbitListener arrancan siempre. Se redirige a un puerto sin servicio.
        registry.add("spring.rabbitmq.host", () -> "127.0.0.1");
        registry.add("spring.rabbitmq.port", () -> "1");
        registry.add("spring.rabbitmq.listener.simple.auto-startup", () -> "false");
        registry.add("spring.rabbitmq.listener.direct.auto-startup", () -> "false");
        registry.add("security.jwt.jwks-uri", () -> "http://127.0.0.1:1/.well-known/jwks.json");
        registry.add("app.outbox.publisher.enabled", () -> "false");
        registry.add("app.outbox.sweeper.enabled", () -> "false");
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

    @Autowired private SolicitudCambioService solicitudService;
    @Autowired private SolicitudCambioRepository solicitudRepository;
    @Autowired private DepositoJudicialRepository depositoRepository;
    @Autowired private ExpedienteRepository expedienteRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private Environment environment;

    @MockBean
    private JwtTokenValidator tokenValidator;

    private static Long expedienteId;
    /** Solicitud de alta registrada por la vía normal; su JSON canónico sirve de plantilla para las heredadas. */
    private static Long plantillaId;

    @BeforeEach
    void prepararBase() {
        PAUSA.set(null);
        if (expedienteId == null) {
            Expediente expediente = expedienteRepository.save(Expediente.builder()
                    .numeroExpediente("00950-2026-0-AYAC-JR-FA-01")
                    .anio(2026)
                    .codigoDistritoJudicial("AYAC")
                    .tipoOrgano("JR")
                    .especialidad("FA")
                    .numeroJuzgado("01")
                    .estado("EN_TRAMITE")
                    .materia("ALIMENTOS")
                    .build());
            expedienteId = expediente.getIdExpediente();
            plantillaId = registrar("DEP-UX03E-PLANTILLA").idSolicitudCambio();
        }
    }

    @AfterEach
    void liberarPausas() {
        Pausa pausa = PAUSA.getAndSet(null);
        if (pausa != null) {
            pausa.continuar.countDown();
        }
    }

    // ── Aislamiento ─────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(0)
    @DisplayName("00. Aislamiento: PostgreSQL 16 del contenedor dinámico, no el perfil :5433, y RabbitMQ sin servicio")
    void aislamientoVerificado() {
        assertThat(postgres.isRunning()).isTrue();
        String url = environment.getProperty("spring.datasource.url");
        assertThat(url).isEqualTo(postgres.getJdbcUrl()).doesNotContain(":5433/").contains("/" + NOMBRE_BD);
        assertThat(postgres.getMappedPort(5432)).isNotEqualTo(5433);
        assertThat(environment.getProperty("spring.rabbitmq.port")).isEqualTo("1");

        String baseActual = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        Integer version = jdbcTemplate.queryForObject("SELECT current_setting('server_version_num')::int", Integer.class);
        assertThat(baseActual).isEqualTo(NOMBRE_BD);
        assertThat(version).isBetween(160000, 169999);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = FALSE", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = TRUE AND version IS NOT NULL",
                Integer.class)).isEqualTo(13);

        System.out.printf("[UX-03E] contenedor=%s imagen=%s puertoMapeado=%d url=%s base=%s server_version_num=%d%n",
                postgres.getContainerId(), postgres.getDockerImageName(), postgres.getMappedPort(5432),
                url, baseActual, version);
    }

    // ── D1: exclusión mutua ─────────────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("D1-A. Dos registros del mismo número: el segundo espera el bloqueo del primero (detenido entre comprobación e inserción) y se rechaza")
    void d1aRegistrosConcurrentesDeterministas() throws Exception {
        String numero = "DEP-UX03E-D1A";
        Pausa pausa = new Pausa("ux03e-registro-1");
        PAUSA.set(pausa);

        FutureTask<SolicitudCambioResponse> registro1 = enHilo("ux03e-registro-1", () -> registrar(numero));
        assertThat(pausa.enVentana.await(15, TimeUnit.SECONDS)).as("registro 1 dentro de la ventana").isTrue();
        assertThat(bloqueos(numero, true)).as("registro 1 tiene concedido el bloqueo").isEqualTo(1);
        assertThat(estadoTitular(numero)).isEqualTo("idle in transaction");

        FutureTask<SolicitudCambioResponse> registro2 = enHilo("ux03e-registro-2", () -> registrar(numero));
        esperar(() -> bloqueos(numero, false) == 1, "registro 2 esperando el bloqueo del número");
        assertThat(eventoEsperaDelQueEspera(numero)).isEqualTo("Lock/advisory");
        Thread.sleep(300);
        assertThat(registro2.isDone()).as("registro 2 sigue bloqueado mientras el 1 no confirma").isFalse();
        System.out.printf("[UX-03E] D1-A clave=%s concedidos=%d en_espera=%d%n",
                PREFIJO_CLAVE + numero, bloqueos(numero, true), bloqueos(numero, false));

        pausa.continuar.countDown();
        Object r1 = resultado(registro1);
        Object r2 = resultado(registro2);

        assertThat(r1).isInstanceOf(SolicitudCambioResponse.class);
        assertThat(((SolicitudCambioResponse) r1).estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(r2).isInstanceOf(SolicitudDuplicadaException.class);
        assertThat(((Throwable) r2).getMessage()).contains("solicitud de alta abierta");

        assertThat(altasConNumero(numero)).isEqualTo(1);
        assertThat(altasAbiertasConNumero(numero)).isEqualTo(1);
        assertThat(depositosConNumero(numero)).isZero();
        assertThat(totalBloqueosAsesores()).as("los bloqueos se liberan al terminar las transacciones").isZero();
    }

    @Test
    @Order(2)
    @DisplayName("D1-A. Registros simultáneos (barrera) en 8 rondas: en cada número solo queda una alta")
    void d1aRegistrosSimultaneosConBarrera() throws Exception {
        for (int ronda = 1; ronda <= 8; ronda++) {
            String numero = "DEP-UX03E-BAR-" + ronda;
            CyclicBarrier barrera = new CyclicBarrier(2);
            Callable<SolicitudCambioResponse> tarea = () -> {
                barrera.await(10, TimeUnit.SECONDS);
                return registrar(numero);
            };
            FutureTask<SolicitudCambioResponse> a = enHilo("ux03e-bar-a-" + ronda, tarea);
            FutureTask<SolicitudCambioResponse> b = enHilo("ux03e-bar-b-" + ronda, tarea);
            List<Object> resultados = List.of(resultado(a), resultado(b));

            assertThat(resultados).filteredOn(SolicitudCambioResponse.class::isInstance).hasSize(1);
            assertThat(resultados).filteredOn(SolicitudDuplicadaException.class::isInstance).hasSize(1);
            assertThat(altasConNumero(numero)).as("ronda %d", ronda).isEqualTo(1);
        }
        assertThat(totalBloqueosAsesores()).isZero();
    }

    @Test
    @Order(3)
    @DisplayName("D1-B. Aprobación con el bloqueo tomado: un registro del mismo número espera la misma clave y, tras el commit, se rechaza")
    void d1bRegistroEsperaAAprobacion() throws Exception {
        String numero = "DEP-UX03E-D1B";
        long solicitudId = registrar(numero).idSolicitudCambio();

        Pausa pausa = new Pausa("ux03e-aprobacion");
        PAUSA.set(pausa);
        FutureTask<SolicitudCambioResponse> aprobacion = enHilo("ux03e-aprobacion", () -> aprobar(solicitudId, VALIDADOR_1));
        assertThat(pausa.enVentana.await(15, TimeUnit.SECONDS)).as("aprobación dentro de la ventana").isTrue();
        assertThat(bloqueos(numero, true)).as("la aprobación tiene concedido el bloqueo del número").isEqualTo(1);

        FutureTask<SolicitudCambioResponse> registro = enHilo("ux03e-registro", () -> registrar(numero));
        esperar(() -> bloqueos(numero, false) == 1, "registro esperando la clave tomada por la aprobación");
        assertThat(eventoEsperaDelQueEspera(numero)).isEqualTo("Lock/advisory");
        Thread.sleep(300);
        assertThat(registro.isDone()).isFalse();
        assertThat(depositosConNumero(numero)).as("el depósito aún no es visible fuera de la aprobación").isZero();

        pausa.continuar.countDown();
        Object rAprobacion = resultado(aprobacion);
        Object rRegistro = resultado(registro);

        assertThat(rAprobacion).isInstanceOf(SolicitudCambioResponse.class);
        assertThat(((SolicitudCambioResponse) rAprobacion).estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);
        assertThat(rRegistro).isInstanceOf(SolicitudDuplicadaException.class);
        assertThat(((Throwable) rRegistro).getMessage()).contains("depósito registrado");

        assertThat(depositosConNumero(numero)).isEqualTo(1);
        assertThat(altasConNumero(numero)).isEqualTo(1);
        assertThat(altasAbiertasConNumero(numero)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT estado_solicitud FROM solicitud_cambio WHERE id_solicitud_cambio = ?", String.class, solicitudId))
                .isEqualTo("APROBADA");
        assertThat(totalBloqueosAsesores()).isZero();
    }

    @Test
    @Order(4)
    @DisplayName("D1-B. Registro con el bloqueo tomado: la aprobación de otra alta del mismo número espera la misma clave")
    void d1bAprobacionEsperaARegistro() throws Exception {
        String numero = "DEP-UX03E-D1B2";
        long pendienteId = registrar(numero).idSolicitudCambio();

        Pausa pausa = new Pausa("ux03e-registro");
        PAUSA.set(pausa);
        FutureTask<SolicitudCambioResponse> registro = enHilo("ux03e-registro", () -> registrar(numero));
        assertThat(pausa.enVentana.await(15, TimeUnit.SECONDS)).as("registro dentro de la ventana").isTrue();

        FutureTask<SolicitudCambioResponse> aprobacion = enHilo("ux03e-aprobacion", () -> aprobar(pendienteId, VALIDADOR_1));
        esperar(() -> bloqueos(numero, false) == 1, "aprobación esperando la clave tomada por el registro");
        assertThat(eventoEsperaDelQueEspera(numero)).isEqualTo("Lock/advisory");
        Thread.sleep(300);
        assertThat(aprobacion.isDone()).isFalse();

        pausa.continuar.countDown();
        Object rRegistro = resultado(registro);
        Object rAprobacion = resultado(aprobacion);

        assertThat(rRegistro).isInstanceOf(SolicitudDuplicadaException.class);
        assertThat(((Throwable) rRegistro).getMessage()).contains("solicitud de alta abierta");
        assertThat(rAprobacion).isInstanceOf(SolicitudCambioResponse.class);
        assertThat(((SolicitudCambioResponse) rAprobacion).estadoSolicitud()).isEqualTo(EstadoSolicitud.APROBADA);

        assertThat(depositosConNumero(numero)).isEqualTo(1);
        assertThat(altasConNumero(numero)).isEqualTo(1);
        assertThat(altasAbiertasConNumero(numero)).isZero();
        assertThat(totalBloqueosAsesores()).isZero();
    }

    @Test
    @Order(5)
    @DisplayName("D1-C. Bloqueo retenido por una transacción (TransactionTemplate): el registro espera y se libera solo con el commit")
    void d1cBloqueoRetenidoHastaCommit() throws Exception {
        String numero = "DEP-UX03E-D1C";
        CountDownLatch bloqueoTomado = new CountDownLatch(1);
        CountDownLatch terminar = new CountDownLatch(1);

        FutureTask<Void> titular = enHilo("ux03e-tx-titular", () -> {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                solicitudRepository.bloquearClaveTransaccional(PREFIJO_CLAVE + numero);
                altaHeredada(numero, "PENDIENTE");
                bloqueoTomado.countDown();
                aguardar(terminar);
            });
            return null;
        });
        assertThat(bloqueoTomado.await(15, TimeUnit.SECONDS)).isTrue();
        assertThat(bloqueos(numero, true)).isEqualTo(1);
        assertThat(estadoTitular(numero)).as("el bloqueo pertenece a una transacción abierta").isEqualTo("idle in transaction");

        FutureTask<SolicitudCambioResponse> registro = enHilo("ux03e-registro", () -> registrar(numero));
        esperar(() -> bloqueos(numero, false) == 1, "registro esperando el bloqueo de la transacción titular");
        Thread.sleep(500);
        assertThat(registro.isDone()).as("el registro no avanza mientras la transacción titular siga abierta").isFalse();
        assertThat(altasConNumero(numero)).as("lo insertado por la titular aún no es visible").isZero();

        terminar.countDown();
        resultado(titular);
        Object rRegistro = resultado(registro);

        assertThat(rRegistro).isInstanceOf(SolicitudDuplicadaException.class);
        assertThat(((Throwable) rRegistro).getMessage()).contains("solicitud de alta abierta");
        assertThat(altasConNumero(numero)).isEqualTo(1);
        assertThat(totalBloqueosAsesores()).as("commit libera el bloqueo").isZero();
    }

    @Test
    @Order(6)
    @DisplayName("D1-C. El rollback de la transacción titular también libera el bloqueo y el registro continúa")
    void d1cBloqueoLiberadoConRollback() throws Exception {
        String numero = "DEP-UX03E-D1C-RB";
        CountDownLatch bloqueoTomado = new CountDownLatch(1);
        CountDownLatch terminar = new CountDownLatch(1);

        FutureTask<Void> titular = enHilo("ux03e-tx-titular-rb", () -> {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                solicitudRepository.bloquearClaveTransaccional(PREFIJO_CLAVE + numero);
                altaHeredada(numero, "PENDIENTE");
                status.setRollbackOnly();
                bloqueoTomado.countDown();
                aguardar(terminar);
            });
            return null;
        });
        assertThat(bloqueoTomado.await(15, TimeUnit.SECONDS)).isTrue();

        FutureTask<SolicitudCambioResponse> registro = enHilo("ux03e-registro-rb", () -> registrar(numero));
        esperar(() -> bloqueos(numero, false) == 1, "registro esperando el bloqueo");
        Thread.sleep(300);
        assertThat(registro.isDone()).isFalse();

        terminar.countDown();
        resultado(titular);
        Object rRegistro = resultado(registro);

        assertThat(rRegistro).isInstanceOf(SolicitudCambioResponse.class);
        assertThat(((SolicitudCambioResponse) rRegistro).estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(altasConNumero(numero)).as("solo la del registro: lo de la titular se revirtió").isEqualTo(1);
        assertThat(totalBloqueosAsesores()).isZero();
    }

    // ── D2: unicidad y normalización ────────────────────────────────────────────────────────────────────────────

    @Test
    @Order(7)
    @DisplayName("D2. Consulta derivada existsByNumeroDepositoIgnoreCase en PostgreSQL")
    void d2ConsultaDerivada() {
        depositoHeredado("DEP-UX03E-DER");
        depositoHeredado("dep-ux03e-dermin");

        assertThat(depositoRepository.existsByNumeroDepositoIgnoreCase("DEP-UX03E-DER")).isTrue();
        assertThat(depositoRepository.existsByNumeroDepositoIgnoreCase("dep-ux03e-der")).isTrue();
        assertThat(depositoRepository.existsByNumeroDepositoIgnoreCase("Dep-Ux03e-Der")).isTrue();
        assertThat(depositoRepository.existsByNumeroDepositoIgnoreCase("DEP-UX03E-DERMIN")).isTrue();
        assertThat(depositoRepository.existsByNumeroDepositoIgnoreCase("DEP-UX03E-DE")).isFalse();
        // La consulta no recorta espacios: el servicio recorta el número antes de consultarla (ver d2EspaciosExternos).
        assertThat(depositoRepository.existsByNumeroDepositoIgnoreCase(" DEP-UX03E-DER ")).isFalse();
    }

    @Test
    @Order(8)
    @DisplayName("D2. Consulta nativa de altas abiertas (upper sobre JSONB) en PostgreSQL")
    void d2ConsultaNativa() {
        altaHeredada("DEP-UX03E-NAT", "PENDIENTE");
        altaHeredada("dep-ux03e-natmin", "PENDIENTE");

        assertThat(solicitudRepository.existeAltaDepositoAbiertaConNumero("DEP-UX03E-NAT")).isTrue();
        assertThat(solicitudRepository.existeAltaDepositoAbiertaConNumero("dep-ux03e-nat")).isTrue();
        assertThat(solicitudRepository.existeAltaDepositoAbiertaConNumero("Dep-Ux03e-Nat")).isTrue();
        assertThat(solicitudRepository.existeAltaDepositoAbiertaConNumero("DEP-UX03E-NATMIN")).isTrue();
        assertThat(solicitudRepository.existeAltaDepositoAbiertaConNumero("DEP-UX03E-NA")).isFalse();

        long aprobadaId = registrar("DEP-UX03E-NATAPR").idSolicitudCambio();
        assertThat(solicitudRepository.existeAltaDepositoAbiertaConNumero("DEP-UX03E-NATAPR")).isTrue();
        aprobar(aprobadaId, VALIDADOR_1);
        assertThat(solicitudRepository.existeAltaDepositoAbiertaConNumero("DEP-UX03E-NATAPR"))
                .as("una alta aprobada ya no está abierta").isFalse();
    }

    @Test
    @Order(9)
    @DisplayName("D2. Números idénticos y con espacios externos: se recortan al guardar y se rechazan como duplicados")
    void d2IdenticosYEspaciosExternos() {
        registrar("DEP-UX03E-IDEM");
        assertThatThrownBy(() -> registrar("DEP-UX03E-IDEM"))
                .isInstanceOf(SolicitudDuplicadaException.class).hasMessageContaining("solicitud de alta abierta");
        assertThat(altasConNumero("DEP-UX03E-IDEM")).isEqualTo(1);

        long conEspaciosId = registrar("  DEP-UX03E-ESP  ").idSolicitudCambio();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT datos_propuestos ->> 'numeroDeposito' FROM solicitud_cambio WHERE id_solicitud_cambio = ?",
                String.class, conEspaciosId)).isEqualTo("DEP-UX03E-ESP");
        assertThatThrownBy(() -> registrar("DEP-UX03E-ESP")).isInstanceOf(SolicitudDuplicadaException.class);
        assertThatThrownBy(() -> registrar(" DEP-UX03E-ESP")).isInstanceOf(SolicitudDuplicadaException.class);
        assertThatThrownBy(() -> registrar("DEP-UX03E-ESP\t")).isInstanceOf(SolicitudDuplicadaException.class);
        assertThat(altasConNumero("DEP-UX03E-ESP")).isEqualTo(1);
    }

    @Test
    @Order(10)
    @DisplayName("D2. Mayúsculas/minúsculas: la UNIQUE de PostgreSQL las distingue, pero la aplicación rechaza el duplicado")
    void d2MayusculasMinusculas() {
        // La captura exige mayúsculas: un número en minúsculas no se registra.
        assertThatThrownBy(() -> registrar("dep-ux03e-minus"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("mayúsculas");
        assertThat(altasConNumero("DEP-UX03E-MINUS")).isZero();

        // Alta heredada abierta en minúsculas bloquea el registro en mayúsculas.
        altaHeredada("dep-ux03e-hered", "PENDIENTE");
        assertThatThrownBy(() -> registrar("DEP-UX03E-HERED"))
                .isInstanceOf(SolicitudDuplicadaException.class).hasMessageContaining("solicitud de alta abierta");
        assertThat(altasConNumero("DEP-UX03E-HERED")).isEqualTo(1);

        // Depósito heredado en minúsculas bloquea el registro en mayúsculas.
        depositoHeredado("dep-ux03e-depmin");
        assertThatThrownBy(() -> registrar("DEP-UX03E-DEPMIN"))
                .isInstanceOf(SolicitudDuplicadaException.class).hasMessageContaining("depósito registrado");
        assertThat(altasConNumero("DEP-UX03E-DEPMIN")).isZero();

        // La restricción UNIQUE de la base distingue mayúsculas: por sí sola admitiría la variante (se revierte).
        Integer insertadas = new TransactionTemplate(transactionManager).execute(status -> {
            status.setRollbackOnly();
            return jdbcTemplate.update(
                    "INSERT INTO deposito_judicial (id_expediente, numero_deposito, depositante, monto) VALUES (?, ?, 'Prueba UNIQUE', 10.00)",
                    expedienteId, "DEP-UX03E-DEPMIN");
        });
        assertThat(insertadas).isEqualTo(1);
        assertThat(depositosConNumero("DEP-UX03E-DEPMIN")).as("la variante se revirtió").isEqualTo(1);
        // Con el mismo texto exacto la UNIQUE sí actúa.
        assertThatThrownBy(() -> depositoHeredado("dep-ux03e-depmin")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Order(11)
    @DisplayName("D2. Depósito ya registrado frente a una alta nueva o pendiente (registro y aprobación)")
    void d2DepositoRegistradoFrenteAAlta() {
        String numero = "DEP-UX03E-REG";
        aprobar(registrar(numero).idSolicitudCambio(), VALIDADOR_1);
        assertThat(depositosConNumero(numero)).isEqualTo(1);

        assertThatThrownBy(() -> registrar(numero))
                .isInstanceOf(SolicitudDuplicadaException.class).hasMessageContaining("depósito registrado");
        assertThatThrownBy(() -> registrar(" " + numero + " "))
                .isInstanceOf(SolicitudDuplicadaException.class).hasMessageContaining("depósito registrado");

        // Altas heredadas pendientes con el mismo número (exacto y en minúsculas) no pueden aprobarse.
        long exacta = altaHeredada(numero, "PENDIENTE");
        long minusculas = altaHeredada("dep-ux03e-reg", "PENDIENTE");
        assertThatThrownBy(() -> aprobar(exacta, VALIDADOR_2)).isInstanceOf(SolicitudDuplicadaException.class);
        assertThatThrownBy(() -> aprobar(minusculas, VALIDADOR_2)).isInstanceOf(SolicitudDuplicadaException.class);
        assertThat(depositosConNumero(numero)).isEqualTo(1);
        assertThat(estadoDe(exacta)).isEqualTo("PENDIENTE");
        assertThat(estadoDe(minusculas)).isEqualTo("PENDIENTE");
    }

    @Test
    @Order(12)
    @DisplayName("D2. Dos altas abiertas: la segunda se rechaza con la primera PENDIENTE u OBSERVADA; una RECHAZADA libera el número")
    void d2DosAltasAbiertas() {
        long primera = registrar("DEP-UX03E-DOS").idSolicitudCambio();
        assertThatThrownBy(() -> registrar("DEP-UX03E-DOS"))
                .isInstanceOf(SolicitudDuplicadaException.class).hasMessageContaining("solicitud de alta abierta");

        solicitudService.observar(primera, "Adjunte el sustento del depósito", VALIDADOR_1, "10.0.0.92", AUT_VALIDAR);
        assertThat(estadoDe(primera)).isEqualTo("OBSERVADA");
        assertThatThrownBy(() -> registrar("DEP-UX03E-DOS"))
                .isInstanceOf(SolicitudDuplicadaException.class).hasMessageContaining("solicitud de alta abierta");
        assertThat(altasConNumero("DEP-UX03E-DOS")).isEqualTo(1);

        long rechazada = registrar("DEP-UX03E-RECH").idSolicitudCambio();
        solicitudService.rechazar(rechazada, "Depósito no corresponde al expediente", VALIDADOR_1, "10.0.0.92", AUT_VALIDAR);
        assertThat(estadoDe(rechazada)).isEqualTo("RECHAZADA");
        assertThat(registrar("DEP-UX03E-RECH").estadoSolicitud()).isEqualTo(EstadoSolicitud.PENDIENTE);
        assertThat(altasAbiertasConNumero("DEP-UX03E-RECH")).isEqualTo(1);
    }

    @Test
    @Order(13)
    @DisplayName("D1+D2. Aprobaciones de altas heredadas que difieren solo en mayúsculas esperan la misma clave normalizada: un solo depósito")
    void d1d2AprobacionesDeVariantesDeMayusculas() throws Exception {
        long minusculas = altaHeredada("dep-ux03e-mix", "PENDIENTE");
        long mayusculas = altaHeredada("DEP-UX03E-MIX", "PENDIENTE");

        Pausa pausa = new Pausa("ux03e-aprobacion-min");
        PAUSA.set(pausa);
        FutureTask<SolicitudCambioResponse> aprobacionMin = enHilo("ux03e-aprobacion-min", () -> aprobar(minusculas, VALIDADOR_1));
        assertThat(pausa.enVentana.await(15, TimeUnit.SECONDS)).isTrue();
        assertThat(bloqueos("DEP-UX03E-MIX", true)).as("clave normalizada en mayúsculas").isEqualTo(1);

        FutureTask<SolicitudCambioResponse> aprobacionMay = enHilo("ux03e-aprobacion-may", () -> aprobar(mayusculas, VALIDADOR_2));
        esperar(() -> bloqueos("DEP-UX03E-MIX", false) == 1, "segunda aprobación esperando la misma clave normalizada");
        Thread.sleep(300);
        assertThat(aprobacionMay.isDone()).isFalse();

        pausa.continuar.countDown();
        Object rMin = resultado(aprobacionMin);
        Object rMay = resultado(aprobacionMay);

        assertThat(rMin).isInstanceOf(SolicitudCambioResponse.class);
        assertThat(rMay).isInstanceOf(SolicitudDuplicadaException.class);
        assertThat(depositosConNumero("DEP-UX03E-MIX")).isEqualTo(1);
        assertThat(estadoDe(minusculas)).isEqualTo("APROBADA");
        assertThat(estadoDe(mayusculas)).isEqualTo("PENDIENTE");
        assertThat(totalBloqueosAsesores()).isZero();
    }

    // ── Utilidades ──────────────────────────────────────────────────────────────────────────────────────────────

    private SolicitudCambioResponse registrar(String numeroDeposito) {
        return solicitudService.registrar(altaRequest(numeroDeposito), REGISTRADOR, "10.0.0.90", AUT_REGISTRAR);
    }

    private SolicitudCambioResponse aprobar(long idSolicitud, UUID validador) {
        return solicitudService.aprobar(idSolicitud, validador, "10.0.0.91", AUT_VALIDAR);
    }

    private RegistrarSolicitudCambioRequest altaRequest(String numeroDeposito) {
        Map<String, Object> datos = new LinkedHashMap<>();
        datos.put("idExpediente", expedienteId);
        datos.put("numeroDeposito", numeroDeposito);
        datos.put("depositante", "Consignante Prueba");
        datos.put("monto", new BigDecimal("1500.00"));
        datos.put("fechaEmision", "2026-11-26T10:00:00Z");
        datos.put("organoJurisdiccional", "1er Juzgado de Familia");
        datos.put("secretario", "Dr. Mendoza");
        datos.put("demandante", "Elena Quispe");
        datos.put("demandado", "Consignante Prueba");
        try {
            return new RegistrarSolicitudCambioRequest(
                    null, expedienteId, TipoCambio.ALTA_DEPOSITO, null, objectMapper.writeValueAsString(datos), null);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Alta anterior a TASK-UX-03C (fixture SQL): copia el JSON canónico de la plantilla con otro número literal. */
    private long altaHeredada(String numeroLiteral, String estado) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO solicitud_cambio (id_expediente, id_usuario_registra, tipo_cambio, datos_propuestos, estado_solicitud)
                SELECT id_expediente, id_usuario_registra, tipo_cambio,
                       jsonb_set(datos_propuestos, '{numeroDeposito}', to_jsonb(CAST(? AS text))), ?
                FROM solicitud_cambio WHERE id_solicitud_cambio = ?
                RETURNING id_solicitud_cambio
                """, Long.class, numeroLiteral, estado, plantillaId);
    }

    /** Depósito anterior a TASK-UX-03C (fixture SQL) con el número literal indicado. */
    private void depositoHeredado(String numeroLiteral) {
        jdbcTemplate.update(
                "INSERT INTO deposito_judicial (id_expediente, numero_deposito, depositante, monto) VALUES (?, ?, 'Depósito heredado', 100.00)",
                expedienteId, numeroLiteral);
    }

    private int altasConNumero(String numero) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE tipo_cambio = 'ALTA_DEPOSITO' AND upper(datos_propuestos ->> 'numeroDeposito') = upper(?)",
                Integer.class, numero);
    }

    private int altasAbiertasConNumero(String numero) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM solicitud_cambio WHERE tipo_cambio = 'ALTA_DEPOSITO' AND estado_solicitud IN ('PENDIENTE', 'OBSERVADA') AND upper(datos_propuestos ->> 'numeroDeposito') = upper(?)",
                Integer.class, numero);
    }

    private int depositosConNumero(String numero) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM deposito_judicial WHERE upper(numero_deposito) = upper(?)", Integer.class, numero);
    }

    private String estadoDe(long idSolicitud) {
        return jdbcTemplate.queryForObject(
                "SELECT estado_solicitud FROM solicitud_cambio WHERE id_solicitud_cambio = ?", String.class, idSolicitud);
    }

    private static final String FILTRO_CLAVE = """
            l.locktype = 'advisory' AND l.objsubid = 1
              AND l.database = (SELECT oid FROM pg_database WHERE datname = current_database())
              AND l.classid::bigint = ((hashtextextended(?, 0) >> 32) & 4294967295)
              AND l.objid::bigint = (hashtextextended(?, 0) & 4294967295)
            """;

    /** Bloqueos asesores (concedidos o en espera) sobre la clave que el servicio usa para el número normalizado. */
    private int bloqueos(String numeroNormalizado, boolean concedido) {
        String clave = PREFIJO_CLAVE + numeroNormalizado;
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_locks l WHERE l.granted = ? AND " + FILTRO_CLAVE,
                Integer.class, concedido, clave, clave);
    }

    private String estadoTitular(String numeroNormalizado) {
        String clave = PREFIJO_CLAVE + numeroNormalizado;
        return jdbcTemplate.queryForObject(
                "SELECT a.state FROM pg_locks l JOIN pg_stat_activity a ON a.pid = l.pid WHERE l.granted AND " + FILTRO_CLAVE,
                String.class, clave, clave);
    }

    private String eventoEsperaDelQueEspera(String numeroNormalizado) {
        String clave = PREFIJO_CLAVE + numeroNormalizado;
        return jdbcTemplate.queryForObject(
                "SELECT a.wait_event_type || '/' || a.wait_event FROM pg_locks l JOIN pg_stat_activity a ON a.pid = l.pid WHERE NOT l.granted AND " + FILTRO_CLAVE,
                String.class, clave, clave);
    }

    private int totalBloqueosAsesores() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_locks WHERE locktype = 'advisory' AND database = (SELECT oid FROM pg_database WHERE datname = current_database())",
                Integer.class);
    }

    private static <T> FutureTask<T> enHilo(String nombre, Callable<T> tarea) {
        FutureTask<T> futuro = new FutureTask<>(tarea);
        Thread hilo = new Thread(futuro, nombre);
        hilo.setDaemon(true);
        hilo.start();
        return futuro;
    }

    /** Valor devuelto por la tarea o, si falló, la excepción que lanzó. */
    private static Object resultado(Future<?> futuro) throws Exception {
        try {
            return futuro.get(30, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            return ex.getCause();
        }
    }

    private static void esperar(BooleanSupplier condicion, String descripcion) throws InterruptedException {
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!condicion.getAsBoolean()) {
            if (System.nanoTime() > limite) {
                throw new AssertionError("Tiempo agotado esperando: " + descripcion);
            }
            Thread.sleep(20);
        }
    }

    private static void aguardar(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Tiempo agotado en la transacción titular");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}

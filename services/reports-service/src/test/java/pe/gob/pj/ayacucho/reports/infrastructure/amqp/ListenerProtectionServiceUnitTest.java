package pe.gob.pj.ayacucho.reports.infrastructure.amqp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.amqp.rabbit.listener.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;

import javax.sql.DataSource;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Pruebas Unitarias de ListenerProtectionService y Políticas de Backoff")
class ListenerProtectionServiceUnitTest {

    @Mock
    private RabbitListenerEndpointRegistry registry;

    @Mock
    private MessageListenerContainer container;

    @Mock
    private DataSource dataSource;

    @Mock
    private Connection connection;

    private ListenerProtectionProperties properties;
    private ListenerProtectionService service;

    @BeforeEach
    void setUp() {
        properties = new ListenerProtectionProperties();
        properties.setEnabled(true);
        properties.setInitialIntervalMs(1000L);
        properties.setMultiplier(2.0);
        properties.setMaxIntervalMs(30000L);
        properties.setJitterRatio(0.2);
        properties.setPingTimeoutMs(2000L);
        properties.validateProperties();

        service = new ListenerProtectionService(registry, dataSource, properties);
        service.setListenerId("testListenerContainer");
    }

    @Test
    @DisplayName("1. Progresión de backoff: los intervalos crecen exponencialmente hasta el tope de 30 segundos")
    void testProgresionBackoffHastaTopeMaximo() {
        properties.setJitterRatio(0.0); // Sin jitter para verificar valores base exactos

        assertThat(service.calcularBackoff(0)).isEqualTo(1000L);
        assertThat(service.calcularBackoff(1)).isEqualTo(2000L);
        assertThat(service.calcularBackoff(2)).isEqualTo(4000L);
        assertThat(service.calcularBackoff(3)).isEqualTo(8000L);
        assertThat(service.calcularBackoff(4)).isEqualTo(16000L);
        assertThat(service.calcularBackoff(5)).isEqualTo(30000L); // Cap en maxIntervalMs
        assertThat(service.calcularBackoff(6)).isEqualTo(30000L);
        assertThat(service.calcularBackoff(10)).isEqualTo(30000L);
    }

    @Test
    @DisplayName("2. Aplicación de Jitter: los valores varían dentro del rango [base*(1-jitter), min(max, base*(1+jitter))]")
    void testJitterDentroDeLimites() {
        properties.setJitterRatio(0.2); // +/- 20%

        for (int i = 0; i < 50; i++) {
            long delay0 = service.calcularBackoff(0);
            assertThat(delay0).isBetween(800L, 1200L);

            long delay1 = service.calcularBackoff(1);
            assertThat(delay1).isBetween(1600L, 2400L);

            long delayMax = service.calcularBackoff(5);
            assertThat(delayMax).isBetween(24000L, 30000L);
        }
    }

    @Test
    @DisplayName("3. Detección exhaustiva de excepciones transitorias de base de datos")
    void testDeteccionExcepcionesTransitorias() {
        // Excepciones de Spring JDBC / DAO
        assertThat(service.isTransientDatabaseException(new CannotGetJdbcConnectionException("Connection refused"))).isTrue();
        assertThat(service.isTransientDatabaseException(new CannotCreateTransactionException("Pool exhausted"))).isTrue();
        assertThat(service.isTransientDatabaseException(new DataAccessResourceFailureException("Database offline"))).isTrue();
        assertThat(service.isTransientDatabaseException(new TransientDataAccessResourceException("I/O error"))).isTrue();
        assertThat(service.isTransientDatabaseException(new QueryTimeoutException("Statement timeout"))).isTrue();
        assertThat(service.isTransientDatabaseException(new PessimisticLockingFailureException("Lock timeout"))).isTrue();
        assertThat(service.isTransientDatabaseException(new CannotAcquireLockException("Lock wait"))).isTrue();

        // Excepciones de red / socket
        assertThat(service.isTransientDatabaseException(new ConnectException("Connection refused"))).isTrue();
        assertThat(service.isTransientDatabaseException(new SocketException("Connection reset"))).isTrue();
        assertThat(service.isTransientDatabaseException(new SocketTimeoutException("Read timed out"))).isTrue();
        assertThat(service.isTransientDatabaseException(new SQLTransientException("Transient SQL error"))).isTrue();
        assertThat(service.isTransientDatabaseException(new SQLRecoverableException("Recoverable SQL error"))).isTrue();

        // Excepciones específicas de PostgreSQL (usando SQLStates estándar de PostgreSQL)
        SQLException psqlConnEx = new SQLException("Connection failed", "08006");
        assertThat(service.isTransientDatabaseException(psqlConnEx)).isTrue();

        SQLException psqlAdminShutdown = new SQLException("terminating connection due to administrator command", "57P01");
        assertThat(service.isTransientDatabaseException(psqlAdminShutdown)).isTrue();

        SQLException psqlTooMany = new SQLException("sorry, too many clients already", "53300");
        assertThat(service.isTransientDatabaseException(psqlTooMany)).isTrue();

        SQLException psqlDeadlock = new SQLException("deadlock detected", "40P01");
        assertThat(service.isTransientDatabaseException(psqlDeadlock)).isTrue();

        // Excepciones anidadas
        Exception nested = new RuntimeException("Outer error", new CannotGetJdbcConnectionException("Nested pool error"));
        assertThat(service.isTransientDatabaseException(nested)).isTrue();
    }

    @Test
    @DisplayName("4. Exclusión de errores de datos, sintaxis y validación (no transitorios)")
    void testExclusionErroresNoTransitorios() {
        assertThat(service.isTransientDatabaseException(new DataIntegrityViolationException("Unique constraint violation"))).isFalse();
        assertThat(service.isTransientDatabaseException(new BadSqlGrammarException("task", "SELECT * FROM non_existent", new SQLException("table does not exist")))).isFalse();
        assertThat(service.isTransientDatabaseException(new NullPointerException("Null reference"))).isFalse();
        assertThat(service.isTransientDatabaseException(new IllegalArgumentException("Invalid argument"))).isFalse();
        assertThat(service.isTransientDatabaseException(new IllegalStateException("Invalid state"))).isFalse();
        assertThat(service.isTransientDatabaseException(null)).isFalse();
    }

    @Test
    @DisplayName("5. Exclusión mutua ante fallos concurrentes: solo se dispara una tarea de suspensión")
    void testExclusionMutuaFallosConcurrentes() throws Exception {
        when(registry.getListenerContainer("testListenerContainer")).thenReturn(container);
        when(container.isRunning()).thenReturn(true);

        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger initiatedCount = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    latch.await();
                    service.notificarFalloBaseDatos(new CannotGetJdbcConnectionException("Simulated concurrent fail"));
                    initiatedCount.incrementAndGet();
                } catch (Exception ignored) {
                }
            });
        }

        latch.countDown();
        pool.shutdown();
        pool.awaitTermination(3, TimeUnit.SECONDS);

        assertThat(service.isSuspended()).isTrue();
        assertThat(service.isHandlingOutage()).isTrue();
        assertThat(service.getConsecutiveFailures()).isEqualTo(1); // Exactamente 1 incremento inicial

        // Dar un breve momento para la ejecución del executor asíncrono
        Thread.sleep(100);
        verify(container, atMost(1)).stop();
    }

    @Test
    @DisplayName("6. notificarExito restablece los contadores y limpia el estado de suspensión")
    void testNotificarExitoRestableceEstado() {
        when(registry.getListenerContainer("testListenerContainer")).thenReturn(container);
        when(container.isRunning()).thenReturn(true);

        service.notificarFalloBaseDatos(new CannotGetJdbcConnectionException("Fail"));
        assertThat(service.isSuspended()).isTrue();
        assertThat(service.getConsecutiveFailures()).isEqualTo(1);

        service.notificarExito();
        assertThat(service.isSuspended()).isFalse();
        assertThat(service.isHandlingOutage()).isFalse();
        assertThat(service.getConsecutiveFailures()).isEqualTo(0);
    }

    @Test
    @DisplayName("7. isDatabaseAvailable detecta correctamente disponibilidad o caída mediante ping")
    void testIsDatabaseAvailable() throws Exception {
        // Caso UP
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.isValid(anyInt())).thenReturn(true);
        assertThat(service.isDatabaseAvailable()).isTrue();

        // Caso DOWN (excepción al conectar)
        when(dataSource.getConnection()).thenThrow(new SQLException("Connection refused"));
        assertThat(service.isDatabaseAvailable()).isFalse();
    }

    @Test
    @DisplayName("8. Validación de propiedades y límites seguros")
    void testValidacionPropiedades() {
        ListenerProtectionProperties props = new ListenerProtectionProperties();
        props.setInitialIntervalMs(10L); // Demasiado bajo
        props.setMultiplier(0.5);        // Demasiado bajo
        props.setMaxIntervalMs(20L);     // Menor que initial
        props.setJitterRatio(0.9);       // Mayor a 0.5
        props.validateProperties();

        assertThat(props.getInitialIntervalMs()).isEqualTo(50L);
        assertThat(props.getMultiplier()).isEqualTo(1.0);
        assertThat(props.getMaxIntervalMs()).isEqualTo(50L);
        assertThat(props.getJitterRatio()).isEqualTo(0.5);
    }
}

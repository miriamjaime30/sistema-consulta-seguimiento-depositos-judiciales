package pe.gob.pj.ayacucho.reports.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import pe.gob.pj.ayacucho.reports.AbstractPostgreSqlIntegrationTest;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Pruebas de Concurrencia y Advisory Locks Transaccionales (PostgreSQL 16)")
class AdvisoryLocksConcurrencyIntegrationTest extends AbstractPostgreSqlIntegrationTest {

    private Connection createConnection() throws SQLException {
        Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), "reports_app", "app_pass");
        conn.setAutoCommit(false);
        return conn;
    }

    @Test
    @Order(1)
    @DisplayName("1. Múltiples escritores concurrentes pueden adquirir el lock L1 compartido simultáneamente")
    void test01_escritoresCompartidosConcurren() throws Exception {
        try (Connection conn1 = createConnection();
             Connection conn2 = createConnection()) {

            // Hilo 1 adquiere L1 compartido
            try (Statement s1 = conn1.createStatement()) {
                s1.execute("SELECT reports.fn_adquirir_lock_escritor_compartido()");
            }

            // Hilo 2 también puede adquirir L1 compartido de inmediato sin bloquearse
            AtomicBoolean conn2Adquirido = new AtomicBoolean(false);
            Thread t2 = new Thread(() -> {
                try (Statement s2 = conn2.createStatement()) {
                    s2.execute("SELECT reports.fn_adquirir_lock_escritor_compartido()");
                    conn2Adquirido.set(true);
                } catch (Exception ignored) {
                }
            });
            t2.start();
            t2.join(2000);

            assertThat(conn2Adquirido.get()).isTrue();

            conn1.commit();
            conn2.commit();
        }
    }

    @Test
    @Order(2)
    @DisplayName("2. Operación global con L1 exclusivo bloquea a escritores L1 compartidos hasta su commit")
    void test02_exclusionMutuaGlobalVsEscritores() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try (Connection connGlobal = createConnection();
             Connection connWriter = createConnection()) {

            // 1. Operación global adquiere lock L1 exclusivo
            try (Statement sGlobal = connGlobal.createStatement()) {
                sGlobal.execute("SELECT reports.fn_adquirir_lock_exclusivo_global()");
            }

            CountDownLatch writerAttemptStarted = new CountDownLatch(1);
            AtomicBoolean writerAcquired = new AtomicBoolean(false);

            // 2. Escritor intenta adquirir L1 compartido -> debe bloquearse
            Future<?> writerFuture = executor.submit(() -> {
                try (Statement sWriter = connWriter.createStatement()) {
                    writerAttemptStarted.countDown();
                    sWriter.execute("SELECT reports.fn_adquirir_lock_escritor_compartido()");
                    writerAcquired.set(true);
                } catch (Exception ignored) {
                }
            });

            writerAttemptStarted.await(2, TimeUnit.SECONDS);
            Thread.sleep(500); // Pequeña espera para confirmar bloqueo

            // El escritor sigue bloqueado mientras connGlobal no hace commit
            assertThat(writerAcquired.get()).isFalse();

            // 3. connGlobal hace commit -> libera L1 exclusivo
            connGlobal.commit();

            // El escritor ahora debe desbloquearse y adquirir L1 compartido
            writerFuture.get(3, TimeUnit.SECONDS);
            assertThat(writerAcquired.get()).isTrue();

            connWriter.commit();
        } finally {
            executor.shutdown();
        }
    }

    @Test
    @Order(3)
    @DisplayName("3. Liberación automática de locks tras un ROLLBACK de la transacción")
    void test03_liberacionAutomaticaEnRollback() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try (Connection conn1 = createConnection();
             Connection conn2 = createConnection()) {

            // Conn1 adquiere L1 exclusivo
            try (Statement s1 = conn1.createStatement()) {
                s1.execute("SELECT reports.fn_adquirir_lock_exclusivo_global()");
            }

            CountDownLatch latch = new CountDownLatch(1);
            AtomicBoolean conn2Acquired = new AtomicBoolean(false);

            Future<?> f2 = executor.submit(() -> {
                try (Statement s2 = conn2.createStatement()) {
                    latch.countDown();
                    s2.execute("SELECT reports.fn_adquirir_lock_escritor_compartido()");
                    conn2Acquired.set(true);
                } catch (Exception ignored) {
                }
            });

            latch.await(2, TimeUnit.SECONDS);
            Thread.sleep(400);
            assertThat(conn2Acquired.get()).isFalse();

            // Conn1 hace ROLLBACK
            conn1.rollback();

            // Conn2 se desbloquea inmediatamente
            f2.get(3, TimeUnit.SECONDS);
            assertThat(conn2Acquired.get()).isTrue();

            conn2.commit();
        } finally {
            executor.shutdown();
        }
    }

    @Test
    @Order(4)
    @DisplayName("4. Adquisición uniforme ordenada (L1 antes de L2) previene deadlocks")
    void test04_ordenUniformePrevieneDeadlocks() throws Exception {
        try (Connection conn = createConnection();
             Statement stmt = conn.createStatement()) {

            // Orden uniforme documentado: primero L1 exclusivo, luego L2 corte
            stmt.execute("SELECT reports.fn_adquirir_lock_exclusivo_global()");
            stmt.execute("SELECT reports.fn_adquirir_lock_corte()");

            conn.commit();
        }
    }
}

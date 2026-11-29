package pe.gob.pj.ayacucho.identity.concurrency;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba de integración con Testcontainers contra PostgreSQL real para validar
 * la exclusión mutua mediante bloqueo pesimista (SELECT ... FOR UPDATE) y la
 * imposibilidad de dejar al sistema judicial sin administradores activos bajo
 * concurrencia extrema (TASK-ID-15-R1, TASK-ID-15-R2 FASE 3).
 * <p>
 * Se ejecuta automáticamente cuando Docker está disponible y se omite de forma
 * segura cuando Docker no está activo en el entorno (disabledWithoutDocker = true).
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Pruebas de Concurrencia PostgreSQL: Exclusión Mutua Último Administrador (Testcontainers)")
class AdminConcurrencyPostgreSqlIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("identity_concurrency_db")
            .withUsername("identity_admin")
            .withPassword("admin_concurrency_pass");

    private static final String SQL_LOCK_ADMIN_ROLE =
            "SELECT id_rol FROM rol WHERE nombre_rol = 'ADMINISTRADOR' FOR UPDATE";

    private static final String SQL_COUNT_ACTIVE_ADMINS =
            "SELECT COUNT(DISTINCT u.id_usuario) FROM usuario u " +
            "JOIN usuario_rol ur ON u.id_usuario = ur.id_usuario " +
            "JOIN rol r ON ur.id_rol = r.id_rol " +
            "WHERE r.nombre_rol = 'ADMINISTRADOR' AND u.estado = TRUE";

    private static final String SQL_DEACTIVATE_USER =
            "UPDATE usuario SET estado = FALSE, actualizado_en = CURRENT_TIMESTAMP WHERE id_usuario = ?";

    private static final String SQL_REMOVE_ADMIN_ROLE =
            "DELETE FROM usuario_rol ur USING rol r " +
            "WHERE ur.id_rol = r.id_rol AND r.nombre_rol = 'ADMINISTRADOR' AND ur.id_usuario = ?";

    private void initSchemaAndSeedTwoAdmins(UUID admin1Id, UUID admin2Id) throws Exception {
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .load();
        flyway.clean();
        flyway.migrate();

        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            conn.setAutoCommit(true);

            // Insertar Admin 1
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO usuario (id_usuario, nombres, apellidos, username, correo, password_hash, estado) " +
                    "VALUES (?, 'AdminUno', 'Paterno', 'admin.uno', 'fixture-user-003@example.test', '$argon2id$v=19$test', TRUE) ON CONFLICT DO NOTHING")) {
                ps.setObject(1, admin1Id);
                ps.executeUpdate();
            }

            // Insertar Admin 2
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO usuario (id_usuario, nombres, apellidos, username, correo, password_hash, estado) " +
                    "VALUES (?, 'AdminDos', 'Materno', 'admin.dos', 'fixture-user-002@example.test', '$argon2id$v=19$test', TRUE) ON CONFLICT DO NOTHING")) {
                ps.setObject(1, admin2Id);
                ps.executeUpdate();
            }

            // Asignar rol ADMINISTRADOR a ambos
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO usuario_rol (id_usuario, id_rol) " +
                    "SELECT ?, id_rol FROM rol WHERE nombre_rol = 'ADMINISTRADOR' ON CONFLICT DO NOTHING")) {
                ps.setObject(1, admin1Id);
                ps.executeUpdate();
                ps.setObject(1, admin2Id);
                ps.executeUpdate();
            }
        }
    }

    @Test
    @DisplayName("Concurrencia real: dos transacciones intentan desactivar simultáneamente a los 2 administradores; exactamente 1 triunfa y 1 falla")
    void concurrentDeactivationNeverLeavesZeroAdmins() throws Exception {
        UUID admin1Id = UUID.randomUUID();
        UUID admin2Id = UUID.randomUUID();
        initSchemaAndSeedTwoAdmins(admin1Id, admin2Id);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        Callable<Boolean> task1 = () -> attemptDeactivateAdmin(admin1Id, startLatch, successCount, rejectedCount);
        Callable<Boolean> task2 = () -> attemptDeactivateAdmin(admin2Id, startLatch, successCount, rejectedCount);

        Future<Boolean> f1 = executor.submit(task1);
        Future<Boolean> f2 = executor.submit(task2);

        // Disparar ambas transacciones al mismo milisegundo
        startLatch.countDown();

        f1.get(10, TimeUnit.SECONDS);
        f2.get(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(rejectedCount.get()).isEqualTo(1);

        // Verificar invariante en PostgreSQL
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            try (PreparedStatement ps = conn.prepareStatement(SQL_COUNT_ACTIVE_ADMINS);
                 ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                long remainingAdmins = rs.getLong(1);
                assertThat(remainingAdmins).isEqualTo(1L);
            }
        }
    }

    @Test
    @DisplayName("Concurrencia real: dos transacciones intentan revocar simultáneamente el rol ADMINISTRADOR a los 2 administradores; exactamente 1 triunfa y 1 falla")
    void concurrentRoleRevocationNeverLeavesZeroAdmins() throws Exception {
        UUID admin1Id = UUID.randomUUID();
        UUID admin2Id = UUID.randomUUID();
        initSchemaAndSeedTwoAdmins(admin1Id, admin2Id);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        Callable<Boolean> task1 = () -> attemptRevokeAdminRole(admin1Id, startLatch, successCount, rejectedCount);
        Callable<Boolean> task2 = () -> attemptRevokeAdminRole(admin2Id, startLatch, successCount, rejectedCount);

        Future<Boolean> f1 = executor.submit(task1);
        Future<Boolean> f2 = executor.submit(task2);

        startLatch.countDown();

        f1.get(10, TimeUnit.SECONDS);
        f2.get(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(rejectedCount.get()).isEqualTo(1);

        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            try (PreparedStatement ps = conn.prepareStatement(SQL_COUNT_ACTIVE_ADMINS);
                 ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                long remainingAdmins = rs.getLong(1);
                assertThat(remainingAdmins).isEqualTo(1L);
            }
        }
    }

    private boolean attemptDeactivateAdmin(UUID adminId, CountDownLatch latch, AtomicInteger success, AtomicInteger rejected) {
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            conn.setAutoCommit(false);
            latch.await();

            // 1. Bloqueo pesimista exclusivo en PostgreSQL (SELECT ... FOR UPDATE)
            try (PreparedStatement psLock = conn.prepareStatement(SQL_LOCK_ADMIN_ROLE);
                 ResultSet rsLock = psLock.executeQuery()) {
                rsLock.next();
            }

            // 2. Conteo atómico dentro de la sección crítica bloqueada
            long activeCount = 0;
            try (PreparedStatement psCount = conn.prepareStatement(SQL_COUNT_ACTIVE_ADMINS);
                 ResultSet rsCount = psCount.executeQuery()) {
                if (rsCount.next()) {
                    activeCount = rsCount.getLong(1);
                }
            }

            // 3. Regla de negocio: no dejar el sistema con <= 1 admin activo
            if (activeCount <= 1) {
                conn.rollback();
                rejected.incrementAndGet();
                return false;
            }

            // 4. Desactivación
            try (PreparedStatement psDeact = conn.prepareStatement(SQL_DEACTIVATE_USER)) {
                psDeact.setObject(1, adminId);
                psDeact.executeUpdate();
            }

            conn.commit();
            success.incrementAndGet();
            return true;
        } catch (Exception e) {
            rejected.incrementAndGet();
            return false;
        }
    }

    private boolean attemptRevokeAdminRole(UUID adminId, CountDownLatch latch, AtomicInteger success, AtomicInteger rejected) {
        try (Connection conn = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            conn.setAutoCommit(false);
            latch.await();

            try (PreparedStatement psLock = conn.prepareStatement(SQL_LOCK_ADMIN_ROLE);
                 ResultSet rsLock = psLock.executeQuery()) {
                rsLock.next();
            }

            long activeCount = 0;
            try (PreparedStatement psCount = conn.prepareStatement(SQL_COUNT_ACTIVE_ADMINS);
                 ResultSet rsCount = psCount.executeQuery()) {
                if (rsCount.next()) {
                    activeCount = rsCount.getLong(1);
                }
            }

            if (activeCount <= 1) {
                conn.rollback();
                rejected.incrementAndGet();
                return false;
            }

            try (PreparedStatement psRevoke = conn.prepareStatement(SQL_REMOVE_ADMIN_ROLE)) {
                psRevoke.setObject(1, adminId);
                psRevoke.executeUpdate();
            }

            conn.commit();
            success.incrementAndGet();
            return true;
        } catch (Exception e) {
            rejected.incrementAndGet();
            return false;
        }
    }
}

package pe.gob.pj.ayacucho.judicial.integration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import pe.gob.pj.ayacucho.judicial.audit.domain.AuditoriaJudicial;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Validación real de compatibilidad JPA con PostgreSQL 16 (TASK-JUD-02-R2).
 * Ejecuta con ddl-auto=validate confirmando coincidencia exacta entre entidades y DDL Flyway.
 */
@SpringBootTest
@ActiveProfiles("postgres")
@Transactional
@Testcontainers
public class PostgreSql16JpaValidationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("judicial_jpa_validation_test")
            .withUsername("judicial_admin")
            .withPassword("judicial_admin_pass");

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        prepareRuntimeRole();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }

    private static void prepareRuntimeRole() {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE judicial_app NOLOGIN");
        } catch (SQLException failure) {
            throw new IllegalStateException("No se pudo crear judicial_app antes de inicializar Spring", failure);
        }
    }

    @Autowired
    private ExpedienteRepository expedienteRepository;

    @Autowired
    private BeneficiarioRepository beneficiarioRepository;

    @Autowired
    private BeneficiarioExpedienteRepository beneficiarioExpedienteRepository;

    @Autowired
    private DepositoJudicialRepository depositoJudicialRepository;

    @Autowired
    private DepositoVersionRepository depositoVersionRepository;

    @Autowired
    private HistorialDepositoRepository historialDepositoRepository;

    @Autowired
    private SolicitudCambioRepository solicitudCambioRepository;

    @Autowired
    private AuditoriaJudicialRepository auditoriaJudicialRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("Validar mapeo JPA con ddl-auto=validate y persistencia real de las 9 entidades en PostgreSQL 16")
    void testValidarMapeoYPersistencia9Entidades() {
        Integer successfulMigrations = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM flyway_schema_history
                WHERE success = TRUE
                  AND version IN ('1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11', '12', '13')
                """, Integer.class);
        assertEquals(13, successfulMigrations, "Flyway debe haber aplicado V1–V13 correctamente");
        Boolean v13Succeeded = jdbcTemplate.queryForObject("""
                SELECT success
                FROM flyway_schema_history
                WHERE version = '13'
                """, Boolean.class);
        assertEquals(Boolean.TRUE, v13Succeeded, "V13 debe haber terminado correctamente");

        // 1. Beneficiario
        Beneficiario benef = Beneficiario.builder()
                .dni("TESTDNI1")
                .nombres("Ana María")
                .apellidos("Quispe Huamán")
                .telefono("PHONE-TEST-001")
                .correo("fixture-user-006@example.test")
                .idUsuario(UUID.randomUUID())
                .build();
        benef = beneficiarioRepository.save(benef);
        assertNotNull(benef.getIdBeneficiario(), "Beneficiario debe persistir y generar ID");

        // 2. Expediente
        Expediente exp = Expediente.builder()
                .numeroExpediente("00347-2026-0-0501-JR-FA-01")
                .anio(2026)
                .codigoDistritoJudicial("AYAC")
                .tipoOrgano("JR")
                .especialidad("FA")
                .numeroJuzgado("01")
                .estado("EN_TRAMITE")
                .materia("ALIMENTOS")
                .build();
        exp = expedienteRepository.save(exp);
        assertNotNull(exp.getIdExpediente(), "Expediente debe persistir y generar ID");

        // 3a. BeneficiarioExpediente (asociación histórica concluida)
        BeneficiarioExpediente asocPrevia = BeneficiarioExpediente.builder()
                .beneficiario(benef)
                .expediente(exp)
                .relacionExpediente("DEMANDANTE")
                .fechaAsociacion(Instant.now().minus(60, java.time.temporal.ChronoUnit.DAYS))
                .fechaInicio(Instant.now().minus(60, java.time.temporal.ChronoUnit.DAYS))
                .fechaFin(Instant.now().minus(30, java.time.temporal.ChronoUnit.DAYS))
                .estadoAsociacion(EstadoAsociacion.INACTIVO)
                .autorizado(false)
                .motivoDesvinculacion("Conclusión de patrocinio anterior")
                .build();
        asocPrevia = beneficiarioExpedienteRepository.save(asocPrevia);
        assertNotNull(asocPrevia.getIdRelacion());

        // 3b. BeneficiarioExpediente (asociación activa vigente)
        BeneficiarioExpediente asoc = BeneficiarioExpediente.builder()
                .beneficiario(benef)
                .expediente(exp)
                .relacionExpediente("DEMANDANTE")
                .fechaAsociacion(Instant.now())
                .fechaInicio(Instant.now().minusSeconds(10))
                .estadoAsociacion(EstadoAsociacion.ACTIVO)
                .autorizado(true)
                .build();
        asoc = beneficiarioExpedienteRepository.save(asoc);
        assertNotNull(asoc.getIdRelacion());

        // 4. DepositoJudicial
        DepositoJudicial dep = DepositoJudicial.builder()
                .expediente(exp)
                .beneficiario(benef)
                .numeroDeposito("DEP-2026-000892")
                .depositante("Empresa Constructora Los Andes S.A.C.")
                .moneda("PEN")
                .monto(new BigDecimal("1500.50"))
                .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                .fechaEmision(Instant.now())
                .build();
        dep = depositoJudicialRepository.save(dep);
        assertNotNull(dep.getIdDeposito());
        assertEquals(0L, dep.getVersionControl());

        // 5. DepositoVersion
        DepositoVersion ver = DepositoVersion.builder()
                .deposito(dep)
                .numeroDeposito(dep.getNumeroDeposito())
                .depositante(dep.getDepositante())
                .moneda(dep.getMoneda())
                .monto(dep.getMonto())
                .organoJurisdiccional("1° Juzgado de Familia de Huamanga")
                .secretario("Dr. Mendoza")
                .demandante("Ana María Quispe")
                .demandado("Carlos Demandado")
                .proveidoArchivoUuid(UUID.randomUUID())
                .proveidoHashSha256("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
                .esVigente(true)
                .build();
        ver = depositoVersionRepository.save(ver);
        assertNotNull(ver.getIdVersion());
        assertTrue(ver.isEsVigente());

        // 6. SolicitudCambio
        SolicitudCambio sol = SolicitudCambio.builder()
                .expediente(exp)
                .idUsuarioRegistra(UUID.randomUUID())
                .tipoCambio(TipoCambio.ALTA_DEPOSITO)
                .datosPropuestos("{\"monto\": 1500.50, \"moneda\": \"PEN\"}")
                .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                .build();
        sol = solicitudCambioRepository.save(sol);
        assertNotNull(sol.getIdSolicitudCambio());

        // 7. HistorialDeposito
        HistorialDeposito hist = HistorialDeposito.builder()
                .deposito(dep)
                .idUsuario(UUID.randomUUID())
                .idSolicitudCambio(sol.getIdSolicitudCambio())
                .estadoAnterior("BORRADOR")
                .estadoNuevo("PENDIENTE_PROVEIDO")
                .fechaCambio(Instant.now())
                .observacion("Registro inicial validado en PostgreSQL 16")
                .build();
        hist = historialDepositoRepository.save(hist);
        assertNotNull(hist.getIdHistorial());

        // 8. OutboxEvent
        OutboxEvent outbox = OutboxEvent.builder()
                .tipoEvento("DEPOSITO_REGISTRADO")
                .agregadoTipo("DEPOSITO_JUDICIAL")
                .agregadoId(dep.getIdDeposito().toString())
                .payload("{\"numeroDeposito\": \"DEP-2026-000892\"}")
                .estadoPublicacion(EstadoPublicacion.PENDIENTE)
                .reintentos(0)
                .maxReintentos(5)
                .proximoIntentoEn(Instant.now())
                .build();
        outbox = outboxEventRepository.save(outbox);
        assertNotNull(outbox.getIdEvento());

        // 9. AuditoriaJudicial
        AuditoriaJudicial aud = AuditoriaJudicial.builder()
                .idUsuario(UUID.randomUUID())
                .accion("REGISTRO_DEPOSITO")
                .entidad("deposito_judicial")
                .idEntidad(dep.getIdDeposito().toString())
                .fechaOperacion(Instant.now())
                .detalle("{\"ip\": \"127.0.0.1\"}")
                .direccionIp("127.0.0.1")
                .build();
        aud = auditoriaJudicialRepository.save(aud);
        assertNotNull(aud.getIdAuditoria());

        // Recuperación y validaciones
        java.util.List<BeneficiarioExpediente> historial = beneficiarioExpedienteRepository
                .findByBeneficiario_IdBeneficiarioAndExpediente_IdExpedienteOrderByFechaInicioDesc(
                        benef.getIdBeneficiario(), exp.getIdExpediente()
                );
        assertEquals(2, historial.size(), "Deben recuperarse las 2 asociaciones históricas");

        Optional<BeneficiarioExpediente> asocRecuperada = beneficiarioExpedienteRepository.findAsociacionVigenteParaConsulta(
                exp.getIdExpediente(), benef.getIdBeneficiario(), EstadoAsociacion.ACTIVO, Instant.now()
        );
        assertTrue(asocRecuperada.isPresent());
        assertTrue(asocRecuperada.get().isVigenteParaConsulta(Instant.now()));

        Optional<DepositoVersion> verRecuperada = depositoVersionRepository.findVersionVigente(dep.getIdDeposito());
        assertTrue(verRecuperada.isPresent());
        assertEquals("DEP-2026-000892", verRecuperada.get().getNumeroDeposito());
    }
}

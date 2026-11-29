package pe.gob.pj.ayacucho.judicial.domain;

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
import pe.gob.pj.ayacucho.judicial.deposit.domain.*;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;

import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@ActiveProfiles("test")
class JpaEntityMappingTest {

    @Autowired private BeneficiarioRepository beneficiarioRepo;
    @Autowired private ExpedienteRepository expedienteRepo;
    @Autowired private BeneficiarioExpedienteRepository asociacionRepo;
    @Autowired private DepositoJudicialRepository depositoRepo;
    @Autowired private DepositoVersionRepository versionRepo;
    @Autowired private HistorialDepositoRepository historialRepo;
    @Autowired private SolicitudCambioRepository solicitudRepo;
    @Autowired private AuditoriaJudicialRepository auditoriaRepo;
    @Autowired private OutboxEventRepository outboxRepo;

    @Test
    @DisplayName("Debe persistir y recuperar correctamente las 9 entidades del dominio judicial")
    void debePersistirYRecuperarLasNueveEntidades() {
        // 1. Beneficiario
        Beneficiario benef = Beneficiario.builder()
            .dni("TESTDNI1")
            .nombres("Juan Carlos")
            .apellidos("Quispe Huamán")
            .telefono("PHONE-TEST-001")
            .correo("juan.quispe@correo.pe")
            .idUsuario(UUID.randomUUID())
            .build();
        benef = beneficiarioRepo.save(benef);
        assertNotNull(benef.getIdBeneficiario());

        // 2. Expediente
        Expediente exp = Expediente.builder()
            .numeroExpediente("00347-2024-0-1501-JR-FA-01")
            .anio(2024)
            .codigoDistritoJudicial("AYAC")
            .tipoOrgano("JR")
            .especialidad("FA")
            .numeroJuzgado("01")
            .estado("EN_TRAMITE")
            .materia("ALIMENTOS")
            .build();
        exp = expedienteRepo.save(exp);
        assertNotNull(exp.getIdExpediente());
        assertEquals(0L, exp.getVersionControl(), "versionControl debe ser 0L tras persistencia inicial de Hibernate");
        assertEquals(1L, exp.getVersionAgregado(), "versionAgregado debe ser 1L por defecto en nueva entidad");

        // 3a. BeneficiarioExpediente (asociación histórica previa concluida)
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
        asocPrevia = asociacionRepo.save(asocPrevia);
        assertNotNull(asocPrevia.getIdRelacion());

        // 3b. BeneficiarioExpediente (nueva asociación activa posterior)
        BeneficiarioExpediente asoc = BeneficiarioExpediente.builder()
            .beneficiario(benef)
            .expediente(exp)
            .relacionExpediente("DEMANDANTE")
            .fechaAsociacion(Instant.now())
            .fechaInicio(Instant.now().minusSeconds(10))
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .autorizado(true)
            .build();
        asoc = asociacionRepo.save(asoc);
        assertNotNull(asoc.getIdRelacion());

        // 4. DepositoJudicial
        DepositoJudicial dep = DepositoJudicial.builder()
            .expediente(exp)
            .beneficiario(benef)
            .numeroDeposito("DEP-2024-000892")
            .depositante("Empresa Constructora Los Andes S.A.C.")
            .moneda("PEN")
            .monto(new BigDecimal("1500.50"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .fechaEmision(Instant.now())
            .build();
        dep = depositoRepo.save(dep);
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
            .demandante("María Huamán")
            .demandado("Carlos Quispe")
            .proveidoArchivoUuid(UUID.randomUUID())
            .proveidoHashSha256("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
            .esVigente(true)
            .build();
        ver = versionRepo.save(ver);
        assertNotNull(ver.getIdVersion());

        // 6. SolicitudCambio
        SolicitudCambio sol = SolicitudCambio.builder()
            .expediente(exp)
            .idUsuarioRegistra(UUID.randomUUID())
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .datosPropuestos("{\"monto\": 1500.50, \"moneda\": \"PEN\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .build();
        sol = solicitudRepo.save(sol);
        assertNotNull(sol.getIdSolicitudCambio());

        // 7. HistorialDeposito
        HistorialDeposito hist = HistorialDeposito.builder()
            .deposito(dep)
            .idUsuario(UUID.randomUUID())
            .idSolicitudCambio(sol.getIdSolicitudCambio())
            .estadoAnterior("BORRADOR")
            .estadoNuevo("PENDIENTE_PROVEIDO")
            .fechaCambio(Instant.now())
            .observacion("Registro inicial por mesa de partes")
            .build();
        hist = historialRepo.save(hist);
        assertNotNull(hist.getIdHistorial());

        // 8. OutboxEvent
        OutboxEvent outbox = OutboxEvent.builder()
            .tipoEvento("DEPOSITO_REGISTRADO")
            .agregadoTipo("DEPOSITO_JUDICIAL")
            .agregadoId(dep.getIdDeposito().toString())
            .payload("{\"numeroDeposito\": \"DEP-2024-000892\"}")
            .estadoPublicacion(EstadoPublicacion.PENDIENTE)
            .reintentos(0)
            .maxReintentos(5)
            .proximoIntentoEn(Instant.now())
            .build();
        outbox = outboxRepo.save(outbox);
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
        aud = auditoriaRepo.save(aud);
        assertNotNull(aud.getIdAuditoria());

        // Verificaciones de recuperación
        java.util.List<BeneficiarioExpediente> historial = asociacionRepo
            .findByBeneficiario_IdBeneficiarioAndExpediente_IdExpedienteOrderByFechaInicioDesc(
                benef.getIdBeneficiario(), exp.getIdExpediente()
            );
        assertEquals(2, historial.size());

        Optional<BeneficiarioExpediente> asocRecuperada = asociacionRepo.findAsociacionVigenteParaConsulta(
            exp.getIdExpediente(), benef.getIdBeneficiario(), EstadoAsociacion.ACTIVO, Instant.now()
        );
        assertTrue(asocRecuperada.isPresent());

        Optional<DepositoVersion> verRecuperada = versionRepo.findVersionVigente(dep.getIdDeposito());
        assertTrue(verRecuperada.isPresent());
        assertEquals("DEP-2024-000892", verRecuperada.get().getNumeroDeposito());
    }

    @Test
    @DisplayName("TASK-JUD-06-A: Debe persistir expediente con version_control=0, version_agregado=1 y verificar incremento de @Version")
    void debeGestionarVersionControlYVersionAgregadoEnExpediente() {
        Expediente exp = Expediente.builder()
            .numeroExpediente("00999-2026-0-AYAC-JR-CI-01")
            .anio(2026)
            .codigoDistritoJudicial("AYAC")
            .tipoOrgano("JR")
            .especialidad("CI")
            .numeroJuzgado("01")
            .estado("EN_TRAMITE")
            .materia("OBLIGACION DE DAR SUMA DE DINERO")
            .build();

        exp = expedienteRepo.saveAndFlush(exp);
        assertNotNull(exp.getIdExpediente());
        assertEquals(0L, exp.getVersionControl(), "versionControl debe nacer en 0 por @Version de JPA");
        assertEquals(1L, exp.getVersionAgregado(), "versionAgregado debe nacer en 1 para nuevo agregado");

        // Mutación sustantiva: cambio de estado e incremento de versión de agregado
        exp.setEstado("EN_EJECUCION");
        exp.incrementarVersionAgregado();
        exp = expedienteRepo.saveAndFlush(exp);

        assertEquals(1L, exp.getVersionControl(), "Hibernate debe incrementar automáticamente version_control a 1");
        assertEquals(2L, exp.getVersionAgregado(), "versionAgregado debe ser 2L tras incremento de dominio");
    }
}

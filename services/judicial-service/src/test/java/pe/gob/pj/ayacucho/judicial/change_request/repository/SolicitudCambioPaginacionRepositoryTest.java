package pe.gob.pj.ayacucho.judicial.change_request.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.PageResponse;
import pe.gob.pj.ayacucho.judicial.change_request.dto.SolicitudCambioResponse;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
    "spring.jpa.properties.hibernate.generate_statistics=true",
    "spring.jpa.open-in-view=false"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@ActiveProfiles("test")
@DisplayName("SolicitudCambioRepository — Pruebas JPA de Paginación FIFO, RBAC SQL y Cero N+1")
class SolicitudCambioPaginacionRepositoryTest {

    @Autowired private SolicitudCambioRepository solicitudRepository;
    @Autowired private ExpedienteRepository expedienteRepository;
    @Autowired private BeneficiarioRepository beneficiarioRepository;
    @Autowired private BeneficiarioExpedienteRepository asociacionRepository;
    @Autowired private DepositoJudicialRepository depositoRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private EntityManagerFactory entityManagerFactory;

    private Expediente expediente;
    private DepositoJudicial deposito;
    private BeneficiarioExpediente asociacion;

    @BeforeEach
    void setUp() {
        UUID registrador = UUID.randomUUID();
        expediente = expedienteRepository.save(Expediente.builder()
            .numeroExpediente("00100-2026-0-AYAC-JR-FA-01")
            .anio(2026)
            .codigoDistritoJudicial("AYAC")
            .tipoOrgano("JR")
            .especialidad("FA")
            .numeroJuzgado("01")
            .estado("EN_TRAMITE")
            .materia("ALIMENTOS")
            .build());

        Beneficiario beneficiario = beneficiarioRepository.save(Beneficiario.builder()
            .dni("TESTDNI1")
            .nombres("Ana")
            .apellidos("Rojas")
            .build());

        asociacion = asociacionRepository.save(BeneficiarioExpediente.builder()
            .beneficiario(beneficiario)
            .expediente(expediente)
            .relacionExpediente("TITULAR")
            .fechaAsociacion(Instant.parse("2026-11-20T08:00:00Z"))
            .fechaInicio(Instant.parse("2026-11-20T08:00:00Z"))
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .autorizado(true)
            .idUsuarioRegistra(registrador)
            .build());

        deposito = depositoRepository.save(DepositoJudicial.builder()
            .expediente(expediente)
            .beneficiario(beneficiario)
            .numeroDeposito("DEP-2026-0001")
            .depositante("Juan Depositante")
            .moneda("PEN")
            .monto(new BigDecimal("1500.00"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .fechaEmision(Instant.parse("2026-11-20T09:00:00Z"))
            .build());
    }

    @Test
    @DisplayName("Paginación con empate de timestamps, filtro SQL por tipo/estado y cero consultas N+1 al mapear DTO")
    void paginacionFifoSinNPlusOneYExclusionEstadosYTipos() {
        Instant t0 = Instant.parse("2026-11-25T10:00:00Z");
        UUID reg = UUID.randomUUID();
        UUID val = UUID.randomUUID();

        // 15 solicitudes PENDIENTE de depósito con exactamente la misma fechaRegistro
        List<Long> idsEsperados = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            SolicitudCambio s = solicitudRepository.save(SolicitudCambio.builder()
                .deposito(deposito)
                .expediente(expediente)
                .idUsuarioRegistra(reg)
                .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO)
                .datosPropuestos("{\"seq\":" + i + "}")
                .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                .fechaRegistro(t0)
                .build());
            idsEsperados.add(s.getIdSolicitudCambio());
        }

        // Solicitudes que NO deben aparecer al filtrar por solo tipos de depósito o PENDIENTE:
        // 1) OBSERVADA de depósito
        SolicitudCambio observada = solicitudRepository.save(SolicitudCambio.builder()
            .deposito(deposito)
            .expediente(expediente)
            .idUsuarioRegistra(reg)
            .tipoCambio(TipoCambio.ALTA_DEPOSITO)
            .datosPropuestos("{\"obs\":true}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .fechaRegistro(t0.minusSeconds(60))
            .build());
        observada.resolver(EstadoSolicitud.OBSERVADA, val, "Falta documento");
        solicitudRepository.save(observada);

        // 2) PENDIENTE de revocación (tipo excluido para quien solo tiene DEPOSITO_VALIDAR)
        solicitudRepository.save(SolicitudCambio.builder()
            .expediente(expediente)
            .beneficiarioExpediente(asociacion)
            .idUsuarioRegistra(reg)
            .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
            .datosPropuestos("{\"motivo\":\"Cese\"}")
            .estadoSolicitud(EstadoSolicitud.PENDIENTE)
            .fechaRegistro(t0.minusSeconds(120))
            .build());

        entityManager.flush();
        entityManager.clear();

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        var sort = Sort.by(Sort.Order.asc("fechaRegistro"), Sort.Order.asc("idSolicitudCambio"));
        var tiposDeposito = EnumSet.of(TipoCambio.ALTA_DEPOSITO, TipoCambio.MODIFICACION_DEPOSITO, TipoCambio.ANULACION_DEPOSITO);

        Page<SolicitudCambio> p0 = solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(
            EstadoSolicitud.PENDIENTE, tiposDeposito, PageRequest.of(0, 10, sort));
        PageResponse<SolicitudCambioResponse> resp0 = PageResponse.from(p0.map(SolicitudCambioResponse::from));

        assertThat(resp0.totalElements()).isEqualTo(15L);
        assertThat(resp0.totalPages()).isEqualTo(2);
        assertThat(resp0.first()).isTrue();
        assertThat(resp0.last()).isFalse();
        assertThat(resp0.content()).hasSize(10);
        assertThat(resp0.content()).extracting(SolicitudCambioResponse::idSolicitudCambio)
            .containsExactlyElementsOf(idsEsperados.subList(0, 10));
        assertThat(resp0.content()).allSatisfy(dto -> {
            assertThat(dto.idDeposito()).isEqualTo(deposito.getIdDeposito());
            assertThat(dto.idExpediente()).isEqualTo(expediente.getIdExpediente());
        });

        // Verificar cero N+1: únicamente 1 SELECT paginado + 1 SELECT count (<= 2 sentencias SQL)
        assertThat(stats.getPrepareStatementCount()).isLessThanOrEqualTo(2L);
        assertThat(stats.getEntityFetchCount()).isZero();

        entityManager.clear();
        Page<SolicitudCambio> p1 = solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(
            EstadoSolicitud.PENDIENTE, tiposDeposito, PageRequest.of(1, 10, sort));
        PageResponse<SolicitudCambioResponse> resp1 = PageResponse.from(p1.map(SolicitudCambioResponse::from));

        assertThat(resp1.first()).isFalse();
        assertThat(resp1.last()).isTrue();
        assertThat(resp1.content()).extracting(SolicitudCambioResponse::idSolicitudCambio)
            .containsExactlyElementsOf(idsEsperados.subList(10, 15));
    }

    // ── TASK-77K: cero N+1 con depósitos y expedientes distintos por fila ──────────────────────────────

    private Expediente nuevoExpediente(int n) {
        return expedienteRepository.save(Expediente.builder()
            .numeroExpediente(String.format("%05d-2026-0-AYAC-JR-FA-01", 200 + n))
            .anio(2026)
            .codigoDistritoJudicial("AYAC")
            .tipoOrgano("JR")
            .especialidad("FA")
            .numeroJuzgado("01")
            .estado("EN_TRAMITE")
            .materia("ALIMENTOS")
            .build());
    }

    private DepositoJudicial nuevoDeposito(Expediente exp, int n) {
        return depositoRepository.save(DepositoJudicial.builder()
            .expediente(exp)
            .numeroDeposito(String.format("DEP-77K-%04d", n))
            .depositante("Depositante " + n)
            .moneda("PEN")
            .monto(new BigDecimal("100.00"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .fechaEmision(Instant.parse("2026-11-20T09:00:00Z"))
            .build());
    }

    private Statistics estadisticasLimpias() {
        entityManager.flush();
        entityManager.clear();
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        return stats;
    }

    @Test
    @DisplayName("TASK-77K: bandeja paginada con depósitos/expedientes distintos y ALTA sin depósito: <= 2 SQL y datos íntegros")
    void paginacionConRelacionesDistintas_sinNPlusOneYDatosIntegros() {
        Instant t0 = Instant.parse("2026-11-26T10:00:00Z");
        UUID reg = UUID.randomUUID();
        java.util.Map<Long, String[]> esperado = new java.util.LinkedHashMap<>(); // id -> {numeroExpediente, numeroDeposito}
        List<Long> ids = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            Expediente exp = nuevoExpediente(i);
            DepositoJudicial dep = nuevoDeposito(exp, i);
            SolicitudCambio s = solicitudRepository.save(SolicitudCambio.builder()
                .deposito(dep)
                .expediente(exp)
                .idUsuarioRegistra(reg)
                .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO)
                .datosAnteriores("{\"idDeposito\":" + dep.getIdDeposito() + ",\"secretario\":\"Sec " + i
                    + "\",\"proveidoArchivoUuid\":null,\"proveidoHashSha256\":null}")
                .datosPropuestos("{\"secretario\":\"Nuevo " + i + "\",\"motivoCambio\":\"m\"}")
                .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                .fechaRegistro(t0.plusSeconds(i))
                .build());
            ids.add(s.getIdSolicitudCambio());
            esperado.put(s.getIdSolicitudCambio(), new String[] {exp.getNumeroExpediente(), dep.getNumeroDeposito()});
        }
        for (int i = 6; i < 8; i++) {
            Expediente exp = nuevoExpediente(i);
            SolicitudCambio alta = solicitudRepository.save(SolicitudCambio.builder()
                .expediente(exp)
                .idUsuarioRegistra(reg)
                .tipoCambio(TipoCambio.ALTA_DEPOSITO)
                .datosPropuestos("{\"numeroDeposito\":\"DEP-77K-ALTA-" + i + "\"}")
                .estadoSolicitud(EstadoSolicitud.PENDIENTE)
                .fechaRegistro(t0.plusSeconds(i))
                .build());
            ids.add(alta.getIdSolicitudCambio());
            esperado.put(alta.getIdSolicitudCambio(), new String[] {exp.getNumeroExpediente(), null});
        }

        var sort = Sort.by(Sort.Order.asc("fechaRegistro"), Sort.Order.asc("idSolicitudCambio"));
        var tipos = EnumSet.of(TipoCambio.ALTA_DEPOSITO, TipoCambio.MODIFICACION_DEPOSITO, TipoCambio.ANULACION_DEPOSITO);

        // Página completa: todas las filas con relaciones distintas en una sola consulta + COUNT.
        Statistics stats = estadisticasLimpias();
        Page<SolicitudCambio> pagina = solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(
            EstadoSolicitud.PENDIENTE, tipos, PageRequest.of(0, 20, sort));
        List<SolicitudCambioResponse> filas = pagina.map(SolicitudCambioResponse::from).getContent();

        // Sin el grafo serían 2 + 6 depósitos + 8 expedientes = 16 sentencias.
        assertThat(stats.getPrepareStatementCount()).isLessThanOrEqualTo(2L);
        assertThat(stats.getEntityFetchCount()).isZero();
        assertThat(pagina.getTotalElements()).isEqualTo(8L);
        assertThat(filas).extracting(SolicitudCambioResponse::idSolicitudCambio).containsExactlyElementsOf(ids);
        for (SolicitudCambioResponse dto : filas) {
            String[] numeros = esperado.get(dto.idSolicitudCambio());
            assertThat(dto.numeroExpediente()).as("numeroExpediente de #%s", dto.idSolicitudCambio()).isEqualTo(numeros[0]);
            assertThat(dto.numeroDeposito()).as("numeroDeposito de #%s", dto.idSolicitudCambio()).isEqualTo(numeros[1]);
            assertThat(dto.idExpediente()).isNotNull();
            if (dto.tipoCambio() == TipoCambio.ALTA_DEPOSITO) {
                assertThat(dto.idDeposito()).isNull();
                assertThat(dto.datosAnteriores()).isNull();
            } else {
                assertThat(dto.idDeposito()).isNotNull();
                // Instantánea depurada para la revisión de cuatro ojos: sin identificadores internos.
                assertThat(dto.datosAnteriores()).contains("\"secretario\"").contains("\"tieneProveido\":false")
                    .doesNotContain("idDeposito");
            }
            assertThat(dto.datosPropuestos()).isNotBlank();
        }

        // Páginas pequeñas: cada una <= 2 SQL, sin duplicados ni pérdidas y con el orden FIFO estable.
        List<Long> recorridos = new ArrayList<>();
        for (int p = 0; p < 3; p++) {
            Statistics s = estadisticasLimpias();
            Page<SolicitudCambio> pag = solicitudRepository.findByEstadoSolicitudAndTipoCambioIn(
                EstadoSolicitud.PENDIENTE, tipos, PageRequest.of(p, 3, sort));
            List<SolicitudCambioResponse> contenido = pag.map(SolicitudCambioResponse::from).getContent();
            assertThat(s.getPrepareStatementCount()).as("página %s", p).isLessThanOrEqualTo(2L);
            assertThat(s.getEntityFetchCount()).isZero();
            assertThat(pag.getTotalPages()).isEqualTo(3);
            contenido.forEach(dto -> assertThat(dto.numeroExpediente()).isEqualTo(esperado.get(dto.idSolicitudCambio())[0]));
            recorridos.addAll(contenido.stream().map(SolicitudCambioResponse::idSolicitudCambio).toList());
        }
        assertThat(recorridos).containsExactlyElementsOf(ids);
    }

    @Test
    @DisplayName("TASK-77K: historiales por depósito y por asociación se mapean en una sola consulta con datos íntegros")
    void historiales_sinNPlusOneYDatosIntegros() {
        UUID reg = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-11-27T10:00:00Z");
        for (int i = 0; i < 3; i++) {
            solicitudRepository.save(SolicitudCambio.builder()
                .deposito(deposito)
                .expediente(expediente)
                .idUsuarioRegistra(reg)
                .tipoCambio(TipoCambio.MODIFICACION_DEPOSITO)
                .datosPropuestos("{\"seq\":" + i + "}")
                .estadoSolicitud(EstadoSolicitud.RECHAZADA)
                .fechaRegistro(t0.plusSeconds(i))
                .build());
            solicitudRepository.save(SolicitudCambio.builder()
                .expediente(expediente)
                .beneficiarioExpediente(asociacion)
                .idUsuarioRegistra(reg)
                .tipoCambio(TipoCambio.REVOCACION_ASOCIACION)
                .datosPropuestos("{\"motivo\":\"m" + i + "\"}")
                .estadoSolicitud(EstadoSolicitud.RECHAZADA)
                .fechaRegistro(t0.plusSeconds(i))
                .build());
        }

        Statistics stats = estadisticasLimpias();
        List<SolicitudCambioResponse> porDeposito = solicitudRepository
            .findByDeposito_IdDepositoOrderByFechaRegistroDesc(deposito.getIdDeposito())
            .stream().map(SolicitudCambioResponse::from).toList();
        assertThat(stats.getPrepareStatementCount()).isEqualTo(1L);
        assertThat(stats.getEntityFetchCount()).isZero();
        assertThat(porDeposito).hasSize(3).allSatisfy(dto -> {
            assertThat(dto.numeroDeposito()).isEqualTo("DEP-2026-0001");
            assertThat(dto.numeroExpediente()).isEqualTo("00100-2026-0-AYAC-JR-FA-01");
        });

        stats = estadisticasLimpias();
        List<SolicitudCambioResponse> porAsociacion = solicitudRepository
            .findByBeneficiarioExpediente_IdRelacionOrderByFechaRegistroDesc(asociacion.getIdRelacion())
            .stream().map(SolicitudCambioResponse::from).toList();
        assertThat(stats.getPrepareStatementCount()).isEqualTo(1L);
        assertThat(stats.getEntityFetchCount()).isZero();
        assertThat(porAsociacion).hasSize(3).allSatisfy(dto -> {
            assertThat(dto.idRelacion()).isEqualTo(asociacion.getIdRelacion());
            assertThat(dto.numeroExpediente()).isEqualTo("00100-2026-0-AYAC-JR-FA-01");
            assertThat(dto.numeroDeposito()).isNull();
            assertThat(dto.idDeposito()).isNull();
        });
    }
}

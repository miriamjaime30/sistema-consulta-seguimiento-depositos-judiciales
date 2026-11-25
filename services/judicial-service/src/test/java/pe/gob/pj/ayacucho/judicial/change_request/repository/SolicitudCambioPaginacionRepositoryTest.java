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
            .dni("45892314")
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
}

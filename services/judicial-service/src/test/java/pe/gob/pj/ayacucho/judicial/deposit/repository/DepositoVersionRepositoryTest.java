package pe.gob.pj.ayacucho.judicial.deposit.repository;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@ActiveProfiles("test")
@DisplayName("DepositoVersionRepository — Orden determinista creadoEn DESC, idVersion DESC (H-CON-06)")
class DepositoVersionRepositoryTest {

    @Autowired private DepositoVersionRepository versionRepository;
    @Autowired private DepositoJudicialRepository depositoRepository;
    @Autowired private ExpedienteRepository expedienteRepository;
    @Autowired private BeneficiarioRepository beneficiarioRepository;
    @Autowired private EntityManager entityManager;

    @Test
    @DisplayName("Ordena determinísticamente por creadoEn DESC y desempata por idVersion DESC ante timestamps iguales")
    void findByDeposito_ordenaPorCreadoEnDescYIdVersionDescConEmpates() {
        Instant tAntiguo = Instant.parse("2026-11-25T09:00:00Z");
        Instant tEmpate = Instant.parse("2026-11-26T08:00:00Z");
        Instant tReciente = Instant.parse("2026-11-26T10:00:00Z");

        Expediente expediente = expedienteRepository.save(Expediente.builder()
            .numeroExpediente("00410-2026-0-AYAC-JR-FA-01")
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
            .nombres("María")
            .apellidos("Quispe")
            .build());

        DepositoJudicial deposito = depositoRepository.save(DepositoJudicial.builder()
            .expediente(expediente)
            .beneficiario(beneficiario)
            .numeroDeposito("DEP-2026-ORD-01")
            .depositante("Consignante")
            .moneda("PEN")
            .monto(new BigDecimal("1000.00"))
            .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
            .fechaEmision(tAntiguo)
            .build());

        // Tres versiones creadas con exactamente el mismo Instant tEmpate (sin Thread.sleep),
        // más una anterior (tAntiguo) y una posterior (tReciente).
        DepositoVersion v1Antigua = versionRepository.save(buildVersion(deposito, "1000.00", false, tAntiguo));
        DepositoVersion v2Empate = versionRepository.save(buildVersion(deposito, "1100.00", false, tEmpate));
        DepositoVersion v3Empate = versionRepository.save(buildVersion(deposito, "1200.00", false, tEmpate));
        DepositoVersion v4Empate = versionRepository.save(buildVersion(deposito, "1300.00", false, tEmpate));
        DepositoVersion v5Reciente = versionRepository.save(buildVersion(deposito, "1400.00", true, tReciente));

        entityManager.flush();
        entityManager.clear();

        List<DepositoVersion> resultado =
            versionRepository.findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(deposito.getIdDeposito());

        assertThat(resultado)
            .extracting(DepositoVersion::getIdVersion)
            .containsExactly(
                v5Reciente.getIdVersion(),
                v4Empate.getIdVersion(),
                v3Empate.getIdVersion(),
                v2Empate.getIdVersion(),
                v1Antigua.getIdVersion()
            );
    }

    private DepositoVersion buildVersion(DepositoJudicial deposito, String monto, boolean vigente, Instant creadoEn) {
        return DepositoVersion.builder()
            .deposito(deposito)
            .numeroDeposito(deposito.getNumeroDeposito())
            .depositante("Consignante")
            .moneda("PEN")
            .monto(new BigDecimal(monto))
            .organoJurisdiccional("1er Juzgado de Familia")
            .secretario("Sec. Perez")
            .demandante("María Quispe")
            .demandado("Consignante")
            .motivoDeposito("Alimentos")
            .esVigente(vigente)
            .creadoEn(creadoEn)
            .build();
    }
}

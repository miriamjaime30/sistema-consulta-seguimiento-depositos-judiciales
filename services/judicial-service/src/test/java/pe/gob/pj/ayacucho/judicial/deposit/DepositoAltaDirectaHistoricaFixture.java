package pe.gob.pj.ayacucho.judicial.deposit;

import pe.gob.pj.ayacucho.judicial.audit.domain.AuditoriaJudicial;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.dto.RegistrarDepositoRequest;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;

import java.time.Instant;
import java.util.UUID;

/**
 * Fixture de pruebas (TASK-77F, P0-1): simula un depósito histórico creado por el alta directa ya retirada
 * ({@code POST /api/v1/depositos}), tal como existe en bases anteriores a la corrección (p. ej. DEP-DEV-DEMO-0001).
 * <p>
 * Persiste exactamente lo que persistía la ruta retirada: depósito, versión vigente, historial inicial sin
 * solicitud asociada y auditoría {@code DEPOSITO_REGISTRADO} sin {@code idSolicitudCambio}. No existe ALTA_DEPOSITO,
 * por lo que el depósito nunca debe publicarse al beneficiario.
 * <p>
 * Utilidad estática sin anotaciones de Spring: no participa del escaneo de componentes.
 */
public final class DepositoAltaDirectaHistoricaFixture {

    /** Repositorios necesarios para materializar el depósito histórico. */
    public record Repositorios(
            ExpedienteRepository expedienteRepository,
            BeneficiarioRepository beneficiarioRepository,
            DepositoJudicialRepository depositoRepository,
            DepositoVersionRepository versionRepository,
            HistorialDepositoRepository historialRepository,
            AuditoriaJudicialRepository auditoriaRepository) {
    }

    private DepositoAltaDirectaHistoricaFixture() {
    }

    public static DepositoJudicial crear(Repositorios repos, RegistrarDepositoRequest req, UUID idUsuario) {
        Expediente expediente = repos.expedienteRepository().findById(req.idExpediente()).orElseThrow();
        Beneficiario beneficiario = req.idBeneficiario() != null
                ? repos.beneficiarioRepository().findById(req.idBeneficiario()).orElseThrow()
                : null;

        DepositoJudicial deposito = repos.depositoRepository().saveAndFlush(DepositoJudicial.builder()
                .expediente(expediente)
                .beneficiario(beneficiario)
                .numeroDeposito(req.numeroDeposito().trim())
                .depositante(req.depositante().trim())
                .moneda(req.moneda() != null ? req.moneda() : "PEN")
                .monto(req.monto())
                .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                .fechaEmision(req.fechaEmision())
                .build());

        repos.versionRepository().saveAndFlush(DepositoVersion.builder()
                .deposito(deposito)
                .numeroDeposito(deposito.getNumeroDeposito())
                .depositante(deposito.getDepositante())
                .moneda(deposito.getMoneda())
                .monto(deposito.getMonto())
                .organoJurisdiccional(req.organoJurisdiccional())
                .secretario(req.secretario())
                .demandante(req.demandante())
                .demandado(req.demandado())
                .motivoDeposito(req.motivoDeposito())
                .esVigente(true)
                .build());

        repos.historialRepository().saveAndFlush(HistorialDeposito.builder()
                .deposito(deposito)
                .idUsuario(idUsuario)
                .estadoAnterior(null)
                .estadoNuevo(EstadoDeposito.PENDIENTE_PROVEIDO.name())
                .observacion("Registro inicial del depósito")
                .build());

        repos.auditoriaRepository().saveAndFlush(AuditoriaJudicial.builder()
                .idUsuario(idUsuario)
                .accion("DEPOSITO_REGISTRADO")
                .entidad("deposito_judicial")
                .idEntidad(String.valueOf(deposito.getIdDeposito()))
                .fechaOperacion(Instant.now())
                .detalle("{\"numero\":\"" + deposito.getNumeroDeposito() + "\",\"monto\":" + deposito.getMonto() + "}")
                .direccionIp("127.0.0.1")
                .build());

        return deposito;
    }
}

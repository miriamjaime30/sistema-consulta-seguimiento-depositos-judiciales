package pe.gob.pj.ayacucho.judicial.deposit.repository;

import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface DepositoVersionRepository extends JpaRepository<DepositoVersion, Long> {

    @Query("SELECT v FROM DepositoVersion v WHERE v.deposito.idDeposito = :idDeposito AND v.esVigente = true")
    Optional<DepositoVersion> findVersionVigente(@Param("idDeposito") Long idDeposito);

    List<DepositoVersion> findByDeposito_IdDepositoOrderByCreadoEnDescIdVersionDesc(Long idDeposito);

    @Modifying
    @Query("UPDATE DepositoVersion v SET v.esVigente = false WHERE v.deposito.idDeposito = :idDeposito AND v.esVigente = true")
    int desactivarVersionesVigentesPrevias(@Param("idDeposito") Long idDeposito);

    @Query("""
        SELECT v FROM DepositoVersion v
        JOIN FETCH v.deposito d
        JOIN FETCH d.expediente e
        WHERE d.beneficiario.idBeneficiario = :idBeneficiario
          AND v.esVigente = true
          AND v.numeroDeposito = d.numeroDeposito
          AND v.depositante = d.depositante
          AND v.moneda = d.moneda
          AND v.monto = d.monto
          AND (:idExpediente IS NULL OR e.idExpediente = :idExpediente)
          AND (:estado IS NULL OR d.estadoDeposito = :estado)
          AND EXISTS (
              SELECT 1 FROM BeneficiarioExpediente be
              WHERE be.beneficiario.idBeneficiario = :idBeneficiario
                AND be.expediente.idExpediente = e.idExpediente
                AND be.estadoAsociacion = pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion.ACTIVO
                AND be.autorizado = true
                AND be.fechaInicio <= :ahora
                AND (be.fechaFin IS NULL OR be.fechaFin > :ahora)
          )
          AND (
              (
                  (SELECT COUNT(vAll) FROM DepositoVersion vAll WHERE vAll.deposito.idDeposito = d.idDeposito) = 1
                  AND EXISTS (
                      SELECT 1 FROM SolicitudCambio scAlta
                      WHERE scAlta.deposito.idDeposito = d.idDeposito
                        AND scAlta.tipoCambio = pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio.ALTA_DEPOSITO
                        AND scAlta.estadoSolicitud = pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud.APROBADA
                        AND scAlta.idUsuarioValida IS NOT NULL
                        AND scAlta.idUsuarioValida <> scAlta.idUsuarioRegistra
                  )
                  AND EXISTS (
                      SELECT 1 FROM HistorialDeposito hAlta, SolicitudCambio scAltaH
                      WHERE hAlta.deposito.idDeposito = d.idDeposito
                        AND hAlta.idSolicitudCambio = scAltaH.idSolicitudCambio
                        AND scAltaH.deposito.idDeposito = d.idDeposito
                        AND scAltaH.tipoCambio = pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio.ALTA_DEPOSITO
                        AND scAltaH.estadoSolicitud = pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud.APROBADA
                  )
              )
              OR
              (
                  EXISTS (
                      SELECT 1 FROM SolicitudCambio scMod
                      WHERE scMod.deposito.idDeposito = d.idDeposito
                        AND scMod.tipoCambio = pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio.MODIFICACION_DEPOSITO
                        AND scMod.estadoSolicitud = pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud.APROBADA
                        AND scMod.idUsuarioValida IS NOT NULL
                        AND scMod.idUsuarioValida <> scMod.idUsuarioRegistra
                  )
                  AND EXISTS (
                      SELECT 1 FROM HistorialDeposito hMod, SolicitudCambio scModH
                      WHERE hMod.deposito.idDeposito = d.idDeposito
                        AND hMod.idSolicitudCambio = scModH.idSolicitudCambio
                        AND scModH.deposito.idDeposito = d.idDeposito
                        AND scModH.tipoCambio = pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio.MODIFICACION_DEPOSITO
                        AND scModH.estadoSolicitud = pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud.APROBADA
                  )
                  AND EXISTS (
                      SELECT 1 FROM AuditoriaJudicial aMod
                      WHERE aMod.entidad = 'deposito_judicial'
                        AND aMod.idEntidad = CAST(d.idDeposito AS string)
                        AND aMod.accion = 'DEPOSITO_VERSIONADO'
                  )
              )
          )
    """)
    List<DepositoVersion> findCandidatosPublicablesParaBeneficiario(
        @Param("idBeneficiario") Long idBeneficiario,
        @Param("idExpediente") Long idExpediente,
        @Param("estado") EstadoDeposito estado,
        @Param("ahora") Instant ahora,
        Sort sort
    );

    @Query("""
        SELECT v FROM DepositoVersion v
        JOIN FETCH v.deposito d
        JOIN FETCH d.expediente e
        WHERE d.beneficiario.idBeneficiario = :idBeneficiario
          AND v.esVigente = true
          AND v.numeroDeposito = d.numeroDeposito
          AND v.depositante = d.depositante
          AND v.moneda = d.moneda
          AND v.monto = d.monto
          AND (:idExpediente IS NULL OR e.idExpediente = :idExpediente)
          AND EXISTS (
              SELECT 1 FROM BeneficiarioExpediente be
              WHERE be.beneficiario.idBeneficiario = :idBeneficiario
                AND be.expediente.idExpediente = e.idExpediente
                AND be.estadoAsociacion = pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion.ACTIVO
                AND be.autorizado = true AND be.fechaInicio <= :ahora
                AND (be.fechaFin IS NULL OR be.fechaFin > :ahora)
          )
          AND (
              (
                  (SELECT COUNT(vAll) FROM DepositoVersion vAll WHERE vAll.deposito.idDeposito = d.idDeposito) = 1
                  AND EXISTS (
                      SELECT 1 FROM SolicitudCambio scAlta
                      WHERE scAlta.deposito.idDeposito = d.idDeposito
                        AND scAlta.tipoCambio = pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio.ALTA_DEPOSITO
                        AND scAlta.estadoSolicitud = pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud.APROBADA
                        AND scAlta.idUsuarioValida IS NOT NULL
                        AND scAlta.idUsuarioValida <> scAlta.idUsuarioRegistra
                  )
                  AND EXISTS (
                      SELECT 1 FROM HistorialDeposito hAlta, SolicitudCambio scAltaH
                      WHERE hAlta.deposito.idDeposito = d.idDeposito
                        AND hAlta.idSolicitudCambio = scAltaH.idSolicitudCambio
                        AND scAltaH.deposito.idDeposito = d.idDeposito
                        AND scAltaH.tipoCambio = pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio.ALTA_DEPOSITO
                        AND scAltaH.estadoSolicitud = pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud.APROBADA
                  )
              ) OR (
                  EXISTS (
                      SELECT 1 FROM SolicitudCambio scMod
                      WHERE scMod.deposito.idDeposito = d.idDeposito
                        AND scMod.tipoCambio = pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio.MODIFICACION_DEPOSITO
                        AND scMod.estadoSolicitud = pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud.APROBADA
                        AND scMod.idUsuarioValida IS NOT NULL
                        AND scMod.idUsuarioValida <> scMod.idUsuarioRegistra
                  )
                  AND EXISTS (
                      SELECT 1 FROM HistorialDeposito hMod, SolicitudCambio scModH
                      WHERE hMod.deposito.idDeposito = d.idDeposito
                        AND hMod.idSolicitudCambio = scModH.idSolicitudCambio
                        AND scModH.deposito.idDeposito = d.idDeposito
                        AND scModH.tipoCambio = pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio.MODIFICACION_DEPOSITO
                        AND scModH.estadoSolicitud = pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud.APROBADA
                  )
                  AND EXISTS (
                      SELECT 1 FROM AuditoriaJudicial aMod
                      WHERE aMod.entidad = 'deposito_judicial'
                        AND aMod.idEntidad = CAST(d.idDeposito AS string)
                        AND aMod.accion = 'DEPOSITO_VERSIONADO'
                  )
              )
          )
    """)
    List<DepositoVersion> findCandidatosReportePaginados(
            @Param("idBeneficiario") Long idBeneficiario,
            @Param("idExpediente") Long idExpediente,
            @Param("ahora") Instant ahora,
            Pageable pageable);

    @Query("""
        SELECT v FROM DepositoVersion v
        JOIN FETCH v.deposito d
        JOIN FETCH d.expediente e
        WHERE d.idDeposito = :idDeposito
          AND d.beneficiario.idBeneficiario = :idBeneficiario
          AND v.esVigente = true
          AND v.numeroDeposito = d.numeroDeposito
          AND v.depositante = d.depositante
          AND v.moneda = d.moneda
          AND v.monto = d.monto
          AND EXISTS (
              SELECT 1 FROM BeneficiarioExpediente be
              WHERE be.beneficiario.idBeneficiario = :idBeneficiario
                AND be.expediente.idExpediente = e.idExpediente
                AND be.estadoAsociacion = pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion.ACTIVO
                AND be.autorizado = true
                AND be.fechaInicio <= :ahora
                AND (be.fechaFin IS NULL OR be.fechaFin > :ahora)
          )
    """)
    Optional<DepositoVersion> findVersionVigenteParaBeneficiarioYDeposito(
        @Param("idBeneficiario") Long idBeneficiario,
        @Param("idDeposito") Long idDeposito,
        @Param("ahora") Instant ahora
    );

    @Query("""
        SELECT v.deposito.idDeposito, COUNT(v)
        FROM DepositoVersion v
        WHERE v.deposito.idDeposito IN :depositoIds
        GROUP BY v.deposito.idDeposito
    """)
    List<Object[]> countVersionesPorDepositoIds(@Param("depositoIds") Collection<Long> depositoIds);

    @Query("""
        SELECT d.idDeposito
        FROM DepositoJudicial d
        WHERE d.idDeposito IN :depositoIds
          AND EXISTS (
              SELECT vAnterior.idVersion
              FROM DepositoVersion vAnterior, DepositoVersion vPosterior
              WHERE vAnterior.deposito.idDeposito = d.idDeposito
                AND vPosterior.deposito.idDeposito = d.idDeposito
                AND vAnterior.idVersion < vPosterior.idVersion
          )
    """)
    List<Long> findDepositoIdsConMultiplesVersiones(@Param("depositoIds") Collection<Long> depositoIds);
}

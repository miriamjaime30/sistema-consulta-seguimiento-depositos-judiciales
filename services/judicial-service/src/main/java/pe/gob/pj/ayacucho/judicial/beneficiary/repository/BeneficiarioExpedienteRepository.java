package pe.gob.pj.ayacucho.judicial.beneficiary.repository;

import jakarta.persistence.LockModeType;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface BeneficiarioExpedienteRepository extends JpaRepository<BeneficiarioExpediente, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT be FROM BeneficiarioExpediente be WHERE be.idRelacion = :idRelacion")
    Optional<BeneficiarioExpediente> findByIdWithLock(@Param("idRelacion") Long idRelacion);

    List<BeneficiarioExpediente> findByExpediente_IdExpedienteOrderByFechaInicioDesc(Long idExpediente);

    Optional<BeneficiarioExpediente> findByBeneficiario_IdBeneficiarioAndExpediente_IdExpediente(
        Long idBeneficiario, Long idExpediente
    );

    @Query("""
        SELECT be FROM BeneficiarioExpediente be
        WHERE be.expediente.idExpediente = :idExpediente
          AND be.beneficiario.idBeneficiario = :idBeneficiario
          AND be.estadoAsociacion = pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion.ACTIVO
    """)
    Optional<BeneficiarioExpediente> findAsociacionActiva(
        @Param("idExpediente") Long idExpediente,
        @Param("idBeneficiario") Long idBeneficiario
    );

    List<BeneficiarioExpediente> findByBeneficiario_IdBeneficiarioAndExpediente_IdExpedienteOrderByFechaInicioDesc(
        Long idBeneficiario, Long idExpediente
    );

    @Query("""
        SELECT be FROM BeneficiarioExpediente be
        WHERE be.expediente.idExpediente = :idExpediente
          AND be.beneficiario.idBeneficiario = :idBeneficiario
          AND be.autorizado = true
          AND be.estadoAsociacion = :estado
          AND (be.fechaFin IS NULL OR be.fechaFin > :ahora)
          AND (be.fechaInicio <= :ahora)
    """)
    Optional<BeneficiarioExpediente> findAsociacionVigenteParaConsulta(
        @Param("idExpediente") Long idExpediente,
        @Param("idBeneficiario") Long idBeneficiario,
        @Param("estado") EstadoAsociacion estado,
        @Param("ahora") Instant ahora
    );

    /**
     * Proyección escalar del ID de asociación vigente para evitar poblar la caché L1 de Hibernate
     * antes de adquirir el bloqueo pesimista con {@link #findByIdWithLock(Long)}.
     */
    @Query("""
        SELECT be.idRelacion FROM BeneficiarioExpediente be
        WHERE be.expediente.idExpediente = :idExpediente
          AND be.beneficiario.idBeneficiario = :idBeneficiario
          AND be.autorizado = true
          AND be.estadoAsociacion = :estado
          AND (be.fechaFin IS NULL OR be.fechaFin > :ahora)
          AND (be.fechaInicio <= :ahora)
    """)
    Optional<Long> findIdAsociacionVigenteParaConsulta(
        @Param("idExpediente") Long idExpediente,
        @Param("idBeneficiario") Long idBeneficiario,
        @Param("estado") EstadoAsociacion estado,
        @Param("ahora") Instant ahora
    );

    @Query(
        value = """
            SELECT be FROM BeneficiarioExpediente be
            JOIN FETCH be.expediente e
            WHERE be.beneficiario.idBeneficiario = :idBeneficiario
              AND be.estadoAsociacion = pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion.ACTIVO
              AND be.autorizado = true
              AND be.fechaInicio <= :ahora
              AND (be.fechaFin IS NULL OR be.fechaFin > :ahora)
        """,
        countQuery = """
            SELECT COUNT(be) FROM BeneficiarioExpediente be
            WHERE be.beneficiario.idBeneficiario = :idBeneficiario
              AND be.estadoAsociacion = pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion.ACTIVO
              AND be.autorizado = true
              AND be.fechaInicio <= :ahora
              AND (be.fechaFin IS NULL OR be.fechaFin > :ahora)
        """
    )
    Page<BeneficiarioExpediente> findExpedientesVigentesParaBeneficiario(
        @Param("idBeneficiario") Long idBeneficiario,
        @Param("ahora") Instant ahora,
        Pageable pageable
    );

    @Query("""
        SELECT be FROM BeneficiarioExpediente be
        JOIN FETCH be.expediente e
        WHERE be.beneficiario.idBeneficiario = :idBeneficiario
          AND e.idExpediente = :idExpediente
          AND be.estadoAsociacion = pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion.ACTIVO
          AND be.autorizado = true
          AND be.fechaInicio <= :ahora
          AND (be.fechaFin IS NULL OR be.fechaFin > :ahora)
    """)
    Optional<BeneficiarioExpediente> findExpedienteVigenteParaDetalle(
        @Param("idBeneficiario") Long idBeneficiario,
        @Param("idExpediente") Long idExpediente,
        @Param("ahora") Instant ahora
    );
}

package pe.gob.pj.ayacucho.judicial.deposit.repository;

import jakarta.persistence.LockModeType;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface DepositoJudicialRepository extends JpaRepository<DepositoJudicial, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM DepositoJudicial d WHERE d.idDeposito = :idDeposito")
    Optional<DepositoJudicial> findByIdWithLock(@Param("idDeposito") Long idDeposito);

    Optional<DepositoJudicial> findByNumeroDeposito(String numeroDeposito);

    /**
     * TASK-UX-03C (D2): unicidad del número de depósito sin distinguir mayúsculas de minúsculas, para que
     * «dep-2026-1» no conviva con «DEP-2026-1» registrado antes de la normalización a mayúsculas.
     * Spring Data la traduce a {@code upper(numero_deposito) = upper(?)}; no requiere índice ni migración.
     */
    boolean existsByNumeroDepositoIgnoreCase(String numeroDeposito);
}

package pe.gob.pj.ayacucho.judicial.deposit.repository;

import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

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
}

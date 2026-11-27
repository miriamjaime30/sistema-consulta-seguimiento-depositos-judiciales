package pe.gob.pj.ayacucho.judicial.beneficiary.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface BeneficiarioRepository extends JpaRepository<Beneficiario, Long> {
    Optional<Beneficiario> findByDni(String dni);
    Optional<Beneficiario> findByIdUsuario(UUID idUsuario);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Beneficiario b WHERE b.idBeneficiario = :id")
    Optional<Beneficiario> findByIdWithLock(@Param("id") Long id);
}

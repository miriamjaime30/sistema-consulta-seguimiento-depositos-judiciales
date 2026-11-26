package pe.gob.pj.ayacucho.identity.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.identity.domain.PasswordResetToken;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repositorio JPA para tokens efímeros de recuperación de contraseña (RF-04).
 */
@Repository
public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM PasswordResetToken t JOIN FETCH t.usuario WHERE t.tokenHash = :tokenHash")
    Optional<PasswordResetToken> findByTokenHashWithLock(@Param("tokenHash") String tokenHash);

    List<PasswordResetToken> findByUsuario_IdUsuario(UUID usuarioId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE PasswordResetToken t SET t.revocado = true WHERE t.usuario.idUsuario = :usuarioId AND t.usado = false AND t.revocado = false")
    int revokeAllActiveByUsuarioId(@Param("usuarioId") UUID usuarioId);
}

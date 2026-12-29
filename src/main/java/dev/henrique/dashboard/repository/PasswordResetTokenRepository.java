package dev.henrique.dashboard.repository;

import dev.henrique.dashboard.domain.PasswordResetToken;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {
    Optional<PasswordResetToken> findByTokenHash(String tokenHash);
    List<PasswordResetToken> findByUserIdAndUsedAtIsNull(Long userId);
    void deleteByExpiresAtBefore(Instant cutoff);
}

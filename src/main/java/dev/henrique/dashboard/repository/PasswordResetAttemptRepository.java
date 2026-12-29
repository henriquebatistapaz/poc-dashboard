package dev.henrique.dashboard.repository;

import dev.henrique.dashboard.domain.PasswordResetAttempt;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PasswordResetAttemptRepository extends JpaRepository<PasswordResetAttempt, Long> {
    long countByEmailAndCreatedAtAfter(String email, Instant since);
    long countByIpAndCreatedAtAfter(String ip, Instant since);
    void deleteByCreatedAtBefore(Instant cutoff);
}

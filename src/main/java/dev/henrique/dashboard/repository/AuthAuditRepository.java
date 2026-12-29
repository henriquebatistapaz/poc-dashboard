package dev.henrique.dashboard.repository;

import dev.henrique.dashboard.domain.AuthAudit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuthAuditRepository extends JpaRepository<AuthAudit, Long> {
}

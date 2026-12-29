package dev.henrique.dashboard.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Auditoria de autenticacao sem segredo: evento + e-mail + quando. */
@Entity
@Table(name = "auth_audit")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AuthAudit {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 64)
    private String event;
    @Column(nullable = false, length = 254)
    private String email;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public AuthAudit(String event, String email, Instant createdAt) {
        this.event = event;
        this.email = email;
        this.createdAt = createdAt;
    }
}

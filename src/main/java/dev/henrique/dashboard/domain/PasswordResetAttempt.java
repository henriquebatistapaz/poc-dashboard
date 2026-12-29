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

/** Tentativa de pedido de redefinicao, p/ rate limit sem revelar existencia da conta. */
@Entity
@Table(name = "password_reset_attempt")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PasswordResetAttempt {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 254)
    private String email;
    @Column(nullable = false, length = 64)
    private String ip;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public PasswordResetAttempt(String email, String ip, Instant createdAt) {
        this.email = email;
        this.ip = ip;
        this.createdAt = createdAt;
    }
}

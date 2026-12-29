package dev.henrique.dashboard.api;

import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Health enxuto (espelho do /v1/health do Worker): sem dado, sem segredo. */
@RestController
@RequestMapping("/v1/health")
public class HealthController {
    private final JdbcTemplate jdbc;

    public HealthController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping
    public ResponseEntity<Map<String, String>> health() {
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            return ResponseEntity.ok(Map.of("status", "ok"));
        } catch (RuntimeException e) {
            // Log estruturado sem query/segredo, mesmo formato do Worker.
            System.err.println("{\"level\":\"error\",\"event\":\"health-db-failed\",\"status\":503,\"path\":\"/v1/health\"}");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("status", "error"));
        }
    }
}

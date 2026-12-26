package dev.henrique.collectorrunner.integration;

import static org.junit.jupiter.api.Assertions.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.junit.jupiter.api.Test;

/** Cobertura 100%: seam do SHA-256 do gateway. */
class CoberturaGatewayTest {
    @Test
    void sha256Branches() {
        assertThrows(IllegalStateException.class, () -> DefaultCollectionGateway.sha256("x",
                () -> { throw new NoSuchAlgorithmException("sem"); }));
        assertEquals(64, DefaultCollectionGateway.sha256("x",
                () -> MessageDigest.getInstance("SHA-256")).length());
    }
}

package dev.henrique.dashboard.security;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Local interactive helper: the password is never accepted as a process argument. */
public final class PasswordHashCli {
    private PasswordHashCli() { }
    public static String hash(char[] password) {
        if (password == null) throw new IllegalArgumentException("Password is required");
        String value = new String(password);
        if (value.isBlank() || value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Use 1 to 72 UTF-8 bytes");
        }
        return new BCryptPasswordEncoder(12).encode(value);
    }
}

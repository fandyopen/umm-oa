package com.seal.oa.oa;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Locale;

@Component
public class CustomerSerialGenerator {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;

    public CustomerSerialGenerator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public synchronized String next() {
        for (int attempt = 0; attempt < 100; attempt++) {
            String candidate = String.format(Locale.ROOT, "UMM-CUSTOMER-%06d", RANDOM.nextInt(1_000_000));
            Long count = jdbc.queryForObject("SELECT COUNT(*) FROM oa_merchant WHERE serial = ?", Long.class, candidate);
            if (count != null && count == 0L) return candidate;
        }
        throw new IllegalStateException("Unable to generate a unique customer number; please retry.");
    }
}
